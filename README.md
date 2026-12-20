# JMail

An email client for the Windows desktop, written in Scala 3 and JavaFX. It reads and sends mail over IMAP and SMTP, shows HTML mail in a separate, sandboxed Chromium process and ships as a native program without a Java runtime.

![JMail: folders, message list and an HTML message with an attachment](docs/screenshots/inbox-light.png)

JMail is in early development (0.1.0). There is no release to download yet.

## Features

**Accounts.** Several IMAP accounts side by side, each with its own SMTP server. Accounts can be added, changed and removed in the program. Passwords are kept in the Windows Credential Manager.

**Local first.** Messages are stored in a local SQLite database with a full-text index. The window reads from there, and changes such as read marks, flags, archiving and deleting take effect at once and go to the server afterwards.

**Safe HTML mail.** HTML messages are shown by Chromium (through the Chromium Embedded Framework) in a process of its own. Scripts do not run, and external images stay blocked until you show them once or trust the sender.

![JMail blocks the external images of a newsletter](docs/screenshots/external-images-blocked.png)

**Composer.** A rich-text editor with lists, tables, links and quotes, or plain text only. Formatted messages are sent as HTML and text. The signature follows the sender. Drafts are saved on the computer while you write, so they survive a crash, and can be saved on the server.

![The composer in the dark theme](docs/screenshots/composer-dark.png)

**Light and dark.** The theme follows the system or is set by hand. In the dark theme, HTML mail can be shown as on paper, dimmed or dark.

![JMail in the dark theme](docs/screenshots/inbox-dark.png)

**16 languages.** English, German, Spanish, French, Italian, Dutch, Polish, Portuguese (Brazil), Swedish, Turkish, Czech, Russian, Ukrainian, Japanese, Korean and Chinese (simplified). JMail follows the language of the system, and falls back to English; another one can be chosen under View > Language. The screenshots show the German version.

### Not there yet

- Signing in with OAuth 2.0. Providers that no longer accept a password or an app password for IMAP do not work yet.
- Linux, macOS, Android and iOS. They are planned; [ARCHITECTURE.md](ARCHITECTURE.md) describes the way there.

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
| `modules/ui-desktop`, `app-desktop`, `platform-desktop` | JavaFX window, application, Windows integration |
| `modules/browser-host`, `native/browser` | The Chromium process and the connection to it |

The design and its decisions are described in [ARCHITECTURE.md](ARCHITECTURE.md) and [DESIGN.md](DESIGN.md) (both in German).

## Building

> **Note:** JMail cannot be built from a fresh clone at the moment. It needs version `3.5.0-SNAPSHOT` of the Ember editor, which is not published.

Building needs Windows x64, GraalVM 25, sbt, Visual Studio with the C++ tools for x64, CMake and a CEF binary distribution. The installer also needs WiX Toolset 7.

Build the browser process first:

```powershell
cmake -S native/browser -B target/native/browser -G "Visual Studio 17 2022" -A x64 "-DCEF_ROOT=<path to the CEF distribution>"
cmake --build target/native/browser --config Release
```

| Command | Result |
| --- | --- |
| `sbt --server "appDesktop/run"` | Starts JMail on the JVM |
| `sbt --server "appDesktop/nativeImage"` | Executable and libraries in `target/jmail-image` |
| `sbt --server "appDesktop/installer"` | Native image, smoke test and MSI in `target/installer` |

## License

JMail is available under the [MIT License](LICENSE). The libraries it uses, among them OpenJFX and Chromium, have their own licenses.
