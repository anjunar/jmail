# Design: `JMail`

Die Oberfläche von JMail für den Desktop, für Android und für iOS, in einem hellen und einem dunklen Thema. Dieses Dokument beschreibt, wie JMail aussieht und sich anfühlt; wie es gebaut ist, steht in [`ARCHITECTURE.md`](ARCHITECTURE.md).

| | |
| --- | --- |
| **Stand** | Entwurf 0.1 vom 2026-12-08. Alles hier ist Vorschlag **[P]**, bis der Eigentümer entscheidet; die Fragen stehen in Abschnitt 14. |
| **Auftrag** | Zwei Nachrichten des Eigentümers vom 2026-12-08: „Dann einmal mit Fable Max das Design machen bitte“ und „Light und Dark design bitte“. |
| **Grundlage** | `ARCHITECTURE.md` 0.5, vor allem die Abschnitte 4, 11, 12 und 17; das Fenster der Phase 1 (`modules/ui-desktop`, `modules/presentation`); als Vorbild der Familie die Themen von JCommander (`commander.css`, `commander-light.css`) und die Bausteine von Scala EE UI (`WindowHeader`, `PopoverWindow`, `Segmented`). |
| **Entwurf** | Die Design-Leinwand „JMail Design“ mit 31 Tafeln: <https://claude.ai/artifact/3btXwpZ71zTdu8DNZ3u1Em>. Dieselben Tafeln liegen als HTML und als Bild unter [`docs/design/preview`](docs/design/preview). |
| **Sprache** | Deutsch, wie das Architekturdokument. |

## Lesehinweis

Die Marken sind die des Architekturdokuments: **[R]** Anforderung, **[D]** entschieden, **[P]** Vorschlag, **[A]** Annahme, **(doc)** gelesen, **(k)** allgemeines Wissen ohne Beleg. Kennungen dieses Dokuments tragen ein D: Q-D (Fragen an den Eigentümer), XR-D (was das Design von Kern, Host oder Familie braucht). Verweise wie „12.7“ meinen Abschnitte von `ARCHITECTURE.md`, Verweise wie „Abschnitt 7“ dieses Dokument.

Die Bilder zeigen die Entwürfe in der Schrift des Rechners, auf dem sie erzeugt wurden: Segoe UI für den Desktop, Roboto für Android. Für iOS steht dort Inter, weil es SF Pro unter Windows nicht gibt.

## Inhalt

| Teil | Abschnitte |
| --- | --- |
| **Überblick** | 1 Kurzfassung · 2 Leitlinien |
| **Grundlagen** | 3 Farben · 4 Schrift · 5 Maße und Form · 6 Symbole |
| **Plattformen** | 7 Desktop · 8 Die Hülle für Post · 9 Android · 10 iOS |
| **Querschnitt** | 11 Sprache · 12 Bedienungshilfen |
| **Weg** | 13 Umsetzung · 14 Fragen an den Eigentümer |
| **Anhänge** | A Tafeln · B Dateien |

---

## 1. Kurzfassung

Das Design in zehn Sätzen:

1. **Eine Sprache, zwei Themen.** Hell heißt *Papier*, dunkel heißt *Graphit*. Beide haben dieselben Farbmarken mit denselben Namen; ein Thema wechselt Werte, keine Regeln (Abschnitt 3).
2. **JMail ist ein Geschwister von JCommander.** Die Grautöne, die Karten auf dem Fenstergrund, die Kopfleiste anstelle der Titelleiste, die Tastenkappen und der Strich an der gewählten Zeile kommen von dort. Der Akzent ist *Tintenblau* statt Messing, weil Messing in einem Mail-Client mit den gelben Warnleisten verschwimmt (Q-D1).
3. **Das Fenster hat drei Bereiche und zwei Leisten.** Der Ordnerbaum liegt auf dem Fenstergrund; Nachrichtenliste und rechter Bereich sind Karten. Der rechte Bereich trägt Tabs für Lesen, Entwürfe und Webseiten, so wie 12.7 es vorsieht (Abschnitt 7).
4. **Gewählt sieht überall gleich aus:** eine Tönung in Tinte und ein Strich von 2 px am linken Rand. Der Bereich mit dem Tastaturfokus trägt einen Rahmen in Tinte.
5. **Was JMail sagt, sieht anders aus als das, was eine Nachricht sagt.** Kopf, Anhänge und Hinweise stehen auf der Kartenfläche; die Nachricht selbst liegt als *Papier* auf einem *Tisch*, mit Rand ringsum. Eine Mail kann JMails Oberfläche so nicht nachbauen (17.2, T1).
6. **Sicherheit zeigt sich in Worten und Symbolen, nie nur in Farbe.** Gelb heißt Hinweis, Rot heißt Gefahr; die sichere Antwort ist die Hauptaktion eines Dialogs.
7. **Im dunklen Thema bleibt HTML-Post Papier**, leicht gedimmt; Textnachrichten folgen dem Thema, weil JMail sie selbst setzt (Abschnitt 8).
8. **Nichts liegt über einem Web-Bereich.** Menüs, Popover und Dialoge sind eigene Fenster, Hinweise erscheinen über Ordnerbaum und Liste, und unter einem Dialog steht ein Standbild (11.5).
9. **Die Tastatur ist der erste Weg.** Wo eine Schaltfläche eine Taste hat, zeigt sie sie; eine Befehlspalette findet jeden Befehl.
10. **Android und iOS sprechen ihr eigenes Idiom**, Material 3 und UIKit, mit JMails Farben, Symbolen und Wörtern. Geteilt ist die Bedeutung, nicht das Pixel (12.8).

**Was der Eigentümer entscheiden sollte** (Abschnitt 14): die Akzentfarbe (Q-D1), die Schrift am Desktop (Q-D2), die Menüleiste in der Kopfleiste (Q-D3), die Vorgabe für HTML-Post im dunklen Thema (Q-D4) und die Ein-Tasten-Kürzel (Q-D6). Keine der Fragen hält die Umsetzung auf: Alle Entscheidungen sind Werte in den Farbmarken oder Daten.

| Hell: Papier | Dunkel: Graphit |
| --- | --- |
| ![Hauptfenster, Lesen, hell](docs/design/preview/Main.png) | ![Hauptfenster, Lesen, dunkel](docs/design/preview/Lesen-dunkel.png) |

---

## 2. Leitlinien

Sie folgen aus den Leitprinzipien der Architektur (dort Abschnitt 2) und entscheiden im Zweifel.

1. **Inhalt zuerst.** Flächen sind ruhig und grau; Farbe trägt Bedeutung: Tinte für das, was gewählt, ungelesen oder Hauptaktion ist, Gelb und Rot für Hinweise. Schmuck gibt es nicht.
2. **Eine Bedeutung, ein Aussehen.** Gewählt, ungelesen, markiert, gesperrt und im Fokus sehen in Baum, Liste, Tabs und auf dem Telefon gleich aus.
3. **JMails Oberfläche ist nicht nachzuahmen.** Die Nachricht zeichnet nur auf ihrem Papier. Alles, was über Vertrauen entscheidet (Absender, Anhänge, Leisten, Linkziel), steht außerhalb davon und in JMails eigener Gestalt.
4. **Zustand statt Dialog.** Fehler erscheinen am Ort des Geschehens (10.5): als Leiste über der Nachricht, als Zeile im Popover der Konten, in der Statuszeile. Ein Dialog kommt nur, wenn JMail eine Antwort braucht.
5. **Die sichere Antwort ist die nächste.** In Warnungen ist „Nicht öffnen“ die Hauptaktion und steht rechts; die riskante Antwort ist eine stille Schaltfläche links.
6. **Tastatur zuerst, Maus gleichwertig.** Jeder Befehl ist über Taste, Menü und Befehlspalette erreichbar (Prinzip 9). Der Fokus ist immer sichtbar.
7. **Nativ je Plattform.** Der Desktop folgt den Gepflogenheiten von Windows und von JCommander, Android Material 3, iOS UIKit. Was das System mitbringt (Schrift, Dialoge zum Speichern, Benachrichtigungen, Teilen), baut JMail nicht nach (Prinzip 11).
8. **Ehrlich über Zustände.** Ohne Netz, verspätete Post auf dem Telefon, ein Tab ohne Phishing-Schutz: JMail sagt es in einem Satz, ohne Alarm.

---

## 3. Farben

### 3.1 Farbmarken

Die Namen folgen JCommander (`-jc-canvas`, `-jc-panel` …) und heißen hier `-jm-…`. Die Grautöne sind dieselbe Familie; `muted` ist im hellen Thema etwas dunkler als dort, damit es auch auf dem Fenstergrund 4,5 : 1 erreicht. Die Quelle ist [`docs/design/generator/tokens.mjs`](docs/design/generator/tokens.mjs); daraus entstehen [`tokens.json`](docs/design/tokens.json) und die beiden Blätter für JavaFX unter [`docs/design/javafx`](docs/design/javafx).

| Marke | Hell | Dunkel | Rolle |
| --- | --- | --- | --- |
| `-jm-canvas` | `#eef0f4` | `#101114` | Fenstergrund: Kopfleiste, Ordnerbaum, Statuszeile |
| `-jm-panel` | `#ffffff` | `#181a20` | Karten: Liste, Lesebereich, Dialoge, Popover |
| `-jm-well` | `#f6f7fa` | `#131519` | Vertieft: Eingabefelder, Tisch unter dem Papier |
| `-jm-raised` | `#e8ebf1` | `#24272e` | Erhaben: Schaltflächen, Marken, Avatare |
| `-jm-strip` | `#f2f4f8` | `#1b1d22` | Leisten: Tabs, Gruppenzeilen, Formatleiste |
| `-jm-hover` | `#f1f3f8` | `#20232a` | Zeile oder stille Schaltfläche unter dem Mauszeiger |
| `-jm-pressed` | `#dde1e9` | `#2d3038` | Schaltfläche unter dem Mauszeiger oder gedrückt |
| `-jm-select` | `#eaedfa` | `#2c3243` | Gewählte Zeile, gewähltes Segment, Hinweisleiste |
| `-jm-select-edge` | `#c1caf0` | `#434f73` | Rahmen des Bereichs mit dem Fokus |
| `-jm-nav-sel` | `#ffffff` | `#24272e` | Gewählter Ordner im Ordnerbaum |
| `-jm-nav-sel-edge` | `#cfd4df` | `#34373f` | Rahmen des gewählten Ordners |
| `-jm-edge` | `#cfd4df` | `#34373f` | Rahmen von Karten, Feldern, Schaltflächen |
| `-jm-line` | `#e5e7ed` | `#272a31` | Haarlinien zwischen Zeilen und Abschnitten |
| `-jm-text` | `#1b1e26` | `#f0eee9` | Haupttext |
| `-jm-subtle` | `#454b58` | `#babcc4` | Zweitrangiger Text, Symbole in Werkzeugzeilen |
| `-jm-muted` | `#5f6676` | `#9c9fa9` | Vorschau, Datum, Rubriken, Symbole im Ordnerbaum |
| `-jm-accent` | `#304ccc` | `#93aef8` | Tinte als Fläche: Hauptaktion, Ungelesen-Punkt, Tab-Strich, Strich der gewählten Zeile |
| `-jm-accent-hover` | `#2841b9` | `#a2bcff` | Hauptaktion unter dem Mauszeiger |
| `-jm-accent-text` | `#2841b9` | `#a2bcff` | Tinte als Schrift und Symbol: Zähler, Links, gewähltes Segment |
| `-jm-on-accent` | `#ffffff` | `#101114` | Schrift und Symbol auf Tinte |
| `-jm-focus` | `#304ccc` | `#93aef8` | Fokusring |
| `-jm-warn` | `#7a5200` | `#e9c77d` | Hinweis: Schrift |
| `-jm-warn-icon` | `#96610c` | `#e2b565` | Hinweis: Symbol |
| `-jm-warn-soft` | `#fff4d6` | `#2c2515` | Hinweis: Fläche |
| `-jm-warn-edge` | `#ecd596` | `#5a4a22` | Hinweis: Rahmen |
| `-jm-danger` | `#a5361f` | `#f2a391` | Gefahr: Schrift und Symbol |
| `-jm-danger-soft` | `#fdebe7` | `#33201c` | Gefahr: Fläche |
| `-jm-danger-edge` | `#f0c0b5` | `#6b3a30` | Gefahr: Rahmen |
| `-jm-danger-fill` | `#b3402a` | `#f2a391` | Gefahr: Schaltfläche |
| `-jm-on-danger` | `#ffffff` | `#1d0f0b` | Schrift auf der Gefahr-Schaltfläche |
| `-jm-ok` | `#086b55` | `#9fdbcd` | In Ordnung: Schrift und Symbol |
| `-jm-ok-soft` | `#e3f3ee` | `#17302a` | In Ordnung: Fläche |
| `-jm-ok-edge` | `#b5dccf` | `#2f5a4e` | In Ordnung: Rahmen |
| `-jm-flag` | `#b7791f` | `#e0bb84` | Fahne einer markierten Nachricht |
| `-jm-paper` | `#ffffff` | `#f0f0f0` | Papier: Grund der HTML-Post und der Zitate |
| `-jm-paper-text` | `#1f1f1f` | `#1f1f1f` | Papier: Grundschrift |
| `-jm-paper-muted` | `#5c5c5c` | `#5c5c5c` | Papier: zweitrangiger Text |
| `-jm-paper-line` | `#e2e2e2` | `#d9d9d9` | Papier: Linien |
| `-jm-paper-link` | `#1a4fb4` | `#1a4fb4` | Papier: Links |
| `-jm-thumb` | `#c3c8d2` | `#444852` | Griff der Rollleiste |
| `-jm-account-1` … `6` | `#008a84` `#8560ac` `#9d6800` `#ae5364` `#36884d` `#007eb0` | `#59c5bf` `#c0a1e4` `#d6a866` `#e996a2` `#82c38f` `#6dbbe8` | Kontomarken |

Schatten gibt es nur unter Fenstern, die über anderen liegen (Dialog, Popover, Menü, Hinweis): `rgba(27,30,38,0.18)` hell, `rgba(0,0,0,0.42)` dunkel, wie bei JCommander. Karten haben einen Rahmen und keinen Schatten.

![Farben](docs/design/preview/Farben.png)

### 3.2 Kontraste

Gerechnet nach WCAG 2 mit [`color.mjs`](docs/design/generator/color.mjs). Jede Schrift liegt über 4,5 : 1, die meisten deutlich.

| Schrift auf Grund | Hell | Dunkel |
| --- | --- | --- |
| `text` auf `panel` | 16,7 : 1 | 15,0 : 1 |
| `text` auf `canvas` | 14,6 : 1 | 16,3 : 1 |
| `subtle` auf `panel` | 8,7 : 1 | 9,2 : 1 |
| `subtle` auf `canvas` | 7,7 : 1 | 10,0 : 1 |
| `muted` auf `panel` | 5,8 : 1 | 6,6 : 1 |
| `muted` auf `canvas` | 5,0 : 1 | 7,1 : 1 |
| `muted` auf `raised` | 4,8 : 1 | 5,7 : 1 |
| `muted` auf `select` | 4,9 : 1 | 4,8 : 1 |
| `muted` auf `strip` | 5,2 : 1 | 6,4 : 1 |
| `accent-text` auf `panel` | 8,2 : 1 | 9,3 : 1 |
| `accent-text` auf `canvas` | 7,2 : 1 | 10,0 : 1 |
| `accent-text` auf `select` | 7,1 : 1 | 6,8 : 1 |
| `on-accent` auf `accent` | 6,9 : 1 | 8,7 : 1 |
| `text` auf `select` | 14,3 : 1 | 11,0 : 1 |
| `warn` auf `warn-soft` | 6,3 : 1 | 9,4 : 1 |
| `warn-icon` auf `warn-soft` | 4,8 : 1 | 8,0 : 1 |
| `danger` auf `danger-soft` | 5,8 : 1 | 7,6 : 1 |
| `danger` auf `panel` | 6,7 : 1 | 8,6 : 1 |
| `on-danger` auf `danger-fill` | 5,7 : 1 | 9,3 : 1 |
| `ok` auf `ok-soft` | 5,6 : 1 | 9,0 : 1 |
| `ok` auf `panel` | 6,5 : 1 | 11,2 : 1 |
| `paper-text` auf `paper` | 16,5 : 1 | 14,5 : 1 |
| `paper-muted` auf `paper` | 6,7 : 1 | 5,9 : 1 |
| `paper-link` auf `paper` | 7,4 : 1 | 6,5 : 1 |

Fahne und Kontomarken sind Zeichen, keine Schrift; für sie gilt 3 : 1. Die Fahne erreicht auf `panel` 3,6 : 1 (hell) und 9,6 : 1 (dunkel), die Kontomarken 4,2 bis 5,0 : 1 (hell) und 7,7 bis 8,4 : 1 (dunkel).

### 3.3 Regeln

* **Tinte ist sparsam.** Als Fläche steht sie für die eine Hauptaktion eines Bereichs („Neue Nachricht“, „Senden“, „Verbindung prüfen“), für den Ungelesen-Punkt, den Strich der gewählten Zeile und den Strich unter dem offenen Tab. Als Schrift steht sie für Zähler mit Ungelesenem, für das Datum ungelesener Nachrichten, für Links und für das gewählte Segment.
* **Ungelesen** ist dreifach gesagt: Punkt in Tinte, Absender und Betreff halbfett, Datum in Tinte. So trägt es auch ohne Farbe.
* **Gelb, Rot, Grün sind Signale** und kommen nie als Schmuck vor. Jedes Signal hat Fläche, Rahmen, Schrift und ein Symbol: Schild für gesperrte Inhalte, Dreieck für Gefahr, Haken für „in Ordnung“.
* **Kontomarken** sind Punkte in sechs Farben gleicher Helligkeit. Sie stehen am Konto im Ordnerbaum, an der Nachricht im gemeinsamen Eingang und in der Suche, an der Absenderidentität im Verfasser. In der Liste eines einzelnen Kontos entfallen sie. Die erste Marke ist Petrol, nicht Tintenblau, damit eine Kontomarke nie wie „ungelesen“ aussieht.
* **Papier ist in beiden Themen hell** (Abschnitt 8). Im dunklen Thema ist es `#f0f0f0`: das Weiß einer Nachricht bei 94 % Helligkeit.

### 3.4 Die Marken je Plattform

**Desktop (JavaFX)** **[P]**. Wie JCommander: nachgeschlagene Farben an `.root`. Anders als dort gibt es *ein* Blatt mit Regeln (`jmail.css`), das nur die Namen kennt, und je Thema ein Blatt mit Werten ([`jmail-tokens-light.css`](docs/design/javafx/jmail-tokens-light.css), [`jmail-tokens-dark.css`](docs/design/javafx/jmail-tokens-dark.css)). So braucht das helle Thema keine Liste von Ausnahmen. Die Blätter setzen auch die Grundfarben von Modena (`-fx-base`, `-fx-background`, `-fx-accent`, `-fx-focus-color` …) auf die Marken, damit ungestaltete Controls zum Thema passen. Dem System folgt das Thema wie in `CommanderTheme.follow` (doc): Einstellung „System“, „Hell“, „Dunkel“; die Füllfarbe der Szene ist `-jm-canvas`, weil die Fensterknöpfe des Systems ihre Farbe daraus nehmen (doc).

**Android (Material 3)** **[P]**. Die Rollen von Material bekommen JMails Werte; die Farben aus dem Hintergrundbild („Material You“) nutzt JMail nicht, damit Warnfarben und Tinte ihre Bedeutung behalten (Q-D7).

| Rolle in Material 3 | Hell | Dunkel |
| --- | --- | --- |
| `surface` | `#ffffff` | `canvas` `#101114` |
| `surfaceContainer` | `well` | `panel` |
| `surfaceContainerHigh` | `raised` | `raised` |
| `onSurface`, `onSurfaceVariant` | `text`, `subtle` | `text`, `subtle` |
| `outline`, `outlineVariant` | `edge`, `line` | `edge`, `line` |
| `primary`, `onPrimary` | `accent`, `on-accent` | `accent`, `on-accent` |
| `primaryContainer`, `onPrimaryContainer` | `#dee2f7`, `#1d3399` (8,2 : 1) | `#374058`, `#dbe3ff` (8,1 : 1) |
| `error` und Hinweise | `danger…`, `warn…` | `danger…`, `warn…` |

**iOS (UIKit)** **[P]**. Dynamische Farben mit JMails Werten: `systemBackground` ist `#ffffff` und `canvas`, gruppierter Grund `canvas`, Zellen `#ffffff` und `panel`, `label`, `secondaryLabel`, `tertiaryLabel` sind `text`, `subtle`, `muted`, Trennlinien `line` und `edge`, `tintColor` ist `accent` (für Schrift `accent-text`), Leisten `#f9fafb` und `panel`.

---

## 4. Schrift

Jede Plattform spricht mit ihrer eigenen Schrift **[P]** (Q-D2): Segoe UI unter Windows, Roboto unter Android, SF Pro unter iOS. JMail liefert keine Schrift aus. Für Adressen von Servern, Fingerabdrücke, Linkziele und Tastenkappen gibt es eine Festbreitenschrift, gewählt wie bei JCommander: die erste installierte aus Cascadia Mono, JetBrains Mono, Consolas (doc).

Zwei Gewichte genügen: normal (400) und halbfett (600). In JavaFX ist das Halbfette von Segoe UI eine eigene Familie, „Segoe UI Semibold“ (k); wo sie fehlt, tritt fett an ihre Stelle.

| Desktop | Größe / Gewicht | Wofür |
| --- | --- | --- |
| Betreff | 18 / 600 | Betreff im Lesebereich |
| Titel | 15 / 600 | Titel der Liste, Titel von Dialogen |
| Grundschrift | 13 / 400 | Listen, Baum, Felder, Schaltflächen |
| Betont | 13 / 600 | Ungelesen, gewählt, Hauptaktion |
| Klein | 12 / 400 | Vorschau, Datum, Hilfetexte, Statuszeile |
| Rubrik | 11 / 600, Versalien, gesperrt um 0,05 em | „Alle Konten“, Rubriken auf Tafeln |
| Festbreite | 12 / 400 | Server, Fingerabdruck, Linkziel |
| Post | 14 / 1,55 | Grundschrift der Hülle im Web-Bereich |

| Android (Roboto) | iOS (SF Pro) | Wofür |
| --- | --- | --- |
| 22 / 28 | 34 / 41 / 700 und 22 / 28 / 700 | Titel eines Bildschirms, Betreff |
| 16 / 24 / 500 | 17 / 22 / 600 | Absender einer ungelesenen Nachricht |
| 16 / 24 | 17 / 22 | Zeilen, Text beim Schreiben |
| 14 / 20 | 15 / 20 | Betreff und Vorschau in der Liste, Leisten |
| 14 / 20 / 500 | 17 / 22 | Schaltflächen |
| 12 / 16 | 13 / 18 | Datum, Zähler, Rubriken |

Regeln:

* **Zahlen stehen in Tabellenziffern**, wo sie untereinander stehen: Datum, Zähler, Größen.
* **Eine Zeile bleibt eine Zeile.** Absender, Betreff und Vorschau werden mit Auslassungspunkten gekürzt, nie umbrochen; nur der Betreff im Lesebereich bricht um.
* **Das Datum** ist kurz: heute die Uhrzeit (`14:07`), in den letzten sieben Tagen der Wochentag (`Mo.`), sonst Tag und Monat (`30. Nov.`), in anderen Jahren mit Jahr. Der Lesebereich zeigt es ausgeschrieben. Formatiert wird im View-Modul mit den Mitteln der Plattform (12.9).
* **Die Schriftgröße des Systems gilt.** Android und iOS skalieren mit der Einstellung des Nutzers; am Desktop skaliert JavaFX mit dem Bildschirm.

![Schrift, Maße, Symbole](docs/design/preview/Schrift-Masse-Symbole.png)

---

## 5. Maße und Form

Raster von 4 px. Abstände: 4, 8, 12, 16, 20, 24.

| Rundung | Wofür |
| --- | --- |
| 4 | Zeilen in Menüs und Popovern, Segmente |
| 6 | Schaltflächen, Felder, Marken für Anhänge, gewählter Ordner |
| 8 | Karten, Dialoge, Popover |
| ganz rund | Marken für Empfänger und Schlagwörter, Avatare, Schalter |

| Am Desktop | Maß |
| --- | --- |
| Kopfleiste | 40 hoch; ihre Höhe gibt den Fensterknöpfen die Höhe (doc) |
| Tab-Leiste, Werkzeugzeile | 36, 40 |
| Schaltfläche, Feld | 30, 32; in Leisten 26 bis 28 |
| Ordnerzeile, Kontozeile | 30, 28; je Ebene 16 eingerückt |
| Nachricht in drei Zeilen, zwei Zeilen, als Tabellenzeile | 72, 50, 28 |
| Gruppenzeile der Liste („Heute“) | 26 |
| Statuszeile | 28 |
| Ordnerbaum, Liste, rechter Bereich | 236, 384, ab 480 breit; dazwischen 8, zum Fensterrand 8 |
| Tisch um das Papier | 12 an jeder Seite |
| Fenster | mindestens 1024 × 640; Vorgabe 1280 × 800, wie heute in `MailWindow` |

* **Der Fokusring** ist ein Rahmen von 1 px in `focus` und ein Schein von 2 px in derselben Farbe mit 28 % (hell) oder 40 % (dunkel) Deckung. Er erscheint bei Tastaturbedienung an jedem Control.
* **Der Bereich mit dem Fokus** (Baum, Liste oder rechter Bereich) hat einen Rahmen in `select-edge` statt `edge`. JCommander zeigt so das aktive Panel; bei JMail sagt es, wohin die Tasten gehen.
* **Bewegung** ist kurz und sparsam: 120 ms für Zustände unter dem Mauszeiger, 180 ms für das Auf- und Zuklappen und das Erscheinen von Hinweisen. Hat der Nutzer im System weniger Bewegung gewählt, entfällt sie.
* **Der Mauszeiger** bleibt der Pfeil auf Schaltflächen und Zeilen, wie es unter Windows üblich ist; die Hand steht nur über Links.

---

## 6. Symbole

Ein eigener Satz von 70 Liniensymbolen: Raster 16 × 16, Strich 1,5, runde Enden und Ecken, keine Füllung. Gefüllt wird nur, was *gesetzt* ist: die Fahne einer markierten Nachricht, der Punkt für Ungelesenes. Die Formen sind bewusst einfach (Linienzüge, Rechtecke, Kreise, wenige Bögen), damit sie sich wie die Glyphen von JCommander als JavaFX-Formen mit den Klassen `glyph-stroke` und `glyph-outline` zeichnen lassen (doc) und eine Farbe aus dem Thema annehmen. Die Daten stehen in [`docs/design/icons.json`](docs/design/icons.json), je Symbol der Inhalt eines `<svg viewBox="0 0 16 16">`; für JavaFX genügt je Pfad ein `SVGPath`.

| Größe | Wo |
| --- | --- |
| 16 | Ordnerbaum, Werkzeugzeilen, Schaltflächen am Desktop |
| 13 bis 14 | In Zeilen neben kleiner Schrift: Büroklammer, Fahne, Abgleich |
| 22 bis 24 | Android und iOS; der Strich wird dort auf rund 1,9 px geführt |

Jedes Symbol hat genau eine Bedeutung. Die wichtigsten: `inbox` Posteingang, `layers` gemeinsamer Eingang, `draft` Entwürfe, `sent` Gesendet und Senden, `archive`, `trash`, `junk` Spam, `flag` markiert, `outbox` Postausgang, `clip` Anhang, `shield` gesperrte Inhalte, `warning` Gefahr, `cloudOff` ohne Netz, `sync` Abgleich, `lock` verschlüsselt, `external` im Standardbrowser oder in eigenem Fenster, `globe` Browser-Tab, `pen` Entwurf, `compose` neue Nachricht.

Dateitypen von Anhängen zeigt kein Symbol, sondern eine kleine Marke mit der Endung (`PDF`, `XLSX`). Sie kommt ohne eine Sammlung von Typsymbolen aus und zeigt die Endung, auf die es bei der Warnung vor Programmen ankommt (17.2, T2).

---

## 7. Desktop

### 7.1 Das Fenster

```
┌──────────────────────────────────────────────────────────────────────────────────────────┐
│ ▣ Datei Bearbeiten Ansicht Gehe zu Nachricht Extras Hilfe   [ Suchen   Strg+K ]  ⟳ ≡ AB  – ☐ ✕ │ 40
├─────────────┬──────────────────────────┬─────────────────────────────────────────────────┤
│ Neue Nachr. │ Gemeinsamer Eingang   ⋯  │ [Lesen] [Re: Angebot ×] [Förderrechner ×]       │ 36
│ ALLE KONTEN │ [Alle|Ungelesen|Markiert]│ Antworten · Allen antworten · Weiterleiten  …   │ 40
│  Eingang  5 │ Heute                    │ Betreff                                         │
│  Markiert 2 │ ● Absender        13:42  │ frühere Nachrichten der Unterhaltung            │
│ ● Privat    │   Betreff           (3)  │ Absender, Empfänger, Datum, Anhänge             │
│   Eingang 3 │   Vorschau               │ ▲ Externe Inhalte wurden blockiert.  [..] [..]  │
│   …         │ …                        │ ┌ Tisch ──────────────────────────────────────┐ │
│ ● Arbeit    │                          │ │ Papier: der Web-Bereich im Profil mail      │ │
│   …         │                          │ └─────────────────────────────────────────────┘ │
├─────────────┴──────────────────────────┴─────────────────────────────────────────────────┤
│ ⟳ Arbeit: Archiv wird abgeglichen · 1.240 von 5.300        ● Privat verbunden  ● Arbeit … │ 28
└──────────────────────────────────────────────────────────────────────────────────────────┘
      236                  384                            ab 480
```

Der Fenstergrund ist `canvas`. Darauf liegen Kopfleiste, Ordnerbaum und Statuszeile ohne eigenen Rahmen; Liste und rechter Bereich sind Karten in `panel` mit Rahmen und einer Rundung von 8. Zwischen den Bereichen liegen die Teiler des `SplitPane`: 8 px breit, durchsichtig, wie in JCommander (doc).

**In der Taskleiste** trägt das Symbol von JMail die Zahl der ungelesenen Nachrichten aller Eingänge: weiß (`on-danger`) auf einer roten Scheibe (`danger-fill` des hellen Themas, in beiden Themen gleich). Rot ist hier die Ausnahme von „Ungelesen ist Tinte“, denn das Symbol selbst ist Tinte. Ab 100 steht dort „99+“.

### 7.2 Kopfleiste

Die Kopfleiste ersetzt die Titelleiste (`windowHeader` von Scala EE UI, doc). Von links: das Zeichen von JMail, die Menüleiste, das Suchfeld, rechts Abgleich, Einstellungen und der Knopf der Konten, danach die Fensterknöpfe des Systems.

Gebaut (2026-12-22): Unter Windows und macOS haben alle Fenster ihre eigene Kopfleiste (`HeaderBar` von JavaFX über Scala EE UI, in JMail `WindowFrame`). Im Hauptfenster stehen darin Menüs und Aktionen, im Verfasser, beim Quelltext und in den Dialogen der Titel. Unter Linux behält der Fenstermanager seine Titelleiste, und die Kopfleiste des Hauptfensters liegt als gewöhnliche Leiste darunter, wie in JCommander.

* **Die Menüleiste** trägt alle Befehle mit ihren Tasten: Datei, Bearbeiten, Ansicht, Gehe zu, Nachricht, Extras, Hilfe. Sie ist leise gesetzt (`subtle`), wie in JCommander (Q-D3).
* **Das Suchfeld** steht in der Mitte, 28 hoch, höchstens 460 breit, mit der Tastenkappe `Strg+K`. Es sucht in allen Konten; der Bereich lässt sich in der Trefferliste einengen (7.9).
* **Der Knopf der Konten** zeigt die Initialen des Nutzers. Sein Popover nennt jedes Konto mit Zustand und bietet „Konto hinzufügen“, „Offline arbeiten“, „Alle Konten abgleichen“ und „Einstellungen“. Braucht ein Konto eine Anmeldung, steht dort die Schaltfläche „Anmelden“ in Gelb; ein Dialog öffnet sich nicht von selbst.

### 7.3 Ordnerbaum

* Oben steht die Hauptaktion **„Neue Nachricht“** über die ganze Breite, mit ihrer Taste.
* Darunter **„Alle Konten“**: gemeinsamer Eingang, Markiert, Entwürfe, Postausgang. Der Postausgang zeigt einen Zähler, solange etwas wartet.
* Dann je **Konto** eine Kopfzeile mit Kontomarke, Name und Zustand, darunter die Ordner mit Rolle in fester Reihenfolge, dann die übrigen nach Namen (wie `FolderTreeModel` sie liefert). Unterordner sind um 16 eingerückt; der Winkel zum Auf- und Zuklappen steht links in einer eigenen Spalte, sodass alle Symbole untereinander stehen.
* **Zähler** stehen rechts: in Tinte und halbfett, wenn es Ungelesenes ist (Eingänge), sonst leise (Entwürfe, Spam).
* **Gewählt** ist ein Ordner als helle Fläche mit Rahmen (`nav-sel`), halbfett, das Symbol in Tinte. Unter dem Mauszeiger liegt `hover`. Beim Ziehen von Nachrichten trägt der Zielordner `select` und einen Rahmen in Tinte.
* **Der Zustand eines Kontos** steht rechts in seiner Kopfzeile: nichts, wenn es verbunden ist; das Symbol des Abgleichs, solange er läuft; ein gelbes Dreieck mit „Anmeldung nötig“; das Symbol „ohne Netz“. Ordner, die sich nicht wählen lassen (`\NonExistent`), stehen in `muted`.

### 7.4 Nachrichtenliste

Der Kopf der Karte nennt den Ordner und die Zahl des Ungelesenen, darunter die Filter als Segmente (Alle, Ungelesen, Markiert) und die Sortierung. Die Liste gibt es in drei Darstellungen (12.7); die Vorgabe sind drei Zeilen (Q-D5).

| Darstellung | Zeile | Inhalt |
| --- | --- | --- |
| Drei Zeilen | 72 | Absender und Datum · Betreff mit Zeichen · Vorschau |
| Zwei Zeilen | 50 | Absender und Datum · Betreff und Vorschau in einer Zeile |
| Tabelle | 28 | Spalten Von, Betreff, Anhang, Datum; Kopfzeile 26 in `strip` |

Aufbau einer Zeile in drei Zeilen: links ein Steg von 26 für den Ungelesen-Punkt (8 px, Tinte); Absender in 13, rechts das Datum in 12; darunter der Betreff, rechts daneben die Zahl der Nachrichten der Unterhaltung als kleine Marke, die Büroklammer und die Fahne; darunter die Vorschau in 12 und `muted`. Im gemeinsamen Eingang und in der Suche steht vor dem Datum die Kontomarke (6 px), in der Suche rechts in der dritten Zeile der Ordner.

| Zustand | Aussehen |
| --- | --- |
| Gelesen | Absender in `text`, Betreff in `subtle`, beides normal |
| Ungelesen | Punkt in Tinte; Absender und Betreff halbfett in `text`; Datum halbfett in `accent-text` |
| Unter dem Mauszeiger | Fläche `hover` |
| Gewählt, Liste hat den Fokus | Fläche `select`, links ein Strich von 2 px in `accent` |
| Gewählt, Fokus woanders | Fläche `raised`, kein Strich |
| Noch nicht geladen | Drei graue Balken anstelle der Zeilen (12.4: Platzhalter); keine Bewegung |
| Beantwortet, weitergeleitet | Kleiner Pfeil vor dem Datum |

Gruppenzeilen („Heute“, „Gestern“, „Letzte Woche“) sind 26 hoch, in `strip`, halbfett und leise. Die Rollleiste ist ein schmaler Griff in `thumb` ohne Pfeile.

**Kontextmenü einer Nachricht.** Dasselbe Menü öffnet ein Rechtsklick auf eine Zeile der Liste, auf eine Zeile der Unterhaltung, auf den Kopf und auf den Text der Nachricht, in der Liste auch die Menütaste: Antworten, Allen antworten, Weiterleiten (bei einem Entwurf stattdessen Bearbeiten) · Als gelesen oder ungelesen markieren, Markierung hinzufügen oder entfernen · Archivieren, Verschieben nach (die Ordner des Kontos), Löschen · Quelltext anzeigen. Es nennt, was mit dieser Nachricht geschieht, statt umzuschalten; was nicht geht, ist grau. Auf dem Text stehen davor „Kopieren“ bei einer Auswahl und „Link kopieren“ auf einem Link. In der Liste wählt und öffnet der Rechtsklick die Zeile, in der Unterhaltung nicht.

### 7.5 Der rechte Bereich und seine Tabs

Der rechte Bereich zeigt, was `documents` enthält (12.3): immer „Lesen“, dazu je einen Tab für jeden Verfasser, jede eigens geöffnete Unterhaltung und jede Webseite. Gibt es nur „Lesen“, entfällt die Tab-Leiste.

* Die Leiste ist 36 hoch und liegt in `strip`. Der offene Tab hat die Fläche der Karte und darunter einen Strich von 2 px in Tinte; seine Schrift ist halbfett.
* Ein Tab zeigt ein Symbol für seine Art (Brief, Stift, Globus), den Titel und ein Kreuz. „Lesen“ lässt sich nicht schließen. Ein Entwurf mit ungespeicherten Änderungen zeigt einen Punkt.
* Ein Verfasser lässt sich in ein eigenes Fenster lösen (Schaltfläche rechts in seiner Formatleiste).

### 7.6 Lesen

Von oben nach unten:

1. **Werkzeugzeile**, 40 hoch: Antworten, Allen antworten, Weiterleiten mit Beschriftung; Archivieren, Löschen, Spam, Verschieben, Markieren, Als ungelesen als Symbole mit Tooltip; rechts vorherige und nächste Nachricht und „Weitere Befehle“.
2. **Betreff** in 18 halbfett, darunter Marken für Konto und Ordner und die Zahl der Nachrichten.
3. **Die Unterhaltung** als native Liste (11.8): Frühere Nachrichten sind Zeilen von 38 mit Avatar, Absender, Anriss und Datum; ein Klick macht sie zur gezeigten Nachricht. Bis vier Nachrichten stehen alle da. Eine längere Unterhaltung ist eingeklappt, damit die Nachricht den Platz behält: die Zeile „Alle 22 Nachrichten anzeigen“, darunter die gezeigte Nachricht mit ihren Nachbarn. Aufgeklappt rollt die Liste in höchstens sieben Zeilen; sie bleibt offen, solange man in derselben Unterhaltung liest.
4. **Der Kopf der gezeigten Nachricht**: Avatar mit Initialen (36), Name halbfett, Adresse leise, rechts das Datum; darunter „An: …, Kopie: …“ und „Details“ für alle Kopfzeilen. Avatare sind Initialen auf `raised`; Bilder aus dem Netz lädt JMail dafür nicht.
5. **Anhänge** als Marken von 34 Höhe: Endung, Name, Größe, Speichern. Ein gefährlicher Typ hat einen gelben Rahmen und fragt vor dem Öffnen nach (7.11).
6. **Leisten** über der Nachricht, eine je Anlass, in der Reihenfolge Gefahr, Hinweis, Auskunft: rot „Der Absender ist vermutlich gefälscht.“ oder gelb „Vorsicht bei diesem Absender.“, darunter je Grund ein Satz und rechts „Quelltext anzeigen“; „Externe Inhalte wurden blockiert.“ mit „Einmal anzeigen“ und „Absender vertrauen“; „Ohne Netz …“; ein Sendefehler mit „Bearbeiten“. Die Wörter sind die des heutigen Fensters.
7. **Tisch und Papier.** Der Web-Bereich liegt mit 12 Abstand auf einer Fläche in `well` und hat einen Rahmen von 1 px. Er rollt seinen Inhalt selbst.

Der **Quelltext** einer Nachricht (Menü „Nachricht“, `Strg+Umschalt+U`) steht in einem eigenen Fenster: nur Text in der Codeschrift, „Alles“ oder „Nur Kopfzeilen“, „Kopieren“ und „Speichern …“ als `.eml`. `Esc` schließt es.

Ist keine Nachricht gewählt, zeigt der Bereich in der Mitte ein Symbol, „Keine Nachricht gewählt“ und einen Satz zur Bedienung.

| Lesen einer Textnachricht ohne Netz, dunkel | Verfassen, hell |
| --- | --- |
| ![Textnachricht ohne Netz, dunkel](docs/design/preview/Text-ohne-Netz-dunkel.png) | ![Verfassen, hell](docs/design/preview/Verfassen-hell.png) |

### 7.7 Verfassen

Der Verfasser ist ein Tab (oder ein eigenes Fenster) mit nativen Feldern und dem Web-Bereich im Profil `app` (11.9).

* **Felder** ohne Rahmen, je eine Zeile von 38 mit Haarlinie: Von (Absenderidentität mit Kontomarke), An, Kopie, Betreff, Anhänge. „Blindkopie“ blendet eine weitere Zeile ein. Empfänger sind Marken mit Initialen und Kreuz; eine ungültige Adresse ist rot gerahmt und sagt beim Überfahren, warum.
* **Anhänge** stehen als Marken in ihrer Zeile; „Datei anhängen“ ist eine gestrichelte Marke daneben und zugleich das Ziel für abgelegte Dateien.
* **Die Formatleiste** in `strip`: Fett, Kursiv, Unterstrichen, Aufzählung, Nummerierung, Zitat, Link, Bild, Formatierung entfernen; rechts der Wechsel „Formatiert / Nur Text“ und das Lösen in ein eigenes Fenster. Was an der Schreibmarke gilt, ist getönt wie ein gewähltes Segment. *Stand 2026-12-18:* Die Formatleiste ist das Mail-Menüband von ember; es nimmt die ganze Breite, deshalb steht „Formatiert / Nur Text“ vorerst rechts in der Fußzeile.
* **Der Text** steht in der Farbe des Themas: Der Verfasser ist JMails eigene Anwendung und folgt hell und dunkel (*Stand 2026-12-18:* umgesetzt; Blatt `panel`, Text und Schreibmarke `text`, Links `accent-text`, Auswahl `accent` mit 30 % Deckung. Eigene Farben im Dokument, die auf dem dunklen Blatt nicht lesbar wären, zeigt ember heller; die Nachricht behält sie, wie sie sind). Das Zitat darunter steht als Papier mit einem Strich links, unverändert; „In Textzitat umwandeln“ macht es bearbeitbar (11.9). *Stand 2026-12-18:* Das Zitat ist gleich das Textzitat, mit einem Strich links, und bearbeitbar. Ein Entwurf trägt im Lesebereich neben dem Betreff „Bearbeiten“; Doppelklick und Eingabetaste in der Liste tun dasselbe.
* **Die Fußzeile**: „Senden“ als Hauptaktion mit `Strg+Enter`, „Verwerfen“ still, rechts der Speicherstand („Entwurf gespeichert, 14:31“).
* **Senden rückgängig** (10.6): Nach dem Senden schließt der Tab; in der Statuszeile steht „… wird in 8 s gesendet“ mit der Schaltfläche „Rückgängig“.

### 7.8 Browser-Tab

Ein Tab im Profil `web` (11.10) hat eine Zeile mit Zurück, Vor, Neu laden, der Adresse mit Schloss und der Schaltfläche „Im Standardbrowser öffnen“, die immer da ist. Der Web-Bereich füllt den Rest ohne Tisch: Eine Webseite ist kein Papier. Beim ersten Tab sagt eine Leiste einmal, dass Tabs in JMail keinen Phishing-Schutz wie Chrome haben (17.2, T7). Ein Download erscheint als Zeile am Fuß des Tabs mit „Öffnen“ und „Im Ordner zeigen“.

![Suche und Browser-Tab, dunkel](docs/design/preview/Web-dunkel.png)

### 7.9 Suche

Die Suche ist die Liste mit einer anderen Abfrage (12.4). Der Kopf der Karte nennt die Anfrage und die Zahl der Treffer; Segmente engen auf ein Konto ein, ein Menü auf einen Ordner. Treffer aus dem lokalen Bestand kommen zuerst; eine zweite Gruppe „Vom Server“ füllt sich nach und sagt, was gerade durchsucht wird (10.8). Das Suchwort ist in Betreff und Vorschau gelb unterlegt.

### 7.10 Statuszeile und Hinweise

* **Links** steht, was gerade geschieht: der Abgleich mit Konto, Ordner und Fortschritt; „Ohne Netz seit 13:58 · 2 Änderungen warten im Postausgang“; das Zurücknehmen eines Sendens. Beim Überfahren eines Links in einer Nachricht steht dort sein wirkliches Ziel (XR-D1).
* **Rechts** stehen die Konten mit einem Punkt für ihren Zustand (grün verbunden, grau ohne Netz, gelb Anmeldung nötig) und die Zeit des letzten Abgleichs.
* **Hinweise** nach einer Aktion („3 Nachrichten archiviert · Rückgängig“) erscheinen für einige Sekunden unten links über Ordnerbaum und Liste, nie über dem rechten Bereich (11.5). Im hellen Thema sind sie dunkel mit heller Schrift, im dunklen erhaben mit Rahmen; sie tragen die Taste zum Zurücknehmen.

### 7.11 Dialoge und Popover

Ein Dialog ist ein eigenes Fenster mit eigener Kopfleiste: Titel in 15 halbfett links, Schließen rechts, darunter der Inhalt, unten rechts die Schaltflächen mit der Hauptaktion ganz rechts. Solange er offen ist, zeigt der Web-Bereich ein abgedunkeltes Standbild (11.5).

| Dialog oder Popover | Was er zeigt |
| --- | --- |
| **Konto hinzufügen** | Vier Schritte wie `AccountSetupModel`: Adresse, Server, Anmeldung, Probe. Gefundene Einstellungen stehen als Karte mit ihrer Herkunft; die Anmeldung ist eine Wahl aus zwei Karten (Passwort, Anmeldung beim Anbieter im Standardbrowser). |
| **Einstellungen** | Links die Bereiche aus `config.json` (18.5), rechts Zeilen mit Name, Erklärung und Control. Änderungen gelten sofort. „Darstellung“ wählt System, Hell, Dunkel. |
| **Link öffnen** | Der Text im Brief und darunter das wirkliche Ziel in Festbreitenschrift, der Rechnername hervorgehoben. Antworten: Abbrechen, Im Standardbrowser, In JMail öffnen. |
| **Link öffnen, Verwechslungsgefahr** | Rote Karte mit dem Grund; das fremde Zeichen ist im Ziel markiert, darunter steht die Reinschrift (Punycode). Hauptaktion ist „Nicht öffnen“; „In JMail öffnen“ wird nicht angeboten. |
| **Dieser Anhang ist ein Programm** | Name mit hervorgehobener Endung, ein Satz zur Gefahr, der Absender. Hauptaktion „Nicht öffnen“. |
| **Der Server ließ sich nicht prüfen** | Rote Karte: Die Verbindung ist abgebrochen, nichts wurde gesendet. Darunter das Zertifikat mit Fingerabdruck; die Ausnahme je Konto (17.2, T3) ist erst nach einem Haken wählbar. |
| **Befehlspalette** | Popover wie in JCommander: Suchfeld, Treffer mit Symbol und Taste, unten die Bedienung und worauf der Befehl wirkt. |
| **Konten** | Popover an der Kopfleiste (7.2). |
| **Konten verwalten** | Liste der Konten mit Marke, Name, Adresse und Zustand; darunter „Hinzufügen“, „Bearbeiten“, „Entfernen“. Bearbeiten ist ein Formular für Name, Absender, Signatur, Anmeldung und beide Server. Vor dem Entfernen fragt JMail und nennt, was noch im Postausgang wartet; vorgewählt ist „Abbrechen“. Bis es das Popover gibt, öffnen es das Symbol rechts in der Kopfleiste und das Menü „Datei“. |
| **Vertraute Adressen** | Ein Satz, was Vertrauen bewirkt; ein Feld mit „Hinzufügen“ (Enter), das auch mehrere Adressen und Adressen mit Namen nimmt; die Liste nach dem Alphabet, darunter „Entfernen“ (Entf) für eine oder mehrere. Ohne Rückfrage, denn es lässt sich zurücknehmen. Menü „Datei“. |

![Dialoge und Popover, hell](docs/design/preview/Dialoge-hell.png)

### 7.12 Der Web-Bereich in der Gestaltung

Die Regeln aus 11.5, in Aussehen übersetzt:

* **Nichts überlagert ihn.** Menüs, Tooltips, Popover und die Befehlspalette sind Fenster (`PopoverWindow`, doc). Hinweise erscheinen links (7.10). Schwebende Schaltflächen über der Nachricht gibt es nicht; alle Befehle stehen in der Werkzeugzeile darüber.
* **Der Tisch hält Abstand.** Der Web-Bereich ist ein Rechteck; mit 12 Abstand ringsum berührt er keine runde Ecke der Karte.
* **Standbild.** Beim Ziehen eines Teilers oder Tabs und unter einem Dialog steht ein Bild; unter einem Dialog ist es mit `rgba(27,30,38,0.32)` (hell) oder `rgba(0,0,0,0.5)` (dunkel) abgedunkelt.
* **Ohne Browser** zeigt das Papier die Textfassung und darüber eine Leiste, die sagt, dass der Browser neu startet oder fehlt (11.7).

### 7.13 Tastatur

Die Belegung ist Daten (12.5). Der Vorschlag **[P]** verbindet die Gewohnheiten von Windows mit Ein-Tasten-Kürzeln in Liste und Lesebereich (Q-D6); in Textfeldern gelten die Kürzel mit einer Taste nicht.

| Befehl | Taste |
| --- | --- |
| `compose.new` | `Strg+N` |
| `go.search` | `Strg+K`, in der Liste auch `/` |
| Befehlspalette | `Strg+Umschalt+P` |
| `app.syncAll` | `F5` |
| `message.reply`, `.replyAll`, `.forward` | `R`, `A`, `F`; überall `Strg+R`, `Strg+Umschalt+R`, `Strg+Umschalt+F` |
| `message.archive`, `.delete` | `E`, `Entf` |
| `message.flag`, `.markRead` (umschalten) | `S`, `U` |
| Nächste, vorherige Nachricht | `J` oder `↓`, `K` oder `↑`; `go.nextUnread` ist `N` |
| Öffnen, zurück zur Liste | `Enter`, `Esc` |
| Bereich wechseln | `F6` und `Umschalt+F6`, `Tab` innerhalb eines Bereichs |
| `compose.send`, `.save`, `.attach` | `Strg+Enter`, `Strg+S`, `Strg+Umschalt+A` |
| Tab schließen, nächster Tab | `Strg+W`, `Strg+Tab` |
| `web.back`, `.forward`, `.reload`, `.find` | `Alt+←`, `Alt+→`, `F5` im Browser-Tab, `Strg+F` |
| Zurücknehmen | `Strg+Z` |
| `go.settings`, `app.quit` | `Strg+,`, `Strg+Q` |

Wo eine Schaltfläche Platz hat, zeigt sie ihre Taste als Tastenkappe; Menüs und Befehlspalette zeigen sie immer, Tooltips nennen sie nach dem Namen.

---

## 8. Die Hülle für Post

`MailDocument` setzt eine Nachricht in eine Hülle mit Grundstil (11.8). Das Design legt diesen Grundstil fest **[P]**; an der Sicherheit ändert er nichts.

```css
/* immer */
html  { background: #ffffff; color: #1f1f1f; color-scheme: light }
body  { margin: 20px 28px; font: 14px/1.55 system-ui, -apple-system, 'Segoe UI', sans-serif; overflow-wrap: anywhere }
a     { color: #1a4fb4 }
img   { max-width: 100%; height: auto }
.jmail-plain            { white-space: pre-wrap; max-width: 76ch }
.jmail-plain blockquote { margin: 12px 0 0 0; padding: 2px 0 2px 12px; border-left: 3px solid #c8c8c8; color: #5c5c5c }

/* dunkles Thema, Textnachricht: JMail setzt den Text selbst, also folgt er dem Thema */
html  { background: #181a20; color: #f0eee9; color-scheme: dark }
a     { color: #a2bcff }
.jmail-plain blockquote { border-left-color: #34373f; color: #9c9fa9 }

/* dunkles Thema, HTML-Post, Darstellung „Gedimmt“ */
html  { filter: brightness(0.94) }
```

| Thema | Textnachricht | HTML-Post |
| --- | --- | --- |
| Hell | Weißes Papier | Weißes Papier |
| Dunkel | Dunkles Papier in `panel`, Schrift in `text` | Nach Einstellung: **Papier** (unverändert), **Gedimmt** (94 % Helligkeit, Vorgabe **[P]**, Q-D4) oder **Dunkel** (umgekehrte Helligkeit; Bilder bleiben, wie sie sind) |

* Eine Nachricht, die selbst ein dunkles Schema erklärt, bekommt es (12.9).
* „Dunkel“ ist ein Filter der Hülle und kein Eingriff in das HTML. Er trifft nicht jede Nachricht gut; deshalb ist er eine Wahl und nicht die Vorgabe. Ob CEF dafür das erzwungene Dunkel von Chromium anbietet, ist offen **[A]**.
* Die Breite von Textnachrichten ist auf rund 76 Zeichen begrenzt; HTML-Post bestimmt ihre Breite selbst.
* Gesperrte Bilder zeichnet die Engine als leere Fläche mit ihrem Ersatztext; JMail sagt das in der Leiste darüber, nicht im Papier.

Dafür braucht `MailDocument.page` das Thema und die Darstellung als Parameter (XR-D3).

---

## 9. Android

Vier Bildschirme über denselben View-Models (12.3: `screens` ist der Stapel), im Idiom von Material 3 mit JMails Farben (3.4), in Roboto. Die Statusleiste und die Tastatur des Systems sind nicht gezeichnet.

| Bildschirm | Aufbau |
| --- | --- |
| **Postfächer** (`Screen.Folders`) | Titelleiste mit Suche und Einstellungen; „Gemeinsamer Eingang“, „Markiert“, „Entwürfe“; je Konto ein Kopf mit Marke, Name, Adresse und Zustand, darunter die Ordner. Zeilen 52 hoch. |
| **Nachrichten** (`Screen.Messages`) | Oben das Suchfeld als Pille (56) mit Zurück und dem Knopf der Konten; darunter Ordnername und Filter als Marken; Zeilen von 88 mit Avatar (40), Absender und Datum, Betreff, Vorschau. Unten rechts die Hauptaktion „Schreiben“ als erweiterte Schaltfläche. |
| **Lesen** (`Screen.Conversation`) | Leiste mit Zurück, Archivieren, Löschen, Als ungelesen, Mehr; Betreff, Marken; frühere Nachrichten als eine einklappbare Zeile; Kopf der Nachricht; Anhänge als waagerecht rollende Marken; die Leiste „Externe Inhalte wurden blockiert.“; darunter die WebView als Papier. Am Fuß Antworten, Allen, Weiterleiten als umrandete Schaltflächen. |
| **Verfassen** (`Screen.Composer`) | Leiste mit Schließen, Anhängen und „Senden“; Zeilen Von, An, Kopie, Betreff (56); der Text; über der Tastatur die Formatleiste. |

* **Ungelesen**: Absender und Betreff in Gewicht 500, ein Punkt in Tinte vor dem Datum, das Datum in Tinte.
* **Wischen** nach rechts archiviert; die Fläche dahinter ist `ok-soft` mit Symbol und Wort. Die Zuordnung von Richtung zu Befehl ist Daten (12.5). Ziehen nach unten gleicht ab.
* **Berührziele** sind mindestens 48 hoch.
* **Links** öffnen in Custom Tabs, nach derselben Rückfrage wie am Desktop als Blatt von unten.

| Hell | Dunkel |
| --- | --- |
| ![Android, hell](docs/design/preview/sheet-android-hell.png) | ![Android, dunkel](docs/design/preview/sheet-android-dunkel.png) |

---

## 10. iOS

Dieselben vier Bildschirme im Idiom von UIKit: Navigationsleiste mit großem Titel, Tabellen, Werkzeugleiste am Fuß. In SF Pro; die Bilder zeigen Inter.

| Bildschirm | Aufbau |
| --- | --- |
| **Postfächer** | Großer Titel; gruppierte Tabelle mit runden Ecken: „Alle Konten“, dann je Konto eine Gruppe, der Zustand rechts in der Rubrik. Am Fuß Einstellungen, Stand des Abgleichs, neue Nachricht. |
| **Nachrichten** | Zurück zu „Postfächer“, „Bearbeiten“ für die Mehrfachauswahl; großer Titel, Suchfeld; Zeilen mit Punkt für Ungelesenes im linken Steg, Absender, Datum, Betreff und zwei Zeilen Vorschau. Am Fuß Filter, Stand und Zahl des Ungelesenen, neue Nachricht. |
| **Lesen** | Zurück, vorherige und nächste Nachricht; Betreff, Konto und Ordner; Kopf der Nachricht; Anhänge; die Leiste für externe Inhalte mit „Anzeigen“; WKWebView als Papier. Am Fuß Markieren, Verschieben, Archivieren, Löschen, Antworten. |
| **Verfassen** | Ein Blatt von unten mit „Abbrechen“, Titel und dem runden Senden-Knopf in Tinte; Zeilen An, Kopie, Von, Betreff; der Text; über der Tastatur Format, Aufzählung, Link, Bild, Anhang. |

* **Wischen** nach links zeigt „Markieren“ und „Archiv“ als Kacheln; ganz durchgezogen archiviert es. Ziehen nach unten gleicht ab.
* **Berührziele** sind mindestens 44 hoch.
* **Links** öffnen im `SFSafariViewController`, nach der Rückfrage als Aktionsblatt.
* **Dynamic Type** gilt für alle Texte; die Zeilenhöhe wächst mit.

| Hell | Dunkel |
| --- | --- |
| ![iOS, hell](docs/design/preview/sheet-ios-hell.png) | ![iOS, dunkel](docs/design/preview/sheet-ios-dunkel.png) |

Tablets (12.3: zwei Bereiche über denselben Haltern) sind noch nicht entworfen.

---

## 11. Sprache

Die Wörter gehören zum Design. Im Code stehen sie englisch, übersetzt in 16 Sprachen (12.9). Gewählt wird unter „Ansicht“, „Sprache“: zuerst „Systemstandard (…)“, dann jede Sprache unter ihrem eigenen Namen.

* **Kurz und sachlich.** Ein Satz sagt, was ist; die Schaltfläche sagt, was sie tut: „Externe Inhalte wurden blockiert.“ und „Einmal anzeigen“, nicht „Achtung!“ und „OK“.
* **JMail spricht den Nutzer mit Du an** **[P]** (Q-D8) und nennt sich selbst beim Namen: „JMail hat die Verbindung abgebrochen.“
* **Fehler nennen Ursache und Ausweg**, ohne Schuld und ohne Codes: „Der Zugang ist abgelaufen. Deine Post bleibt lesbar.“ Der Wortlaut des Servers steht dahinter, wenn er hilft (10.5).
* **Schaltflächen sind Verben**, Titel sind Hauptwörter. Drei Punkte hinter einem Befehl heißen: Es folgt eine Frage.
* **Anführungszeichen** sind die der jeweiligen Sprache, im Deutschen „…“; Zahlen und Daten folgen dem Gebietsschema.

| Deutsch | Englisch |
| --- | --- |
| Posteingang · Gemeinsamer Eingang | Inbox · All inboxes |
| Entwürfe · Gesendet · Archiv · Spam · Papierkorb | Drafts · Sent · Archive · Junk · Trash |
| Markiert · Postausgang | Flagged · Outbox |
| Unterhaltung | Conversation |
| Neue Nachricht · Antworten · Allen antworten · Weiterleiten | New message · Reply · Reply all · Forward |
| Archivieren · Löschen · Verschieben · Als ungelesen kennzeichnen | Archive · Delete · Move · Mark as unread |
| Externe Inhalte · Einmal anzeigen · Absender vertrauen | Remote content · Show once · Trust sender |
| Abgleich · Ohne Netz · Anmeldung nötig | Sync · Offline · Sign-in needed |
| Konto · Postfächer (Telefon) | Account · Mailboxes |

---

## 12. Bedienungshilfen

* **Kontrast.** Jede Schrift erreicht 4,5 : 1, jedes Zeichen 3 : 1 (3.2). Ein Thema mit hohem Kontrast des Systems wird nicht übersteuert **[A]**.
* **Nie nur Farbe.** Ungelesen hat Punkt und Gewicht, Warnungen haben Symbol und Wort, der Zustand eines Kontos hat ein Wort.
* **Fokus.** Jedes Control hat einen sichtbaren Fokusring; der Bereich mit dem Fokus ist gerahmt. Die Reihenfolge mit `Tab` folgt der Leserichtung, `F6` wechselt die Bereiche.
* **Namen.** Jede Schaltfläche, die nur ein Symbol zeigt, hat einen Namen für Vorlesehilfen und einen Tooltip mit Taste. Die Entwürfe führen diese Namen schon (`aria-label`).
* **Ziele.** Am Desktop mindestens 26 × 26 für Symbole in Leisten, sonst 28 und mehr; auf Android 48, auf iOS 44.
* **Web-Bereich.** Als Kindfenster bringt er die Bedienungshilfen von Chromium mit (12.9); der Fokus wandert mit `Tab` hinein und heraus (11.5).
* **Bewegung** entfällt, wenn das System es verlangt (Abschnitt 5).

---

## 13. Umsetzung

### 13.1 Was sofort geht

Das Fenster der Phase 1 ist schlichtes JavaFX mit Modena. Ohne an seinem Aufbau etwas zu ändern, lässt sich das Design in drei Schritten annähern:

1. **Farbmarken laden.** Eines der beiden Blätter aus `docs/design/javafx` vor `jmail.css` an die Szene hängen; `jmail.css` nutzt statt fester Farben die Marken.
2. **Die vorhandenen Klassen umstellen:**

| Klasse heute | Design |
| --- | --- |
| `.folders .list-cell`, `:account`, `:unselectable` | Ordnerzeile 30, Kontozeile halbfett; nicht wählbare Ordner in `muted`; gewählt `nav-sel` mit Rahmen (7.3) |
| `.messages .list-cell`, `.sender`, `.subject`, `.when`, `:unread` | Zeile nach 7.4: ungelesen halbfett mit Punkt und Datum in `accent-text`; gewählt `select` mit Strich |
| `.reader-head`, `.reader-subject`, `.reader-date`, `.attachment` | Betreff 18 halbfett; Datum `muted`; Anhänge als Marken in `well` mit Rahmen (7.6) |
| `.remote-bar` | `warn-soft`, Rahmen oben und unten `warn-edge`, Schrift `warn`, Schild-Symbol |
| `.notice` | Leiste nach 7.6: `warn…` für Hinweise, `danger…` für Fehler |
| `.status` | Statuszeile 28, Schrift 12 in `muted` (7.10) |
| `.web-pane` | `paper` mit Rahmen `line`, in einem Tisch aus `well` mit 12 Abstand |
| `.error` | `danger` |

3. **Die Hülle** nach Abschnitt 8 anpassen (Ränder, Zeilenabstand, Zitatstrich).

### 13.2 Was mit den Phasen kommt

| Phase (23.2) | Aus dem Design |
| --- | --- |
| 2 Operationen | Gemeinsamer Eingang mit Kontomarken, Unterhaltung im Lesebereich, Suche (7.9), Hinweise mit „Rückgängig“, Zustände ohne Netz |
| 3 Verfassen | Verfasser als Tab und Fenster (7.7), Postausgang, „Senden rückgängig“ |
| 4 Anmeldung | „Konto hinzufügen“ in vier Schritten, Popover der Konten, Zertifikatsdialog |
| 5 Browser | Browser-Tab (7.8), Rückfrage für Links mit Verwechslungsgefahr, Downloads |
| 6 Auslieferung | Kopfleiste über `windowHeader`, Thema folgt dem System, Symbole als Glyphen, Segmente, Popover, Befehlspalette, Einstellungen, vollständige Tastatur |
| 7 und 8 | Android (Abschnitt 9), iOS (Abschnitt 10) |

### 13.3 Was das Design braucht

| | An | Anforderung |
| --- | --- | --- |
| XR-D1 | Browser-Host | Eine Meldung für das Ziel des Links unter dem Mauszeiger, damit die Statuszeile es zeigt. Das Protokoll erlaubt neue Nachrichten (Anhang A der Architektur); ohne sie bleibt es bei der Rückfrage nach dem Klick |
| XR-D2 | `jmail-presentation` | `MessageRow` trägt Vorschau, Zahl der Nachrichten der Unterhaltung und das Konto, wie 12.4 sie nennt; heute fehlen sie |
| XR-D3 | `jmail-presentation` | `MailDocument.page` nimmt Thema und Darstellung entgegen (Abschnitt 8) |
| XR-D4 | `jmail-state` | Einstellungen `general.theme` (system, light, dark), `reading.darkMail` (paper, dimmed, dark), `general.listLayout` (three, two, table) |
| XR-D5 | Scala EE UI | Nichts über XR-M1 hinaus: Kopfleiste, Popover und Segmente gibt es (doc) |

### 13.4 Was noch nicht entworfen ist

Das Programmsymbol und das Symbol im Infobereich (das Zeichen in der Kopfleiste ist ein Platzhalter); der Text der Benachrichtigungen; die Diagnoseansicht (18.6); die Druckansicht; der erste Start ohne Konto als eigene Tafel; Tablets; die englischen Texte über die Tabelle in Abschnitt 11 hinaus.

---

## 14. Fragen an den Eigentümer

| | Frage | Optionen | Empfehlung |
| --- | --- | --- | --- |
| Q-D1 | Welche Akzentfarbe? | (A) Tintenblau. (B) Messing wie JCommander. (C) Petrol. (D) Violett. Die Tafel „Akzent-Varianten“ zeigt alle vier | **(A)**. Messing ist die Farbe der Familie, liegt aber dicht am Gelb der Warnleisten; Petrol liegt dicht am Grün für „verbunden“; Violett stößt mit nichts zusammen, ist aber die ungewohnteste Wahl |
| Q-D2 | Welche Schrift am Desktop? | (a) Die des Systems, unter Windows Segoe UI wie JCommander. (b) Eine mitgelieferte Schrift, überall gleich | **(a)**: nichts auszuliefern, vertraut, Prinzip 11 |
| Q-D3 | Menüleiste in der Kopfleiste? | (a) Ja, wie JCommander. (b) Nur ein Menüknopf und die Befehlspalette | **(a)**: Sie macht jeden Befehl und seine Taste auffindbar |
| Q-D4 | HTML-Post im dunklen Thema? | (a) Gedimmtes Papier. (b) Unverändertes Papier. (c) Dunkel erzwingen | **(a)** als Vorgabe, alle drei als Einstellung |
| Q-D5 | Vorgabe der Nachrichtenliste? | (a) Drei Zeilen mit Vorschau. (b) Zwei Zeilen. (c) Tabelle | **(a)** |
| Q-D6 | Ein-Tasten-Kürzel in Liste und Lesebereich (`E`, `R`, `J`, `K` …)? | (a) Ja, neben den Kürzeln mit `Strg`. (b) Nur mit `Strg` | **(a)**; die Belegung bleibt Daten |
| Q-D7 | Farben auf dem Telefon? | (a) JMails Marken auf beiden Systemen. (b) Die Farben des Systems, unter Android aus dem Hintergrundbild | **(a)**, damit Warnfarben und Tinte überall dasselbe heißen |
| Q-D8 | Anrede in den Texten? | (a) Du. (b) Neutral ohne Anrede. (c) Sie | **(a)** |

---

## Anhang A: Tafeln

Jede Tafel liegt als HTML und, wo genannt, als Bild unter `docs/design/preview`. Auf der Leinwand stehen sie auf drei Seiten.

| Seite | Tafel | Dateien (`-hell`, `-dunkel`) |
| --- | --- | --- |
| [Desktop](https://claude.ai/artifact/3btXwpZ71zTdu8DNZ3u1Em#page-desktop) | Hauptfenster: Lesen | `Main`, `Lesen-dunkel` |
| | Hauptfenster: Verfassen | `Verfassen-…` |
| | Hauptfenster: Suche und Browser-Tab | `Web-…` |
| | Hauptfenster: Textnachricht ohne Netz | `Text-ohne-Netz-…` |
| | Dialoge und Popover | `Dialoge-…` |
| [Android und iOS](https://claude.ai/artifact/3btXwpZ71zTdu8DNZ3u1Em#page-mobil) | Android: Postfächer, Nachrichten, Lesen, Verfassen | `Android-Ordner-…`, `Android-Liste-…`, `Android-Lesen-…`, `Android-Verfassen-…`; Bilder `sheet-android-…` |
| | iOS: Postfächer, Nachrichten, Lesen, Verfassen | `IOS-Ordner-…`, `IOS-Liste-…`, `IOS-Lesen-…`, `IOS-Verfassen-…`; Bilder `sheet-ios-…` |
| [Grundlagen](https://claude.ai/artifact/3btXwpZ71zTdu8DNZ3u1Em#page-system) | Farben | `Farben` |
| | Schrift, Maße, Symbole | `Schrift-Masse-Symbole` |
| | Komponenten | `Komponenten-…` |
| | Akzent-Varianten | `Akzente` |

Der Inhalt der Tafeln ist erfunden; die Adressen liegen in reservierten Beispieldomänen.

| Komponenten, hell | Akzent-Varianten |
| --- | --- |
| ![Komponenten, hell](docs/design/preview/Komponenten-hell.png) | ![Akzent-Varianten](docs/design/preview/Akzente.png) |

## Anhang B: Dateien

| Datei | Inhalt |
| --- | --- |
| `DESIGN.md` | Dieses Dokument |
| `docs/design/tokens.json` | Farbmarken beider Themen, Schriftstufen, Maße |
| `docs/design/icons.json` | Die 70 Symbole als SVG-Formen |
| `docs/design/javafx/jmail-tokens-light.css`, `-dark.css` | Die Farbmarken als nachgeschlagene Farben für JavaFX; noch nicht im Fenster geprüft |
| `docs/design/preview/*.html`, `*.png` | Die Tafeln als eigenständige Seiten mit genauen Maßen und Farben in den Stilen, und als Bilder |
| `docs/design/generator/*.mjs` | Die Quelle der Tafeln: Farbmarken (`tokens.mjs`), Symbole (`icons.mjs`), Bausteine (`kit.mjs`) und Bildschirme (`desktop.mjs`, `dialogs.mjs`, `mobile.mjs`, `system.mjs`) |

Neu erzeugt wird in `docs/design/generator` mit Node, ohne weitere Pakete:

```
node build.mjs --shoot      Tafeln der Leinwand nach ../out/project, Seiten und Bilder nach ../preview
node export.mjs             tokens.json, icons.json und die Blätter für JavaFX
node canvas.mjs             das Verzeichnis der Leinwand (canvas.json)
```

`--shoot` zeichnet die Bilder mit einem Edge oder Chrome ohne Fenster (Pfad über `JMAIL_DESIGN_BROWSER`). Es wird nur die Seite aufgenommen, nie der Bildschirm.

## Änderungsprotokoll

| Fassung | Datum | Änderung |
| --- | --- | --- |
| 0.1 | 2026-12-08 | Erster Entwurf: Farbmarken für hell und dunkel, Schrift, Maße, Symbole; Desktop mit Lesen, Verfassen, Suche, Browser-Tab, Dialogen; Android und iOS; Leinwand mit 31 Tafeln |
