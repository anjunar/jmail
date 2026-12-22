// JMail: mail client on the Scala EE family (ARCHITECTURE.md, draft 0.5).
//
// Layout (19.1): the shared core under modules/ is a projectMatrix for the JVM and Scala Native, the domain also for
// Scala.js (5.3, 19.2). Platform modules are JVM-only. Phase-0 spikes live under spikes/ and are throw-away code (23.1).
//
// Scala Native needs LLVM (from PowerShell: $env:LLVM_BIN = 'C:/Program Files/LLVM/bin'), as in the family.
// Settings are scoped to ThisBuild or to a project: a bare setting would apply to every subproject (sbt 2).

val scalaV           = "3.9.0"
val familyV          = "1.1.0" // the Scala EE family, the release Scala EE UI 1.1.0 and Ember are built on (3.4)
val scalaTestVersion = "3.2.20"
val ormV             = "1.1.0" // scala-ee-orm with SQLite (XR-M8)
/** The languages of the view (Languages.all in modules/ui-desktop): the native image carries the JDK's date and number
  * formats for them; a test of uiDesktop keeps the two together.
  */
val nativeImageLocales = Seq("en", "de", "es", "fr", "it", "nl", "pl", "pt", "sv", "tr", "cs", "ru", "uk", "ja", "ko", "zh")
val emberV           = "3.5.0" // the owner's editor (11.9, XR-M6)

ThisBuild / scalaVersion := scalaV
ThisBuild / organization := "com.anjunar"
// Reflection of the same release (project/plugins.sbt): api, runtime and compiler plugin from one release.
ThisBuild / reflectionVersion := familyV
ThisBuild / version      := "1.0.0"
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked", "-encoding", "UTF-8")
// ScalaTest 3.2.20 was built against Scala Native 0.5.10; 0.5.x is binary compatible within the series.
ThisBuild / libraryDependencySchemes += "org.scala-native" % "test-interface_native0.5_3" % VersionScheme.Always

/** Libraries only the Native Image needs: static JavaFX (as JCommander, 19.3). */
lazy val NativeImageSupport = config("nativeImageSupport").hide

lazy val nativeImage = taskKey[File]("Build the GraalVM native executable of a spike into target/native-image")
lazy val nativeImageLean = taskKey[File]("The same executable without -H:+AddAllCharsets, to measure what they cost (A-M6)")
lazy val nativeImageSmoke = taskKey[Unit]("Build the native image of JMail and run its smoke test (14.5)")
lazy val installer = taskKey[Seq[File]]("Build the installer of this system from the native image of JMail: MSI (WiX 7), DMG, or DEB/RPM and tar.gz (14.5)")
lazy val nativeImageArguments = taskKey[File]("Prepare the native image of JMail: its folder, and the argument file for native-image")

/** The name JavaFX gives the windows on Linux (WM_CLASS): the application class. The menu entry names it
  * (StartupWMClass), or the dock shows a running JMail without its icon.
  */
lazy val linuxWindowClass = "com.anjunar.jmail.app.JMailApp"

/** The handles for calls into C (14.2), made while the image is built: constants, and fast. Only on Windows, where JMail
  * makes such calls: GraalVM 25.0, which builds the other images, cannot compile them. There the handles, reachable
  * through the reflection of the beans alone, would be made at run time.
  */
lazy val downcallsAtBuildTime: Seq[String] =
  if (Installers.Os.host != Installers.Os.Windows) Nil
  else Seq("--initialize-at-build-time=" + Seq("platform.desktop.SqliteDowncalls", "platform.desktop.WindowsDowncalls",
    "platform.desktop.NotifierDowncalls", "ui.desktop.WindowDowncalls", "ui.desktop.TaskbarDowncalls")
    .map("com.anjunar.jmail." + _).mkString(","))

/** File names on Linux are UTF-8. A native image keeps the encoding of the locale it was built in, and a container has
  * none: without this, umlauts in names are lost.
  */
lazy val utf8Locale: Seq[(String, String)] =
  if (Installers.Os.host == Installers.Os.Linux) Seq("LC_ALL" -> "C.UTF-8") else Nil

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

lazy val forbiddenApiCheck = taskKey[Unit]("5.3: the class files of a module of the shared core against the forbidden APIs")

/** The scan of 5.3 over this module's class files (JVM row); the report goes to target/forbidden-api. */
def forbiddenApiScan(selfTest: Boolean): Def.Initialize[Task[Unit]] = Def.task { Def.uncached {
  val _ = (Compile / compile).value
  ForbiddenApiScan.run(
    (Compile / classDirectory).value,
    (ThisBuild / baseDirectory).value / "target" / "forbidden-api" / s"${moduleName.value}.txt",
    streams.value.log,
    subject = s"${moduleName.value} (JVM row)",
    selfTest = selfTest)
  ()
} }

/** A module of the shared core: JVM and Scala Native (5.3). */
def shared(id: String, dir: String): ProjectMatrix =
  ProjectMatrix(id, file(dir), getClass.getClassLoader)
    .settings(moduleName := s"jmail-${file(dir).getName}")
    .settings(testSettings)
    .jvmPlatform(scalaVersions = Seq(scalaV), settings = Seq(forbiddenApiCheck := forbiddenApiScan(selfTest = false).value))
    .nativePlatform(scalaVersions = Seq(scalaV))

/** A module with beans or `@reflect` types (18.1, 18.2): the CDI plugin with Reflection's, as JCommander has it. Only
  * the app modules set `cdiApplication := true`.
  */
val cdiLibrarySettings: Seq[Def.Setting[?]] = Seq(
  cdiApplication  := false,
  reflectionScope := ReflectionScope.Annotated
)

def sharedCdi(id: String, dir: String): ProjectMatrix =
  shared(id, dir).enablePlugins(ScalaEeCdiPlugin).settings(cdiLibrarySettings)

// --- Shared core -----------------------------------------------------------------------------------------------------

lazy val domain = shared("domain", "modules/domain")
  .jsPlatform(scalaVersions = Seq(scalaV))

lazy val spi = sharedCdi("spi", "modules/spi")
  .dependsOn(domain)

/** Contract suites, the in-memory IMAP server and test backends (6). It reads messages with jmail-mime, so that the
  * server describes them as the own reader sees them.
  */
lazy val spiTestkit = shared("spiTestkit", "modules/spi-testkit")
  .dependsOn(spi, mime)
  .settings(publish / skip := true)

/** MIME (8.7): reading for now; writing follows with SMTP. */
lazy val mime = shared("mime", "modules/mime")
  .dependsOn(spi)

/** SASL (8.6): one bean per mechanism. */
lazy val sasl = sharedCdi("sasl", "modules/protocol-sasl")
  .dependsOn(spi, spiTestkit % Test)

/** IMAP (8.3, 8.4): codec, session, and the reading backend with its factory bean. */
lazy val imap = sharedCdi("imap", "modules/protocol-imap")
  .dependsOn(spi, mime, sasl, spiTestkit % Test)

/** SMTP (8.5): submission with TLS, SASL and the extensions of the outgoing side. */
lazy val smtp = sharedCdi("smtp", "modules/protocol-smtp")
  .dependsOn(spi, sasl, spiTestkit % Test)

/** The state tree and `config.json` (18.5). JVM only for now: the JSON Mapper has no Scala Native row yet (5.1, Q-M13);
  * the rules of 5.3 hold all the same, so the module moves into the matrix once the mapper does.
  */
lazy val state = project
  .in(file("modules/state"))
  .dependsOn(spi.jvm(scalaV), spiTestkit.jvm(scalaV) % Test)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    moduleName := "jmail-state",
    cdiLibrarySettings,
    testSettings,
    libraryDependencies ++= Seq(
      "com.anjunar" %% "scala-ee-property"    % familyV,
      "com.anjunar" %% "scala-ee-json-mapper" % familyV
    ),
    forbiddenApiCheck := forbiddenApiScan(selfTest = false).value
  )

/** The local store (9): aggregates on scala-ee-orm with SQLite (Q-M19, XR-M8), the list index and the full text through
  * `Session.rows`, one writer thread, the change bus. JVM-only for now: the ORM's connection source is sqlite-jdbc;
  * JMail's own FFM driver (D0.3) can take its place behind the ORM's `ConnectionSource`.
  */
lazy val store = project
  .in(file("modules/store"))
  .dependsOn(spi.jvm(scalaV), spiTestkit.jvm(scalaV) % Test)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    moduleName := "jmail-store",
    cdiLibrarySettings,
    testSettings,
    libraryDependencies ++= Seq(
      "com.anjunar" %% "scala-ee-orm-core"        % ormV,
      "com.anjunar" %% "scala-ee-orm-sqlite-jdbc" % ormV
    )
  )

/** The application services (5.1): accounts and their sessions for now; sync, operations and search follow the store.
  * It knows `MailBackend`, not IMAP; the tests wire the IMAP module in to check the deployment.
  */
lazy val core = project
  .in(file("modules/core"))
  .dependsOn(spi.jvm(scalaV), mime.jvm(scalaV), state, store, spiTestkit.jvm(scalaV) % Test, imap.jvm(scalaV) % Test,
    sasl.jvm(scalaV) % Test, smtp.jvm(scalaV) % Test)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    moduleName := "jmail-core",
    cdiLibrarySettings,
    testSettings,
    libraryDependencies += "com.anjunar" %% "scala-ee-cdi-testkit" % familyV % Test,
    forbiddenApiCheck := forbiddenApiScan(selfTest = false).value
  )

/** Everything of the user interface that is no widget (12.1): view models, navigation, the contract of web views. No
  * UI toolkit on its classpath (5.2); the forms on scala-ee-ui-forms follow with the account setup.
  */
lazy val presentation = project
  .in(file("modules/presentation"))
  .dependsOn(core, mime.jvm(scalaV), spiTestkit.jvm(scalaV) % Test, imap.jvm(scalaV) % Test, sasl.jvm(scalaV) % Test,
    smtp.jvm(scalaV) % Test)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    moduleName := "jmail-presentation",
    cdiLibrarySettings,
    testSettings,
    libraryDependencies += "com.anjunar" %% "scala-ee-cdi-testkit" % familyV % Test,
    forbiddenApiCheck := forbiddenApiScan(selfTest = false).value
  )

// --- Platform modules ------------------------------------------------------------------------------------------------

lazy val platformJvm = project
  .in(file("modules/platform-jvm"))
  .dependsOn(spi.jvm(scalaV))
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiLibrarySettings)
  .settings(moduleName := "jmail-platform-jvm", testSettings)

/** The Scala side of the browser host (11.4, 11.6, appendix A): frames, messages, the host process. */
lazy val browserHost = project
  .in(file("modules/browser-host"))
  .dependsOn(spi.jvm(scalaV), spiTestkit.jvm(scalaV) % Test)
  .settings(
    moduleName := "jmail-browser-host",
    testSettings,
    Test / run / fork := true,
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

/** D0.4: the conformance program of the core (5.4). The IMAP protocol of D0.2 and the MIME corpus of D0.5 as one
  * protocol, compared across HotSpot, the Native Image and Scala Native.
  */
lazy val spikeCross = ProjectMatrix("spikeCross", file("spikes/d04-cross"), getClass.getClassLoader)
  .dependsOn(mime, spikeImap)
  .settings(
    moduleName          := "spike-d04-cross",
    publish / skip      := true,
    Compile / mainClass := Some("com.anjunar.jmail.spike.cross.Main")
  )
  .jvmPlatform(
    scalaVersions = Seq(scalaV),
    axisValues    = Nil,
    configure     = _.dependsOn(platformJvm).settings(
      run / fork  := true,
      nativeImage := nativeImageOf("d04-cross").value
    )
  )
  .nativePlatform(
    scalaVersions = Seq(scalaV),
    settings      = Seq(nativeConfig ~= (_.withMode(scala.scalanative.build.Mode.releaseFast)))
  )

/** D0.4, the gap of the family on Scala Native (XR-UI4), measured two ways. `spikeFamilyJson` compiles scala-ee-json
  * and its conformance program from the sibling's sources (read, not changed) for Scala Native; its log is compared with
  * the sibling's golden files. `spikeFamily / familyScan` surveys the JVM jars of the members JMail's upper layers need
  * with the rules of 5.3 (an upper bound: a JVM row may hold code that a Native row would replace).
  */
lazy val spikeFamilyJson = project
  .in(file("spikes/d04-family-json"))
  .enablePlugins(ScalaNativePlugin)
  .settings(
    publish / skip      := true,
    Compile / unmanagedSourceDirectories ++= {
      val sibling = (ThisBuild / baseDirectory).value.getParentFile / "scala-ee-json-mapper"
      // the JVM row's NumbersPlatform (scalajvm) is replaced by the probe's own, see spikes/d04-family-json
      Seq(sibling / "json" / "src" / "main" / "scala",
        sibling / "json-tests" / "src" / "main" / "scala")
    },
    Compile / mainClass := Some("com.anjunar.scalaee.json.conformance.Main"),
    nativeConfig ~= (_.withMode(scala.scalanative.build.Mode.releaseFast))
  )

lazy val familyScan = taskKey[Unit]("D0.4: the family's JVM jars surveyed with the rules of 5.3")

lazy val spikeFamily = project
  .in(file("spikes/d04-family"))
  .settings(
    publish / skip := true,
    libraryDependencies ++= Seq(
      "scala-ee-json", "scala-ee-json-mapper", "scala-ee-property", "scala-ee-property-path", "scala-ee-property-resolution",
      "scala-ee-validation", "scala-ee-reflection-api", "scala-ee-reflection-runtime", "scala-ee-cdi-api",
      "scala-ee-cdi-runtime", "scala-ee-jax-rs-client"
    ).map(a => ("com.anjunar" %% a % familyV).intransitive()),
    familyScan := Def.uncached {
      val log     = streams.value.log
      val out     = (ThisBuild / baseDirectory).value / "target" / "d04" / "family"
      val jars    = update.value.matching(configurationFilter("compile")).filter(_.getName.startsWith("scala-ee-")).distinct.sortBy(_.getName)
      jars.foreach { jar =>
        val name = jar.getName.stripSuffix(".jar")
        val dir  = out / "classes" / name
        IO.delete(dir)
        IO.unzip(jar, dir, new SimpleFilter(_.endsWith(".class")))
        ForbiddenApiScan.run(dir, out / s"$name.txt", log, subject = name, survey = true)
      }
    }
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
  .dependsOn(spi.jvm(scalaV), platformJvm, spiTestkit.jvm(scalaV) % Test)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiLibrarySettings)
  .settings(
    moduleName := "jmail-platform-desktop",
    testSettings,
    Test / fork := true,
    Test / javaOptions += "--enable-native-access=ALL-UNNAMED",
    // The Credential Manager test writes one entry of this user and removes it; only on request.
    Test / javaOptions ++= sys.env.get("JMAIL_TEST_CREDENTIALS").map(v => s"-Djmail.test.credentials=$v").toSeq
  )

// --- Desktop view and application ------------------------------------------------------------------------------------

/** The browser host of this build, for running from sbt; the installed one lies beside JMail.exe (14.4). */
lazy val devBrowserHost: Def.Initialize[String] = Def.setting {
  val name = if (Installers.Os.host == Installers.Os.Windows) "jmail-browser.exe" else "jmail-browser"
  ((ThisBuild / baseDirectory).value / "target" / "native" / "browser" / "out" / name).getAbsolutePath
}

/** The desktop view (12.7): plain JavaFX controls on the view models through the bridge of scala-ee-property, the web
  * area on the browser host, the composer's text in the editor of ember (11.9). Ember and Scala EE UI name OpenJFX 25;
  * the window's 26 wins the resolution, and EmberMountSpec holds them to it.
  */
lazy val uiDesktop = project
  .in(file("modules/ui-desktop"))
  .dependsOn(presentation, browserHost, spiTestkit.jvm(scalaV) % Test)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiLibrarySettings)
  .settings(
    moduleName := "jmail-ui-desktop",
    testSettings,
    libraryDependencies ++= openJfxDependencies ++
      Seq("scala-ee-property-javafx", "scala-ee-ui-core", "scala-ee-ui-javafx", "scala-ee-ui-javafx-controls").map(m => "com.anjunar" %% m % familyV),
    libraryDependencies ++= Seq("fx-document-control", "fx-ribbon", "actions", "icons", "document-formats", "languages")
      .map(m => "com.anjunar" %% s"scala-ee-ui-ember-$m" % emberV),
    // The suites of the composer start the JavaFX toolkit: never in the sbt server.
    Test / fork := true,
    Test / javaOptions ++= Seq("--enable-native-access=ALL-UNNAMED", s"-Djmail.nativeImageLocales=${nativeImageLocales.mkString(",")}"),
    // With the window header, as the program turns it on on Windows and macOS (WindowFrame).
    Test / javaOptions ++= Seq("-Djavafx.enablePreview=true", "-Djavafx.suppressPreviewWarning=true"),
    // The colour tokens, the glyphs and the window icon come from the design (DESIGN.md, appendix B), as generated there: one source.
    Compile / resourceGenerators += Def.task {
      val design = (ThisBuild / baseDirectory).value / "docs" / "design"
      val icons  = (ThisBuild / baseDirectory).value / "packaging" / "icons" / "png"
      val target = (Compile / resourceManaged).value / "com" / "anjunar" / "jmail" / "ui" / "desktop"
      val files = Seq(
        design / "javafx" / "jmail-tokens-light.css" -> target / "jmail-tokens-light.css",
        design / "javafx" / "jmail-tokens-dark.css"  -> target / "jmail-tokens-dark.css",
        design / "icons.json"                        -> target / "icons.json") ++
        // the window icon from the application icon (packaging/icons)
        Seq(16, 32, 48, 64, 256).map(n =>
          icons / s"jmail-$n.png" -> target / s"jmail-$n.png")
      IO.copy(files, CopyOptions().withOverwrite(true))
      files.map(_._2)
    }.taskValue
  )

def jmailExecutable(base: File): File =
  base / "target" / "jmail-image" / (if (Installers.Os.host == Installers.Os.Windows) "JMail.exe" else "JMail")

/** The smoke test of 14.5: the delivered program with `--smoke-test <empty folder>` must end with code 0. */
def smokeTest(executable: File): Unit = {
  val folder = IO.createTemporaryDirectory
  try {
    val exit = scala.sys.process.Process(Seq(executable.getAbsolutePath, "--smoke-test", folder.getAbsolutePath),
      executable.getParentFile, utf8Locale*).!
    if (exit != 0) sys.error(s"The smoke test of $executable failed with code $exit")
  } finally IO.delete(folder)
}

/** The desktop application (14.7): `cdiApplication := true` gathers the beans of every module. */
lazy val appDesktop = project
  .in(file("modules/app-desktop"))
  .dependsOn(uiDesktop, platformDesktop, imap.jvm(scalaV), smtp.jvm(scalaV), sasl.jvm(scalaV), spiTestkit.jvm(scalaV) % Test)
  .enablePlugins(ScalaEeCdiPlugin)
  .configs(NativeImageSupport)
  .settings(
    libraryDependencies ++= Seq(
      "us.hebi.graalvm" % "jfx-static-feature" % "1.1.1"                % NativeImageSupport,
      "us.hebi.graalvm" % "jfx-static-libs"    % s"$openJfxVersion-1" % NativeImageSupport
    ),
    // 14.5 "Native Image", as JCommander: target/jmail-image holds exactly what is shipped. JMail.exe is a GUI program
    // (no console window) with the application icon; the browser host (target/native/browser/out, built by CMake, D0.1)
    // lies beside it, where JMailApp.hostExecutable looks, and the folder is granted to the sandboxed renderers. macOS has
    // no browser host (11.5).
    nativeImageArguments := Def.uncached {
      val _         = cdiValidate.value
      val converter = fileConverter.value
      val staticFx  = update.value.matching(configurationFilter(NativeImageSupport.name))
      val classpath = ((Runtime / fullClasspath).value.map(entry => converter.toPath(entry.data).toFile) ++ staticFx).distinct
        .map(_.getAbsolutePath.replace(java.io.File.separatorChar, '/')).mkString(java.io.File.pathSeparator)
      val base    = (ThisBuild / baseDirectory).value
      val output  = base / "target" / "jmail-image"
      val work    = base / "target" / "jmail-image-build"
      val browser = file(devBrowserHost.value).getParentFile
      val windows = Installers.Os.host == Installers.Os.Windows
      val hosted  = Installers.Os.host != Installers.Os.MacOs
      if (hosted && !file(devBrowserHost.value).isFile) sys.error(s"No browser host in $browser: build native/browser first (README.md)")
      IO.delete(output)
      IO.createDirectory(output)
      IO.createDirectory(work)
      if (hosted) Installers.copyTree(browser, output)
      val windowsOptions =
        if (!windows) Nil
        else {
          val resources = WindowsResources.iconResource(Installers.icon(base, Installers.Os.Windows), work / "jmail.res")
          Seq(
            "-H:NativeLinkerOption=/SUBSYSTEM:WINDOWS",
            "-H:NativeLinkerOption=/ENTRY:mainCRTStartup",
            "-H:NativeLinkerOption=" + resources.getAbsolutePath.replace(java.io.File.separatorChar, '/')
          )
        }
      val arguments = work / "native-image.args"
      IO.writeLines(
        arguments,
        Seq("-march=compatibility", "-H:+UnlockExperimentalVMOptions", "-H:+AddAllCharsets",
          "-H:IncludeLocales=" + nativeImageLocales.mkString(",")) ++
          windowsOptions ++ downcallsAtBuildTime ++ Seq(
          "-H:-UnlockExperimentalVMOptions",
          "-Djava.awt.headless=false",
          "--enable-native-access=ALL-UNNAMED",
          "-cp", "\"" + classpath + "\"",
          "-o", "\"" + (output / "JMail").getAbsolutePath.replace(java.io.File.separatorChar, '/') + "\"",
          (Compile / mainClass).value.get)
      )
      arguments
    },
    // A build machine short of memory runs nativeImageArguments and native-image itself, without sbt beside it, and then
    // sbt with -Djmail.prebuiltNativeImage=true (the macOS job of GitHub Actions).
    if (sys.props.get("jmail.prebuiltNativeImage").contains("true"))
      nativeImage := Def.uncached {
        val executable = jmailExecutable((ThisBuild / baseDirectory).value)
        if (!executable.isFile) sys.error(s"No native image at $executable")
        executable
      }
    else nativeImage := Def.uncached {
      val arguments  = nativeImageArguments.value
      val base       = (ThisBuild / baseDirectory).value
      val executable = jmailExecutable(base)
      val output     = executable.getParentFile
      val windows    = Installers.Os.host == Installers.Os.Windows
      val exit = scala.sys.process.Process(Seq(jdkTool(javaHome.value, "native-image"), "@" + arguments.getAbsolutePath), base, utf8Locale*).!
      if (exit != 0) sys.error(s"Native Image exited with code $exit")
      // the renderers of the browser run in an AppContainer and must read this folder (D0.1, finding 3)
      if (windows) {
        val grant = scala.sys.process.Process(Seq("icacls", output.getAbsolutePath, "/grant", "*S-1-15-2-2:(OI)(CI)(RX)", "/T", "/C", "/Q")).!
        if (grant != 0) sys.error(s"icacls exited with code $grant")
      }
      executable
    },
    // Resources the native image must carry: the styles and glyphs of the design, the window icon and the metadata of
    // the scala-ee family. Class files stay out: only these extensions count.
    Compile / resourceGenerators += Def.task {
      val metadata = (Compile / resourceManaged).value / "META-INF" / "native-image" / "com.anjunar" /
        "jmail-app-desktop" / "reachability-metadata.json"
      val globs = Seq(
        "com/anjunar/**/*.css",
        "com/anjunar/**/*.json",
        "com/anjunar/**/*.png",
        "com/anjunar/**/*.properties",
        "META-INF/com/anjunar/scalaee/**",
        // the ribbon's sheet of ember; its icons and texts are code
        "ember/editor/**/*.css"
      )
      IO.write(metadata, globs.map(glob => s"""    {"glob": "$glob"}""").mkString("{\n  \"resources\": [\n", ",\n", "\n  ]\n}\n"))
      Seq(metadata)
    }.taskValue,
    nativeImageSmoke := Def.uncached {
      smokeTest(nativeImage.value)
    },
    // 14.5 "Installer": after the smoke test passed, the installer of the build system (project/Installers.scala),
    // into target/installer. Signing stays with the owner (3.4).
    installer := Def.uncached {
      val _          = nativeImageSmoke.value
      val executable = nativeImage.value
      Installers.build((ThisBuild / baseDirectory).value, executable.getParentFile, version.value, linuxWindowClass,
        (ThisBuild / baseDirectory).value / "target" / "installer", streams.value.log)
    },

    moduleName          := "jmail-app-desktop",
    cdiApplication      := true,
    reflectionScope     := ReflectionScope.Annotated,
    testSettings,
    libraryDependencies += "com.anjunar" %% "scala-ee-cdi-testkit" % familyV % Test,
    Compile / mainClass := Some("com.anjunar.jmail.app.Main"),
    Compile / run / fork := true,
    Compile / run / javaOptions ++= Seq("--enable-native-access=ALL-UNNAMED", s"-Djmail.browser.host=${devBrowserHost.value}"),
    Test / run / fork    := true,
    Test / run / javaOptions ++= Seq("--enable-native-access=ALL-UNNAMED", s"-Djmail.browser.host=${devBrowserHost.value}")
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
    nativeImage := nativeImageOf("d03-sqlite", Seq("--enable-native-access=ALL-UNNAMED") ++ downcallsAtBuildTime).value
  )

/** D0.3 again, over scala-ee-orm on SQLite (XR-M8): the same million messages as aggregates, saved and loaded by the
  * ORM, the list index and the full text through `Session.rows`. JVM over sqlite-jdbc.
  */
lazy val spikeOrm = project
  .in(file("spikes/d03-orm"))
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    moduleName          := "spike-d03-orm",
    publish / skip      := true,
    cdiLibrarySettings,
    libraryDependencies ++= Seq(
      "com.anjunar" %% "scala-ee-orm-core"        % ormV,
      "com.anjunar" %% "scala-ee-orm-sqlite-jdbc" % ormV
    ),
    Compile / mainClass := Some("com.anjunar.jmail.spike.orm.Main"),
    run / fork          := true,
    run / javaOptions  ++= Seq("--enable-native-access=ALL-UNNAMED", "-Xmx3g")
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
    nativeImageLean     := nativeImageOf("d05-mime-lean", allCharsets = false).value,
    // the scanner's self-test: this spike reads files and prints, which 5.3 forbids in the core
    forbiddenApiCheck   := forbiddenApiScan(selfTest = true).value
  )
