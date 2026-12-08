# D0.5 — MIME gegen die Referenz

Bericht des Durchstichs D0.5 (ARCHITECTURE.md 23.1), Stand 2026-12-08. Prüft Q-M3 (eigene Module in reinem Scala),
A-M6 (alle Zeichensätze im Native Image zu vertretbarer Größe) und A-M15 (Angus Mail taugt als Maßstab). Alle Läufe unter
`LOADRUN.lock` auf den P-Kernen (Affinität `0xFFFF`), Windows 11, GraalVM 25.3.4.1 (JDK 25), Angus Mail 2.0.5.

## Was gebaut ist

| Teil | Inhalt |
| --- | --- |
| `jmail-spi` | Port `Charsets` (dekodieren, kodieren) und `CharsetLabels`: Bezeichnungen aus der Post werden wie bei WHATWG auf einen Zeichensatz abgebildet (ASCII und Latin-1 auf windows-1252, gb2312 auf GBK, ks_c_5601-1987 und euc-kr auf windows-949, tis-620 auf windows-874 …) |
| `jmail-platform-jvm` | `JdkCharsets`: der Port auf `java.nio.charset`, Fehler werden ersetzt, nicht geworfen |
| `jmail-mime` | Der Leser (8.7): Kopfzeilen entfaltet, rohe 8-Bit-Kopfzeilen als UTF-8 oder sonst windows-1252; Encoded Words (RFC 2047) samt Zeichen, die über zwei Wörter geteilt sind; Parameter mit RFC 2231 und mit Encoded Words in Anführungszeichen; Adresslisten mit Gruppen, Kommentaren und veralteter Syntax; Mehrteiler mit eingebetteten Nachrichten und `digest`; Base64 und Quoted-Printable, die reparieren statt abzubrechen; `format=flowed`; feste Grenzen; eine Liste der Mängel. UTF-8, windows-1252 und UTF-7 sind eingebaut, alles andere kommt über den Port. 9 Tests grün auf der JVM und auf Scala Native |
| `spikes/d05-mime` | `Corpus` schreibt das Korpus als Bytes nach `corpus/`. `Main` liest es mit dem eigenen Leser allein (HotSpot und Native Image). `Compare` liest es zusätzlich mit Angus Mail, das nur im Test-Classpath steht, und vergleicht Feld für Feld |

**Das Korpus ist erzeugt, nicht gesammelt**, damit es keine fremde Post enthält. Die 35 Nachrichten decken je eine
Schwierigkeit ab, die im Umlauf ist:

- **Zeichensätze:** ASCII, Latin-1 und Latin-2 in Quoted-Printable, windows-1252 als Latin-1 deklariert, KOI8-R in 8 Bit, Shift_JIS mit Betreff in ISO-2022-JP, ISO-2022-JP in 7 Bit, GB2312, Big5, ks_c_5601-1987, UTF-7, ein unbekannter Zeichensatz, UTF-8 ohne Angabe und UTF-8 als Latin-1 deklariert.
- **Kopfzeilen:** rohes UTF-8 und rohes Latin-1, über Zeilen gefaltete Encoded Words, ein in zwei Wörter geteiltes UTF-8-Zeichen, kaputte Zeilen, ein `Content-Type` mit Kommentar und Großbuchstaben.
- **Adressen:** Anzeigenamen mit Komma, eine leere und eine volle Gruppe, maskierte Anführungszeichen, ein Kommentar als Name, Encoded Words im Namen, eine veraltete Route.
- **Struktur:** `alternative`, `mixed` mit Dateinamen nach RFC 2231 (fortgesetzt) und nach RFC 2047 (wie Outlook sie schreibt), `related` mit eingebettetem Bild, eine weitergeleitete Nachricht, `digest`, `signed`, ein Zustellbericht (`report`), zehn Ebenen Verschachtelung.
- **Kaputtes:** fehlende Schlusszeile, Füllzeichen hinter Grenzzeilen und Zeilen, die nur so ähnlich aussehen, nur LF als Zeilenende, Quoted-Printable und Base64 mit Fehlern.

## Ergebnisse

### Vergleich mit Angus Mail (`compare.txt`, `ours-hotspot.txt`, `angus-view.txt`)

Verglichen werden der Betreff, `From`, `To` und `Cc` dekodiert, der Baum der Teile (Teilnummer wie bei IMAP und Typ) und
je Blatt Disposition, Dateiname und Inhalt: bei Text der dekodierte Text, sonst Länge und CRC der dekodierten Bytes.
Angus Mail ist eingestellt wie ein toleranter Client: `allowutf8`, `decodetext.strict=false`, `decodefilename`,
`parameters.strict=false`, `address.strict=false`, `base64.ignoreerrors`, `ignoreunknownencoding`.

**25 von 35 Nachrichten lesen beide gleich**, darunter alle kaputten Strukturen, die Dateinamen nach RFC 2231 und 2047,
zehn Ebenen Verschachtelung und alle Zeichensätze, die das JDK kennt. **10 Nachrichten weichen in 16 Feldern ab, und in
allen liegt der eigene Leser richtig:**

| Nachricht | Abweichung | Begründung |
| --- | --- | --- |
| 03 | Latin-1 deklariert, windows-1252 gesendet: wir zeigen `„ “ € —`, Angus Steuerzeichen | Browser und WHATWG lesen Latin-1 als windows-1252, weil Absender es so meinen |
| 04 | Ein UTF-8-Zeichen über zwei Encoded Words geteilt: Angus zeigt Ersatzzeichen | RFC 2047 verbietet das, Absender tun es trotzdem. Wir fügen die Bytes benachbarter Wörter gleicher Kodierung vor dem Dekodieren zusammen |
| 11 | UTF-7: Angus lässt den Betreff kodiert und wirft beim Text | Das JDK kennt UTF-7 nicht; der Leser bringt es mit (RFC 2152) |
| 12 | Unbekannter Zeichensatz: Angus wie bei 11 | Wir lesen windows-1252, wie Mail-Programme es tun |
| 14, 30 | Rohe Latin-1-Bytes in Kopfzeilen: Angus zeigt Ersatzzeichen | Wir prüfen erst auf UTF-8, sonst windows-1252. Angus kann nur eines: mit `allowutf8` bricht Latin-1, ohne bricht rohes UTF-8 (Nachricht 13) |
| 19 | `digest`: Angus liest die Teile als `text/plain` | RFC 2046 5.1.5: ohne `Content-Type` ist ein Teil eines Digests `message/rfc822` |
| 26, 35 | UTF-8 ohne Angabe oder als Latin-1 deklariert: Angus zeigt `GrÃ¼Ãe` | Wohlgeformtes UTF-8 mit Bytes über 0x7F wird als UTF-8 gelesen, wenn nichts, ASCII oder Latin-1 deklariert ist; echtes Latin-1 ist in der Praxis nie wohlgeformtes UTF-8 |
| 27 | `format=flowed`: Angus zeigt die umbrochenen Rohzeilen | Angus kennt RFC 3676 nicht. Wir fügen weiche Umbrüche zusammen, beachten `delsp`, Zitattiefe und gestopfte Zeilen und lassen den Signaturtrenner stehen |
| 30 | Veraltete Route `<@r1,@r2:routed@example.org>`: Angus behält sie in der Adresse | RFC 5322 4.4: die Route wird ignoriert |

Der Vergleich hat auch zwei Fehler gefunden, die jetzt behoben sind. Der Standardtyp eines Teils ohne `Content-Type`
trug `charset=us-ascii` und verhinderte so das Erkennen von UTF-8 (Nachricht 26). Und der Korpus selbst hatte
`format=flowed` mit `delsp=yes` falsch geschrieben (Nachricht 27).

### Geschwindigkeit auf HotSpot (`compare.txt`)

| Messung | Eigener Leser | Angus Mail |
| --- | --- | --- |
| Korpus, 35 Nachrichten mit 13 KB: lesen, alle Teile dekodieren, alle Felder | 0,35 ms | 6,4 ms |
| Eine große Nachricht, 26 MB: 2 MB Text in Quoted-Printable, HTML in Base64, zwei Anhänge zu 8 MB in Base64 | 42 ms | 226 ms |

Der eigene Leser ist auf kleinen Nachrichten 18-mal, auf großen 5-mal so schnell. Er hält die Nachricht im Speicher
und dekodiert einen Teil erst, wenn er gebraucht wird. Vor einer Änderung brauchte die große Nachricht 266 ms: Die
Dekoder schrieben in einen `ByteArrayOutputStream`, dessen Sperre je Byte bezahlt wird.

### Im Native Image (`native-image.txt`, A-M6)

| | Mit `-H:+AddAllCharsets` | Ohne |
| --- | --- | --- |
| Größe der ausführbaren Datei | 20,1 MiB | 14,6 MiB |
| davon Code / Heap des Images | 7,2 / 12,5 MiB | 6,8 / 7,4 MiB |
| Verfügbare Zeichensätze | 173 | 6 |
| Von 27 geprüften Bezeichnungen fehlen | keine | 25 (alle außer UTF-16LE/BE) |
| Ansicht des Korpus | Byte für Byte wie auf HotSpot | 7 von 35 Nachrichten verstümmelt (KOI8-R, Shift_JIS, ISO-2022-JP, GB2312, Big5, ks_c_5601-1987, ISO-8859-2) |
| Korpus lesen | 127.000 Nachrichten je Sekunde | 129.000 |

Auf HotSpot sind es 151.000 Nachrichten je Sekunde.

**A-M6 hält.** Alle Zeichensätze kosten 5,5 MiB, fast alles davon Tabellen im Heap des Images, und keine Zeit. Ohne
sie bleiben nur UTF-8, ASCII, Latin-1 und UTF-16. Dann sind Russisch, Japanisch, Chinesisch, Koreanisch und Polnisch
unlesbar. Die Option bleibt gesetzt (14.1).

## Erkenntnisse

1. **Der eigene Leser ist so weit wie die Referenz, an den Rändern weiter.** Wo Angus Mail und der eigene Leser
   abweichen, liegt es an Absendern, die gegen die RFCs schreiben, oder an RFCs, die Angus nicht umsetzt (UTF-7,
   `digest`, `format=flowed`). Q-M3 bestätigt sich für das Lesen.
2. **Angus Mail taugt als Maßstab (A-M15).** Es öffnet jede Nachricht des Korpus und wirft nur bei zwei Texten
   (UTF-7, unbekannter Zeichensatz). Jede Abweichung ließ sich einem Feld zuordnen und begründen. Für den Test braucht
   es Einstellungen, sonst ist es strenger als jeder Client.
3. **Zeichensätze kommen aus drei Quellen.** Die Bezeichnungen der Post sind unzuverlässig, deshalb bildet
   `CharsetLabels` sie zuerst auf das ab, was Absender meinen. UTF-7 gibt es in keiner Plattform. Auf Scala Native,
   also für iOS, gibt es nur die Grundzeichensätze; dort muss der Port die des Systems nutzen (8.7).
4. **Reparaturen sind gezählt, aber nicht vollständig als Mängel gemeldet.** Base64 und Quoted-Printable zählen, was sie
   reparieren (`Decoded.repaired`). Weil der Leser Teile erst bei Bedarf dekodiert, erscheinen diese Reparaturen und der
   Rückfall bei unbekanntem Zeichensatz nicht in der Liste der Mängel der Nachricht. Für die Anzeige reicht das; wenn die
   Oberfläche „Nachricht beschädigt" zeigen soll, muss der Teil den Mangel selbst tragen.

## Offen

- Ein Korpus aus echter Post, lokal und nicht im Repository, sobald es Konten gibt.
- Strömendes Lesen, wie 8.7 es vorsieht: Heute liegt die ganze Nachricht im Speicher; die Teile sind nur Bereiche darin.
- `x-uuencode` ist noch nicht dekodiert, das Schreiben folgt mit SMTP, der Text aus HTML mit dem Volltextindex.
- Der Port `Charsets` für Scala Native und iOS.
- Fuzzing der Codecs (8.10).
- Größe des Volltextindex mit echter Post (aus D0.3).
