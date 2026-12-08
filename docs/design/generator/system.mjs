// The foundations as sheets: colours, type and measures, icons, components, accent candidates.
import { e, one, tnum, keycap, button, iconButton, segmented, avatar, dotMark, countBadge, banner, bannerButton, attachmentChip, labelChip, icon, iconFilled, fonts } from './kit.mjs';
import { glyphs } from './icons.mjs';
import { contrast, mix } from './color.mjs';
import { messageRow, treeRow, accountRow, groupRow, recipientChip, tabStrip } from './desktop.mjs';
import { field, radio, checkbox } from './dialogs.mjs';
import { inbox } from './data.mjs';

const sheet = (t, w, minH, inner) =>
  `<div style="width: ${w}px; min-height: ${minH}px; display: flex; flex-direction: column; gap: 28px; padding: 44px 48px 48px 48px; background: ${t.canvas}; color: ${t.text}; font: 13px/1.4 ${fonts.ui}; -webkit-font-smoothing: antialiased">${inner}</div>`;
const title = (t, text, sub) =>
  `<div><h1 style="font-size: 28px; line-height: 1.2; font-weight: 600; letter-spacing: -0.01em">${text}</h1><p style="margin-top: 6px; max-width: 880px; font-size: 14px; color: ${t.subtle}">${sub}</p></div>`;
const cap = (t, text) => `<h3 style="font-size: 11px; font-weight: 600; letter-spacing: 0.05em; text-transform: uppercase; color: ${t.muted}">${text}</h3>`;
const ratio = (a, b) => contrast(a, b).toFixed(1).replace('.', ',') + ' : 1';

// --- Farben -------------------------------------------------------------------------------------------------------

function tokenRow(t, name, value, role, { on } = {}) {
  const sample = on ? `<span style="font-size: 13px; font-weight: 600; color: ${value}">Aa</span>` : '';
  return `<div style="display: flex; align-items: center; gap: 12px; min-height: 44px">
<span aria-hidden="true" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 48px; height: 32px; border-radius: 6px; background: ${on || value}; border: 1px solid ${t.edge}">${sample}</span>
<span style="flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 1px">
<span style="display: flex; align-items: baseline; gap: 10px"><span style="font: 12px ${fonts.mono}; color: ${t.text}">-jm-${name}</span><span style="font: 12px ${fonts.mono}; color: ${t.muted}">${value}</span></span>
<span style="${one} font-size: 12px; color: ${t.subtle}">${role}</span>
</span>
</div>`;
}

function themeBlock(t) {
  const col = (heading, rows) => `<div style="flex: 1 1 380px; min-width: 0; display: flex; flex-direction: column; gap: 2px">${cap(t, heading)}<div style="height: 4px"></div>${rows.join('')}</div>`;
  const accounts = `<div style="display: flex; align-items: center; gap: 12px; min-height: 44px"><span style="flex: none; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 5px 8px; width: 48px; padding: 0 6px; justify-items: center">${t.accounts.map((c) => dotMark(c, 8)).join('')}</span><span style="flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 1px"><span style="font: 12px ${fonts.mono}">-jm-account-1 … 6</span><span style="${one} font: 11.5px ${fonts.mono}; color: ${t.muted}">${t.accounts.join(' ')}</span></span></div>`;
  return `<section style="padding: 22px 24px 20px 24px; background: ${t.canvas}; color: ${t.text}; border: 1px solid ${t.edge}; border-radius: 10px">
<div style="display: flex; align-items: baseline; gap: 12px; margin-bottom: 16px"><h2 style="font-size: 18px; font-weight: 600">${t.label}</h2><span style="font-size: 13px; color: ${t.muted}">Thema ${t.name}</span></div>
<div style="display: flex; flex-wrap: wrap; gap: 20px 36px">
${col('Flächen und Linien', [
    tokenRow(t, 'canvas', t.canvas, 'Fenstergrund: Kopfleiste, Ordnerbaum, Statuszeile'),
    tokenRow(t, 'panel', t.panel, 'Karten: Liste, Lesebereich, Dialoge'),
    tokenRow(t, 'well', t.well, 'Vertieft: Eingabefelder, Tisch unter dem Papier'),
    tokenRow(t, 'raised', t.raised, 'Erhaben: Schaltflächen, Marken, Avatare'),
    tokenRow(t, 'strip', t.strip, 'Leisten: Tabs, Gruppenzeilen, Formatleiste'),
    tokenRow(t, 'hover', t.hover, 'Zeile unter dem Mauszeiger'),
    tokenRow(t, 'select', t.select, 'Gewählte Zeile, gewähltes Segment'),
    tokenRow(t, 'edge', t.edge, 'Rahmen von Karten und Feldern'),
    tokenRow(t, 'line', t.line, 'Haarlinien zwischen Zeilen'),
  ])}
${col('Text und Akzent', [
    tokenRow(t, 'text', t.text, `Haupttext · ${ratio(t.text, t.panel)} auf panel`, { on: t.panel }),
    tokenRow(t, 'subtle', t.subtle, `Zweitrangig · ${ratio(t.subtle, t.panel)} auf panel`, { on: t.panel }),
    tokenRow(t, 'muted', t.muted, `Vorschau, Datum · ${ratio(t.muted, t.panel)} auf panel, ${ratio(t.muted, t.canvas)} auf canvas`, { on: t.panel }),
    tokenRow(t, 'accent', t.accent, 'Tinte: Hauptaktion, Ungelesen-Punkt, Tab-Strich'),
    tokenRow(t, 'on-accent', t.onAccent, `Schrift auf Tinte · ${ratio(t.onAccent, t.accent)}`, { on: t.accent }),
    tokenRow(t, 'accent-text', t.accentText, `Tinte als Schrift und Symbol · ${ratio(t.accentText, t.panel)} auf panel`, { on: t.panel }),
    tokenRow(t, 'select-edge', t.selectEdge, 'Rahmen des Bereichs mit dem Fokus'),
    tokenRow(t, 'focus', t.focus, 'Fokusring: 1 px Rahmen und 2 px Schein'),
    tokenRow(t, 'flag', t.flag, 'Markierte Nachricht (Fahne)'),
  ])}
${col('Signale, Konten, Papier', [
    tokenRow(t, 'warn', t.warn, `Hinweis · ${ratio(t.warn, t.warnSoft)} auf warn-soft`, { on: t.warnSoft }),
    tokenRow(t, 'warn-soft', t.warnSoft, `Leiste „Externe Inhalte“, Rahmen ${t.warnEdge}`),
    tokenRow(t, 'danger', t.danger, `Gefahr · ${ratio(t.danger, t.dangerSoft)} auf danger-soft`, { on: t.dangerSoft }),
    tokenRow(t, 'danger-soft', t.dangerSoft, `Warnung in Dialogen, Rahmen ${t.dangerEdge}`),
    tokenRow(t, 'ok', t.ok, `In Ordnung · ${ratio(t.ok, t.okSoft)} auf ok-soft`, { on: t.okSoft }),
    tokenRow(t, 'ok-soft', t.okSoft, `Wischfläche „Archivieren“, Rahmen ${t.okEdge}`),
    accounts,
    tokenRow(t, 'paper', t.paper, t.id === 'dark' ? 'HTML-Post, gedimmt: Weiß mit 94 % Helligkeit' : 'HTML-Post und Zitate'),
    tokenRow(t, 'paper-text', t.paperText, `Grundschrift der Hülle · ${ratio(t.paperText, t.paper)}`, { on: t.paper }),
  ])}
</div>
</section>`;
}

export function screenColors(_t, themes) {
  const t = themes.light;
  return sheet(t, 1440, 1240, `${title(t, 'Farben', 'Eine Sprache, zwei Themen. Die Namen folgen den Farbmarken von JCommander (-jc-…) und heißen hier -jm-…; die Grautöne sind dieselbe Familie, der Akzent ist Tinte statt Messing. Die Kontraste sind gerechnet (WCAG 2), jede Schrift liegt über 4,5 : 1.')}
${themeBlock(themes.light)}
${themeBlock(themes.dark)}`);
}

// --- Schrift, Maße, Symbole ---------------------------------------------------------------------------------------

export function screenType(_t, themes) {
  const t = themes.light;
  const card = (heading, inner, flex = '1 1 400px') => `<section style="flex: ${flex}; min-width: 0; padding: 20px 22px; background: ${t.panel}; border: 1px solid ${t.edge}; border-radius: 8px"><h2 style="font-size: 15px; font-weight: 600; margin-bottom: 14px">${heading}</h2>${inner}</section>`;
  const spec = (style, sample, note) => `<div style="display: flex; align-items: baseline; gap: 14px; padding: 7px 0; border-bottom: 1px solid ${t.line}"><span style="flex: 1; min-width: 0; ${one} ${style}">${sample}</span><span style="flex: none; font: 11.5px ${fonts.mono}; color: ${t.muted}">${note}</span></div>`;
  const bar = (n) => `<div style="display: flex; flex-direction: column; align-items: center; gap: 6px"><span aria-hidden="true" style="width: ${n}px; height: 28px; background: ${t.select}; border: 1px solid ${t.selectEdge}"></span><span style="font: 11.5px ${fonts.mono}; color: ${t.muted}">${n}</span></div>`;
  const rad = (n, label) => `<div style="display: flex; flex-direction: column; align-items: center; gap: 6px"><span aria-hidden="true" style="width: 44px; height: 44px; border-radius: ${n}px; background: ${t.raised}; border: 1px solid ${t.edge}"></span><span style="font: 11.5px ${fonts.mono}; color: ${t.muted}">${label}</span></div>`;
  const measure = (label, value) => `<div style="display: flex; align-items: baseline; gap: 10px; padding: 5px 0; border-bottom: 1px solid ${t.line}"><span style="flex: 1; min-width: 0">${label}</span><span style="flex: none; font: 12px ${fonts.mono}; color: ${t.muted}">${value}</span></div>`;
  const glyphCell = (name) => `<div style="display: flex; flex-direction: column; align-items: center; gap: 5px; width: 78px; padding: 8px 0 6px 0">${icon(name, { size: 20, color: t.subtle })}<span style="max-width: 76px; ${one} font-size: 10.5px; color: ${t.muted}">${name}</span></div>`;
  return sheet(t, 1440, 1240, `${title(t, 'Schrift, Maße, Symbole', 'Jede Plattform spricht mit ihrer eigenen Schrift; geteilt sind Größenstufen, Gewichte und der Symbolsatz. Zwei Gewichte genügen: normal und halbfett.')}
<div style="display: flex; flex-wrap: wrap; gap: 20px">
${card('Desktop: Segoe UI', `
${spec(`font: 600 18px/1.3 ${fonts.ui}`, 'Angebot Solaranlage: Rückfragen', '18 / 600 · Betreff')}
${spec(`font: 600 15px/1.3 ${fonts.ui}`, 'Gemeinsamer Eingang', '15 / 600 · Titel')}
${spec(`font: 400 13px/1.4 ${fonts.ui}`, 'Grundschrift für Listen, Felder, Schaltflächen', '13 / 400 · Grundschrift')}
${spec(`font: 600 13px/1.4 ${fonts.ui}`, 'Ungelesen, gewählt, betont', '13 / 600')}
${spec(`font: 400 12px/1.4 ${fonts.ui}; color: ${t.muted}`, 'Vorschau, Datum, Hilfetext', '12 / 400')}
${spec(`font: 600 11px/1.4 ${fonts.ui}; letter-spacing: 0.05em; text-transform: uppercase; color: ${t.muted}`, 'Alle Konten', '11 / 600 · Rubrik')}
${spec(`font: 400 12px/1.4 ${fonts.mono}`, 'imap.example.org : 993', '12 · Cascadia Mono')}
${spec(`font: 400 14px/1.55 ${fonts.ui}`, 'Hülle für Post: Text einer Nachricht', '14 / 1,55 · im Web-Bereich')}`)}
${card('Android: Roboto', `
${spec(`font: 400 22px/28px ${fonts.android}`, 'Postfächer', '22 / 28 · Titel')}
${spec(`font: 500 16px/24px ${fonts.android}`, 'Lena Brandt', '16 / 24 / 500 · ungelesen')}
${spec(`font: 400 16px/24px ${fonts.android}`, 'Text beim Schreiben, Absender', '16 / 24')}
${spec(`font: 400 14px/20px ${fonts.android}`, 'Betreff, Vorschau, Leisten', '14 / 20')}
${spec(`font: 500 14px/20px ${fonts.android}`, 'Schaltflächen und Filter', '14 / 20 / 500')}
${spec(`font: 400 12px/16px ${fonts.android}; color: ${t.muted}`, 'Datum, Zähler, Adressen', '12 / 16')}`, '1 1 340px')}
${card('iOS: SF Pro', `
${spec(`font: 700 34px/41px ${fonts.ios}; letter-spacing: -0.02em`, 'Postfächer', '34 / 41 / 700')}
${spec(`font: 700 22px/28px ${fonts.ios}; letter-spacing: -0.02em`, 'Betreff der Nachricht', '22 / 28 / 700')}
${spec(`font: 600 17px/22px ${fonts.ios}`, 'Lena Brandt', '17 / 22 / 600 · ungelesen')}
${spec(`font: 400 17px/22px ${fonts.ios}`, 'Zeilen, Text beim Schreiben', '17 / 22')}
${spec(`font: 400 15px/20px ${fonts.ios}; color: ${t.subtle}`, 'Betreff und Vorschau in der Liste', '15 / 20')}
${spec(`font: 400 13px/18px ${fonts.ios}; color: ${t.muted}`, 'Rubriken, Datum, Fußnoten', '13 / 18')}`, '1 1 340px')}
</div>
<div style="display: flex; flex-wrap: wrap; gap: 20px">
${card('Maße am Desktop', `
<div style="display: flex; flex-wrap: wrap; gap: 28px 40px">
<div style="flex: 0 1 240px; min-width: 0">${cap(t, 'Abstände: Raster von 4')}<div style="display: flex; align-items: flex-end; gap: 14px; margin-top: 12px">${[4, 8, 12, 16, 20, 24].map(bar).join('')}</div>
<div style="height: 22px"></div>${cap(t, 'Rundungen')}<div style="display: flex; align-items: flex-end; gap: 16px; margin-top: 12px">${rad(4, '4 Zeile')}${rad(6, '6 Feld')}${rad(8, '8 Karte')}${rad(22, 'Marke')}</div></div>
<div style="flex: 1 1 330px; min-width: 0">${cap(t, 'Höhen und Breiten')}<div style="margin-top: 8px">
${measure('Kopfleiste', '40')}${measure('Tab-Leiste, Werkzeugzeile', '36 / 40')}${measure('Schaltfläche, Feld', '30 / 32')}${measure('Ordnerzeile', '30')}${measure('Nachricht: drei, zwei Zeilen, Tabelle', '72 / 50 / 28')}${measure('Statuszeile', '28')}${measure('Ordnerbaum, Liste, Lesebereich', '236 / 384 / ab 480')}${measure('Fenster: kleinstes, Vorgabe', '1024 × 640 / 1280 × 800')}
</div></div>
</div>`, '1 1 600px')}
${card('Symbole: 16er-Raster, Strich 1,5, runde Enden', `<div style="display: flex; flex-wrap: wrap; gap: 0">${Object.keys(glyphs).map(glyphCell).join('')}</div>`, '1 1 560px')}
</div>`);
}

// --- Komponenten --------------------------------------------------------------------------------------------------

export function screenComponents(t) {
  const card = (heading, inner, flex = '1 1 420px') => `<section style="flex: ${flex}; min-width: 0; padding: 18px 20px 20px 20px; background: ${t.panel}; border: 1px solid ${t.edge}; border-radius: 8px"><h2 style="font-size: 15px; font-weight: 600; margin-bottom: 14px">${heading}</h2>${inner}</section>`;
  const line = (label, inner) => `<div style="display: flex; align-items: center; flex-wrap: wrap; gap: 8px 10px; padding: 7px 0"><span style="flex: none; width: 96px; font-size: 12px; color: ${t.muted}">${label}</span>${inner}</div>`;
  const state = (text) => `<span style="font-size: 11.5px; color: ${t.muted}">${text}</span>`;
  const cell = (inner) => `<span style="flex: none; display: inline-flex; width: 112px">${inner}</span>`;
  const empty = (ic2, head, text) => `<div style="display: flex; flex-direction: column; align-items: center; gap: 6px; padding: 22px 16px; border: 1px dashed ${t.edge}; border-radius: 6px; text-align: center">${icon(ic2, { size: 28, color: t.muted, stroke: 1.2 })}<div style="font-weight: 600">${head}</div><div style="max-width: 300px; font-size: 12px; color: ${t.muted}">${text}</div></div>`;
  const sw = (on) => `<span aria-hidden="true" style="flex: none; display: inline-flex; align-items: center; width: 30px; height: 18px; padding: 2px; border-radius: 9px; background: ${on ? t.accent : t.edge}; justify-content: ${on ? 'flex-end' : 'flex-start'}"><span style="width: 14px; height: 14px; border-radius: 50%; background: ${on ? t.onAccent : t.panel}"></span></span>`;
  const mails = inbox.filter((m) => !m.group);
  const placeholderRow = `<li style="display: flex; padding: 8px 12px 9px 0; border-bottom: 1px solid ${t.line}"><span style="flex: none; width: 26px"></span><span style="flex: 1; display: flex; flex-direction: column; gap: 8px; padding: 4px 0 5px 0"><span style="width: 38%; height: 10px; border-radius: 3px; background: ${t.raised}"></span><span style="width: 72%; height: 10px; border-radius: 3px; background: ${t.raised}"></span><span style="width: 90%; height: 9px; border-radius: 3px; background: ${t.strip}"></span></span></li>`;
  const hoverRow = messageRow(t, mails[3]).replace(`background: ${t.panel}; box-shadow`, `background: ${t.hover}; box-shadow`);
  const idleSelected = messageRow(t, mails[4], { selected: true }).replace(`background: ${t.select}; box-shadow: inset 2px 0 0 ${t.accent}`, `background: ${t.raised}; box-shadow: inset 2px 0 0 transparent`);
  const twoLine = (m, unread = false) => `<li><button type="button" style="display: flex; width: 100%; padding: 6px 12px 7px 0; border: 0; border-bottom: 1px solid ${t.line}; background: ${t.panel}; color: ${t.text}; text-align: left"><span style="flex: none; display: flex; justify-content: center; width: 26px; padding-top: 5px">${unread ? dotMark(t.accent, 8) : ''}</span><span style="flex: 1; min-width: 0; display: flex; flex-direction: column"><span style="display: flex; align-items: center; gap: 7px"><span style="flex: 1; min-width: 0; ${one} font-weight: ${unread ? 600 : 400}">${e(m.from)}</span><span style="flex: none; font-size: 12px; color: ${unread ? t.accentText : t.muted}; font-weight: ${unread ? 600 : 400}; ${tnum}">${m.date}</span></span><span style="${one} color: ${t.subtle}"><span style="color: ${unread ? t.text : t.subtle}; font-weight: ${unread ? 600 : 400}">${e(m.subject)}</span><span style="color: ${t.muted}; font-size: 12px"> · ${e(m.preview)}</span></span></span></button></li>`;
  const th = (text, w, align = 'left') => `<span style="flex: ${w}; min-width: 0; ${one} text-align: ${align}; font-size: 11px; font-weight: 600; color: ${t.muted}">${text}</span>`;
  const tr = (m, unread = false, sel = false) => `<li><button type="button" style="display: flex; align-items: center; gap: 10px; width: 100%; height: 28px; padding: 0 12px 0 0; border: 0; border-bottom: 1px solid ${t.line}; background: ${sel ? t.select : t.panel}; box-shadow: inset 2px 0 0 ${sel ? t.accent : 'transparent'}; color: ${t.text}; text-align: left; font-size: 12.5px"><span style="flex: none; display: flex; justify-content: center; width: 26px">${unread ? dotMark(t.accent, 7) : ''}</span><span style="flex: 0 0 150px; min-width: 0; ${one} font-weight: ${unread ? 600 : 400}">${e(m.from)}</span><span style="flex: 1; min-width: 0; ${one} font-weight: ${unread ? 600 : 400}; color: ${unread ? t.text : t.subtle}">${e(m.subject)}</span><span style="flex: none; width: 16px">${m.attach ? icon('clip', { size: 13, color: t.muted }) : ''}</span><span style="flex: 0 0 48px; text-align: right; font-size: 12px; color: ${t.muted}; ${tnum}">${m.date}</span></button></li>`;
  const toast = `<div style="display: inline-flex; align-items: center; gap: 12px; height: 40px; padding: 0 6px 0 14px; background: ${t.id === 'dark' ? t.raised : t.text}; color: ${t.id === 'dark' ? t.text : t.panel}; border: 1px solid ${t.id === 'dark' ? t.edge : t.text}; border-radius: 8px; box-shadow: 0 8px 24px ${t.shadow}">${icon('archive', { size: 16 })}<span>3 Nachrichten archiviert</span><button type="button" style="height: 28px; padding: 0 10px; border: 0; border-radius: 6px; background: transparent; color: ${t.id === 'dark' ? t.accentText : '#b9c6ff'}; font-weight: 600">Rückgängig</button>${keycap(t, 'Strg+Z')}</div>`;
  const progress = `<div style="flex: 1 1 200px; max-width: 280px; height: 4px; border-radius: 2px; background: ${t.raised}; overflow: hidden"><div style="width: 42%; height: 100%; background: ${t.accent}"></div></div>`;
  const drop = treeRow(t, { ic: 'archive', label: 'Archiv' }).replace('border: 1px solid transparent;', `border: 1px solid ${t.accent};`).replace('background: transparent;', `background: ${t.select};`);
  const hoverTree = treeRow(t, { ic: 'sent', label: 'Gesendet' }).replace('background: transparent;', `background: ${t.hover};`);
  const st = (ic2, text, color) => `<span style="flex: none; display: inline-flex; align-items: center; gap: 5px; font-size: 11.5px; color: ${color}">${icon(ic2, { size: 13, color })}${text}</span>`;
  return sheet(t, 1440, 1560, `${title(t, 'Komponenten', 'Die Bausteine des Desktops mit ihren Zuständen. Gewählt heißt überall dasselbe: Tönung in Tinte und ein Strich von 2 px am linken Rand, wie in JCommander.')}
<div style="display: flex; flex-wrap: wrap; gap: 20px">
${card('Schaltflächen', `
${line('', [state('Ruhe'), state('Maus darüber'), state('Fokus'), state('gesperrt')].map(cell).join(''))}
${line('Hauptaktion', [button(t, 'Senden', { kind: 'primary', ic: 'send' }), button(t, 'Senden', { kind: 'primary', ic: 'send', state: 'hover' }), button(t, 'Senden', { kind: 'primary', ic: 'send', focus: true }), button(t, 'Senden', { kind: 'primary', ic: 'send', disabled: true })].map(cell).join(''))}
${line('Standard', [button(t, 'Abbrechen'), button(t, 'Abbrechen', { state: 'hover' }), button(t, 'Abbrechen', { focus: true }), button(t, 'Abbrechen', { disabled: true })].map(cell).join(''))}
${line('Still', button(t, 'Verwerfen', { kind: 'ghost' }) + button(t, 'Verwerfen', { kind: 'ghost', state: 'hover' }) + button(t, 'Von Hand ändern', { kind: 'link' }))}
${line('Gefahr', button(t, 'Endgültig löschen', { kind: 'danger', ic: 'trash' }))}
${line('Mit Taste', button(t, 'Neue Nachricht', { kind: 'primary', ic: 'compose', key: 'Strg+N' }) + button(t, 'Suchen', { ic: 'search', key: 'Strg+K' }))}
${line('Symbol', iconButton(t, 'archive', 'Archivieren') + iconButton(t, 'archive', 'Archivieren', { state: 'hover' }) + iconButton(t, 'listBullet', 'Aufzählung', { active: true }) + iconButton(t, 'flag', 'Markiert', { filled: true, color: t.flag }) + keycap(t, 'Strg+Umschalt+P'))}`)}
${card('Eingabe und Auswahl', `
<div style="display: flex; flex-wrap: wrap; gap: 12px 16px">
<div style="flex: 1 1 180px">${field(t, 'k-name', 'Name des Kontos', 'Privat')}</div>
<div style="flex: 1 1 180px">${field(t, 'k-host', 'Server', 'imap.example.org', { focus: true })}</div>
<div style="flex: 1 1 180px"><div style="display: flex; flex-direction: column; gap: 4px"><label for="k-port" style="font-size: 12px; color: ${t.subtle}">Port</label><input id="k-port" type="text" value="99x3" style="width: 100%; height: 32px; padding: 0 10px; background: ${t.well}; border: 1px solid ${t.danger}; border-radius: 6px; outline: 0; font-size: 13px; color: ${t.text}"><span style="display: inline-flex; align-items: center; gap: 5px; font-size: 12px; color: ${t.danger}">${icon('warning', { size: 13 })}Der Port ist eine Zahl von 1 bis 65535.</span></div></div>
</div>
<div style="height: 8px"></div>
${line('Segmente', segmented(t, ['Alle', 'Ungelesen', 'Markiert'], 0) + segmented(t, ['System', 'Hell', 'Dunkel'], 2, { height: 30 }))}
${line('Schalter', checkbox(t, true, 'gewählt', 'k-c1') + checkbox(t, false, 'offen', 'k-c2') + `<span style="display: inline-flex; align-items: center; gap: 8px">${radio(t, true)}eines</span><span style="display: inline-flex; align-items: center; gap: 8px">${radio(t, false)}von mehreren</span>` + sw(true) + sw(false))}
${line('Tasten', keycap(t, 'E') + keycap(t, 'Entf') + keycap(t, 'Strg+Enter') + keycap(t, 'F5'))}
${line('Auswahl', `<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 8px; width: 170px; height: 30px; padding: 0 9px 0 10px; border: 1px solid ${t.edge}; border-radius: 6px; background: ${t.raised}; color: ${t.text}; font-size: 13px; text-align: left"><span style="flex: 1">Neueste zuerst</span>${icon('chevronDown', { size: 10, stroke: 1.8, color: t.muted })}</button><label style="flex: 1 1 200px; display: flex; align-items: center; gap: 8px; height: 30px; padding: 0 6px 0 10px; background: ${t.well}; border: 1px solid ${t.edge}; border-radius: 6px; color: ${t.muted}">${icon('search', { size: 15 })}<input type="search" aria-label="Suchen" placeholder="In allen Konten suchen" style="flex: 1; min-width: 0; height: 24px; padding: 0; border: 0; outline: 0; background: transparent; font-size: 13px; color: ${t.text}">${keycap(t, 'Strg+K')}</label>`)}`)}
</div>
<div style="display: flex; flex-wrap: wrap; gap: 20px">
${card('Nachrichten: drei Zeilen', `<ul style="border: 1px solid ${t.line}; border-radius: 6px; overflow: hidden">
${groupRow(t, 'Heute')}
${messageRow(t, mails[0], { selected: true })}
${messageRow(t, mails[1])}
${hoverRow}
${idleSelected}
${placeholderRow}
</ul>
<div style="display: flex; flex-wrap: wrap; gap: 4px 16px; margin-top: 10px">${state('1 gewählt, Liste hat den Fokus')}${state('2 ungelesen')}${state('3 Maus darüber')}${state('4 gewählt ohne Fokus')}${state('5 lädt noch')}</div>`, '1 1 420px')}
${card('Nachrichten: zwei Zeilen und Tabelle', `<ul style="border: 1px solid ${t.line}; border-radius: 6px; overflow: hidden">
${twoLine(mails[1], true)}${twoLine(mails[3])}
</ul>
<div style="height: 14px"></div>
<div style="border: 1px solid ${t.line}; border-radius: 6px; overflow: hidden">
<div style="display: flex; align-items: center; gap: 10px; height: 26px; padding: 0 12px 0 26px; background: ${t.strip}; border-bottom: 1px solid ${t.line}">${th('Von', '0 0 150px')}${th('Betreff', '1')}<span style="flex: none; width: 16px"></span>${th('Datum ↓', '0 0 48px', 'right')}</div>
<ul>${tr(mails[0], false, true)}${tr(mails[1], true)}${tr(mails[2], true)}${tr(mails[3])}${tr(mails[4])}</ul>
</div>
<div style="height: 14px"></div>
${empty('inbox', 'Hier ist alles erledigt', 'Neue Post erscheint von selbst. Mit F5 gleichst du sofort ab.')}`, '1 1 420px')}
${card('Ordner und Konten', `<ul style="display: flex; flex-direction: column; gap: 1px; padding: 6px; background: ${t.canvas}; border: 1px solid ${t.line}; border-radius: 6px">
${treeRow(t, { ic: 'layers', label: 'Gemeinsamer Eingang', count: 5, strong: true, selected: true })}
${treeRow(t, { ic: 'inbox', label: 'Posteingang', count: 3, strong: true })}
${hoverTree}
${drop}
${accountRow(t, { name: 'Privat', color: t.accounts[0], status: st('check', 'verbunden', t.ok) }).replace('margin-top: 10px', 'margin-top: 4px')}
${accountRow(t, { name: 'Arbeit', color: t.accounts[1], status: st('sync', 'gleicht ab', t.muted) }).replace('margin-top: 10px', 'margin-top: 0')}
${accountRow(t, { name: 'Verein', color: t.accounts[2], status: st('warning', 'Anmeldung nötig', t.warn) }).replace('margin-top: 10px', 'margin-top: 0')}
${accountRow(t, { name: 'Alt', color: t.accounts[3], status: st('cloudOff', 'ohne Netz', t.muted) }).replace('margin-top: 10px', 'margin-top: 0')}
</ul>
<div style="display: flex; flex-wrap: wrap; gap: 4px 16px; margin-top: 10px">${state('1 gewählt')}${state('2 mit Ungelesenem')}${state('3 Maus darüber')}${state('4 Ziel beim Ziehen')}</div>`, '1 1 300px')}
</div>
<div style="display: flex; flex-wrap: wrap; gap: 20px">
${card('Leisten über der Nachricht', `<div style="display: flex; flex-direction: column; gap: 10px">
${banner(t, 'warn', 'shield', 'Externe Inhalte wurden blockiert.', bannerButton(t, 'warn', 'Einmal anzeigen') + bannerButton(t, 'warn', 'Absender vertrauen'))}
${banner(t, 'danger', 'warning', 'Diese Nachricht ließ sich nicht senden: Der Server lehnt den Empfänger ab.', bannerButton(t, 'danger', 'Bearbeiten'))}
${banner(t, 'info', 'info', 'Ohne Netz. Deine Änderungen warten im Postausgang.', bannerButton(t, 'info', 'Erneut verbinden'))}
${banner(t, 'ok', 'shieldCheck', 'Externe Inhalte von solarkontor-nordlicht.example werden künftig gezeigt.', bannerButton(t, 'ok', 'Zurücknehmen'))}
</div>
<div style="height: 14px"></div>
${empty('mail', 'Keine Nachricht gewählt', 'Wähle links eine Nachricht. Mit J und K gehst du durch die Liste, Enter öffnet sie.')}`, '1 1 520px')}
${card('Marken, Tabs, Rückmeldung', `
${line('Empfänger', recipientChip(t, 'JR', 'Jonas Richter') + recipientChip(t, '?', 'lena.brandt@werkstatt', { invalid: true }))}
${line('Anhänge', attachmentChip(t, 'PDF', 'Angebot_v2.pdf', '248 KB') + attachmentChip(t, 'EXE', 'Rechnung.pdf.exe', '1,4 MB', { warn: true }))}
${line('Marken', labelChip(t, 'Privat', { color: t.accounts[0] }) + labelChip(t, 'Posteingang') + countBadge(t, 5, { strong: true }) + countBadge(t, 12) + dotMark(t.accent, 8) + iconFilled('flag', { size: 14, color: t.flag }) + avatar(t, 'JR', 28) + avatar(t, 'AB', 28, { bg: t.select, fg: t.accentText }))}
<div style="margin: 6px 0 8px 0; border: 1px solid ${t.line}; border-radius: 8px; overflow: hidden">${tabStrip(t, [{ ic: 'mail', label: 'Lesen', closable: false }, { ic: 'pen', label: 'Re: Angebot Solaranlage', active: true }, { ic: 'globe', label: 'Förderrechner', dirty: false }])}</div>
${line('Hinweis', toast)}
${line('Abgleich', `<span style="display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: ${t.muted}">${icon('sync', { size: 13 })}Archiv · 1.240 von 5.300</span>` + progress)}`, '1 1 520px')}
</div>`);
}

// --- Akzent-Varianten ---------------------------------------------------------------------------------------------

function accentTheme(t, a) {
  const select = mix(t.panel, a.accent, t.id === 'dark' ? 0.16 : 0.1);
  return { ...t, accent: a.accent, accentHover: a.accent, accentText: a.text, onAccent: a.on, select: a.select || select, selectEdge: a.edge || mix(t.panel, a.accent, t.id === 'dark' ? 0.36 : 0.3), focus: a.accent };
}

export function screenAccents(_t, themes) {
  const base = themes.light;
  const mails = inbox.filter((m) => !m.group);
  const options = [
    { name: 'A · Tintenblau', note: 'im Entwurf',
      light: { accent: themes.light.accent, text: themes.light.accentText, on: '#ffffff', select: themes.light.select, edge: themes.light.selectEdge },
      dark: { accent: themes.dark.accent, text: themes.dark.accentText, on: '#101114', select: themes.dark.select, edge: themes.dark.selectEdge } },
    { name: 'B · Messing', note: 'wie JCommander',
      light: { accent: '#966626', text: '#7d531b', on: '#ffffff', select: '#f6ecdc', edge: '#dcc39c' },
      dark: { accent: '#e0bb84', text: '#e0bb84', on: '#201b15', select: '#3d362c', edge: '#877153' } },
    { name: 'C · Petrol', note: 'kühl',
      light: { accent: '#006a75', text: '#00636d', on: '#ffffff' },
      dark: { accent: '#71cfd9', text: '#8ad8e0', on: '#101114' } },
    { name: 'D · Violett', note: 'eigen',
      light: { accent: '#7238a5', text: '#6b359b', on: '#ffffff' },
      dark: { accent: '#cbafed', text: '#d4bcf0', on: '#101114' } },
  ];
  const specimen = (t0, a) => {
    const t = accentTheme(t0, a);
    return `<div style="padding: 12px; background: ${t.canvas}; color: ${t.text}; border: 1px solid ${t.edge}; border-radius: 8px">
<div style="display: flex; align-items: center; gap: 8px; margin-bottom: 10px">${button(t, 'Neue Nachricht', { kind: 'primary', ic: 'compose', height: 32 })}<span style="flex: 1"></span>${segmented(t, ['Alle', 'Ungelesen'], 0)}</div>
<ul style="background: ${t.panel}; border: 1px solid ${t.selectEdge}; border-radius: 8px; overflow: hidden">
${messageRow(t, mails[0], { selected: true })}
${messageRow(t, mails[1])}
</ul>
<div style="display: flex; align-items: center; flex-wrap: wrap; gap: 10px; margin-top: 10px">
<ul style="flex: 1 1 150px; min-width: 0">${treeRow(t, { ic: 'inbox', label: 'Posteingang', count: 3, strong: true, selected: true })}</ul>
${banner(t, 'warn', 'shield', 'Externe Inhalte wurden blockiert.').replace('min-height: 40px', 'flex: 1 1 200px; min-height: 32px; border-radius: 6px; border: 1px solid ' + t.warnEdge)}
</div>
</div>`;
  };
  const column = (o) => `<section style="flex: 1 1 300px; min-width: 0; display: flex; flex-direction: column; gap: 12px">
<div><h2 style="font-size: 16px; font-weight: 600">${o.name}</h2><div style="display: flex; align-items: baseline; gap: 10px; margin-top: 2px; font-size: 12px; color: ${base.muted}"><span>${o.note}</span><span style="flex: 1"></span><span style="font: 11.5px ${fonts.mono}">hell ${o.light.accent} · dunkel ${o.dark.accent}</span></div></div>
${specimen(themes.light, o.light)}
${specimen(themes.dark, o.dark)}
</section>`;
  return sheet(base, 1440, 880, `${title(base, 'Akzent-Varianten', 'Derselbe Ausschnitt in vier Akzentfarben, jeweils hell und dunkel: Hauptaktion, gewählte und ungelesene Nachricht, gewählter Ordner, daneben die gelbe Warnleiste.')}
<div style="display: flex; flex-wrap: wrap; gap: 24px">
${options.map(column).join('\n')}
</div>`).replace('gap: 28px; padding: 44px 48px 48px 48px', 'gap: 24px; padding: 40px 36px 44px 36px');
}
