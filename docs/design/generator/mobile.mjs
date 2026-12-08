// Android and iOS: the same view models as the desktop, each in the idiom of its platform (ARCHITECTURE 12.8).
// Phone frames are 390 x 844; the system's status bar and keyboard are not drawn, their room stays free.
import { e, one, tnum, icon, iconFilled, fonts } from './kit.mjs';
import { mix } from './color.mjs';
import { inbox } from './data.mjs';

const ic = (name, size, color, extra = {}) => icon(name, { size, color, stroke: 1.3, ...extra });
const mails = inbox.filter((m) => !m.group);

const dot = (color, size = 8) => `<span aria-hidden="true" style="flex: none; width: ${size}px; height: ${size}px; border-radius: 50%; background: ${color}"></span>`;

function phonePaper(t, { size = 15 } = {}) {
  const cell = `padding: 6px 10px 6px 0; border-bottom: 1px solid ${t.paperLine};`;
  return `<article id="mail" style="background: ${t.paper}; color: ${t.paperText}; padding: 16px 16px 20px 16px; font: ${size}px/1.5 ${fonts.ui}">
<div style="display: flex; align-items: center; gap: 10px; padding-bottom: 10px; border-bottom: 3px solid #1f1f1f">
<span style="flex: none; display: inline-flex; align-items: center; gap: 5px; height: 30px; padding: 0 8px; border: 1px dashed #b9b9b9; color: #6a6a6a; font-size: 11px; background: rgba(0,0,0,0.03)">${icon('imageOff', { size: 13, color: '#7a7a7a' })}Logo</span>
<span style="font: 700 18px/1.2 ${fonts.mailSerif}; color: #7a2d24">Solarkontor Nordlicht</span>
</div>
<p style="margin-top: 12px">Hallo Frau Beispiel,</p>
<p style="margin-top: 8px">anbei das überarbeitete Angebot mit dem größeren Speicher. Die wichtigsten Änderungen:</p>
<table style="margin-top: 8px; border-collapse: collapse; width: 100%; font-size: ${size - 1}px"><tbody><tr><td style="${cell}">Speicher</td><td style="${cell} color: ${t.paperMuted}">7,5 kWh</td><td style="${cell} font-weight: 600">10 kWh</td></tr><tr><td style="${cell}">Montage</td><td style="${cell} color: ${t.paperMuted}">KW 9</td><td style="${cell} font-weight: 600">KW 7</td></tr></tbody></table>
<p style="margin-top: 10px">Die Förderung der Stadt können Sie mit unserem Rechner abschätzen: <a href="#mail" style="color: ${t.paperLink}">Förderrechner öffnen</a>.</p>
</article>`;
}

// =================================================================================================================
// Android: Material 3 with JMail's colours
// =================================================================================================================

function md(t) {
  const light = t.id === 'light';
  return {
    bg: light ? '#ffffff' : t.canvas,
    cont: light ? t.well : t.panel,
    contHigh: t.raised,
    on: t.text, onVar: t.subtle, quiet: t.muted, outline: t.edge, line: t.line,
    primary: t.accent, onPrimary: t.onAccent, primaryText: t.accentText,
    pc: light ? mix('#ffffff', t.accent, 0.16) : mix(t.canvas, t.accent, 0.3),
    onPc: light ? '#1d3399' : '#dbe3ff',
    font: fonts.android,
  };
}

function aRoot(t, inner, { fab = '' } = {}) {
  const m = md(t);
  return `<div style="position: relative; width: 390px; height: 844px; overflow: hidden; display: flex; flex-direction: column; background: ${m.bg}; color: ${m.on}; font: 14px/20px ${m.font}; -webkit-font-smoothing: antialiased">
<div aria-hidden="true" style="flex: none; height: 28px"></div>
${inner}
<div aria-hidden="true" style="flex: none; height: 24px; background: ${m.bg}"></div>
${fab}
</div>`;
}

const aIconBtn = (t, name, label, color) =>
  `<button type="button" aria-label="${label}" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 48px; height: 48px; padding: 0; border: 0; border-radius: 24px; background: transparent; color: ${color || md(t).onVar}">${ic(name, 24, color || md(t).onVar)}</button>`;

function aAvatar(t, initials, size = 40, tint = false) {
  const m = md(t);
  return `<span aria-hidden="true" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: ${size}px; height: ${size}px; border-radius: 50%; background: ${tint ? m.pc : m.contHigh}; color: ${tint ? m.onPc : m.onVar}; font-size: ${Math.round(size * 0.38)}px; font-weight: 500">${initials}</span>`;
}

function aChip(t, text, { on = false, lead = '' } = {}) {
  const m = md(t);
  return `<button type="button" aria-pressed="${on}" style="flex: none; display: inline-flex; align-items: center; gap: 6px; height: 32px; padding: 0 ${on ? 12 : 14}px 0 ${on || lead ? 8 : 14}px; border: 1px solid ${on ? 'transparent' : m.outline}; border-radius: 8px; background: ${on ? m.pc : 'transparent'}; color: ${on ? m.onPc : m.onVar}; font: 500 14px/20px ${m.font}; white-space: nowrap">${on ? ic('check', 16, m.onPc, { stroke: 1.8 }) : lead}${text}</button>`;
}

export function androidFolders(t) {
  const m = md(t);
  const row = (name, label, count = '', { strong = false, depth = 0 } = {}) =>
    `<li><button type="button" style="display: flex; align-items: center; gap: 16px; width: 100%; height: 52px; padding: 0 20px 0 ${16 + depth * 24}px; border: 0; background: transparent; color: ${m.on}; text-align: left">${ic(name, 22, m.onVar)}<span style="flex: 1; min-width: 0; ${one} font: ${strong ? 500 : 400} 16px/24px ${m.font}">${label}</span>${count ? `<span style="flex: none; font: 500 14px/20px ${m.font}; color: ${strong ? m.primaryText : m.quiet}; ${tnum}">${count}</span>` : ''}</button></li>`;
  const head = (color, name, address, state = '') => `<li style="display: flex; align-items: center; gap: 16px; height: 56px; padding: 0 20px 0 16px; margin-top: 4px; border-top: 1px solid ${m.line}"><span style="flex: none; display: inline-flex; width: 22px; justify-content: center">${dot(color, 10)}</span><span style="flex: 1; min-width: 0"><span style="display: block; font: 500 14px/20px ${m.font}">${name}</span><span style="display: block; ${one} font-size: 12px; line-height: 16px; color: ${m.quiet}">${address}</span></span>${state}</li>`;
  return aRoot(t, `<header style="flex: none; display: flex; align-items: center; height: 64px; padding: 0 4px 0 16px">
<h1 style="flex: 1; font: 400 22px/28px ${m.font}">Postfächer</h1>
${aIconBtn(t, 'search', 'Suchen')}${aIconBtn(t, 'sliders', 'Einstellungen')}
</header>
<ul style="flex: 1; min-height: 0; overflow: hidden">
${row('layers', 'Gemeinsamer Eingang', 5, { strong: true })}
${row('flag', 'Markiert', 2)}
${row('draft', 'Entwürfe', 1)}
${head(t.accounts[0], 'Privat', 'ada@example.org')}
${row('inbox', 'Posteingang', 3, { strong: true })}
${row('sent', 'Gesendet')}
${row('archive', 'Archiv')}
${row('junk', 'Spam', 12)}
${row('trash', 'Papierkorb')}
${head(t.accounts[1], 'Arbeit', 'ada.beispiel@werkstatt.example', `<span style="flex: none; display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: ${m.quiet}">${ic('sync', 16, m.quiet)}gleicht ab</span>`)}
${row('inbox', 'Posteingang', 2, { strong: true })}
${row('sent', 'Gesendet')}
${row('archive', 'Archiv')}
</ul>`);
}

function aRow(t, mail, { swiped = false } = {}) {
  const m = md(t);
  const w = mail.unread ? 500 : 400;
  const row = `<button type="button" style="display: flex; gap: 16px; width: 100%; min-height: 88px; padding: 12px 16px; border: 0; background: ${m.bg}; color: ${m.on}; text-align: left">
${aAvatar(t, mail.initials)}
<span style="flex: 1; min-width: 0; display: flex; flex-direction: column">
<span style="display: flex; align-items: center; gap: 8px"><span style="flex: 1; min-width: 0; ${one} font: ${w} 16px/24px ${m.font}">${e(mail.from)}</span>${mail.unread ? dot(m.primary, 8) : ''}<span style="flex: none; font: ${w} 12px/16px ${m.font}; color: ${mail.unread ? m.primaryText : m.quiet}; ${tnum}">${mail.date}</span></span>
<span style="display: flex; align-items: center; gap: 6px"><span style="flex: 1; min-width: 0; ${one} font: ${w} 14px/20px ${m.font}">${e(mail.subject)}</span>${mail.attach ? ic('clip', 16, m.quiet) : ''}${mail.flagged ? iconFilled('flag', { size: 16, color: t.flag }) : ''}</span>
<span style="${one} font: 400 14px/20px ${m.font}; color: ${m.onVar}">${e(mail.preview)}</span>
</span>
</button>`;
  if (!swiped) return `<li>${row}</li>`;
  return `<li style="position: relative; overflow: hidden; background: ${t.okSoft}">
<span style="position: absolute; left: 20px; top: 0; bottom: 0; display: flex; align-items: center; gap: 10px; color: ${t.ok}; font: 500 14px/20px ${m.font}">${ic('archive', 24, t.ok)}Archivieren</span>
<div style="transform: translateX(148px); box-shadow: -1px 0 0 ${m.line}">${row}</div>
</li>`;
}

export function androidList(t) {
  const m = md(t);
  const fab = `<button type="button" style="position: absolute; right: 16px; bottom: 40px; display: inline-flex; align-items: center; gap: 10px; height: 56px; padding: 0 20px 0 16px; border: 0; border-radius: 16px; background: ${m.pc}; color: ${m.onPc}; font: 500 14px/20px ${m.font}; box-shadow: 0 4px 12px ${t.shadow}">${ic('pen', 24, m.onPc)}Schreiben</button>`;
  return aRoot(t, `<div style="flex: none; padding: 4px 16px 0 16px">
<label style="display: flex; align-items: center; gap: 4px; height: 56px; padding: 0 8px 0 4px; border-radius: 28px; background: ${m.contHigh}; color: ${m.onVar}">
${aIconBtn(t, 'arrowLeft', 'Zu den Postfächern')}
<input type="search" aria-label="Suchen" placeholder="In allen Konten suchen" style="flex: 1; min-width: 0; height: 48px; padding: 0; border: 0; outline: 0; background: transparent; font: 400 16px/24px ${m.font}; color: ${m.on}">
${aAvatar(t, 'AB', 32, true)}
</label>
</div>
<div style="flex: none; display: flex; align-items: baseline; gap: 8px; padding: 14px 16px 0 16px">
<h1 style="flex: 1; min-width: 0; ${one} font: 500 16px/24px ${m.font}">Gemeinsamer Eingang</h1>
<span style="flex: none; font-size: 12px; line-height: 16px; color: ${m.quiet}">5 ungelesen</span>
</div>
<div style="flex: none; display: flex; align-items: center; gap: 8px; padding: 10px 16px 10px 16px; overflow: hidden">
${aChip(t, 'Alle', { on: true })}${aChip(t, 'Ungelesen')}${aChip(t, 'Markiert')}${aChip(t, 'Mit Anhang')}
</div>
<ul style="flex: 1; min-height: 0; overflow: hidden">
${aRow(t, mails[0])}
${aRow(t, mails[1])}
${aRow(t, mails[2])}
${aRow(t, mails[3], { swiped: true })}
${aRow(t, mails[4])}
${aRow(t, mails[5])}
${aRow(t, mails[6])}
</ul>`, { fab });
}

export function androidRead(t) {
  const m = md(t);
  const file = (ext, name, size) => `<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 8px; height: 40px; padding: 0 12px 0 8px; border: 1px solid ${m.outline}; border-radius: 8px; background: transparent; color: ${m.on}; font: 500 14px/20px ${m.font}; white-space: nowrap"><span aria-hidden="true" style="min-width: 32px; height: 20px; padding: 0 4px; border-radius: 4px; background: ${m.contHigh}; color: ${m.quiet}; font: 500 10px/20px ${m.font}; letter-spacing: 0.04em; text-align: center">${ext}</span>${name}<span style="font-weight: 400; font-size: 12px; color: ${m.quiet}">${size}</span></button>`;
  const action = (name, label) => `<button type="button" style="flex: 1 1 0; min-width: 0; display: inline-flex; align-items: center; justify-content: center; gap: 8px; height: 44px; padding: 0 8px; border: 1px solid ${m.outline}; border-radius: 22px; background: transparent; color: ${m.primaryText}; font: 500 14px/20px ${m.font}; white-space: nowrap">${ic(name, 18, m.primaryText)}${label}</button>`;
  return aRoot(t, `<header style="flex: none; display: flex; align-items: center; height: 64px; padding: 0 4px">
${aIconBtn(t, 'arrowLeft', 'Zurück', m.on)}
<span style="flex: 1"></span>
${aIconBtn(t, 'archive', 'Archivieren')}${aIconBtn(t, 'trash', 'Löschen')}${aIconBtn(t, 'mailUnread', 'Als ungelesen kennzeichnen')}${aIconBtn(t, 'moreVertical', 'Weitere Befehle')}
</header>
<div style="flex: 1; min-height: 0; overflow: hidden; display: flex; flex-direction: column">
<div style="flex: none; padding: 0 16px 12px 16px">
<h1 style="font: 400 22px/28px ${m.font}; text-wrap: balance">Angebot Solaranlage: Rückfragen zum Speicher</h1>
<div style="display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-top: 8px">
<span style="display: inline-flex; align-items: center; gap: 6px; height: 24px; padding: 0 10px; border-radius: 12px; background: ${m.contHigh}; color: ${m.onVar}; font-size: 12px">${dot(t.accounts[0], 7)}Privat</span>
<span style="display: inline-flex; align-items: center; height: 24px; padding: 0 10px; border-radius: 12px; background: ${m.contHigh}; color: ${m.onVar}; font-size: 12px">Posteingang</span>
</div>
</div>
<button type="button" aria-expanded="false" style="flex: none; display: flex; align-items: center; gap: 12px; height: 48px; padding: 0 16px; border: 0; border-top: 1px solid ${m.line}; background: transparent; color: ${m.onVar}; font: 400 14px/20px ${m.font}; text-align: left"><span style="display: inline-flex">${aAvatar(t, 'AB', 24, true)}<span style="margin-left: -6px; display: inline-flex; border: 2px solid ${m.bg}; border-radius: 50%">${aAvatar(t, 'JR', 24)}</span></span><span style="flex: 1">2 frühere Nachrichten</span>${ic('chevronDown', 18, m.quiet)}</button>
<div style="flex: none; display: flex; align-items: center; gap: 12px; padding: 12px 4px 10px 16px; border-top: 1px solid ${m.line}">
${aAvatar(t, 'JR')}
<div style="flex: 1; min-width: 0">
<div style="display: flex; align-items: baseline; gap: 8px"><span style="flex: 1; min-width: 0; ${one} font: 500 16px/24px ${m.font}">Jonas Richter</span><span style="flex: none; font-size: 12px; line-height: 16px; color: ${m.quiet}; ${tnum}">14:07</span></div>
<div style="display: flex; align-items: center; gap: 2px; font: 400 14px/20px ${m.font}; color: ${m.onVar}"><span style="min-width: 0; ${one}">an mich, Lena Brandt</span>${ic('chevronDown', 16, m.quiet)}</div>
</div>
${aIconBtn(t, 'reply', 'Antworten')}
</div>
<div style="flex: none; display: flex; gap: 8px; padding: 0 16px 12px 16px; overflow: hidden">
${file('PDF', 'Angebot_Solaranlage_v2.pdf', '248 KB')}${file('XLSX', 'Ertragsprognose.xlsx', '31 KB')}
</div>
<div style="flex: none; display: flex; align-items: center; gap: 12px; min-height: 52px; padding: 4px 8px 4px 16px; background: ${t.warnSoft}; border-top: 1px solid ${t.warnEdge}; border-bottom: 1px solid ${t.warnEdge}; color: ${t.warn}">${ic('shield', 22, t.warnIcon)}<span style="flex: 1; min-width: 0; font: 400 14px/20px ${m.font}">Externe Inhalte wurden blockiert.</span><button type="button" style="flex: none; height: 44px; padding: 0 12px; border: 0; background: transparent; color: ${t.warn}; font: 500 14px/20px ${m.font}">Einmal anzeigen</button></div>
<div style="flex: 1; min-height: 0; overflow: hidden; background: ${t.paper}">
${phonePaper(t)}
</div>
</div>
<div style="flex: none; display: flex; gap: 8px; padding: 10px 12px; border-top: 1px solid ${m.line}; background: ${m.cont}">
${action('reply', 'Antworten')}${action('replyAll', 'Allen')}${action('forward', 'Weiterleiten')}
</div>`).replace(`<div aria-hidden="true" style="flex: none; height: 24px; background: ${m.bg}"></div>`, `<div aria-hidden="true" style="flex: none; height: 24px; background: ${m.cont}"></div>`);
}

export function androidCompose(t) {
  const m = md(t);
  const person = (initials, name) => `<span style="flex: none; display: inline-flex; align-items: center; gap: 8px; height: 32px; padding: 0 12px 0 4px; border: 1px solid ${m.outline}; border-radius: 16px; font: 500 14px/20px ${m.font}; white-space: nowrap">${aAvatar(t, initials, 24)}${name}</span>`;
  const row = (id, label, inner) => `<div style="display: flex; align-items: center; gap: 12px; min-height: 56px; padding: 8px 8px 8px 16px; border-bottom: 1px solid ${m.line}"><label for="${id}" style="flex: none; width: 56px; font: 400 14px/20px ${m.font}; color: ${m.quiet}">${label}</label>${inner}</div>`;
  const fmt = (name, label, on = false) => `<button type="button" aria-label="${label}" aria-pressed="${on}" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 48px; height: 48px; padding: 0; border: 0; border-radius: 24px; background: ${on ? m.pc : 'transparent'}; color: ${on ? m.onPc : m.onVar}">${ic(name, 22, on ? m.onPc : m.onVar)}</button>`;
  const letter = (ch, label, style) => `<button type="button" aria-label="${label}" style="flex: none; width: 48px; height: 48px; padding: 0; border: 0; border-radius: 24px; background: transparent; color: ${m.onVar}; font: ${style} 18px/1 ${fonts.mailSerif}">${ch}</button>`;
  return aRoot(t, `<header style="flex: none; display: flex; align-items: center; height: 64px; padding: 0 12px 0 4px">
${aIconBtn(t, 'close', 'Verwerfen oder als Entwurf sichern', m.on)}
<h1 style="flex: 1; min-width: 0; ${one} font: 400 22px/28px ${m.font}; padding-left: 4px">Antworten</h1>
${aIconBtn(t, 'clip', 'Datei anhängen')}
<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 8px; height: 40px; padding: 0 18px 0 14px; border: 0; border-radius: 20px; background: ${m.primary}; color: ${m.onPrimary}; font: 500 14px/20px ${m.font}">${ic('send', 18, m.onPrimary)}Senden</button>
</header>
<div style="flex: none">
${row('ac-from', 'Von', `<button type="button" id="ac-from" style="flex: 1; min-width: 0; display: flex; align-items: center; gap: 8px; height: 40px; padding: 0 8px 0 0; border: 0; background: transparent; color: ${m.on}; font: 400 16px/24px ${m.font}; text-align: left">${dot(t.accounts[0], 8)}<span style="flex: 1; min-width: 0; ${one}">ada@example.org</span>${ic('chevronDown', 18, m.quiet)}</button>`)}
${row('ac-to', 'An', `<div style="flex: 1; min-width: 0; display: flex; align-items: center; flex-wrap: wrap; gap: 8px">${person('JR', 'Jonas Richter')}<input id="ac-to" type="text" value="" style="flex: 1 1 40px; min-width: 40px; height: 32px; padding: 0; border: 0; outline: 0; background: transparent; font: 400 16px/24px ${m.font}"></div>`)}
${row('ac-cc', 'Kopie', `<div style="flex: 1; min-width: 0; display: flex; align-items: center; flex-wrap: wrap; gap: 8px">${person('LB', 'Lena Brandt')}<input id="ac-cc" type="text" value="" style="flex: 1 1 40px; min-width: 40px; height: 32px; padding: 0; border: 0; outline: 0; background: transparent; font: 400 16px/24px ${m.font}"></div>`)}
${row('ac-subject', 'Betreff', `<input id="ac-subject" type="text" value="Re: Angebot Solaranlage: Rückfragen zum Speicher" style="flex: 1; min-width: 0; height: 40px; padding: 0 8px 0 0; border: 0; outline: 0; background: transparent; font: 400 16px/24px ${m.font}; color: ${m.on}; text-overflow: ellipsis">`)}
</div>
<div style="flex: 1; min-height: 0; overflow: hidden; padding: 16px 16px 0 16px; font: 400 16px/24px ${m.font}">
<p>Hallo Herr Richter,</p>
<p style="margin-top: 12px">vielen Dank für das überarbeitete Angebot. Donnerstag um 10 Uhr passt gut.</p>
<p style="margin-top: 12px">Zwei Punkte vorab:</p>
<ul style="margin-top: 4px; padding-left: 24px; list-style: disc">
<li>Bitte weisen Sie die Wallbox als eigene Position aus.</li>
<li>Gibt es den Speicher auch mit Notstromfunktion?<span aria-hidden="true" style="display: inline-block; width: 2px; height: 20px; margin-left: 1px; vertical-align: -4px; background: ${m.primary}"></span></li>
</ul>
<div style="display: flex; align-items: center; gap: 8px; margin-top: 20px; font-size: 12px; line-height: 16px; color: ${m.quiet}"><span style="flex: 1; min-width: 0; ${one}">Am 8. Dez. 2026 um 14:07 schrieb Jonas Richter:</span></div>
<div style="margin-top: 8px; padding-left: 10px; border-left: 3px solid ${m.outline}">
<div style="background: ${t.paper}; color: ${t.paperText}; padding: 10px 12px; font: 14px/1.5 ${fonts.ui}">Hallo Frau Beispiel, anbei das überarbeitete Angebot mit dem größeren Speicher. Die wichtigsten Änderungen: Speicher 10 kWh statt 7,5 kWh, Montage in Kalenderwoche 7 statt 9.</div>
</div>
</div>
<div style="flex: none; display: flex; align-items: center; justify-content: space-between; height: 56px; padding: 0 8px; border-top: 1px solid ${m.line}; background: ${m.cont}">
${letter('B', 'Fett', '700')}${letter('I', 'Kursiv', 'italic 400')}${fmt('listBullet', 'Aufzählung', true)}${fmt('quote', 'Zitat')}${fmt('link', 'Link einfügen')}${fmt('image', 'Bild einfügen')}
</div>`).replace(`<div aria-hidden="true" style="flex: none; height: 24px; background: ${m.bg}"></div>`, `<div aria-hidden="true" style="flex: none; height: 24px; background: ${m.cont}"></div>`);
}

// =================================================================================================================
// iOS: UIKit idiom with JMail's colours
// =================================================================================================================

function hig(t) {
  const light = t.id === 'light';
  return {
    bg: light ? '#ffffff' : t.canvas,
    grouped: light ? t.canvas : t.canvas,
    cell: light ? '#ffffff' : t.panel,
    fill: light ? t.raised : t.raised,
    label: t.text, second: t.subtle, third: t.muted, sep: light ? t.line : t.edge,
    tint: t.accent, tintText: t.accentText, onTint: t.onAccent,
    bar: light ? '#f9fafb' : t.panel,
    font: fonts.ios,
  };
}

function iRoot(t, inner, { bg, bottomBg } = {}) {
  const h = hig(t);
  return `<div style="position: relative; width: 390px; height: 844px; overflow: hidden; display: flex; flex-direction: column; background: ${bg || h.bg}; color: ${h.label}; font: 17px/22px ${h.font}; letter-spacing: -0.01em; -webkit-font-smoothing: antialiased">
<div aria-hidden="true" style="flex: none; height: 54px"></div>
${inner}
<div aria-hidden="true" style="flex: none; height: 34px; background: ${bottomBg || bg || h.bg}"></div>
</div>`;
}

const iBtn = (t, name, label, { size = 24, color } = {}) =>
  `<button type="button" aria-label="${label}" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 44px; height: 44px; padding: 0; border: 0; background: transparent; color: ${color || hig(t).tintText}">${ic(name, size, color || hig(t).tintText, { stroke: 1.25 })}</button>`;

const iBack = (t, label) =>
  `<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 3px; height: 44px; padding: 0 8px 0 6px; border: 0; background: transparent; color: ${hig(t).tintText}; font: 400 17px/22px ${hig(t).font}">${ic('chevronLeft', 22, hig(t).tintText, { stroke: 1.5 })}${label}</button>`;

export function iosFolders(t) {
  const h = hig(t);
  const cell = (name, label, count = '', last = false, strong = false) =>
    `<li><button type="button" style="display: flex; align-items: center; gap: 12px; width: 100%; min-height: 44px; padding: 0 0 0 16px; border: 0; background: transparent; color: ${h.label}; text-align: left">${ic(name, 22, h.tintText)}<span style="flex: 1; min-width: 0; display: flex; align-items: center; gap: 8px; min-height: 44px; padding-right: 12px; border-bottom: ${last ? '0' : `1px solid ${h.sep}`}"><span style="flex: 1; min-width: 0; ${one} font: ${strong ? 600 : 400} 17px/22px ${h.font}">${label}</span>${count ? `<span style="flex: none; font: 400 17px/22px ${h.font}; color: ${h.third}; ${tnum}">${count}</span>` : ''}${ic('chevronRight', 14, h.third, { stroke: 1.6 })}</span></button></li>`;
  const group = (title, cells, state = '') => `<section style="margin-top: 22px">
<div style="display: flex; align-items: baseline; gap: 8px; padding: 0 32px 6px 32px"><h2 style="flex: 1; font: 400 13px/18px ${h.font}; letter-spacing: 0.02em; text-transform: uppercase; color: ${h.third}">${title}</h2>${state}</div>
<ul style="margin: 0 16px; border-radius: 10px; background: ${h.cell}; overflow: hidden">${cells}</ul>
</section>`;
  return iRoot(t, `<header style="flex: none; display: flex; align-items: center; justify-content: flex-end; height: 44px; padding: 0 8px">
<button type="button" style="height: 44px; padding: 0 8px; border: 0; background: transparent; color: ${h.tintText}; font: 400 17px/22px ${h.font}">Bearbeiten</button>
</header>
<h1 style="flex: none; padding: 2px 16px 0 16px; font: 700 34px/41px ${h.font}; letter-spacing: -0.02em">Postfächer</h1>
<div style="flex: 1; min-height: 0; overflow: hidden">
${group('Alle Konten', cell('layers', 'Gemeinsamer Eingang', 5, false, true) + cell('flag', 'Markiert', 2) + cell('draft', 'Entwürfe', 1, true)).replace('margin-top: 22px', 'margin-top: 14px')}
${group('Privat', cell('inbox', 'Posteingang', 3, false, true) + cell('sent', 'Gesendet') + cell('archive', 'Archiv') + cell('junk', 'Spam', 12) + cell('trash', 'Papierkorb', '', true))}
${group('Arbeit', cell('inbox', 'Posteingang', 2, false, true) + cell('sent', 'Gesendet') + cell('archive', 'Archiv', '', true), `<span style="display: inline-flex; align-items: center; gap: 5px; font: 400 13px/18px ${h.font}; color: ${h.third}">${ic('sync', 14, h.third)}gleicht ab</span>`)}
</div>
<div style="flex: none; display: flex; align-items: center; height: 49px; padding: 0 4px; border-top: 1px solid ${h.sep}; background: ${h.bar}">
${iBtn(t, 'sliders', 'Einstellungen')}
<span style="flex: 1; text-align: center; font: 400 12px/16px ${h.font}; color: ${h.third}">Gerade abgeglichen</span>
${iBtn(t, 'compose', 'Neue Nachricht')}
</div>`, { bg: h.grouped, bottomBg: h.bar });
}

function iRow(t, mail, { swiped = false } = {}) {
  const h = hig(t);
  const w = mail.unread ? 600 : 400;
  const row = `<button type="button" style="display: flex; width: 100%; padding: 0; border: 0; background: ${h.bg}; color: ${h.label}; text-align: left">
<span style="flex: none; display: flex; justify-content: center; width: 30px; padding-top: 17px">${mail.unread ? dot(h.tint, 10) : ''}</span>
<span style="flex: 1; min-width: 0; display: flex; flex-direction: column; padding: 9px 12px 10px 0; border-bottom: 1px solid ${h.sep}">
<span style="display: flex; align-items: center; gap: 6px"><span style="flex: 1; min-width: 0; ${one} font: ${w} 17px/22px ${h.font}">${e(mail.from)}</span>${mail.attach ? ic('clip', 15, h.third) : ''}${mail.flagged ? iconFilled('flag', { size: 15, color: t.flag }) : ''}<span style="flex: none; font: 400 15px/20px ${h.font}; color: ${mail.unread ? h.tintText : h.third}; ${tnum}">${mail.date}</span>${ic('chevronRight', 13, h.third, { stroke: 1.6 })}</span>
<span style="${one} font: ${w} 15px/20px ${h.font}">${e(mail.subject)}</span>
<span style="display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; font: 400 15px/20px ${h.font}; color: ${h.second}">${e(mail.preview)}</span>
</span>
</button>`;
  if (!swiped) return `<li>${row}</li>`;
  const tile = (name, label, bg, fg) => `<span style="flex: none; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 4px; width: 76px; background: ${bg}; color: ${fg}; font: 400 13px/16px ${h.font}">${ic(name, 24, fg)}${label}</span>`;
  return `<li style="position: relative; overflow: hidden">
<span style="position: absolute; top: 0; right: 0; bottom: 0; display: flex">${tile('flag', 'Markieren', t.id === 'dark' ? '#5a4a22' : '#b7791f', '#ffffff')}${tile('archive', 'Archiv', t.id === 'dark' ? '#3d55c9' : t.accent, '#ffffff')}</span>
<div style="transform: translateX(-152px)">${row}</div>
</li>`;
}

export function iosList(t) {
  const h = hig(t);
  return iRoot(t, `<header style="flex: none; display: flex; align-items: center; height: 44px; padding: 0 8px 0 2px">
${iBack(t, 'Postfächer')}
<span style="flex: 1"></span>
<button type="button" style="height: 44px; padding: 0 8px; border: 0; background: transparent; color: ${h.tintText}; font: 400 17px/22px ${h.font}">Bearbeiten</button>
</header>
<h1 style="flex: none; padding: 2px 16px 0 16px; ${one} font: 700 34px/41px ${h.font}; letter-spacing: -0.02em">Gemeinsamer Eingang</h1>
<div style="flex: none; padding: 8px 16px 10px 16px">
<label style="display: flex; align-items: center; gap: 6px; height: 36px; padding: 0 8px; border-radius: 10px; background: ${h.fill}; color: ${h.third}">${ic('search', 18, h.third, { stroke: 1.5 })}<input type="search" aria-label="Suchen" placeholder="Suchen" style="flex: 1; min-width: 0; height: 32px; padding: 0; border: 0; outline: 0; background: transparent; font: 400 17px/22px ${h.font}; color: ${h.label}"></label>
</div>
<ul style="flex: 1; min-height: 0; overflow: hidden; border-top: 1px solid ${h.sep}">
${iRow(t, mails[0])}
${iRow(t, mails[1])}
${iRow(t, mails[2], { swiped: true })}
${iRow(t, mails[3])}
${iRow(t, mails[4])}
${iRow(t, mails[5])}
</ul>
<div style="flex: none; display: flex; align-items: center; height: 49px; padding: 0 4px; border-top: 1px solid ${h.sep}; background: ${h.bar}">
${iBtn(t, 'filter', 'Filter: Ungelesen')}
<span style="flex: 1; display: flex; flex-direction: column; align-items: center; font: 400 12px/15px ${h.font}; color: ${h.third}"><span style="color: ${h.label}">Gerade abgeglichen</span><span>5 ungelesen</span></span>
${iBtn(t, 'compose', 'Neue Nachricht')}
</div>`, { bottomBg: h.bar });
}

export function iosRead(t) {
  const h = hig(t);
  const file = (ext, name, size) => `<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 8px; height: 44px; padding: 0 12px 0 8px; border: 0; border-radius: 10px; background: ${h.fill}; color: ${h.label}; font: 400 15px/20px ${h.font}; white-space: nowrap"><span aria-hidden="true" style="min-width: 32px; height: 20px; padding: 0 4px; border-radius: 4px; background: ${h.bg}; color: ${h.third}; font: 600 10px/20px ${h.font}; letter-spacing: 0.04em; text-align: center">${ext}</span>${name}<span style="font-size: 13px; color: ${h.third}">${size}</span></button>`;
  return iRoot(t, `<header style="flex: none; display: flex; align-items: center; height: 44px; padding: 0 4px 0 2px; border-bottom: 1px solid ${h.sep}">
${iBack(t, 'Eingang')}
<span style="flex: 1"></span>
${iBtn(t, 'chevronUp', 'Vorherige Nachricht', { size: 22 })}${iBtn(t, 'chevronDown', 'Nächste Nachricht', { size: 22 })}
</header>
<div style="flex: 1; min-height: 0; overflow: hidden; display: flex; flex-direction: column">
<div style="flex: none; padding: 14px 16px 12px 16px">
<h1 style="font: 700 22px/28px ${h.font}; letter-spacing: -0.02em; text-wrap: balance">Angebot Solaranlage: Rückfragen zum Speicher</h1>
<div style="margin-top: 4px; font: 400 13px/18px ${h.font}; color: ${h.third}">Privat · Posteingang · 3 Nachrichten</div>
</div>
<div style="flex: none; display: flex; align-items: center; gap: 12px; padding: 10px 16px; border-top: 1px solid ${h.sep}">
<span aria-hidden="true" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 40px; height: 40px; border-radius: 50%; background: ${h.fill}; color: ${h.second}; font: 600 15px/1 ${h.font}">JR</span>
<div style="flex: 1; min-width: 0">
<div style="display: flex; align-items: baseline; gap: 8px"><span style="flex: 1; min-width: 0; ${one} font: 600 17px/22px ${h.font}">Jonas Richter</span><span style="flex: none; font: 400 13px/18px ${h.font}; color: ${h.third}; ${tnum}">Heute, 14:07</span></div>
<div style="${one} font: 400 15px/20px ${h.font}; color: ${h.second}">An: Ada Beispiel, Lena Brandt</div>
</div>
</div>
<div style="flex: none; display: flex; gap: 8px; padding: 0 16px 12px 16px; overflow: hidden">
${file('PDF', 'Angebot_Solaranlage_v2.pdf', '248 KB')}${file('XLSX', 'Ertragsprognose.xlsx', '31 KB')}
</div>
<div style="flex: none; display: flex; align-items: center; gap: 10px; min-height: 48px; padding: 2px 6px 2px 16px; background: ${t.warnSoft}; border-top: 1px solid ${t.warnEdge}; border-bottom: 1px solid ${t.warnEdge}; color: ${t.warn}">${ic('shield', 20, t.warnIcon)}<span style="flex: 1; min-width: 0; font: 400 15px/20px ${h.font}">Externe Inhalte wurden blockiert.</span><button type="button" style="flex: none; height: 44px; padding: 0 10px; border: 0; background: transparent; color: ${t.warn}; font: 600 15px/20px ${h.font}">Anzeigen</button></div>
<div style="flex: 1; min-height: 0; overflow: hidden; background: ${t.paper}">
${phonePaper(t, { size: 16 })}
</div>
</div>
<div style="flex: none; display: flex; align-items: center; justify-content: space-between; height: 49px; padding: 0 8px; border-top: 1px solid ${h.sep}; background: ${h.bar}">
${iBtn(t, 'flag', 'Markieren')}${iBtn(t, 'move', 'Verschieben')}${iBtn(t, 'archive', 'Archivieren')}${iBtn(t, 'trash', 'Löschen')}${iBtn(t, 'reply', 'Antworten, allen antworten oder weiterleiten')}
</div>`, { bottomBg: h.bar });
}

export function iosCompose(t) {
  const h = hig(t);
  const person = (name) => `<span style="flex: none; display: inline-flex; align-items: center; height: 28px; padding: 0 10px; border-radius: 14px; background: ${t.select}; color: ${t.accentText}; font: 400 16px/21px ${h.font}; white-space: nowrap">${name}</span>`;
  const row = (id, label, inner) => `<div style="display: flex; align-items: center; gap: 8px; min-height: 44px; margin-left: 16px; padding: 6px 12px 6px 0; border-bottom: 1px solid ${h.sep}"><label for="${id}" style="flex: none; font: 400 17px/22px ${h.font}; color: ${h.third}">${label}</label>${inner}</div>`;
  const sheetBg = t.id === 'light' ? '#ffffff' : t.panel;
  const tool = (name, label, on = false) => `<button type="button" aria-label="${label}" aria-pressed="${on}" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 44px; height: 44px; padding: 0; border: 0; border-radius: 8px; background: ${on ? t.select : 'transparent'}; color: ${on ? h.tintText : h.second}">${ic(name, 22, on ? h.tintText : h.second, { stroke: 1.25 })}</button>`;
  return `<div style="position: relative; width: 390px; height: 844px; overflow: hidden; display: flex; flex-direction: column; background: ${t.id === 'light' ? '#8d9096' : '#000000'}; color: ${h.label}; font: 17px/22px ${h.font}; letter-spacing: -0.01em; -webkit-font-smoothing: antialiased">
<div aria-hidden="true" style="flex: none; height: 54px"></div>
<div style="flex: 1; min-height: 0; display: flex; flex-direction: column; margin-top: 8px; border-radius: 12px 12px 0 0; background: ${sheetBg}; overflow: hidden">
<header style="flex: none; display: flex; align-items: center; gap: 8px; height: 56px; padding: 0 12px 0 8px">
<button type="button" style="flex: none; height: 44px; padding: 0 8px; border: 0; background: transparent; color: ${h.tintText}; font: 400 17px/22px ${h.font}">Abbrechen</button>
<h1 style="flex: 1; min-width: 0; ${one} text-align: center; font: 600 17px/22px ${h.font}">Antworten</h1>
<button type="button" aria-label="Senden" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 60px; height: 44px; padding: 0; border: 0; background: transparent"><span style="display: inline-flex; align-items: center; justify-content: center; width: 34px; height: 34px; border-radius: 17px; background: ${h.tint}; color: ${h.onTint}">${ic('arrowUp', 20, h.onTint, { stroke: 1.8 })}</span></button>
</header>
<div style="flex: none; border-top: 1px solid ${h.sep}">
${row('ic-to', 'An:', `<div style="flex: 1; min-width: 0; display: flex; align-items: center; flex-wrap: wrap; gap: 6px">${person('Jonas Richter')}<input id="ic-to" type="text" value="" style="flex: 1 1 30px; min-width: 30px; height: 28px; padding: 0; border: 0; outline: 0; background: transparent; font: 400 17px/22px ${h.font}"></div>${ic('plus', 20, h.tintText)}`)}
${row('ic-cc', 'Kopie:', `<div style="flex: 1; min-width: 0; display: flex; align-items: center; flex-wrap: wrap; gap: 6px">${person('Lena Brandt')}<input id="ic-cc" type="text" value="" style="flex: 1 1 30px; min-width: 30px; height: 28px; padding: 0; border: 0; outline: 0; background: transparent; font: 400 17px/22px ${h.font}"></div>`)}
${row('ic-from', 'Von:', `<button type="button" id="ic-from" style="flex: 1; min-width: 0; display: flex; align-items: center; gap: 8px; height: 32px; padding: 0; border: 0; background: transparent; color: ${h.label}; font: 400 17px/22px ${h.font}; text-align: left">${dot(t.accounts[0], 8)}<span style="flex: 1; min-width: 0; ${one}">ada@example.org</span></button>`)}
${row('ic-subject', 'Betreff:', `<input id="ic-subject" type="text" value="Re: Angebot Solaranlage: Rückfragen zum Speicher" style="flex: 1; min-width: 0; height: 32px; padding: 0; border: 0; outline: 0; background: transparent; font: 400 17px/22px ${h.font}; color: ${h.label}; text-overflow: ellipsis">`)}
</div>
<div style="flex: 1; min-height: 0; overflow: hidden; padding: 14px 16px 0 16px; font: 400 17px/24px ${h.font}">
<p>Hallo Herr Richter,</p>
<p style="margin-top: 12px">vielen Dank für das überarbeitete Angebot. Donnerstag um 10 Uhr passt gut.</p>
<p style="margin-top: 12px">Zwei Punkte vorab:</p>
<ul style="margin-top: 4px; padding-left: 24px; list-style: disc">
<li>Bitte weisen Sie die Wallbox als eigene Position aus.</li>
<li>Gibt es den Speicher auch mit Notstromfunktion?<span aria-hidden="true" style="display: inline-block; width: 2px; height: 21px; margin-left: 1px; vertical-align: -4px; background: ${h.tint}"></span></li>
</ul>
<div style="margin-top: 18px; font: 400 13px/18px ${h.font}; color: ${h.third}">Am 8. Dez. 2026 um 14:07 schrieb Jonas Richter:</div>
<div style="margin-top: 8px; padding-left: 10px; border-left: 3px solid ${h.sep}">
<div style="background: ${t.paper}; color: ${t.paperText}; padding: 10px 12px; font: 15px/1.45 ${fonts.ui}">Hallo Frau Beispiel, anbei das überarbeitete Angebot mit dem größeren Speicher. Die wichtigsten Änderungen: Speicher 10 kWh statt 7,5 kWh, Montage in Kalenderwoche 7 statt 9.</div>
</div>
</div>
<div style="flex: none; display: flex; align-items: center; justify-content: space-between; height: 49px; padding: 0 8px; border-top: 1px solid ${h.sep}; background: ${h.bar}">
${tool('text', 'Schrift und Format')}${tool('listBullet', 'Aufzählung', true)}${tool('link', 'Link einfügen')}${tool('image', 'Bild einfügen')}${tool('clip', 'Datei anhängen')}
</div>
<div aria-hidden="true" style="flex: none; height: 34px; background: ${h.bar}"></div>
</div>
</div>`;
}
