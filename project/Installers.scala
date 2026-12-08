import sbt.*
import java.nio.file.{Files, Paths}
import scala.sys.process.Process

/** Installers of the native image that `nativeImage` builds (ARCHITECTURE 14.5). There is no Java runtime in any of them: each
  * system ships its own native executable, built and packaged on that system.
  *   - Windows: an MSI with WiX Toolset 7 (`wix build`) from `packaging/windows/JMail.wxs`: the whole folder of the
  *     native image (JMail.exe, the browser host jmail-browser.exe with CEF and its locales, 11.3) and the Visual C++
  *     runtime beside it. The installer grants the folder to the sandboxed renderers (D0.1, finding 3).
  * Only Windows is built and tried so far (Windows first); macOS and Linux follow JCommander and still lack the host.
  *   - macOS: `JMail.app` in a DMG (`hdiutil`), signed ad hoc where `codesign` exists.
  *   - Linux: a DEB (`dpkg-deb`) and/or an RPM (`rpmbuild`), as the system's tools allow, into `/opt/jmail` with a
  *     menu entry and the icon in the hicolor theme.
  * The icon is `packaging/icons` in each system's format.
  */
object Installers {
  sealed trait Os
  object Os {
    case object Windows extends Os
    case object MacOs   extends Os
    case object Linux   extends Os
    def host: Os = {
      val name = sys.props("os.name").toLowerCase(java.util.Locale.ROOT)
      if (name.startsWith("windows")) Windows else if (name.startsWith("mac")) MacOs else Linux
    }
  }

  private val Description = "Mail client"

  /** The application icon in the format of `os`. */
  def icon(base: File, os: Os): File = os match {
    case Os.Windows => base / "packaging" / "icons" / "jmail.ico"
    case Os.MacOs   => base / "packaging" / "icons" / "jmail.icns"
    case Os.Linux   => base / "packaging" / "icons" / "png" / "jmail-256.png"
  }

  /** The version installers carry: digits and dots of the build's version ("0.1.0-SNAPSHOT" → "0.1.0");
    * `-Djmail.packageVersion=…` overrides it.
    */
  def packageVersion(version: String): String =
    sys.props.getOrElse("jmail.packageVersion", version.takeWhile(c => c.isDigit || c == '.').stripSuffix("."))

  /** Builds the installer of the host system from `image`, the folder of the native image, into `dest`. */
  def build(base: File, image: File, version: String, dest: File, log: Logger): Seq[File] = {
    val os    = Os.host
    val stage = base / "target" / "installer-stage"
    IO.delete(Seq(dest, stage))
    IO.createDirectory(dest)
    val v = packageVersion(version)
    os match {
      case Os.Windows => Seq(windowsMsi(base, image, v, stage, dest, log))
      case Os.MacOs   => Seq(macDmg(base, image, v, stage, dest, log))
      case Os.Linux =>
        val built = Seq(
          Option.when(onPath("dpkg-deb"))(linuxDeb(linuxTree(base, image, stage / "deb"), v, stage, dest, log)),
          Option.when(onPath("rpmbuild"))(linuxRpm(linuxTree(base, image, stage / "rpm-root"), v, stage, dest, log))
        ).flatten
        if (built.isEmpty) sys.error("Neither dpkg-deb nor rpmbuild is installed: no Linux package can be built.")
        built
    }
  }

  private def onPath(tool: String): Boolean =
    sys.env.getOrElse("PATH", "").split(java.io.File.pathSeparator).exists(dir => new File(dir, tool).canExecute)

  private def run(command: Seq[String], dir: File, log: Logger): Unit = {
    log.info(command.mkString(" "))
    val exit = Process(command, dir).!
    if (exit != 0) sys.error(s"${command.head} exited with code $exit")
  }

  /** The files of the native image that are shipped: the executable and the libraries beside it. */
  private def shipped(image: File, os: Os): Seq[File] = {
    val files = Option(image.listFiles()).toSeq.flatten.filter(_.isFile)
    files.filter { file =>
      val name = file.getName
      os match {
        case Os.Windows => name.endsWith(".exe") || name.endsWith(".dll")
        case Os.MacOs   => name == "JMail" || name.endsWith(".dylib")
        case Os.Linux   => name == "JMail" || name.endsWith(".so") || name.contains(".so.")
      }
    }
  }

  /** Everything below `image`, with its folders. */
  private def copyTree(image: File, dir: File): Unit =
    IO.copy(Path.allSubpaths(image).filter(_._1.isFile).map { case (file, relative) => file -> dir / relative }.toSeq,
      CopyOptions().withOverwrite(true))

  private def copyInto(files: Seq[File], dir: File): Unit = {
    IO.createDirectory(dir)
    files.foreach { file =>
      val target = dir / file.getName
      IO.copyFile(file, target)
      if (file.canExecute) target.setExecutable(true, false)
    }
  }

  // --- Windows ---

  /** WiX Toolset 7: `wix build` with the UI extension; the staged folder is harvested by the source's `Files`. */
  private def windowsMsi(base: File, image: File, version: String, stage: File, dest: File, log: Logger): File = {
    val app = stage / "JMail"
    copyTree(image, app)
    copyInto(visualCppRuntime(log), app)
    val wix    = sys.env.get("WIX").map(dir => new File(dir, "bin/wix.exe")).filter(_.isFile).map(_.getAbsolutePath).getOrElse("wix")
    val source = base / "packaging" / "windows" / "JMail.wxs"
    val msi    = dest / s"JMail-$version-x64.msi"
    run(
      Seq(
        wix, "build", source.getAbsolutePath,
        "-arch", "x64",
        "-ext", "WixToolset.UI.wixext",
        "-ext", "WixToolset.Util.wixext",
        "-d", s"Version=$version",
        "-d", s"AppDir=${app.getAbsolutePath}",
        "-d", s"PackagingDir=${(base / "packaging").getAbsolutePath}",
        "-o", msi.getAbsolutePath
      ),
      base,
      log
    )
    // WiX writes the symbols next to the package; the installer is the MSI alone.
    IO.delete((dest * "*.wixpdb").get())
    msi
  }

  /** The Visual C++ runtime the native image links against (`vcruntime140`, `msvcp140`), installed beside the program,
    * as Microsoft allows for these redistributable files, so that a Windows without the Visual C++ Redistributable runs
    * it. Taken from the newest Visual Studio's `VC\Redist\MSVC\…\x64\Microsoft.VC14*.CRT`.
    */
  private def visualCppRuntime(log: Logger): Seq[File] = {
    val names = Seq("vcruntime140.dll", "vcruntime140_1.dll", "msvcp140.dll")
    // System.getenv: Windows names environment variables without regard to case, `sys.env` does not.
    val roots = Seq("ProgramFiles", "ProgramFiles(x86)").flatMap(name => Option(System.getenv(name))).distinct.map(dir => file(dir) / "Microsoft Visual Studio")
    val folders = for {
      root    <- roots if root.isDirectory
      release <- Option(root.listFiles()).toSeq.flatten
      edition <- Option(release.listFiles()).toSeq.flatten
      msvc     = edition / "VC" / "Redist" / "MSVC"
      version <- Option(msvc.listFiles()).toSeq.flatten
      crt     <- Option((version / "x64").listFiles()).toSeq.flatten if crt.getName.matches("Microsoft\\.VC14\\d\\.CRT")
    } yield crt
    val newest = folders.filter(dir => names.forall(name => (dir / name).isFile)).sortBy(_.getParentFile.getParentFile.getName).lastOption
    newest match {
      case Some(dir) =>
        log.info(s"Visual C++ runtime from $dir")
        names.map(dir / _)
      case None =>
        log.warn("No Visual C++ runtime found in a Visual Studio installation: the MSI needs the Visual C++ Redistributable on the target system.")
        Nil
    }
  }

  // --- macOS ---

  private def macDmg(base: File, image: File, version: String, stage: File, dest: File, log: Logger): File = {
    val volume   = stage / "dmg"
    val bundle   = volume / "JMail.app"
    val contents = bundle / "Contents"
    copyInto(shipped(image, Os.MacOs), contents / "MacOS")
    IO.copyFile(icon(base, Os.MacOs), contents / "Resources" / "jmail.icns")
    IO.write(contents / "Info.plist", infoPlist(version))
    IO.write(contents / "PkgInfo", "APPL????")
    if (onPath("codesign")) run(Seq("codesign", "--force", "--deep", "--sign", "-", bundle.getAbsolutePath), stage, log)
    Files.createSymbolicLink((volume / "Applications").toPath, Paths.get("/Applications"))
    val dmg = dest / s"JMail-$version.dmg"
    run(
      Seq("hdiutil", "create", "-volname", "JMail", "-srcfolder", volume.getAbsolutePath, "-ov", "-format", "UDZO", dmg.getAbsolutePath),
      stage,
      log
    )
    dmg
  }

  private def infoPlist(version: String): String =
    s"""<?xml version="1.0" encoding="UTF-8"?>
       |<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
       |<plist version="1.0">
       |<dict>
       |  <key>CFBundleDevelopmentRegion</key><string>en</string>
       |  <key>CFBundleExecutable</key><string>JMail</string>
       |  <key>CFBundleIconFile</key><string>jmail.icns</string>
       |  <key>CFBundleIdentifier</key><string>com.anjunar.jmail</string>
       |  <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
       |  <key>CFBundleName</key><string>JMail</string>
       |  <key>CFBundleDisplayName</key><string>JMail</string>
       |  <key>CFBundlePackageType</key><string>APPL</string>
       |  <key>CFBundleShortVersionString</key><string>$version</string>
       |  <key>CFBundleVersion</key><string>$version</string>
       |  <key>LSApplicationCategoryType</key><string>public.app-category.productivity</string>
       |  <key>LSMinimumSystemVersion</key><string>11.0</string>
       |  <key>NSHighResolutionCapable</key><true/>
       |</dict>
       |</plist>
       |""".stripMargin

  // --- Linux ---

  /** The installed tree: the program in /opt/jmail, `jmail` on the PATH, a menu entry and the icons. */
  private def linuxTree(base: File, image: File, root: File): File = {
    copyInto(shipped(image, Os.Linux), root / "opt" / "jmail")
    IO.createDirectory(root / "usr" / "bin")
    Files.createSymbolicLink((root / "usr" / "bin" / "jmail").toPath, Paths.get("/opt/jmail/JMail"))
    IO.write(
      root / "usr" / "share" / "applications" / "jmail.desktop",
      s"""[Desktop Entry]
         |Type=Application
         |Name=JMail
         |Comment=$Description
         |Exec=/opt/jmail/JMail
         |Icon=jmail
         |Terminal=false
         |Categories=Network;Email;Office;
         |""".stripMargin
    )
    Seq(16, 24, 32, 48, 64, 128, 256, 512).foreach { size =>
      IO.copyFile(
        base / "packaging" / "icons" / "png" / s"jmail-$size.png",
        root / "usr" / "share" / "icons" / "hicolor" / s"${size}x$size" / "apps" / "jmail.png"
      )
    }
    root
  }

  private def machine: String = sys.props("os.arch") match {
    case "amd64" | "x86_64"  => "x86_64"
    case "aarch64" | "arm64" => "aarch64"
    case other               => other
  }

  private def linuxDeb(tree: File, version: String, stage: File, dest: File, log: Logger): File = {
    val arch = machine match {
      case "x86_64"  => "amd64"
      case "aarch64" => "arm64"
      case other     => other
    }
    val sizeKb = (Path.allSubpaths(tree).map(_._1).filter(_.isFile).map(_.length).sum + 1023) / 1024
    IO.write(
      tree / "DEBIAN" / "control",
      s"""Package: jmail
         |Version: $version
         |Section: mail
         |Priority: optional
         |Architecture: $arch
         |Maintainer: Anjunar
         |Installed-Size: $sizeKb
         |Depends: libgtk-3-0t64 | libgtk-3-0, libgl1, libxtst6, libxxf86vm1, libfreetype6, libfontconfig1
         |Description: $Description
         | JMail is a mail client, delivered as a native executable.
         |""".stripMargin
    )
    val deb = dest / s"jmail_${version}_$arch.deb"
    run(Seq("dpkg-deb", "--build", "--root-owner-group", tree.getAbsolutePath, deb.getAbsolutePath), stage, log)
    deb
  }

  private def linuxRpm(root: File, version: String, stage: File, dest: File, log: Logger): File = {
    val top  = stage / "rpm"
    val spec = top / "SPECS" / "jmail.spec"
    IO.write(
      spec,
      s"""Name: jmail
         |Version: $version
         |Release: 1
         |Summary: $Description
         |License: Proprietary
         |BuildArch: $machine
         |AutoReqProv: no
         |Requires: gtk3, mesa-libGL, libXtst, libXxf86vm, freetype, fontconfig
         |%global debug_package %{nil}
         |%global __os_install_post %{nil}
         |
         |%description
         |JMail is a mail client, delivered as a native executable.
         |
         |%install
         |cp -a ${root.getAbsolutePath}/. %{buildroot}/
         |
         |%files
         |/opt/jmail
         |/usr/bin/jmail
         |/usr/share/applications/jmail.desktop
         |/usr/share/icons/hicolor/*/apps/jmail.png
         |""".stripMargin
    )
    run(
      Seq("rpmbuild", "-bb", "--define", s"_topdir ${top.getAbsolutePath}", "--define", s"_rpmdir ${dest.getAbsolutePath}", spec.getAbsolutePath),
      stage,
      log
    )
    val rpms = (dest ** "*.rpm").get()
    rpms.headOption.getOrElse(sys.error("rpmbuild wrote no .rpm"))
  }
}
