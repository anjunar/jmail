// jmail-browser.dll: the client that CEF's bootstrap (renamed jmail-browser.exe) loads inside the Windows sandbox
// (ARCHITECTURE.md 11.4, 14.3). Profiles `mail` and `web`, child windows of a foreign parent, the pipe (appendix A).
//
// Rule of the host (11.6): it decides nothing. In the profile `mail` it asks JMail for every request (resourceRequest)
// and does what the answer says: serve the bytes JMail streams for a jmail-msg:// address, let one other request go to
// the network without cookies and referrer, or cancel. No answer in time means no. Navigation is reported, never done.

#ifdef _WIN32
#include <windows.h>
#else
#include <fcntl.h>
#include <sys/file.h>
#include <sys/stat.h>
#include <unistd.h>
#endif

#include <algorithm>
#include <atomic>
#include <chrono>
#include <csignal>
#include <cstdlib>
#include <cstring>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <thread>

#include "frames.h"
#include "include/base/cef_callback.h"
#include "include/cef_app.h"
#include "include/cef_browser.h"
#include "include/cef_client.h"
#include "include/cef_context_menu_handler.h"
#include "include/cef_parser.h"
#include "include/cef_permission_handler.h"
#include "include/cef_request_context.h"
#include "include/cef_resource_handler.h"
#ifdef _WIN32
#include "include/cef_sandbox_win.h"
#endif
#include "include/cef_scheme.h"
#include "include/cef_version.h"
#include "include/wrapper/cef_closure_task.h"
#include "include/wrapper/cef_helpers.h"

#ifndef _WIN32
#include "include/base/cef_compiler_specific.h"
// Last, and without its macros that are words elsewhere.
#include <X11/Xlib.h>
#undef Bool
#undef None
#undef Status
#undef Success
#endif

namespace {

constexpr int kProtocolVersion = 1;
// What one answer of JMail may carry, and how long the host waits for it (appendix A: refusing is the default).
constexpr size_t kMaxResource = 32u << 20;
constexpr int kAnswerMillis = 30000;
// Quitting waits this long for the browsers to close (JMail waits longer before it kills the host).
constexpr int kQuitMillis = 3000;
// So many hosts at once get a directory that is used again; any more get one by process id.
constexpr int kMaxRoots = 16;

std::unique_ptr<jmail::FrameWriter> g_out;
bool g_sandboxed = false;
std::chrono::steady_clock::time_point g_started;

// --- What differs between Windows and Linux: the window inside JMail's, the pipe ------------------------------------

// The child window of a browser. On Linux an X11 window; under Wayland JavaFX draws through XWayland, so it is one there
// too (App::OnBeforeCommandLineProcessing keeps Chromium on X11). UI thread.
#ifndef _WIN32
Display* X() {
  static Display* display = XOpenDisplay(nullptr);
  return display;
}
#endif

void PlaceWindow(CefWindowHandle w, const CefRect& r) {
#ifdef _WIN32
  SetWindowPos(w, nullptr, r.x, r.y, r.width, r.height, SWP_NOZORDER | SWP_NOACTIVATE);
#else
  if (Display* display = X(); display && w) {
    XMoveResizeWindow(display, w, r.x, r.y, unsigned(std::max(1, r.width)), unsigned(std::max(1, r.height)));
    XFlush(display);
  }
#endif
}

void ShowBrowserWindow(CefWindowHandle w, bool visible) {
#ifdef _WIN32
  ShowWindow(w, visible ? SW_SHOWNA : SW_HIDE);
#else
  if (Display* display = X(); display && w) {
    if (visible) XMapWindow(display, w);
    else XUnmapWindow(display, w);
    XFlush(display);
  }
#endif
}

double WindowNumber(CefWindowHandle w) {
#ifdef _WIN32
  return double(reinterpret_cast<uintptr_t>(w));
#else
  return double(w);
#endif
}

#ifdef _WIN32
jmail::Pipe In() { return GetStdHandle(STD_INPUT_HANDLE); }
jmail::Pipe Out() { return GetStdHandle(STD_OUTPUT_HANDLE); }
#else
// Set at the start of the browser process: descriptors that its children do not get and nothing else writes to.
int g_in = -1;
int g_outPipe = -1;
jmail::Pipe In() { return g_in; }
jmail::Pipe Out() { return g_outPipe; }
#endif

// --- Messages to JMail ----------------------------------------------------------------------------------------------

class Msg {
 public:
  explicit Msg(const char* type) : dict_(CefDictionaryValue::Create()) { dict_->SetString("type", type); }
  Msg& Str(const char* k, const CefString& v) { dict_->SetString(k, v); return *this; }
  Msg& Int(const char* k, int v) { dict_->SetInt(k, v); return *this; }
  Msg& Num(const char* k, double v) { dict_->SetDouble(k, v); return *this; }
  Msg& Bool(const char* k, bool v) { dict_->SetBool(k, v); return *this; }
  void Send() {
    if (!g_out) return;
    auto value = CefValue::Create();
    value->SetDictionary(dict_);
    g_out->Write(jmail::FrameKind::Message, 0, CefWriteJSON(value, JSON_WRITER_DEFAULT).ToString());
  }

 private:
  CefRefPtr<CefDictionaryValue> dict_;
};

int Elapsed() {
  return int(std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - g_started).count());
}

// JSON numbers arrive as int or double depending on their size; the host reads both (and rejects anything else).
double Number(CefRefPtr<CefDictionaryValue> m, const char* key) {
  switch (m->GetType(key)) {
    case VTYPE_INT: return m->GetInt(key);
    case VTYPE_DOUBLE: return m->GetDouble(key);
    default: return 0;
  }
}
int Int(CefRefPtr<CefDictionaryValue> m, const char* key) { return int(Number(m, key)); }

// --- Requests asked of JMail ----------------------------------------------------------------------------------------

// One question of the host. `callback` continues either a jmail-msg:// handler (with the streamed bytes) or a request
// held in OnBeforeResourceLoad (`request` set: it may only go to the network).
struct Pending {
  std::mutex mutex;
  bool settled = false;
  bool ok = false;
  bool network = false;
  int status = 200;
  std::string mimeType;
  CefResponse::HeaderMap headers;
  std::string data;
  CefRefPtr<CefCallback> callback;
  CefRefPtr<CefRequest> request;
};

std::mutex g_pendingMutex;
std::map<uint32_t, std::shared_ptr<Pending>> g_pending;
std::atomic<uint32_t> g_nextRequest{1};

std::shared_ptr<Pending> Find(uint32_t id) {
  std::lock_guard<std::mutex> lock(g_pendingMutex);
  auto it = g_pending.find(id);
  return it == g_pending.end() ? nullptr : it->second;
}

std::shared_ptr<Pending> Take(uint32_t id) {
  std::lock_guard<std::mutex> lock(g_pendingMutex);
  auto it = g_pending.find(id);
  if (it == g_pending.end()) return nullptr;
  auto p = it->second;
  g_pending.erase(it);
  return p;
}

void ContinueWithoutReferrer(CefRefPtr<CefRequest> request, CefRefPtr<CefCallback> callback) {
  request->SetReferrer("", REFERRER_POLICY_NO_REFERRER);
  callback->Continue();
}

// Once per question: go on (with the bytes, or to the network) or cancel.
void Settle(const std::shared_ptr<Pending>& p, bool ok) {
  CefRefPtr<CefCallback> callback;
  CefRefPtr<CefRequest> request;
  {
    std::lock_guard<std::mutex> lock(p->mutex);
    if (p->settled) return;
    p->settled = true;
    // A held request may only go to the network; bytes are for jmail-msg:// alone.
    p->ok = ok && (p->request ? p->network : !p->network);
    callback = p->callback;
    request = p->request;
  }
  if (!callback) return;
  if (!p->ok) callback->Cancel();
  else if (request) CefPostTask(TID_IO, base::BindOnce(&ContinueWithoutReferrer, request, callback));
  else callback->Continue();
}

void Expire(uint32_t id) {
  if (auto p = Take(id)) Settle(p, false);
}

// What a request is for, as JMail decides by it (11.8: in `mail` only images may go out).
const char* KindOf(cef_resource_type_t type) {
  switch (type) {
    case RT_MAIN_FRAME: return "document";
    case RT_SUB_FRAME: return "frame";
    case RT_STYLESHEET: return "style";
    case RT_IMAGE: return "image";
    case RT_FAVICON: return "favicon";
    case RT_FONT_RESOURCE: return "font";
    case RT_MEDIA: return "media";
    default: return "other";
  }
}

void Ask(int browser, CefRefPtr<CefRequest> request, const std::shared_ptr<Pending>& p) {
  const uint32_t id = g_nextRequest++;
  {
    std::lock_guard<std::mutex> lock(g_pendingMutex);
    g_pending[id] = p;
  }
  Msg("resourceRequest").Int("request", int(id)).Int("browser", browser).Str("url", request->GetURL())
      .Str("method", request->GetMethod()).Str("kind", KindOf(request->GetResourceType())).Send();
  CefPostDelayedTask(TID_IO, base::BindOnce(&Expire, id), kAnswerMillis);
}

// resourceResponse: status, type, headers; the bytes follow as Data frames up to End. `network`: let it go out.
void OnResourceResponse(CefRefPtr<CefDictionaryValue> m) {
  const uint32_t id = uint32_t(Int(m, "request"));
  auto p = Find(id);
  if (!p) return;
  const bool network = m->HasKey("network") && m->GetBool("network");
  {
    std::lock_guard<std::mutex> lock(p->mutex);
    p->network = network;
    p->status = m->HasKey("status") ? Int(m, "status") : 200;
    p->mimeType = m->GetString("mimeType");
    if (m->GetType("headers") == VTYPE_DICTIONARY) {
      auto headers = m->GetDictionary("headers");
      CefDictionaryValue::KeyList keys;
      headers->GetKeys(keys);
      for (const auto& key : keys)
        if (headers->GetType(key) == VTYPE_STRING) p->headers.insert({key, headers->GetString(key)});
    }
  }
  if (network && Take(id)) Settle(p, true);
}

void OnData(uint32_t id, const std::string& bytes) {
  auto p = Find(id);
  if (!p) return;
  bool tooLarge;
  {
    std::lock_guard<std::mutex> lock(p->mutex);
    tooLarge = p->data.size() + bytes.size() > kMaxResource;
    if (!tooLarge) p->data += bytes;
  }
  if (tooLarge && Take(id)) Settle(p, false);
}

void OnEnd(uint32_t id, bool ok) {
  if (auto p = Take(id)) Settle(p, ok);
}

// A jmail-msg:// address: its bytes come from JMail, documents included (loadDocument names only the address).
class Resource : public CefResourceHandler {
 public:
  explicit Resource(int browser) : browser_(browser), pending_(std::make_shared<Pending>()) {}

  bool Open(CefRefPtr<CefRequest> request, bool& handle_request, CefRefPtr<CefCallback> callback) override {
    handle_request = false;
    pending_->callback = callback;
    Ask(browser_, request, pending_);
    return true;
  }

  void GetResponseHeaders(CefRefPtr<CefResponse> response, int64_t& length, CefString&) override {
    std::lock_guard<std::mutex> lock(pending_->mutex);
    if (!pending_->ok) {
      response->SetStatus(404);
      length = 0;
      return;
    }
    response->SetStatus(pending_->status);
    response->SetMimeType(pending_->mimeType);
    if (pending_->mimeType.rfind("text/", 0) == 0) response->SetCharset("utf-8");
    response->SetHeaderMap(pending_->headers);
    length = int64_t(pending_->data.size());
  }

  bool Read(void* out, int want, int& got, CefRefPtr<CefResourceReadCallback>) override {
    std::lock_guard<std::mutex> lock(pending_->mutex);
    const size_t left = pending_->data.size() - offset_;
    if (left == 0) {
      got = 0;
      return false;
    }
    got = int(std::min<size_t>(size_t(want), left));
    memcpy(out, pending_->data.data() + offset_, size_t(got));
    offset_ += size_t(got);
    return true;
  }

  void Cancel() override {}

 private:
  int browser_;
  std::shared_ptr<Pending> pending_;
  size_t offset_ = 0;
  IMPLEMENT_REFCOUNTING(Resource);
};

// --- One browser ----------------------------------------------------------------------------------------------------

// Browsers that exist and are not closed yet (UI thread). CefShutdown needs every browser closed; quitting waits.
int g_open = 0;
bool g_quitting = false;
void QuitIfDone();
void Shutdown();

class Client : public CefClient,
               public CefLifeSpanHandler,
               public CefLoadHandler,
               public CefDisplayHandler,
               public CefRequestHandler,
               public CefResourceRequestHandler,
               public CefCookieAccessFilter,
               public CefInputHandler,
               public CefFocusHandler,
               public CefContextMenuHandler,
               public CefPermissionHandler {
 public:
  Client(int id, std::string profile, bool hidden) : id_(id), profile_(std::move(profile)), hidden_(hidden) {}

  // appendix A, loadDocument: JMail names the address; the host asks for its bytes like for every other resource.
  void LoadDocument(const std::string& url) {
    {
      std::lock_guard<std::mutex> lock(mutex_);
      document_ = url;
    }
    if (browser_) browser_->GetMainFrame()->LoadURL(url);
  }

  // Position and visibility asked for before the window exists are kept and applied once it does (UI thread).
  void Place(const CefRect& r) {
    bounds_ = r;
    placed_ = true;
    Apply();
  }
  void Show(bool visible) {
    visible_ = visible ? 1 : 0;
    Apply();
  }

  bool mail() const { return profile_ == "mail"; }
  CefRefPtr<CefBrowser> browser() const { return browser_; }

  CefRefPtr<CefLifeSpanHandler> GetLifeSpanHandler() override { return this; }
  CefRefPtr<CefLoadHandler> GetLoadHandler() override { return this; }
  CefRefPtr<CefDisplayHandler> GetDisplayHandler() override { return this; }
  CefRefPtr<CefRequestHandler> GetRequestHandler() override { return this; }
  CefRefPtr<CefInputHandler> GetInputHandler() override { return this; }
  CefRefPtr<CefFocusHandler> GetFocusHandler() override { return this; }
  CefRefPtr<CefContextMenuHandler> GetContextMenuHandler() override { return this; }
  CefRefPtr<CefPermissionHandler> GetPermissionHandler() override { return this; }

  void OnAfterCreated(CefRefPtr<CefBrowser> browser) override {
    ++g_open;
    browser_ = browser;
    Apply();
    Msg("created").Int("browser", id_).Num("hwnd", WindowNumber(browser->GetHost()->GetWindowHandle()))
        .Bool("hidden", hidden_).Int("ms", Elapsed()).Send();
    std::string document;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      document = document_;
    }
    if (!document.empty()) browser->GetMainFrame()->LoadURL(document);
  }
  // A child browser must not close its parent: by default CEF sends WM_CLOSE to the top-level window, which belongs
  // to JMail. Returning true stops that; the browser window is destroyed here instead. On X11 CEF closes its own window.
  bool DoClose(CefRefPtr<CefBrowser> browser) override {
#ifdef _WIN32
    HWND window = browser->GetHost()->GetWindowHandle();
    CefPostTask(TID_UI, base::BindOnce([](HWND w) { ::DestroyWindow(w); }, window));
    return true;
#else
    return false;
#endif
  }
  void OnBeforeClose(CefRefPtr<CefBrowser>) override {
    browser_ = nullptr;
    --g_open;
    Msg("closed").Int("browser", id_).Send();
    QuitIfDone();
  }
  bool OnBeforePopup(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>, int, const CefString& url, const CefString&,
                     CefLifeSpanHandler::WindowOpenDisposition, bool gesture, const CefPopupFeatures&, CefWindowInfo&,
                     CefRefPtr<CefClient>&, CefBrowserSettings&, CefRefPtr<CefDictionaryValue>&, bool*) override {
    Msg("navigationRequest").Int("browser", id_).Str("url", url).Bool("gesture", gesture).Bool("newWindow", true).Send();
    return true;  // no popups; JMail decides (11.10: new windows become tabs)
  }

  void OnLoadEnd(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame> frame, int status) override {
    if (frame->IsMain())
      Msg("loadState").Int("browser", id_).Bool("loading", false).Int("status", status).Str("url", frame->GetURL())
          .Int("ms", Elapsed()).Send();
  }
  void OnLoadError(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame> frame, ErrorCode code, const CefString& text,
                   const CefString& url) override {
    if (frame->IsMain()) Msg("loadState").Int("browser", id_).Int("error", code).Str("text", text).Str("url", url).Send();
  }
  void OnTitleChange(CefRefPtr<CefBrowser>, const CefString& title) override {
    Msg("titleChanged").Int("browser", id_).Str("title", title).Send();
  }

  // Navigation: in `mail` only the document JMail named; every other navigation is cancelled and reported (11.8).
  bool OnBeforeBrowse(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>, CefRefPtr<CefRequest> request, bool gesture,
                      bool) override {
    if (!mail()) return false;
    const std::string url = request->GetURL();
    {
      std::lock_guard<std::mutex> lock(mutex_);
      if (url == document_ || url == "about:blank") return false;
    }
    Msg("navigationRequest").Int("browser", id_).Str("url", url).Bool("gesture", gesture).Bool("newWindow", false).Send();
    return true;
  }
  void OnRenderProcessTerminated(CefRefPtr<CefBrowser>, TerminationStatus status, int code, const CefString&) override {
    Msg("renderProcessGone").Int("browser", id_).Int("status", status).Int("code", code).Send();
  }

  CefRefPtr<CefResourceRequestHandler> GetResourceRequestHandler(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>,
                                                                 CefRefPtr<CefRequest>, bool, bool, const CefString&,
                                                                 bool&) override {
    return mail() ? this : nullptr;
  }
  CefRefPtr<CefCookieAccessFilter> GetCookieAccessFilter(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>,
                                                         CefRefPtr<CefRequest>) override {
    return this;
  }
  bool CanSendCookie(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>, CefRefPtr<CefRequest>, const CefCookie&) override {
    return false;
  }
  bool CanSaveCookie(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>, CefRefPtr<CefRequest>, CefRefPtr<CefResponse>,
                     const CefCookie&) override {
    return false;
  }
  // IO thread. jmail-msg:// goes to the handler, which asks JMail; every other request is held until JMail answers.
  ReturnValue OnBeforeResourceLoad(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>, CefRefPtr<CefRequest> request,
                                   CefRefPtr<CefCallback> callback) override {
    if (std::string(request->GetURL()).rfind("jmail-msg://", 0) == 0) return RV_CONTINUE;
    auto p = std::make_shared<Pending>();
    p->callback = callback;
    p->request = request;
    Ask(id_, request, p);
    return RV_CONTINUE_ASYNC;
  }
  CefRefPtr<CefResourceHandler> GetResourceHandler(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>,
                                                   CefRefPtr<CefRequest> request) override {
    if (std::string(request->GetURL()).rfind("jmail-msg://", 0) != 0) return nullptr;
    return new Resource(id_);
  }

  // Keys the page did not consume go to JMail's keymap (11.5).
  bool OnKeyboardEvent(CefRefPtr<CefBrowser>, const CefKeyboardInputEvent& event, const CefInputEventContext&) override {
    Msg("keyUnhandled").Int("browser", id_).Int("event", event.type).Int("code", int(event.dom_code))
        .Int("modifiers", int(event.modifiers)).Send();
    return false;
  }
  // JMail's window hears nothing of a click into the page: its open menu has to close.
  bool OnPreMouseEvent(CefRefPtr<CefBrowser>, const CefMouseInputEvent& event) override {
    if (event.type == CEF_MOUSE_EVENT_DOWN) Msg("mousePressed").Int("browser", id_).Send();
    return false;
  }
  void OnTakeFocus(CefRefPtr<CefBrowser>, bool next) override {
    Msg("focusLeft").Int("browser", id_).Bool("forward", next).Send();
  }

  // The menu is JMail's: the host says what lies under the mouse and shows none of its own.
  bool RunContextMenu(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>, CefRefPtr<CefContextMenuParams> params,
                      CefRefPtr<CefMenuModel>, CefRefPtr<CefRunContextMenuCallback> callback) override {
    Msg("contextMenu").Int("browser", id_).Int("x", params->GetXCoord()).Int("y", params->GetYCoord())
        .Str("link", params->GetUnfilteredLinkUrl()).Bool("selection", !params->GetSelectionText().empty()).Send();
    callback->Cancel();
    return true;
  }

  // Permissions: no page gets one (camera, notifications, the local network ...). Asking JMail per request is for the
  // profile `web` later; until then deny is the default (appendix A), and JMail hears of it.
  bool OnRequestMediaAccessPermission(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>, const CefString& origin, uint32_t kinds,
                                      CefRefPtr<CefMediaAccessCallback> callback) override {
    Msg("permissionRequest").Int("browser", id_).Str("origin", origin).Num("media", kinds).Bool("granted", false).Send();
    callback->Cancel();
    return true;
  }
  bool OnShowPermissionPrompt(CefRefPtr<CefBrowser>, uint64_t, const CefString& origin, uint32_t kinds,
                              CefRefPtr<CefPermissionPromptCallback> callback) override {
    Msg("permissionRequest").Int("browser", id_).Str("origin", origin).Num("permissions", kinds).Bool("granted", false).Send();
    callback->Continue(CEF_PERMISSION_RESULT_DENY);
    return true;
  }

 private:
  void Apply() {
    if (!browser_ || hidden_) return;
    const CefWindowHandle w = browser_->GetHost()->GetWindowHandle();
    if (placed_) PlaceWindow(w, bounds_);
    if (visible_ >= 0) ShowBrowserWindow(w, visible_ == 1);
  }

  int id_;
  std::string profile_;
  bool hidden_;
  CefRect bounds_;
  bool placed_ = false;
  int visible_ = -1;
  std::string document_;
  std::mutex mutex_;
  CefRefPtr<CefBrowser> browser_;
  IMPLEMENT_REFCOUNTING(Client);
};

std::map<int, CefRefPtr<Client>> g_browsers;
CefRefPtr<CefRequestContext> g_mailContext;
CefRefPtr<CefRequestContext> g_webContext;
bool g_quit = false;

// --- Commands from JMail (UI thread) --------------------------------------------------------------------------------

// Once JMail asked to end (or went away) and the last browser has closed, the message loop ends, once.
void QuitIfDone() {
  if (g_quitting && g_open == 0 && !g_quit) {
    g_quit = true;
    CefQuitMessageLoop();
  }
}

void Handle(CefRefPtr<CefDictionaryValue> m) {
  CEF_REQUIRE_UI_THREAD();
  const std::string type = m->GetString("type");
  const int id = Int(m, "browser");
  if (type == "createBrowser") {
    const std::string profile = m->GetString("profile");
    const uintptr_t number = uintptr_t(Number(m, "parent"));
    CefWindowInfo info;
    const bool hidden = number == 0;
#ifdef _WIN32
    const HWND parent = reinterpret_cast<HWND>(number);
    if (hidden) {
      // Without a parent: a hidden window of its own, for a warm browser (B-M2) and for tests. Never shown.
      info.SetAsPopup(nullptr, "jmail-browser");
      info.style = WS_POPUP | WS_CLIPCHILDREN | WS_CLIPSIBLINGS;
      info.ex_style = WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE;
      info.bounds = CefRect(-32000, -32000, std::max(1, Int(m, "width")), std::max(1, Int(m, "height")));
    } else {
      info.SetAsChild(parent, CefRect(Int(m, "x"), Int(m, "y"), Int(m, "width"), Int(m, "height")));
    }
#else
    if (hidden) {
      // X11 has no window of its own that never shows; JMail asks for none.
      Msg("log").Str("text", "no browser without a parent on Linux").Int("browser", id).Send();
      return;
    }
    info.SetAsChild(CefWindowHandle(number), CefRect(Int(m, "x"), Int(m, "y"), Int(m, "width"), Int(m, "height")));
#endif
    info.runtime_style = CEF_RUNTIME_STYLE_ALLOY;  // a foreign parent needs the Alloy style (11.5)
    CefBrowserSettings settings;
    // A mail is written for paper: white until its page paints, whatever the system's dark mode says.
    settings.background_color = CefColorSetARGB(255, 255, 255, 255);
    CefRefPtr<CefRequestContext> context;
    std::string url = "about:blank";
    if (profile == "mail") {
      settings.javascript = STATE_DISABLED;  // 11.8: no script
      settings.javascript_access_clipboard = STATE_DISABLED;
      settings.javascript_dom_paste = STATE_DISABLED;
      settings.remote_fonts = STATE_DISABLED;
      if (!g_mailContext) g_mailContext = CefRequestContext::CreateContext(CefRequestContextSettings(), nullptr);
      context = g_mailContext;  // empty cache_path: memory only, nothing remains
    } else {
      if (!g_webContext) g_webContext = CefRequestContext::CreateContext(CefRequestContextSettings(), nullptr);
      context = g_webContext;
      if (m->HasKey("url")) url = m->GetString("url");
    }
    CefRefPtr<Client> client = new Client(id, profile, hidden);
    g_browsers[id] = client;
    const bool ok = CefBrowserHost::CreateBrowser(info, client, url, settings, nullptr, context);
    if (!ok) Msg("log").Str("text", "CreateBrowser refused").Int("browser", id).Send();
  } else if (type == "loadDocument") {
    auto it = g_browsers.find(id);
    if (it != g_browsers.end()) it->second->LoadDocument(m->GetString("url"));
  } else if (type == "setBounds") {
    auto it = g_browsers.find(id);
    if (it != g_browsers.end()) it->second->Place(CefRect(Int(m, "x"), Int(m, "y"), Int(m, "width"), Int(m, "height")));
  } else if (type == "setVisible") {
    auto it = g_browsers.find(id);
    if (it != g_browsers.end()) it->second->Show(m->GetBool("visible"));
  } else if (type == "focus") {
    auto it = g_browsers.find(id);
    if (it != g_browsers.end() && it->second->browser()) it->second->browser()->GetHost()->SetFocus(true);
  } else if (type == "copy") {
    auto it = g_browsers.find(id);
    if (it != g_browsers.end() && it->second->browser())
      if (auto frame = it->second->browser()->GetFocusedFrame()) frame->Copy();
  } else if (type == "closeBrowser") {
    auto it = g_browsers.find(id);
    if (it != g_browsers.end()) {
      if (it->second->browser()) it->second->browser()->GetHost()->CloseBrowser(true);
      g_browsers.erase(it);
    }
    QuitIfDone();
  } else if (type == "ping") {
    Msg("pong").Int("ms", Elapsed()).Send();
  } else if (type == "shutdown") {
    Shutdown();
  }
  // welcome and anything newer: skipped (appendix A: unknown types are passed over).
}

// A browser that does not close in time does not keep the host alive.
void ForceQuit() {
  if (!g_quit) {
    g_quit = true;
    CefQuitMessageLoop();
  }
}

// Asked by JMail, or JMail went away: every browser closes, then the message loop ends and CefShutdown runs.
void Shutdown() {
  if (g_quitting) return;
  g_quitting = true;
  for (auto& [_, c] : g_browsers)
    if (c->browser()) c->browser()->GetHost()->CloseBrowser(true);
  g_browsers.clear();
  CefPostDelayedTask(TID_UI, base::BindOnce(&ForceQuit), kQuitMillis);
  QuitIfDone();
}

// The pipe reader: commands go onto the UI thread; answers to resource requests and their streams are handled here,
// in the order they arrive. When JMail goes away, the host ends itself (11.7).
void ReadLoop(jmail::Pipe in) {
  jmail::FrameReader reader(in);
  while (auto frame = reader.Next()) {
    switch (frame->kind) {
      case jmail::FrameKind::Message: {
        auto value = CefParseJSON(frame->payload, JSON_PARSER_RFC);
        if (!value || value->GetType() != VTYPE_DICTIONARY) break;
        auto m = value->GetDictionary();
        const std::string type = m->GetString("type");
        if (type == "resourceResponse") OnResourceResponse(m);
        else if (type == "resourceDenied") OnEnd(uint32_t(Int(m, "request")), false);
        else CefPostTask(TID_UI, base::BindOnce(&Handle, m));
        break;
      }
      case jmail::FrameKind::Data: OnData(frame->id, frame->payload); break;
      case jmail::FrameKind::End: OnEnd(frame->id, true); break;
      case jmail::FrameKind::Abort: OnEnd(frame->id, false); break;
      case jmail::FrameKind::Credit: break;  // the host sends no streams yet
    }
  }
  CefPostTask(TID_UI, base::BindOnce(&Shutdown));
}

// --- The application ------------------------------------------------------------------------------------------------

class App : public CefApp, public CefBrowserProcessHandler {
 public:
  CefRefPtr<CefBrowserProcessHandler> GetBrowserProcessHandler() override { return this; }

#ifndef _WIN32
  // JavaFX draws through X11, and only an X11 window can go into its window. The key ring of the desktop is not asked:
  // the host stores nothing (its profiles live in memory).
  void OnBeforeCommandLineProcessing(const CefString& type, CefRefPtr<CefCommandLine> line) override {
    if (!type.empty()) return;
    line->AppendSwitchWithValue("ozone-platform", "x11");
    line->AppendSwitchWithValue("password-store", "basic");
  }
#endif

  // All processes: jmail-msg is a standard, secure scheme without CORS access.
  void OnRegisterCustomSchemes(CefRawPtr<CefSchemeRegistrar> registrar) override {
    registrar->AddCustomScheme("jmail-msg", CEF_SCHEME_OPTION_STANDARD | CEF_SCHEME_OPTION_SECURE);
  }

  // Another host came up with our root_cache_path. CEF's default answer is a browser window of its own ("New Tab") on
  // the user's desktop; the host never shows one. AcquireRoot keeps this from happening in the first place.
  bool OnAlreadyRunningAppRelaunch(CefRefPtr<CefCommandLine>, const CefString&) override { return true; }

  void OnContextInitialized() override {
    Msg("hello").Int("protocol", kProtocolVersion).Int("oldest", kProtocolVersion)
        .Str("chromium", std::to_string(CHROME_VERSION_MAJOR) + "." + std::to_string(CHROME_VERSION_MINOR) + "." +
                             std::to_string(CHROME_VERSION_BUILD) + "." + std::to_string(CHROME_VERSION_PATCH))
        .Str("cef", CEF_VERSION).Bool("sandbox", g_sandboxed).Int("ms", Elapsed()).Send();
    std::thread(ReadLoop, In()).detach();
  }

  IMPLEMENT_REFCOUNTING(App);
};

// Chromium allows one process per root_cache_path: a second one ends at once. Several hosts run side by side (a second
// JMail, the smoke test, a host still ending), so each takes the first free directory and holds its lock file until the
// process is gone, however it ends. Directories are used again, so there are only as many as ran at once.
#ifdef _WIN32
std::wstring AcquireRoot(const std::wstring& temp) {
  for (int slot = 1; slot <= kMaxRoots; ++slot) {
    const std::wstring root = temp + L"jmail-browser-" + std::to_wstring(slot);
    const HANDLE lock = CreateFileW((root + L".lock").c_str(), GENERIC_WRITE, 0, nullptr, OPEN_ALWAYS,
                                    FILE_ATTRIBUTE_NORMAL, nullptr);
    if (lock != INVALID_HANDLE_VALUE) return root;  // never closed: Windows does it when the process ends
  }
  return temp + L"jmail-browser-p" + std::to_wstring(GetCurrentProcessId());
}
#else
// In the user's runtime directory, or in a directory of /tmp that only this user can enter: nobody else may prepare it.
// Empty when there is no such place.
std::string AcquireRoot() {
  const char* runtime = getenv("XDG_RUNTIME_DIR");
  std::string base;
  struct stat info;
  for (const std::string& candidate : {std::string(runtime ? runtime : ""), "/tmp/jmail-" + std::to_string(getuid())}) {
    if (candidate.empty() || candidate[0] != '/') continue;
    mkdir(candidate.c_str(), 0700);
    if (lstat(candidate.c_str(), &info) == 0 && S_ISDIR(info.st_mode) && info.st_uid == getuid() &&
        (info.st_mode & 077) == 0) {
      base = candidate;
      break;
    }
  }
  if (base.empty()) return base;
  for (int slot = 1; slot <= kMaxRoots; ++slot) {
    const std::string root = base + "/jmail-browser-" + std::to_string(slot);
    const int lock = open((root + ".lock").c_str(), O_RDWR | O_CREAT | O_CLOEXEC | O_NOFOLLOW, 0600);
    if (lock < 0) continue;
    if (flock(lock, LOCK_EX | LOCK_NB) == 0) return root;  // never closed: the system does it when the process ends
    close(lock);
  }
  return base + "/jmail-browser-p" + std::to_string(getpid());
}
#endif

}  // namespace

#ifdef _WIN32
extern "C" __declspec(dllexport) int RunWinMain(HINSTANCE instance, LPWSTR, int, void* sandbox_info,
                                                 cef_version_info_t*) {
  g_started = std::chrono::steady_clock::now();
  CefMainArgs args(instance);
  CefRefPtr<App> app = new App();

  // Sub-processes (renderer, GPU, network) return here; they never see the pipe.
  const int code = CefExecuteProcess(args, app, sandbox_info);
  if (code >= 0) return code;

  g_sandboxed = sandbox_info != nullptr;
  g_out = std::make_unique<jmail::FrameWriter>(Out());

  CefSettings settings;
  settings.no_sandbox = false;
  settings.log_severity = LOGSEVERITY_WARNING;
  wchar_t temp[MAX_PATH];
  GetTempPathW(MAX_PATH, temp);
  const std::wstring root = AcquireRoot(temp);
  CefString(&settings.root_cache_path) = root;
  CefString(&settings.log_file) = root + L"\\host.log";

  if (!CefInitialize(args, settings, app, sandbox_info)) return CefGetExitCode();
  CefRunMessageLoop();
  CefShutdown();
  return 0;
}
#else
// Linux: Chromium's sandbox needs user namespaces, or chrome-sandbox beside the host, owned by root with the setuid bit,
// as the DEB and the RPM install it. With neither, Chromium ends itself, and JMail shows the text of the messages
// (MailWebPane): a stranger's HTML never runs without the sandbox.
NO_STACK_PROTECTOR
int main(int argc, char* argv[]) {
  g_started = std::chrono::steady_clock::now();
  CefMainArgs args(argc, argv);
  CefRefPtr<App> app = new App();

  // Sub-processes (renderer, GPU, network) return here; they never see the pipe.
  const int code = CefExecuteProcess(args, app, nullptr);
  if (code >= 0) return code;

  // The pipe moves away from descriptors 0 and 1: whatever a library prints must not end up between the frames.
  g_in = fcntl(STDIN_FILENO, F_DUPFD_CLOEXEC, 3);
  g_outPipe = fcntl(STDOUT_FILENO, F_DUPFD_CLOEXEC, 3);
  const int null = open("/dev/null", O_RDWR | O_CLOEXEC);
  if (g_in < 0 || g_outPipe < 0 || null < 0) return 1;
  dup2(null, STDIN_FILENO);
  dup2(null, STDOUT_FILENO);
  signal(SIGPIPE, SIG_IGN);  // JMail gone: the reader sees the end of the stream and ends the host in order

  g_sandboxed = true;  // there is no way to start without it
  g_out = std::make_unique<jmail::FrameWriter>(Out());

  const std::string root = AcquireRoot();
  if (root.empty()) return 1;
  CefSettings settings;
  settings.no_sandbox = false;
  settings.log_severity = LOGSEVERITY_WARNING;
  CefString(&settings.root_cache_path) = root;
  CefString(&settings.log_file) = root + "/host.log";

  // A mistake at the X server, such as a window of JMail that is already gone, must not end the host.
  XSetErrorHandler([](Display*, XErrorEvent*) { return 0; });
  XSetIOErrorHandler([](Display*) { return 0; });

  if (!CefInitialize(args, settings, app, nullptr)) return CefGetExitCode();
  CefRunMessageLoop();
  CefShutdown();
  return 0;
}
#endif
