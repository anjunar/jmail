# D0.4 — Querbau

Bericht des Durchstichs D0.4 (ARCHITECTURE.md 23.1), Stand 2026-12-08. Fragt: Stimmt die Liste aus 5.3? Wie groß ist die
Lücke der Familie auf Scala Native (A-M8, Q-M13, XR-UI4)? Alle Läufe unter `LOADRUN.lock` auf den P-Kernen (Affinität
`0xFFFF`), Windows 11, GraalVM 25.3.4.1 (JDK 25), Scala Native 0.5.13 mit LLVM, Scala.js 1.23.

## Was gebaut ist

| Teil | Inhalt |
| --- | --- |
| `forbiddenApiCheck` | Die Regeln aus 5.3 als Prüfung der Class-Dateien jedes geteilten Moduls (JVM-Zeile), nach dem Muster der Familie: `project/ClassFileScan.java` aus dem JSON Mapper, `project/ForbiddenApiScan.scala` mit der Liste von JMail. Mit Selbsttest: Der Spike von D0.5 muss Verstöße zeigen, sonst schlägt die Prüfung fehl |
| `spikes/d04-cross` | Das Konformitätsprogramm des Kerns (5.4): die geskriptete IMAP-Sitzung und das Codec-Korpus aus D0.2 und alle 35 Nachrichten des MIME-Korpus aus D0.5 als ein Protokoll, auf HotSpot, im Native Image und auf Scala Native |
| `spikes/d04-family-json` | `scala-ee-json` und sein Konformitätsprogramm, aus den Quellen des Geschwisters (nur gelesen) für Scala Native übersetzt; das Protokoll gegen die Golden-Files des Geschwisters |
| `spikes/d04-family` | `familyScan`: die JVM-Jars der Familienmitglieder, die JMails obere Schichten brauchen, mit denselben Regeln durchgesehen |
| `DomainSpec` | Drei Tests der Domäne, die auf der JVM, auf Scala Native und auf Scala.js laufen |

## Ergebnisse

### Die Regeln aus 5.3 (`forbidden-api/`)

Alle fünf geteilten Module (`domain`, `spi`, `spi-testkit`, `mime`, `protocol-imap`) bestehen. Beim ersten Lauf fand die
Prüfung einen Verstoß: `Flowed.join` im MIME-Leser zerlegte Zeilen mit `String.split("\r?\n")`, also mit einem regulären
Ausdruck. Er ist jetzt von Hand geschrieben.

Die Liste aus 5.3 stimmt. Zwei Dinge kommen dazu:

- **Reguläre Ausdrücke verstecken sich in Methoden von `String`** (`split`, `replaceAll`, `replaceFirst`, `matches`). Die
  Prüfung sieht deshalb auch diese Methoden an, nicht nur das Paket `java.util.regex`.
- **`java.util.zip` braucht auf Scala Native die C-Bibliothek zlib.** Der erste Link des Konformitätsprogramms scheiterte an
  `zlib.h`, weil es eine CRC-32 aus `java.util.zip` nahm. Auf iOS gehört zlib zum System, unter Windows fehlt es der
  Werkzeugkette. Für den Kern heißt das: keine Kompression über `java.util.zip` ohne Port (wichtig, falls IMAP
  `COMPRESS=DEFLATE` kommt).

### Ein Protokoll auf drei Laufzeiten (`protocol-hotspot.txt`, `protocol-scala-native.diff`)

| Laufzeit | Programm | Protokoll | MIME-Korpus lesen und dekodieren |
| --- | --- | --- | --- |
| HotSpot | | Bezug | 224.000 Nachrichten je Sekunde |
| Native Image | 20,6 MiB | Byte für Byte gleich | 229.000 |
| Scala Native (`releaseFast`) | 3,3 MiB | IMAP ganz gleich; MIME bis auf 7 von 35 Nachrichten gleich | 129.000 |

Die 7 abweichenden Nachrichten sind genau die mit Zeichensätzen jenseits von UTF-8, ASCII, Latin-1 und UTF-16 (KOI8-R,
Shift_JIS, ISO-2022-JP, GB2312, Big5, ks_c_5601-1987, ISO-8859-2). Die Laufzeitbibliothek von Scala Native hat sie nicht,
also fällt der Leser auf windows-1252 zurück. Das bestätigt die Annahme in 5.3: Der Port `Charsets` muss auf iOS die
Umwandlungen des Systems nutzen. Alles andere, also Struktur, Kopfzeilen, Adressen, Kodierungen, `format=flowed` und
die IMAP-Sitzung, ist auf allen drei Laufzeiten gleich.

### Domäne auf Scala.js

`DomainSpec` läuft auf der JVM, auf Scala Native und auf Scala.js grün (3 Tests je Laufzeit).

### Die Lücke der Familie (`json-scala-native*.log`, `family-scan/`)

**`scala-ee-json` läuft auf Scala Native.** Aus den Quellen des Geschwisters übersetzt, linkt es ohne Änderung. Sein
Konformitätsprogramm gibt 9 von 11 Abschnitten gleich den Golden-Files aus. Die beiden anderen (`doubles`,
`round-trips`) weichen ab, weil die JVM-Zeile die kürzesten Ziffern von `Double.toString` des JDK nimmt. Auf Scala Native
liefert `Double.toString` nicht die kürzeste Form (`1e23` wird `9.999999999999999e+22`). Mit einer eigenen Plattformdatei,
die den gemeinsamen Referenz-Algorithmus `Numbers.exactDouble` nimmt (eine Zeile), sind **alle 11 Abschnitte gleich**.
Für eine Scala-Native-Zeile von `scala-ee-json` reicht also diese eine Datei.

Die übrigen Mitglieder sind nur über ihre JVM-Jars durchgesehen. Das ist eine obere Grenze: Eine JVM-Zeile darf Code
enthalten, den eine Native-Zeile ersetzt. Zur Eichung: Reflection und CDI haben schon Native-Zeilen und zeigen trotzdem
Funde (ein `lazy val` in einem Makro-Helfer, der nur beim Übersetzen läuft; den Executor mit virtuellen Threads in der
Plattformdatei der JVM).

| Mitglied | Funde | Was sie bedeuten |
| --- | --- | --- |
| `scala-ee-json` | 0 | Bereit (siehe oben) |
| `scala-ee-property`, `-path`, `-resolution` | 0 | Native-Zeile im Build vorhanden, nicht veröffentlicht (XR-UI1) |
| `scala-ee-json-mapper` | 1 | `replaceAll` im Schema-Schreiber; JMail braucht keine Schemata. Hängt an Reflection mit seinem Compiler-Plugin, das auf Scala Native noch nicht geprüft ist |
| `scala-ee-validation` | 53 | Reguläre Ausdrücke in den Validatoren für E-Mail, URL, Domäne und `@Pattern`; `lazy val` in drei Klassen der Laufzeit. Scala Native hat `java.util.regex`, aber eine eigene Umsetzung; ob sie dieselben Muster gleich auswertet, ist offen |
| `scala-ee-jax-rs-client` | 62 | Alle in der JDK-Engine (Sockets, TLS, HTTP); auf Android und iOS braucht es eine Engine (XR-UI3) |
| `scala-ee-cdi-runtime` | 1 | Executor mit virtuellen Threads in der JVM-Plattformdatei; Native-Zeile vorhanden |
| `scala-ee-reflection-api` | 10 | `lazy val` im Makro-Helfer, nur beim Übersetzen; Native-Zeile vorhanden |

**Die Lücke ist kleiner als gedacht.** Für `jmail-state` (JSON Mapper, Property) fehlen eine Datei in `scala-ee-json`, die
Veröffentlichung von Property und eine Native-Zeile des Mappers mit dem Plugin von Reflection. Validation ist die größte
Baustelle, weil seine Prüfungen auf regulären Ausdrücken beruhen.

## Erkenntnisse

1. **Der Kern ist querbaufähig.** Domäne, MIME und IMAP geben auf drei Laufzeiten dasselbe Protokoll aus, bis auf die
   Zeichensätze, die über den Port kommen müssen. Das Native Image ist Byte für Byte gleich mit HotSpot.
2. **Die Regeln aus 5.3 sind jetzt maschinell geprüft** und haben gleich beim ersten Lauf einen Fehler gefunden.
3. **Scala Native ist kleiner, aber langsamer:** 3,3 statt 20,6 MiB, beim Lesen von MIME etwa 58 % des Tempos.
4. **XR-UI4 lässt sich zerlegen:** `scala-ee-json` zuerst (eine Datei), dann Property veröffentlichen, dann der Mapper mit
   dem Plugin von Reflection, Validation zuletzt.

## Offen

- `jmail-store` auf Scala Native, sobald das ORM SQLite kann (XR-M8).
- Der Port `Charsets` auf iOS über die Umwandlungen des Systems (D0.8).
- Der Mapper und Validation probeweise auf Scala Native übersetzen; dazu braucht es das Compiler-Plugin von Reflection
  im Probe-Build.
- Der Scan gegen das API-Level 26 von Android (5.3) wartet auf D0.7.
