package com.anjunar.jmail.browser

import com.anjunar.jmail.domain.Cancel
import com.anjunar.jmail.spi.{AppThread, Scheduled, Tasks}
import com.anjunar.jmail.spi.testkit.MemoryLog
import com.sun.net.httpserver.HttpServer

import java.io.File
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.{ConcurrentLinkedQueue, Executors, LinkedBlockingQueue, TimeUnit}
import scala.jdk.CollectionConverters.*

/** The rules of 11.8 against the real host (appendix A), in a hidden browser: no script, every request asked, cookies
  * and referrer off for what JMail lets out, navigation only reported. Started by hand, under the load-run rule:
  * `browserHost/Test/runMain com.anjunar.jmail.browser.HostContract <jmail-browser.exe>`. Talks to nothing but
  * 127.0.0.1.
  */
object HostContract:
  def main(args: Array[String]): Unit =
    val exe    = File(args.headOption.getOrElse("target/native/browser/out/jmail-browser.exe"))
    val failed = run(exe, args.drop(1).toSeq)
    if failed.nonEmpty then
      failed.foreach(f => println(s"FAILED: $f"))
      System.exit(1)
    println("host contract: all checks passed")
    System.exit(0)

  private def run(exe: File, switches: Seq[String]): Vector[String] =
    // A web server on the loopback: what reaches it shows what the host lets out, with which headers.
    val hits   = ConcurrentLinkedQueue[(String, Option[String], Option[String])]()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/", exchange =>
      val h = exchange.getRequestHeaders
      hits.add((exchange.getRequestURI.getPath, Option(h.getFirst("Cookie")), Option(h.getFirst("Referer"))))
      exchange.getResponseHeaders.add("Set-Cookie", "tracker=1; Path=/")
      exchange.getResponseHeaders.add("Content-Type", "image/png")
      exchange.sendResponseHeaders(200, Pixel.length.toLong)
      exchange.getResponseBody.write(Pixel)
      exchange.close()
    )
    server.start()
    val web = s"http://127.0.0.1:${server.getAddress.getPort}"

    val asked  = LinkedBlockingQueue[ResourceRequest]()
    val events = LinkedBlockingQueue[String]()
    val seen   = ConcurrentLinkedQueue[String]()
    def report(e: String): Unit = { seen.add(e); events.put(e) }
    val doc    = "jmail-msg://m1/doc/1"
    val html =
      s"""<!DOCTYPE html><meta charset="utf-8"><title>t</title>
         |<p>Hallo</p>
         |<img src="jmail-msg://m1/cid/logo">
         |<img src="$web/allowed-1.png"><img src="$web/allowed-2.png">
         |<img src="$web/denied.png">
         |<link rel="stylesheet" href="$web/denied.css">
         |<script>new Image().src = "jmail-msg://m1/cid/script-ran";</script>
         |<img src="x" onerror="new Image().src='jmail-msg://m1/cid/handler-ran'">
         |<iframe src="$web/frame.html"></iframe>
         |<meta http-equiv="refresh" content="1;url=$web/refresh">
         |""".stripMargin
    // Looser than a mail page (11.8), so that the host itself has to refuse style sheet and frame.
    val csp = "default-src 'none'; img-src jmail-msg: data: http:; style-src 'unsafe-inline' http:; frame-src http:"

    val listener = new BrowserListener:
      override def resource(request: ResourceRequest, cancel: Cancel): ResourceAnswer =
        asked.put(request)
        request.url match
          case `doc`                       => ResourceAnswer.Serve(200, "text/html", Seq("Content-Security-Policy" -> csp), html.getBytes(UTF_8))
          case "jmail-msg://m1/cid/logo"   => ResourceAnswer.Serve(200, "image/png", Nil, Pixel)
          case u if u.startsWith(s"$web/allowed") => ResourceAnswer.Network
          case _                           => ResourceAnswer.Deny
      override def created(): Unit = report("created")
      override def loaded(url: String, error: Option[String]): Unit = report(s"loaded $url ${error.getOrElse("ok")}")
      override def navigation(url: String, gesture: Boolean, newWindow: Boolean): Unit = report(s"navigation $url")

    val log    = MemoryLog()
    val pool   = Executors.newVirtualThreadPerTaskExecutor()
    val timer  = Executors.newSingleThreadScheduledExecutor()
    val app    = Executors.newSingleThreadExecutor()
    val tasks = new Tasks:
      def worker(name: String, work: () => Unit): Unit   = submit(pool, work)
      def platform(name: String, work: () => Unit): Unit = submit(pool, work)
      def schedule(name: String, delayMillis: Long, work: () => Unit): Scheduled =
        val f = timer.schedule((() => work()): Runnable, delayMillis, TimeUnit.MILLISECONDS)
        new Scheduled:
          def cancel(): Unit = f.cancel(false)
    val appThread = new AppThread:
      def isAppThread: Boolean            = false
      def execute(task: () => Unit): Unit = app.execute(() => task())

    val failures = Vector.newBuilder[String]
    def check(ok: Boolean, what: String): Unit =
      println((if ok then "ok      " else "FAILED  ") + what)
      if !ok then failures += what

    val host = BrowserHost(BrowserHostProcess.launcher(exe, switches), tasks, appThread, log, "de")
    val states = LinkedBlockingQueue[HostState]()
    host.watch(s => states.put(s))
    val started = System.nanoTime()
    host.start()
    val view = host.open(BrowserProfile.Mail, 0, Bounds(0, 0, 800, 600), listener)
    view.load(doc)
    val running = await(states, 30)(_.isInstanceOf[HostState.Running])
    check(running.isDefined, s"the host says hello (${(System.nanoTime() - started) / 1000000} ms): $running")
    running.foreach { case HostState.Running(_, sandbox) => check(sandbox, "the host runs in the sandbox"); case _ => () }
    val loaded = await(events, 30)(_.startsWith(s"loaded $doc"))
    check(loaded.contains(s"loaded $doc ok"), s"the document loads: $loaded")
    Thread.sleep(2500) // the refresh fires after a second; late requests come in meanwhile

    val urls = asked.asScala.toVector.map(_.url)
    val kinds = asked.asScala.toVector.map(r => r.url -> r.kind).toMap
    check(kinds.get(doc).contains("document"), "the document is asked for as a document")
    check(urls.contains("jmail-msg://m1/cid/logo") && kinds.get("jmail-msg://m1/cid/logo").contains("image"), "the embedded image is asked for")
    check(!urls.exists(_.contains("script-ran")), "no script runs")
    check(!urls.exists(_.contains("handler-ran")), "no event handler runs")
    check(urls.contains(s"$web/denied.png"), "an external image is asked for")
    check(urls.contains(s"$web/denied.css") && kinds.get(s"$web/denied.css").contains("style"), "a style sheet is asked for, as style")
    val reached = hits.asScala.toVector
    println(s"        reached the server: ${reached.map(_._1).mkString(", ")}")
    check(!reached.exists(h => h._1.startsWith("/denied") || h._1.startsWith("/frame") || h._1.startsWith("/refresh")),
      "nothing refused reaches the network")
    check(reached.exists(_._1 == "/allowed-1.png") && reached.exists(_._1 == "/allowed-2.png"), "what JMail lets out does reach it")
    check(reached.forall(_._2.isEmpty), s"without cookies: ${reached.map(_._2)}")
    check(reached.forall(_._3.isEmpty), s"without referrer: ${reached.map(_._3)}")
    val navigations = seen.asScala.toVector.filter(_.startsWith("navigation"))
    println(s"        navigations reported: ${navigations.mkString(", ")}")
    check(navigations.exists(_.contains("/refresh")), s"the refresh is only reported: $navigations")

    log.lines.foreach(l => println(s"        log: $l"))
    view.close()
    host.shutdown()
    val stopped = await(states, 15)(_ == HostState.Stopped)
    check(stopped.isDefined, "the host ends in order")
    server.stop(0)
    pool.shutdownNow(); timer.shutdownNow(); app.shutdownNow()
    failures.result()

  private def submit(executor: java.util.concurrent.ExecutorService, work: () => Unit): Unit =
    executor.execute(() => work())

  private def await[T](queue: LinkedBlockingQueue[T], seconds: Int)(p: T => Boolean): Option[T] =
    val deadline = System.nanoTime() + seconds * 1000000000L
    var found    = Option.empty[T]
    while found.isEmpty && System.nanoTime() < deadline do
      Option(queue.poll(100, TimeUnit.MILLISECONDS)).filter(p).foreach(t => found = Some(t))
    found

  /** A 1x1 transparent PNG. */
  private val Pixel: Array[Byte] = java.util.Base64.getDecoder.decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==")
