package com.anjunar.jmail.presentation

import java.nio.charset.StandardCharsets.UTF_8

import com.anjunar.jmail.domain.Cancel

/** One request of an engine, as every view module reports it: address, method and what it is for (document, frame,
  * style, image, favicon, font, media, other).
  */
final case class WebRequest(url: String, method: String, kind: String)

/** JMail's answer to it (11.8). */
enum WebAnswer:
  case Serve(resource: WebResource, headers: Seq[(String, String)])
  /** Only for an external image after release: the engine fetches it without cookies and referrer. */
  case Network
  case Deny

/** The page a view shows at the moment, as the binding of the engine took it from the [[WebContent]] on the app
  * thread; the rules read only this, on whatever thread the engine asks from.
  */
final case class LoadedPage(url: String, html: String, origin: String, remote: RemoteContentPolicy)

/** The rules of 11.8 for every request of a page in the profiles `mail` and `app`, the same on every engine (11.3).
  * Deny is the default: the document itself, its own parts below its origin, and in `mail` external images over
  * `https` once released. Nothing else.
  */
object WebRules:
  /** Each page gets an address of its own below its origin, so that loading it again is a new request. */
  def documentUrl(origin: String, sequence: Int): String = s"${origin}doc/$sequence"

  def answer(profile: WebProfile, page: Option[LoadedPage], resources: ResourceResolver, request: WebRequest,
             cancel: Cancel): WebAnswer =
    page match
      case None => WebAnswer.Deny
      case Some(_) if profile == WebProfile.Web => WebAnswer.Deny
      case Some(p) =>
        val read = request.method == "GET"
        if read && request.url == p.url && request.kind == "document" then
          WebAnswer.Serve(WebResource("text/html", p.html.getBytes(UTF_8)), headers(profile, p))
        else if read && request.url.startsWith(p.origin) && request.kind != "document" && request.kind != "frame" then
          resources.resolve(request.url, cancel) match
            case Some(r) => WebAnswer.Serve(r, Seq("Cache-Control" -> "no-store", "X-Content-Type-Options" -> "nosniff"))
            case None    => WebAnswer.Deny
        else if read && profile == WebProfile.Mail && request.kind == "image" && p.remote == RemoteContentPolicy.ImagesAllowed &&
          request.url.regionMatches(true, 0, "https://", 0, 8)
        then WebAnswer.Network
        else WebAnswer.Deny

  private def headers(profile: WebProfile, p: LoadedPage): Seq[(String, String)] =
    val policy = profile match
      case WebProfile.Mail => Seq("Content-Security-Policy" -> MailDocument.policy(p.remote))
      case _               => Nil
    policy ++ Seq("Cache-Control" -> "no-store", "Referrer-Policy" -> "no-referrer", "X-Content-Type-Options" -> "nosniff")
