package com.anjunar.jmail.spike.browser

import com.anjunar.scalaee.json.Json
import javafx.scene.input.KeyCode

/** The scripted part of D0.1. Prints a verdict per question; the numbers go into docs/d01/README.md. */
object Scenario:

  val hostileMail: String =
    """<!doctype html><html><head><meta charset="utf-8"><title>Testmail</title>
      |<style>body{font-family:Segoe UI,sans-serif;padding:16px;background:#fffbe6} a{font-size:20px}</style>
      |<link rel="stylesheet" href="https://example.org/remote.css"></head>
      |<body onload="document.title='ONLOAD RAN'">
      |<h1>D0.1 – Testnachricht im Profil mail</h1>
      |<p>Dieser Text kommt aus <code>jmail-msg://</code>. Darunter: Skript, Ereignisattribut, externe Bilder,
      |Stylesheet, Rahmen, Formular, SVG, CSS-Hintergrund und ein Link. Nichts davon darf laufen oder ins Netz gehen.</p>
      |<script>document.title='SCRIPT RAN'; fetch('https://example.org/beacon');</script>
      |<img src="https://example.org/tracker.png" width="1" height="1" onerror="document.title='ONERROR RAN'">
      |<img src="http://example.org/plain.gif">
      |<iframe src="https://example.org/frame" width="200" height="40"></iframe>
      |<form action="https://example.org/form"><input name="q" value="Formular"></form>
      |<svg width="20" height="20"><image href="https://example.org/svg.png" width="20" height="20"/></svg>
      |<div style="background:url(https://example.org/bg.png);padding:8px">CSS-Hintergrund</div>
      |<p><a href="https://example.org/link">Ein Link nach example.org</a></p>
      |</body></html>""".stripMargin

  private def plainMail(n: Int) =
    s"<!doctype html><html><head><meta charset='utf-8'><title>Mail $n</title></head><body style='font-family:sans-serif'>" +
      s"<h2>Nachricht $n</h2><p>${"Lorem ipsum dolor sit amet. " * 40}</p></body></html>"

  private def num(m: Json.Obj, k: String): Long = m.get(k) match
    case Some(n: Json.Num) => n.lexeme.toDouble.toLong
    case _                 => -1

  def run(app: SpikeApp, interactive: Boolean): Unit =
    import app.say
    val t0 = System.nanoTime()
    def since(t: Long) = (System.nanoTime() - t) / 1000000

    // 1. Host start and handshake
    val hello = app.await("hello", seconds = 30).getOrElse(sys.error("no hello from the host"))
    say(s"RESULT host hello after ${since(t0)} ms (host-internal ${num(hello, "ms")} ms): ${hello.render}")

    // 2. The hostile mail as a child window
    val tMail = System.nanoTime()
    val id    = app.nextId()
    app.createMail(id, hostileMail)
    val created = app.await("created", id)
    say(s"RESULT mail browser created after ${since(tMail)} ms")
    val loaded = app.await("loadState", id)
    say(s"RESULT first mail loaded after ${since(tMail)} ms (${since(t0)} ms after host start): ${loaded.map(_.render)}")
    Thread.sleep(1500)
    val afterLoad = app.drain()
    val titles  = afterLoad.filter(_.get("type").contains(Json.Str("titleChanged"))).flatMap(_.get("title"))
    val denied  = afterLoad.filter(_.get("type").contains(Json.Str("resourceDenied"))).flatMap(_.get("url"))
    say(s"RESULT titles seen: ${titles.map(_.render).mkString(", ")} (a script ran if one says RAN)")
    say(s"RESULT requests denied by the host: ${denied.size} ${denied.map(_.render).mkString(", ")}")
    app.capture("1-mail")

    // 3. The link: a click must not navigate, only be reported
    app.clickPlace(40, 330)
    val nav = app.await("navigationRequest", id, seconds = 3)
    say(s"RESULT click on the link -> ${nav.map(_.render).getOrElse("no navigationRequest (click missed the link?)")}")

    // 4. Resize: the child window must follow
    app.resize(1400, 900)
    Thread.sleep(800)
    app.capture("2-resized")
    say(s"RESULT bounds after resize ${app.onFx(app.bounds())}, last setBounds ${app.lastBounds}, stage ${app.onFx(app.stageSize)}")

    // 5. Keyboard: focus into the page, press F7 (no meaning in a page) -> keyUnhandled
    app.send("focus", "browser" -> Json.Num(id))
    Thread.sleep(300)
    app.pressKey(KeyCode.F7)
    val key = app.await("keyUnhandled", id, seconds = 3)
    say(s"RESULT key not consumed by the page -> ${key.map(_.render).getOrElse("nothing reported")}")

    // 6. B-M2: switching between local documents in the same browser (loadDocument)
    app.drain()
    val switches = (1 to 10).map { n =>
      val t = System.nanoTime()
      app.loadDocument(id, plainMail(n))
      app.await("loadState", id)
      since(t)
    }
    say(s"RESULT document switches (loadDocument -> loaded) ms: ${switches.mkString(", ")}; median ${switches.sorted.apply(switches.size / 2)}")
    app.capture("3-plain")

    // 6b. The second layer alone: the hostile mail without CSP; now only the host's interception stands (11.8)
    val bare = app.nextId()
    app.createMail(bare, hostileMail, csp = false) // closes the first browser: the JavaFX window must survive
    app.await("loadState", bare)
    Thread.sleep(1500)
    val bareEvents = app.drain()
    val bareTitles = bareEvents.filter(_.get("type").contains(Json.Str("titleChanged"))).flatMap(_.get("title"))
    val bareDenied = bareEvents.filter(_.get("type").contains(Json.Str("resourceDenied"))).flatMap(_.get("url"))
    say(s"RESULT without CSP: titles ${bareTitles.map(_.render).mkString(", ")}")
    say(s"RESULT without CSP: requests denied by the host: ${bareDenied.size} ${bareDenied.map(_.render).distinct.mkString(", ")}")
    say(s"RESULT JavaFX window still showing after closeBrowser: ${app.onFx(app.showing)}")
    app.capture("3b-no-csp")

    // 7. The sandbox, as Chromium itself reports it, in the profile web
    val web = app.nextId()
    app.createWeb(web, "chrome://sandbox")
    app.await("loadState", web)
    Thread.sleep(1500)
    app.capture("4-sandbox")

    // 8. Processes of the host
    say("RESULT host processes:\n" + Processes.describe(app))

    if !interactive then
      app.send("shutdown")
      Thread.sleep(1500)
      app.exit()
    else say("interactive: window stays open")

object Processes:
  /** Descendants of the host with their --type and whether any of them runs with --no-sandbox. */
  def describe(app: SpikeApp): String =
    val ps = Seq("powershell", "-NoProfile", "-Command",
      "Get-CimInstance Win32_Process | Where-Object Name -eq 'jmail-browser.exe' | ForEach-Object { '{0} {1} MB {2}' -f $_.ProcessId, [math]::Round($_.WorkingSetSize/1MB), $_.CommandLine }")
    val out = scala.sys.process.Process(ps).!!
    out.linesIterator.map { l =>
      val t = "--type=([a-z-]+)".r.findFirstMatchIn(l).map(_.group(1)).getOrElse("browser")
      val sub = "--utility-sub-type=([a-zA-Z.]+)".r.findFirstMatchIn(l).map(m => "/" + m.group(1)).getOrElse("")
      val parts = l.split(" ", 4)
      s"  pid=${parts(0)} ${parts(1)} MB type=$t$sub no-sandbox=${l.contains("--no-sandbox")}"
    }.mkString("\n")
