# JMail

An email client for the desktop, written in Scala 3 and JavaFX. It reads and sends mail over IMAP and SMTP, shows HTML mail in a separate, sandboxed Chromium process and ships as a native program without a Java runtime.

![JMail: folders, message list and an HTML message with an attachment](docs/screenshots/inbox-light.png)

Installers for Windows, Linux and macOS are on the [releases page](https://github.com/anjunar/jmail/releases). JMail is developed and used on Windows; the Linux and macOS versions are new and hardly tried.

## Features

**Accounts.** Several IMAP accounts side by side, each with its own SMTP server. Accounts can be added, changed and removed in the program. Passwords are kept in the Windows Credential Manager, in the key ring of the Linux desktop (Secret Service) or in the macOS keychain.

**Local first.** Messages are stored in a local SQLite database with a full-text index. The window reads from there, and changes such as read marks, flags, archiving and deleting take effect at once and go to the server afterwards.

**Safe HTML mail.** HTML messages are shown by Chromium (through the Chromium Embedded Framework) in a process of its own. Scripts do not run, and external images stay blocked until you show them once or trust the sender. On macOS, JMail shows the text of the messages only.

![JMail blocks the external images of a newsletter](docs/screenshots/external-images-blocked.png)

**Composer.** A rich-text editor with lists, tables, links and quotes, or plain text only. Formatted messages are sent as HTML and text. The signature follows the sender. Drafts are saved on the computer while you write, so they survive a crash, and can be saved on the server.

![The composer in the dark theme](docs/screenshots/composer-dark.png)

**Light and dark.** The theme follows the system or is set by hand. In the dark theme, HTML mail can be shown as on paper, dimmed or dark.

![JMail in the dark theme](docs/screenshots/inbox-dark.png)

**16 languages.** English, German, Spanish, French, Italian, Dutch, Polish, Portuguese (Brazil), Swedish, Turkish, Czech, Russian, Ukrainian, Japanese, Korean and Chinese (simplified). JMail follows the language of the system, and falls back to English; another one can be chosen under View > Language. The screenshots show the German version.

### Not there yet

- Signing in with OAuth 2.0. Providers that no longer accept a password or an app password for IMAP do not work yet.
- HTML mail on macOS, Android and iOS. They are planned; [ARCHITECTURE.md](ARCHITECTURE.md) describes the way there.

## Keyboard

| Key | Action |
| --- | --- |
| Ctrl+N | New message |
| Ctrl+R / Ctrl+Shift+R / Ctrl+L | Reply, reply to all, forward |
| Ctrl+Enter | Send (in the composer) |
| F5 | Fetch mail |
| Ctrl+F | Search |
| Ctrl+U / Ctrl+Shift+G | Mark as read or unread, flag |
| Ctrl+E / Delete | Archive, delete |
| Ctrl+Q | Quit |

## How it is built

IMAP, SMTP, MIME and SASL are modules of their own in plain Scala, without Jakarta Mail. The application is built on the [Scala EE](https://docs.anjunar.com/en) family: [CDI](https://github.com/anjunar/scala-ee-cdi) for wiring, [ORM](https://github.com/anjunar/scala-ee-orm) for SQLite, [Property](https://github.com/anjunar/scala-ee-property) for observable state and [Ember](https://github.com/anjunar/scala-ee-ui-ember) as the editor of the composer. GraalVM Native Image compiles it into one executable.

| Folder | Content |
| --- | --- |
| `modules/domain`, `core`, `presentation` | Domain, accounts and synchronization, view models |
| `modules/protocol-*`, `mime` | IMAP, SMTP, SASL and MIME |
| `modules/store`, `state` | Mail database, settings |
| `modules/ui-desktop`, `app-desktop`, `platform-desktop` | JavaFX window, application, integration into Windows, Linux and macOS |
| `modules/browser-host`, `native/browser` | The Chromium process and the connection to it |

The design and its decisions are described in [ARCHITECTURE.md](ARCHITECTURE.md) and [DESIGN.md](DESIGN.md) (both in German).

## Building

Every system builds its own program and installer.

**Windows** needs GraalVM 25.3 (25.0 is not enough), sbt, Visual Studio with the C++ tools for x64 and CMake; the installer also needs WiX Toolset 7. Build the browser process first. In Git Bash, `native/browser/fetch-cef.sh target/native-tools` downloads the CEF distribution, checks it and prints its path:

```powershell
cmake -S native/browser -B target/native/browser -G "Visual Studio 17 2022" -A x64 "-DCEF_ROOT=<path to the CEF distribution>"
cmake --build target/native/browser --config Release
```

| Command | Result |
| --- | --- |
| `sbt --server "appDesktop/run"` | Starts JMail on the JVM |
| `sbt --server "appDesktop/nativeImage"` | Executable and libraries in `target/jmail-image` |
| `sbt --server "appDesktop/installer"` | Native image, smoke test and installer in `target/installer` |

**Linux** (DEB, RPM and tar.gz) needs only Docker, on any system. The container builds the browser process too:

```sh
docker build -t jmail-linux-build packaging/linux
docker run --rm -v "$PWD:/src:ro" -v jmail-linux-cache:/root/.cache -v "$PWD/target/linux:/out" jmail-linux-build
```

**macOS** (DMG) needs GraalVM 25, sbt and the Xcode command line tools. There is no browser process; `sbt --server "appDesktop/installer"` is enough.

The workflow [Installers](.github/workflows/installers.yml) builds all of them on GitHub when it is started by hand or a version tag is pushed.

## License

JMail is available under the [MIT License](LICENSE). The libraries it uses, among them OpenJFX and Chromium, have their own licenses.
