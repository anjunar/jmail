// JMail: mail client on the Scala EE family (ARCHITECTURE.md, draft 0.4).
//
// Layout (19.1): the shared core under modules/ is a projectMatrix for the JVM and Scala Native, the domain also for
// Scala.js (5.3, 19.2). Platform modules are JVM-only. Phase-0 spikes live under spikes/ and are throw-away code (23.1).
//
// Scala Native needs LLVM (from PowerShell: $env:LLVM_BIN = 'C:/Program Files/LLVM/bin'), as in the family.
// Settings are scoped to ThisBuild or to a project: a bare setting would apply to every subproject (sbt 2).

val scalaV           = "3.9.0"
val familyV          = "1.0.0-SNAPSHOT" // the Scala EE family, from the local Ivy repository (3.4)
val scalaTestVersion = "3.2.20"

ThisBuild / scalaVersion := scalaV
ThisBuild / organization := "com.anjunar"
ThisBuild / version      := "0.1.0-SNAPSHOT"
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked", "-encoding", "UTF-8")
// ScalaTest 3.2.20 was built against Scala Native 0.5.10; 0.5.x is binary compatible within the series.
ThisBuild / libraryDependencySchemes += "org.scala-native" % "test-interface_native0.5_3" % VersionScheme.Always

/** Libraries only the Native Image needs: static JavaFX (as JCommander, 19.3). */
lazy val NativeImageSupport = config("nativeImageSupport").hide

lazy val nativeImage = taskKey[File]("Build the GraalVM native executable of a spike into target/native-image")
lazy val nativeImageLean = taskKey[File]("The same executable without -H:+AddAllCharsets, to measure what they cost (A-M6)")

/** A tool of the JDK that runs sbt (`native-image`), with the Windows suffix if needed (as in JCommander). */
def jdkTool(javaHome: Option[File], name: String): String = {
  val windows = sys.props("os.name").toLowerCase(java.util.Locale.ROOT).startsWith("windows")
  val names   = if (windows) Seq(s"$name.exe", s"$name.cmd") else Seq(name)
  val homes   = javaHome.toSeq ++ sys.env.get("JAVA_HOME").map(file).toSeq ++ sys.props.get("java.home").map(file).toSeq
  homes.flatMap(home => names.map(n => home / "bin" / n)).find(_.isFile).map(_.getAbsolutePath).getOrElse(names.head)
}


/** The Native Image of a spike into target/native-image/<name>; `extra` are further options (metadata, access).
  * `allCharsets = false` leaves out `-H:+AddAllCharsets` (only for the measurement of A-M6).
  */
def nativeImageOf(name: String, extra: Seq[String] = Nil, allCharsets: Boolean = true): Def.Initialize[Task[File]] = Def.task { Def.uncached {
  val converter = fileConverter.value
  val staticFx  = update.value.matching(configurationFilter(NativeImageSupport.name)) // static JavaFX, if any
  val classpath = ((Runtime / fullClasspath).value.map(entry => converter.toPath(entry.data).toFile) ++ staticFx).distinct
    .map(_.getAbsolutePath.replace(java.io.File.separatorChar, '/'))
    .mkString(java.io.File.pathSeparator)
  val base   = (ThisBuild / baseDirectory).value
  val output = base / "target" / "native-image" / name
  IO.createDirectory(output)
  val arguments = target.value / s"native-image-$name.args"
  IO.writeLines(
    arguments,
    Seq("-march=compatibility", "-H:+UnlockExperimentalVMOptions") ++
      (if (allCharsets) Seq("-H:+AddAllCharsets") else Nil) ++
      Seq("-H:IncludeLocales=de,en", "-H:-UnlockExperimentalVMOptions") ++ extra ++ Seq(
      "-cp", "\"" + classpath + "\"",
      "-o", "\"" + (output / name).getAbsolutePath.replace(java.io.File.separatorChar, '/') + "\"",
      (Compile / mainClass).value.get)
  )
  val exit = scala.sys.process.Process(Seq(jdkTool(javaHome.value, "native-image"), "@" + arguments.getAbsolutePath), base).!
  if (exit != 0) sys.error(s"Native Image exited with code $exit")
  output / (if (sys.props("os.name").toLowerCase.startsWith("windows")) s"$name.exe" else name)
} }

val testSettings: Seq[Def.Setting[?]] = Seq(
  libraryDependencies += "org.scalatest" %% "scalatest-funsuite" % scalaTestVersion % Test
)

/** A module of the shared core: JVM and Scala Native (5.3). */
def shared(id: String, dir: String): ProjectMatrix =
  ProjectMatrix(id, file(dir), getClass.getClassLoader)
    .settings(moduleName := s"jmail-${file(dir).getName}")
    .settings(testSettings)
    .jvmPlatform(scalaVersions = Seq(scalaV))
    .nativePlatform(scalaVersions = Seq(scalaV))

// --- Shared core -----------------------------------------------------------------------------------------------------

lazy val domain = shared("domain", "modules/domain")
  .jsPlatform(scalaVersions = Seq(scalaV))

lazy val spi = shared("spi", "modules/spi")
  .dependsOn(domain)

lazy val spiTestkit = shared("spiTestkit", "modules/spi-testkit")
  .dependsOn(spi)
  .settings(publish / skip := true)

/** MIME (8.7): reading for now; writing follows with SMTP. */
lazy val mime = shared("mime", "modules/mime")
  .dependsOn(spi)

lazy val imap = shared("imap", "modules/protocol-imap")
  .dependsOn(spi, spiTestkit % Test)

// --- Platform modules ------------------------------------------------------------------------------------------------

lazy val platformJvm = project
  .in(file("modules/platform-jvm"))
  .dependsOn(spi.jvm(scalaV))
  .settings(moduleName := "jmail-platform-jvm", testSettings)

/** The Scala side of the browser host (11.4, 11.6, appendix A): frames, messages, the host process. */
lazy val browserHost = project
  .in(file("modules/browser-host"))
  .dependsOn(spi.jvm(scalaV))
  .settings(
    moduleName := "jmail-browser-host",
    testSettings,
    libraryDependencies += "com.anjunar" %% "scala-ee-json" % familyV
  )

val openJfxVersion = "26.0.2" // as JCommander (19.3)

lazy val openJfxPlatform: String = {
  val os  = sys.props("os.name").toLowerCase(java.util.Locale.ROOT)
  val arm = Set("aarch64", "arm64").contains(sys.props("os.arch"))
  if (os.startsWith("windows")) if (arm) "win-aarch64" else "win"
  else if (os.startsWith("mac")) if (arm) "mac-aarch64" else "mac"
  else if (arm) "linux-aarch64" else "linux"
}

lazy val openJfxDependencies: Seq[ModuleID] =
  Seq("javafx-base", "javafx-graphics", "javafx-controls").flatMap { m =>
    Seq("org.openjfx" % m % openJfxVersion, ("org.openjfx" % m % openJfxVersion).classifier(openJfxPlatform))
  }

// --- Phase 0 spikes (23.1) -------------------------------------------------------------------------------------------

/** D0.2: IMAP on three runtimes. The same scripted session prints the same protocol on HotSpot, in the Native Image and
  * on Scala Native; on the JVM rows it can also talk to a real server.
  */
lazy val spikeImap = ProjectMatrix("spikeImap", file("spikes/d02-imap"), getClass.getClassLoader)
  .dependsOn(imap, spiTestkit)
  .settings(
    moduleName          := "spike-d02-imap",
    publish / skip      := true,
    Compile / mainClass := Some("com.anjunar.jmail.spike.imap.Main")
  )
  .jvmPlatform(
    scalaVersions = Seq(scalaV),
    axisValues    = Nil,
    configure     = _.dependsOn(platformJvm).settings(
      run / fork := true,
      nativeImage := nativeImageOf("d02-imap").value
    )
  )
  .nativePlatform(
    scalaVersions = Seq(scalaV),
    settings      = Seq(nativeConfig ~= (_.withMode(scala.scalanative.build.Mode.releaseFast)))
  )

/** D0.1: Chromium in the JavaFX window. The browser host (native/browser, built by CMake) as a child window of a JavaFX
  * stage, driven over the pipe. Plain JavaFX: the placeholder component of Scala EE UI (XR-M1) does not exist yet.
  */
lazy val spikeBrowser = project
  .in(file("spikes/d01-browser"))
  .dependsOn(browserHost)
  .configs(NativeImageSupport)
  .settings(
    libraryDependencies ++= Seq(
      "us.hebi.graalvm" % "jfx-static-feature" % "1.1.1"                  % NativeImageSupport,
      "us.hebi.graalvm" % "jfx-static-libs"    % s"$openJfxVersion-1" % NativeImageSupport
    ),
    nativeImage := nativeImageOf("d01-browser", Seq("--enable-native-access=ALL-UNNAMED")).value,
    moduleName          := "spike-d01-browser",
    publish / skip      := true,
    libraryDependencies ++= openJfxDependencies,
    Compile / mainClass := Some("com.anjunar.jmail.spike.browser.Main"),
    run / fork          := true,
    run / javaOptions  ++= Seq("--enable-native-access=ALL-UNNAMED",
      s"-Djmail.browser.host=${((ThisBuild / baseDirectory).value / "target" / "native" / "browser" / "out" / "jmail-browser.exe").getAbsolutePath}")
  )

/** The desktop platform (13, 14): SQLite over FFM for now; secrets, trust, notifications and the window follow with
  * jmail_native (14.2).
  */
lazy val platformDesktop = project
  .in(file("modules/platform-desktop"))
  .dependsOn(spi.jvm(scalaV), platformJvm)
  .settings(
    moduleName := "jmail-platform-desktop",
    testSettings,
    Test / fork := true,
    Test / javaOptions += "--enable-native-access=ALL-UNNAMED"
  )

/** D0.3: SQLite over FFM with FTS5 and a million rows; a list of a million ids in JavaFX. `Main` measures the store on
  * the console (JVM and Native Image), `ListMain` the list in a JavaFX window.
  */
lazy val spikeSqlite = project
  .in(file("spikes/d03-sqlite"))
  .dependsOn(platformDesktop)
  .settings(
    moduleName          := "spike-d03-sqlite",
    publish / skip      := true,
    libraryDependencies ++= openJfxDependencies ++ Seq(
      "com.anjunar" %% "scala-ee-property"        % familyV,
      "com.anjunar" %% "scala-ee-property-javafx" % familyV,
      "com.anjunar" %% "scala-ee-json"            % familyV
    ),
    Compile / mainClass := Some("com.anjunar.jmail.spike.sqlite.Main"),
    run / fork          := true,
    run / javaOptions  ++= Seq("--enable-native-access=ALL-UNNAMED", "-Xmx2g"),
    nativeImage := nativeImageOf("d03-sqlite", Seq("--enable-native-access=ALL-UNNAMED")).value
  )

/** D0.5: MIME against the reference (8.10). A generated corpus through the own reader and through Angus Mail, which
  * stays on the test classpath; the own reader alone in the Native Image, with and without all character sets (A-M6).
  * `Corpus` writes the corpus, `Main` reads it (JVM and Native Image), `Test / runMain ...Compare` compares.
  */
lazy val spikeMime = project
  .in(file("spikes/d05-mime"))
  .dependsOn(mime.jvm(scalaV), platformJvm)
  .settings(
    moduleName          := "spike-d05-mime",
    publish / skip      := true,
    libraryDependencies += "org.eclipse.angus" % "angus-mail" % "2.0.5" % Test,
    Compile / mainClass := Some("com.anjunar.jmail.spike.mime.Main"),
    run / fork          := true,
    Test / run / fork   := true,
    nativeImage         := nativeImageOf("d05-mime").value,
    nativeImageLean     := nativeImageOf("d05-mime-lean", allCharsets = false).value
  )
