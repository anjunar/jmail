# D0.1 — Chromium im JavaFX-Fenster

Bericht des Durchstichs D0.1 (ARCHITECTURE.md 23.1), Stand 2026-12-08. Prüft 11.4 bis 11.8 (Browser-Host als
Nachbarprozess, Kindfenster, Profil `mail`), Anhang A (Rahmenprotokoll) und B-M2.

## Was gebaut ist

| Teil | Inhalt |
| --- | --- |
| `native/browser` | Browser-Host in C++ auf CEF 158.0.7 (Chromium 158.0.8127.108), minimale Windows-Distribution. `bootstrap.exe` von CEF wird zu `jmail-browser.exe`, das unsere `jmail-browser.dll` lädt (Sandbox im Bootstrap, wie CEF es seit 2024 vorsieht). Gebaut mit CMake und MSVC 14.44. |
| `modules/browser-host` | Scala-Seite: Rahmen nach Anhang A (`u32 Länge, u8 Art, u32 Kennung, Nutzlast`, Little Endian, höchstens 1 MiB), `FrameReader` mit Grenzprüfung, `BrowserHostProcess` (ProcessBuilder, stdin/stdout als die zwei Byteströme). Nachrichten als JSON über scala-ee-json. |
| `spikes/d01-browser` | JavaFX-Bühne mit Platzhalter; der Browser wird als Kindfenster (Alloy-Stil, `SetAsChild`) in das HWND der Bühne gesetzt und folgt Position, Größe und Skalierung. Ein Szenario fährt die Fragen unten ab. |

Ablauf: `cmake --build target/native/browser --config Release`, dann `sbt --server "spikeBrowser/run"` (mit
`--interactive` bleibt das Fenster offen).

## Ergebnisse (Lauf vom 2026-12-08, Windows 11, Skalierung 1,0)

| Frage | Ergebnis (JVM) |
| --- | --- |
| Start des Hosts bis `hello` | 141 ms (davon 93 ms im Host bis `OnContextInitialized`); `sandbox: true` |
| `createBrowser` bis `created` | 26 ms |
| Erste Mail sichtbar geladen | 94 ms nach `createBrowser`, 238 ms nach Start des Hosts |
| Nachrichtenwechsel im selben Browser (`loadDocument`, B-M2 ≤ 100 ms) | Median 10 ms (9 bis 11 ms über 10 Wechsel) |
| Skript, `onload`, `onerror` in der Mail | laufen nicht: Titel bleibt „Testmail“ |
| Externe Inhalte mit CSP | kommen gar nicht beim Host an: Chromium blockt sie schon an der CSP (0 Anfragen) |
| Externe Inhalte **ohne** CSP (nur die zweite Schicht) | der Host lehnt alle 5 ab (Stylesheet, Tracker-Bild, http-Bild, SVG-Bild, CSS-Hintergrund) und meldet sie als `resourceDenied`; das iframe wird als Navigation abgefangen |
| Klick auf einen Link | keine Navigation; der Host meldet `navigationRequest` mit `gesture: true`, die Ladung endet mit `ERR_ABORTED` |
| Größenänderung der Bühne | das Kindfenster folgt (956×801 px nach Änderung auf 1400×900) |
| Tastatur | F7 im Browser wird als `keyUnhandled` an die Anwendung gemeldet (Weg für Kürzel aus 11.5) |
| Browser schließen | das JavaFX-Fenster bleibt offen |
| Prozesse | Browser 123 MB, GPU 72 MB, Netzwerk 34 MB, Speicher 17 MB, Renderer 29 bis 57 MB; kein Prozess mit `--no-sandbox` |

`chrome://sandbox` (Profil `web`): Renderer laufen mit `Lockdown` und Integritätsstufe `Untrusted`, GPU mit `Limited`/`Low`.

### Im Native Image ([native-image.txt](native-image.txt))

Die Bühne als Native Image mit statischem JavaFX wie in JCommander (`jfx-static-feature` 1.1.1, `jfx-static-libs`
26.0.2-1; `sbt --server "spikeBrowser/nativeImage"`, 54 MB). Dasselbe Szenario, dieselben Ergebnisse: Skript läuft
nicht, der Host lehnt ohne CSP alle 5 Anfragen ab, der Link wird gemeldet, F7 kommt als `keyUnhandled`, das Fenster
überlebt `closeBrowser`, kein Prozess ohne Sandbox. Das JavaFX-Fenster steht 30 ms nach dem Start des Programms,
`hello` kam nach 417 ms (erster Lauf nach dem Bau, 188 ms davon im Host), die erste Mail nach 546 ms; Nachrichtenwechsel
im Median 10 ms. Prozessstart und Pipes laufen im Image ohne Zutun. Die Bildschirmaufnahme schreibt PNG jetzt ohne AWT;
AWT zieht das statische JavaFX trotzdem herein (`awt.dll` neben dem Programm).

## Erkenntnisse

1. **Die Kindfenster-Variante trägt.** Alloy-Stil mit `SetAsChild` auf das HWND der JavaFX-Bühne funktioniert, folgt der
   Größe und kostet für den Nachrichtenwechsel eine Größenordnung weniger als B-M2 erlaubt. Den zweiten Weg (Off-Screen
   in eine JavaFX-Textur) braucht es für Windows nicht; er bleibt Rückfall für 11.5.
2. **Zwei Schichten wirken je für sich.** CSP allein blockt alles Externe im Renderer; ohne CSP fängt der Host in
   `OnBeforeResourceLoad` alles ab, was nicht `jmail-msg://` ist. JavaScript ist im Profil `mail` aus.
3. **Die Sandbox braucht ein ACL.** Der Renderer läuft als Less-Privileged AppContainer und kann das Programmverzeichnis
   sonst nicht lesen („Zugriff verweigert“). Der Build setzt `icacls <out> /grant *S-1-15-2-2:(OI)(CI)(RX)`; der
   Installer muss das ebenso tun (neu für 20.x).
4. **`DoClose` muss das Fenster selbst zerstören.** CEF schickt sonst `WM_CLOSE` an das oberste Fenster, also an die
   JavaFX-Bühne. Der Host gibt `true` zurück und zerstört nur das eigene Kindfenster.
5. **Zahlen im JSON** kommen von scala-ee-json als ganze Zahl oder Gleitkommazahl; der Host liest beide (HWND als
   Gleitkommazahl verlor sonst den Wert).
6. **Netzwerkdienst ohne Sandbox.** `chrome://sandbox` zeigt den Network Service als „Not Sandboxed“ (Feature
   `NetworkServiceSandbox` aus), ebenso `RendererAppContainer` aus. Das ist CEF-Standard; ob wir es einschalten, ist offen
   (siehe unten).

## Offen

- Skalierung ≠ 1,0 und Wechsel zwischen Monitoren mit verschiedener DPI sind nicht gemessen (Rechner läuft mit 96 dpi).
- `NetworkServiceSandbox` und `RendererAppContainer` einschalten und die Folgen messen.
- Fokus zurück in die Anwendung (`focusLeft` bei Tab am Ende der Seite) ist eingebaut, aber im Szenario nicht ausgelöst.
- Kein Absturztest (Renderer töten, Host töten) und kein Speichertest über viele Nachrichten.
