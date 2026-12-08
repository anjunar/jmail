// jmail-browser.dll: the client that CEF's bootstrap (renamed jmail-browser.exe) loads inside the Windows sandbox
// (ARCHITECTURE.md 11.4, 14.3). D0.1 spike: profiles `mail` and `web`, child windows of a foreign parent, the pipe.
//
// Rule of the host (11.6): it decides nothing. It reports what pages ask for; the policy of the `mail` profile (no
// script, no request except jmail-msg://, no navigation) is fixed here only as far as D0.1 needs it.

#include <windows.h>

#include <atomic>
#include <map>
#include <memory>
#include <string>
#include <thread>

#include "frames.h"
#include "include/base/cef_callback.h"
#include "include/cef_app.h"
#include "include/cef_browser.h"
#include "include/cef_client.h"
#include "include/cef_parser.h"
#include "include/cef_request_context.h"
#include "include/cef_sandbox_win.h"
#include "include/cef_scheme.h"
#include "include/cef_version.h"
#include "include/wrapper/cef_closure_task.h"
#include "include/wrapper/cef_helpers.h"
#include "include/wrapper/cef_stream_resource_handler.h"

namespace {

constexpr int kProtocolVersion = 1;

std::unique_ptr<jmail::FrameWriter> g_out;
bool g_sandboxed = false;
DWORD g_started = 0;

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

int Elapsed() { return int(GetTickCount() - g_started); }

// --- One browser ----------------------------------------------------------------------------------------------------

class Client : public CefClient,
               public CefLifeSpanHandler,
               public CefLoadHandler,
               public CefDisplayHandler,
               public CefRequestHandler,
               public CefResourceRequestHandler,
               public CefInputHandler,
               public CefFocusHandler {
 public:
  Client(int id, std::string profile, std::string html, bool csp)
      : id_(id), profile_(std::move(profile)), html_(std::move(html)), csp_(csp) {}

  // A new document in the same browser (appendix A, loadDocument): B-M2 is about switching, not creating.
  void LoadDocument(std::string html) {
    int seq;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      html_ = std::move(html);
      seq = ++seq_;
    }
    if (browser_)
      browser_->GetMainFrame()->LoadURL("jmail-msg://doc/" + std::to_string(id_) + "/" + std::to_string(seq));
  }

  bool mail() const { return profile_ == "mail"; }
  CefRefPtr<CefBrowser> browser() const { return browser_; }

  CefRefPtr<CefLifeSpanHandler> GetLifeSpanHandler() override { return this; }
  CefRefPtr<CefLoadHandler> GetLoadHandler() override { return this; }
  CefRefPtr<CefDisplayHandler> GetDisplayHandler() override { return this; }
  CefRefPtr<CefRequestHandler> GetRequestHandler() override { return this; }
  CefRefPtr<CefInputHandler> GetInputHandler() override { return this; }
  CefRefPtr<CefFocusHandler> GetFocusHandler() override { return this; }

  void OnAfterCreated(CefRefPtr<CefBrowser> browser) override {
    browser_ = browser;
    Msg("created").Int("browser", id_).Num("hwnd", double(reinterpret_cast<uintptr_t>(browser->GetHost()->GetWindowHandle())))
        .Int("ms", Elapsed()).Send();
  }
  // A child browser must not close its parent: by default CEF sends WM_CLOSE to the top-level window, which belongs
  // to JMail. Returning true stops that; the browser window is destroyed here instead.
  bool DoClose(CefRefPtr<CefBrowser> browser) override {
    HWND window = browser->GetHost()->GetWindowHandle();
    CefPostTask(TID_UI, base::BindOnce([](HWND w) { ::DestroyWindow(w); }, window));
    return true;
  }
  void OnBeforeClose(CefRefPtr<CefBrowser>) override {
    browser_ = nullptr;
    Msg("closed").Int("browser", id_).Send();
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

  // Navigation: in `mail` only the document itself; every other navigation is cancelled and reported (11.8).
  bool OnBeforeBrowse(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>, CefRefPtr<CefRequest> request, bool gesture,
                      bool) override {
    const std::string url = request->GetURL();
    if (!mail() || url.rfind("jmail-msg://doc/", 0) == 0) return false;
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
  // IO thread. Every request of `mail` except jmail-msg:// is cancelled (11.8, first rule).
  ReturnValue OnBeforeResourceLoad(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>, CefRefPtr<CefRequest> request,
                                   CefRefPtr<CefCallback>) override {
    const std::string url = request->GetURL();
    if (url.rfind("jmail-msg://", 0) == 0) return RV_CONTINUE;
    Msg("resourceDenied").Int("browser", id_).Str("url", url).Int("kind", request->GetResourceType()).Send();
    return RV_CANCEL;
  }
  // The spike serves the document from the createBrowser message; JMail answers resourceRequest in the real host.
  CefRefPtr<CefResourceHandler> GetResourceHandler(CefRefPtr<CefBrowser>, CefRefPtr<CefFrame>,
                                                   CefRefPtr<CefRequest> request) override {
    if (std::string(request->GetURL()).rfind("jmail-msg://doc/", 0) != 0) return nullptr;
    CefResponse::HeaderMap headers;
    if (csp_)
      headers.insert({"Content-Security-Policy",
                      "default-src 'none'; style-src 'unsafe-inline'; img-src jmail-msg:; form-action 'none'"});
    std::string html;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      html = html_;
    }
    auto stream = CefStreamReader::CreateForData(html.data(), html.size());  // copies the bytes
    return new CefStreamResourceHandler(200, "OK", "text/html", headers, stream);
  }

  // Keys the page did not consume go to JMail's keymap (11.5).
  bool OnKeyboardEvent(CefRefPtr<CefBrowser>, const CefKeyboardInputEvent& event, const CefInputEventContext&) override {
    Msg("keyUnhandled").Int("browser", id_).Int("event", event.type).Int("code", int(event.dom_code))
        .Int("modifiers", int(event.modifiers)).Send();
    return false;
  }
  void OnTakeFocus(CefRefPtr<CefBrowser>, bool next) override {
    Msg("focusLeft").Int("browser", id_).Bool("forward", next).Send();
  }

 private:
  int id_;
  std::string profile_;
  std::string html_;
  bool csp_;
  int seq_ = 0;
  std::mutex mutex_;
  CefRefPtr<CefBrowser> browser_;
  IMPLEMENT_REFCOUNTING(Client);
};

std::map<int, CefRefPtr<Client>> g_browsers;
CefRefPtr<CefRequestContext> g_mailContext;
CefRefPtr<CefRequestContext> g_webContext;
bool g_quitting = false;

// --- Commands from JMail (UI thread) --------------------------------------------------------------------------------

HWND BrowserWindow(int id) {
  auto it = g_browsers.find(id);
  if (it == g_browsers.end() || !it->second->browser()) return nullptr;
  return it->second->browser()->GetHost()->GetWindowHandle();
}

void QuitIfDone() {
  if (g_quitting && g_browsers.empty()) CefQuitMessageLoop();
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

void Handle(CefRefPtr<CefDictionaryValue> m) {
  CEF_REQUIRE_UI_THREAD();
  const std::string type = m->GetString("type");
  const int id = Int(m, "browser");
  if (type != "setBounds") Msg("log").Str("text", "received " + type).Int("browser", id).Int("ms", Elapsed()).Send();
  if (type == "createBrowser") {
    const std::string profile = m->GetString("profile");
    CefWindowInfo info;
    const HWND parent = reinterpret_cast<HWND>(uintptr_t(Number(m, "parent")));
    info.SetAsChild(parent, CefRect(Int(m, "x"), Int(m, "y"), Int(m, "width"), Int(m, "height")));
    info.runtime_style = CEF_RUNTIME_STYLE_ALLOY;  // a foreign parent needs the Alloy style (11.5)
    CefBrowserSettings settings;
    CefRefPtr<CefRequestContext> context;
    std::string url;
    if (profile == "mail") {
      settings.javascript = STATE_DISABLED;  // 11.8: no script
      settings.javascript_access_clipboard = STATE_DISABLED;
      settings.javascript_dom_paste = STATE_DISABLED;
      settings.remote_fonts = STATE_DISABLED;
      if (!g_mailContext) g_mailContext = CefRequestContext::CreateContext(CefRequestContextSettings(), nullptr);
      context = g_mailContext;  // empty cache_path: memory only, nothing remains
      url = "jmail-msg://doc/" + std::to_string(id);
    } else {
      if (!g_webContext) g_webContext = CefRequestContext::CreateContext(CefRequestContextSettings(), nullptr);
      context = g_webContext;
      url = m->GetString("url");
    }
    // Only the spike switches the CSP off, to show that interception alone already holds (11.8: two layers).
    const bool csp = !m->HasKey("csp") || m->GetBool("csp");
    CefRefPtr<Client> client = new Client(id, profile, m->GetString("html"), csp);
    g_browsers[id] = client;
    const bool ok = CefBrowserHost::CreateBrowser(info, client, url, settings, nullptr, context);
    if (!ok) Msg("log").Str("text", "CreateBrowser refused").Int("browser", id).Send();
  } else if (type == "loadDocument") {
    auto it = g_browsers.find(id);
    if (it != g_browsers.end()) it->second->LoadDocument(m->GetString("html"));
  } else if (type == "setBounds") {
    if (HWND w = BrowserWindow(id))
      SetWindowPos(w, nullptr, Int(m, "x"), Int(m, "y"), Int(m, "width"), Int(m, "height"),
                   SWP_NOZORDER | SWP_NOACTIVATE);
  } else if (type == "setVisible") {
    if (HWND w = BrowserWindow(id)) ShowWindow(w, m->GetBool("visible") ? SW_SHOWNA : SW_HIDE);
  } else if (type == "focus") {
    auto it = g_browsers.find(id);
    if (it != g_browsers.end() && it->second->browser()) it->second->browser()->GetHost()->SetFocus(true);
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
    g_quitting = true;
    for (auto& [_, c] : g_browsers)
      if (c->browser()) c->browser()->GetHost()->CloseBrowser(true);
    g_browsers.clear();
    QuitIfDone();
  }
}

void Shutdown() {
  g_quitting = true;
  for (auto& [_, c] : g_browsers)
    if (c->browser()) c->browser()->GetHost()->CloseBrowser(true);
  g_browsers.clear();
  CefQuitMessageLoop();
}

// The pipe reader: frames in, tasks onto the UI thread. When JMail goes away, the host ends itself (11.7).
void ReadLoop(HANDLE in) {
  jmail::FrameReader reader(in);
  while (auto frame = reader.Next()) {
    if (frame->kind != jmail::FrameKind::Message) continue;
    auto value = CefParseJSON(frame->payload, JSON_PARSER_RFC);
    if (!value || value->GetType() != VTYPE_DICTIONARY) continue;
    CefPostTask(TID_UI, base::BindOnce(&Handle, value->GetDictionary()));
  }
  CefPostTask(TID_UI, base::BindOnce(&Shutdown));
}

// --- The application ------------------------------------------------------------------------------------------------

class App : public CefApp, public CefBrowserProcessHandler {
 public:
  CefRefPtr<CefBrowserProcessHandler> GetBrowserProcessHandler() override { return this; }

  // All processes: jmail-msg is a standard, secure scheme without CORS access.
  void OnRegisterCustomSchemes(CefRawPtr<CefSchemeRegistrar> registrar) override {
    registrar->AddCustomScheme("jmail-msg", CEF_SCHEME_OPTION_STANDARD | CEF_SCHEME_OPTION_SECURE);
  }

  void OnContextInitialized() override {
    Msg("hello").Int("protocol", kProtocolVersion).Int("oldest", kProtocolVersion)
        .Str("chromium", std::to_string(CHROME_VERSION_MAJOR) + "." + std::to_string(CHROME_VERSION_MINOR) + "." +
                             std::to_string(CHROME_VERSION_BUILD) + "." + std::to_string(CHROME_VERSION_PATCH))
        .Str("cef", CEF_VERSION).Bool("sandbox", g_sandboxed).Int("ms", Elapsed()).Send();
    HANDLE in = GetStdHandle(STD_INPUT_HANDLE);
    std::thread(ReadLoop, in).detach();
  }

  IMPLEMENT_REFCOUNTING(App);
};

}  // namespace

extern "C" __declspec(dllexport) int RunWinMain(HINSTANCE instance, LPWSTR, int, void* sandbox_info,
                                                 cef_version_info_t*) {
  g_started = GetTickCount();
  CefMainArgs args(instance);
  CefRefPtr<App> app = new App();

  // Sub-processes (renderer, GPU, network) return here; they never see the pipe.
  const int code = CefExecuteProcess(args, app, sandbox_info);
  if (code >= 0) return code;

  g_sandboxed = sandbox_info != nullptr;
  g_out = std::make_unique<jmail::FrameWriter>(GetStdHandle(STD_OUTPUT_HANDLE));

  CefSettings settings;
  settings.no_sandbox = false;
  settings.log_severity = LOGSEVERITY_WARNING;
  wchar_t temp[MAX_PATH];
  GetTempPathW(MAX_PATH, temp);
  CefString(&settings.root_cache_path) = std::wstring(temp) + L"jmail-d01";
  CefString(&settings.log_file) = std::wstring(temp) + L"jmail-d01\\host.log";

  if (!CefInitialize(args, settings, app, sandbox_info)) return CefGetExitCode();
  CefRunMessageLoop();
  CefShutdown();
  return 0;
}
