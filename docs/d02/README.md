# D0.2 — IMAP in drei Laufzeiten

Bericht des Durchstichs D0.2 (ARCHITECTURE.md 23.1), Stand 2026-12-08. Prüft Q-M3 (eigene Protokollmodule), A-M5, A-M8 und
die Client-Seite von B-M4.

## Was gebaut ist

| Modul | Inhalt | Laufzeiten |
| --- | --- | --- |
| `jmail-domain` | `MailError`-ADT, `Cancel`, Werte aus Abschnitt 7 | JVM, Scala Native, Scala.js |
| `jmail-spi` | Port `TransportConnector` / `Transport` (13.2) | JVM, Scala Native |
| `jmail-spi-testkit` | `ScriptedTransport`: geskripteter Server im Speicher, gibt Bytes in beliebig kleinen Stücken aus | JVM, Scala Native |
| `jmail-protocol-imap` | `ResponseFramer` (Zeilen und Literale, feste Grenzen), `ResponseParser` (handgeschrieben, ohne Regex), `CommandEncoder` (quoted, synchronisierende Literale, `LITERAL+`), modifiziertes UTF-7, `ImapSession` (Begrüßung, CAPABILITY, STARTTLS mit Schutz gegen nachgeschobene Bytes, LOGIN, LIST, SELECT/EXAMINE, FETCH/UID FETCH, ENVELOPE, LOGOUT) | JVM, Scala Native |
| `jmail-platform-jvm` | `JsseTransportConnector`: TLS 1.3/1.2, Hostnamenprüfung, Fehler als `MailError` | JVM |
| `spikes/d02-imap` | Konformitätsprogramm, Durchsatzmessung, Live-Verbindung | JVM, Native Image, Scala Native |

Die Tests (`imap/test`, `imapNative/test`) laufen auf HotSpot und auf Scala Native grün (9 von 9).

## Ergebnisse

**1. Gleiches Protokoll auf allen drei Laufzeiten.** Der Konformitätsteil (geskriptete Dovecot-Sitzung in 7-Byte-Stücken,
22 Korpus-Antworten echter Server, 5 Grenzfälle, modifiziertes UTF-7) ist auf HotSpot, im Native Image und auf Scala Native
Zeile für Zeile identisch: [hotspot.txt](hotspot.txt), [native-image.txt](native-image.txt), [scala-native.txt](scala-native.txt).
Damit ist A-M8 für `domain`, `spi` und `protocol-imap` bestätigt: Der Kern linkt auf Scala Native ohne Änderung. Nötig war
nur, auf `Locale` zu verzichten (ASCII-Großschreibung im Codec).

**2. Durchsatz des Codecs** (20.000 FETCH-Antworten mit ENVELOPE und Header-Literal, 8,9 MB):

| Laufzeit | Antworten je Sekunde |
| --- | --- |
| HotSpot 25 | ~670.000 |
| Native Image (GraalVM 25.3, `-march=compatibility`) | ~290.000 |
| Scala Native 0.5.13, `releaseFast` | ~230.000 |
| Scala Native 0.5.13, Debug | ~65.000 |

B-M4 verlangt 500 Kopfdatensätze je Sekunde. Der Codec ist damit um mehr als zwei Größenordnungen schneller als das Budget;
begrenzen wird das Netz, nicht der Parser.

**3. TLS im Native Image.** Das Image verbindet sich mit implizitem TLS (TLS 1.3) zu Gmail, Outlook und GMX, prüft die Kette
gegen die eingebauten Wurzeln und den Hostnamen und spricht CAPABILITY/LOGOUT ([Gmail](native-image-live-gmail.txt),
[Outlook](native-image-live-outlook.txt), [GMX](native-image-live-gmx.txt)). Verbindung samt Handshake: 58 bis 68 ms. Es wurde
nicht angemeldet. Beobachtet: Outlook meldet `LOGINDISABLED` (nur OAuth), Gmail `AUTH=XOAUTH2 AUTH=OAUTHBEARER`, GMX
`LITERAL-` statt `LITERAL+`.

**4. Größe.** Das Native Image des Durchstichs mit `-H:+AddAllCharsets` und den Locales `de,en` ist 37,6 MB groß.

## Was offen ist

* **A-M5 (Vertrauensspeicher des Systems).** Das Image nutzt die beim Build eingefrorenen Wurzeln des JDK. Die Prüfung gegen den
  Windows-Speicher braucht `jmail_native` (`jmn_trust_evaluate`) und ist noch nicht gebaut.
* **Ein echter Server mit Anmeldung.** Ohne Docker und WSL auf dieser Maschine gibt es keinen lokalen Dovecot. Die Messung von
  B-M4 einschließlich Netz geht mit `d02-imap --live <host> 993 <user>` und dem Passwort in `JMAIL_IMAP_PASSWORD` gegen ein
  Postfach des Eigentümers (App-Passwort, z. B. GMX); Outlook und Gmail brauchen OAuth (D0.6).
* **Vergleich mit Angus Mail** (8.10) gehört zu D0.5 und ist nicht Teil dieses Durchstichs.
* **Transport auf Scala Native.** Der Kern läuft dort, ein TLS-Transport fehlt (D0.8, C-Shim auf die Netzwerk-API von iOS).

## Bewertung

Der eigene Stapel trägt (Q-M3, P2): Ein Codec in reinem Scala mit festen Grenzen läuft unverändert auf allen drei Laufzeiten,
schnell genug, und die Sitzung kommt mit Literalen, Fortsetzungen und STARTTLS zurecht. Das Risiko R-M2 liegt nicht im Parsen,
sondern in Abgleich und Server-Eigenheiten; die sind Gegenstand der Phasen 1 und 2.

## Wiederholen

```powershell
$env:LLVM_BIN = 'C:/Program Files/LLVM/bin'
sbt --server "imap/test" "imapNative/test" "spikeImap/run" "spikeImapNative/run" "spikeImap/nativeImage"
target\native-image\d02-imap\d02-imap.exe --live imap.gmx.net 993
```
