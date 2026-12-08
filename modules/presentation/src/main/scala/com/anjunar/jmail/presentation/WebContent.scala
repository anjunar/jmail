package com.anjunar.jmail.presentation

import com.anjunar.jmail.domain.Cancel
import com.anjunar.scalaee.property.ReadOnlyProperty

// The contract of a web view (ARCHITECTURE.md 11.3): what it shows and what it may. No engine, no UI type; each view
// module binds it to its engine, and the rules of 11.8 are checked against it on every platform.

/** The three roles of 11.1; they share nothing. */
enum WebProfile:
  /** Foreign HTML mail: no script, no network, every click goes to JMail. */
  case Mail
  /** JMail's own application (the composer): only its own script, only `jmail://app`. */
  case App
  /** Web pages in tabs (desktop). */
  case Web

/** What a web view loads. */
enum WebDocument:
  case Blank
  /** A page JMail made: a message in its shell (11.8) or the composer, served from `origin`. */
  case Page(html: String, origin: String)
  /** An address, in the profile `web`. */
  case Address(url: String)

/** Whether a mail page may load external images (11.8): only `https`, only images, without cookies and referrer. */
enum RemoteContentPolicy:
  case Blocked, ImagesAllowed

final case class WebResource(mimeType: String, bytes: Array[Byte])

/** The embedded parts of a page by URL (`jmail-msg://`). Blocking, called in the background, never on the app thread. */
trait ResourceResolver:
  def resolve(url: String, cancel: Cancel): Option[WebResource]

object ResourceResolver:
  val none: ResourceResolver = new ResourceResolver:
    def resolve(url: String, cancel: Cancel): Option[WebResource] = None

enum LoadState:
  case Idle, Loading, Done
  /** The renderer is gone or the page could not load; the view offers to reload. */
  case Failed(reason: String)

/** What the engine reports back, on the app thread. */
trait WebEvents:
  /** A click on a link: nothing opens by itself (11.8). */
  def linkActivated(url: String): Unit = ()
  def loadState(state: LoadState): Unit = ()
  /** A request the rules refused. */
  def blocked(url: String): Unit = ()

object WebEvents:
  val none: WebEvents = new WebEvents {}

final class WebContent(
    val profile: WebProfile,
    val document: ReadOnlyProperty[WebDocument],
    val remoteContent: ReadOnlyProperty[RemoteContentPolicy],
    val resources: ResourceResolver,
    val events: WebEvents)
