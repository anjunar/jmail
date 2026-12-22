package com.anjunar.jmail.presentation

import java.util.Locale

import com.anjunar.jmail.spi.RemotePart

/** What JMail does to a message before the engine sees it (11.8): little, and nothing the security rests on. The text
  * goes into a shell with a base style and a Content Security Policy, `cid:` references point to `jmail-msg://`, and a
  * scan says whether the message would load external content, so that the view can offer it. The engine enforces the
  * rules; this shell only repeats them.
  */
object MailDocument:
  final val Scheme = "jmail-msg"

  enum Body:
    case Html(text: String)
    case Plain(text: String)

  final case class Prepared(html: String, hasRemoteContent: Boolean)

  /** How HTML mail shows in the dark theme (DESIGN.md, section 8; setting `reading.darkMail`). */
  enum DarkMail:
    /** Unchanged white paper. */
    case Paper
    /** Paper at 94 % brightness: the default. */
    case Dimmed
    /** Inverted brightness by a filter of the shell; images stay as they are. */
    case Dark

  object DarkMail:
    def of(setting: String): DarkMail = setting match
      case "paper" => Paper
      case "dark"  => Dark
      case _       => Dimmed

  /** The theme of the window, as far as the page needs it. */
  final case class Look(dark: Boolean, darkMail: DarkMail)

  object Look:
    val Light: Look = Look(dark = false, DarkMail.Dimmed)

  /** The origin of a message's page; its embedded parts live below it as `cid/<content-id>`. */
  def origin(message: String): String = s"$Scheme://$message/"

  def page(body: Body, message: String, remote: RemoteContentPolicy, look: Look = Look.Light): Prepared =
    val base = origin(message)
    body match
      case Body.Html(text) =>
        val mapped = mapCid(text, base + "cid/")
        Prepared(shell(remote, look, plain = false) + mapped, hasRemote(mapped))
      case Body.Plain(text) =>
        Prepared(shell(remote, look, plain = true) + PlainStart + plainToHtml(text) + "</div>",
          hasRemoteContent = false)

  private final val PlainStart = "<div class=\"jmail-plain\">"

  /** The text of a page made here, for a view without a browser: a text message as it was written, HTML mail without its
    * tags.
    */
  def text(page: String): String =
    val at = page.indexOf(PlainStart)
    if at < 0 then Quoting.htmlText(page)
    else
      var depth = 0
      page.substring(at + PlainStart.length).stripSuffix("</div>").split("\n", -1).toVector.map { line =>
        // the quotes open and close at the start of a line (plainToHtml)
        depth += "<blockquote>".r.findAllIn(line).size - "</blockquote>".r.findAllIn(line).size
        val rest  = line.replace("<blockquote>", "").replace("</blockquote>", "")
        val words = rest.takeWhile(_ == ' ') + Quoting.htmlText(rest)
        if depth == 0 then words else if words.isEmpty then ">" * depth else ">" * depth + " " + words
      }.mkString("\n").stripTrailing

  /** The Content Security Policy of a mail page (11.8): no script, no frames, images only from the message (and from
    * `https` once allowed). It goes into the page and, from the binding of the engine, into the response header.
    */
  def policy(remote: RemoteContentPolicy): String =
    val images = remote match
      case RemoteContentPolicy.Blocked       => s"$Scheme: data:"
      case RemoteContentPolicy.ImagesAllowed => s"$Scheme: data: https:"
    s"default-src 'none'; img-src $images; style-src 'unsafe-inline' $Scheme:; font-src $Scheme: data:; " +
      "form-action 'none'; base-uri 'none'"

  /** The base style of DESIGN.md, section 8. A text message JMail sets itself, so in the dark theme it follows the
    * theme; HTML mail is written for a light page and stays paper, dimmed or inverted after the setting.
    */
  private def shell(remote: RemoteContentPolicy, look: Look, plain: Boolean): String =
    val darkText = look.dark && plain
    val scheme   = if darkText then "dark" else "light"
    val themed =
      if darkText then
        "html{background:#181a20;color:#f0eee9;color-scheme:dark}a{color:#a2bcff}" +
          ".jmail-plain blockquote{border-left-color:#34373f;color:#9c9fa9}"
      else if look.dark then
        look.darkMail match
          case DarkMail.Paper  => ""
          case DarkMail.Dimmed => "html{filter:brightness(0.94)}"
          case DarkMail.Dark =>
            "html{filter:invert(1) hue-rotate(180deg)}" +
              "img,picture,video,svg,[style*=\"background-image\"]{filter:invert(1) hue-rotate(180deg)}"
      else ""
    "<!DOCTYPE html>" +
      "<meta charset=\"utf-8\">" +
      s"<meta http-equiv=\"Content-Security-Policy\" content=\"${policy(remote)}\">" +
      "<meta name=\"referrer\" content=\"no-referrer\">" +
      // Mail is written for a light page; frames and plug-ins never load (11.8), so they take no room.
      s"<meta name=\"color-scheme\" content=\"$scheme\">" +
      "<style>" +
      "html{background:#fff;color:#1f1f1f;color-scheme:light}" +
      "iframe,frame,frameset,object,embed{display:none!important}" +
      "body{margin:20px 28px;font:14px/1.55 system-ui,-apple-system,'Segoe UI',sans-serif;overflow-wrap:anywhere}" +
      "a{color:#1a4fb4}" +
      "img{max-width:100%;height:auto}" +
      ".jmail-plain{white-space:pre-wrap;font-family:inherit;max-width:76ch}" +
      ".jmail-plain blockquote{margin:12px 0 0 0;padding:2px 0 2px 12px;border-left:3px solid #c8c8c8;color:#5c5c5c}" +
      themed +
      "</style>"

  // --- cid ----------------------------------------------------------------------------------------------------------

  /** `cid:x` in attributes and in CSS `url(...)` becomes `<base>x`. */
  private[presentation] def mapCid(html: String, target: String): String =
    val prefixes = Seq("\"cid:", "'cid:", "=cid:", "(cid:", "\"CID:", "'CID:", "=CID:", "(CID:")
    prefixes.foldLeft(html)((text, prefix) => text.replace(prefix, prefix.dropRight(4) + target))

  // --- external content ---------------------------------------------------------------------------------------------

  private val loaders = Seq("src=", "background=", "srcset=", "poster=", "url(")

  /** Whether an attribute that loads something, or a CSS `url(...)`, points outside: http, https or protocol-relative.
    * A heuristic for the bar of external content; the engine blocks whatever this misses.
    */
  private[presentation] def hasRemote(html: String): Boolean =
    val text = html.toLowerCase(Locale.ROOT)
    loaders.exists { loader =>
      var at    = text.indexOf(loader)
      var found = false
      while at >= 0 && !found do
        var i = at + loader.length
        while i < text.length && (text(i) == '"' || text(i) == '\'' || text(i) == ' ') do i += 1
        found = text.startsWith("http:", i) || text.startsWith("https:", i) || text.startsWith("//", i)
        at = text.indexOf(loader, at + 1)
      found
    }

  // --- plain text ---------------------------------------------------------------------------------------------------

  /** Escapes, sets quoted lines (`>`) as quotes and links addresses; the link goes to JMail like every other (11.8). */
  private[presentation] def plainToHtml(text: String): String =
    val out   = StringBuilder()
    var depth = 0
    lines(text).foreach { line =>
      var level = 0
      var i     = 0
      while i < line.length && (line(i) == '>' || (line(i) == ' ' && level > 0 && i + 1 < line.length && line(i + 1) == '>')) do
        if line(i) == '>' then level += 1
        i += 1
      val content = if level > 0 && i < line.length && line(i) == ' ' then line.substring(i + 1) else line.substring(i)
      while depth < level do
        out ++= "<blockquote>"
        depth += 1
      while depth > level do
        out ++= "</blockquote>"
        depth -= 1
      out ++= linked(content)
      out += '\n'
    }
    while depth > 0 do
      out ++= "</blockquote>"
      depth -= 1
    out.toString

  private def lines(text: String): Seq[String] =
    val result = Vector.newBuilder[String]
    var from   = 0
    var i      = 0
    while i < text.length do
      if text(i) == '\n' then
        result += text.substring(from, if i > from && text(i - 1) == '\r' then i - 1 else i)
        from = i + 1
      i += 1
    if from < text.length then result += text.substring(from)
    result.result()

  private def linked(line: String): String =
    val out = StringBuilder()
    var i   = 0
    while i < line.length do
      val start = linkAt(line, i)
      if start then
        var end = i
        while end < line.length && !line(end).isWhitespace && "<>\"".indexOf(line(end)) < 0 do end += 1
        while end > i && ".,;:!?)]'".indexOf(line(end - 1)) >= 0 do end -= 1
        val url = escape(line.substring(i, end))
        out ++= s"<a href=\"$url\">$url</a>"
        i = end
      else
        out ++= escape(line.substring(i, i + 1))
        i += 1
    out.toString

  private def linkAt(line: String, i: Int): Boolean =
    (i == 0 || !line(i - 1).isLetterOrDigit) &&
      (line.regionMatches(true, i, "https://", 0, 8) || line.regionMatches(true, i, "http://", 0, 7))

  def escape(text: String): String =
    val out = StringBuilder()
    text.foreach {
      case '&'  => out ++= "&amp;"
      case '<'  => out ++= "&lt;"
      case '>'  => out ++= "&gt;"
      case '"'  => out ++= "&quot;"
      case '\'' => out ++= "&#39;"
      case c    => out += c
    }
    out.toString

/** Which parts of a message are its text and which are attachments, from the structure the server reported (10.3). */
object MessageParts:
  /** The part to show: in an alternative the richest one the reader wants, else the first text that is no attachment. */
  def body(root: RemotePart, preferPlain: Boolean): Option[RemotePart] =
    val kind = root.mimeType.toLowerCase(Locale.ROOT)
    if kind == "multipart/alternative" then
      val shown = root.children.flatMap(c => body(c, preferPlain).map(c -> _))
      val ranked =
        if preferPlain then shown.find((_, b) => isPlain(b)).orElse(shown.headOption)
        else shown.reverse.find((_, b) => isHtml(b)).orElse(shown.lastOption)
      ranked.map(_._2)
    else if kind.startsWith("multipart/") then root.children.iterator.flatMap(body(_, preferPlain)).nextOption()
    else if (isHtml(root) || isPlain(root)) && !isAttachment(root) then Some(root)
    else None

  /** The leaves that are files: not the shown text, not an image the text embeds. */
  def attachments(root: RemotePart, shown: Option[RemotePart]): Seq[RemotePart] =
    if root.mimeType.equalsIgnoreCase("message/rfc822") then Seq(root) // a forwarded message is one file
    else if root.children.nonEmpty then root.children.flatMap(attachments(_, shown))
    else if !shown.exists(_.path == root.path) && isFile(root) then Seq(root)
    else Nil

  private def isFile(p: RemotePart): Boolean =
    if p.mimeType.toLowerCase(Locale.ROOT).startsWith("multipart/") then false
    else if isAttachment(p) then true
    else if p.id.isDefined && isInline(p) && !isText(p) then false // embedded in the text (multipart/related)
    else if isText(p) then p.filename.isDefined                    // unnamed text is the other alternative
    else true

  /** The images and the like that the text shows itself (multipart/related): no files of the message. */
  def embedded(root: RemotePart): Seq[RemotePart] =
    if root.mimeType.equalsIgnoreCase("message/rfc822") then Nil
    else if root.children.nonEmpty then root.children.flatMap(embedded)
    else if !isText(root) && !root.mimeType.toLowerCase(Locale.ROOT).startsWith("multipart/") && !isFile(root) then Seq(root)
    else Nil

  /** The part a `cid:` reference names. */
  def byContentId(root: RemotePart, contentId: String): Option[RemotePart] =
    val wanted = strip(contentId)
    root.walk.find(_.id.exists(id => strip(id).equalsIgnoreCase(wanted)))

  private def strip(id: String): String = id.trim.stripPrefix("<").stripSuffix(">")
  def isHtml(p: RemotePart): Boolean      = p.mimeType.equalsIgnoreCase("text/html")
  def isPlain(p: RemotePart): Boolean     = p.mimeType.equalsIgnoreCase("text/plain")
  private def isText(p: RemotePart)       = isHtml(p) || isPlain(p)
  private def isAttachment(p: RemotePart) = p.disposition.exists(_.equalsIgnoreCase("attachment"))
  private def isInline(p: RemotePart)     = p.disposition.forall(_.equalsIgnoreCase("inline"))
