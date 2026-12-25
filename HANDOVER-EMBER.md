# Handover: Ember im Verfasser von JMail

Stand: 2026-12-22, wird nach jedem Schritt, Commit und Befund nachgeführt.

## 1. Auftrag

Embers Rich-Text-Editor ersetzt das `TextArea` im Verfasser des Desktops (ARCHITECTURE.md 11.9: „Desktop: ember in
JavaFX", entschieden am 2026-12-15). Freigabe des Eigentümers vom 2026-12-18: „genau nun Ember in JMail rein", dazu die
lokale Veröffentlichung von Ember (nur `target/` und das lokale Ivy, kein Quellcode).
Die erste Runde ging bis einschließlich E2. Auf ihre drei Fragen (nach `master` übernehmen, einstellbare Farben in Ember,
E4 als Nächstes) hat der Eigentümer am 2026-12-18 geantwortet: „zu allem ein ja =)". Reihenfolge der zweiten Runde:
Übernahme, Farben, E4, dann E3.

## 2. Wo was liegt

| Was | Wo |
| --- | --- |
| JMail | `C:\Users\Patrick\IdeaProjects\jmail`, `master`; der Branch `ember` (E0 bis E2) ist seit dem 2026-12-18 lokal übernommen |
| Ember | `C:\Users\Patrick\IdeaProjects\scala-ee\scala-ee-ui-ember`, `master` `69cc754`, damals Version `3.5.0-SNAPSHOT`, Quellen unverändert. Seit dem 2026-12-22 nimmt JMail das Release `3.5.0` von Maven Central; das lokale Ivy ist nicht mehr nötig |
| Embers Farben | Worktree `C:\Users\Patrick\IdeaProjects\scala-ee\scala-ee-ui-ember-fx-theme`, Branch `fx-theme-colors` `cb6853c` (von `69cc754`): nicht in Embers `master`, nicht gepusht |
| Ember in Ivy | `~/.ivy2/local/com.anjunar/scala-ee-ui-ember-*_3/3.5.0-SNAPSHOT`: 51 JVM-Module, am 2026-12-18 gegen 08:01 aus dem Branch `fx-theme-colors` veröffentlicht (`publishLocalJVM`); `ember-fx-handles` noch vom ersten Mal |
| Vorlage | `ember-fx-demo/src/main/scala-3/ember/editor/fxdemo/MailView.scala` in Ember (Verfasser mit Mail-Menüband) |
| Editor-Komponente | `ember-fx-document-control/.../FxDocumentEditor.scala` (`create`, `json`, `onChange`, `flushChanges`, `session`) |
| HTML | `HtmlExport.render(document, profile.html)` (`ember-html`), Einlesen: `DocumentHtmlImport` (`ember-document-formats`) |
| Fenster in JMail | `modules/ui-desktop/src/main/scala/com/anjunar/jmail/ui/desktop/ComposerWindow.scala` |
| View-Model | `modules/presentation/src/main/scala/com/anjunar/jmail/presentation/ComposerModel.scala` (`Draft`, `message`) |
| MIME | `modules/mime/.../MimeWriter.scala`: schreibt schon `multipart/alternative`, wenn `OutgoingMessage.html` gesetzt ist |
| Tests | `ComposeSpec` (`modules/presentation`), `DesignSpec` und `ComposerPreview` (`modules/ui-desktop`) |

Die Veröffentlichung kam nicht aus dieser Sitzung: Beim Start lief schon `sbt --server -batch publishLocalJVM
ember-fx-handles/publishLocal`. Ich habe sein Ende abgewartet, statt ein zweites sbt zu starten.

## 3. Plan

| Schritt | Inhalt | Stand |
| --- | --- | --- |
| E0 | Ember lokal veröffentlicht; Abhängigkeiten in `ui-desktop`; Testbeweis: Editor mit Mail-Menüband in einem einfachen JavaFX-Fenster, Text über die Session, HTML heraus | **fertig**: `EmberMountSpec` grün, dazu alle JVM-Suiten auf der neuen Familie |
| E1 | Verfasser mit Ember (deutsch, nur Fließansicht, Mail-Menüband), Entwurf hält Ember-JSON, „Nur Text" als Rückfall | **fertig**: `ComposerWindowSpec`, `MailTextSpec` grün, Bilder aus `ComposerPreview` angesehen |
| E2 | Beim Senden HTML und Text, `multipart/alternative`, zurückgelesen mit dem eigenen MIME-Leser | **fertig**: `ComposeSpec` (Versand über den Speicher-SMTP-Server), `MailHtmlSpec`, `ComposerWindowSpec` (vom Editor bis zu den Bytes) grün |
| Farben | `FxDocumentEditor.theme` in Ember; `MailEditor` nimmt die Farben der Marken (`Theme.colour`), `ComposerWindow` folgt dem Wechsel | **fertig**: 13 JavaFX-Suiten von Ember grün, TASTy-MiMa 0 Befunde gegen den Stand davor, Modulgrenzen in Ordnung; `ComposerWindowSpec`, Bilder angesehen |
| E3 | Antworten, Weiterleiten, Signatur, Entwürfe vom Server über `DocumentHtmlImport` | **fertig**: `ComposeSpec` (Entwurf eines anderen Programms, mehrfach speichern, senden), `MailTextSpec`, `MailHtmlSpec`, `ComposerWindowSpec`; Bilder aus `ComposerPreview` und `DemoTour` angesehen; danach alle 16 JVM-Projekte (160 Tests) und der Smoke-Test auf der JVM grün |
| E4 | Native Image (Smoke-Test, ohne Hunspell), ARCHITECTURE.md 11.9 und 14.6 | **fertig**: `appDesktop/installer` in 2:47 Minuten, Smoke-Test des Programms grün mit dem neuen Schritt „composer", MSI gebaut, nicht ausgeführt |

## 4. Reibungen und Entscheidungen

* **Familie 1.0.0-SNAPSHOT gegen Scala EE UI 1.1.0.** Ember verlangt `scala-ee-ui-javafx(-controls)` 1.1.0, das wiederum
  Property 1.1.0. Die ganze Familie gibt es als Release 1.1.0 auf Maven Central (Property, Reflection, CDI, JSON Mapper,
  ORM samt `orm-sqlite-jdbc`). Entscheidung: JMail geht als Ganzes auf 1.1.0 (`familyV`, `ormV`,
  `reflectionVersion`, beide sbt-Plugins), statt zwei Stände zu mischen; die `dependencyOverrides` für Reflection fallen
  weg. Geprüft: alle JVM-Suiten grün, `appDesktop/cdiValidate` ohne Fehler, die Native-Zeile von `spi` löst auf.
  Quellen mussten nicht geändert werden. `local-orm.sbt` (nicht committet) ist damit überflüssig, liegt aber noch da.
* **OpenJFX 25.0.5.1 gegen 26.0.2.** Embers `src/main` nutzt keine `com.sun.*`-Klassen von JavaFX. Entscheidung: JMail
  behält 26.0.2, die höhere Version gewinnt bei der Auflösung (`uiDesktop/evicted` meldet es als Warnung); der Test läuft
  damit.
* **Scala-EE-UI-Komponente in einfachem JavaFX.** `FxRuntime.mountRoot(component)` (Scala EE UI 1.1.0) hängt eine
  Komponente als Wurzel ohne eigenes Fenster ein; `component.node` kommt dann als gewöhnlicher Knoten in die Szene,
  `Runtime.unmount` räumt auf. Belegt durch `EmberMountSpec`.

* **Entwurf.** `Draft.formatted` sagt, ob die Formatierung gilt, `Draft.document` hält Embers JSON, `Draft.body` ist immer
  der Text (bei einem formatierten Entwurf die Textfassung des Dokuments). Vorgabe ist die Einstellung `compose.format`
  (`html` oder `plain`), die es schon gab.
* **`MailEditor` und `MailText`** (`ui-desktop`): `MailEditor` kapselt die Komponente (öffnen, Dokument, Text, schließen);
  jeder Editor hat sein eigenes `DocumentProfile`, weil dessen Nummern der Sitzung folgen. `MailText` macht aus dem
  Dokument lesbaren Text (Absätze, `> `, Listenzeichen, Linkadressen) und aus einem Text das Dokument, mit dem eine
  Antwort beginnt; hin und zurück ergibt denselben Text. Embers eigener Text (`ClipboardCodec.text`) lässt das alles weg.
* **„Nur Text" und zurück.** Der Wechsel zu „Nur Text" behält das Dokument; „Formatiert" holt die Formatierung zurück,
  solange der Text gleich blieb, sonst beginnt ein neues Dokument. Öffnet sich der Editor nicht, bleibt die Nachricht
  reiner Text, und das Fenster sagt warum.
* **Der Schalter steht in der Fußzeile**, nicht rechts in der Formatleiste (DESIGN.md 7.7): Das Menüband nimmt die ganze
  Breite. Es ersetzt die Attrappe der Formatleiste.
* **HTML der Mail** (`MailHtml`): Embers Ausgabe (`HtmlExport`, Stile an jedem Element) als eigene Seite. JMail ergänzt, was
  der Editor sonst über seine Stile zeigt: ein leerer Absatz bekommt ein `<br>`, Leerzeichen in Folge und Tabs bleiben
  stehen. `ComposerWindow.store()` setzt `Draft.document`, `Draft.html` und `Draft.body` immer zusammen.
* **Formatierung geht nie still verloren.** Hat ein formatiertes Dokument keine HTML-Form, sendet JMail nicht, sondern sagt
  es (`compose.noHtml`); „Nur Text" ist der Ausweg. Ein gespeicherter Entwurf trägt dann den Text.
* **Farben.** `FxDocumentEditorOptions` ist eine Case Class mit festen Parametern, ein neuer bräche Embers 3.x. Deshalb ist das
  Thema eine Eigenschaft des Editors (`theme`), die man vor dem Einhängen oder später setzt; Sitzung, Auswahl, Verlauf,
  Fokus und Scrollstand bleiben. Farben, die ein Dokument selbst nennt, zeigt Ember auf einem dunklen Blatt lesbar
  (`FxTheme.ink`, `FxTheme.fill`); Dokument und gesendetes HTML bleiben unverändert. Die Versionshinweise zu 3.5 sollten
  `theme` nennen: Ember schreibt sie erst zur Veröffentlichung.
* **Native Image.** Ember braucht nur sein Stilblatt als Ressource (`ember/editor/**/*.css` in `build.sbt`); keine Reflexion,
  keine Schriften, die Symbole sind Code. Der Schritt „composer" des Smoke-Tests (`ComposerTrial`) öffnet das
  Fenster kurz, schreibt, prüft die gezeichneten Farben in beiden Themen und sendet bis in den Postausgang. JavaFX darf
  dabei nicht mit dem letzten Fenster enden (`setImplicitExit(false)`), sonst meldet sich der Browser-Host nie.
* **Zitate.** `MailText.document` macht aus Zeilen mit `>` ein Zitat (`QuoteNode`), geschachtelt bei mehreren; zurück wird
  daraus wieder `> `, mit einer Leerzeile davor und danach. `Quoting` im View-Model bleibt reiner Text und gilt damit für
  „Nur Text" und formatierte Entwürfe gleich. Die Signatur steht wie bisher nach `-- ` über dem Zitat.
* **HTML zurücklesen** (`MailHtml.document`): JMails eigenes HTML kommt unverändert wieder heraus (Test). Als Verlust zählt
  nur, was man sähe: verworfene Elemente, abgelehnte Adressen, Grenzen; nicht `meta`, `style` oder Klassen. Dann steht
  `compose.partly` im Fenster, und der alte Entwurf bleibt auf dem Server, bis man speichert oder sendet.
* **Entwürfe vom Server.** `ReaderModel.draftSource` lädt Text, HTML und alle Dateien, bevor sich der Verfasser öffnet:
  Was danach gespeichert wird, ersetzt den alten Entwurf. `AccountSession.saveDraft` nennt den Eintrag des neuen Entwurfs.
  Damit ist auch ein alter Fehler weg: Jedes Speichern legte einen weiteren Entwurf an, und nach dem Senden blieb der
  gespeicherte liegen. Ohne UIDPLUS am Server besteht er weiter.
* **Probelauf** (`DemoTour`): Der IMAP-Server im Speicher läuft ohne IDLE, weil dessen Lesen die eine Sperre hielt, die
  sich alle Verbindungen des Probelaufs teilen; die erste Nachricht öffnete sich nie. Das betrifft nur den Probelauf.
* **Dateien ablegen** fängt das Fenster vor dem Editor ab (Ereignisfilter), sonst verschluckt Ember sie.
* **Signatur beim Absenderwechsel** (`ComposerModel.choose`, `Quoting.swapSignature`, `MailEditor.swapSignature`): Der Block
  „-- “ mit der alten Signatur wird ersetzt oder fällt weg; gab es keinen, kommt die neue über das Zitat („… schrieb:“) oder
  die weitergeleitete Nachricht, sonst ans Ende. Hat man die Signatur im Text geändert, bleibt sie stehen. Im formatierten
  Entwurf ist es ein Schritt im Dokument (ein Rückgängig). Belegt durch `ComposeSpec` und `ComposerWindowSpec`.
* **Entwürfe auf diesem Rechner** (12.6; `DraftKeeper`, `LocalDrafts`, Schemaschritt 5). `ComposerModel.watch` beginnt mit dem
  offenen Fenster und sichert höchstens alle zwei Sekunden, `leave` beim Schließen, `discard` beim Verwerfen; `restore`
  macht weiter. Alle Schreibvorgänge laufen in der Reihenfolge der Aufrufe, damit nichts Verworfenes zurückkommt.
  `WorkspaceModel.keptDrafts` öffnet beim Start, was liegen blieb. Nimmt der Server den Entwurf beim Schließen nicht, bleibt
  er lokal, und das Hauptfenster sagt es (`compose.keptHere`); vorher war er still weg.
* **Nach „Rückgängig"** gilt die Nachricht als ungesichert (`ComposerModel.unsaved`): Schließen fragt nach, und die Kopie
  auf diesem Rechner entsteht sofort.

## 5. Commits

| Hash | Inhalt |
| --- | --- |
| `610d17d` | Handover angelegt |
| `5bb1d6f` | E0: Familie 1.1.0, Ember in `ui-desktop`, `EmberMountSpec` |
| `2e34dab` | E1: Ember im Verfasser, „Nur Text", Tests |
| `3eefbd1` | E2: HTML und Text beim Senden, Befunde in XR-M6 |
| `779f72d` | Text des Verfassers in den Farben des Themas |
| `2722dee` | E4: Ember im Native Image, Schritt „composer" im Smoke-Test |
| E3 | Zitate, Entwürfe vom Server (Hash: `git log`) |
| Signatur | Signatur wechselt mit dem Absender (Hash: `git log`) |
| Lokale Entwürfe | Entwürfe bleiben auf diesem Rechner (Hash: `git log`) |
| Ember `cb6853c` | `FxDocumentEditor.theme`, dunkles Blatt, Tests, READMEs (Branch `fx-theme-colors`) |

## 6. Offene Punkte und Fragen an den Eigentümer

* Befund für XR-M6: Der Alias `publishLocalJVM` in Ember lässt `ember-fx-handles` aus. JMail braucht es heute nicht.
* Embers Branch `fx-theme-colors` gehört noch in Embers `master`. Bis dahin: Wer Ember aus `master` neu lokal veröffentlicht,
  überschreibt die Farben, und JMail übersetzt nicht mehr (`theme` fehlt).
* Befund für XR-M6: Bilder lassen sich nur über eine https-Adresse einfügen; Bilddateien in der Nachricht (`cid:`) gehen
  noch nicht. Es fehlt ein Weg für eigene Bytes in Ember; `multipart/related` schreibt JMails `MimeWriter` schon.
* Entwürfe gehen nur auf Knopfdruck auf den Server; das Ablegen von selbst, als Operation der Warteschlange (12.6), fehlt.
* Ein lokal gesicherter Entwurf, dessen Fenster zu ist, zeigt sich erst beim nächsten Start; eine Liste davon gibt es nicht.
* Einmal beobachtet am 2026-12-20: `StoreSpec` meldete im ersten Test „No suitable driver" für SQLite; drei Läufe danach
  waren grün. Ursache ungeklärt.
* MSI am 2026-12-20 gebaut (Smoke-Test grün), nicht ausgeführt. Meldet WiX 7 `WIX7015`, fehlt `~\.wix` mit der Zustimmung zur
  OSMF-EULA; annehmen muss sie der Eigentümer selbst (`wix eula accept wix7`). Wer den Ordner nach dem 2026-12-18 gelöscht
  hat, ist ungeklärt. Der Installer-Lauf leert `target\installer`, bevor er baut.
* `sbt testFull` über alle Projekte scheitert an zwei Stellen, die mit den Entwürfen nichts zu tun haben: `spikeFamilyJson`
  übersetzt nicht (`Numbers` fehlt), und `imapNative/Test` linkt nicht (`java.util.Locale` in `MemoryImapServer`).
* Ohne UIDPLUS sagt der Server nicht, welche Nachricht er angelegt hat: Wer einen Entwurf dort zweimal speichert, behält
  den ersten als Doppel.
* Ungeklärt: sbt schreibt am Ende von `appDesktop/cdiValidate` „15 errors" in seine Zusammenfassung, bei Exit-Code 0, ohne
  eine Fehlerzeile und mit `errors=0` in der Prüfung selbst.
* `IdeaProjects\HANDOVER.md` und `RELEASE-1.0.md` (Hausregeln) gibt es weder dort noch unter `scala-ee\`; gearbeitet wird
  nach den Regeln in Abschnitt 9.

## 7. Nächster Schritt für eine neue Sitzung

Lesen: diese Datei, ARCHITECTURE.md 11.9, `ComposerWindow.scala`, `ComposerModel.scala`, in Ember `MailView.scala`.

```powershell
git -C C:\Users\Patrick\IdeaProjects\jmail status -sb
```

```powershell
git -C C:\Users\Patrick\IdeaProjects\jmail log --oneline 0bd4876..master
```

Läuft schon ein sbt? Nur weitermachen, wenn kein Lauf aktiv ist:

```powershell
Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Select-Object ProcessId, CreationDate, CommandLine
```

E0 noch einmal prüfen:

```powershell
sbt --server "uiDesktop/Test/testOnly com.anjunar.jmail.ui.desktop.EmberMountSpec"
```

Den Verfasser ansehen (vier Bilder in `target\preview`, hell und dunkel, formatiert und nur Text):

```powershell
sbt --server "uiDesktop/Test/runMain com.anjunar.jmail.ui.desktop.ComposerPreview target/preview"
```

Den Lesebereich und einen Entwurf im Verfasser ansehen (Bilder in `target\demo`):

```powershell
sbt --server "appDesktop/Test/runMain com.anjunar.jmail.app.DemoMain --tour"
```

E0 bis E4 und das lokale Sichern der Entwürfe sind fertig. Offen: das unveränderte Original unter der Antwort (11.9), das
Ablegen der Entwürfe auf dem Server von selbst (12.6), eigene Bilder im Text (XR-M6 (b)).

## 8. Weitere Fehler

* **„Absender vertrauen" wirkte nicht** (vom Eigentümer gemeldet am 2026-12-18, behoben). Der Knopf trug den Absender in
  `trustedSenders` ein, aber `ReaderModel.allowedFor` sah dort nur unter `remoteContent = "trusted"` nach. Vorgabe ist
  `"blocked"`, und eine Einstellung zum Umschalten gibt es im Fenster nicht. Test und Probelauf hatten `"trusted"` gesetzt
  und den Fehler so verdeckt; beide laufen jetzt mit der Vorgabe. Seitdem gilt: gesperrt heißt „außer bei Absendern, denen
  man vertraut". Schon eingetragene Absender gelten damit ohne neuen Klick.
* Nicht geändert: Nach der Freigabe lädt JMail nur Bilder über `https` (11.8). Bilder über `http` bleiben leer, und die
  Leiste verschwindet trotzdem.
* **Vertraute Adressen verwalten** (2026-12-20, vom Eigentümer gewünscht). Menü „Datei“, „Vertraute Adressen …“:
  `TrustedSendersModel` und `TrustedSendersDialog`. Jede Änderung an `trustedSenders` wird jetzt gleich gesichert; vorher stand ein
  Klick auf „Absender vertrauen“ erst nach der nächsten anderen Änderung oder beim Beenden in `config.json`. Groß- und
  Kleinschreibung zählt nicht mehr. Vertrauen betrifft nur externe Inhalte, keine Warnung vor gefälschten Absendern. Tests:
  `TrustedSendersSpec`, `TrustedSendersDialogSpec`, `PresentationSpec`; Bild 19 aus `DemoTour`.
* **Abrufen von Hand** (vom Eigentümer vermisst am 2026-12-20). F5 und der Knopf oben glichen nur den offenen Ordner ab. Und
  solange ein Ordner noch ältere Post nachlud, fragte kein Abgleich nach neuer, auch der nach einem `IDLE`-Hinweis nicht: Das
  IMAP-Backend arbeitete mit dem Stand vom Öffnen des Ordners weiter. Jetzt beginnt `MailBackend.newRound` eine neue Runde,
  neue Post zuerst. „Abrufen" (`FetchModel`, `AccountSession.fetch`; F5) holt die Eingänge aller Konten und den offenen Ordner;
  die Statuszeile nennt Uhrzeit und gescheiterte Konten. Tests: `FetchSpec`, `ImapBackendSpec`.
* **Konten verwalten** (2026-12-20, vom Eigentümer gewünscht). `AccountsModel` (ansehen, ändern, entfernen), `AccountsDialog`
  und `AccountEditor`; dazu ein Kontextmenü an der Kontozeile. Entfernen löscht Konto, Passwort und lokale Post
  (`MailIndex.dropAccount`), der Server bleibt unberührt; eigene Entwürfe bleiben. Die Kennung steht in `removedAccounts`, bis der
  nächste Start nachgeräumt hat, und wird so lange nicht neu vergeben. Anderer Server oder Benutzer heißt anderes Postfach:
  Die lokale Post geht, bevor sich das Konto neu verbindet (`movedAccounts`), sonst meinten gleiche UIDs fremde Nachrichten.
  Nach einem Wechsel der Sitzung wird der offene Ordner neu geöffnet; vorher gingen Befehle darin ins Leere.
  Ein Konto, dessen Server kein STARTTLS kann, zeigt jetzt den Fehler statt „verbunden“. Offen: weitere Identitäten eines
  Kontos lassen sich nur in `config.json` ändern; Reihenfolge der Konten.
* **Lange Unterhaltungen** (vom Eigentümer gemeldet am 2026-12-20). Die Liste über der Nachricht zeigte jede Nachricht und ließ dem
  Text nur einen Streifen. `ThreadList` klappt ab fünf Nachrichten ein (DESIGN.md 7.6). Tests: `ThreadListSpec`; Bilder 17 und 18
  aus `DemoTour`.
* **Gefälschte Absender und Quelltext** (2026-12-20, vom Eigentümer gewünscht). `SenderCheck` (`mime`) liest `Authentication-Results` des
  eigenen Servers und vergleicht Name, Domäne und Antwortadresse; `InspectModel` lädt dafür beim Öffnen die Kopfzeilen, `SenderBar` zeigt
  das Ergebnis. Gesendetes und Entwürfe prüft es nicht. `SourceWindow` zeigt den Quelltext (`Strg+Umschalt+U`) und speichert ihn als
  `.eml`. Tests: `SenderCheckSpec`, `InspectSpec`, `SenderBarSpec`; Bilder 21 und 22 aus `DemoTour`. Grenzen: Ohne Netz gibt es nur
  die Zeichen aus dem Umschlag und keinen Quelltext, denn beides wird nicht auf dem Rechner behalten. Setzt der Server keine
  `Authentication-Results`, fehlt das stärkste Zeichen. Die Liste zeigt keine Warnung. Besitzer von Domänen erkennt JMail ohne die
  Public Suffix List, also nur ungefähr.
* **Benachrichtigung bei neuer Post** (vom Eigentümer vermisst am 2026-12-20). Port `Notifier` (`spi`), `WindowsNotifier`
  (`platform-desktop`, `Shell_NotifyIconW` über FFM mit verstecktem Fenster auf eigenem Thread), `NewMailModel`
  (`presentation`); Regeln in ARCHITECTURE.md 10.7. Abschalten: Menü „Ansicht“, „Bei neuer E-Mail benachrichtigen“. Neue
  Windows-Aufrufe brauchen ihren Eintrag in `reachability-metadata.json`, der Rückruf unter `upcalls`. Tests: `NewMailSpec`,
  `TextsSpec`, `DesktopPortsSpec`, Schritt „notifications“ im Rauchtest; von Hand: `DemoMain --arrive` bekommt zehn Sekunden nach
  dem Start eine Nachricht. Grenzen: nur solange JMail läuft, keine Aktionen.
* **Zahl am Symbol der Taskleiste** (2026-12-22, vom Eigentümer gewünscht). `UnreadModel` (`presentation`) zählt das Ungelesene der Eingänge aller Konten im
  lokalen Speicher (`MailIndex.unread`), `UnreadBadge` zeichnet die Zahl, `TaskbarButton` (`ui-desktop`) setzt sie über COM; Regeln in
  ARCHITECTURE.md 10.7. Tests: `NewMailSpec`, `UnreadBadgeSpec`, Schritt „unread number“ im Rauchtest; von Hand: `DemoMain --arrive`. Grenzen: Ältere,
  noch nicht abgeglichene Post zählt nicht mit; nach einem Neustart des Explorers kommt die Zahl erst mit dem nächsten Wechsel ins Fenster.
* **Sprache einstellen** (2026-12-20, vom Eigentümer gewünscht: wie JCommander, mit dem i18n-Makro). Die Oberfläche war fest deutsch, `general.locale`
  las niemand. Jetzt 16 Sprachen und das Menü „Ansicht“, „Sprache“ (ARCHITECTURE.md 12.9). Ein neuer Text ist ein `i18n"…"` auf Englisch und
  braucht seinen Eintrag in jeder Datei unter `ui/desktop/i18n`; eine neue Sprache kommt in `Languages.all`, `QuoteWords.all` und
  `nativeImageLocales`. Tests: `LanguagesSpec`, `ComposeSpec`, Schritt „languages“ im Rauchtest; Bilder 23 aus `DemoTour`. Grenzen: Offene Verfassen-
  und Quelltextfenster behalten ihre Sprache; die Standardmenüs von JavaFX (Rechtsklick in Textfeldern) folgen dem System; Fehlerarten in
  Klammern („Timeout“) sind nicht übersetzt. Die Übersetzungen hat kein Muttersprachler gelesen.
* `AccountsSpec` („another server and password …“) fiel am 2026-12-20 einmal durch und lief danach in jeder Wiederholung. Vermutlich ein
  Wettlauf mit dem Thread, der auf `IDLE` wartet; nicht untersucht.

## 9. Hausregeln

* Nie pushen, taggen, signieren oder hochladen; lokale Commits sind in Ordnung, auf Englisch, mit der
  `Co-Authored-By`-Zeile der bisherigen Commits.
* Geschwister-Repos (auch Ember) nur auf das Wort des Eigentümers ändern; Befunde kommen als XR-Punkte in ARCHITECTURE.md
  (XR-M6 ist der von Ember).
* Immer nur ein sbt-Lauf auf dem Rechner, mit `sbt --server`.
* Das MSI installiert der Eigentümer selbst.
* `C:\Users\Patrick\IdeaProjects\Mail.txt` nicht öffnen, nutzen oder zitieren.

## 10. Drei Systeme und eigene Titelleisten (2026-12-22)

Auftrag des Eigentümers: JMail „genauso fertig machen wie JCommander", für Windows, Linux und macOS mit Paketierung, und
die Titelleisten des Systems durch eigene ersetzen. Branch `claude/project-thread-pknyiy`, Worktree `.worktrees/desktop`.

* **Titelleisten:** `WindowFrame` (DESIGN.md 7.2). `WindowFrame.enable()` muss vor dem Start von JavaFX laufen, weil
  `HeaderBar` in JavaFX 26 noch eine Vorschau ist.
* **Systeme:** Backends in `platform-desktop` (ARCHITECTURE.md 13.1), Host für Linux (11.5, 14.3), Textansicht ohne Browser.
* **Paketierung:** ARCHITECTURE.md 14.5, README „Building".
* **Gelaufen** ist auf GitHub (`installers.yml`): MSI, DEB, RPM, tar.gz und DMG, jeweils mit dem Rauchtest des fertigen Programms;
  das DEB dazu installiert auf Ubuntu, mit Chromium in der Sandbox. Mit einem Fenster vor Augen hat JMail unter Linux und
  macOS noch niemand bedient.
* **GraalVM:** Windows braucht 25.3; 25.0 übersetzt Aufrufe nach C nicht, deren Handles beim Bau des Images entstehen. Unter
  Linux und macOS entstehen sie erst zur Laufzeit (`downcallsAtBuildTime` in `build.sbt`).
* **macOS:** JavaFX startet im Image nur über `Application.launch` auf dem ersten Thread, nicht über `Platform.startup`.
* **Offen:** HTML-Mail unter macOS (Off-Screen-Weg), Klick auf eine Benachrichtigung und Zahl im Dock unter macOS, WinGet,
  Scoop und Homebrew (in JCommander `packages.yml`) nach dem ersten Release.

## 11. Kontextmenü der Nachrichten (2026-12-25)

Auftrag des Eigentümers: „Context Menüs für die Emails". Branch `claude/project-thread-oq7jkm`, lokal; Verhalten in DESIGN.md 7.4.

* `MessageMenu` (Einträge), `MessageCommands` (Befehle auf eine Nachricht, auch außerhalb der Liste), `ReaderModel.whenLoaded` (antworten, sobald der Text da ist).
* Im Mailtext meldet der Host `contextMenu` und `mousePressed`; dafür `host.cc` neu bauen, sonst zeigt Chromium sein eigenes Menü.
* Prüfen: `DemoMain --menus`. „Kopieren" im Mailtext ist nicht bis zur Zwischenablage geprüft, um die des Eigentümers nicht zu überschreiben.
