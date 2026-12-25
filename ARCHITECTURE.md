# Architektur: `JMail`

Mail-Client für den Desktop, für Android und für iOS, geschrieben in **Scala 3** auf der **Scala-EE-Familie**. Auf dem Desktop läuft JMail als **GraalVM Native Image** und bringt **Chrome** in Gestalt von Chromium als eingebetteten Browser mit. Dieses Dokument ist ein **Neuentwurf**: Der Ordner `jmail` ist leer, es gibt keinen Bestand, auf den Rücksicht zu nehmen wäre.

| | |
| --- | --- |
| **Stand** | Entwurf 0.6 vom 2026-12-15. Die Durchstiche D0.1, D0.2, D0.4 und D0.5 sind gelaufen, D0.3 bis auf die Messung über das ORM (`docs/d01` bis `docs/d05`). Sieben Grundsatzfragen hat der Eigentümer am 2026-12-08 entschieden (24.3), am 2026-12-15 dazu den Wirt des Verfassers auf dem Desktop: ember läuft dort in JavaFX (11.9); was nicht als **[D]** markiert ist, ist ein Vorschlag. |
| **Auftrag** | Zwei Nachrichten des Eigentümers vom 2026-12-08: (1) ein Architekturdokument für einen Mail-Client auf `scala-ee-*`, der später als Native Image mit der GraalVM läuft und Chrome als Browser integriert; (2) der Client soll auch auf iOS und Android laufen, Scala EE UI wird beide unterstützen. |
| **Grundlage** | Gelesen am 2026-12-08: `HANDOVER.md` (Stand 2026-12-07) und `RELEASE-1.0.md` (2026-12-08) im Wurzelordner; README, Guides und Architekturdokumente der neun `scala-ee-*`-Projekte, vor allem Scala EE UI, Draft 0.12 (Abschnitte 4, 5, 14, 15, 21, 22); `jcommander` (`ARCHITECTURE.md`, `HANDOVER.md`, `build.sbt`) als Vorbild einer Native-Image-Anwendung auf der Familie; `scalajs-ember` (README). Dazu die Webseiten im Abschnitt „Quellen". |
| **Root-Package** | `com.anjunar.jmail` (Q-M14) |
| **Sprache** | Deutsch, wie das Architekturdokument von JCommander. Die Familie selbst schreibt englisch; eine englische Fassung entsteht auf Wunsch (Q-M15). |

## Lesehinweis

Die Marken sind die der Geschwisterdokumente, damit sich beides nebeneinander lesen lässt.

| Marke | Bedeutung |
| --- | --- |
| **[R]** | Anforderung: der Auftrag des Eigentümers vom 2026-12-08 oder eine Regel der Familie |
| **[D]** | Entschieden: eine Entscheidung des Eigentümers. Für JMail steht sie mit Datum und Begründung in 24.3, für ein Geschwisterprojekt mit Fundstelle |
| **[P]** | Vorschlag dieses Dokuments. Spätere Abschnitte bauen darauf als Arbeitsannahme |
| **[A]** | Annahme: Darauf ist entworfen, geprüft ist sie nicht. Abschnitt 24.2 nennt den Durchstich, der sie prüft |
| **[Q-M*n*]** | Frage an den Eigentümer, mit Optionen und Empfehlung (24.3) |
| **(doc)** | Am 2026-12-08 in einem Dokument oder im Quelltext des genannten Projekts gelesen |
| **(web)** | Am 2026-12-08 im Web nachgelesen; die Quelle steht im Abschnitt „Quellen" |
| **(k)** | Allgemeines Wissen, nicht erneut nachgelesen. Kein Beleg |

Kennungen tragen den Buchstaben M: Q-M (Fragen), A-M (Annahmen), R-M (Risiken), B-M (Budgets), XR-M (Anforderungen an Geschwisterprojekte), D0.*n* (Durchstiche der Phase 0). Kennungen wie Q-UI8, XR-UI3 oder A-UI10 gehören zu Scala EE UI und werden von dort zitiert.

Code-Blöcke sind Skizzen: Sie zeigen Zuschnitt und Verantwortung, keine endgültigen Signaturen.

## Inhalt

| Teil | Abschnitte |
| --- | --- |
| **Überblick** | 1 Kurzfassung · 2 Eckdaten & Leitprinzipien · 3 Ausgangslage · 4 Funktionsumfang |
| **Aufbau** | 5 Laufzeiten & Plattformen · 6 Bausteine & Modulgrenzen · 7 Domäne |
| **Mail** | 8 Protokolle · 9 Lokaler Speicher · 10 Synchronisation & Operationen |
| **Browser und Oberfläche** | 11 Eingebetteter Browser · 12 Oberfläche |
| **Plattformen** | 13 Plattform-Ports & Backends · 14 Desktop: Native Image, native Bibliotheken, Auslieferung · 15 Android · 16 iOS |
| **Querschnitt** | 17 Sicherheit & Datenschutz · 18 Querschnitt · 19 Build & Repository · 20 Teststrategie · 21 Budgets |
| **Weg** | 22 Erweiterungen an den Bibliotheken · 23 Stufenplan · 24 Risiken, Annahmen, offene Fragen |
| **Anhänge** | A Browser-Host-Protokoll · B Datenbankschema · C Verworfene Wege · Quellen · Änderungsprotokoll |

| Wer wissen will, … | liest |
| --- | --- |
| was zu entscheiden ist | 1 und 24.3 |
| wie Chrome in den Client kommt | 11, 14.3 und Anhang A |
| wie Post geholt, gespeichert und gesendet wird | 7 bis 10 |
| was auf Android und iOS anders ist | 5, 15 und 16 |
| was als Nächstes zu tun ist | 23 |

---

## 1. Kurzfassung

JMail in zwölf Sätzen:

1. **Drei Laufzeiten, ein Kern** **[P]**. Der Desktop läuft als GraalVM Native Image, Android auf ART, iOS als Scala-Native-Bibliothek in einer Xcode-Anwendung. Domäne, Protokolle, Speicher, Synchronisation, Anwendungsdienste und View-Models sind ein gemeinsamer Kern, der für die JVM und für Scala Native gebaut wird. Was eine Laufzeit nicht kann, steht hinter einem Port (Abschnitte 5, 13).
2. **Der Zuschnitt ist der von JCommander** **[P]**: Ports und Adapter, Modulgrenzen als Classpath-Grenzen, CDI als einziger Verdrahtungsmechanismus, Reflection zur Build-Zeit, Property als einziges reaktives Modell, native Bibliothek über FFM mit reiner C-ABI. Was dort für das Native Image bewiesen ist, wird übernommen und nicht neu erfunden (Abschnitt 3.3).
3. **Die Oberfläche ist Scala EE UI, je Plattform nativ** **[R]**: JavaFX auf dem Desktop, das `View`-System unter Android, UIKit unter iOS. Ein gemeinsames Präsentationsmodul trägt die View-Models, je Plattform gibt es ein dünnes View-Modul. So verlangt es Scala EE UI selbst (dort Abschnitt 4) (doc).
4. **Chrome heißt auf dem Desktop: Chromium über CEF, in einem eigenen Prozess** **[D]** (Q-M1). Google Chrome selbst lässt sich nicht als Bibliothek einbetten; eingebettet wird Chromium, die offene Grundlage von Chrome, über das Chromium Embedded Framework. Der Browser läuft als Nachbarprozess `jmail-browser` mit vollständiger Sandbox und spricht mit JMail über ein versioniertes Protokoll auf einer Pipe. Seit CEF M138 gibt es die Windows-Sandbox nur noch, wenn CEFs eigenes Startprogramm den Client als DLL lädt (web); ein Native Image kann das nicht sein. Der eigene Prozess ist deshalb keine Stilfrage, sondern die Bedingung dafür, feindliche HTML-Post in einer Sandbox zu zeigen (Abschnitt 11.4).
5. **Mobil ist die Web-Engine die des Systems** **[D]** (Q-M6). Unter Android ist das die System-WebView, die aus Chromium gebaut ist (k). Unter iOS ist es WKWebView auf WebKit: Apple lässt dort keine andere Engine zu, auch Chrome für iOS läuft auf WebKit (k). „Chrome als Browser" ist auf iOS deshalb nicht erfüllbar; das Dokument sagt es hier offen.
6. **Die Web-Engine hat drei Rollen mit drei getrennten Profilen** **[P]**: `mail` zeigt fremde HTML-Post ohne Skripte, ohne Cookies und ohne Netz; `app` trägt auf Android und iOS den Verfasser, eine eigene Scala.js-Anwendung auf `scala-ee-ui-ember` (früher `scalajs-ember`); `web` sind echte Browser-Tabs für Links (zunächst nur Desktop). Die Profile teilen nichts (Abschnitt 11.1). Auf dem Desktop läuft der Verfasser ohne Web-Engine: ember in JavaFX **[D]** (11.9).
7. **Sicherheit der HTML-Post wird in der Engine durchgesetzt, nicht im Text** **[P]**: kein Skript, jede Ressourcenanfrage wird abgefangen, Navigation wird abgefangen, dazu eine Content Security Policy. Ein Bereinigen des HTML ist die zweite Verteidigungslinie, nicht die erste (Abschnitt 11.8).
8. **Lokal zuerst** **[P]**. Die Oberfläche liest ausschließlich aus dem lokalen Bestand: einer SQLite-Datenbank mit Volltextindex und einer Blob-Ablage für Inhalte. SQLite gibt es auf allen drei Laufzeiten; ein schmaler Treiber-Port verbirgt, wie man es erreicht. Darüber liegt das ORM der Familie, `scala-ee-orm`, das dafür SQLite als zweites Ziel bekommt **[D]** (Q-M19, Abschnitt 9).
9. **Die Mail-Protokolle sind eigene Module in reinem Scala** **[D]** (Q-M3): IMAP, SMTP-Submission, MIME und SASL, ohne Reflection und ohne Fremdbibliothek, für JVM und Scala Native. Der Grund ist iOS: Dort gibt es keine JVM, also kein Jakarta Mail. Zwei verschiedene Protokollstapel hinter einem Port würden die heikelste Logik des Clients, den Abgleich, doppelt ausprägen. Angus Mail, die Referenz für Jakarta Mail, dient auf der JVM als Vergleichsmaßstab in den Tests, so wie die Familie sich an Weld, Undertow, RESTEasy und Hibernate Validator misst (Abschnitt 8).
10. **Jede Benutzeraktion ist eine Operation in einem Protokoll** **[P]**: Sie wirkt sofort lokal, wird in die Warteschlange geschrieben und später gegen den Server ausgeführt. Dadurch arbeitet JMail ohne Netz, und der Abgleich bleibt unterbrechbar, was mobile Hintergrundfenster von wenigen Sekunden verlangen (Abschnitt 10).
11. **Angemeldet wird über OAuth 2.0 im Systembrowser, nie im eingebetteten** **[P]**. Google sperrt die Anmeldung aus CEF-basierten eingebetteten Ansichten und verweist auf den Systembrowser (web). Auf dem Desktop nimmt ein kurzlebiger Loopback-Empfänger auf `scala-ee-http` die Antwort entgegen. Bei Google und Microsoft wird JMail vom Eigentümer registriert **[D]** (Q-M9). Geheimnisse liegen im Schlüsselspeicher des Betriebssystems (Abschnitt 8.6).
12. **Die Reihenfolge folgt dem, was es gibt** **[D]** (Q-M8). Windows-Desktop zuerst, denn dafür ist alles vorhanden. Android und iOS folgen den Phasen UI6 und UI7 von Scala EE UI, deren Machbarkeitsstudien S3 und S4 noch nicht gelaufen sind (doc). Der Kern wird trotzdem von Anfang an für Scala Native mitgebaut, weil sich diese Disziplin nicht nachrüsten lässt (Abschnitt 23).

**Was der Eigentümer am 2026-12-08 entschieden hat** **[D]** (24.3):

| | Frage | Entscheidung | Begründung des Eigentümers |
| --- | --- | --- | --- |
| Q-M1 | Wie kommt Chrome in den Desktop-Client? | Chromium über CEF im eigenen Prozess mit Sandbox | Sicherheit |
| Q-M3 | Woher kommen IMAP, SMTP und MIME? | Eigene Module in reinem Scala; Angus Mail nur als Maßstab im Test | Unabhängigkeit |
| Q-M5 | Wie wird HTML-Post verfasst? | Eine Web-Komponente mit ember auf allen Plattformen | Wiederverwendbarkeit |
| Q-M6 | Welche Web-Engine nutzen Android und iOS? | Die des Systems: WebView unter Android, WKWebView unter iOS | Kompatibilität |
| Q-M8 | In welcher Reihenfolge kommen die Plattformen? | Windows zuerst, dann Android, dann iOS; Linux und macOS danach | Produktivität |
| Q-M9 | Wer registriert JMail bei Google und Microsoft für OAuth? | Der Eigentümer, mit eigener Registrierung | Benutzerfreundlichkeit |

Zwölf weitere Fragen sind offen und haben je eine Empfehlung (24.3). Keine davon hält die Durchstiche der Phase 0 auf.

**Was nicht bekannt ist.** Ob sich ein Chromium-Fenster eines fremden Prozesses sauber in ein JavaFX-Fenster setzen lässt (D0.1). Wie viel Arbeit ein eigener IMAP- und MIME-Stapel bis zur Alltagstauglichkeit ist (D0.2, D0.5). Alles über Android und iOS, was erst ein laufendes Programm zeigt, denn UI6 und UI7 sind nicht gebaut (doc). Wie groß die Lücke der Familie auf Scala Native wirklich ist (A-UI19, doc). Ob sich Zertifikate im Native Image gegen den Vertrauensspeicher des Betriebssystems prüfen lassen statt gegen die Wurzeln, die der Build eingefroren hat (D0.2).

---

## 2. Eckdaten & Leitprinzipien

| Eigenschaft | Festlegung |
| --- | --- |
| **Root-Package** | `com.anjunar.jmail` |
| **Build** | sbt `2.1.2`, Scala `3.9.0`, JDK 25 und GraalVM 25, wie die Familie (doc). Multi-Projekt-Build mit Projektmatrix für JVM, Scala Native und Scala.js; die Modulgrenzen erzwingen die Schichten (Abschnitt 6) |
| **Plattformen** | Desktop: Windows x64 zuerst, danach Linux x64/AArch64 und macOS AArch64. Das sind die Plattformen, für die FFM im Native Image dokumentiert ist (web). Android ab API 26 (A-UI9). iOS auf arm64 (A-UI15) |
| **Laufzeiten** | Desktop: GraalVM Native Image. Android: ART. iOS: Scala Native. Web-Teile: Scala.js in der Web-Engine |
| **Oberfläche** | Scala EE UI: `scala-ee-ui-javafx*` (Desktop), `scala-ee-ui-android*` (UI6), `scala-ee-ui-ios` (UI7), `scala-ee-ui-browser` für den Verfasser |
| **Komposition** | `scala-ee-cdi` als einziger Verdrahtungsmechanismus, zur Build-Zeit geprüft (`cdiValidate`) |
| **Metadaten** | `scala-ee-reflection` (`reflectionScope := ReflectionScope.Annotated`); keine Laufzeit-Reflection, keine zur Laufzeit geladenen Plug-ins |
| **Reaktives Modell** | `scala-ee-property` für alles Beobachtbare unterhalb der Oberfläche |
| **Zustand** | Einstellungen und Sitzung in `config.json` über `scala-ee-json-mapper`. Postdaten in SQLite und einer Blob-Ablage |
| **Protokolle** | IMAP, SMTP-Submission, MIME, SASL als eigene Module. JMAP später über den JAX-RS-Client der Familie |
| **Browser** | Desktop: Chromium über CEF im eigenen Prozess. Android: System-WebView. iOS: WKWebView |
| **Nativer Code** | Desktop: `jmail_native` (C++20, C-ABI, FFM, nur Downcalls) und `jmail-browser` (C++ auf CEF). iOS: ein kleiner C-Shim. Android: keiner |
| **Auslieferung** | Desktop: Native Image mit Installer (MSI, später DMG, DEB/RPM), wie JCommander. Android: APK/AAB. iOS: App-Bundle aus Xcode |
| **Sprachen** | 16, wie JCommander: Englisch, Deutsch, Spanisch, Französisch, Italienisch, Niederländisch, Polnisch, Portugiesisch (Brasilien), Schwedisch, Türkisch, Tschechisch, Russisch, Ukrainisch, Japanisch, Koreanisch, Chinesisch (vereinfacht) (12.9) |

### Leitprinzipien

1. **Kern ohne Technik.** Domäne, Protokolle, Anwendungskern und View-Models kennen weder ein UI-Toolkit noch ein Betriebssystem noch eine Fremdbibliothek. Die Grenze ist eine sbt-Modulgrenze: Was nicht auf dem Classpath liegt, lässt sich nicht importieren.
2. **Ein Kern für drei Laufzeiten.** Geteilter Code verwendet nur, was es im Native Image, auf ART und auf Scala Native gibt. Der Build prüft das, nicht das Review (Abschnitt 5.3).
3. **Ports und Adapter.** Alles, was der Kern von außen braucht (Netz, Speicher, Schlüssel, Benachrichtigung, Hintergrundlauf, Web-Engine), ist ein Trait in `jmail-spi`. Implementierungen sind CDI-Beans in Plattformmodulen.
4. **Ein Kompositionsmechanismus.** Verdrahtet wird über CDI. Erweiterungspunkte sind `Instance[T]`-Injektionen: Wer ein Protokoll, ein Backend oder einen Befehlssatz hinzufügt, schreibt eine Bean und ändert keine bestehende Klasse.
5. **Lokal zuerst.** Die Oberfläche fragt nie den Server. Sie liest den lokalen Bestand und reiht Absichten ein.
6. **Alles Langlaufende ist abbrechbar und setzt wieder auf.** Der UI-Thread blockiert nie. Jede Hintergrundarbeit trägt ein Abbruch-Token und hinterlässt nach jedem Schritt einen gespeicherten Stand, von dem der nächste Lauf weitermacht.
7. **Fremder Inhalt ist feindlich.** Eine Mail und ein Mailserver dürfen JMail nichts anhaben: Parser mit festen Grenzen, speichersichere Sprache für alles, was fremde Bytes liest, Darstellung nur in der Sandbox.
8. **Der Browser ist ein Nachbar, kein Organ.** Chromium läuft neben JMail, nicht darin. Stürzt er ab, lebt der Mail-Client weiter; wird er aktualisiert, bleibt das Native Image unberührt.
9. **Ein Befehlsmodell.** Tastatur, Menü, Symbolleiste, Kontextmenü, Wischgeste und Benachrichtigungsaktion lösen dieselben Befehle aus. Die Tastenbelegung ist Daten, kein Code.
10. **Ein reaktives Modell.** Alles Beobachtbare unterhalb der Oberfläche ist `scala-ee-property`. Große Listen sind Werte aus dem Speicher, Formulare sind Property-Objekte (Abschnitt 12.4).
11. **Native Mittel statt Nachbauten.** Schlüsselspeicher, Benachrichtigungen, Anmeldung im Systembrowser, Hintergrundplanung und Widgets kommen vom Betriebssystem.
12. **Build-Zeit vor Laufzeit.** CDI-Auflösung, Reflection-Metadaten und FFM-Signaturen entstehen beim Build. Fehler in der Verdrahtung brechen den Build.
13. **Messen vor Behaupten.** Jede riskante Annahme hat einen Durchstich (Phase 0). Ein Konformitätsprogramm druckt auf jeder Laufzeit dasselbe Protokoll, und die eigenen Protokollmodule werden gegen eine Referenz verglichen, wie es die Familie hält.

### Begriffe

| Begriff | Bedeutung |
| --- | --- |
| **Konto** | Ein Postfach bei einem Anbieter mit seinen Zugangsdaten und Servern |
| **Identität** | Absender eines Kontos: Name, Adresse, Signatur, Antwortadresse. Ein Konto hat eine oder mehrere |
| **Ordner** | Postfachordner mit einer Rolle: Eingang, Entwürfe, Gesendet, Archiv, Papierkorb, Spam oder keine |
| **Inhalt** | Eine Nachricht als unveränderliche Bytefolge mit ihren Teilen. Jeder Inhalt ist einmal gespeichert |
| **Exemplar** | Das Vorkommen eines Inhalts in einem Ordner, mit Kennzeichen (gelesen, markiert …). Derselbe Inhalt kann mehrere Exemplare haben |
| **Unterhaltung** | Nachrichten, die über `References` und `In-Reply-To` zusammengehören |
| **Backend** | Implementierung eines Ports. Ein *Mail-Backend* spricht ein Protokoll, ein *Plattform-Backend* ein Betriebssystem |
| **Operation** | Eine eingereihte Benutzeraktion: kennzeichnen, verschieben, löschen, ablegen, senden |
| **Web-Engine** | Die Browsertechnik einer Plattform: CEF, System-WebView, WKWebView |
| **Profil** | Abgeschotteter Zustand der Web-Engine für eine Rolle: `mail`, `app`, `web` |
| **Browser-Host** | Der Prozess `jmail-browser` auf dem Desktop, der Chromium enthält |
| **Brücke** | `scala-ee-property-javafx`: die einzige Verbindung zwischen Property und JavaFX, wie bei JCommander |
| **Host-Brücke** | Der Nachrichtenkanal zwischen dem Verfasser in der Web-Engine und JMail |
| **Durchstich** | Wegwerf-Experiment der Phase 0, das eine Annahme prüft und einen Bericht hinterlässt |

---

## 3. Ausgangslage

### 3.1 Was die Familie heute trägt

Stand nach `HANDOVER.md` und `RELEASE-1.0.md` (doc). „Erwartet" heißt: Scala EE UI nimmt es an und prüft es in seiner Machbarkeitsstudie S3 (A-UI10).

| Mitglied | Stand | Rolle in JMail | Desktop (Native Image) | Android (ART) | iOS (Scala Native) |
| --- | --- | --- | --- | --- | --- |
| **Reflection** | 1.0.0 getaggt | Metadaten für CDI, Mapper, Validation, Befehle, Backend-Auswahl | ja | erwartet | ja |
| **CDI** | C0 bis C6 fertig | Verdrahtung aller Dienste und Backends | ja | erwartet; asynchrone Beobachter brauchen einen Executor ohne virtuelle Threads (XR-UI2) | ja |
| **Property** mit Pfaden und Resolution | Kern fertig | Zustandsbaum, View-Models, Formularobjekte | ja | erwartet | linkt und läuft, ist aber nicht veröffentlicht (XR-UI1) |
| **Property-JavaFX** | Teil von 1.0 | Brücke zu den JavaFX-Controls | ja | entfällt | entfällt |
| **Validation** | V1 bis V5 fertig | Kontoeinrichtung, Empfängerprüfung, Einstellungen | ja | erwartet | keine Zeile (XR-UI4); reguläre Ausdrücke in vier Validatoren und `lazy val` in drei Klassen (D0.4) |
| **JSON, JSON Mapper** | J0 bis J7 fertig, API eingefroren | `config.json`, Anbieterdaten, OAuth- und JMAP-Dokumente, Browser-Host-Protokoll, Host-Brücke | ja | erwartet | keine Zeile (XR-UI4). `scala-ee-json` linkt aus seinen Quellen und gibt mit einer eigenen Plattformdatei alle 11 Golden-Files gleich aus (D0.4) |
| **JAX-RS-Client** | fertig | OAuth-Token-Endpunkte, Autokonfiguration, Update-Manifest; später JMAP | ja, auf dem HTTP-Client des JDK | braucht eine Engine (XR-UI3) | braucht eine Engine (XR-UI3) |
| **HTTP und Servlet** | S0 bis S7 fertig | Nur Desktop: der Loopback-Empfänger der OAuth-Anmeldung auf `scala-ee-http` | ja | entfällt | entfällt |
| **ORM** | Phasen 1 bis 5 fertig, nur PostgreSQL 19 (doc) | Der lokale Speicher auf SQLite, sobald das ORM dieses Ziel hat (Q-M19, XR-M8) | ja, nach XR-M8 | ja, nach XR-M8 und D0.7 | nach XR-M8 und XR-M4 |
| **JAX-RS-Server, Property Policy** | RS0 bis RS5; PP1 bis PP3 | Im Client keine. Erst in einem optionalen Begleitdienst für Push (Phase 9) | entfällt | entfällt | entfällt |
| **UI** | UI0 bis UI5 und UI8 fertig, 1.0 vorbereitet | Die Oberfläche | `javafx*` ja; JCommander läuft damit als Native Image | UI6 nicht gebaut, S3 nicht gelaufen | UI7 nicht gebaut, S4 nicht gelaufen |
| **scala-ee-ui-ember** (bis 2026-12-15 `scalajs-ember`; kein Mitglied) | 1.0.4; auf Scala EE UI als Patch aus UI8; wird für JavaFX vorbereitet und erweitert (Stand 2026-12-15) | Verfasser für HTML-Post | in JavaFX **[D]** | über WebView | über WKWebView |

### 3.2 Befunde

* **Ein Mail-Client ist eine Client-Anwendung.** Die serverseitigen Mitglieder (Servlet-Container, JAX-RS-Server, Policy) haben darin keine tragende Rolle. Der Auftrag „mit scala-ee-*" ist dort erfüllt, wo die Familie dem Client dient: Reflection, CDI, Property, Validation, JSON Mapper, JAX-RS-Client, UI, das ORM für den lokalen Speicher, dazu `scala-ee-http` für die Anmeldung. Wer die Server-Mitglieder im Produkt sehen will, bekommt sie mit dem Begleitdienst (Q-M10).
* **Das ORM kommt mit SQLite auf das Gerät.** Es bildet Aggregate heute nur auf PostgreSQL 19 ab und nutzt dessen Eigenheiten: eine schreibende Anweisung mit CTEs je Speichern, `jsonb_to_recordset`, `error_on_null` (doc). Ein Client braucht eine eingebettete Datenbank. Entwurf 0.2 hatte deshalb einen eigenen Speicher vorgesehen; der Eigentümer hat am 2026-12-08 entschieden, dass JMail das ORM nutzt und das ORM dafür angepasst wird (Q-M19). Was es braucht, steht in 9.2 und XR-M8.
* **Android und iOS stehen noch nicht.** Scala EE UI nennt beide „feasible in principle and unproven in practice"; ihre Backends sind nach 1.0 als experimentelle Zeilen geplant, die Machbarkeitsstudien S3 (Android) und S4 (iOS) sind nicht gelaufen, und für iOS fehlt dem Eigentümer bisher ein Mac (Q-UI7) (doc). JMail kann diese Plattformen vorbereiten, aber nicht vor Scala EE UI betreten.
* **Auf Scala Native fehlt der Familie ein Teil.** Validation und JSON Mapper haben dort keine Zeile, der JAX-RS-Client keine Engine (doc). Für eine iOS-App mit Kontoeinrichtung, `config.json` und OAuth braucht JMail alle drei. Die Richtung ist in Q-UI8 schon benannt (Property, Validation, Mapper, Client); JMail ist der Verbraucher, der sie nötig macht (Q-M13).
* **JCommander ist der Bauplan für den Desktop.** Er läuft auf `scala-ee-ui-javafx`, CDI, Property und dem JSON Mapper als Native Image von rund 92 MB mit MSI-Installer, bindet eine C++-Bibliothek über FFM an und wählt Plattform-Backends über CDI (doc).

### 3.3 Was von JCommander übernommen wird

| Von JCommander | In JMail |
| --- | --- |
| Schichten `domain`, `spi`, `state`, `core`, `presentation`, `ui`, `app` mit Classpath-Trennung | Gleich, erweitert um Protokoll-, Speicher- und Plattformmodule (Abschnitt 6) |
| Backend-Auswahl mit `@Candidate`, `@Backend`, Produzent und `probe()` | Gleich (Abschnitt 13.3) |
| Native Bibliothek: C-ABI, versioniert, Handles, Abfragen statt Rückrufe; Bindings und `reachability-metadata.json` aus einer Quelle erzeugt | Gleich für `jmail_native` (Abschnitt 14.2) |
| `nativeImage`, `nativeImageSmoke`, `installer` als sbt-Tasks; JavaFX statisch gelinkt | Gleich (Abschnitt 14) |
| Zustandsbaum in `config.json` über den JSON Mapper, mit `.bak`, Quarantäne und Sperrdatei | Gleich für Einstellungen und Sitzung (Abschnitt 18.5) |
| Befehle als annotierte Methoden, Keymap als Daten | Gleich, die Befehle liegen im gemeinsamen Kern (Abschnitt 12.5) |
| `Message(key, args)` statt fertigem Text; Fehler-ADT | Gleich |
| Regeln für CDI, Reflection und Threads (dort §12) | Gleich (Abschnitt 18) |

Ob daraus gemeinsamer Code wird, etwa `SecretStore`, `AppThread`, `Interaction` und die Auswahlannotationen als kleines eigenes Modul, ist eine Frage an den Eigentümer (Q-M16). Bis dahin übernimmt JMail die Muster, nicht die Dateien.

### 3.4 Regeln, die gelten

Aus `HANDOVER.md` (doc), für JMail übernommen: nie pushen, taggen, signieren oder hochladen; lokal committen ohne Rückfrage; Änderungen in einem Geschwisterprojekt nur auf das Wort des Eigentümers, Befunde stehen als XR-M in Abschnitt 22; nur ein Lastlauf gleichzeitig auf der Maschine; sbt immer als `sbt --server`. Die Familie kommt als `1.0.0-SNAPSHOT` aus dem lokalen Ivy-Repository, bis sie gemeinsam auf Maven Central erscheint.

---

## 4. Funktionsumfang

### 4.1 Erste Ausgabe (Desktop)

| Bereich | Inhalt |
| --- | --- |
| **Konten** | Mehrere Konten und Identitäten; Einrichtung mit Autokonfiguration; Anmeldung per OAuth 2.0 (Google, Microsoft) oder Passwort beziehungsweise App-Passwort |
| **Lesen** | Ordnerbaum mit Rollen, gemeinsamer Posteingang über alle Konten, Nachrichtenliste, Unterhaltungen, Lesebereich; HTML- und Textdarstellung; Anhänge speichern und öffnen |
| **Ordnen** | Gelesen, markiert, Schlagwörter; verschieben, archivieren, löschen, Spam; Ordner anlegen, umbenennen, löschen |
| **Schreiben** | Neu, antworten, allen antworten, weiterleiten; HTML und Text; Anhänge und eingebettete Bilder; Entwürfe mit automatischem Speichern; Signaturen; Postausgang mit „Senden rückgängig" |
| **Suchen** | Volltext lokal über Betreff, Beteiligte und Text; Suche auf dem Server für alles, was lokal nicht vorliegt |
| **Ohne Netz** | Lesen des lokalen Bestands, alle Aktionen eingereiht, Senden beim nächsten Kontakt |
| **Neue Post** | IMAP IDLE, Benachrichtigungen des Systems mit Aktionen |
| **Schutz** | Externe Inhalte standardmäßig gesperrt, Freigabe je Nachricht oder Absender; Anzeige des echten Linkziels; Warnung bei gefährlichen Anhängen |
| **Browser** | Links öffnen in Tabs im Client: Adresszeile, vor, zurück, neu laden, Suchen in der Seite, Zoom, Downloads, Drucken. Wahlweise im Standardbrowser |
| **Bedienung** | Vollständig per Tastatur, Keymap als Daten; helles und dunkles Thema; Deutsch und Englisch |

### 4.2 Später

Android und iOS (Phasen 7 und 8). JMAP, Microsoft Graph und die Gmail-API als weitere Backends. Linux und macOS als Desktop. S/MIME und OpenPGP (Q-M17). Regeln und Filter (Sieve). Kontakte über CardDAV. Anzeige von Termineinladungen. Push für Mobilgeräte über einen Begleitdienst. Unterhaltungsansicht mit mehreren aufgeklappten Nachrichten in einem Dokument (Abschnitt 11.8).

### 4.3 Nicht-Ziele

* **Kein POP3, kein Exchange über EWS oder ActiveSync** **[P]** (Q-M7). Microsoft-Konten laufen über IMAP und SMTP mit OAuth, später über Graph.
* **Kein Kalender, keine Aufgaben.** JMail ist ein Mail-Client.
* **Kein vollständiger Chrome-Ersatz.** Die Browser-Tabs haben keine Erweiterungen, keine Anmeldung am Google-Konto, keinen Abgleich von Lesezeichen und Passwörtern und kein Widevine. Standard-Builds von CEF enthalten außerdem keine proprietären Codecs (k).
* **Kein Plug-in-System.** Wie bei JCommander heißt Erweiterbarkeit: ein weiteres sbt-Modul, kein Plug-in-Verzeichnis. Reflection kennt nur, was der Build gesehen hat.
* **Kein Spamfilter im Client.** JMail zeigt und setzt, was der Server über den Spam-Ordner und Schlagwörter anbietet.
* **Kein Server als Voraussetzung.** JMail spricht direkt mit den Mailservern. Ein Begleitdienst ist eine spätere Option, keine Bedingung.

---


## 5. Laufzeiten & Plattformen

### 5.1 Vier Umgebungen

| | Desktop | Android | iOS | Web-Teil |
| --- | --- | --- | --- | --- |
| **Laufzeit** | GraalVM 25 Native Image | ART, ab API 26 | Scala Native ab 0.5.13 | Scala.js in der Web-Engine |
| **Was der Build liefert** | Eine Programmdatei, `jmail_native`, den Browser-Host | JARs aus sbt; eine minimale Gradle-Hülle paketiert (Q-UI6, Weg a) | Eine statische Bibliothek je Ziel; Xcode hält die Anwendung (Scala EE UI 15.2, Weg a) | Ein ES-Modul-Bündel, das in allen drei Anwendungen als Ressource liegt |
| **UI-Toolkit** | JavaFX über `scala-ee-ui-javafx*` | `android.view` über `scala-ee-ui-android*` | UIKit über `scala-ee-ui-ios` | DOM über `scala-ee-ui-browser` |
| **Threads** | Virtuelle Threads; Plattform-Threads für FFM | Plattform-Threads, keine virtuellen (doc) | Threads der Scala-Native-Laufzeit, keine virtuellen | Einer |
| **Netz** | Sockets und TLS des JDK, `java.net.http` | Sockets und TLS des JDK; kein `java.net.http` (doc) | Netzwerk-API des Systems über C | Keines nach außen |
| **SQLite** | Über FFM | Über AndroidX oder die Plattform | Systembibliothek über C | Keines |
| **Web-Engine** | CEF im eigenen Prozess | System-WebView | WKWebView | Ist selbst der Inhalt |
| **Stand heute** | Alles vorhanden | Wartet auf S3 und UI6 | Wartet auf S4, UI7 und die Lücke der Familie | Vorhanden |

### 5.2 Was geteilt wird

| Geteilt (ein Quelltext) | Je Plattform |
| --- | --- |
| Domäne, MIME, IMAP, SMTP, SASL | Transport mit TLS |
| Speicherlogik: Schema, Abfragen, Migrationen, Volltext | SQLite-Treiber, Verzeichnisse |
| Abgleich, Operationen, Postausgang, Suche, Unterhaltungen | Hintergrundplanung, Netzzustand |
| Zustandsbaum, Einstellungen, Anbieterdaten | Schlüsselspeicher, Benachrichtigungen |
| View-Models, Befehle, Texte (Katalogschlüssel) | Ansichten, Navigation im Stil der Plattform, Tastatur und Gesten |
| Vertrag der Web-Inhalte (`WebContent`) | Die Web-Engine und ihre Einbettung |
| Der Verfasser (ember) | Sein Wirt: JavaFX auf dem Desktop, WebView, WKWebView |

Scala EE UI nennt das „one shared module and one view module per platform" und hält ausdrücklich fest, dass es keinen gemeinsamen `Button` und kein gemeinsames Layout gibt (doc). JMail folgt dem: Eine Ansicht wird je Plattform geschrieben, im selben Idiom.

### 5.3 Regeln für geteilten Code

Der gemeinsame Kern wird für die JVM **und** für Scala Native gebaut, die Domäne zusätzlich für Scala.js. Was auf einer der drei Laufzeiten fehlt, steht dort nicht.

| Nicht im gemeinsamen Kern | Warum | Stattdessen |
| --- | --- | --- |
| Sockets, `javax.net.ssl`, `java.net.http` | Fehlen auf Scala Native beziehungsweise ART (doc) | Port `TransportConnector`; HTTP über den JAX-RS-Client und dessen Engine |
| Virtuelle Threads | ART und Scala Native haben keine (doc) | Port `Tasks` |
| `java.lang.foreign`, JNI | Nur Desktop | Plattformmodul |
| `java.security`, `javax.crypto` | Auf Scala Native nicht vorhanden **[A]** | Port `Crypto` |
| Zeichensätze jenseits von UTF-8, ASCII und Latin-1 | Scala Native bringt nur die Standardzeichensätze mit **[A]**; das Native Image alle nur mit `-H:+AddAllCharsets` (k) | Port `Charsets` |
| `java.time`, `java.text`, Formatierung nach Gebietsschema | Nicht in der Laufzeitbibliothek von Scala Native **[A]**; Formatieren ist Sache der Oberfläche | Zeitpunkte als eigener Werttyp über Epochen-Millisekunden; formatiert wird im View-Modul |
| `java.util.regex` in Parsern | Auf Scala Native eine andere Implementierung **[A]**; für fremde Eingaben ohnehin riskant | Handgeschriebene Parser mit festen Grenzen |
| `java.io.File`, `java.nio.file` | Verzeichnisse und Rechte gehören der Plattform, mobil der App-Sandbox | Port `AppFiles` |
| `lazy val` | Regel der Familie (ORM, `CLAUDE.md`) (doc); unter R8 ungeprüft (A-UI8) | `val` oder ausdrückliche Initialisierung |
| Laufzeit-Reflection | Native Image, R8, Scala Native | Reflection der Familie, CDI |
| Fremdbibliotheken | Jede müsste auf drei Laufzeiten tragen | Nur in Plattformmodulen und Tests |

Durchgesetzt wird das dreifach **[P]**: Der Scala-Native-Link schlägt fehl, wenn ein Symbol fehlt. Ein `forbiddenApiCheck` nach dem Muster der Familie prüft die Class-Dateien der geteilten Module gegen die Liste; er steht seit D0.4 im Build, sieht reguläre Ausdrücke auch in den Methoden von `String` (`split`, `replaceAll`, `matches`) und fand beim ersten Lauf einen im MIME-Leser. Dazu D0.4: `java.util.zip` braucht auf Scala Native die C-Bibliothek zlib, die iOS mitbringt und die Werkzeugkette unter Windows nicht hat. Ein Scan prüft `platform-jvm` und die JVM-Artefakte des Kerns gegen das API-Level 26 von Android, so wie Scala EE UI es für R-UI7 vorsieht (doc).

Solange die Familie auf Scala Native nicht vollständig ist, gilt eine Abstufung: Alles unterhalb von `state` (Domäne, MIME, Protokolle, Speicher) hat seine Scala-Native-Zeile vom ersten Tag an und linkt dort wirklich. `state`, `core` und `presentation` hängen am JSON Mapper und an Validation; bis XR-UI4 erfüllt ist, hält der Scan sie sauber, und gelinkt wird, sobald die Artefakte da sind.

### 5.4 Entwicklungsalltag

Entwickelt und getestet wird auf HotSpot, weil es dort am schnellsten geht. Ein Konformitätsprogramm des Kerns (MIME-Korpus, IMAP-Sitzungen gegen einen geskripteten Server, Speicherabfragen) druckt ein Protokoll, das auf HotSpot, im Native Image und auf Scala Native Zeile für Zeile gleich sein muss, später auch auf einem Android-Emulator. So prüft die Familie ihre eigenen Mitglieder (doc).

---

## 6. Bausteine & Modulgrenzen

```mermaid
flowchart TD
    subgraph apps["Anwendungen"]
        appd["app-desktop<br/>Native Image"]
        appa["app-android<br/>ART"]
        appi["app-ios<br/>Scala Native"]
    end
    subgraph views["View-Module: Scala EE UI je Plattform"]
        uid["ui-desktop<br/>JavaFX"]
        uia["ui-android"]
        uii["ui-ios"]
        uiw["ui-web<br/>Scala.js: Verfasser"]
    end
    subgraph plat["Plattform-Backends"]
        bh["browser-host<br/>Client des Browser-Hosts"]
        pd["platform-desktop"]
        pj["platform-jvm"]
        pa["platform-android"]
        pi["platform-ios"]
    end
    subgraph shared["Gemeinsamer Kern: JVM und Scala Native"]
        pres["presentation"]
        core["core"]
        state["state"]
        store["store"]
        proto["protocol-imap, -smtp, -sasl"]
        mime["mime"]
        spi["spi"]
        domain["domain"]
    end
    native[["native: jmail_native, jmail-browser"]]

    appd --> uid
    appa --> uia
    appi --> uii
    uid --> pres
    uia --> pres
    uii --> pres
    uid --> bh
    appd --> pd
    appa --> pa
    appi --> pi
    pd --> pj
    pa --> pj
    pj --> spi
    pi --> spi
    pres --> core
    core --> state
    core --> store
    core --> mime
    proto --> mime
    proto --> spi
    store --> spi
    state --> spi
    mime --> domain
    spi --> domain
    uiw -.-> domain
    pd -. "FFM" .-> native
    bh -. "Prozess, Pipe" .-> native
```

Die Anwendungsmodule binden zusätzlich die Protokollmodule ein; im Bild fehlen diese Pfeile der Übersicht wegen.

| Modul | Inhalt | Darf abhängen von | Gebaut für |
| --- | --- | --- | --- |
| `jmail-domain` | Reine Werte und Regeln: Adressen, Kennungen, Kennzeichen, Ordnerrollen, Fehler-ADT, `Message`, `Cancel`; die Dokumente der Host-Brücke | Scala-Stdlib | JVM, Native, JS |
| `jmail-mime` | MIME lesen und schreiben, Kopfzeilen-Kodierungen, Adress-Parser, Text aus HTML gewinnen | `spi` (Port `Charsets`) | JVM, Native |
| `jmail-protocol-sasl` | PLAIN, LOGIN, SCRAM-SHA-256, XOAUTH2, OAUTHBEARER | `domain`, `spi` (nur `Crypto`) | JVM, Native |
| `jmail-protocol-imap` | Codec, Sitzung, `MailBackend` auf IMAP | `domain`, `mime`, `spi`, `protocol-sasl` | JVM, Native |
| `jmail-protocol-smtp` | Sitzung, `MailSubmission` auf SMTP | `domain`, `spi`, `protocol-sasl` | JVM, Native |
| `jmail-spi` | Ports nach außen: `MailBackend`, `MailSubmission`, `TransportConnector`, `SqliteDriver`, `AppFiles`, `SecretStore`, `Crypto`, `Charsets`, `Tasks`, `AppThread`, `Connectivity`, `BackgroundScheduler`, `Notifier`, `AuthorizationUi`, `ExternalBrowser`, `Interaction`, `Log`, `Clock`; Annotationen `@Backend`, `@Candidate`. Blockierend und ohne Properties | `domain`, `scala-ee-cdi-api`, `scala-ee-reflection-api` | JVM, Native |
| `jmail-spi-testkit` | Vertrags-Suites je Port, geskripteter IMAP- und SMTP-Server im Speicher, deterministischer `AppThread`, geskriptete `Interaction` | `spi`, Testbibliothek | JVM, Native |
| `jmail-store` | Aggregate und ihre Abbildung, Abfragen, Migrationen, Blob-Ablage, Volltext, Änderungsbus | `spi`, `domain`, `scala-ee-orm-core`, `scala-ee-orm-sqlite` (XR-M8) | JVM; Native nach XR-M4 und XR-M8 |
| `jmail-state` | Zustandsmodell (`AppState`, Einstellungen, Konten ohne Geheimnisse, Sitzung), `StateStore`, Codec auf dem JSON Mapper, Migrationen | `spi`, `scala-ee-property`, `scala-ee-json-mapper` | JVM; Native nach XR-UI4 |
| `jmail-core` | Anwendungsdienste: `Accounts`, `SyncEngine`, `OperationQueue`, `Outbox`, `SearchService`, `Conversations`, `Contacts`, `AutoConfig`, `OAuth`, `CommandRegistry`, `Keymap`, `BackendSelector` | `spi`, `state`, `store`, `mime`, JAX-RS-Client (nur die API) | JVM; Native nach XR-UI3, XR-UI4 |
| `jmail-presentation` | View-Models auf `scala-ee-property`, der Vertrag `WebContent`, Formulare auf `scala-ee-ui-forms` | `core`, `scala-ee-ui-forms`, `scala-ee-validation`; **kein UI-Toolkit** | JVM; Native nach XR-UI4 |
| `jmail-platform-jvm` | Backends, die Desktop und Android teilen: Transport auf JSSE, `Crypto` auf JCA, `Charsets` auf `java.nio.charset` | `spi` | JVM, gegen API 26 geprüft |
| `jmail-platform-desktop` | SQLite über FFM, Verzeichnisse, Schlüsselspeicher, Benachrichtigungen, Infobereich, Loopback-Empfänger auf `scala-ee-http`, `Tasks` auf virtuellen Threads, JAX-RS-Client auf dem JDK | `spi`, `platform-jvm`, `scala-ee-http` | JVM (Native Image) |
| `jmail-browser-host` | Scala-Seite des Browser-Hosts: Prozess starten und überwachen, Protokoll, Sitzungen | `spi`, `scala-ee-json` | JVM (Native Image) |
| `jmail-platform-android` | SQLite, Keystore, WorkManager, Benachrichtigungen, Custom Tabs, Netzzustand | `spi`, `platform-jvm`; `android.jar` nur zur Übersetzung | JVM für ART |
| `jmail-platform-ios` | SQLite, Transport, Schlüsselbund, CommonCrypto, Hintergrundaufgaben, Benachrichtigungen über C | `spi` | Native |
| `jmail-ui-desktop` | Fenster, Ansichten, Dialoge, Themes; der Web-Bereich auf dem Browser-Host | `presentation`, `browser-host`, `scala-ee-ui-javafx-controls`, `scala-ee-property-javafx` | JVM (Native Image) |
| `jmail-ui-android`, `jmail-ui-ios` | Die Ansichten der Plattform, der Web-Bereich auf WebView beziehungsweise WKWebView | `presentation`, das Plattformmodul von Scala EE UI | JVM für ART; Native |
| `jmail-ui-web` | Der Verfasser für Android und iOS: ember auf `scala-ee-ui-browser`, die Host-Brücke. Auf dem Desktop sitzt ember in `jmail-ui-desktop`, in JavaFX (11.9) | `domain` (JS), `scala-ee-ui-browser`, ember, `scala-ee-json-mapper` | JS |
| `jmail-app-desktop`, `-android`, `-ios` | Einstieg, `cdiApplication := true`, Ressourcen, Paketierung | Alles ihrer Plattform | je eine |
| `native/desktop`, `native/browser`, `ios/shim` | C++-Quellen von `jmail_native` und `jmail-browser` (CMake); der C-Shim für iOS | CEF-Distribution, SQLite-Quelltext | je System |

### Regeln

* **Abhängigkeiten zeigen nach innen.** Adapter kennen nur `spi` und `domain` und einander nicht.
* **Bis einschließlich `jmail-presentation` gibt es kein UI-Toolkit** auf dem Classpath. Threadwechsel gehen damit zwangsläufig über den `AppThread`-Port und sind im Test deterministisch.
* **Ports sind frei von Properties.** `jmail-spi` beschreibt blockierende Aufrufe und Rückruf-Listener. Adapter laufen auf Hintergrund-Threads und berühren den Property-Graphen nie; erst der Kern hebt ihre Ergebnisse auf dem App-Thread in Properties.
* **Protokolle sind Adapter.** `jmail-core` kennt `MailBackend`, nicht IMAP. Ein weiteres Protokoll ist ein weiteres Modul mit einer Fabrik-Bean.
* **Im gemeinsamen Kern gibt es keine Fremdbibliothek.** Was die Familie nicht liefert, ist reines Scala oder ein Port.
* **CDI je Modul.** Jedes Modul mit Beans aktiviert `ScalaEeCdiPlugin`; nur die `app`-Module setzen `cdiApplication := true` und validieren das Gesamt-Deployment ihrer Plattform.
* **Plattformmodule wählt der Build**, innerhalb des Desktops zusätzlich das Betriebssystem, wie bei JCommander.
* **Der Web-Teil kennt den Kern nicht.** Der Verfasser spricht über die Host-Brücke in JSON-Dokumenten, deren Typen in `jmail-domain` liegen und für Scala.js mitgebaut werden.

### 6.1 Zwei Welten, eine Brücke

Wie bei JCommander ist unterhalb der Oberfläche alles Beobachtbare `scala-ee-property`, und diese Welt kennt kein Toolkit. Drei Regeln verbinden sie mit der Oberfläche:

1. **Kein eigener Zustand im Toolkit.** Was die Anwendung wissen muss, steht im Property-Graphen. Toolkit-Properties gibt es nur an Controls.
2. **Angebunden wird über Scala EE UI.** Dessen Setter nehmen Halter direkt (doc); auf dem Desktop läuft das über `scala-ee-property-javafx`. Handgeschriebene Listener zwischen beiden Welten gibt es nicht.
3. **Die Oberfläche schreibt nur, was ausdrücklich beschreibbar ist.** Ein View-Model gibt `ReadOnlyProperty` heraus und nimmt Absichten als Methoden entgegen (`open`, `archive`, `reply`). Eine beschreibbare `Property` gibt es nur dort, wo das Control selbst Werte erzeugt: Eingabefeld, Auswahl, Teilerposition.

---

## 7. Domäne

```scala
// jmail-domain: nur Scala-Stdlib, für JVM, Scala Native und Scala.js
final case class AccountId(value: String)
final case class Address(name: Option[String], local: String, domain: String)

enum FolderRole:
  case Inbox, Drafts, Sent, Archive, Trash, Junk, All, Flagged, None

final case class ContentId(value: Long)                 // ein Inhalt im lokalen Bestand
final case class EntryId(value: Long)                   // ein Exemplar in einem Ordner
final case class Flags(system: Int, keywords: Set[String])
final case class Timestamp(epochMillis: Long)           // kein java.time im Kern (5.3)
final case class Message(key: String, args: Seq[Any])   // Text entsteht erst in der Oberfläche
```

* **Inhalt und Exemplar sind getrennt.** Ein Inhalt ist die Nachricht als unveränderliche Bytefolge mit Kopfdaten und Teilen. Ein Exemplar ist ihr Vorkommen in einem Ordner mit Kennzeichen. Gmail zeigt dieselbe Nachricht unter mehreren Labels, und eine Kopie in einen zweiten Ordner ist keine zweite Nachricht. Mit der Trennung wird jeder Inhalt einmal geladen, gespeichert und indiziert.
* **Wer ein Inhalt ist**, sagt in dieser Reihenfolge: die Objektkennung des Servers (`EMAILID` nach RFC 8474, `X-GM-MSGID` bei Gmail, die Kennung bei JMAP), sonst der Hash der Bytes, sobald sie vorliegen, bis dahin ein vorläufiger Schlüssel aus `Message-ID`, Datum und Größe.
* **Unterhaltungen** entstehen lokal aus `References` und `In-Reply-To`; liefert der Server eine Thread-Kennung (`THREADID`, `X-GM-THRID`), gilt sie.
* **Fehler sind Werte.** Adapter übersetzen technische Fehler in eine ADT: *Netz nicht erreichbar, Zeitüberschreitung, Zertifikat nicht vertrauenswürdig, Anmeldung fehlgeschlagen, Zugang abgelaufen oder widerrufen, Kontingent überschritten, Ordner nicht gefunden, Nachricht nicht mehr vorhanden, vom Server abgelehnt (mit dessen Text), Protokollfehler, Grenze überschritten, nicht unterstützt, abgebrochen, Speicher voll, sonstiger IO-Fehler*. Der Kern entscheidet nach der Art, die Oberfläche übersetzt in Text.

---

## 8. Protokolle

### 8.1 Der Port

Der Port ist nach JMAP geformt, nicht nach IMAP: Er kennt eine **Zustandsmarke** und die **Änderungen seit dieser Marke**. IMAP mit `QRESYNC` lässt sich darauf abbilden, JMAP, Microsoft Graph (Delta-Abfragen) und die Gmail-API (History) sind schon so gebaut. Der Abgleich im Kern ist damit für jedes Protokoll derselbe.

```scala
// jmail-spi: blockierend, ohne Properties
trait MailBackendFactory:                          // eine Bean je Protokoll, gefunden über Instance[MailBackendFactory]
  def protocol: String                             // "imap", später "jmap", "graph"
  def open(account: AccountConfig, credentials: CredentialSource): MailBackend

trait MailBackend:                                 // ein Objekt je Konto, keine Bean
  def capabilities: BackendCapabilities
  def folders(cancel: Cancel): FolderListing
  def changes(folder: RemoteFolder, since: Option[SyncToken], limit: Int, cancel: Cancel): ChangeBatch
  def envelopes(folder: RemoteFolder, ids: Seq[RemoteId], cancel: Cancel): Seq[RemoteEnvelope]
  def content(folder: RemoteFolder, id: RemoteId, part: PartPath, sink: ByteSink, cancel: Cancel): Unit
  def perform(operations: Seq[RemoteOperation], cancel: Cancel): Seq[OperationOutcome]
  def watch(folders: Seq[RemoteFolder], hint: ChangeHint => Unit): Watch
  def close(): Unit

final case class ChangeBatch(
    created: Seq[RemoteId], updated: Seq[RemoteFlagChange], destroyed: Seq[RemoteId],
    next: SyncToken, more: Boolean, reset: Boolean)     // reset: der Ordner ist neu aufzubauen

trait MailSubmission:
  def submit(envelope: SubmissionEnvelope, message: ByteSource, cancel: Cancel): SubmissionOutcome
```

Die Signaturen folgen JCommanders Regel für CDI-Proxys: kein `AutoCloseable` an Dienst-Traits, `Cancel` als gewöhnlicher Parameter statt als Kontextfunktion (doc).

### 8.2 Woher die Protokolle kommen (Q-M3)

| | Weg | Dafür | Dagegen |
| --- | --- | --- | --- |
| P1 | Angus Mail auf den JVM-Zielen, eine C-Bibliothek auf iOS | Auf der JVM ausgereift und sofort nutzbar; bringt seit 1.1.0 eigene Unterstützung für Native Image mit (web) | Zwei Stapel mit verschiedenem Verhalten unter derselben Abgleichslogik; auf iOS parst C fremde Eingaben; Provider-Suche und Activation Framework im Image |
| **P2** | **Eigene Module in reinem Scala für JVM und Scala Native** | Ein Stapel überall; speichersicher; keine Reflection, also nichts zu konfigurieren für Native Image, R8 und Scala Native; im Geist der Familie | Aufwand; die Härtung gegen wirkliche Server und wirkliche Post braucht Zeit |
| P3 | Eine C-Bibliothek überall, über FFM, JNI und Scala Native | Ein Stapel | Drei Bindungstechniken, ein NDK-Build, und wieder parst C fremde Eingaben |
| P4 | Die JVM-Artefakte über Gluon Substrate auf iOS | Angus überall | Nicht der Weg, den Scala EE UI für iOS gewählt hat (dort 15.8) (doc) |

**Entschieden: P2** **[D]**, am 2026-12-08, mit der Begründung des Eigentümers „Unabhängigkeit". Der Abgleich hängt an Feinheiten des Protokolls: UID-Gültigkeit, Änderungsfolgen, verschwundene Nachrichten, wörtliche Daten mitten in einer Antwort. Zwei Stapel hieße, diese Feinheiten zweimal verschieden zu erleben. Dazu kommt Prinzip 7: Ein Parser für fremde Bytes gehört in eine speichersichere Sprache.

Das Risiko ist der Aufwand (R-M2). Drei Dinge begrenzen es. Erstens ist der Port so geschnitten, dass ein Adapter auf Angus Mail für die JVM-Ziele jederzeit dahinter passt; das ist der Rückfall, nicht der Plan. Zweitens ist Angus Mail in den Tests der Maßstab (8.10). Drittens wächst der Umfang in Stufen: erst lesen, dann ändern, dann senden.

Die Module beginnen in JMail. Ob daraus ein Familienmitglied `scala-ee-mail` wird, Jakarta Mail in Scala-Typen, so wie Servlet und JAX-RS es für ihre Spezifikationen sind, entscheidet der Eigentümer, wenn die Module stehen (Q-M4).

### 8.3 Aufbau eines Protokollmoduls

| Schicht | Aufgabe | Eigenschaft |
| --- | --- | --- |
| **Codec** | Bytes zu Antworten, Befehle zu Bytes | Reine Funktionen ohne Ein- und Ausgabe; getestet mit aufgezeichneten Sitzungen und Fuzzing |
| **Sitzung** | Zustandsautomat einer Verbindung: Anmeldung, Fähigkeiten, Marken, Pipelining, `IDLE`, STARTTLS, Kompression, Zeitgrenzen | Blockierend über `Transport`; ein Thread je Verbindung aus `Tasks` |
| **Backend** | `MailBackend` beziehungsweise `MailSubmission`: Verbindungspool, Strategien je Fähigkeit, Eigenheiten je Server | Eine Fabrik-Bean |

Blockierender Stil ist auf allen drei Laufzeiten derselbe: virtuelle Threads auf dem Desktop, wenige Plattform-Threads mobil. Ein Konto braucht zwei bis drei Verbindungen.

**Grenzen.** Jeder Parser hat feste Obergrenzen, so wie der JSON-Leser der Familie sie für Tiefe, Zahlenlänge und doppelte Schlüssel hat (doc): Länge einer Zeile, Größe eines wörtlichen Datums je Kontext, Schachtelungstiefe, Zahl der Teile, Größe der Kopfdaten. Eine Überschreitung ist der Fehler *Grenze überschritten*, nie ein Speicherproblem (B-M10).

**Eigenheiten.** Abweichungen einzelner Server stehen als Daten in einer Tabelle, erkannt an `ID`, Begrüßung und Fähigkeiten, nicht als verstreute Sonderfälle.

### 8.4 IMAP

| Erweiterung | Quelle | Rolle |
| --- | --- | --- |
| IMAP4rev1, tolerant für IMAP4rev2 | RFC 3501, RFC 9051 | Grundlage |
| `LITERAL+`, `SASL-IR`, `ID`, `ENABLE`, `NAMESPACE` | RFC 7888, 4959, 2971, 5161, 2342 | Grundlage |
| `UIDPLUS`, `MOVE` | RFC 4315, 6851 | Verschieben und Ablegen ohne Raten; ohne sie gibt es einen vorsichtigen Ersatzweg (10.5) |
| `SPECIAL-USE`, `LIST-EXTENDED`, `LIST-STATUS` | RFC 6154, 5258, 5819 | Ordnerrollen und Zähler in einem Durchgang |
| `CONDSTORE`, `QRESYNC` | RFC 7162 | Schneller Abgleich; ohne sie fensterweise (10.3) |
| `IDLE` | RFC 2177 | Neue Post ohne Abfragen |
| `ESEARCH`, `SEARCH` | RFC 4731 | Suche auf dem Server |
| `OBJECTID` | RFC 8474 | Stabile Kennungen für Inhalt und Unterhaltung |
| `X-GM-EXT-1` | Google | Labels, Nachrichten- und Thread-Kennung bei Gmail (10.9) |
| `COMPRESS=DEFLATE`, `BINARY`, `UTF8=ACCEPT`, `QUOTA`, `PREVIEW`, `NOTIFY` | RFC 4978, 3516, 6855, 9208, 8970, 5465 | Genutzt, wenn vorhanden; nicht in der ersten Stufe |
| `SORT`, `THREAD` | RFC 5256 | Nicht benötigt: Sortiert und gruppiert wird lokal |

### 8.5 SMTP

Submission nach RFC 6409: bevorzugt implizites TLS auf Port 465, sonst STARTTLS auf 587 (RFC 8314). `EHLO`, `AUTH`, `SIZE`, `8BITMIME`, `SMTPUTF8`, `PIPELINING`, `ENHANCEDSTATUSCODES`, `DSN`; `CHUNKING` wenn vorhanden. Empfänger in `Bcc` stehen nur im Umschlag, nie in der Nachricht.

### 8.6 Anmeldung: SASL und OAuth 2.0

**Mechanismen:** `OAUTHBEARER` (RFC 7628) und `XOAUTH2` für Token; `SCRAM-SHA-256`, `PLAIN` und `LOGIN` für Passwörter, die letzten beiden nur über TLS. `CRAM-MD5` und Ähnliches gibt es nicht.

**Der Weg zum Token** **[P]**: Authorization Code mit PKCE im **Systembrowser** nach RFC 8252, nie in der eingebetteten Web-Engine. Der Grund ist nicht nur guter Stil: Google sperrt die Anmeldung aus CEF-basierten eingebetteten Ansichten und verweist auf genau diesen Weg (web). Wohin die Antwort kommt, ist Sache der Plattform und steht hinter dem Port `AuthorizationUi`:

| Plattform | Browser | Rückweg |
| --- | --- | --- |
| Desktop | Standardbrowser des Systems | Ein Empfänger auf `127.0.0.1` mit freiem Port, gebaut auf `scala-ee-http`, der genau eine Anfrage annimmt |
| Android | Custom Tabs | App-Link oder eigenes Schema |
| iOS | `ASWebAuthenticationSession` | Rückruf-Schema der Sitzung |

```scala
// jmail-platform-desktop: Skizze des Loopback-Empfängers
val server = HttpServer.builder
  .addHttpListener(0, "127.0.0.1")                      // freier Port, nur Loopback; Port 0 ist zu prüfen
  .setHandler(exchange => authorization.receive(exchange))  // prüft Pfad und state, antwortet mit einer Abschlussseite
  .build()
server.start()                                           // Future der Listener; nach einer Antwort oder nach Fristablauf stop()
```

Der Empfänger lebt nur für die Dauer einer Anmeldung, hört nur auf Loopback, nimmt einen einzigen `GET` auf einen zufälligen Pfad an und prüft `state`; PKCE macht einen abgefangenen Code wertlos. Der Parser der JVM-Engine von `scala-ee-http` hat seine unabhängige Durchsicht noch nicht (doc); für einen Empfänger mit dieser Angriffsfläche ist das vertretbar, für mehr nicht.

Token-Tausch und Erneuerung gehen über den JAX-RS-Client und den JSON Mapper. Das Refresh-Token liegt im Schlüsselspeicher des Systems. Meldet der Anbieter es als ungültig, wechselt das Konto in den Zustand *Anmeldung nötig*; die Oberfläche zeigt das am Konto und fragt nicht mit einem Dialog dazwischen.

**Registrierungen** **[D]** (Q-M9). Der Eigentümer registriert JMail selbst bei Google und Microsoft, entschieden am 2026-12-08 mit der Begründung „Benutzerfreundlichkeit". JMail braucht je Anbieter eine eigene Client-Kennung:

* **Google.** Der Bereich für IMAP und SMTP, `https://mail.google.com/`, ist ein eingeschränkter Bereich. Eine öffentliche Anwendung muss dafür die Verifizierung durchlaufen; Ausnahmen gelten unter anderem für persönliche Nutzung und für Entwicklung. Eine Sicherheitsprüfung verlangt Google, wenn Daten über Server Dritter laufen; ein Client, der nur auf dem Gerät speichert, fällt nach dem gelesenen Wortlaut nicht darunter (web).
* **Microsoft.** Eine App-Registrierung bei Entra mit den Bereichen für IMAP und SMTP (k). Für IMAP und POP ist die Anmeldung mit Passwort in Exchange Online seit 2022 abgeschaltet (k); für SMTP hat Microsoft den Zeitplan im Januar 2026 erneut angepasst (web, nur Titel und Datum waren abrufbar).
* **Alle anderen.** Passwort oder App-Passwort über TLS, bevorzugt mit SCRAM.

### 8.7 MIME

* **Lesen:** ein strömender Parser, tolerant gegenüber dem, was wirklich im Umlauf ist: fehlende Grenzzeilen, falsch deklarierte Kodierungen, rohe 8-Bit-Kopfzeilen. Er dekodiert Kopfzeilen (RFC 2047, RFC 2231, RFC 6532), Adressen samt Gruppen und veralteter Syntax (RFC 5322), Base64 und Quoted-Printable, `format=flowed` (RFC 3676), und er kennt die Strukturen `alternative`, `related`, `mixed`, `signed`, `encrypted`, `report` und eingebettete Nachrichten.
* **Schreiben:** `multipart/alternative` aus Text und HTML, `related` für eingebettete Bilder, `mixed` für Anhänge; Kopfzeilen gefaltet und kodiert; `Message-ID`, `Date`, `References`, `In-Reply-To`.
* **Zeichensätze** kommen über den Port `Charsets`: auf Desktop und Android aus dem JDK, auf iOS aus dem System. Das Native Image wird mit allen Zeichensätzen gebaut (14.1), denn alte Post kommt in ISO-8859-*x*, Windows-125*x*, KOI8-R, Shift_JIS und GB2312. Die Bezeichnungen der Post sind unzuverlässig: `CharsetLabels` bildet sie zuerst ab wie WHATWG (ASCII und Latin-1 als windows-1252, gb2312 als GBK, ks_c_5601-1987 als windows-949). UTF-8, windows-1252 und UTF-7 bringt `jmail-mime` selbst mit, UTF-7 kennt keine Plattform. Ein unbekannter Zeichensatz fällt auf windows-1252 zurück; ein Text, der als nichts, ASCII oder Latin-1 deklariert und wohlgeformtes UTF-8 mit Bytes über 0x7F ist, wird als UTF-8 gelesen.
* **Stand nach D0.5** (`docs/d05`): Der Leser liest einen erzeugten Korpus aus 35 Nachrichten; mit Angus Mail stimmen 25 überein, die 10 Abweichungen sind begründet (8.10). Auf HotSpot ist er auf kleinen Nachrichten 18-mal, auf 26 MB 5-mal so schnell wie Angus Mail. Er hält die Nachricht noch im Speicher und dekodiert Teile bei Bedarf; das strömende Lesen steht aus.
* **Text aus HTML** gewinnt ein toleranter Tokenizer für den Volltextindex, die Vorschauzeile und die Textfassung. Er baut keinen Baum und entscheidet nichts über Sicherheit; das tut die Engine (11.8).

### 8.8 Autokonfiguration

Die Kontoeinrichtung fragt in dieser Reihenfolge: eine mitgelieferte Anbietertabelle (`providers.json` über den JSON Mapper) mit Servern, Ports und OAuth-Parametern der großen Anbieter; dann die Autokonfigurationsdienste der Domäne und die öffentliche Anbieterdatenbank im Format von Thunderbird über den JAX-RS-Client; zuletzt Raten nach Muster (`imap.`, `smtp.`) mit Verbindungsprobe. Das Thunderbird-Format ist XML; dafür braucht `jmail-mime` einen kleinen XML-Leser in reinem Scala mit denselben festen Grenzen, weil die Familie keinen hat **[P]**. SRV-Einträge nach RFC 6186 folgen später, weil sie einen DNS-Port brauchen.

### 8.9 Spätere Backends

JMAP (RFC 8620, RFC 8621) ist JSON über HTTP und damit genau das, wofür der JAX-RS-Client und der JSON Mapper der Familie gebaut sind:

```scala
@RestClient @Path("/jmap")
trait JmapApi:
  @POST @Path("/api") @Consumes("application/json") @Produces("application/json")
  def call(request: JmapRequest): Future[JmapResponse]
```

Ein JMAP-Backend ist ein weiteres Modul mit einer Fabrik-Bean. Dasselbe gilt für Microsoft Graph und die Gmail-API. Sie kommen nach der ersten Ausgabe (Phase 9); der Port ist schon jetzt für sie geformt (8.1).

### 8.10 Prüfung gegen eine Referenz

Angus Mail 2.0.5 implementiert Jakarta Mail 2.1 (web) und steht nur im Test-Classpath der JVM:

* **MIME:** Ein Korpus wirklicher Nachrichten wird von beiden gelesen; Struktur, dekodierte Kopfzeilen und Text werden verglichen, jede Abweichung ist entweder ein Fehler oder eine begründete, gelistete Abweichung. So hat der JSON Mapper sich an seinem Vorgänger gemessen (doc).
* **IMAP und SMTP:** Dieselben Sitzungen laufen gegen einen Server im Speicher und gegen echte Server in einem Container (Dovecot, dazu einer mit JMAP für später); die Ergebnisse beider Clients werden verglichen.
* **Fuzzing:** veränderte Serverantworten und veränderte Nachrichten gegen die Codecs, wie Servlets `fuzzCheck` (doc).

---


## 9. Lokaler Speicher

### 9.1 SQLite überall, darüber das ORM der Familie (Q-M12, Q-M19)

Der lokale Bestand ist eine SQLite-Datenbank mit Volltextindex, daneben eine Blob-Ablage für Inhalte **[P]**. SQLite ist die eine Datenbank, die es auf allen drei Laufzeiten gibt, mit demselben SQL und demselben Dateiformat.

Darüber liegt **Scala EE ORM** **[D]** (Q-M19): Konten, Ordner, Inhalte, Exemplare, Operationen und der Postausgang sind Aggregate aus Property-Klassen, geladen in Schritten und gespeichert als Unterschied gegen ihren Schnappschuss, wie auf dem Server. Das ORM bekommt dafür SQLite als zweites Ziel (XR-M8). Was sich nicht als Aggregat lohnt, bleibt SQL im ORM (`sql"…"`, `Session.rows`): der Volltext (9.5) und der Index der Nachrichtenliste mit bis zu einer Million Kennungen (12.4).

**Verworfen:** ein eigener Speicher neben dem ORM (Entwurf 0.2: eine zweite Abbildungsschicht in der Familie); eine Datenbank in reinem JVM-Code (läuft nicht auf iOS); nur Dateien mit eigenem Index (Abfragen, Volltext und Transaktionen wären nachzubauen); die Speicher der Plattformen (drei Speicher, drei Schemata).

### 9.2 Schichten und Treiber-Port

```
jmail-store              Aggregate, Abfragen, Volltext, Änderungsbus, Blob-Ablage
  scala-ee-orm-core      Abbildung, Ladeschritte, Unterschied, Abfragesprache; die SQL-Variante SQLite (XR-M8)
  scala-ee-orm-sqlite    ConnectionSource des ORM über den Treiber-Port; Schreibausführung als Folge in einer Transaktion
    SqliteDriver         der Port: FFM auf dem Desktop, AndroidX auf Android, @extern auf iOS
```

Der Port bildet die Kernfunktionen der C-API nach: öffnen, vorbereiten, binden, schrittweise lesen. Rückrufe gibt es nicht, damit der Desktop mit FFM-Downcalls auskommt (14.1). Der Port wandert mit XR-M8 ins ORM (`scala-ee-orm-sqlite`), weil das ORM ihn ebenso braucht und ihn in seinen eigenen Tests bedienen muss; JMail setzt ihn je Plattform um. Bis dahin steht er in `jmail-spi`, gebaut und gemessen in D0.3.

```scala
// jmail-spi
trait SqliteDriver:
  def open(file: String, readOnly: Boolean): SqliteConnection

trait SqliteConnection:
  def prepare(sql: String): SqliteStatement
  def execute(sql: String): Unit
  def close(): Unit

trait SqliteStatement:
  def bindLong(index: Int, value: Long): Unit
  def bindText(index: Int, value: String): Unit
  def bindBlob(index: Int, value: Array[Byte]): Unit
  def bindNull(index: Int): Unit
  def step(): Boolean                    // true: eine Zeile liegt an
  def long(column: Int): Long
  def text(column: Int): String
  def blob(column: Int): Array[Byte]
  def isNull(column: Int): Boolean
  def reset(): Unit
  def close(): Unit
```

| Plattform | Backend |
| --- | --- |
| Desktop | FFM-Downcalls auf die C-API. Unter Windows ist SQLite mit FTS5 in `jmail_native` hineingebaut; unter Linux und macOS zunächst die Systembibliothek |
| Android | Der mitgelieferte SQLite-Treiber von AndroidX, der dieselbe Form hat **[A]** (A-M7); sonst die Plattform-API |
| iOS | Die Systembibliothek `libsqlite3` über `@extern` |

**Was das ORM für SQLite braucht** (XR-M8; die Antwort steht im Architekturdokument des ORM):

| Stelle | Heute auf PostgreSQL 19 (doc) | Auf SQLite |
| --- | --- | --- |
| Speichern | Eine Anweisung mit schreibenden CTEs, atomar ohne Transaktion | SQLite kennt keine schreibenden CTEs: der Schreibplan als Folge von Anweisungen in `BEGIN IMMEDIATE` … `COMMIT`. Der Wächter prüft die Version mit `RETURNING`, die Zusicherung aus 5.4 des ORM vergleicht die Zähler im Code und rollt zurück. Rundreisen kosten eingebettet Mikrosekunden, nicht das Netz |
| Ladeschritt | `json_build_array`, `json_agg`, `= any($1::uuid[])` | `json_array`, `json_group_array`, `IN (SELECT value FROM json_each(?1))`; dieselben Positionen im JSON, derselbe Decoder |
| Parameter | `jsonb_to_recordset` mit Maske | Gebundene Werte je Zeile oder `json_each` mit `json_extract`; die Maske wählt die Spalten |
| Typen | `uuid`, `timestamptz`, `numeric`, `jsonb` | UUID als 16-Byte-BLOB, Zeitpunkte als Millisekunden UTC, Dezimalzahlen als Text, JSON als Text |
| Eindeutigkeit in einem Aggregat | Aufschiebbare Constraints | SQLite schiebt nur Fremdschlüssel auf: die Folge ordnet Löschen, Umsetzen und Einfügen so, dass keine Zwischenstufe kollidiert |
| Schema | DDL von PostgreSQL, Änderungspläne | DDL von SQLite; Änderungen, die `ALTER TABLE` nicht kann, als Neuaufbau der Tabelle. FTS5 ist keine Abbildung, sondern ein Migrationsschritt in SQL |
| Laufzeiten | JVM, Native Image, Node.js | Dazu ART (D0.7) und Scala Native (nach Property auf Native, XR-M4) |
| Verbindungen | Pool von pgJDBC oder node-postgres | Ein Schreiber, ein kleiner Pool von Lesern (9.6) |

### 9.3 Schema

Das Schema steht als Skizze in Anhang B. Seine Tabellen:

| Tabelle | Inhalt |
| --- | --- |
| `account`, `folder` | Konten (Schlüssel in `config.json`), Ordner mit Rolle, Pfad und Abgleichsstand (UID-Gültigkeit, Marke, nächste UID) |
| `content` | Ein Inhalt: Kennung, `Message-ID`, Betreff, Datum, Beteiligte, Größe, Unterhaltung, Vorschauzeile, Stand des Abrufs |
| `entry` | Ein Exemplar: Ordner, ferne Kennung (UID), Kennzeichen, Änderungsfolge, Verweis auf den Inhalt |
| `part` | Teile eines Inhalts: Pfad, Typ, Größe, Dateiname, `Content-ID`, Verweis auf den Blob oder „noch nicht geladen" |
| `blob` | Hash, Größe, Zähler der Verweise |
| `conversation` | Unterhaltungen mit jüngstem Datum und Zählern |
| `contact` | Gesammelte Adressen mit Häufigkeit, für die Vervollständigung |
| `operation`, `outbox` | Eingereihte Operationen und zu sendende Nachrichten mit Zustand und Versuchen |
| `content_fts` | Volltextindex |
| `meta` | Schemaversion, Kennungen |

### 9.4 Blob-Ablage

Inhalte liegen als Dateien unter ihrem SHA-256-Hash, nicht in der Datenbank: die ganze Nachricht, wenn sie klein ist oder vollständig geladen wurde, sonst einzelne Teile, die bei Bedarf nachkommen. Die Datenbank bleibt dadurch klein und schnell, und ein Anhang, der in zehn Nachrichten steckt, liegt einmal auf der Platte. Blobs ohne Verweis räumt ein Hintergrundlauf ab.

### 9.5 Volltext

FTS5 mit dem Tokenizer `unicode61` ohne Diakritika, über Betreff, Beteiligte, Text und die Namen der Anhänge. Der Index hat keinen eigenen Inhalt: Der Text liegt in der Blob-Ablage und nicht ein zweites Mal in der Datenbank (Anhang B). Er kommt aus dem Textteil oder wird aus dem HTML gewonnen (8.7). Ein Trigramm-Index für Teilwortsuche und für Sprachen ohne Wortgrenzen ist eine spätere Zugabe.

### 9.6 Nebenläufigkeit

Write-Ahead-Log. **Ein** Schreiber: der Speicher-Thread, ein Plattform-Thread, weil ein FFM-Downcall den Träger eines virtuellen Threads festhält (doc). Dazu ein kleiner Pool von Leseverbindungen. Alle Zugriffe gehen über `Store.read { … }` und `Store.write { … }`, die eine Sitzung des ORM auf der passenden Verbindung öffnen; Abbildungen und SQL stehen nur in `jmail-store`. Eine Schreib-Transaktion ist klein: eine Seite Kopfdaten, eine Operation, ein Inhalt.

### 9.7 Der Änderungsbus

Nach jedem Commit veröffentlicht der Speicher, was sich geändert hat: welche Ordner, welche Exemplare, welche Inhalte. Die Meldungen werden zusammengefasst und auf dem App-Thread zugestellt; ein View-Model fragt daraufhin sein Fenster neu ab (12.4). Es gibt genau diesen einen Weg vom Speicher in die Oberfläche, für den Abgleich wie für die eigenen Aktionen.

### 9.8 Was nur lokal existiert

Fast alles im Bestand ist eine Kopie dessen, was der Server hat, und lässt sich neu aufbauen. Nur drei Dinge gibt es allein lokal: eingereihte Operationen, den Postausgang und Entwürfe, die noch nicht hochgeladen sind. Sie sind klein und benannt. Ist die Datenbank beschädigt, wird sie wie bei JCommander in Quarantäne gestellt und neu aufgebaut; diese drei Tabellen werden vorher gerettet. Migrationen laufen nur vorwärts, als Code, geprüft gegen Datenbanken früherer Versionen als Golden-Files.

### 9.9 Aufbewahrung

Wie viel lokal liegt, ist eine Regel je Konto und Ordner: Kopfdaten immer (mobil in einem Zeitfenster, Älteres bei Bedarf), Texte nach Regel, Anhänge bei Bedarf. Mobil gibt es ein Speicherbudget, über dem die am längsten ungenutzten Blobs gehen. Auf dem Desktop ist „alles offline" je Ordner wählbar.

---

## 10. Synchronisation & Operationen

### 10.1 Der Kreislauf

```mermaid
flowchart LR
    BE["Mail-Backend<br/>Hintergrund-Thread"] --> SY["SyncEngine"]
    SY --> TX["Store: Schreib-Transaktion<br/>Speicher-Thread"]
    TX --> CH["Änderungsbus"]
    CH --> VM["View-Models<br/>App-Thread"]
    VM --> UI["Oberfläche"]
    UI --> CMD["Befehl"]
    CMD --> OQ["OperationQueue"]
    OQ --> TX
    OQ --> BE
```

Die Oberfläche hat einen Weg hinein (Befehl) und einen Weg heraus (Änderungsbus). Ob eine Änderung vom Server kam oder vom Nutzer, sieht ein View-Model nicht.

### 10.2 Kontositzung

Je Konto gibt es eine `AccountSession`: keine Bean, sondern ein Objekt aus der Fabrik `Accounts`, wie JCommander es für zustandsbehaftete Objekte hält (doc). Sie besitzt das Backend, das Verbindungsbudget des Anbieters und den Zustand des Kontos als Halter: *verbunden, verbindet, ohne Netz, Anmeldung nötig, Fehler*. Wiederholungen laufen mit wachsendem Abstand; der Port `Connectivity` sagt, ob ein Versuch Sinn hat und ob das Netz getaktet ist.

### 10.3 Abgleich eines Ordners

Der Kern ruft `changes(folder, since, limit)` in einer Schleife; was dahinter geschieht, wählt das IMAP-Backend nach den Fähigkeiten des Servers:

| Server kann | Verfahren |
| --- | --- |
| `QRESYNC` | Beim Öffnen des Ordners nennt der Client seine Marke; der Server meldet verschwundene Nachrichten und geänderte Kennzeichen in einem Durchgang |
| nur `CONDSTORE` | Geänderte Kennzeichen seit der Marke; verschwundene Nachrichten über den Vergleich der UID-Mengen |
| keines von beiden | Kennzeichen und UID-Mengen fensterweise, das Neueste zuerst |
| UID-Gültigkeit geändert | `reset`: Die Exemplare des Ordners werden neu aufgebaut. Inhalte bleiben, weil sie an ihrer Kennung oder ihrem Hash hängen (Abschnitt 7) |

Neue Nachrichten kommen seitenweise, die neuesten zuerst: Umschlag, Struktur, Größe, Kennzeichen und die Kopfzeilen, die für Unterhaltungen und Abmeldelinks gebraucht werden. Texte folgen nach der Aufbewahrungsregel, kleine Nachrichten ganz, große in Teilen.

### 10.4 Vorrang und Zeitbudget

| Vorrang | Arbeit |
| --- | --- |
| 1 | Was der Nutzer gerade ansieht: die geöffnete Nachricht, ihr Anhang |
| 2 | Eingereihte Operationen und der Postausgang |
| 3 | Neue Post im Eingang, dann in den übrigen Ordnern |
| 4 | Kennzeichen und Verschwundenes nachziehen |
| 5 | Texte nach Regel vorladen |
| 6 | Ältere Geschichte auffüllen |

Jeder Lauf hat ein Zeitbudget: `sync(budget)`. Auf dem Desktop ist es unbegrenzt, in einem mobilen Hintergrundfenster sind es Sekunden. Deshalb schreibt jeder Schritt seinen Stand in derselben Transaktion wie seine Daten. Ein unterbrochener Lauf verliert höchstens eine Seite, und der nächste setzt dort auf (Prinzip 6).

### 10.5 Operationen

Eine Benutzeraktion wird zu einer Zeile in `operation`: Art, betroffene Exemplare, Parameter. In **derselben** Transaktion ändert sie den lokalen Bestand. Die Oberfläche zeigt das Ergebnis sofort, mit oder ohne Netz.

```mermaid
stateDiagram-v2
    [*] --> eingereiht
    eingereiht --> unterwegs
    unterwegs --> erledigt
    unterwegs --> eingereiht: wiederholbarer Fehler
    unterwegs --> gescheitert: endgültiger Fehler
    gescheitert --> [*]: lokal zurückgenommen, gemeldet
    erledigt --> [*]
```

* **Zusammenfassen.** Gegenläufige Operationen heben sich auf (gelesen, dann ungelesen), Ketten fallen zusammen (verschieben nach A, dann nach B).
* **Überlagern.** Solange eine Operation offen ist, gilt für ihre Felder der lokale Wert, auch wenn der Abgleich inzwischen den alten Serverstand liest. Sonst würde ein gerade archivierter Eintrag kurz wieder auftauchen.
* **Genau einmal.** `UIDPLUS` liefert beim Ablegen und Verschieben die neue UID, sodass eine Wiederholung erkennbar ist. Ohne `UIDPLUS` erkennt JMail abgelegte Nachrichten an ihrer `Message-ID` wieder.
* **Verschieben ohne `MOVE`** ist Kopieren, als gelöscht kennzeichnen und gezielt entfernen. Ohne `UIDPLUS` gibt es kein gezieltes Entfernen; dann bleibt die Nachricht als gelöscht gekennzeichnet und ausgeblendet, statt alle gelöschten Nachrichten des Ordners mitzureißen.
* **Scheitert eine Operation endgültig**, wird ihre lokale Wirkung zurückgenommen und der Fall als `Message` gemeldet, am Ort des Geschehens und nicht als Dialog.

### 10.6 Senden

1. Der Verfasser liefert HTML, Text und sein Dokument (11.9); der Kern baut daraus die MIME-Nachricht und friert sie als Bytes ein.
2. Sie kommt in `outbox`. „Senden rückgängig" ist eine Wartezeit an dieser Stelle.
3. `MailSubmission.submit` überträgt sie.
4. Danach folgen als gewöhnliche Operationen: in „Gesendet" ablegen, wenn der Anbieter das nicht selbst tut (eine Eigenschaft in der Anbietertabelle), den Entwurf löschen, das Original als beantwortet kennzeichnen.

Ohne Netz bleibt die Nachricht im Postausgang und geht beim nächsten Kontakt.

### 10.7 Neue Post

| Plattform | Im Vordergrund | Im Hintergrund |
| --- | --- | --- |
| Desktop | `IDLE` auf dem Eingang jedes Kontos | Dasselbe: Das Programm läuft im Infobereich weiter |
| Android | `IDLE` | Periodischer Lauf über WorkManager, frühestens alle 15 Minuten (k). Dauerhaftes `IDLE` bräuchte einen Vordergrunddienst, den neuere Android-Versionen für diesen Zweck zeitlich begrenzen (k) |
| iOS | `IDLE` | Gelegentliche Hintergrundaufgaben, deren Zeitpunkt das System bestimmt, je rund eine halbe Minute (k) |

Echtes Push auf Mobilgeräten geht nur über die Dienste von Apple und Google, und die verlangen einen Server, der die Postfächer beobachtet. Das ist der optionale Begleitdienst der Phase 9: ein Fall für Servlet, JAX-RS-Server und ORM der Familie, aber auch eine Frage des Vertrauens, weil er Zugang zu den Postfächern braucht (Q-M10). Die erste mobile Ausgabe kommt ohne ihn aus.

**Anzeige auf dem Desktop.** Neu ist, was nach dem ersten Abgleich eines Ordners ankommt (`ChangeBatch.arrived`), im Eingang liegt und weder gelesen noch gelöscht noch Entwurf ist. `NewMailModel` sammelt anderthalb Sekunden und macht daraus eine Benachrichtigung: bei einer Nachricht Absender und Betreff, bei mehreren Anzahl und Absender. Ein Klick holt das Fenster nach vorn und öffnet die Nachricht oder den Eingang. Wer ins Fenster zurückkehrt, hat sie gesehen; dann verschwindet sie. `notifications.enabled` schaltet alles ab, und eine zweite Instanz schweigt. Bis JMail im Infobereich weiterläuft (Phase 6), gibt es Benachrichtigungen nur bei laufendem Programm.

**Zahl am Symbol der Taskleiste.** `UnreadModel` zählt, was in den Eingängen aller Konten ungelesen, nicht gelöscht und kein Entwurf ist, und zwar im lokalen Speicher: Die Zahl steht auch ohne Netz und folgt jeder Änderung, ob hier oder auf dem Server. Ältere Post, die noch nicht abgeglichen ist, fehlt darin. `UnreadBadge` zeichnet sie, `TaskbarButton` setzt sie über FFM mit `ITaskbarList3::SetOverlayIcon`; ohne Ungelesenes ist nichts zu sehen, ab 100 steht dort „99+“. Der Schalter für Benachrichtigungen gilt dafür nicht. Windows vergisst das Bild, wenn der Explorer neu startet; beim nächsten Wechsel ins Fenster oder der nächsten Änderung ist es wieder da.

### 10.8 Unterhaltungen und Suche

Unterhaltungen bildet `Conversations` beim Eintreffen der Kopfdaten: über die Thread-Kennung des Servers, sonst über `References` und `In-Reply-To`. Sortiert und gruppiert wird lokal, damit es ohne Netz und über Konten hinweg gleich aussieht.

Die Suche fragt zuerst den lokalen Index und liefert sofort. Für Ordner, deren Texte nicht lokal liegen, stellt sie dieselbe Frage an den Server und mischt dessen Treffer nach.

### 10.9 Gmail

Gmail zeigt dieselbe Nachricht in jedem Ordner, dessen Label sie trägt. Mit `X-GM-EXT-1` gleicht JMail deshalb nur „Alle Nachrichten" vollständig ab und führt die übrigen Ordner als Sichten über die Labels; die Trennung von Inhalt und Exemplar trägt das ohne Sonderfall im Speicher. Ohne die Erweiterung verhält sich Gmail wie jeder andere Server, nur mit mehr Exemplaren je Inhalt.

---

## 11. Eingebetteter Browser

### 11.1 Drei Rollen, drei Profile

| Profil | Zeigt | Skript | Netz | Cookies und Speicher | Navigation |
| --- | --- | --- | --- | --- | --- |
| `mail` | Fremde HTML-Post | Aus | Gesperrt; Bilder erst nach Freigabe | Keine; nichts bleibt | Jeder Klick geht an JMail |
| `app` | Den Verfasser, eine eigene Anwendung; nur auf Android und iOS (11.9) | Nur das eigene | Keines; nur `jmail://app` | Keine | Keine |
| `web` | Webseiten in Tabs | An | Frei | Ein eigenes, dauerhaftes Profil | Frei; Downloads und Berechtigungen fragt JMail ab |

Die Profile teilen nichts: keinen Cookie, keinen Cache, keinen Prozess für fremde Inhalte. Eine Mail kann nicht sehen, wo der Nutzer im Web angemeldet ist, und eine Webseite sieht keine Mail.

### 11.2 Die Engine je Plattform

| | Desktop | Android | iOS |
| --- | --- | --- | --- |
| **Engine** | Chromium über CEF, im eigenen Prozess | System-WebView: aus Chromium gebaut und über den Store aktualisiert (k) | WKWebView auf WebKit |
| **`mail`** | Ja | Ja | Ja |
| **`app`** | Entfällt: der Verfasser läuft in JavaFX (11.9) | Ja | Ja |
| **`web`** | Tabs im Client | Custom Tabs: der Browser des Nutzers, meist Chrome, in seinem eigenen Prozess | `SFSafariViewController` |
| **Wer aktualisiert** | JMail (11.7) | Das System | Das System |

**iOS, offen gesagt.** Dort ist Chromium nicht zu haben. Apple verlangt für eingebettete Webinhalte WebKit; Ausnahmen gibt es nur in einzelnen Rechtsräumen und nur für Browser-Anwendungen mit eigener Berechtigung (k). JMail nimmt auf iOS WKWebView **[D]** (Q-M6, entschieden am 2026-12-08 mit der Begründung „Kompatibilität"). Für den Verfasser heißt das: Er muss in zwei Engines laufen. ember wird von Scala EE UI schon in Chromium, Firefox und WebKit geprüft (doc).

### 11.3 Der Vertrag

Das Präsentationsmodul beschreibt, **was** eine Web-Ansicht zeigt und **was sie darf**. Es kennt keine Engine.

```scala
// jmail-presentation: kein UI-Typ, keine Engine
final class WebContent(
    val profile: WebProfile,                                  // Mail, App, Web
    val document: ReadOnlyProperty[WebDocument],              // was geladen wird
    val remoteContent: ReadOnlyProperty[RemoteContentPolicy], // gesperrt, Bilder dieses Absenders, alles
    val resources: ResourceResolver,                          // eingebettete Teile; blockierend, im Hintergrund
    val events: WebEvents)                                    // linkActivated, loadState, contextMenu, keyUnhandled …
```

Jedes View-Modul hat eine Komponente `webPane(content) { … }`, die diesen Vertrag an ihre Engine bindet. Die Regeln aus 11.8 stehen im Vertrag und werden auf jeder Plattform von derselben Vertrags-Suite geprüft: Eine präparierte Nachricht darf auf keiner Engine ein Skript ausführen oder eine Anfrage ins Netz schicken.

### 11.4 Desktop: Chromium im eigenen Prozess (Q-M1)

```mermaid
flowchart LR
    subgraph jm["JMail.exe: GraalVM Native Image"]
        fx["JavaFX-Oberfläche"]
        svc["BrowserHost-Dienst"]
        core2["Kern: CDI, Abgleich, Speicher"]
        nat["jmail_native über FFM"]
    end
    subgraph bh["jmail-browser.exe: Startprogramm von CEF"]
        cl["jmail-browser.dll<br/>Client in C++"]
        br["Browser-Prozess"]
        rp["Renderer, GPU, Netzwerk<br/>in der Sandbox"]
    end
    svc -- "Pipe: Befehle" --> cl
    cl -- "Pipe: Ereignisse" --> svc
    cl --> br --> rp
    br -. "Kindfenster im JavaFX-Fenster" .-> fx
```

Google Chrome selbst ist kein einbettbares Produkt. Eingebettet wird **Chromium** über das Chromium Embedded Framework: dieselbe Darstellung (Blink), dieselbe Skript-Engine (V8), derselbe Netzwerkstapel, dieselbe Sandbox. CEF steht unter BSD-Lizenz. Diesen Weg hat der Eigentümer am 2026-12-08 entschieden, mit der Begründung „Sicherheit" **[D]**.

Dass Chromium in einem **eigenen Prozess** neben JMail läuft und nicht in das Native Image geladen wird, hat fünf Gründe:

1. **Die Sandbox.** Seit CEF M138 wird die Windows-Sandbox nicht mehr als Bibliothek zum Einbinden ausgeliefert. Sie steht nur zur Verfügung, wenn CEFs eigenes Startprogramm (`bootstrap.exe`, umbenennbar) den Client als DLL lädt; ein Programm mit eigenem `main` kann sie nur ausschalten, und ein eigenes Hilfsprogramm für Unterprozesse verträgt sich nicht mit ihr (web). Ein Native Image ist ein Programm mit eigenem `main`. Ein Mail-Client, der feindliches HTML ohne Sandbox zeigt, ist keine Option.
2. **Die Hauptschleife.** CEF und JavaFX wollen beide den Haupt-Thread und seine Nachrichtenschleife, unter macOS zwingend (k). Zwei Prozesse haben zwei.
3. **Die Standfestigkeit.** Stürzt Chromium ab oder hängt, lebt der Mail-Client weiter und startet den Host neu (Prinzip 8).
4. **Das Native Image.** JMail startet einen Prozess und liest und schreibt eine Pipe. Das ist gewöhnliches JDK, ohne Header von CEF, ohne Rückrufe aus fremden Threads in das Image. FFM bleibt bei dem, was JCommander bewiesen hat: Downcalls in eine eigene Bibliothek.
5. **Die Aktualisierung.** Chromium bekommt etwa alle vier Wochen eine neue Hauptversion und dazwischen Sicherheitskorrekturen (k). Ein eigener Prozess in einem eigenen Verzeichnis lässt sich tauschen, ohne das Image neu zu bauen (11.7).

JCommander hat diese Möglichkeit schon vorgesehen: Sein Abfrage-Protokoll ist so gebaut, dass es sich „unverändert über eine Pipe in einen Hilfsprozess verlagern" ließe (doc). JMail tut für den Browser genau das.

**Verworfen:**

| Weg | Warum nicht |
| --- | --- |
| CEF im Prozess, über FFM | Keine Sandbox (Grund 1), Streit um den Haupt-Thread, ein Absturz reißt alles mit. Die C-API von CEF besteht aus Strukturen voller Rückrufzeiger, bräuchte also Upcalls oder doch eine eigene C++-Schicht |
| JCEF | JNI und AWT; im Native Image neben JavaFX eine zweite Oberflächentechnik mit eigener Konfiguration |
| WebView2 unter Windows | Technisch reizvoll: Chromium von Edge, vom System gepflegt, nichts auszuliefern. Aber es ist nicht Chrome **[R]**, und es gibt es nur unter Windows. Der Vertrag aus 11.3 lässt es als weiteres Backend zu, falls die Pflege von CEF zu schwer wird |
| Das installierte Chrome fernsteuern | Fremde Fenster einhängen ist nicht stabil; Chrome zeigt seine eigene Oberfläche; die Fernsteuerung ist für das Standardprofil inzwischen gesperrt (k); nichts davon ist eine zugesicherte Schnittstelle |
| JavaFX WebView | WebKit in einer älteren Fassung, ohne Sandbox; nicht Chrome |
| Die ganze Oberfläche als Web-Anwendung in CEF | Löst das Einbettungsproblem, widerspricht aber dem Auftrag, Scala EE UI nativ je Plattform zu nutzen, und hilft mobil nicht |

### 11.5 Einbettung in das JavaFX-Fenster (Q-M2)

| | Kindfenster | Ohne Fenster (Off-Screen) |
| --- | --- | --- |
| **Wie** | Der Host erzeugt den Browser als Kindfenster des JavaFX-Fensters; Chromium zeichnet selbst, mit der Grafikkarte | Chromium zeichnet in einen Puffer; JMail zeigt ihn als Bild in der Szene und reicht jede Eingabe weiter |
| **Stärken** | Volle Geschwindigkeit; Eingabemethoden, Bedienungshilfen, Ziehen und Ablegen funktionieren von selbst | Teil der Szene: Überlagern, Beschneiden und Animieren wie bei jedem Knoten; überall gleich |
| **Schwächen** | JavaFX kann nichts darüber zeichnen; Fokus und Tastatur sind abzustimmen | Maus, Tastatur, Eingabemethoden, Mauszeiger, Aufklapplisten, Ziehen und Ablegen sind nachzubauen; Bedienungshilfen fehlen zunächst; jedes Bild wird kopiert |
| **Wo** | Windows; Linux über X11, auch unter Wayland, weil JavaFX dort über XWayland zeichnet **[A]** | macOS, wo ein Fenster eines fremden Prozesses nicht einzuhängen ist (k) |

**Empfehlung** **[P]**: Kindfenster unter Windows, Off-Screen als zweiter Weg im selben Protokoll. Beide brauchen in CEF den Alloy-Stil, den es seit M125 auch unter dem Chrome-Startcode gibt, für fremde Elternfenster und für fensterlose Browser (web). Der Durchstich D0.1 entscheidet mit Messwerten.

Stand (2026-12-22): Den Host gibt es für Windows und Linux (`native/browser`); der für Linux startet auf Ubuntu mit Sandbox (Rauchtest des installierten DEB auf GitHub), im Fenster gesehen hat ihn dort noch niemand. Unter macOS fehlt der Off-Screen-Weg. Wo kein Browser laufen kann, zeigt der Lesebereich den Text der Nachricht (`MailWebPane`, `MailDocument.text`): unter macOS immer, sonst nach dem letzten vergeblichen Start. Fremdes HTML läuft nie ohne Sandbox.

Regeln für das Kindfenster:

* **Nichts aus der Szene überlagert einen Web-Bereich.** Was darüber erscheinen soll, ist ein eigenes Fenster: Menüs und Tooltips sind das in JavaFX ohnehin, für alles andere gibt es das `PopoverWindow` von Scala EE UI (doc).
* **Während einer Bewegung steht ein Standbild.** Beim Ziehen eines Tabs, beim Verschieben eines Teilers und unter einem abgedunkelten Dialog liefert der Host ein Bild, und das Kindfenster ist versteckt.
* **Ein Web-Bereich liegt nie in einem rollenden Behälter.** Er rollt seinen Inhalt selbst.
* **Lage und Größe meldet eine Platzhalter-Komponente**, in Pixeln des Fensters und mit dem Skalierungsfaktor (XR-M1).
* **Tastatur.** Was die Seite nicht verbraucht, meldet der Host als `keyUnhandled`; JMail schickt es durch die Keymap. So wirken die Befehle auch, wenn der Fokus im Browser liegt.
* **Fokus.** Tab aus der Seite heraus meldet der Host; JMail setzt den Fokus auf das nächste Control und umgekehrt.

### 11.6 Das Browser-Host-Protokoll

Zwei Byteströme, Standardeingabe und Standardausgabe des Hosts **[A]** (A-M3). Rahmen mit Länge, Art und Kennung; Steuernachrichten als JSON, gelesen und geschrieben mit `scala-ee-json`; Ressourcen und Bilder als Rohdaten in Stücken mit Flusskontrolle. Der erste Austausch nennt Protokollversion und Chromium-Version. Die Nachrichten stehen in Anhang A.

Es gilt JCommanders Regel für native Bibliotheken sinngemäß: **Der Host entscheidet nichts.** Er fragt (darf diese Ressource geladen werden, wohin geht diese Navigation, wohin dieser Download), und die Regeln liegen im Kern.

### 11.7 Lebenszyklus und Aktualisierung

* **Start.** Der Host startet nach dem Hauptfenster im Hintergrund und hält einen Browser vorgewärmt, damit die erste Nachricht ohne Wartezeit erscheint (B-M2). Ohne laufenden Host zeigt der Lesebereich die Textfassung.
* **Absturz.** Bricht die Pipe ab oder bleibt der Herzschlag aus, startet der Dienst den Host neu und lädt die sichtbaren Ansichten wieder. Stürzt nur ein Renderer ab, meldet der Host das, und die Ansicht lädt ihre Seite von selbst neu, je Seite einmal.
* **Ende.** JMail beendet den Host geordnet; verschwindet JMail, beendet sich der Host selbst, sobald seine Eingabe schließt.
* **Mehrere Hosts zugleich.** Chromium lässt je `root_cache_path` nur einen Prozess zu; startet ein zweiter, öffnet der erste von sich aus ein eigenes Browserfenster („New Tab“). Jeder Host nimmt deshalb das erste freie Verzeichnis `%TEMP%\jmail-browser-<n>` und hält dessen Sperrdatei, solange er läuft; ein doppelter Start zeigt auf keinen Fall ein Fenster (`OnAlreadyRunningAppRelaunch`).
* **Aktualisierung** (Q-M11). Wer Chromium ausliefert, übernimmt die Pflicht, es aktuell zu halten; ein veralteter Browser ist die größte einzelne Angriffsfläche des Clients (R-M5). Der Host liegt deshalb als eigene Komponente unter `browser/<version>/`. Ein Aktualisierer lädt ein signiertes Paket, prüft Signatur und Hash und schaltet beim nächsten Start um. Das Protokoll ist über eine Version hinweg verträglich, damit Host und JMail nicht im Gleichschritt erscheinen müssen. Dafür braucht es einen Ort zum Herunterladen und einen Signaturschlüssel; beides stellt der Eigentümer. Bis dahin kommt der Browser mit dem Installer.

### 11.8 HTML-Post anzeigen

Der Grundsatz **[P]**: Die Sicherheit einer Nachricht hängt nicht davon ab, dass JMail ihr HTML richtig bereinigt. Zwei Parser, die dasselbe HTML verschieden verstehen, sind eine bekannte Quelle von Lücken. Deshalb liest nur die Engine das HTML, und die Engine setzt durch, was es darf.

| Regel | Desktop (CEF) | Android (WebView) | iOS (WKWebView) |
| --- | --- | --- | --- |
| Kein Skript | In den Einstellungen des Browsers aus | In den Einstellungen aus | In den Seiteneinstellungen aus |
| Jede Anfrage wird abgefangen | Anfrage-Handler des Profils: erlaubt ist nur `jmail-msg://`, alles andere wird abgebrochen | `shouldInterceptRequest`, dazu Netzlast gesperrt | Inhaltsregeln, dazu ein eigener Schema-Handler |
| Eingebettete Teile | Aus dem Bestand, über `ResourceResolver` | Ebenso | Ebenso |
| Externe Bilder nach Freigabe | Nur `https`, nur Bilder, ohne Cookies und ohne Referrer | Ebenso | Ebenso |
| Navigation | Wird abgebrochen und als Ereignis gemeldet | Ebenso | Ebenso, über den Navigations-Delegaten |
| Formulare, Pop-ups, Downloads | Gesperrt | Gesperrt | Gesperrt |
| Cookies, Speicher, Cache | Profil nur im Arbeitsspeicher | Eigenes Profil **[A]** | Nicht dauerhafter Datenspeicher |
| Content Security Policy | Als Kopfzeile der ausgelieferten Seite: nichts außer eingebetteten Teilen und Inline-Stilen | Ebenso | Ebenso |
| Prozess-Sandbox | Ja (11.4) | Ja, die der WebView | Ja, die von WebKit |

Was JMail vor dem Laden selbst tut, ist wenig und nicht sicherheitstragend: den Text in UTF-8 wandeln, ihn in eine Hülle mit Grundstil und Darstellungsmodus setzen, `cid:`-Verweise auf `jmail-msg://` abbilden und feststellen, ob die Nachricht externe Inhalte hätte, damit die Oberfläche die Freigabe anbieten kann.

**Freigabe.** „Einmal anzeigen" gilt für die offene Nachricht, „Absender vertrauen" für alle Nachrichten dieser Adresse (`trustedSenders` in `config.json`). Das Vertrauen gilt auch unter der Vorgabe `remoteContent = "blocked"`; gesperrt heißt „außer bei Absendern, denen man vertraut". `"allowed"` gibt alle frei. „Vertraute Adressen" zeigt die Liste, nimmt Adressen auf und nimmt sie zurück; die offene Nachricht folgt sofort. Groß- und Kleinschreibung zählt nicht. Vertrauen heißt nur das: Eine Warnung vor gefälschten Absendern fragt diese Liste nicht.

**Links.** Ein Klick öffnet nichts von selbst. JMail zeigt das wirkliche Ziel, warnt bei Verwechslungsgefahr in internationalen Domänennamen und öffnet dann nach Wahl in einem Tab des Clients oder im Standardbrowser.

**Eine Nachricht je Ansicht.** Die erste Ausgabe zeigt im Web-Bereich eine Nachricht; die Unterhaltung ist eine native Liste, deren gewählte Nachricht dort erscheint. Mehrere aufgeklappte Nachrichten in einem Dokument verlangen ein eigenes kleines Skript in einer Hülle um skriptlose Rahmen. Das ist machbar, schwächt aber die Regel „kein Skript" und kommt erst mit eigener Prüfung (Q-M18).

### 11.9 Der Verfasser (Q-M5)

Native Textfelder haben je Plattform ein anderes Modell, und keines kann fremdes HTML verlustfrei tragen. Der Verfasser ist deshalb auf allen Plattformen **ein** Editor, `scala-ee-ui-ember` (früher `scalajs-ember`), der Editor des Eigentümers **[D]** (Q-M5, entschieden am 2026-12-08 mit der Begründung „Wiederverwendbarkeit"). Sein Wirt ist je Plattform verschieden:

* **Desktop: ember in JavaFX** **[D]** (entschieden am 2026-12-15: „ember Editor wird in Java FX laufen"). ember wird dafür beim Eigentümer vorbereitet und erweitert (XR-M6); JMail ändert ember nicht. **Stand 2026-12-18:** ember läuft so im Verfasser, auf der JVM und im Native Image. Dort braucht es nur einen Eintrag: das Stilblatt des Menübands (`ember/editor/**/*.css`); Symbole und Texte sind Code. `JMail.exe` ist damit 107 MiB groß (vorher 86 MiB), das MSI 186 MiB (vorher 180 MiB). Der Verfasser ist damit ein Teil des Fensters wie jede andere Ansicht: kein Profil `app` in CEF, keine Host-Brücke, keine Pipe zwischen Editor und View-Model. Der Browser-Host trägt auf dem Desktop nur noch `mail` und `web`.
* **Android und iOS:** ember auf `scala-ee-ui-browser`, geladen im Profil `app` der System-Engine, bis Scala EE UI dort einen anderen Weg bietet.
* **Nativ bleibt alles um den Text herum:** Absender, Empfänger mit Vervollständigung, Betreff, Anhänge, Symbolleiste. Die Symbolleiste ruft Befehle des View-Models auf; der Editor meldet zurück, was an der Schreibmarke gilt (fett, Liste, Link).
* **Die Host-Brücke** gibt es nur mobil: ein Kanal für JSON-Nachrichten in beide Richtungen, mit derselben Schnittstelle in Scala.js auf beiden Plattformen und je einer Umsetzung: der Nachrichten-Listener der WebView, der Skript-Nachrichten-Handler von WKWebView. Die Dokumente liegen in `jmail-domain`. Auf dem Desktop spricht das View-Model den Editor direkt an, über dieselben Befehle und Meldungen.
* **Das Dokument** des Entwurfs ist das von ember. HTML und Textfassung rendert der Verfasser und übergibt sie beim Speichern und Senden; die MIME-Nachricht baut der Kern (10.6).
* **Zitate.** Beim Antworten steht das Original unverändert unter dem eigenen Text, dargestellt nach den Regeln des Profils `mail`. Wer es bearbeiten will, wandelt es in ein Textzitat. So muss ember kein fremdes HTML in sein Schema zwingen. *Stand 2026-12-18:* gebaut ist das Textzitat: Antwort und Weiterleitung tragen den Text des Originals, ein formatierter Entwurf zeigt ihn als Zitat (ember: `QuoteNode`, im HTML `blockquote type="cite"`, in der Textfassung `> `). Das unveränderte Original darunter fehlt noch.
* **Nur Text** geht ohne Web-Engine: Dann ist der Verfasser ein natives Textfeld. Das ist zugleich der Rückfall, falls ember auf einer mobilen Engine mit Bildschirmtastatur und Autokorrektur nicht trägt (R-M14).

### 11.10 Browser-Tabs

Das Profil `web` macht aus dem Mail-Client einen Ort, an dem ein Link nicht aus dem Programm herausführt: Tab-Leiste und Adresszeile in JavaFX, darunter ein Web-Bereich. Enthalten sind Verlauf, Vor und Zurück, Neuladen, Suchen in der Seite, Zoom, Drucken und PDF-Ausgabe, Downloads mit Ziel und Fortschritt in JMail, Abfragen für Berechtigungen (standardmäßig abgelehnt), neue Fenster als neue Tabs. Nicht enthalten ist, was in 4.3 steht. Der Befehl „Im Standardbrowser öffnen" ist immer da.

---


## 12. Oberfläche

### 12.1 Ein Präsentationsmodul, drei View-Module

`jmail-presentation` enthält alles an der Oberfläche, was kein Widget ist. Je Plattform baut ein View-Modul daraus mit Scala EE UI die Ansichten der Plattform.

| Im Präsentationsmodul, einmal | Im View-Modul, je Plattform |
| --- | --- |
| Was gewählt und was offen ist | Wie es angeordnet ist: drei Bereiche, Stapel, Tabs |
| Welche Zeilen eine Liste hat und was in einer Zeile steht | Wie eine Zeile aussieht |
| Welche Befehle es gibt und wann sie gelten | Was sie auslöst: Taste, Menü, Symbolleiste, Wischgeste |
| Formularobjekte, Regeln, Fehlermeldungen als Schlüssel | Eingabefelder, Tastaturen, Auswahldialoge |
| Was eine Web-Ansicht zeigt und was sie darf (`WebContent`) | Die Engine und ihre Einbettung |
| Texte als Katalogschlüssel | Formatierung von Datum, Zahl und Größe |

**Ein View-Modul enthält keine Regel.** Steht in einer Ansicht eine Entscheidung, die nicht Darstellung ist, gehört sie ins View-Model. Das ist die Bedingung dafür, dass drei Oberflächen dasselbe tun, und es macht die View-Models ohne Toolkit prüfbar (Abschnitt 20).

### 12.2 View-Models

View-Models sind keine Beans. Sie entstehen über eine Fabrik-Bean (`ViewModels`), weil sie vielfach vorkommen und Zustand tragen (Regel aus JCommander, doc).

| View-Model | Zustand | Absichten |
| --- | --- | --- |
| `WorkspaceModel` | Konten mit ihrem Zustand, Navigation (12.3), laufende Arbeit, Hinweise | Konto wählen, abgleichen, Hinweis schließen |
| `FolderTreeModel` | Konten und Ordner als Baum mit Rolle und Zähler; gemeinsamer Eingang | Wählen, auf- und zuklappen, anlegen, umbenennen, Nachrichten annehmen |
| `MessageListModel` | Abfrage (Ordner, Filter, Sortierung, Gruppierung), Zeilen (12.4), Auswahl | Öffnen; Auswahl ändern; alles Weitere sind Befehle auf der Auswahl |
| `ConversationModel` | Nachrichten der Unterhaltung, die gewählte Nachricht mit Kopf und Anhängen, ihr `WebContent`, Stand der Freigabe externer Inhalte | Nachricht wählen, externe Inhalte freigeben, Anhang öffnen oder speichern |
| `ComposerModel` | Der Entwurf als Property-Objekt (12.6), Prüfergebnis, Zustand an der Schreibmarke, der Editor (Desktop: ember in JavaFX; mobil: `WebContent` im Profil `app`), Speicherstand | Senden, speichern, verwerfen, anhängen, Format setzen |
| `AccountSetupModel` | Schritte: Adresse, Autokonfiguration, Anmeldung, Probe; Formular mit Prüfung | Weiter, zurück, Server von Hand setzen, anmelden |
| `SettingsModel` | Die Einstellungen aus dem Zustandsbaum, unverändert als Property-Objekte | Keine eigenen: Die Formulare schreiben in den Baum |
| `SearchModel` | Anfrage, Treffer (erst lokal, dann vom Server), Fortschritt | Suchen, Bereich wählen, Treffer öffnen |
| `ActivityModel` | Postausgang, eingereihte und gescheiterte Operationen, Abgleich je Konto | Senden zurücknehmen, wiederholen, verwerfen |
| `BrowserTabsModel` (nur Desktop) | Tabs mit Adresse, Titel, Ladezustand und je einem `WebContent` im Profil `web`; Downloads | Öffnen, schließen, vor, zurück, neu laden, im Standardbrowser öffnen |

### 12.3 Navigation ist Zustand

Was gewählt ist und was offen ist, steht in Haltern des Präsentationsmoduls. Der Desktop zeigt alles zugleich, ein Telefon zeigt dieselbe Lage als Stapel. Beides sind Sichten auf dieselben Halter.

```scala
// jmail-presentation
enum Screen:
  case Folders
  case Messages(query: ListQuery)
  case Conversation(ref: ConversationRef)
  case Composer(draft: DraftRef)
  case Search, Settings, AccountSetup

final class Navigation:
  val folder       = Property(Option.empty[FolderRef])        // gewählter Ordner oder gemeinsamer Eingang
  val conversation = Property(Option.empty[ConversationRef])  // was der Lesebereich zeigt
  val documents    = ListProperty[Document]()                 // Verfasser, eigens geöffnete Unterhaltungen, Browser-Tabs
  val screens      = ListProperty[Screen]()                   // dieselbe Lage als Stapel
  def compose(seed: DraftSeed): Unit                          // legt einen Entwurf an und öffnet seinen Verfasser
```

* **Desktop:** `folder` treibt die Liste, `conversation` den Lesebereich, `documents` die Tabs.
* **Telefon:** `screens` ist der Stapel. Scala EE UI bildet eine Liste von Bildschirmen auf einen Navigations-Controller ab: Ein Eintrag am Ende schiebt eine Ansicht auf, ein entfernter nimmt sie weg, und die Zurück-Geste des Nutzers schreibt die Komponente in die Liste zurück (doc). Unter Android nimmt die Zurück-Taste denselben Weg.
* **Tablet:** zwei Bereiche über denselben Haltern, später.

Die Navigation ist Teil der Sitzung in `config.json` (18.5): JMail öffnet sich, wie es geschlossen wurde, und übersteht unter Android den Tod des Prozesses.

### 12.4 Die Nachrichtenliste

Ein Ordner kann eine Million Nachrichten haben. Eine Million Property-Objekte wären falsch, und eine Liste, die erst nach dem Laden aller Zeilen erscheint, auch. Der Grundsatz **[P]**: **Listen sind Werte, Formulare sind Property-Objekte.**

* **Der Index.** Für die aktuelle Abfrage hält das View-Model die Kennungen aller Zeilen in Sortierfolge, als Feld von Zahlen: acht Byte je Zeile, acht Megabyte für eine Million. Die erste Seite kommt sofort mit einer begrenzten Abfrage; der Rest des Index folgt im Hintergrund in Stücken. Die Länge der Liste steht vorher fest, aus dem Zähler des Ordners.
* **Die Zeilen.** Eine Zeile ist ein unveränderlicher Wert: Absender, Betreff, Vorschau, Datum, Kennzeichen, Anhang, Zahl der Nachrichten in der Unterhaltung. Zeilen werden seitenweise über ihre Kennungen geladen und in einem begrenzten Seiten-Cache gehalten. Was noch nicht geladen ist, erscheint als Platzhalter.
* **Eine Property je sichtbarer Zelle, nicht je Nachricht.** Die Zelle einer Listenkomponente fragt das View-Model nach dem Halter ihrer Zeile; er lebt so lange wie die Zelle. Sichtbar sind ein paar Dutzend.
* **Änderungen.** Der Änderungsbus (9.7) nennt, welche Exemplare kamen, gingen oder sich änderten. Das View-Model trägt das in den Index ein und meldet Einfügungen, Entfernungen und Bereiche zum Neuzeichnen, sodass Auswahl und Rollposition stehen bleiben. Ändert sich sehr viel auf einmal, baut es den Index neu auf und verankert sich an der gewählten Zeile.

```scala
// jmail-presentation: Skizze
final class MessageListModel(store: Store, changes: ChangeBus, app: AppThread):
  val query     = Property(ListQuery.empty)
  val rows      : ReadOnlyListProperty[RowRef]             // nur Kennungen, in Sortierfolge
  val selection = ListProperty[RowRef]()
  def row(ref: RowRef): ReadOnlyProperty[RowState]         // Loading | Loaded(MessageRow); für die Dauer einer Zelle
```

Ob eine `ListProperty` mit einer Million Kennungen auf jeder Plattform trägt, misst der Durchstich D0.3. Auf dem Desktop trägt sie **[V]** (D0.3, `docs/d03`): 40 ms zum Aufbau, rund 30 MB, durchgehend 60 Bilder je Sekunde beim Rollen, wie eine einfache Liste von JavaFX. XR-M3 bleibt für Android und iOS offen. Mobil hält die Aufbewahrungsregel (9.9) die Listen ohnehin kleiner. Den Index liest der Speicher am ORM vorbei als Spalte von Zahlen (`Session.rows` oder ein schmaler Weg, den XR-M8 nennt): eine Million Zeilen kosten über FFM 51 ms auf HotSpot und 100 ms im Native Image (D0.3).

Der gemeinsame Eingang, eine Suche und ein Filter sind dieselbe Mechanik mit einer anderen Abfrage.

### 12.5 Befehle

Wie bei JCommander ist ein Befehl eine Methode einer Bean, und **seine Parameter sind seine Voraussetzungen** (doc): Der Dispatcher löst jeden Parameter aus den Fähigkeiten dessen auf, was gerade den Fokus hat. Lässt sich einer nicht auflösen, ist der Befehl deaktiviert, in Menü, Symbolleiste und Kontextmenü gleichermaßen.

```scala
// jmail-presentation: Befehlssätze sind Beans, gefunden über Instance[CommandSet]
@Singleton
class MessageCommands(operations: OperationQueue, navigation: Navigation) extends CommandSet:

  @Command("message.archive")
  def archive(target: HasMessages): Unit =
    operations.enqueue(Operation.move(target.entries, FolderRole.Archive))

  @Command("message.reply")
  def reply(target: HasFocusedMessage): Unit =
    navigation.compose(DraftSeed.reply(target.entry, toAll = false))
```

| Gruppe | Beispiele | Fähigkeit |
| --- | --- | --- |
| Nachricht | `message.archive`, `.delete`, `.move`, `.markRead`, `.flag`, `.junk`, `.reply`, `.replyAll`, `.forward` | `HasMessages`, `HasFocusedMessage` |
| Verfassen | `compose.new`, `.send`, `.save`, `.discard`, `.attach`, `.bold`, `.link` | `HasDraft` |
| Ordner | `folder.create`, `.rename`, `.delete`, `.emptyTrash`, `.sync` | `HasFolder` |
| Navigation | `go.inbox`, `go.nextUnread`, `go.search`, `go.settings` | keine |
| Browser | `web.open`, `.back`, `.forward`, `.reload`, `.find`, `.openExternal` | `HasWebView` |
| Anwendung | `app.syncAll`, `app.offline`, `app.quit` | keine |

**Auslöser je Plattform.** Die Befehle sind überall dieselben, verschieden ist, was sie auslöst:

* **Desktop:** die Keymap als Daten, wie bei JCommander: eine mitgelieferte Standardbelegung, Abweichungen in `config.json`, Kontexte von innen nach außen entlang des Fokus (`textInput`, `composer`, `reader`, `list`, `browser`, `global`). Tasten, die eine Webseite nicht verbraucht, kommen als `keyUnhandled` zurück und gehen durch dieselbe Keymap (11.5).
* **Telefon:** Symbolleiste, Menü und Wischgesten. Auch die Zuordnung von Wischrichtung zu Befehl ist Daten.
* **Benachrichtigungen:** Eine Aktion trägt die Kennung des Befehls und die des Exemplars. Sie läuft ohne Oberfläche, wenn sich die Parameter des Befehls aus der Benachrichtigung auflösen lassen: archivieren, als gelesen kennzeichnen, löschen.
* **Vom System:** `mailto:`-Links, „Teilen mit" und das Öffnen einer `.eml`-Datei rufen `compose.new` beziehungsweise einen Öffnen-Befehl mit Parametern auf.

### 12.6 Formulare und Prüfung

Kontoeinrichtung, Einstellungen und der Kopf des Verfassers sind Formulare auf `scala-ee-ui-forms`, geprüft mit `scala-ee-validation`. Das Formularobjekt ist zugleich das Modell: Dieselben Halter sind an die Eingabefelder gebunden, tragen die Regeln und werden vom JSON Mapper gespeichert.

```scala
// jmail-presentation: der Entwurf als Property-Objekt
final class Draft:
  val identity    = Property(IdentityRef.default)
  val to          = ListProperty[Recipient]()
  val cc          = ListProperty[Recipient]()
  val bcc         = ListProperty[Recipient]()
  val subject     = Property("")
  val attachments = ListProperty[AttachmentRef]()
  val body        = Property(BodyState.empty)        // Stand des Verfassers, gepflegt über die Host-Brücke
```

* **Regeln** sind die der Validation; die Syntax einer Adresse prüft derselbe Parser, der sie später liest (`jmail-mime`). Meldungen sind Katalogschlüssel.
* **Ungespeicherte Änderungen** beantwortet die Änderungsverfolgung des JSON Mappers (`track`) (doc), nicht eine eigene Buchführung.
* **Automatisches Speichern.** Ein Entwurf wird entprellt lokal gespeichert und danach als gewöhnliche Operation im Entwurfsordner des Servers abgelegt. Das Dokument des Verfassers liegt nur lokal; ein Entwurf von einem anderen Gerät oder aus einem anderen Client wird aus seinem HTML eingelesen, soweit das Schema von ember es trägt (XR-M6). *Stand 2026-12-18:* Entwürfe vom Server lassen sich weiterschreiben (`ReaderModel.draftSource`, `MailHtml.document`): Text, Formatierung, Anhänge, Blindkopie und der Bezug auf die beantwortete Nachricht kommen mit. Bilder im Text werden zu Anhängen, weil ember nur `https`-Bilder kennt; fehlt sonst etwas, sagt es das Fenster. Auf dem Server gespeichert wird auf Knopfdruck, und der neue Entwurf ersetzt den alten. *Stand 2026-12-20:* Lokal sichert JMail von selbst, beim Schreiben höchstens alle zwei Sekunden und beim Schließen des Fensters durch das Programmende (`DraftKeeper`, Tabelle `draft`, Dateien in der Blob-Ablage). Beim nächsten Start öffnet sich jeder so gesicherte Entwurf wieder, in einer zweiten Instanz nicht. Die Kopie geht, sobald die Nachricht im Postausgang liegt, auf dem Server gespeichert oder verworfen ist. Das Ablegen auf dem Server von selbst, als Operation der Warteschlange, fehlt noch.

### 12.7 Die Desktop-Ansicht

```
┌──────────────────────────────────────────────────────────────────────────────┐
│ Kopfleiste: Konto · Suche · Befehle                                          │
├────────────┬─────────────────────────┬───────────────────────────────────────┤
│ Ordner     │ Nachrichten             │ [Lesen] [Entwurf] [Web: Beispiel]     │
│  Eingang 3 │  ● Absender  Betreff    │ Von, An, Datum, Anhänge      (nativ)  │
│  Entwürfe  │    Absender  Betreff    │ ┌───────────────────────────────────┐ │
│  Gesendet  │    …                    │ │ Web-Bereich im Profil mail        │ │
│  Archiv    │                         │ │ (Chromium im Browser-Host)        │ │
│            │                         │ └───────────────────────────────────┘ │
├────────────┴─────────────────────────┴───────────────────────────────────────┤
│ Statuszeile: Abgleich · Postausgang · Hinweise                               │
└──────────────────────────────────────────────────────────────────────────────┘
```

* **Fenster** mit eigener Kopfleiste über die Komponenten von `scala-ee-ui-javafx-controls`, wie JCommander (doc).
* **Ordnerbaum und Nachrichtenliste** sind virtualisierte JavaFX-Controls. Die Liste gibt es als Tabelle mit Spalten und als zweizeilige Liste; beide zeichnen nur leichte Textknoten.
* **Der Lesebereich** hat einen nativen Kopf und darunter den Web-Bereich. Was über dem Web-Bereich steht, kommt von JMail und nie aus der Nachricht: Absender, Empfänger, Anhänge und die Leiste für externe Inhalte kann eine Mail nicht nachbauen, weil sie dort nicht zeichnen kann.
* **Tabs** entstehen aus `documents`: Verfasser, eigens geöffnete Unterhaltungen, Browser-Tabs. Ein Verfasser lässt sich in ein eigenes Fenster lösen.
* **Der Verfasser** hat native Felder für Absender, Empfänger mit Vervollständigung, Betreff und Anhänge, eine native Symbolleiste und darunter ember in JavaFX (11.9).
* **System:** Symbol im Infobereich mit Zähler, Benachrichtigungen mit Aktionen, Anmeldung als Programm für `mailto:` und `.eml`, Ziehen und Ablegen (Nachrichten auf Ordner, Dateien in den Verfasser, Anhänge hinaus), Drucken über die Engine.
* **Regeln des Web-Bereichs** aus 11.5: nichts aus der Szene darüber, Standbild während einer Bewegung, kein rollender Behälter.

### 12.8 Android und iOS

| | Android | iOS |
| --- | --- | --- |
| **Wurzel** | Eine `UiActivity`; der Baum hängt in `onCreate` ein (doc) | Der View eines View-Controllers, von der Wirtsanwendung eingehängt (doc) |
| **Navigation** | `screens` als Stapel; Zurück-Taste und Zurück-Geste | Navigations-Controller über `screens` (doc) |
| **Listen** | `RecyclerView` als Zellen-Host über einer `ReadOnlyListProperty` (doc) | `UITableView` als Zellen-Host (doc) |
| **Lesen und Verfassen** | `WebView` in `mail` und `app` | `WKWebView` in `mail` und `app` |
| **Links** | Custom Tabs | `SFSafariViewController` |
| **Gesten** | Wischen auf Zeilen, Ziehen zum Aktualisieren | Wischaktionen der Tabelle, Ziehen zum Aktualisieren |
| **Zustand über Neustarts** | `retained(…)` hält das `WorkspaceModel` über einen Konfigurationswechsel (doc); den Tod des Prozesses übersteht, was in `config.json` und im Bestand steht | Sitzung in `config.json` |
| **Vom System** | Teilen-Ziel, `mailto:`, Benachrichtigungskanäle je Konto | Teilen-Erweiterung später, `mailto:`, Benachrichtigungen |

Beide Ansichten werden im Idiom ihrer Plattform geschrieben, mit deren Themen, Schriften und Abständen. Geteilt sind die View-Models, nicht das Aussehen.

### 12.9 Sprache, Themen, Bedienungshilfen

* **Sprache.** Kern und View-Models liefern `Message(key, args)`. Zu Text wird das erst in der Oberfläche, über die Laufzeit für Übersetzungen von Scala EE UI (doc). Wie in JCommander steht jeder Text englisch als `i18n"…"` im Code des View-Moduls; je Sprache gibt es ein `object` mit den Übersetzungen (`ui.desktop.i18n`, `Languages.all`, 16 Sprachen), und `LanguagesSpec` prüft, dass keiner fehlt. `general.locale` wählt die Sprache: `system` (Vorgabe) oder ein Kürzel wie `de`; was JMail nicht spricht, wird englisch. Der Wechsel über „Ansicht“, „Sprache“ gilt im Hauptfenster sofort, in anderen Fenstern beim nächsten Öffnen. Die Wörter um ein Zitat sind Teil der Mail und liegen darum im Präsentationsmodul (`QuoteWords`); erkannt werden sie in jeder Sprache. Ein anderes View-Modul braucht eigene Texte **[A]**. Datum, Zahl und Größe formatiert das View-Modul mit den Mitteln der Plattform (5.3).
* **Themen.** Hell und dunkel, dem System folgend. HTML-Post wird hell dargestellt, solange sie kein dunkles Schema erklärt; ein erzwungenes Dunkel ist eine Einstellung der Hülle (11.8), kein Eingriff in das HTML.
* **Bedienungshilfen.** Native Controls bringen sie mit. Ein Web-Bereich als Kindfenster bringt die von Chromium mit; im Off-Screen-Modus fehlen sie zunächst (R-M15). Mobil kommen sie von der Engine des Systems.

---

## 13. Plattform-Ports & Backends

### 13.1 Die Ports

Alles, was der Kern von einer Plattform braucht, ist ein Trait in `jmail-spi`. Die Spalten nennen das Backend je Plattform.

| Port | Aufgabe | Desktop | Android | iOS |
| --- | --- | --- | --- | --- |
| `TransportConnector` | TCP mit TLS öffnen, Zertifikat prüfen, Zeitgrenzen (13.2) | JSSE (`platform-jvm`), Vertrauen nach 14.1 | JSSE mit den Wurzeln der Plattform (`platform-jvm`) | Netzwerk-API des Systems über den C-Shim **[A]** (A-M17) |
| HTTP des JAX-RS-Clients | Kein eigener Port: die Engine des Clients der Familie | `java.net.http` | XR-UI3 | XR-UI3 |
| `SqliteDriver` | Die Datenbank (9.2) | FFM | AndroidX oder Plattform | `libsqlite3` |
| `AppFiles` | Verzeichnisse für Daten, Blobs, Cache und Protokolle; temporäre Dateien; freier Platz | Nutzerprofil (14.4) | Verzeichnisse der App | Verzeichnisse der App, mit Datenschutzklasse |
| `SecretStore` | Geheimnisse je Konto lesen, schreiben, löschen | Windows: Anmeldeinformationsverwaltung über `jmail_native`. Linux: Secret Service. macOS: Schlüsselbund | Schlüssel im Android Keystore, damit verschlüsselte Datei | Schlüsselbund |
| `Crypto` | SHA-256, HMAC, PBKDF2 für SCRAM, sicherer Zufall | JCA (`platform-jvm`) | JCA (`platform-jvm`) | CommonCrypto und Security über C |
| `Charsets` | Text nach Zeichensatznamen dekodieren und kodieren | `java.nio.charset`, alle Zeichensätze im Image (14.1) | `java.nio.charset` | Zeichenkodierungen des Systems über C **[A]** |
| `Tasks` | Hintergrundarbeit, benannte Arbeiter, Zeitgeber | Virtuelle Threads, Plattform-Threads für FFM | Begrenzter Pool | Threads der Laufzeit |
| `AppThread` | Wechsel auf den Thread der Oberfläche | FX Application Thread | Main Looper | Main Queue |
| `Connectivity` | Netz vorhanden, getaktet, Wechsel | Netzstatus des Systems über `jmail_native`; sonst lehrt der Fehler | `ConnectivityManager` | Pfadüberwachung des Systems |
| `BackgroundScheduler` | Läufe, wenn die Oberfläche nicht offen ist | Im Prozess: Das Programm bleibt im Infobereich | WorkManager | Hintergrundaufgaben des Systems |
| `Notifier` | Benachrichtigung mit Aktionen zeigen und zurückziehen; Zähler am Symbol | Windows: Benachrichtigungen des Systems über `jmail_native` | Benachrichtigungskanäle | UserNotifications |
| `AuthorizationUi` | Anmeldung im Systembrowser (8.6) | Standardbrowser und Loopback-Empfänger | Custom Tabs und App-Link | `ASWebAuthenticationSession` |
| `ExternalBrowser` | Adresse im Standardbrowser, Datei mit dem Standardprogramm öffnen | Shell des Systems über `jmail_native`; `xdg-open`; `open` | Intent | Öffnen über die Anwendung |
| `Interaction` | Rückfragen des Kerns an den Nutzer, ohne UI-Typ: Zertifikat bestätigen, Senden ohne Betreff | Dialog im View-Modul | Dialog im View-Modul | Hinweis im View-Modul |
| `Log` | Protokollieren (18.6) | Datei, rollierend | Systemprotokoll und Datei | Systemprotokoll und Datei |
| `Clock` | Zeit; im Test gestellt | System | System | System |

Gebaut auf dem Desktop (2026-12-22), je Port eine Bean, die das Backend des Systems wählt (`DesktopSecretStore`, `DesktopNotifier` in `platform-desktop`):

| | Windows | Linux | macOS |
| --- | --- | --- | --- |
| Geheimnisse | Anmeldeinformationsverwaltung über FFM | Secret Service über `secret-tool` | Schlüsselbund über `security` |
| Benachrichtigung | Infobereich über FFM, mit Klick | `org.freedesktop.Notifications` über D-Bus (`SessionBus`, ohne Bibliothek), mit Klick | `osascript`, ohne Klick und ohne Zurückziehen |
| Zahl der ungelesenen | Bild auf dem Knopf der Taskleiste (`UnreadBadge`) | `com.canonical.Unity.LauncherEntry` über D-Bus | fehlt |

Lehnt der Schlüsselspeicher unter Linux oder macOS ab, bleibt das Passwort bis zum Ende des Programms im Speicher und kommt in keine Datei.

Die Web-Engine ist kein Port in `jmail-spi`: Sie ist ein Widget und gehört ins View-Modul, gebunden an den Vertrag `WebContent` (11.3).

### 13.2 Der Transport

```scala
// jmail-spi
trait TransportConnector:
  def connect(endpoint: Endpoint, security: TransportSecurity, timeouts: Timeouts, cancel: Cancel): Transport

trait Transport:                                    // blockierend; ein Leser, ein Schreiber
  def read(buffer: Array[Byte], offset: Int, length: Int): Int
  def write(buffer: Array[Byte], offset: Int, length: Int): Unit
  def flush(): Unit
  def startTls(): TlsInfo                           // STARTTLS: die bestehende Verbindung aufrüsten
  def tls: Option[TlsInfo]                          // Protokoll, Kette als Bytes, Fingerabdruck
  def close(): Unit
```

* **Der Kern sieht Bytes**, keine Sockets. Deshalb laufen die Protokollmodule auf jeder Laufzeit, und deshalb lässt sich ein geskripteter Server im Test dahinterlegen.
* **Vertrauen entscheidet das Backend, Ausnahmen der Kern.** Scheitert die Prüfung der Kette, ist das der Fehler *Zertifikat nicht vertrauenswürdig* mit Kette und Grund. Der Kern fragt über `Interaction` nach, merkt sich bei Zustimmung den Fingerabdruck am Konto und verbindet neu mit genau diesem Fingerabdruck als Ausnahme. Eine Ausnahme gilt für ein Zertifikat, nicht für einen Server.
* **iOS.** Implizites TLS geht mit der Netzwerk-API des Systems geradeaus. Das Aufrüsten einer offenen Verbindung nach STARTTLS verlangt dort einen eigenen Zwischenbaustein oder die älteren Stream-Aufrufe **[A]**; D0.8 klärt es. RFC 8314 empfiehlt ohnehin implizites TLS, und JMail bevorzugt es (8.5).

### 13.3 Auswahl

Welche Plattformmodule eine Anwendung enthält, bestimmt der Build. Innerhalb einer Plattform kann es für einen Port mehrere Kandidaten geben: für `SecretStore` unter Linux den Secret Service oder eine verschlüsselte Datei, für `SqliteDriver` die mitgelieferte oder die Bibliothek des Systems, für `Notifier` die Benachrichtigung des Systems oder nur das Symbol im Infobereich. Gewählt wird wie bei JCommander (doc):

```scala
// jmail-spi
@Qualifier @reflect final class Candidate extends StaticAnnotation
@reflect final class Backend(val id: String, val os: Os, val priority: Int, val native: Boolean = false)
  extends StaticAnnotation

trait PlatformBackend:
  def probe(): Availability                      // Bibliothek geladen? ABI-Version passend? Dienst erreichbar?

// jmail-platform-desktop
@Candidate @Backend(id = "wincred", os = Os.Windows, priority = 200, native = true)
@ApplicationScoped
class WindowsSecretStore(native: NativeLibrary) extends SecretStore

// jmail-core
@ApplicationScoped
class PlatformProducers(selector: BackendSelector):
  @Produces @ApplicationScoped
  def secrets(@Candidate candidates: Instance[SecretStore]): SecretStore =
    selector.choose(candidates)                  // @Backend lesen, ohne die Bean zu erzeugen; ordnen; probe()
```

Der Qualifier macht die Kandidaten für gewöhnliche Injektionspunkte unsichtbar, der Produzent liefert die eine `@Default`-Bean, und `@Backend` ist Metadatum ohne Einfluss auf die Auflösung. Welches Backend gewählt wurde und warum ein anderes zurücktrat, steht im Protokoll und in der Diagnoseansicht (18.6).

### 13.4 Regeln für Ports

* **Blockierend, ohne Properties, ohne Plattformtyp.** Kein Port nimmt oder liefert einen Typ einer Plattform oder eines Toolkits.
* **Abbruch ist ein Parameter:** `Cancel` als gewöhnlicher Parameter, nie als Kontextfunktion; Dienst-Traits erben nicht von `AutoCloseable`. Beides ist JCommanders Regel für Traits, die CDI als Proxy ausgibt (doc).
* **Fehler sind Werte** der ADT aus Abschnitt 7. Kein Backend wirft seine eigene Ausnahme durch den Port.
* **Jeder Port hat eine Vertrags-Suite** in `jmail-spi-testkit`. Jedes Backend besteht sie auf seiner Plattform, bevor es gewählt werden darf.

---

## 14. Desktop: Native Image, native Bibliotheken, Auslieferung

### 14.1 Native Image

Der Build ist der von JCommander (doc): `sbt nativeImage` baut mit dem `native-image` der GraalVM, die sbt ausführt; JavaFX ist statisch gelinkt; unter Windows ist das Ergebnis ein Programm ohne Konsolenfenster mit eigenem Symbol; `reachability-metadata.json` nennt die Ressourcen, und ihr Abschnitt `foreign` wird aus derselben Quelle erzeugt wie die Bindungen. Gebaut wird je System auf diesem System, denn Native Image übersetzt nicht für ein fremdes.

Was für JMail über JCommander hinausgeht:

| Thema | Was gilt | Was JMail tut |
| --- | --- | --- |
| **FFM** | Im Native Image seit GraalVM 25 standardmäßig aktiv; Down- und Upcalls für Windows x64, Linux x64/AArch64 und macOS AArch64; jede Signatur wird registriert (web) | Nur Downcalls. SQLite ohne Rückruf-Funktionen, native Ereignisse durch Abfragen. Es gibt Upcalls, JMail braucht sie nicht |
| **TLS und Vertrauen** | Das Image trägt den Vertrauensspeicher, den der Build vorfand, standardmäßig die Wurzelzertifikate des JDK; zur Laufzeit lässt er sich über `javax.net.ssl.trustStore` durch eine Datei ersetzen (web) | Eingefrorene Wurzeln altern mit dem Programm. JMail prüft Ketten deshalb gegen den Speicher des Betriebssystems **[P]**: unter Windows über `jmail_native`. Die eingebetteten Wurzeln sind der Rückfall. D0.2 zeigt, was im Image trägt (A-M5) |
| **HTTP** | `java.net.http` trägt der JAX-RS-Client der Familie im Image (doc) | OAuth, Autokonfiguration, Update-Manifest |
| **Prozesse** | `ProcessBuilder` und Pipes sind gewöhnliches JDK (k) | Der Browser-Host; D0.1 prüft es im Image |
| **Zeichensätze** | Ohne Zutun nur die Grundzeichensätze; `-H:+AddAllCharsets` nimmt alle auf (k) | Gesetzt. Kostet 5,5 MiB (20,1 statt 14,6 MiB in D0.5) und keine Zeit; ohne sind 7 von 35 Nachrichten des Korpus unlesbar (A-M6) |
| **Gebietsschemata** | Weitere über `-H:IncludeLocales` (web) | die Sprachen der Oberfläche (`nativeImageLocales` in `build.sbt`, 12.9) |
| **Fremdbibliotheken** | Jede mit Reflection braucht Metadaten | Keine im Image. Angus Mail steht nur im Test |
| **Start** | CDI startet im Image zur Laufzeit; die Familie sieht einen Start zur Build-Zeit als spätere Möglichkeit vor (CDI, ADR-C18) (doc) | Messen (B-M1), erst dann entscheiden |

### 14.2 `jmail_native`

Eine C++20-Bibliothek mit reiner C-ABI, nach JCommanders sechs Regeln (doc): versioniert (`jmn_abi_version()`, beim Laden geprüft), Handles statt Objekte, Abfragen statt Rückrufe, Threads gehören der Bibliothek, die Bibliothek entscheidet nichts, Zeichenketten verlustfrei.

| Teil | Inhalt unter Windows |
| --- | --- |
| **SQLite** | Der Quelltext von SQLite mit FTS5, in die Bibliothek gebaut. Gebunden wird die C-API von SQLite selbst (`sqlite3_open_v2`, `sqlite3_prepare_v2`, `sqlite3_bind_*`, `sqlite3_step`, `sqlite3_column_*`), nicht eine eigene Hülle: Unter Linux und macOS zeigen dieselben Bindungen auf die Bibliothek des Systems |
| **Geheimnisse** | Anmeldeinformationsverwaltung; Werte, die deren Größengrenze überschreiten, liegen mit dem Datenschutz des Systems (DPAPI) verschlüsselt als Datei (k) |
| **Vertrauen** | Prüfung einer Zertifikatskette gegen den Speicher des Systems |
| **Benachrichtigungen** | Benachrichtigungen des Systems mit Aktionen; Klicks kommen als Ereignisse zurück. Bis dahin zeigt `WindowsNotifier` sie über FFM und `Shell_NotifyIconW`, ohne Aktionen; die Zahl am Symbol der Taskleiste setzt bis dahin `TaskbarButton` in `ui-desktop` |
| **Infobereich** | Symbol, Zähler, Menü |
| **Fenster** | Den Fenstergriff des JavaFX-Fensters im eigenen Prozess finden, ihn für Kindfenster vorbereiten, Skalierung je Bildschirm |
| **System** | Netzstatus, Öffnen mit dem Standardprogramm, Herkunftsmarke an gespeicherten Anhängen, Einzelinstanz und Weitergabe von `mailto:` an die laufende Instanz |

```c
/* native/desktop/include/jmail_native.h: Skizze */
JMN_API uint32_t jmn_abi_version(void);

JMN_API int32_t jmn_secret_put(const char* key_utf8, const uint8_t* value, uint32_t length);
JMN_API int32_t jmn_secret_get(const char* key_utf8, uint8_t* out, uint32_t capacity, uint32_t* length);
JMN_API int32_t jmn_secret_delete(const char* key_utf8);

JMN_API int32_t jmn_trust_evaluate(const uint8_t* chain_der, uint32_t length, const char* host_utf8, uint32_t* verdict);

typedef struct jmn_events jmn_events;            /* Klick auf eine Benachrichtigung, Infobereich, Netzwechsel, zweite Instanz */
JMN_API int32_t jmn_events_open(jmn_events** out);
JMN_API int32_t jmn_events_poll(jmn_events* queue, uint8_t* out, uint32_t capacity, uint32_t timeout_ms);
JMN_API void    jmn_events_close(jmn_events* queue);

JMN_API int32_t jmn_window_find(const char* title_utf8, uint64_t* window);
JMN_API int32_t jmn_window_prepare_parent(uint64_t window);
```

Die Bindungen in Scala und der Abschnitt `foreign` der Metadaten entstehen aus einer Quelle in `project/`, ein Test vergleicht beides (doc). Blockierende Downcalls laufen auf Plattform-Threads.

Ob das Lesen großer Ergebnismengen Zeile für Zeile über FFM schnell genug ist, misst D0.3 (A-M4). Reicht es nicht, bekommt die Bibliothek eine Funktion, die viele Kennungen in einem Aufruf in einen Puffer schreibt; am Port ändert das nichts.

### 14.3 `jmail-browser`

Der Browser-Host ist ein eigenes kleines C++-Projekt auf der Binärdistribution von CEF, deren Fassung der Build festschreibt und deren Hash er prüft.

| Datei | Was sie ist |
| --- | --- |
| `jmail-browser.exe` | Das Startprogramm von CEF für Programme ohne Konsole, umbenannt. Es richtet die Sandbox ein und lädt den Client (web) |
| `jmail-browser.dll` | Der Client: exportiert den Einstieg, den das Startprogramm aufruft (`RunWinMain`) (web), liest die Pipe und steuert CEF |
| `libcef.dll` und Beigaben | Chromium: Ressourcenpakete, ICU-Daten, Sprachdateien, Grafikbibliotheken (k) |

Unter Linux ist der Host ein eigenes Programm `jmail-browser` aus denselben Quellen, mit `libcef.so` und `chrome-sandbox` daneben. Seine Sandbox braucht offene User-Namespaces oder `chrome-sandbox` mit dem Eigentümer root und dem setuid-Bit; DEB und RPM installieren es so. Fehlt beides, beendet Chromium sich selbst. `native/browser/fetch-cef.sh` lädt die festgeschriebene Fassung von CEF und prüft ihren Hash.

Der Client besteht aus den Handlern, die CEF vorsieht (k): je Profil ein Anfragekontext (für `mail` nur im Arbeitsspeicher, für `web` mit Verzeichnis); die Schema-Fabrik für `jmail-msg://`; Handler für Anfragen, Navigation, neue Fenster, Anzeige, Ladezustand, Tastatur, Fokus, Kontextmenü, Downloads und Berechtigungen; für den Off-Screen-Weg der Render-Handler. Ein Profil `app` mit Nachrichten-Router braucht der Desktop nicht, weil der Verfasser in JavaFX läuft (11.9). JSON liest und schreibt er mit den Funktionen von CEF, ohne weitere Bibliothek.

Jeder Handler ist dünn: Er übersetzt einen Rückruf von CEF in eine Nachricht des Protokolls und eine Antwort zurück (Anhang A). Regeln stehen keine darin (11.6).

### 14.4 Verzeichnisse

```
C:\Program Files\JMail\
  JMail.exe                      Native Image
  jmail_native.dll
  vcruntime140.dll, msvcp140.dll Laufzeit von Visual C++, wie bei JCommander
  web\                           der Verfasser: ES-Module, Stile
  browser\<chromium-version>\    jmail-browser.exe, jmail-browser.dll, libcef.dll, Beigaben
  licenses\                      Chromium, CEF, SQLite, JavaFX, GraalVM und alle weiteren

%LOCALAPPDATA%\JMail\            Daten dieses Rechners
  mail.db, mail.db-wal           der Bestand
  blobs\                         die Blob-Ablage
  browser\<chromium-version>\    nachgeladene Fassungen des Browser-Hosts
  browser-profile\web\           Profil der Browser-Tabs
  cache\                         temporäre Kopien von Anhängen
  logs\

%APPDATA%\JMail\                 was dem Nutzer folgt
  config.json, config.json.bak, config.json.lock
```

Unter Linux gelten die XDG-Verzeichnisse (`~/.config/jmail`, `~/.local/share/jmail`, `~/.cache/jmail`, Protokolle in `~/.local/state/jmail`), unter macOS `~/Library/Application Support/JMail`, `~/Library/Caches/JMail` und `~/Library/Logs/JMail`. `--profile <Ordner>` legt alles in einen Ordner: für Tests, für eine zweite Instanz, für den Rauchtest.

### 14.5 Installer und Aktualisierung

* **Installer.** `sbt installer` führt erst den Rauchtest aus und baut dann den Installer des Systems, wie bei JCommander (`project/Installers.scala`): unter Windows ein MSI mit dem WiX Toolset, unter macOS ein DMG, unter Linux DEB, RPM und ein tar.gz. Linux wird in einem Container gebaut (`packaging/linux`), damit das Programm auch auf älteren Systemen läuft (glibc 2.34). `.github/workflows/installers.yml` baut alle auf GitHub, von Hand gestartet oder durch ein Versions-Tag, und legt mit JReleaser einen Entwurf des Releases an. Zusätzlich meldet er JMail als Programm für `mailto:` und `.eml` an; zum Standardprogramm macht es der Nutzer in den Einstellungen des Systems. Der Startmenü-Eintrag trägt die Kennung, die Benachrichtigungen einer klassischen Anwendung brauchen (k).
* **Signatur.** Installer, Programme und Bibliotheken werden signiert, sobald es einen Schlüssel gibt. Signiert wird vom Eigentümer, nie von einem Agenten (3.4).
* **Aktualisierung von JMail.** Zunächst von Hand: neuer Installer. Später derselbe Mechanismus wie für den Browser.
* **Aktualisierung des Browsers** (11.7, Q-M11). Der Aktualisierer lädt ein signiertes Manifest und das Paket, prüft Signatur und Hash je Datei, entpackt nach `%LOCALAPPDATA%\JMail\browser\<version>\` und schaltet beim nächsten Start um. Die Fassung aus dem Installer bleibt als Rückfall. Zwei Fassungen bleiben liegen, ältere werden entfernt.
* **Autostart** ist eine Einstellung: Wer neue Post ohne offenes Fenster will, lässt JMail mit der Anmeldung im Infobereich starten.

### 14.6 Rauchtest

`JMail --smoke-test` läuft ohne Hauptfenster und prüft im fertigen Image, was nur dort bricht:

1. Der CDI-Container startet, die Backends werden gewählt.
2. Eine temporäre Datenbank entsteht über FFM, mit Schema, einer Zeile und einer Volltextabfrage.
3. Eine mitgelieferte Nachricht in einem alten Zeichensatz wird gelesen; Struktur und Text stimmen mit der Erwartung überein.
4. Ein Geheimnis wird in den Schlüsselspeicher geschrieben, gelesen und gelöscht.
5. `config.json` wird geschrieben und wieder gemischt.
6. Die TLS-Umgebung entsteht, und der Vertrauensspeicher ist nicht leer.
7. Der Browser-Host startet, nennt Protokoll und Chromium-Version, lädt im Profil `mail` ein Dokument mit Skript und externem Bild und meldet: kein Skript gelaufen, eine Anfrage abgelehnt, Laden beendet. Danach endet er geordnet.
8. Der Verfasser öffnet sich mit dem Editor (11.9), bekommt ein fettes Wort, eine Liste und eine Tabelle, wird im hellen und im dunklen Thema gezeichnet (Blatt und Text in den Farben der Marken) und sendet; im Postausgang liegt die Nachricht als `multipart/alternative` mit dem Geschriebenen in Text und HTML. Sein Konto liegt im Ordner des Rauchtests, sein Server ist keiner.

Dazu kommt der Rückweg einer Benachrichtigung: Ein gestellter Klick muss über das versteckte Fenster ankommen. Angezeigt wird dabei nichts.

Klick und Zahl prüft der Test nur unter Windows, die Verbindung zum Session-Bus nur unter Linux, den Browser-Host überall außer unter macOS. `JMAIL_SMOKE_WITHOUT=browser` lässt ihn im Container aus, wo Chromium als root nicht startet; der Workflow prüft ihn danach mit dem installierten DEB.

Unter Windows muss SQLite aus `jmail_native` kommen und der Browser-Host mit Sandbox laufen, sonst schlägt der Test fehl. `sbt nativeImageSmoke` baut und prüft; auf der JVM läuft dasselbe als `SmokeTestSpec`.

### 14.7 Startablauf

1. `Main` wertet die Argumente aus: `--profile`, `--smoke-test`, eine `mailto:`-Adresse, eine `.eml`-Datei. Läuft schon eine Instanz, reicht die neue ihre Argumente weiter und endet.
2. `config.json` wird als Text gelesen. Der CDI-Container startet.
3. JavaFX startet. Auf dem App-Thread entsteht der Zustandsbaum, die Datei wird hineingemischt.
4. Der Speicher öffnet auf dem Speicher-Thread, bei Bedarf mit Migration. Das Fenster erscheint mit der Lage der letzten Sitzung aus dem lokalen Bestand (B-M1).
5. Der Browser-Host startet im Hintergrund und wärmt einen Browser vor (B-M2).
6. Die Kontositzungen verbinden sich; eingereihte Operationen laufen, dann der Abgleich nach Vorrang (10.4).
7. Schließen des Fensters lässt JMail im Infobereich, wenn so eingestellt. Beenden heißt: Rückfrage, falls Post in der Wartezeit des Postausgangs liegt; Zustand speichern; Sitzungen schließen; Host beenden; Speicher schließen; Container schließen.

---

## 15. Android

Alles in diesem Abschnitt ist **[P]** oder **[A]**. Er setzt voraus, was Scala EE UI in seiner Phase UI6 baut und in der Machbarkeitsstudie S3 prüft (doc).

### 15.1 Aufbau

sbt baut alle Module zu JARs, übersetzt gegen `android.jar`. Eine minimale Gradle-Hülle paketiert sie: Manifest, Ressourcen, D8, R8, Signatur (Q-UI6, Weg a) (doc). `minSdk` ist 26. Eigener nativer Code kommt nicht vor.

| Baustein | Android |
| --- | --- |
| **Kern** | Dieselben JVM-Artefakte wie auf dem Desktop, gegen API 26 geprüft (5.3) |
| **Plattform** | `jmail-platform-jvm` (JSSE, JCA, Zeichensätze) und `jmail-platform-android` |
| **Oberfläche** | `jmail-ui-android` auf `scala-ee-ui-android` und dessen AndroidX-Modul |
| **Start** | `Application.onCreate` startet den CDI-Container; die `UiActivity` hängt den Baum ein. Die Startzeit des Containers auf einem Gerät ist ein Budget von Scala EE UI (B-UI7) (doc) |

### 15.2 Hintergrund

* **Abgleich:** eine periodische Aufgabe über WorkManager, frühestens alle 15 Minuten (k), die `sync(budget)` ruft (10.4). Der Abgleich ist auf Unterbrechung gebaut; ein abgebrochener Lauf verliert höchstens eine Seite.
* **Senden:** eine beschleunigte Aufgabe, damit eine Nachricht hinausgeht, auch wenn der Nutzer die App sofort verlässt.
* **`IDLE`** nur, solange die App sichtbar ist. Ein Dienst im Vordergrund für dauerhaftes `IDLE` ist kein Plan: Neuere Android-Versionen begrenzen solche Dienste für Datenabgleich zeitlich (k).
* **Push** über den Dienst von Google erst mit dem Begleitdienst (Q-M10).

### 15.3 Plattform-Backends

| Port | Umsetzung |
| --- | --- |
| `SecretStore` | Ein Schlüssel im Android Keystore verschlüsselt eine Datei im Verzeichnis der App (k) |
| `SqliteDriver` | Der mitgelieferte Treiber von AndroidX, der FTS5 enthält **[A]** (A-M7, A-M10); sonst die Datenbank der Plattform |
| `Notifier` | Ein Kanal je Konto; Aktionen rufen Befehle ohne Oberfläche (12.5) |
| `AuthorizationUi` | Custom Tabs; die Antwort kommt über einen App-Link oder ein eigenes Schema zurück |
| `ExternalBrowser` | Custom Tabs für Links, Intents für Anhänge über einen `FileProvider` |
| `Connectivity` | Netzzustand und getaktetes Netz vom System; im getakteten Netz lädt JMail keine Anhänge vor |
| HTTP | Die Engine des JAX-RS-Clients für Android (XR-UI3) |

### 15.4 Web-Engine

`mail` und `app` laufen in der WebView des Systems, die aus Chromium gebaut ist und über den Store aktualisiert wird (k).

* **Profil `mail`:** JavaScript aus, Netzlast gesperrt, kein Datei- und kein Inhaltszugriff, jede Anfrage über `shouldInterceptRequest`. Anstelle des eigenen Schemas steht eine reservierte `https`-Adresse, die allein der Abfänger beantwortet (k).
* **Profil `app`:** Der Verfasser wird auf demselben Weg aus den Ressourcen der App ausgeliefert. Die Host-Brücke ist der Nachrichten-Listener von AndroidX, beschränkt auf die Herkunft des Verfassers (k).
* **Trennung der Profile** über die Profile der WebView, wenn die installierte Fassung sie hat **[A]** (A-M12); sonst ohne Cookies, ohne Speicher und ohne Cache.
* **Absturz des Renderers** meldet die WebView; die Ansicht baut sich neu auf.
* **Zu alt:** Unterschreitet die installierte WebView eine Mindestfassung, zeigt JMail HTML-Post als Text und sagt, warum.

### 15.5 Was vorher stehen muss

S3 und UI6 von Scala EE UI; eine Engine für den JAX-RS-Client (XR-UI3); der Zugriff von Scala auf Ressourcen der App (A-UI11) (doc); ember in der WebView mit Bildschirmtastatur (R-M14). Der Durchstich D0.7 läuft, sobald S3 berichtet hat.

---

## 16. iOS

Alles in diesem Abschnitt ist **[P]** oder **[A]**, und es ist der Teil mit dem wenigsten Boden: Scala EE UI nennt sein iOS-Backend selbst so (doc).

### 16.1 Aufbau

sbt linkt den gemeinsamen Kern, `jmail-platform-ios` und `jmail-ui-ios` mit Scala Native zu einer statischen Bibliothek je Ziel. Eine Wirtsanwendung in Xcode ruft beim Start eine exportierte Scala-Funktion auf (Scala EE UI 15.2, Weg a) (doc). UIKit und die übrigen Frameworks erreicht JMail wie Scala EE UI: über die Objective-C-Laufzeit, mit Delegaten als zur Laufzeit definierten Klassen und einem C-Shim für das, was die Brücke nicht kann, vor allem Blöcke (doc).

### 16.2 Was auf iOS anders ist

| Thema | Umsetzung |
| --- | --- |
| **Netz** | Die Netzwerk-API des Systems über den C-Shim, hinter `TransportConnector` blockierend verpackt (13.2) |
| **Kryptografie** | CommonCrypto für Hash, HMAC und PBKDF2; sicherer Zufall aus dem Security-Framework (k) |
| **Zeichensätze** | Die Zeichenkodierungen des Systems über C **[A]** |
| **SQLite** | `libsqlite3` des Systems; ob FTS5 darin überall vorhanden ist, prüft D0.8 (A-M10) |
| **Geheimnisse** | Schlüsselbund, lesbar nach dem ersten Entsperren, damit ein Lauf im Hintergrund Token erneuern kann (k) |
| **Dateien** | Verzeichnisse der App. Die Datenbank trägt die Datenschutzklasse, die Zugriff nach dem ersten Entsperren erlaubt; Blobs sind vom Backup ausgenommen, weil sie sich neu laden lassen (k) |
| **Hintergrund** | Hintergrundaufgaben, deren Zeitpunkt das System bestimmt, je rund eine halbe Minute (k): `sync(budget)` mit 25 Sekunden (B-M9). Längere Pflege (Index, Blobs aufräumen) als Verarbeitungsaufgabe am Ladegerät. Beim Verlassen der App bittet JMail um Zeit, den Postausgang zu leeren |
| **Benachrichtigungen** | Lokale Benachrichtigungen aus dem Hintergrundlauf. Push erst mit dem Begleitdienst (Q-M10) |
| **Anmeldung** | `ASWebAuthenticationSession`; ihr Abschluss ist ein Block und geht über den Shim |
| **Web-Engine** | WKWebView. Profil `mail`: JavaScript in den Seiteneinstellungen aus, Inhaltsregeln sperren das Netz, ein Schema-Handler liefert `jmail-msg:`, der Datenspeicher ist nicht dauerhaft, der Navigations-Delegat bricht jede Navigation ab. Profil `app`: Schema-Handler für den Verfasser, Skript-Nachrichten als Host-Brücke (k). Dass sich das alles über die Laufzeitbindung erreichen lässt, ist Annahme (A-M11) |
| **Speicherbereinigung** | Eine Bereinigung hält auch den Haupt-Thread an (A-UI18) (doc). Listen aus Werten und wenige Zuteilungen je Zeile halten die Pausen klein (12.4) |

Alle genannten Schnittstellen sind solche von C oder Objective-C. Eine Schnittstelle, die es nur in Swift gibt, wäre ohne Swift-Shim nicht erreichbar (doc).

### 16.3 Die Lücke der Familie

Auf Scala Native ist Property nicht veröffentlicht (XR-UI1), Validation und JSON Mapper haben keine Zeile (XR-UI4), der JAX-RS-Client hat keine Engine (XR-UI3) (doc). JMail braucht auf iOS alle vier: Property für View-Models, den Mapper für `config.json` und die OAuth-Dokumente, Validation für die Kontoeinrichtung, den Client für den Token-Tausch. Ohne sie gibt es kein JMail auf iOS; ein Nachbau im Projekt wäre die Familie ein zweites Mal. Das ist die Frage Q-M13, und sie ist dieselbe wie Q-UI8 von Scala EE UI, nur mit einem Verbraucher, der die Antwort braucht. D0.4 hat die Lücke vermessen (`docs/d04`): `scala-ee-json` braucht für Scala Native eine einzige Plattformdatei, Property nur die Veröffentlichung, der Mapper eine Native-Zeile samt dem Plugin von Reflection; Validation ist die größte Baustelle, weil seine Prüfungen auf regulären Ausdrücken beruhen.

### 16.4 Was der Eigentümer braucht

Einen Mac mit Xcode und ein Entwicklerkonto bei Apple; bisher arbeitet er unter Windows (Q-UI7) (doc). Ein macOS-Läufer in der CI kann bauen und im Simulator prüfen (A-UI20), ein Gerät braucht den Mac. D0.8 läuft, sobald S4 berichtet hat.

---

## 17. Sicherheit & Datenschutz

### 17.1 Grundsätze

1. **Fremder Inhalt ist feindlich:** jede Mail, jeder Anhang, jede Antwort eines Servers, jede Webseite.
2. **Zugangsdaten sind das Wertvollste**, was JMail hält. Sie liegen im Schlüsselspeicher des Systems und nirgends sonst.
3. **Postdaten verlassen das Gerät nicht**, außer zu den Mailservern des Nutzers.
4. **JMail schreibt keine eigene Kryptografie.** TLS, Hashes und Schlüsselspeicher kommen von der Plattform.

### 17.2 Bedrohungen und Maßnahmen

| | Bedrohung | Maßnahmen |
| --- | --- | --- |
| T1 | **Feindliche HTML-Post:** Skript, Nachladen, Zählpixel, Formulare, vorgetäuschte Oberfläche, falsche Linkziele | Profil `mail` (11.8): kein Skript, jede Anfrage abgefangen, Content Security Policy, Prozess-Sandbox. Externe Inhalte erst nach Freigabe. Das wirkliche Linkziel wird gezeigt. Die Nachricht zeichnet nur in ihrem Bereich; Kopf und Hinweise kommen von JMail (12.7) |
| T2 | **Anhänge:** ausführbare Dateien, Makros, doppelte Endungen, Pfade im Dateinamen | Dateinamen bereinigen: keine Pfade, keine Steuerzeichen, keine reservierten Namen. Warnung bei gefährlichen Typen. Herkunftsmarke des Systems an gespeicherten Dateien. Nie von selbst öffnen. Öffnen heißt an das System übergeben; JMail deutet keinen Anhang selbst, außer Bildern in der Engine |
| T3 | **Netz:** Mitlesen, Herabstufen, falsches Zertifikat | TLS ist Pflicht, ab Version 1.2. Scheitert STARTTLS, geht nichts im Klartext weiter. Nach dem Aufrüsten werden die Fähigkeiten neu gelesen, und nichts vor dem Aufrüsten Gelesenes wird verwendet. Zertifikate gegen den Speicher des Systems; eine Ausnahme nur durch ausdrückliche Bestätigung eines Fingerabdrucks, je Konto (13.2). Kein Passwort ohne TLS. Autokonfiguration nur über HTTPS, und ihr Ergebnis wird vor der Anmeldung gezeigt |
| T4 | **Zugangsdaten:** Diebstahl von Passwort oder Token | Schlüsselspeicher des Systems; nie in `config.json`, nie in der Datenbank, nie im Protokoll. OAuth mit PKCE im Systembrowser; der Loopback-Empfänger nimmt eine Anfrage an (8.6). Protokollmitschnitte schwärzen Anmeldezeilen und `Authorization`-Kopfzeilen |
| T5 | **Feindlicher oder fehlerhafter Server:** übergroße Antworten, endlose Daten, tiefe Schachtelung, Verschleppen | Feste Grenzen in jedem Parser (8.3), Zeitgrenzen, Fuzzing, eine speichersichere Sprache. Namen vom Server werden nie zu Dateinamen |
| T6 | **Andere Programme auf dem Gerät:** Pipe mitlesen, Bibliothek unterschieben, temporäre Dateien lesen | Die Pipe zum Browser-Host ist anonym: Nur die beiden Prozesse halten sie. Host und Bibliotheken werden über ihren vollen Pfad aus dem Installationsverzeichnis geladen, nie über den Suchpfad. Daten liegen im Profil des Nutzers; mobil in der Sandbox der App. Gegen Schadsoftware mit den Rechten des Nutzers schützt das nicht: Sie kann auch den Schlüsselspeicher fragen. Eine verschlüsselte Datenbank ist deshalb kein Ziel der ersten Ausgabe; gegen Diebstahl des Geräts hilft die Verschlüsselung des Geräts |
| T7 | **Webseiten in den Tabs:** Lücken im Browser, Downloads, Berechtigungen, Täuschung | Die Sandbox von Chromium und rasche Aktualisierung (B-M8). Ein eigenes Profil, das Mail und Verfasser nicht sieht. Berechtigungen standardmäßig abgelehnt. Downloads mit Rückfrage und Herkunftsmarke. Die Tabs haben nicht den Phishing-Schutz von Chrome, weil CEF ihn nicht mitbringt (k); das steht in der Oberfläche, und „Im Standardbrowser öffnen" ist immer da |
| T8 | **Aktualisierung:** untergeschobenes Paket | Signiertes Manifest, Hash je Datei, Prüfung vor dem Umschalten, nur HTTPS. Der Schlüssel liegt beim Eigentümer (3.4) |
| T9 | **Die eigene Web-Oberfläche:** eingefügter oder zitierter Inhalt greift nach der Host-Brücke | Die Brücke gibt es nur im Profil `app` und nur für die Herkunft des Verfassers. Zitate stehen als skriptloser Rahmen nach den Regeln von `mail`. Eingefügtes geht durch das Schema von ember, nie als rohes HTML in das Dokument. Brückennachrichten sind Daten mit festem Schema: keine Pfade, keine Befehle, kein Code |

### 17.3 Datenschutz

Wer was erfährt:

| Gegenüber | Was | Wann |
| --- | --- | --- |
| Mailserver des Nutzers | Was sie ohnehin haben | Immer |
| Anbieter der Anmeldung | Dass und wann sich JMail anmeldet | Bei OAuth |
| Autokonfigurationsdienste | Die Domäne der Adresse, nie die Adresse | Nur wenn die mitgelieferte Tabelle die Domäne nicht kennt; abschaltbar |
| Absender einer Nachricht | Netzadresse und Zeitpunkt | Nur nach Freigabe externer Inhalte |
| Update-Server | Fassung und Netzadresse | Bei der Suche nach Aktualisierungen; abschaltbar |
| Webseiten in den Tabs | Was ein Browser preisgibt | Beim Aufruf |

JMail hat keine Telemetrie und sendet keine Absturzberichte. Ein Diagnosepaket entsteht nur auf Wunsch des Nutzers, und er sieht es, bevor er es weitergibt (18.6). Protokolle enthalten weder Inhalte noch Betreffzeilen noch Zugangsdaten.

Ein Begleitdienst für Push würde diese Tabelle ändern: Er bräuchte Zugang zu den Postfächern. Deshalb ist er eine eigene Entscheidung (Q-M10) und keine stille Erweiterung.

### 17.4 Signierte und verschlüsselte Post (Q-M17)

Der MIME-Leser erkennt `multipart/signed` und `multipart/encrypted` von Anfang an und zeigt solche Nachrichten als das, was sie sind (8.7). Prüfen, Entschlüsseln, Signieren und Verschlüsseln kommen später, hinter einem eigenen Port mit Backends der Plattformen für S/MIME; für OpenPGP ist eine geprüfte Bibliothek je Laufzeit zu wählen. Grundsatz 4 gilt auch hier: Nichts davon wird selbst geschrieben.

Die Prüfergebnisse des eigenen Mailservers (`Authentication-Results`, RFC 8601) liest JMail beim Öffnen einer Nachricht und warnt, wenn der Absender vermutlich gefälscht ist (`SenderCheck`). Es zählt nur der oberste Block dieser Kopfzeilen, weil ein Server seine obenan setzt; was darunter steht, kam mit der Nachricht. Dazu kommen Zeichen, für die es keinen Server braucht: eine fremde Adresse im Namen, eine Domäne, die einer bekannten ähnelt, mehrere `From`. JMail bestätigt nie einen Absender: Ohne Warnung heißt, dass nichts gefunden wurde. Eigene Prüfungen von SPF, DKIM und DMARC macht es nicht.

---

## 18. Querschnitt

### 18.1 Regeln für CDI

Es gelten die Regeln von JCommander (dort §12.1) (doc), mit den Namen von JMail:

* **Dienste sind Traits.** Injiziert wird über den Trait; die Implementierung ist `@ApplicationScoped`.
* **Der Primärkonstruktor ist der Injektionspunkt.** Kein Feld-Inject, kein Service-Locator.
* **Mehrere Implementierungen** kommen über `Instance[T]`: `MailBackendFactory`, `SaslMechanism`, `CommandSet` und die Kandidaten der Ports.
* **Auswahl je Plattform** läuft über `@Candidate` und Produzenten (13.3), nicht über `@Alternative`.
* **Vielfach vorkommende, zustandsbehaftete Objekte sind keine Beans:** Kontositzungen, Mail-Backends, View-Models, Web-Inhalte und Browser-Sitzungen entstehen über Fabrik-Beans.
* **CDI endet an der Wurzel der Oberfläche.** Komponenten von Scala EE UI sind keine Beans. Der Einstieg der Plattform (`Main`, die `UiActivity`, die exportierte Startfunktion unter iOS) holt die Dienste aus dem Container und stellt sie an der Wurzel über `Context[A]` bereit.
* **Events sind grob und laufen auf dem App-Thread:** Konto hinzugefügt, Anmeldung nötig, Einstellungen geändert. Der gemeinsame Kern feuert keine asynchronen Events. Hintergrund-Threads übergeben über den `AppThread`-Port und feuern dort synchron. So braucht JMail den Executor nicht, den CDI für asynchrone Beobachter auf ART erst bekommen muss (XR-UI2) (doc).
* **Der Bestand meldet sich nicht über CDI.** Änderungen an Nachrichten gehen über den Änderungsbus (9.7), der zusammenfasst und gezielt zustellt.
* **Tests** ersetzen Beans über `@Alternative @Priority` und das `CdiTestKit` (doc).

### 18.2 Regeln für Reflection

| Verwendung | Mittel |
| --- | --- |
| Befehle finden, Parameter auf Fähigkeiten abbilden, aufrufen | `beanClass.methods`, `isAnnotated[Command]`, `parameters`, `invoke` |
| Backend-Metadaten lesen, ohne die Bean zu erzeugen | `handle.bean.beanClass` und `@Backend` |
| Zustandsmodell und Protokolldokumente abbilden: `config.json`, Anbietertabelle, OAuth, Browser-Host, Host-Brücke | Der JSON Mapper über `properties` und `subtypesOf` |
| Formulare prüfen | Validation über die Metadaten der Formularobjekte |
| Konsistenztests: Kennungen eindeutig, jede Keymap-Zeile zeigt auf einen Befehl, jeder Befehl hat Titel in beiden Katalogen | Die Registry der Reflection |

Eigene Annotationen sind Scala-`StaticAnnotation`s mit `@reflect` und öffentlichen `val`-Parametern. Unter `ReflectionScope.Annotated` muss markiert sein, was beschrieben werden soll (doc). Die Grenze ist dieselbe wie bei JCommander: Es gibt nur Klassen, die der Build gesehen hat.

### 18.3 Threads

| Thread | Aufgabe | Regel |
| --- | --- | --- |
| **App-Thread:** FX Application Thread, Main Looper oder Main Queue | Oberfläche und der gesamte Property-Graph (Zustandsbaum, View-Models, Zustand der Dienste), Befehle, CDI-Events, Zustellung des Änderungsbusses | Blockiert nie. `scala-ee-property` kennt keine Sperren: Hintergrund-Threads schreiben nie in eine Property, sie übergeben über `AppThread` (doc) |
| **Speicher-Thread:** ein Plattform-Thread | Jede Schreib-Transaktion | Die einzige schreibende Verbindung; kleine Transaktionen (9.6) |
| **Lese-Threads:** kleiner Pool von Plattform-Threads | Abfragen der View-Models, Suche | Je Thread eine Verbindung. Plattform-Threads, weil ein FFM-Downcall den Träger eines virtuellen Threads festhält (doc) |
| **Konto-Arbeiter:** virtuelle Threads auf dem Desktop, ein begrenzter Pool mobil | Sitzungen, Abgleich, Operationen, Senden: die blockierende SPI | Ein Thread je Verbindung; Abbruch über `Cancel` |
| **Leser und Schreiber des Browser-Hosts:** zwei Threads | Die beiden Richtungen der Pipe | Ereignisse gehen über `AppThread`; Ressourcenanfragen beantwortet ein Arbeiter aus dem Bestand |
| **Threads der nativen Bibliothek** | Benachrichtigungen, Infobereich, Netzstatus | Betreten das Image nie; ihre Ereignisse holt ein Plattform-Thread durch Abfragen ab |
| **Web-Engine** | Chromium in eigenen Prozessen; mobil die Prozesse und Threads der Engine | Außerhalb von JMail |

### 18.4 Fehler

Adapter übersetzen technische Fehler in die ADT der Domäne (Abschnitt 7). Kein Fehler verschwindet an einer Threadgrenze: Hintergrundarbeit liefert Ergebnis oder Fehler als Wert.

* **Vorübergehende Fehler** (Netz, Zeitüberschreitung, Server beschäftigt) werden mit wachsendem Abstand wiederholt, bis zu einer Obergrenze.
* **Endgültige Fehler** werden sofort gemeldet, dort, wo sie hingehören: am Konto, an der Nachricht, im Postausgang.
* **Eine abgelehnte Anmeldung wird nicht wiederholt.** Das Konto wechselt in *Anmeldung nötig*. Wiederholte Fehlversuche sperren bei manchen Anbietern das Konto (k).
* **Rückfragen** gibt es nur, wenn der Nutzer entscheiden muss, und nur über `Interaction`: ein unbekanntes Zertifikat, Senden ohne Betreff, Beenden mit Post in der Wartezeit.

### 18.5 Zustand & `config.json`

```
AppState
├─ version
├─ settings        Allgemein · Lesen (externe Inhalte, Darstellung) · Verfassen · Benachrichtigungen ·
│                  Abgleich und Aufbewahrung · Browser · Plattform (Backends) · Keymap-Abweichungen · Gesten
├─ accounts[]      Kennung · Name · Protokoll · Server · Anmeldeart · Verweis in den Schlüsselspeicher ·
│                  bestätigte Fingerabdrücke · Identitäten[] · Aufbewahrung je Ordner
├─ trustedSenders[]   Absender, deren externe Inhalte freigegeben sind
└─ session         Fenster, Teiler, Spalten · Navigation: Ordner, Unterhaltung, offene Dokumente
```

Die Datei entsteht und lädt wie bei JCommander (dort §9) (doc):

* **Ein Baum, ein Besitzer.** Der Baum aus Property-Objekten gehört dem App-Thread; View-Models und Formulare hängen direkt an seinen Haltern.
* **Laden heißt Mischen:** Fehlende Felder behalten ihre Vorgabe, Bindungen bleiben bestehen (`prepare` und `apply` des JSON Mappers in einem Batch).
* **Schreiben ist atomar:** temporäre Datei, dann Verschieben; die vorige Fassung bleibt als `.bak`. Eine Sperrdatei verhindert zwei Schreiber. Geschrieben wird entprellt nach Änderungen und beim Beenden.
* **Versionen:** Feld `version`; Migrationen arbeiten auf dem JSON-Baum, bevor gemischt wird.
* **Defekte Datei:** beiseitelegen, mit Vorgaben starten, Hinweis zeigen. Die Konten sind dann neu anzumelden; der Bestand bleibt.
* **Polymorphie über `kind`**, aufgelöst über Reflection: Eine neue Anmeldeart oder ein neues Protokoll erweitert das Format, ohne dass der Codec sie kennt.

Die Trennlinie: In `config.json` steht, was der Nutzer entschieden hat. Sie ist klein, lesbar und lässt sich auf einen anderen Rechner tragen. In der Datenbank steht, was sich vom Server neu holen lässt, dazu die drei Dinge aus 9.8. Geheimnisse stehen in keinem von beiden.

```json
{
  "version": 1,
  "settings": { "reading": { "remoteContent": "blocked" }, "compose": { "undoSendSeconds": 10 } },
  "accounts": [
    {
      "id": "a1", "name": "Privat", "protocol": "imap",
      "incoming": { "host": "imap.example.org", "port": 993, "security": "implicit" },
      "outgoing": { "host": "smtp.example.org", "port": 465, "security": "implicit" },
      "auth": { "kind": "oauth", "provider": "example", "secret": "jmail/a1" },
      "identities": [ { "name": "Ada Beispiel", "address": "ada@example.org" } ]
    }
  ],
  "session": { "navigation": { "folder": { "account": "a1", "role": "inbox" } } }
}
```

| Plattform | Datei |
| --- | --- |
| Windows | `%APPDATA%\JMail\config.json` |
| Linux | `$XDG_CONFIG_HOME/jmail/config.json`, sonst `~/.config/jmail/config.json` |
| macOS | `~/Library/Application Support/JMail/config.json` |
| Android, iOS | Im Datenverzeichnis der App |

### 18.6 Protokollierung & Diagnose

* **Protokolliert wird über den Port `Log`**, weil der gemeinsame Kern keine Fremdbibliothek hat. Auf dem Desktop schreibt er rollierende Dateien, mobil zusätzlich in das Protokoll des Systems.
* **Was nie im Protokoll steht:** Inhalte, Betreffzeilen, Zugangsdaten. Konten und Ordner erscheinen als Kennungen.
* **Mitschnitt einer Verbindung** ist je Konto einschaltbar, begrenzt in Größe und Dauer, mit geschwärzten Anmeldezeilen. Er ist das wichtigste Werkzeug gegen die Eigenheiten wirklicher Server (8.3).
* **Die Diagnoseansicht** zeigt je Konto Zustand, Fähigkeiten des Servers, gewählte Strategie des Abgleichs, Warteschlangen und die letzten Fehler; dazu die gewählten Backends und die Fassung des Browser-Hosts.
* **Das Diagnosepaket** fasst Protokolle, Fassungen und `config.json` ohne Server und Adressen zusammen. Es entsteht nur auf Wunsch, und der Nutzer sieht es, bevor er es weitergibt.

---

## 19. Build & Repository

### 19.1 Verzeichnisse

```
jmail/
├─ build.sbt
├─ project/                  Plugins; NativeBuild (CMake, Bindungen, foreign-Metadaten); Installers
├─ modules/
│   ├─ domain/ mime/ protocol-sasl/ protocol-imap/ protocol-smtp/
│   ├─ spi/ spi-testkit/ store/ state/ core/ presentation/
│   ├─ platform-jvm/ platform-desktop/ browser-host/ platform-android/ platform-ios/
│   ├─ ui-desktop/ ui-android/ ui-ios/ ui-web/
│   └─ app-desktop/ app-android/ app-ios/
├─ native/
│   ├─ desktop/              jmail_native: C++20, CMake, Quelltext von SQLite
│   └─ browser/              jmail-browser: C++ auf CEF, CMake
├─ android/                  minimale Gradle-Hülle: Manifest, Ressourcen, R8, Signatur
├─ ios/                      Wirtsanwendung für Xcode; shim/ mit dem C-Shim
├─ packaging/                windows/JMail.wxs, Symbole
├─ conformance/              Konformitätsprogramm und sein erwartetes Protokoll
├─ corpus/                   MIME-Korpus und aufgezeichnete Sitzungen, nur freie und eigene Nachrichten
├─ docs/                     Berichte der Durchstiche, Entscheidungen
└─ ARCHITECTURE.md
```

### 19.2 Der Build

Die Familie baut ihre plattformübergreifenden Module als Projektmatrix (doc). JMail tut dasselbe:

```scala
// build.sbt: Skizze
val scalaV  = "3.9.0"
val familyV = "1.0.0-SNAPSHOT"                              // an einer Stelle, wie bei JCommander

def shared(name: String) = projectMatrix.in(file(s"modules/$name"))   // gemeinsamer Kern
  .settings(moduleName := s"jmail-$name")
  .jvmPlatform(scalaVersions = Seq(scalaV))
  .nativePlatform(scalaVersions = Seq(scalaV))

// jvm(name) und js(name): dasselbe für genau eine Plattform

lazy val domain       = shared("domain").jsPlatform(scalaVersions = Seq(scalaV))
lazy val mime         = shared("mime").dependsOn(domain)
lazy val spi          = shared("spi").dependsOn(domain)
lazy val sasl         = shared("protocol-sasl").dependsOn(spi)
lazy val imap         = shared("protocol-imap").dependsOn(mime, sasl)
lazy val smtp         = shared("protocol-smtp").dependsOn(sasl)
lazy val store        = shared("store").dependsOn(spi)
lazy val state        = shared("state").dependsOn(spi)               // Scala-Native-Zeile nach XR-UI4
lazy val core         = shared("core").dependsOn(state, store, mime)
lazy val presentation = shared("presentation").dependsOn(core)       // kein UI-Toolkit

lazy val platformJvm     = jvm("platform-jvm").dependsOn(spi)
lazy val platformDesktop = jvm("platform-desktop").dependsOn(platformJvm)
lazy val browserHost     = jvm("browser-host").dependsOn(spi)
lazy val uiDesktop       = jvm("ui-desktop").dependsOn(presentation, browserHost)
lazy val uiWeb           = js("ui-web").dependsOn(domain)
lazy val appDesktop      = jvm("app-desktop")
  .dependsOn(uiDesktop, platformDesktop, imap, smtp)
  .settings(cdiApplication := true)                                  // nur in den app-Modulen
```

### 19.3 Fassungen

| Baustein | Fassung | Woher |
| --- | --- | --- |
| Scala, sbt, JDK und GraalVM | 3.9.0, 2.1.2, 25 | Wie die Familie (doc) |
| Scala-EE-Familie | `1.0.0-SNAPSHOT` aus dem lokalen Ivy-Repository, bis sie auf Maven Central erscheint | (doc) |
| OpenJFX | Wie JCommander, heute 26.0.2 | (doc) |
| Scala Native | Ab 0.5.13 | Scala EE UI (doc) |
| CEF | Ab M138; die genaue Fassung legt D0.1 fest und der Build schreibt sie fest | (web) |
| SQLite | Ab 3.43, als Quelltext in fester Fassung | (k) |
| Angus Mail | 2.0.5, nur im Test | (web) |
| C++ | C++20, CMake, unter Windows der Compiler von Visual Studio | Wie JCommander (doc) |
| WiX Toolset | 7 | Wie JCommander (doc) |

### 19.4 Tasks

| Task | Was er tut |
| --- | --- |
| `cdiValidate` | Prüft das Deployment jeder Anwendung zur Build-Zeit (Familie) |
| `forbiddenApiCheck` | Prüft die Class-Dateien der geteilten Module gegen die Liste aus 5.3 |
| `androidApiCheck` | Prüft die JVM-Artefakte, die auf ART laufen, gegen API 26 |
| `conformanceCheck` | Führt das Konformitätsprogramm auf HotSpot, im Native Image und auf Scala Native aus und vergleicht die Protokolle |
| `angusCheck` | Vergleicht MIME und Sitzungen mit Angus Mail (8.10) |
| `fuzzCheck` | Fuzzing der Codecs, des MIME-Lesers, des XML-Lesers und des Rahmenlesers der Pipe |
| `webBundle` | Linkt den Verfasser mit Scala.js und legt das Bündel in die Ressourcen der Anwendungen |
| `buildNative`, `buildBrowserHost` | Rufen CMake für `jmail_native` und `jmail-browser` auf |
| `nativeImage`, `nativeImageSmoke`, `installer` | Wie bei JCommander (14.1, 14.5, 14.6) |

### 19.5 Regeln und CI

* **Lokal** gelten die Regeln der Familie (3.4): `sbt --server`, ein Lastlauf zur Zeit, nie pushen.
* **CI** baut je System auf diesem System: Tests und `cdiValidate` überall; native Bibliotheken, Native Image, Rauchtest und Installer je Desktop-System; ein Emulator für Android; ein macOS-Läufer für den iOS-Simulator (A-UI20).
* **Der gemeinsame Kern** wird bei jedem Lauf für die JVM und für Scala Native gebaut und geprüft, auch solange es nur den Desktop gibt.

---

## 20. Teststrategie

| Ebene | Was geprüft wird | Wie |
| --- | --- | --- |
| **Domäne, MIME, Codecs** | Reine Funktionen | Unit-Tests auf JVM und Scala Native, die Domäne auch auf Scala.js |
| **MIME-Korpus** | Struktur, Kopfzeilen und Text wirklicher Nachrichten | Golden-Files und der Vergleich mit Angus Mail (`angusCheck`); Abweichungen sind gelistet und begründet |
| **Sitzungen** | IMAP und SMTP gegen einen geskripteten Server im Speicher und gegen aufgezeichnete Sitzungen | Deterministisch, in jedem Lauf |
| **Echte Server** | Dieselben Abläufe gegen Dovecot und weitere Server im Container | Eigener Lauf, nicht bei jedem Build |
| **Port-Verträge** | Jedes Backend gegen die Suite seines Ports: SQLite, Schlüsselspeicher, Transport, Zeichensätze, Kryptografie | `jmail-spi-testkit`, auf der jeweiligen Plattform |
| **Abgleich** | Zufällige Folgen aus Änderungen am Server, Aktionen des Nutzers, Abbrüchen und Fehlern. Invarianten: In Ruhe gleicht der lokale Bestand dem Server; keine Operation wirkt doppelt; keine geht verloren; ein Abbruch kostet höchstens eine Seite | Eigenschaftsbasiert gegen den geskripteten Server |
| **Speicher** | Migrationen gegen Datenbanken früherer Fassungen; die Pläne der großen Abfragen; Last mit einer Million Zeilen | Golden-Files; Messprogramm |
| **View-Models** | Navigation, Liste, Verfasser, Kontoeinrichtung | Ohne Toolkit, mit deterministischem `AppThread` und geskripteter `Interaction` |
| **Ansichten** | Wenige Tests je Plattform | Mit dem Testkit von Scala EE UI |
| **Vertrag der Web-Engine** | Präparierte Nachrichten: Skript, Ereignisattribute, externe Bilder, Stile mit Nachladen, Formulare, Weiterleitungen, Rahmen, SVG. Erwartung: kein Skript, keine Anfrage ins Netz | Dieselbe Suite gegen CEF, WebView und WKWebView |
| **Browser-Host** | Das Protokoll gegen einen Schein-Host in Scala; der Host gegen einen Schein-Client | Ohne Chromium beziehungsweise ohne JMail |
| **Native Image** | Was nur im Image bricht | `nativeImageSmoke` (14.6) |
| **Über Laufzeiten** | Ein Protokoll auf HotSpot, Native Image, Scala Native, später ART | `conformanceCheck` |
| **Fuzzing** | Alles, was fremde Bytes liest | `fuzzCheck` |
| **Budgets** | Abschnitt 21 | Messprogramme, einzeln gestartet |

---

## 21. Budgets

Vorschläge. Die Werte setzt der Eigentümer, gemessen wird auf seiner Maschine und auf je einem Referenzgerät.

| | Budget | Vorschlag | Gemessen in |
| --- | --- | --- | --- |
| B-M1 | Kaltstart des Desktops bis zur bedienbaren Liste aus dem lokalen Bestand | Höchstens 1,0 s bei 100.000 Nachrichten | Phase 1 |
| B-M2 | Erste HTML-Nachricht nach dem Start; Wechsel zwischen lokal vorhandenen Nachrichten | Höchstens 1,5 s nach dem Start; höchstens 100 ms je Wechsel | D0.1 |
| B-M3 | Ordner mit einer Million Nachrichten öffnen und durchrollen | Erste Seite in höchstens 300 ms; Rollen ohne sichtbares Stocken | D0.3 |
| B-M4 | Erstabgleich | Mindestens 500 Kopfdatensätze je Sekunde gegen einen lokalen Dovecot | D0.2 |
| B-M5 | Arbeitsspeicher im Leerlauf | Höchstens 200 MB für `JMail.exe`; der Browser-Host wird getrennt ausgewiesen | Phase 2 |
| B-M6 | Volltextsuche über eine Million Nachrichten | Erste Treffer in höchstens 200 ms | D0.3 |
| B-M7 | Größe | Wird gemessen. Erwartung **[A]**: Installer 120 bis 180 MB, installiert 350 bis 500 MB, davon der größte Teil Chromium | Phase 6 |
| B-M8 | Sicherheitsaktualisierung von Chromium beim Nutzer | Höchstens sieben Tage nach der Freigabe durch CEF | Phase 5 |
| B-M9 | Mobiler Hintergrundlauf | Endet oder unterbricht sauber in höchstens 25 s | D0.7, D0.8 |
| B-M10 | Parser | Feste Grenzen; keine Eingabe kostet mehr als lineare Arbeit; das Fuzzing bleibt über die vereinbarte Laufzeit ohne Fund | Laufend |

---

## 22. Erweiterungen an den Bibliotheken

Anforderungen an Geschwisterprojekte. Geändert wird dort nichts ohne das Wort des Eigentümers (3.4); bis dahin steht hier, was JMail braucht.

| | An | Anforderung | Wofür |
| --- | --- | --- | --- |
| XR-M1 | `scala-ee-ui-javafx` | Eine Platzhalter-Komponente für einen fremden Bereich: Sie meldet Lage, Größe, Sichtbarkeit und Skalierung in Pixeln des Fensters, nimmt den Fokus an und gibt ihn weiter | Web-Bereich als Kindfenster (11.5) |
| XR-M2 | `scala-ee-ui-ios` | Laufzeitbindung und Handle-Tabelle als öffentliche Schnittstelle, damit eine Anwendung eigene Klassen und Delegaten anbinden kann (WKWebView); ein Weg für eigene Shim-Funktionen | Web-Engine und Plattform-Backends unter iOS (16.2) |
| XR-M3 | Scala EE UI, Zellen-Hosts | Eine virtuelle Listenquelle: Größe, Zugriff über den Index, Bereichsmeldungen. Nur falls D0.3 zeigt, dass eine `ListProperty` mit einer Million Einträgen nicht trägt | Nachrichtenliste (12.4) |
| XR-M4 | Property, Validation, JSON Mapper, JAX-RS-Client | Zeilen für Scala Native beziehungsweise Engines für Android und iOS: XR-UI1, XR-UI3, XR-UI4 mit JMail als Verbraucher | iOS und Android (Q-M13) |
| XR-M5 | `scala-ee-http` | Lauschen auf Port 0 und Abfrage des gebundenen Ports, falls es das nicht schon gibt (A-M14) | Loopback-Empfänger (8.6) |
| XR-M6 | `scala-ee-ui-ember` (früher `scalajs-ember`) | Eine veröffentlichte Fassung auf Scala EE UI (heute ein Patch aus UI8) (doc), für den Desktop in JavaFX; das baut der Eigentümer gerade (2026-12-15). Zu klären: Ausgabe als HTML und als Text, Einlesen von fremdem HTML in das Schema, Meldung des Zustands an der Schreibmarke, Verhalten mit Bildschirmtastaturen. **Stand 2026-12-18:** 3.5.0-SNAPSHOT läuft im Verfasser des Desktops (`HANDOVER-EMBER.md`), HTML und Textfassung gehen als `multipart/alternative`. Befunde: (a) **geschlossen** (Branch `fx-theme-colors` in ember, lokal veröffentlicht, noch nicht in embers `master`): `FxDocumentEditor.theme` stellt Schriften und Farben ein, vor dem Einhängen und jederzeit danach; der Text folgt dem dunklen Thema (DESIGN.md 7.7); (b) Bilder nur über `https`, kein Weg für eigene Bytes, `cid:`-Bilder gehen damit nicht; (c) `HtmlExport` schreibt einen leeren Absatz als leeres `<p>`, das in Mail-Clients keine Höhe hat, und Leerzeichen in Folge ungeschützt: JMail ergänzt beides selbst (`MailHtml`); (d) `ClipboardCodec.text` lässt Listenzeichen, Zitatzeichen und Linkadressen weg, die Textfassung macht JMail (`MailText`); (e) der Alias `publishLocalJVM` lässt `ember-fx-handles` aus; (f) OpenJFX 25.0.5.1 gegen 26.0.2 in JMail | Verfasser (11.9) |
| XR-M7 | `scala-ee-ui-android` | Nichts über UI6 hinaus: Den Web-Bereich schreibt JMail als eigene Komponente über `ViewComponent` | Vermerk |
| XR-M8 | `scala-ee-orm` | SQLite als zweites Ziel (9.2): die SQL-Variante für Ladeschritte und Abfragen, eine Schreibausführung als Folge in einer Transaktion mit derselben Bedeutung (Wächter, `StaleAggregate`, `AggregateDamaged`), SQLite-Typen und -DDL, der Treiber-Port als `scala-ee-orm-sqlite` mit einer FFM-Umsetzung für JVM und Native Image, ein schmaler Weg für eine Spalte von Zahlen ohne JSON; später Scala Native und ART. Vom Eigentümer am 2026-12-08 freigegeben; gebaut wird es von der Sitzung, die am ORM arbeitet (Entscheidung des Eigentümers vom selben Tag) | Lokaler Speicher (9) |

Der JAX-RS-Client und der JSON Mapper tragen, was JMail heute von ihnen braucht. Für JMAP in Phase 9 ist zu prüfen, wie der Client große Antworten strömt.

---

## 23. Stufenplan

### 23.1 Phase 0: Durchstiche

Wegwerf-Code. Jeder Durchstich hinterlässt einen Bericht unter `docs/`, der sagt, was getragen hat und was nicht, so wie die Familie es mit ihren Machbarkeitsstudien hält (doc).

| | Durchstich | Frage | Entscheidet |
| --- | --- | --- | --- |
| D0.1 | **Chromium im JavaFX-Fenster.** Das Startprogramm von CEF mit Client-DLL und Sandbox, als Kindfenster einer JavaFX-Anwendung im Native Image, gesteuert über die Pipe; dazu der Off-Screen-Weg | Hält die Einbettung bei Größe, Skalierung, Fokus und Tastatur? Was kosten Start, Speicher und Bildübertragung? | Q-M1, Q-M2; A-M1 bis A-M3; B-M2 |
| D0.2 | **IMAP in drei Laufzeiten.** Codec und Sitzung gegen Dovecot auf HotSpot, im Native Image und auf Scala Native; TLS und Vertrauensspeicher im Image | Trägt der eigene Stapel? Welcher Vertrauensweg gilt im Image? | Q-M3; A-M5, A-M8; B-M4 |
| D0.3 | **SQLite über FFM, darüber das ORM.** Im Native Image, mit FTS5 und einer Million Zeilen; eine Liste mit einer Million Kennungen in JavaFX; dieselben Messungen über das ORM mit dem Ziel SQLite | Reichen Downcalls je Zeile? Trägt die Liste? Was kostet das ORM auf SQLite? | Q-M12, Q-M19; A-M4, A-M19; B-M3, B-M6; XR-M3, XR-M8 |
| D0.4 | **Querbau.** `domain`, `mime`, die Protokolle und `store` für Scala Native, die Domäne für Scala.js; probeweise die geteilten Quellen von Mapper und Validation | Stimmt die Liste aus 5.3? Wie groß ist die Lücke der Familie? | A-M8; Q-M13 |
| D0.5 | **MIME gegen die Referenz.** Ein Korpus durch den eigenen Leser und durch Angus Mail; alle Zeichensätze im Image | Wie weit ist der eigene Leser? Was kostet `AddAllCharsets`? | Q-M3; A-M6, A-M15 |
| D0.6 | **Anmeldung.** OAuth über Systembrowser und Loopback-Empfänger bei Google und Microsoft mit einer eigenen Test-Kennung; `XOAUTH2` und `OAUTHBEARER` gegen die echten Server | Trägt der Weg? Was verlangen die Anbieter? | Q-M9; A-M14 |
| D0.7 | **Android**, nach S3. Der Kern auf ART, SQLite, eine WebView im Profil `mail`, ember mit Bildschirmtastatur | Was 15 annimmt | A-M7, A-M9, A-M10, A-M12, A-M13; B-M9 |
| D0.8 | **iOS**, nach S4. Die statische Bibliothek, Transport mit TLS, SQLite, WKWebView über die Laufzeitbindung | Was 16 annimmt | A-M10, A-M11, A-M13, A-M17; B-M9 |

D0.1 und D0.2 tragen die beiden größten Risiken (R-M1, R-M2) und kommen zuerst.

### 23.2 Phasen

| Phase | Inhalt | Fertig, wenn |
| --- | --- | --- |
| **1 Skelett** | Module, CDI, Zustand, Speicher; IMAP lesend für ein Konto mit Passwort; Ordnerbaum, Liste, Lesebereich mit Browser-Host im Profil `mail`; Native Image mit Rauchtest | Ein echtes Postfach lässt sich im Native Image lesen, auch ohne Netz |
| **2 Operationen** | Operationen mit Überlagerung, `IDLE`, schneller Abgleich, Unterhaltungen, Suche lokal und auf dem Server, mehrere Konten, gemeinsamer Eingang | Die Eigenschaftstests des Abgleichs bestehen; JMail ist ohne Netz bedienbar |
| **3 Verfassen** | MIME schreiben, SMTP, Postausgang, Verfasser mit ember in JavaFX, Entwürfe, Anhänge, Signaturen | Schreiben, Antworten und Weiterleiten im Alltag |
| **4 Anmeldung** | OAuth, Autokonfiguration, Anbietertabelle, die Erweiterung von Gmail, Eigenheiten | Konten bei Google und Microsoft laufen mit OAuth |
| **5 Browser** | Profil `web`: Tabs, Downloads, Drucken, Berechtigungen; der Aktualisierer für den Host | Links öffnen im Client; ein Chromium-Update kommt ohne neuen Installer an |
| **6 Auslieferung** | Benachrichtigungen, Infobereich, `mailto:`, Installer, Signatur, Themen, vollständige Tastaturbedienung, Bedienungshilfen | Erste Ausgabe für Windows |
| **7 Android** | Nach UI6: View-Modul, Plattform-Backends, Hintergrundläufe, WebView | Lesen, Ordnen und Schreiben auf einem Gerät |
| **8 iOS** | Nach UI7 und XR-M4: dasselbe für iOS | Im Simulator, dann auf einem Gerät |
| **9 Ausbau** | JMAP, Microsoft Graph, Gmail-API; Linux und macOS als Desktop; S/MIME und OpenPGP; Begleitdienst für Push; Sieve; CardDAV; Einladungen; Unterhaltung in einem Dokument | Je für sich |

```mermaid
flowchart LR
    P0["0 Durchstiche"] --> P1["1 Skelett"] --> P2["2 Operationen"] --> P3["3 Verfassen"] --> P4["4 Anmeldung"] --> P5["5 Browser"] --> P6["6 Auslieferung"] --> P9["9 Ausbau"]
    UI6["Scala EE UI: S3, UI6"] --> P7["7 Android"]
    UI7["Scala EE UI: S4, UI7"] --> P8["8 iOS"]
    FAM["Familie auf Scala Native: XR-M4"] --> P8
    P3 --> P7
    P7 --> P8
```

Jede Phase endet mit einem Programm, das sich benutzen lässt. Phase 3 und Phase 4 lassen sich tauschen, wenn die Konten des Eigentümers OAuth verlangen. Die Phasen 7 und 8 beginnen, wenn Scala EE UI so weit ist, nicht wenn JMail es wäre.

---

## 24. Risiken, Annahmen, offene Fragen

### 24.1 Risiken

| | Risiko | Gegenmaßnahme |
| --- | --- | --- |
| R-M1 | **Die Einbettung des Chromium-Fensters in JavaFX hält nicht:** Fokus, Skalierung, Flackern. Fenster zweier Prozesse teilen sich unter Windows die Eingabeverarbeitung; hängt der Browser, kann das Elternfenster stocken (k) | D0.1 vor allem anderen. Off-Screen als zweiter Weg im selben Protokoll. Ein Wächter beendet einen Host, dessen Herzschlag ausbleibt. Letzter Rückfall: WebView2 hinter demselben Vertrag |
| R-M2 | **Der eigene Protokollstapel kostet mehr als gedacht;** wirkliche Server haben Eigenheiten | Stufen: lesen, ändern, senden. Vergleich mit der Referenz. Eigenheiten als Daten. Rückfall: ein Adapter auf Angus Mail für die JVM-Ziele (8.2) |
| R-M3 | **UI6 und UI7 sind nicht gebaut,** S3 und S4 nicht gelaufen (doc) | Desktop zuerst. Der Kern wird von Anfang an für Scala Native gebaut. D0.7 und D0.8 erst nach S3 und S4 |
| R-M4 | **Die Familie ist auf Scala Native unvollständig** (doc) | Q-M13; D0.4 misst den Aufwand, bevor Phase 8 geplant wird |
| R-M5 | **Wer Chromium ausliefert, muss es aktuell halten** | Eigener Prozess, eigener Aktualisierer, Budget B-M8. Solange es keinen Aktualisierungsweg gibt, bleibt das Profil `web` aus; `mail` und `app` laden nichts aus dem Netz und sind weniger ausgesetzt, aber nicht unverwundbar |
| R-M6 | **Größe und Speicher:** Chromium bringt mehrere hundert Megabyte und mehrere Prozesse mit | Messen (B-M5, B-M7). Nur die nötigen Sprachdateien. Eine Einstellung startet den Host erst bei Bedarf |
| R-M7 | **iOS ohne Chromium;** drei Engines verhalten sich verschieden | Offen gesagt (Q-M6). Eine Vertrags-Suite je Engine. Der Verfasser wird auf allen drei Engines geprüft |
| R-M8 | **Registrierung und Prüfung bei Google und Microsoft** dauern oder scheitern | Früh beantragen (Q-M9). Bis dahin App-Passwörter und eine eigene Kennung des Nutzers |
| R-M9 | **Mobile Hintergrundgrenzen:** Neue Post kommt verspätet | In der Oberfläche ehrlich sagen. Begleitdienst als spätere, eigene Entscheidung (Q-M10) |
| R-M10 | **TLS-Vertrauen im Native Image:** eingefrorene Wurzeln, Zertifikatsstellen von Unternehmen, Virenscanner, die TLS aufbrechen | Der Speicher des Systems als Maßstab (14.1); D0.2; Ausnahmen nur je Fingerabdruck |
| R-M11 | **Große Postfächer:** Liste, Index und Suche werden träge | D0.3; Budgets B-M3 und B-M6; Listen als Werte (12.4) |
| R-M12 | **Drei Buildsysteme und zwei C++-Projekte** | Die Hüllen für Gradle und Xcode bleiben minimal; alles Scala baut sbt; CI je System |
| R-M13 | **Ein Eigentümer, ein sehr breites Vorhaben:** Client, Protokolle, Browser, drei Plattformen | Die Reihenfolge (Q-M8). Jede Phase liefert ein benutzbares Programm. Die Nicht-Ziele (4.3) |
| R-M14 | **ember trägt auf mobilen Engines nicht:** Bildschirmtastatur, Autokorrektur, Auswahl | Früh prüfen (D0.7, D0.8). Rückfall: Verfasser nur für Text |
| R-M15 | **Im Off-Screen-Weg fehlen die Bedienungshilfen** | Kindfenster, wo es geht. Die Textfassung als Ausweg. Später eine Brücke für den Zugänglichkeitsbaum |
| R-M17 | **Das ORM auf SQLite kostet mehr als gedacht** oder verzögert den Speicher: Schreibfolge statt einer Anweisung, eine zweite SQL-Variante, Scala Native und ART als neue Laufzeiten des ORM | D0.3 misst zuerst das ORM auf SQLite, bevor `jmail-store` darauf baut. Volltext und Listenindex bleiben SQL. Rückfall für einzelne Pfade: `sql"…"` im ORM, nicht ein zweiter Speicher |
| R-M16 | **Lücken in der Engine oder im eigenen Host** | Sandbox und Aktualisierung. Der Host hält keine Geheimnisse und entscheidet nichts. JMail prüft jede Nachricht des Hosts wie fremde Eingabe: Rahmengröße, Schema, Kennungen |

### 24.2 Annahmen

| | Annahme | Geprüft in |
| --- | --- | --- |
| A-M1 | Das Fenster eines fremden Prozesses lässt sich unter Windows als Kindfenster in ein JavaFX-Fenster setzen, mit richtiger Skalierung, Größenänderung und Fokus | D0.1 |
| A-M2 | CEF erzeugt unter seinem Startprogramm mit Sandbox einen Browser im Alloy-Stil mit fremdem Elternfenster und einen ohne Fenster | D0.1 |
| A-M3 | Standardeingabe und Standardausgabe des Hosts tragen das Protokoll, auch für Bilder im Off-Screen-Weg; sonst eine benannte Pipe mit Zugriffsschutz und gemeinsamer Speicher für Bilder | D0.1 |
| A-M4 | SQLite über FFM ist im Native Image schnell genug, wenn je Zeile mehrere Downcalls anfallen | D0.3 |
| A-M5 | Im Native Image lässt sich die Kette gegen den Speicher des Systems prüfen, über einen eigenen Vertrauensverwalter und `jmail_native` | D0.2 |
| A-M6 | `-H:+AddAllCharsets` bringt alle benötigten Zeichensätze ins Image, zu vertretbarer Größe | D0.5 |
| A-M7 | Der mitgelieferte SQLite-Treiber von AndroidX hat die Form des Ports und ist ohne Kotlin-Besonderheiten aus Scala nutzbar | D0.7 |
| A-M8 | Der gemeinsame Kern linkt auf Scala Native; die Liste fehlender JDK-Teile in 5.3 stimmt | D0.4 |
| A-M9 | Der gemeinsame Kern läuft auf ART und übersteht R8 | D0.7, nach S3 |
| A-M10 | FTS5 ist in den SQLite-Bibliotheken von Android und iOS vorhanden, in einer Fassung ab 3.43; sonst ein Index mit eigenem Inhalt | D0.7, D0.8 |
| A-M11 | WKWebView lässt sich über die Laufzeitbindung und den C-Shim vollständig steuern: Schema-Handler, Inhaltsregeln, Delegaten, Skript-Nachrichten | D0.8 |
| A-M12 | Die WebView von Android bietet je Rolle ein eigenes Profil; sonst genügt der Betrieb ohne Cookies, Speicher und Cache | D0.7 |
| A-M13 | ember läuft in der WebView und in WKWebView, auch mit Bildschirmtastatur | D0.7, D0.8 |
| A-M14 | `scala-ee-http` lauscht auf einem freien Port und nennt ihn | D0.6 |
| A-M15 | Angus Mail taugt als Maßstab: Es liest den Korpus, und die Abweichungen lassen sich listen | D0.5 |
| A-M16 | Unter Linux mit X11 lässt sich ein Kindfenster einhängen wie unter Windows | Phase 9 |
| A-M17 | Die Netzwerk-API von iOS lässt sich über den C-Shim blockierend nutzen, auch für STARTTLS | D0.8 |
| A-M18 | Die Größen aus B-M7 | Phase 6 |
| A-M19 | Das ORM auf SQLite hält die Budgets: Speichern eines Aggregats und Ladeschritte in Bruchteilen einer Millisekunde, Erstabgleich über `saveAll` mit mindestens 500 Kopfdatensätzen je Sekunde (B-M4) | D0.3 |

Dazu gelten die Annahmen von Scala EE UI für Android und iOS (A-UI8 bis A-UI20) (doc).

### 24.3 Fragen an den Eigentümer

**Entschieden** am 2026-12-08 **[D]**. Die Begründung ist die des Eigentümers.

| | Frage | Entscheidung | Begründung |
| --- | --- | --- | --- |
| Q-M1 | Wie kommt Chrome in den Desktop-Client? | (a) Chromium über CEF im eigenen Prozess mit Sandbox (11.4) | Sicherheit |
| Q-M3 | Woher kommen IMAP, SMTP und MIME? | P2: eigene Module in reinem Scala, Angus Mail als Maßstab im Test (8.2) | Unabhängigkeit |
| Q-M5 | Wie wird HTML-Post verfasst? | (a) Eine Web-Komponente mit ember auf allen Plattformen (11.9). Am 2026-12-15 für den Desktop präzisiert: ember läuft dort in JavaFX, nicht in CEF | Wiederverwendbarkeit; „ember Editor wird in Java FX laufen" |
| Q-M6 | Welche Web-Engine nutzen Android und iOS? | (a) Die des Systems: WKWebView unter iOS, System-WebView und Custom Tabs unter Android (11.2) | Kompatibilität |
| Q-M8 | In welcher Reihenfolge kommen die Plattformen? | (a) Windows, Android, iOS, danach Linux und macOS (23) | Produktivität |
| Q-M9 | Wer registriert JMail bei Google und Microsoft? | (a) Der Eigentümer, mit eigener Registrierung (8.6) | Benutzerfreundlichkeit |
| Q-M19 | Worauf steht der lokale Speicher? | Auf Scala EE ORM; was das ORM dafür braucht, wird im ORM gebaut (9.1, 9.2, XR-M8) | „Wir haben Scala EE ORM, wir sollten das in dem Mailclient nutzen, wenn dafür eine Anpassung sein muss, dann machen wir das für ORM“ |

**Offen:**

| | Frage | Optionen | Empfehlung |
| --- | --- | --- | --- |
| Q-M2 | Wie sitzt der Browser im Fenster? | (a) Kindfenster unter Windows, Off-Screen als zweiter Weg. (b) Überall Off-Screen. (c) Ein eigenes Fenster neben JMail | **(a)**, nach dem Bericht von D0.1 |
| Q-M4 | Wo leben die Protokollmodule? | (a) In JMail beginnen, später entscheiden. (b) Sofort als Familienmitglied `scala-ee-mail`. (c) Auf Dauer in JMail | **(a)** |
| Q-M7 | Welche Protokolle in der ersten Ausgabe? | (a) IMAP und SMTP. (b) Zusätzlich JMAP. (c) Zusätzlich POP3 oder Exchange | **(a)** |
| Q-M10 | Push auf Mobilgeräten? | (a) Zunächst nach dem Plan des Systems; ein Begleitdienst später als eigene Entscheidung. (b) Begleitdienst von Anfang an. (c) Nie | **(a)** |
| Q-M11 | Wie wird der Browser aktualisiert? | (a) Eigener Aktualisierer mit signiertem Manifest; Ablage und Schlüssel beim Eigentümer. (b) Nur mit jedem neuen Installer. (c) Über einen Paketmanager des Systems | **(a)**; bis dahin (b), und das Profil `web` erst mit (a) |
| Q-M12 | Welche lokale Datenbank? | (a) SQLite überall. (b) Je Plattform die eigene. (c) Dateien mit eigenem Index | **(a)** |
| Q-M13 | Kommt die Familie auf Scala Native? | (a) Property veröffentlichen; Validation, Mapper und Client dorthin bringen (Q-UI8, Richtung b). (b) iOS auf einem anderen Weg (Scala EE UI 15.8). (c) iOS zurückstellen | **(a)**, vor Phase 8; D0.4 misst den Aufwand |
| Q-M14 | Namen und Lizenz | `com.anjunar.jmail`, Repository `jmail`, Präfix `jmail-`, Programmname JMail, MIT wie die Familie. Ob der Name frei ist, hat dieses Dokument nicht geprüft | So übernehmen und den Namen vor der ersten Ausgabe prüfen |
| Q-M15 | In welcher Sprache steht dieses Dokument? | (a) Deutsch wie bei JCommander. (b) Englisch wie in der Familie | **(a)** für die Anwendung; englisch für das, was Familienmitglied wird |
| Q-M16 | Gemeinsamer Code mit JCommander? | (a) Muster übernehmen, Code getrennt. (b) Ein kleines gemeinsames Modul für Auswahl, `SecretStore`, `AppThread`, `Interaction`, Zustandsdatei. (c) Nach der ersten Ausgabe entscheiden | **(c)**, bis dahin (a) |
| Q-M17 | Wann kommen S/MIME und OpenPGP? | (a) Nach der ersten Ausgabe. (b) Signaturen prüfen schon in der ersten. (c) Nie | **(a)** (17.4) |
| Q-M18 | Unterhaltung in einem Dokument, mit eigenem Skript? | (a) Zunächst eine Nachricht je Ansicht; später mit eigener Prüfung. (b) Von Anfang an | **(a)** (11.8) |

---

## Anhang A: Browser-Host-Protokoll

Skizze der Fassung 1. Zwei Byteströme zwischen `JMail.exe` und `jmail-browser.exe`.

**Rahmen.** `u32 Länge | u8 Art | u32 Kennung | Nutzlast`, Zahlen in Little Endian. Ein Rahmen ist höchstens 1 MiB groß. Ein Rahmen unbekannter Art oder mit Überlänge beendet die Verbindung; JMail startet den Host dann neu.

| Art | Bedeutung | Nutzlast |
| --- | --- | --- |
| 1 | Nachricht | JSON-Objekt mit `type`; unbekannte Typen und Felder werden überlesen |
| 2 | Daten | Ein Stück eines Stroms; die Kennung nennt den Strom |
| 3 | Ende | Schließt einen Strom ab |
| 4 | Abbruch | Der Empfänger will den Strom nicht mehr |
| 5 | Guthaben | Flusskontrolle: Der Empfänger gibt weitere Bytes frei |

**Beginn.** Der Host sendet `hello` mit Protokollfassung, ältester verstandener Fassung, Chromium-Fassung und dem Zustand der Sandbox. JMail antwortet mit `welcome`: gewählte Fassung, Sprache, Verzeichnis für das Profil `web`. Passen die Fassungen nicht zusammen, beendet JMail den Host und nimmt die Fassung aus dem Installer.

**JMail an den Host**

| Nachricht | Inhalt |
| --- | --- |
| `createBrowser` | Kennung, Profil, Elternfenster und Lage oder „ohne Fenster", Skalierung |
| `setBounds`, `setVisible`, `focus` | Lage, Sichtbarkeit, Fokus eines Browsers |
| `loadDocument` | Profil `mail` und `app`: die Kennung eines Dokuments; alles Weitere fragt der Host als Ressource an |
| `copy` | Die Auswahl der Seite in die Zwischenablage |
| `loadUrl`, `goBack`, `goForward`, `reload`, `stop` | Nur im Profil `web` |
| `resourceResponse`, `resourceDenied` | Antwort auf `resourceRequest`: Status, Typ, Kopfzeilen und ein Strom, oder die Ablehnung |
| `navigationDecision`, `downloadDecision`, `permissionDecision` | Antworten auf die Fragen des Hosts |
| `pageMessage` | Ein JSON-Dokument der Host-Brücke an die Seite; nur im Profil `app` |
| `find`, `stopFind`, `zoom`, `print`, `printToPdf` | Werkzeuge einer Ansicht |
| `snapshot` | Fordert ein Standbild an (11.5) |
| `sendKey`, `sendMouse`, `sendWheel`, `sendIme` | Eingaben; nur ohne Fenster |
| `closeBrowser`, `ping`, `shutdown` | Lebenszyklus |

**Der Host an JMail**

| Nachricht | Inhalt |
| --- | --- |
| `created`, `closed` | Lebenszyklus eines Browsers |
| `loadState`, `titleChanged`, `urlChanged` | Ladezustand mit Fehler, Vor und Zurück; Titel; Adresse |
| `resourceRequest` | Kennung, Browser, Adresse, Methode, Art der Ressource. Ohne Antwort in der Frist gilt die Anfrage als abgelehnt |
| `navigationRequest` | Adresse, Nutzergeste, neues Fenster. Im Profil `mail` bricht der Host immer ab und meldet nur |
| `contextMenu` | Ort, Link, ob etwas gewählt ist (Bild und bearbeitbar folgen mit dem Profil `web`). Das Menü zeichnet JMail, der Host zeigt keines |
| `keyUnhandled`, `focusLeft`, `mousePressed` | Tasten, die die Seite nicht verbraucht hat; Fokus verlässt die Seite vorwärts oder rückwärts; ein Klick in die Seite, von dem das Fenster nichts merkt: ein offenes Menü von JMail schließt sich |
| `pageMessage` | Ein JSON-Dokument der Seite an JMail; nur im Profil `app` |
| `downloadRequest`, `downloadProgress`, `downloadDone` | Downloads; das Ziel nennt JMail |
| `permissionRequest` | Herkunft und Art der Berechtigung |
| `renderProcessGone` | Ein Renderer ist abgestürzt |
| `frame`, `cursorChanged` | Nur ohne Fenster: ein Bild als Strom mit Größe und geändertem Bereich; der Mauszeiger |
| `pong`, `log` | Herzschlag; Meldungen des Hosts |

**Regeln**

* **Ablehnen ist die Vorgabe.** Jede Frage des Hosts hat eine Frist. Bleibt die Antwort aus, gilt: nicht laden, nicht navigieren, nicht speichern, nicht erlauben.
* **Kein Code über die Pipe.** Es gibt keine Nachricht, die Skript in eine Seite bringt. Die Host-Brücke trägt Daten.
* **Ströme haben Guthaben.** Kein Anhang und kein Bild füllt den Speicher einer Seite. Bilder im Off-Screen-Weg werden verworfen und nicht gestaut: Es zählt das neueste.
* **Beide Seiten prüfen.** JMail behandelt Nachrichten des Hosts wie fremde Eingabe (R-M16).
* **Verträglichkeit.** Neue Nachrichten und Felder sind erlaubt und werden von der älteren Seite überlesen. Eine Änderung an der Bedeutung erhöht die Fassung; Host und JMail verstehen jeweils die eigene und die vorige.

---

## Anhang B: Datenbankschema

Skizze. Zeitpunkte sind Millisekunden seit der Epoche, Kennzeichen sind Bitfelder.

```sql
CREATE TABLE meta    (key TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID;
CREATE TABLE account (id INTEGER PRIMARY KEY, key TEXT NOT NULL UNIQUE);   -- key: das Konto in config.json

CREATE TABLE folder (
  id INTEGER PRIMARY KEY,
  account INTEGER NOT NULL REFERENCES account(id) ON DELETE CASCADE,
  path TEXT NOT NULL, delimiter TEXT, role INTEGER NOT NULL DEFAULT 0,
  remote_id TEXT,                               -- MAILBOXID nach RFC 8474, wenn vorhanden
  uid_validity INTEGER, uid_next INTEGER, highest_modseq INTEGER, sync_token TEXT,
  total INTEGER NOT NULL DEFAULT 0, unread INTEGER NOT NULL DEFAULT 0,
  UNIQUE (account, path));

CREATE TABLE conversation (
  id INTEGER PRIMARY KEY,
  account INTEGER NOT NULL REFERENCES account(id) ON DELETE CASCADE,
  remote_id TEXT, latest INTEGER NOT NULL,
  count INTEGER NOT NULL DEFAULT 0, unread INTEGER NOT NULL DEFAULT 0);

CREATE TABLE content (
  id INTEGER PRIMARY KEY,
  account INTEGER NOT NULL REFERENCES account(id) ON DELETE CASCADE,
  remote_id TEXT,                               -- EMAILID, X-GM-MSGID oder die Kennung von JMAP
  hash BLOB,                                    -- SHA-256 der Bytes, sobald sie vorliegen
  message_id TEXT, conversation INTEGER REFERENCES conversation(id),
  date INTEGER NOT NULL, size INTEGER NOT NULL,
  subject TEXT, sender TEXT, recipients TEXT, preview TEXT,
  has_attachment INTEGER NOT NULL DEFAULT 0,
  fetch_state INTEGER NOT NULL DEFAULT 0);      -- Kopf, Text, alles
CREATE INDEX content_remote       ON content(account, remote_id);
CREATE INDEX content_message_id   ON content(message_id);
CREATE INDEX content_conversation ON content(conversation, date);

CREATE TABLE entry (
  id INTEGER PRIMARY KEY,
  folder INTEGER NOT NULL REFERENCES folder(id) ON DELETE CASCADE,
  content INTEGER NOT NULL REFERENCES content(id),
  uid INTEGER,                                  -- NULL: lokal angelegt, noch nicht auf dem Server
  modseq INTEGER, flags INTEGER NOT NULL DEFAULT 0, keywords TEXT,
  date INTEGER NOT NULL,                        -- Kopie aus content, für den Sortierindex
  UNIQUE (folder, uid));
CREATE INDEX entry_list    ON entry(folder, date DESC, id);
CREATE INDEX entry_content ON entry(content);

CREATE TABLE blob (
  hash BLOB PRIMARY KEY, size INTEGER NOT NULL,
  refs INTEGER NOT NULL DEFAULT 0, used INTEGER NOT NULL) WITHOUT ROWID;

CREATE TABLE part (
  content INTEGER NOT NULL REFERENCES content(id) ON DELETE CASCADE,
  path TEXT NOT NULL,                           -- "1.2"
  type TEXT NOT NULL, charset TEXT, encoding TEXT, size INTEGER NOT NULL,
  name TEXT, content_id TEXT, disposition INTEGER NOT NULL DEFAULT 0,
  blob BLOB REFERENCES blob(hash),              -- NULL: noch nicht geladen
  PRIMARY KEY (content, path)) WITHOUT ROWID;

CREATE TABLE contact (
  id INTEGER PRIMARY KEY, address TEXT NOT NULL UNIQUE, name TEXT,
  sent INTEGER NOT NULL DEFAULT 0, received INTEGER NOT NULL DEFAULT 0, last INTEGER NOT NULL);

CREATE TABLE operation (
  id INTEGER PRIMARY KEY,
  account INTEGER NOT NULL REFERENCES account(id) ON DELETE CASCADE,
  kind INTEGER NOT NULL, payload TEXT NOT NULL, -- JSON: Exemplare, Ziel, Kennzeichen
  state INTEGER NOT NULL DEFAULT 0, attempts INTEGER NOT NULL DEFAULT 0,
  next_attempt INTEGER, error TEXT, created INTEGER NOT NULL);
CREATE INDEX operation_queue ON operation(account, state, id);

CREATE TABLE outbox (
  id INTEGER PRIMARY KEY,
  account INTEGER NOT NULL REFERENCES account(id) ON DELETE CASCADE,
  blob BLOB NOT NULL REFERENCES blob(hash),     -- die eingefrorene Nachricht
  envelope TEXT NOT NULL,                       -- JSON: Absender und alle Empfänger, auch Bcc
  draft INTEGER REFERENCES entry(id), send_after INTEGER NOT NULL,
  state INTEGER NOT NULL DEFAULT 0, attempts INTEGER NOT NULL DEFAULT 0, error TEXT);

CREATE TABLE draft (                            -- Entwürfe, die nur hier liegen (12.6)
  key TEXT PRIMARY KEY,
  payload TEXT NOT NULL,                        -- JSON: Felder, Dokument, Bezug; Dateien als Verweis auf blob
  updated INTEGER NOT NULL);

CREATE VIRTUAL TABLE content_fts USING fts5(    -- rowid = content.id
  subject, participants, body, attachments,
  content = '', contentless_delete = 1,
  tokenize = 'unicode61 remove_diacritics 2');
```

* **Der Sortierindex** `entry_list` trägt die Nachrichtenliste: Die Kennungen eines Ordners in Datumsfolge kommen aus dem Index allein, ohne die Tabelle zu lesen (12.4).
* **Der Volltextindex hat keinen eigenen Inhalt.** Der Text liegt in der Blob-Ablage und nicht ein zweites Mal in der Datenbank. Löschen ohne den alten Text setzt SQLite ab 3.43 voraus (k); auf einer älteren Bibliothek des Systems führt JMail den Index mit eigenem Inhalt (A-M10).
* **Fremdschlüssel** sind eingeschaltet. Blobs werden über `refs` gezählt und von einem Hintergrundlauf entfernt, nie in der Transaktion, die den letzten Verweis löst.

---

## Anhang C: Verworfene Wege

| Weg | Erwogen in | Warum nicht |
| --- | --- | --- |
| CEF im Prozess des Native Image, über FFM | 11.4 | Keine Sandbox seit M138, Streit um den Haupt-Thread, ein Absturz reißt alles mit, Rückrufe aus fremden Threads |
| JCEF | 11.4 | JNI und AWT als zweite Oberflächentechnik im Image |
| WebView2 | 11.4 | Nicht Chrome, nur Windows. Bleibt als Backend hinter demselben Vertrag möglich |
| Das installierte Chrome fernsteuern | 11.4 | Keine zugesicherte Schnittstelle, fremde Fenster, eigene Oberfläche von Chrome |
| JavaFX WebView | 11.4 | Älteres WebKit ohne Sandbox; nicht Chrome |
| Die ganze Oberfläche als Web-Anwendung | 11.4 | Widerspricht dem Auftrag, Scala EE UI je Plattform nativ zu nutzen |
| Angus Mail auf der JVM und eine C-Bibliothek auf iOS | 8.2 | Zwei Stapel unter einer Abgleichslogik; C liest fremde Eingaben |
| Eine C-Bibliothek für Mail überall | 8.2 | Drei Bindungstechniken; C liest fremde Eingaben |
| Die JVM-Artefakte über Substrate nach iOS | 8.2 | Nicht der Weg von Scala EE UI |
| Ein eigener Speicher neben dem ORM | 9.1 | Entwurf 0.2 sah ihn vor, weil das ORM nur PostgreSQL kannte; der Eigentümer hat das ORM gewählt und dessen Anpassung freigegeben (Q-M19) |
| Eine Datenbank in reinem JVM-Code | 9.1 | Läuft nicht auf iOS |
| Der Speicher jeder Plattform | 9.1 | Drei Speicher, drei Schemata |
| Anmeldung in der eingebetteten Engine | 8.6 | Von Google gesperrt; der Nutzer könnte die Adresszeile nicht prüfen |
| HTML bereinigen als erste Verteidigung | 11.8 | Zwei Parser, die dasselbe HTML verschieden verstehen |
| Native Rich-Text-Editoren je Plattform | 11.9 | Drei Modelle, keines trägt fremdes HTML verlustfrei |
| Gemeinsame Widgets für alle Plattformen | 5.2 | Scala EE UI schließt sie aus (doc) |
| Backends als `@Alternative` je Betriebssystem | 13.3 | Kein Rückfall zur Laufzeit, keine Vorgabe je Port (JCommander, doc) |
| Upcalls über FFM | 14.1 | Nicht nötig; fremde Threads blieben aus dem Image |
| Dauerhaftes `IDLE` über einen Vordergrunddienst unter Android | 15.2 | Vom System zeitlich begrenzt |
| Ein Server als Voraussetzung | 4.3 | JMail spricht direkt mit den Mailservern |
| Eigene Kryptografie | 17.1 | Grundsatz 4 |

---

## Quellen

**Dokumente im Wurzelordner und in den Geschwisterprojekten** (doc), gelesen am 2026-12-08:

* `HANDOVER.md` (Stand 2026-12-07) und `RELEASE-1.0.md` (2026-12-08) im Ordner `IdeaProjects`
* `scala-ee-ui/docs/ARCHITECTURE.md`, Draft 0.12: Abschnitte 1 bis 5, 14, 15, 16, 21, 22; dazu die Guides „getting-started" und „concepts"
* `jcommander/ARCHITECTURE.md`, `HANDOVER.md`, `README.md`, `build.sbt`
* README und Guides von `scala-ee-reflection`, `scala-ee-cdi`, `scala-ee-property`, `scala-ee-validation`, `scala-ee-json-mapper`, `scala-ee-servlet`, `scala-ee-jax-rs`; `CLAUDE.md` von `scala-ee-orm`; `build.sbt` von `scala-ee-property` und `scala-ee-ui`
* `scalajs-ember/README.md`

**Web** (web), gelesen am 2026-12-08:

* GraalVM, Foreign Function and Memory API in Native Image: <https://docs.oracle.com/en/graalvm/jdk/25/docs/reference-manual/native-image/native-code-interoperability/ffm-api>
* GraalVM, Certificate Management in Native Image: <https://www.graalvm.org/dev/reference-manual/native-image/dynamic-features/CertificateManagement/>
* GraalVM, Accessing Resources in Native Image (Gebietsschemata): <https://www.graalvm.org/dev/reference-manual/native-image/dynamic-features/Resources>
* CEF, Sandbox Setup: <https://chromiumembedded.github.io/cef/sandbox_setup>
* CEF, Ankündigungen zum Chrome-Startcode mit Alloy-Stil (M125) und zur Sandbox über das Startprogramm (M138): <https://groups.google.com/g/cef-announce/c/s1WaovAopFo>, <https://groups.google.com/g/cef-announce/c/G8SU9Jr4xos>
* Google, Anmeldung aus eingebetteten Browser-Frameworks: <https://developers.googleblog.com/en/guidance-to-developers-affected-by-our-effort-to-block-less-secure-browsers-and-applications/>
* Google, Verifizierung für eingeschränkte Bereiche: <https://developers.google.com/identity/protocols/oauth2/production-readiness/restricted-scope-verification>
* Microsoft, Zeitplan für SMTP AUTH mit Passwort in Exchange Online (nur Titel und Datum waren abrufbar): <https://techcommunity.microsoft.com/blog/Exchange/updated-exchange-online-smtp-auth-basic-authentication-deprecation-timeline/4489835>
* Eclipse Angus Mail: <https://eclipse-ee4j.github.io/angus-mail>

**Nicht erneut gelesen** (k): die genannten RFCs, die nach Nummer zitiert sind; die Schnittstellen von Windows, Android, iOS, CEF und SQLite, soweit sie nicht oben stehen. Was mit (k) markiert ist, gehört vor dem Bau nachgelesen.

---

## Änderungsprotokoll

| Fassung | Datum | Inhalt |
| --- | --- | --- |
| 0.1 | 2026-12-08 | Erster Entwurf nach dem Auftrag des Eigentümers: Mail-Client auf der Scala-EE-Familie, Desktop als GraalVM Native Image mit eingebettetem Chromium, dazu Android und iOS |
| 0.2 | 2026-12-08 | Sechs Entscheidungen des Eigentümers eingetragen, jeweils mit seiner Begründung: Q-M1, Q-M3, Q-M5, Q-M6, Q-M8, Q-M9. Kurzfassung und 24.3 zeigen sie als entschieden; die Marken in 1, 8.2, 8.6, 11.2, 11.4 und 11.9 stehen jetzt auf [D] |
| 0.3 | 2026-12-08 | Entscheidung Q-M19 des Eigentümers: der lokale Speicher auf Scala EE ORM, das dafür SQLite als zweites Ziel bekommt. Geändert: Grundsatz 8, 3.1, 3.2, das Modul `jmail-store`, 9.1, 9.2, 9.6, 12.4 (Ergebnis von D0.3 zur Liste), XR-M8, D0.3, R-M17, A-M19, Anhang C |
| 0.4 | 2026-12-08 | D0.5 gelaufen, D0.1 jetzt auch im Native Image (`docs/d01`). Geändert: Stand, 8.7 (Zeichensätze, Stand des Lesers), 14.1 (Größe aller Zeichensätze, A-M6), `jmail-mime` hängt am Port `Charsets` in `spi`; XR-M8 baut die Sitzung am ORM |
| 0.5 | 2026-12-08 | D0.4 gelaufen. Geändert: Stand, 3.1 (Validation und JSON auf Scala Native), 5.3 (`forbiddenApiCheck` gebaut, reguläre Ausdrücke in `String`, zlib), 16.3 (die Lücke der Familie vermessen) |
| 0.6 | 2026-12-15 | Entscheidung des Eigentümers zu Q-M5 auf dem Desktop: ember läuft in JavaFX, nicht im Profil `app` von CEF. Geändert: Stand, Grundsatz 6, 3.1, 5.2, `jmail-ui-web`, 11.1, 11.2, 11.9, 12.2 (`ComposerModel`), 12.7, 14.3, Phase 3, 24.3, XR-M6. Die Nachrichten `pageMessage` des Host-Protokolls (Anhang A) braucht der Desktop damit nicht mehr |
