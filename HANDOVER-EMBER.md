# Handover: Ember im Verfasser von JMail

Stand: 2026-12-18, wird nach jedem Schritt, Commit und Befund nachgeführt.

## 1. Auftrag

Embers Rich-Text-Editor ersetzt das `TextArea` im Verfasser des Desktops (ARCHITECTURE.md 11.9: „Desktop: ember in
JavaFX", entschieden am 2026-12-15). Freigabe des Eigentümers vom 2026-12-18: „genau nun Ember in JMail rein", dazu die
lokale Veröffentlichung von Ember (nur `target/` und das lokale Ivy, kein Quellcode).
Diese Runde geht bis einschließlich E2; E3 und E4 kommen später.

## 2. Wo was liegt

| Was | Wo |
| --- | --- |
| JMail | `C:\Users\Patrick\IdeaProjects\jmail`, Branch `ember`, abgezweigt von `master` `0bd4876` |
| Ember | `C:\Users\Patrick\IdeaProjects\scala-ee\scala-ee-ui-ember`, `master` `69cc754`, Version `3.5.0-SNAPSHOT`, Quellen unverändert |
| Ember in Ivy | `~/.ivy2/local/com.anjunar/scala-ee-ui-ember-*_3/3.5.0-SNAPSHOT`: 52 JVM-Module, veröffentlicht am 2026-12-18 um 07:28 bis 07:30 |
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
| E1 | Verfasser mit Ember (deutsch, nur Fließansicht, Mail-Menüband), Entwurf hält Ember-JSON, „Nur Text" als Rückfall | **in Arbeit** |
| E2 | Beim Senden HTML und Text, `multipart/alternative`, zurückgelesen mit dem eigenen MIME-Leser | offen |
| E3 | Antworten, Weiterleiten, Signatur, Entwürfe vom Server über `DocumentHtmlImport` | später |
| E4 | Native Image (Smoke-Test, ohne Hunspell), ARCHITECTURE.md 11.9, XR-M6 und Phase 3 nachführen | später |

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

## 5. Commits auf `ember`

| Hash | Inhalt |
| --- | --- |
| `610d17d` | Handover angelegt |
| E0 | Familie 1.1.0, Ember in `ui-desktop`, `EmberMountSpec` (Hash: `git log --oneline master..ember`) |

## 6. Offene Punkte und Fragen an den Eigentümer

* Befund für XR-M6: Der Alias `publishLocalJVM` in Ember lässt `ember-fx-handles` aus. JMail braucht es heute nicht.
* `IdeaProjects\HANDOVER.md` und `RELEASE-1.0.md` (Hausregeln) gibt es weder dort noch unter `scala-ee\`; gearbeitet wird
  nach den Regeln in Abschnitt 8.

## 7. Nächster Schritt für eine neue Sitzung

Lesen: diese Datei, ARCHITECTURE.md 11.9, `ComposerWindow.scala`, `ComposerModel.scala`, in Ember `MailView.scala`.

```powershell
git -C C:\Users\Patrick\IdeaProjects\jmail status -sb
```

```powershell
git -C C:\Users\Patrick\IdeaProjects\jmail log --oneline master..ember
```

Liegt Ember im lokalen Ivy? Die Ausgabe muss `True` sein:

```powershell
Test-Path "$env:USERPROFILE\.ivy2\local\com.anjunar\scala-ee-ui-ember-fx-ribbon_3\3.5.0-SNAPSHOT\jars\scala-ee-ui-ember-fx-ribbon_3.jar"
```

Läuft schon ein sbt? Nur weitermachen, wenn kein Lauf aktiv ist:

```powershell
Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Select-Object ProcessId, CreationDate, CommandLine
```

E0 noch einmal prüfen:

```powershell
sbt --server "uiDesktop/Test/testOnly com.anjunar.jmail.ui.desktop.EmberMountSpec"
```

Weiter bei E1: `MailEditor` und `MailText` in `ui-desktop`, dann `ComposerWindow` und `Draft`.

## 8. Hausregeln

* Nie pushen, taggen, signieren oder hochladen; lokale Commits sind in Ordnung, auf Englisch, mit der
  `Co-Authored-By`-Zeile der bisherigen Commits.
* Geschwister-Repos (auch Ember) nur auf das Wort des Eigentümers ändern; Befunde kommen als XR-Punkte in ARCHITECTURE.md
  (XR-M6 ist der von Ember).
* Immer nur ein sbt-Lauf auf dem Rechner, mit `sbt --server`.
* Das MSI installiert der Eigentümer selbst.
* `C:\Users\Patrick\IdeaProjects\Mail.txt` nicht öffnen, nutzen oder zitieren.
