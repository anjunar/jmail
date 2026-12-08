# D0.3 über Scala EE ORM (XR-M8)

Wiederholung von D0.3 (README.md daneben) über das ORM, das seit XR-M8 SQLite kann. Stand 2026-12-08, HotSpot (JDK 25),
SQLite 3.54.1 aus `sqlite-jdbc` 3.54.1.0 mit FTS5, ein Lauf unter `LOADRUN.lock` auf den P-Kernen. Code:
`spikes/d03-orm` (`sbt "spikeOrm/run --rows 1000000"`).

Gebaut gegen eine private Kopie des ORM-Stands `6f458f9` (1.1.0-SNAPSHOT), veröffentlicht in ein Dateiverzeichnis im
Scratchpad und eingebunden über eine nicht eingecheckte `local-orm.sbt`. Das lokale Ivy-Repo und das ORM-Repo selbst
blieben unberührt. Sobald die ORM-Session 1.1.0-SNAPSHOT lokal veröffentlicht, entfällt die Datei.

## Aufbau

Die Million Nachrichten wie im ersten Lauf, jetzt als Aggregate des ORM: `Content` mit einer geordneten Liste von drei
`Part`, `Entry` mit Verweisen auf Ordner und Inhalt, Kennungen als UUID v7 (Text), jede Wurzel mit Version. Dazu in
SQL, was das ORM nicht abbildet: der Listenindex `entry_list (folder_id, date desc, id desc)` und der FTS5-Index ohne
eigenen Inhalt. Je Seite von 500 Nachrichten eine Transaktion: `saveAll` der Inhalte, `saveAll` der Exemplare, eine
`insert … select … from json_each(?)` in den Volltext.

## Ergebnisse (eine Million)

| Messung | Über das ORM | Erster Lauf (FFM, von Hand) | Budget |
| --- | --- | --- | --- |
| Aufbau, je Sekunde | 8.560 Nachrichten (117 s) | 22.000 | B-M4: ≥ 500 |
| Größe | 1,79 GB | 765 MB | |
| Erste Seite (60 Zeilen, `Session.rows`) nach dem Öffnen | 6,0 ms | 3,8 ms | B-M3: ≤ 300 ms |
| Erste Seite, wiederholt | 0,56 ms | 0,16 ms | |
| Listenindex, eine Million Kennungen über `Session.rows` (ein JSON-Objekt je Zeile) | 868 ms | | |
| Derselbe Index über die Quelle (erste Spalte als Text) | 416 ms | 208 ms (Text) | |
| Derselbe Index als ein JSON-Feld (`json_group_array`) | 323 ms | 220 ms | |
| Derselbe Durchlauf ganz in SQLite | 170 ms | 46 ms (Zahlen) | |
| 50 Zeilen nach Kennung an zufälliger Stelle | 0,81 ms | 0,21 ms | |
| Volltext, erste 50 neueste Treffer, neun Anfragen | 0,5 bis 1,5 ms, Präfix `faan*` 120 ms | 0,06 bis 12 ms | B-M6: ≤ 200 ms |
| Laden: 50 Exemplare, ihre Inhalte, deren Teile (3 Ladeschritte) | Median 1,5 ms | 0,32 ms (2 Schritte) | |
| Speichern: 1 Teil gelöscht, 2 geändert, 1 neu, Version geprüft | Median 0,55 ms | 45 µs | |
| Speichern: eine Spalte der Wurzel | Median 0,28 ms | 12 µs | |
| Veraltete Version | `StaleAggregate`, nichts geschrieben | dasselbe | |

Der Plan des Listenindex ist `SEARCH entry USING COVERING INDEX entry_list (folder_id=?)`: die Liste kommt aus dem
Index allein.

## Erkenntnisse

1. **A-M19 hält.** Alle Budgets halten mit großem Abstand. Das ORM kostet gegenüber dem Handbetrieb einen Faktor 3 bis
   20 je Vorgang, bleibt aber unter einer Millisekunde. Ein Erstabgleich schreibt 8.500 Nachrichten je Sekunde; der
   Server liefert weit weniger.
2. **Ohne Index auf der Besitzerspalte ist das Laden von Teilen langsam.** Das ORM legt auf SQLite keinen Index für
   die Besitzerspalte einer eigenen Liste an (`part.content_id`). Ein Ladeschritt der Teile las deshalb die ganze
   Tabelle: 290 ms schon bei 20.000 Nachrichten. Mit `part_owner (content_id, position)` sind es 0,7 ms. JMail legt den
   Index selbst an (`Schema`, Schritt 1). **Rückmeldung an das ORM:** Index für die Besitzerspalte auch auf SQLite
   ableiten (auf PostgreSQL deckt ihn der aufschiebbare Unique-Schlüssel `(owner, position)` ab, den SQLite weglässt).
3. **`@Index` reicht für die Liste nicht.** Zusammengesetzte und absteigende Indizes sind im ORM nicht ausdrückbar.
   JMail legt sie als eigenen Migrationsschritt an. Der DDL-Manager des ORM würde sie als Abweichung zählen; JMail
   schaltet seine Prüfung der Live-Tabellen deshalb ab (`checkLive = false`). **Rückmeldung an das ORM:** Indizes über
   mehrere Spalten mit Richtung am Aggregat, oder eine Liste geduldeter Fremdindizes für die Prüfung.
4. **Der eine Pfad mit Millionen Zeilen braucht weiter einen schmalen Weg.** `Session.rows` liefert je Zeile ein
   JSON-Objekt: 868 ms für eine Million Kennungen. Eine einzige Zeile mit `json_group_array` halbiert das (323 ms) und
   genügt B-M3, wenn sie im Hintergrund läuft. Phase 1 lädt die Liste ohnehin in Fenstern (die neuesten 100, mehr auf
   Anfrage); der ganze Index wird erst mit der virtuellen Liste (12.4) gebraucht. XR-M8 nennt den schmalen Weg
   weiterhin als Wunsch.
5. **Die Datenbank ist mehr als doppelt so groß** (1,79 GB statt 765 MB): UUIDs als Text in Schlüsseln, Fremdschlüsseln
   und Indizes, die Zeitpunkte als Text, die Version je Wurzel, die Teile als eigene Zeilen mit eigener UUID. Für echte
   Post zu messen; Hebel wären UUIDs als 16-Byte-BLOB im SQLite-Dialekt des ORM und Zahlen statt Text für Zeitpunkte
   (JMail speichert Daten bereits als Millisekunden).
6. **Präfixsuche über sehr häufige Silben kostet** (`faan*`: 120 ms), bleibt aber unter B-M6.
7. **CDI:** Ein Bean, dessen Trait Kontextfunktionen nimmt (`read[A](body: Session ?=> A)`), bekommt keinen
   Client-Proxy. Der Store ist deshalb `@Singleton`.

## Offen

- Dieselben Messungen im Native Image (sqlite-jdbc lädt laut ORM-Bericht auch dort).
- JMails eigener FFM-Treiber hinter `ConnectionSource` des ORM, statt sqlite-jdbc.
- Größe mit echter Post.
