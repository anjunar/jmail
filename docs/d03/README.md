# D0.3 — SQLite über FFM, darüber das ORM

Bericht des Durchstichs D0.3 (ARCHITECTURE.md 23.1, Entwurf 0.3), Stand 2026-12-08. Prüft A-M4, die Budgets B-M3 und
B-M6, die Liste aus 12.4 (XR-M3) und, seit Q-M19, wie das ORM auf SQLite aussähe (A-M19, XR-M8). Alle Läufe unter
`LOADRUN.lock` auf den P-Kernen (Affinität `0xFFFF`), Windows 11, GraalVM 25.3.4.1 (JDK 25), SQLite 3.53.4 aus der
`winsqlite3.dll` von Windows. Der eigene SQLite-Quelltext für `jmail_native` (14.2) wartet auf die Freigabe des Downloads.

## Was gebaut ist

| Teil | Inhalt |
| --- | --- |
| `jmail-spi` | Port `SqliteDriver` / `SqliteConnection` / `SqliteStatement` nach 9.2 |
| `jmail-platform-desktop` | `FfmSqliteDriver`: FFM-Downcalls auf die C-API von SQLite (`open_v2`, `prepare_v2`, `bind_*`, `step`, `column_*`, `reset`, `finalize`, `exec`), Zeichenketten als UTF-8 über einen wiederverwendeten Puffer, Fehler als `MailError` (`SQLITE_FULL` als `StorageFull`). Die Handles stehen in `SqliteDowncalls` (Java, `static final`, ohne Zieladresse; die Adresse der Funktion ist das erste Argument), dazu Metadaten für das Native Image. 3 Tests grün (Werte aller Art, Fehler, FTS5) |
| `spikes/d03-sqlite` | `Main`: Bestand nach Anhang B mit einer Million Nachrichten und FTS5 ohne eigenen Inhalt, Messungen. `ListMain`: eine Million Kennungen in einer `ListView`. `OrmForms`: die Anweisungen, die das ORM auf SQLite ausführen würde, von Hand, mit einer Million Aggregaten |

## Ergebnisse

### Bestand und Abfragen (`hotspot.txt`, `native-image.txt`)

Eine Million Nachrichten in einem Ordner: `content`, `entry` und der FTS5-Index über Betreff, Absender und Text
(40 bis 120 Wörter aus einem künstlichen Wortschatz mit Zipf-Verteilung). Aufbau 45 s (22.000 Nachrichten je Sekunde),
765 MB.

| Messung | HotSpot | Native Image | Budget |
| --- | --- | --- | --- |
| Erste Seite (60 Zeilen) nach dem Öffnen | 3,8 ms | 1,0 ms | B-M3: ≤ 300 ms |
| Erste Seite, wiederholt | 0,16 ms | 0,04 ms | |
| Index der Liste, eine Million Kennungen, Zeile für Zeile über FFM | 51 ms | 100 ms | |
| Derselbe Durchlauf ganz in SQLite (keine Zeile kommt heraus) | 46 ms | 76 ms | |
| 50 Zeilen nach Kennung an zufälliger Stelle | 0,21 ms | 0,06 ms | |
| Volltext, erste 50 Treffer (9 Arten von Anfragen) | 0,06 bis 8,8 ms | 0,08 bis 8,6 ms | B-M6: ≤ 200 ms |
| Volltext, neueste zuerst über die `rowid` des Index | 0,06 bis 12 ms | 0,08 bis 11 ms | |
| Volltext nach Rang (`ORDER BY rank`) | bis 767 ms | bis 703 ms | |
| Volltext neueste zuerst über einen Join auf `entry.date` | bis 312 ms | bis 313 ms | |

**A-M4 hält, aber nur mit konstanten Handles.** Der erste Lauf im Native Image brauchte für die Million Zeilen
**4,6 s** statt 51 ms: Die Handles lagen als Felder eines Scala-Objekts vor und waren damit für das Image keine
Konstanten. Jeder Aufruf ging über den allgemeinen Weg für Method Handles, rund 2 µs. Mit `static final`-Handles in
einer Java-Klasse, die das Image beim Bau initialisiert, und der Funktionsadresse als Argument sind es 100 ms, also etwa
12 ns je Downcall. Die Regel gehört in die Bindungen von `jmail_native` (14.2): Handles nur als Konstanten.

**B-M6 hält für erste Treffer.** Die ersten 50 Treffer kommen bei jeder Anfrage in unter 10 ms. Sortiert nach Rang oder
nach Datum über einen Join kostet es bei sehr häufigen Wörtern bis 0,8 s, weil alle Treffer gelesen werden müssen. Die
Abhilfe liefert der Index selbst: Inhalte bekommen ihre `rowid` in der Reihenfolge des Eintreffens, und
`ORDER BY rowid DESC` liefert „neueste zuerst“ ohne Sortieren (unter 12 ms). Die Suche zeigt deshalb zuerst die neuesten
Treffer; der Rang ist eine Option, die nachlädt.

### Die Liste mit einer Million Kennungen (`javafx-list.txt`)

| Variante | Aufbau | Speicher | Rollen (720 Bilder, 600 Sprünge zu je 1.500 Zeilen, 120 zufällige) |
| --- | --- | --- | --- |
| `ListProperty[Long]` mit der Brücke `asObservableList` | 40 ms | +31 MB | Median 16,0 ms, p99 32 ms, ein Bild über 33 ms |
| `FXCollections` mit geschachtelten Kennungen | 35 ms | +28 MB | Median 16,0 ms, p99 32 ms, keines über 33 ms |
| Virtuelle Liste über `Array[Long]` (XR-M3) | 0 ms | 0 MB | Median 16,1 ms, p99 32 ms, eines über 33 ms |

**Die `ListProperty` trägt auf dem Desktop.** Sie rollt wie die einfache Liste von JavaFX, kostet 40 ms und rund 30 MB.
XR-M3 ist für den Desktop nicht nötig; für Android und iOS bleibt die Frage offen (D0.7, D0.8). Die Zeilen kamen
seitenweise per Kennung aus SQLite (64 je Seite), hier noch auf dem FX-Thread.

### Die Formen des ORM auf SQLite (`orm-forms.txt`)

Ein Aggregat `content` mit einer eigenen, geordneten Liste `part`; Kennungen als UUID v7 in 16-Byte-BLOBs, die Wurzel
mit Version. Lesen als JSON-Zeilen wie an der Grenze des ORM (`json_array`, `hex` für Kennungen, Kennungslisten über
`json_each` und `unhex`). Speichern als Folge in `BEGIN IMMEDIATE` … `COMMIT`: Wächter mit `RETURNING`, dann Löschen,
Ändern und Einfügen der Kinder, jedes mit Zählprüfung. Masken als gebundene Wahrheitswerte, ein Text je Tabelle.

| Messung (HotSpot, eine Million Aggregate mit je drei Teilen) | Ergebnis | Budget |
| --- | --- | --- |
| `saveAll` neuer Aggregate in Seiten zu 500 | 14,3 s, **70.000 Aggregate je Sekunde** | B-M4: ≥ 500 je Sekunde |
| Speichern: Wächter, 1 Löschen, 2 Ändern, 1 Einfügen | Median 45 µs, p90 121 µs | |
| Speichern, nur die Version der Wurzel | Median 12 µs | |
| Zwei Ladeschritte für 50 Wurzeln (Wurzeln, dann Teile), JSON gelesen | Median 0,32 ms, p90 0,70 ms | |
| Veraltete Version | `StaleAggregate`, nichts geschrieben | |
| Gefälschte Kennung eines Kindes | `AggregateDamaged`, Version der Wurzel unverändert | |
| Index von einer Million UUIDs als BLOB über FFM | 81 ms | |
| Derselbe Index als Textzeilen (die Grenze des ORM heute) | 208 ms | |
| Derselbe Index als ein JSON-Feld, gelesen mit scala-ee-json | 220 ms | |

**A-M19 hält für Speichern und Laden.** Eine Schreibfolge in einer Transaktion ist eingebettet billig: 45 µs für das
Speichern, für das das ORM auf PostgreSQL über Loopback 205 bis 338 µs misst (ORM 5.5). Die Bedeutung bleibt erhalten:
Wächter, Zählprüfung und Rückrollen ersetzen `error_on_null`. Ein Erstabgleich ist durch den Speicher nicht begrenzt.

**Für den Listenindex braucht das ORM einen schmalen Weg.** Über Textzeilen kostet eine Million Kennungen 2,6-mal so viel
wie über rohe Spalten. Das reicht noch für B-M3, aber es ist der eine Pfad, der Millionen Zeilen trägt. XR-M8 nennt ihn:
eine Spalte von Zahlen oder BLOBs ohne JSON. Mit ganzzahligen Kennungen statt UUIDs wären es 51 ms.

## Erkenntnisse

1. **SQLite über FFM trägt**, im Native Image aber nur mit Handles, die das Image als Konstanten sieht (siehe oben).
2. **Die `winsqlite3.dll` von Windows hat FTS5 und ist aktuell (3.53.4).** Für den Durchstich reichte sie. Laut 14.2 baut
   JMail SQLite trotzdem selbst ein, damit Fassung und Optionen auf allen Plattformen gleich sind.
3. **Volltext zuerst nach `rowid`.** Die Kennungen von Inhalten folgen dem Eintreffen; „neueste zuerst“ kommt dann aus
   dem Index selbst.
4. **Das ORM passt auf SQLite.** Die Bedeutung des Speicherns (Wächter, Zusicherung, alles oder nichts) lässt sich als
   Folge in einer Transaktion halten. Die Ladeformen übertragen sich fast wörtlich (`json_array` statt
   `json_build_array`, `json_each` statt `any($1::uuid[])`). JSON kann in SQLite keine BLOBs tragen: Kennungen gehen als
   `hex` hinaus und über `unhex` hinein.
5. **Die Datenbank ist groß:** 765 MB für eine Million Nachrichten, der größte Teil davon der FTS5-Index über einen
   künstlichen Wortschatz ohne Wiederholungen. Echte Post ist redundanter; gemessen wird das mit einem Korpus in D0.5.

## Offen

- SQLite aus eigenem Quelltext in `jmail_native` (wartet auf die Freigabe des Downloads).
- XR-M8 im ORM bauen und dieselben Messungen über das ORM wiederholen, im Native Image eingeschlossen.
- Die Formen des ORM im Native Image (bisher nur HotSpot).
- Zeilen der Liste im Hintergrund laden statt auf dem FX-Thread; die Liste im Native Image.
- Größe des Index mit echter Post (D0.5).
