// node export.mjs [target dir] [--tables file] : writes what the repository keeps of the design beside the mock-ups:
// tokens.json, icons.json and the JavaFX token sheets; with --tables also the Markdown tables DESIGN.md quotes.
import fs from 'node:fs';
import path from 'node:path';
import { themes, fonts } from './tokens.mjs';
import { glyphs } from './icons.mjs';
import { contrast, mix } from './color.mjs';

const args = process.argv.slice(2);
const tablesAt = args.indexOf('--tables');
const tablesFile = tablesAt >= 0 ? args[tablesAt + 1] : null;
const target = path.resolve(args.find((a, i) => !a.startsWith('--') && i !== tablesAt + 1) || '..');
fs.mkdirSync(path.join(target, 'javafx'), { recursive: true });

const kebab = (s) => s.replace(/[A-Z]/g, (c) => '-' + c.toLowerCase());
const colorKeys = ['canvas', 'panel', 'well', 'raised', 'strip', 'hover', 'pressed', 'select', 'selectEdge', 'navSel', 'navSelEdge', 'edge', 'line',
  'text', 'subtle', 'muted', 'accent', 'accentHover', 'accentText', 'onAccent', 'focus',
  'warn', 'warnIcon', 'warnSoft', 'warnEdge', 'danger', 'dangerSoft', 'dangerEdge', 'dangerFill', 'onDanger', 'ok', 'okSoft', 'okEdge',
  'flag', 'paper', 'paperText', 'paperMuted', 'paperLine', 'paperLink', 'thumb'];

const roles = {
  canvas: 'Fenstergrund: Kopfleiste, Ordnerbaum, Statuszeile',
  panel: 'Karten: Liste, Lesebereich, Dialoge, Popover',
  well: 'Vertieft: Eingabefelder, Tisch unter dem Papier',
  raised: 'Erhaben: Schaltflächen, Marken, Avatare',
  strip: 'Leisten: Tabs, Gruppenzeilen, Formatleiste',
  hover: 'Zeile oder stille Schaltfläche unter dem Mauszeiger',
  pressed: 'Schaltfläche unter dem Mauszeiger oder gedrückt',
  select: 'Gewählte Zeile, gewähltes Segment, Hinweisleiste',
  selectEdge: 'Rahmen des Bereichs mit dem Fokus',
  navSel: 'Gewählter Ordner im Ordnerbaum',
  navSelEdge: 'Rahmen des gewählten Ordners',
  edge: 'Rahmen von Karten, Feldern, Schaltflächen',
  line: 'Haarlinien zwischen Zeilen und Abschnitten',
  text: 'Haupttext',
  subtle: 'Zweitrangiger Text, Symbole in Werkzeugzeilen',
  muted: 'Vorschau, Datum, Rubriken, Symbole im Ordnerbaum',
  accent: 'Tinte als Fläche: Hauptaktion, Ungelesen-Punkt, Tab-Strich, Strich der gewählten Zeile',
  accentHover: 'Hauptaktion unter dem Mauszeiger',
  accentText: 'Tinte als Schrift und Symbol: Zähler, Links, gewähltes Segment',
  onAccent: 'Schrift und Symbol auf Tinte',
  focus: 'Fokusring',
  warn: 'Hinweis: Schrift', warnIcon: 'Hinweis: Symbol', warnSoft: 'Hinweis: Fläche', warnEdge: 'Hinweis: Rahmen',
  danger: 'Gefahr: Schrift und Symbol', dangerSoft: 'Gefahr: Fläche', dangerEdge: 'Gefahr: Rahmen', dangerFill: 'Gefahr: Schaltfläche', onDanger: 'Schrift auf der Gefahr-Schaltfläche',
  ok: 'In Ordnung: Schrift und Symbol', okSoft: 'In Ordnung: Fläche', okEdge: 'In Ordnung: Rahmen',
  flag: 'Fahne einer markierten Nachricht',
  paper: 'Papier: Grund der HTML-Post und der Zitate', paperText: 'Papier: Grundschrift', paperMuted: 'Papier: zweitrangiger Text', paperLine: 'Papier: Linien', paperLink: 'Papier: Links',
  thumb: 'Griff der Rollleiste',
};

// --- tokens.json --------------------------------------------------------------------------------------------------
const pick = (t) => Object.fromEntries(colorKeys.map((k) => [kebab(k), t[k]]));
const tokens = {
  name: 'JMail Design',
  version: 1,
  note: 'Farbmarken beider Themen, Schriften und Maße. Quelle: docs/design/generator/tokens.mjs. In JavaFX heißen die Farben -jm-<name>.',
  themes: {
    light: { label: themes.light.label, colors: pick(themes.light), accounts: themes.light.accounts, shadow: themes.light.shadow, scrim: themes.light.scrim },
    dark: { label: themes.dark.label, colors: pick(themes.dark), accounts: themes.dark.accounts, shadow: themes.dark.shadow, scrim: themes.dark.scrim },
  },
  roles: Object.fromEntries(colorKeys.map((k) => [kebab(k), roles[k]])),
  fonts: {
    desktop: { family: 'Segoe UI', semibold: 'Segoe UI Semibold', mono: ['Cascadia Mono', 'JetBrains Mono', 'Consolas'], base: 13 },
    android: { family: 'Roboto', base: 14 },
    ios: { family: 'SF Pro', base: 17 },
    mail: { stack: "system-ui, -apple-system, 'Segoe UI', sans-serif", size: 14, lineHeight: 1.55 },
  },
  type: {
    desktop: { subject: [18, 600], title: [15, 600], body: [13, 400], strong: [13, 600], small: [12, 400], rubric: [11, 600], mono: [12, 400] },
    android: { title: [22, 28, 400], rowStrong: [16, 24, 500], row: [16, 24, 400], body: [14, 20, 400], label: [14, 20, 500], small: [12, 16, 400] },
    ios: { largeTitle: [34, 41, 700], title: [22, 28, 700], headline: [17, 22, 600], body: [17, 22, 400], subhead: [15, 20, 400], footnote: [13, 18, 400] },
  },
  measures: {
    grid: 4, spacing: [4, 8, 12, 16, 20, 24],
    radius: { row: 4, control: 6, card: 8, pill: 999 },
    desktop: {
      header: 40, tabStrip: 36, toolbar: 40, control: 30, field: 32, treeRow: 30, statusBar: 28,
      row: { threeLines: 72, twoLines: 50, table: 28 },
      sidebar: 236, list: 384, readerMin: 480, gap: 8, deskInset: 12,
      window: { min: [1024, 640], default: [1280, 800] },
      icon: { size: 16, stroke: 1.5 },
    },
    android: { appBar: 64, listRow: 88, folderRow: 52, touch: 48, fab: 56 },
    ios: { navBar: 44, toolbar: 49, touch: 44, cell: 44 },
    focusRing: { border: 1, halo: 2 },
    motion: { fast: 120, normal: 180 },
  },
};
fs.writeFileSync(path.join(target, 'tokens.json'), JSON.stringify(tokens, null, 2) + '\n');

// --- icons.json ---------------------------------------------------------------------------------------------------
const icons = {
  note: 'Liniensymbole auf einem Raster von 16 x 16: Strich 1,5, runde Enden und Ecken, ohne Füllung (fill="currentColor" nur, wo es dasteht). Jeder Eintrag ist der Inhalt eines <svg viewBox="0 0 16 16">.',
  viewBox: '0 0 16 16', stroke: 1.5,
  glyphs: Object.fromEntries(Object.entries(glyphs).map(([k, v]) => [k, v])),
};
fs.writeFileSync(path.join(target, 'icons.json'), JSON.stringify(icons, null, 2) + '\n');

// --- JavaFX token sheets ------------------------------------------------------------------------------------------
function javafx(t) {
  const lines = colorKeys.map((k) => `  -jm-${kebab(k)}: ${t[k]};`);
  const accounts = t.accounts.map((c, i) => `  -jm-account-${i + 1}: ${c};`);
  return `/* JMail, Thema ${t.name} (${t.label}): die Farbmarken des Designs als nachgeschlagene Farben (DESIGN.md, Abschnitt 3).
   Erzeugt aus docs/design/generator/tokens.mjs. Die Regeln für Controls stehen in einem gemeinsamen jmail.css,
   das nur diese Namen kennt; dieses Blatt allein wechselt das Thema. Noch nicht im Fenster geprüft. */
.root {
${lines.join('\n')}
${accounts.join('\n')}

  /* Modena auf die Marken gesetzt, damit auch ungestaltete Controls zum Thema passen. */
  -fx-base: -jm-raised;
  -fx-background: -jm-panel;
  -fx-control-inner-background: -jm-well;
  -fx-text-base-color: -jm-text;
  -fx-text-background-color: -jm-text;
  -fx-accent: -jm-accent;
  -fx-selection-bar: -jm-select;
  -fx-selection-bar-non-focused: -jm-raised;
  -fx-focus-color: -jm-focus;
  -fx-faint-focus-color: transparent;
  -fx-background-color: -jm-canvas;
}
`;
}
fs.writeFileSync(path.join(target, 'javafx', 'jmail-tokens-light.css'), javafx(themes.light));
fs.writeFileSync(path.join(target, 'javafx', 'jmail-tokens-dark.css'), javafx(themes.dark));

// --- tables for DESIGN.md -----------------------------------------------------------------------------------------
const L = themes.light, D = themes.dark;
const r = (a, b) => contrast(a, b).toFixed(1).replace('.', ',');
let md = '### Farbmarken\n\n| Marke | Hell | Dunkel | Rolle |\n| --- | --- | --- | --- |\n';
for (const k of colorKeys) md += `| \`-jm-${kebab(k)}\` | \`${L[k]}\` | \`${D[k]}\` | ${roles[k]} |\n`;
md += `| \`-jm-account-1\` … \`6\` | ${L.accounts.map((c) => '`' + c + '`').join(' ')} | ${D.accounts.map((c) => '`' + c + '`').join(' ')} | Kontomarken |\n`;
md += '\n### Kontraste\n\n| Schrift auf Grund | Hell | Dunkel |\n| --- | --- | --- |\n';
const pairs = [
  ['text', 'panel'], ['text', 'canvas'], ['subtle', 'panel'], ['subtle', 'canvas'], ['muted', 'panel'], ['muted', 'canvas'], ['muted', 'raised'], ['muted', 'select'], ['muted', 'strip'],
  ['accentText', 'panel'], ['accentText', 'canvas'], ['accentText', 'select'], ['onAccent', 'accent'], ['text', 'select'],
  ['warn', 'warnSoft'], ['warnIcon', 'warnSoft'], ['danger', 'dangerSoft'], ['danger', 'panel'], ['onDanger', 'dangerFill'], ['ok', 'okSoft'], ['ok', 'panel'],
  ['paperText', 'paper'], ['paperMuted', 'paper'], ['paperLink', 'paper'], ['flag', 'panel'],
];
for (const [a, b] of pairs) md += `| \`${kebab(a)}\` auf \`${kebab(b)}\` | ${r(L[a], L[b])} : 1 | ${r(D[a], D[b])} : 1 |\n`;
md += '\n### Kontomarken auf panel\n\n| | Hell | Dunkel |\n| --- | --- | --- |\n';
L.accounts.forEach((c, i) => { md += `| ${i + 1} | \`${c}\` ${r(c, L.panel)} : 1 | \`${D.accounts[i]}\` ${r(D.accounts[i], D.panel)} : 1 |\n`; });
md += '\n### Android-Rollen\n\n';
const pcL = mix('#ffffff', L.accent, 0.16), pcD = mix(D.canvas, D.accent, 0.3);
md += `primaryContainer hell ${pcL} (onPc #1d3399: ${r('#1d3399', pcL)}), dunkel ${pcD} (onPc #dbe3ff: ${r('#dbe3ff', pcD)})\n`;
md += `\nSymbole: ${Object.keys(glyphs).length} Glyphen: ${Object.keys(glyphs).join(', ')}\n`;
if (tablesFile) fs.writeFileSync(path.resolve(tablesFile), md);
console.log('exported to', target);
