// The desktop window (ARCHITECTURE 12.7): header, folder tree, message list, the right pane with its tabs, status line.
import { e, one, tnum, keycap, button, iconButton, segmented, avatar, dotMark, countBadge, banner, bannerButton, attachmentChip, labelChip, icon, iconFilled, fonts } from './kit.mjs';
import { me, accounts, inbox, searchHits } from './data.mjs';

// --- window header ------------------------------------------------------------------------------------------------

export function windowHeader(t, { search = '', searchFocus = false } = {}) {
  const menu = (label) =>
    `<button type="button" style="flex: none; height: 28px; padding: 0 9px; border: 0; border-radius: 5px; background: transparent; color: ${t.subtle}; font-size: 13px">${label}</button>`;
  const caption = (ic, label) =>
    `<button type="button" aria-label="${label}" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 46px; height: 40px; padding: 0; border: 0; background: transparent; color: ${t.subtle}">${icon(ic, { size: 16, stroke: 1.1 })}</button>`;
  const ring = searchFocus ? `border-color: ${t.focus}; box-shadow: 0 0 0 2px ${t.id === 'dark' ? 'rgba(147,174,248,0.4)' : 'rgba(48,76,204,0.28)'};` : `border-color: ${t.edge};`;
  return `<header style="flex: none; display: flex; align-items: center; flex-wrap: wrap; gap: 0 8px; min-height: 40px; padding: 0 0 0 12px; background: ${t.canvas}; border-bottom: 1px solid ${t.line}">
<span aria-hidden="true" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 20px; height: 20px; border-radius: 5px; background: ${t.accent}; color: ${t.onAccent}">${icon('mail', { size: 14, stroke: 1.6 })}</span>
<nav aria-label="Menü" style="flex: 0 1 auto; min-width: 0; display: flex; align-items: center; flex-wrap: wrap; gap: 0; margin-left: 2px">
${['Datei', 'Bearbeiten', 'Ansicht', 'Gehe zu', 'Nachricht', 'Extras', 'Hilfe'].map(menu).join('')}
</nav>
<div style="flex: 1 1 170px; min-width: 0; display: flex; justify-content: center; padding: 0 8px">
<label style="display: flex; align-items: center; gap: 8px; width: 100%; max-width: 460px; height: 28px; padding: 0 6px 0 10px; background: ${t.well}; border: 1px solid; ${ring} border-radius: 6px; color: ${t.muted}">
${icon('search', { size: 15 })}
<input type="search" aria-label="Suchen" value="${e(search)}" placeholder="In allen Konten suchen" style="flex: 1; min-width: 0; height: 24px; padding: 0; border: 0; outline: 0; background: transparent; font-size: 13px; color: ${t.text}">
${keycap(t, 'Strg+K')}
</label>
</div>
<div style="flex: none; display: flex; align-items: center; margin-left: auto">
<div style="flex: none; display: flex; align-items: center; gap: 2px">
${iconButton(t, 'sync', 'Alle Konten abgleichen', { size: 28 })}
${iconButton(t, 'sliders', 'Einstellungen', { size: 28 })}
<button type="button" aria-label="Konten: ${e(me.name)}" style="flex: none; display: inline-flex; align-items: center; gap: 4px; height: 28px; margin-left: 4px; padding: 0 4px 0 2px; border: 0; border-radius: 14px; background: transparent; color: ${t.muted}">${avatar(t, me.initials, 24, { bg: t.select, fg: t.accentText })}${icon('chevronDown', { size: 10, stroke: 1.8 })}</button>
</div>
<div style="flex: none; display: flex; margin-left: 6px">
${caption('winMin', 'Minimieren')}${caption('winMax', 'Maximieren')}${caption('winClose', 'Schließen')}
</div>
</div>
</header>`;
}

// --- folder tree --------------------------------------------------------------------------------------------------

export function treeRow(t, { ic, label, count, strong = false, depth = 0, chevron = '', selected = false, mutedLabel = false }) {
  const bg = selected ? `background: ${t.navSel}; border: 1px solid ${t.navSelEdge};` : 'background: transparent; border: 1px solid transparent;';
  const chev = chevron
    ? icon(chevron === 'open' ? 'chevronDown' : 'chevronRight', { size: 10, stroke: 1.8, color: t.muted, style: 'margin: 0 2px;' })
    : '<span aria-hidden="true" style="flex: none; width: 14px"></span>';
  return `<li><button type="button"${selected ? ' aria-current="true"' : ''} style="display: flex; align-items: center; gap: 7px; width: 100%; height: 30px; padding: 0 9px 0 ${5 + depth * 16}px; border-radius: 6px; ${bg} color: ${mutedLabel ? t.subtle : t.text}; text-align: left">
${chev}${icon(ic, { size: 16, color: selected ? t.accentText : t.muted })}
<span style="flex: 1; min-width: 0; ${one} font-weight: ${selected || strong ? 600 : 400}">${e(label)}</span>
${count ? countBadge(t, count, { strong }) : ''}
</button></li>`;
}

export function accountRow(t, { name, color, status = '' }) {
  return `<li style="margin-top: 10px"><button type="button" aria-expanded="true" style="display: flex; align-items: center; gap: 7px; width: 100%; height: 28px; padding: 0 9px 0 5px; border: 1px solid transparent; border-radius: 6px; background: transparent; color: ${t.text}; text-align: left">
${icon('chevronDown', { size: 10, stroke: 1.8, color: t.muted, style: 'margin: 0 2px;' })}
<span aria-hidden="true" style="flex: none; display: inline-flex; width: 16px; justify-content: center">${dotMark(color, 9)}</span>
<span style="flex: 1; min-width: 0; ${one} font-weight: 600">${e(name)}</span>
${status}
</button></li>`;
}

export function sidebar(t, { selected = 'unified', offline = false } = {}) {
  const sel = (id) => selected === id;
  const caption = (text) => `<li style="padding: 10px 9px 4px 26px; font-size: 11px; font-weight: 600; letter-spacing: 0.05em; text-transform: uppercase; color: ${t.muted}">${text}</li>`;
  const syncing = `<span style="flex: none; display: inline-flex; align-items: center; gap: 5px; font-size: 11.5px; color: ${t.muted}">${icon(offline ? 'cloudOff' : 'sync', { size: 13, label: offline ? 'ohne Netz' : 'gleicht ab' })}</span>`;
  return `<nav aria-label="Ordner" style="flex: 1 1 236px; min-width: 0; height: 100%; display: flex; flex-direction: column; overflow: hidden; padding: 0 0 8px 0">
<div style="flex: none; padding: 0 2px 4px 2px">
${button(t, 'Neue Nachricht', { kind: 'primary', ic: 'compose', key: 'Strg+N', height: 34, grow: true }).replace('flex: 1 1 auto;', 'width: 100%;')}
</div>
<ul style="flex: 1; min-height: 0; overflow: hidden; display: flex; flex-direction: column; gap: 1px">
${caption('Alle Konten')}
${treeRow(t, { ic: 'layers', label: 'Gemeinsamer Eingang', count: 5, strong: true, selected: sel('unified') })}
${treeRow(t, { ic: 'flag', label: 'Markiert', count: 2 })}
${treeRow(t, { ic: 'draft', label: 'Entwürfe', count: 1 })}
${treeRow(t, { ic: 'outbox', label: 'Postausgang', count: offline ? 2 : '' })}
${accountRow(t, { name: 'Privat', color: t.accounts[0], status: offline ? syncing : '' })}
${treeRow(t, { ic: 'inbox', label: 'Posteingang', count: 3, strong: true, selected: sel('privat-inbox') })}
${treeRow(t, { ic: 'draft', label: 'Entwürfe', count: 1 })}
${treeRow(t, { ic: 'sent', label: 'Gesendet' })}
${treeRow(t, { ic: 'archive', label: 'Archiv', chevron: 'open' })}
${treeRow(t, { ic: 'folder', label: '2026', depth: 1 })}
${treeRow(t, { ic: 'folder', label: 'Rechnungen', depth: 1 })}
${treeRow(t, { ic: 'junk', label: 'Spam', count: 12 })}
${treeRow(t, { ic: 'trash', label: 'Papierkorb' })}
${treeRow(t, { ic: 'folder', label: 'Verein' })}
${accountRow(t, { name: 'Arbeit', color: t.accounts[1], status: syncing })}
${treeRow(t, { ic: 'inbox', label: 'Posteingang', count: 2, strong: true })}
${treeRow(t, { ic: 'draft', label: 'Entwürfe' })}
${treeRow(t, { ic: 'sent', label: 'Gesendet' })}
${treeRow(t, { ic: 'archive', label: 'Archiv', chevron: 'closed' })}
${treeRow(t, { ic: 'trash', label: 'Papierkorb' })}
</ul>
</nav>`;
}

// --- message list -------------------------------------------------------------------------------------------------

const mark = (t, text, word) => {
  if (!word) return e(text);
  const i = text.toLowerCase().indexOf(word.toLowerCase());
  if (i < 0) return e(text);
  return `${e(text.slice(0, i))}<mark style="background: ${t.id === 'dark' ? '#4a4020' : '#ffe9a8'}; color: inherit; border-radius: 2px; padding: 0 1px">${e(text.slice(i, i + word.length))}</mark>${e(text.slice(i + word.length))}`;
};

export function messageRow(t, m, { selected = false, word = '', account = true } = {}) {
  const bg = selected ? t.select : t.panel;
  const strong = m.unread ? 600 : 400;
  const extras = [
    m.thread ? `<span style="flex: none; min-width: 18px; height: 16px; padding: 0 5px; border-radius: 8px; background: ${selected ? t.panel : t.raised}; color: ${t.subtle}; font-size: 11px; line-height: 16px; text-align: center; ${tnum}">${m.thread}</span>` : '',
    m.attach ? icon('clip', { size: 14, color: t.muted, label: 'Mit Anhang' }) : '',
    m.flagged ? iconFilled('flag', { size: 14, color: t.flag, label: 'Markiert' }) : '',
  ].join('');
  const where = m.folder
    ? `<span style="flex: none; font-size: 11.5px; color: ${t.muted}">${e(m.folder)}</span>`
    : '';
  return `<li><button type="button"${selected ? ' aria-current="true"' : ''} style="display: flex; width: 100%; padding: 8px 12px 9px 0; border: 0; border-bottom: 1px solid ${t.line}; background: ${bg}; box-shadow: inset 2px 0 0 ${selected ? t.accent : 'transparent'}; color: ${t.text}; text-align: left">
<span style="flex: none; display: flex; justify-content: center; width: 26px; padding-top: 5px">${m.unread ? dotMark(t.accent, 8) : ''}</span>
<span style="flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 1px">
<span style="display: flex; align-items: center; gap: 7px">
<span style="flex: 1; min-width: 0; ${one} font-weight: ${strong}">${e(m.from)}</span>
${m.answered ? icon('reply', { size: 13, color: t.muted, label: 'Beantwortet' }) : ''}
${account ? dotMark(t.accounts[m.account], 6) : ''}
<span style="flex: none; font-size: 12px; color: ${m.unread ? t.accentText : t.muted}; font-weight: ${strong}; ${tnum}">${e(m.date)}</span>
</span>
<span style="display: flex; align-items: center; gap: 6px">
<span style="flex: 1; min-width: 0; ${one} font-weight: ${strong}; color: ${m.unread ? t.text : t.subtle}">${mark(t, m.subject, word)}</span>
${extras}
</span>
<span style="display: flex; align-items: center; gap: 8px">
<span style="flex: 1; min-width: 0; ${one} font-size: 12px; color: ${t.muted}">${mark(t, m.preview, word)}</span>
${where}
</span>
</span>
</button></li>`;
}

export function groupRow(t, label, extra = '') {
  return `<li style="display: flex; align-items: center; gap: 8px; height: 26px; padding: 0 12px 0 26px; background: ${t.strip}; border-bottom: 1px solid ${t.line}; font-size: 11.5px; font-weight: 600; color: ${t.muted}">${e(label)}${extra}</li>`;
}

export function listPane(t, { focus = true, selected = 'm1', mode = 'inbox', word = '' } = {}) {
  const rows = (mode === 'search' ? searchHits : mode === 'account' ? inbox.filter((m) => m.group || m.account === 0) : inbox)
    .map((m) => {
      if (m.group) {
        const busy = m.group === 'Vom Server' ? `<span style="display: inline-flex; align-items: center; gap: 5px; margin-left: auto; font-weight: 400">${icon('sync', { size: 12 })}Archiv wird durchsucht …</span>` : '';
        return groupRow(t, m.group, busy);
      }
      return messageRow(t, m, { selected: m.id === selected, word, account: mode !== 'account' });
    })
    .join('\n');
  const head = mode === 'search'
    ? `<div style="display: flex; align-items: baseline; gap: 8px; padding: 11px 8px 0 14px">
<h2 style="flex: 1; min-width: 0; ${one} font-size: 15px; font-weight: 600">Suche: „${e(word)}“</h2>
<span style="flex: none; font-size: 12px; color: ${t.muted}; padding-right: 6px">5 Treffer</span>
</div>
<div style="display: flex; align-items: center; flex-wrap: wrap; gap: 8px; padding: 8px 10px 10px 14px">
${segmented(t, ['Alle Konten', 'Privat', 'Arbeit'], 0)}
<span style="flex: 1"></span>
<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 4px; height: 26px; padding: 0 6px; border: 0; border-radius: 5px; background: transparent; color: ${t.subtle}; font-size: 12px">Alle Ordner${icon('chevronDown', { size: 10, stroke: 1.8 })}</button>
</div>`
    : `<div style="display: flex; align-items: center; gap: 8px; padding: 8px 8px 0 14px">
<h2 style="flex: none; font-size: 15px; font-weight: 600">${mode === 'account' ? 'Posteingang' : 'Gemeinsamer Eingang'}</h2>
<span style="flex: 1; min-width: 0; ${one} font-size: 12px; color: ${t.muted}">${mode === 'account' ? 'Privat · 3 ungelesen' : '5 ungelesen'}</span>
${iconButton(t, 'columns', 'Ansicht: Liste oder Tabelle', { size: 28 })}
${iconButton(t, 'more', 'Weitere Befehle', { size: 28 })}
</div>
<div style="display: flex; align-items: center; flex-wrap: wrap; gap: 8px; padding: 6px 8px 10px 14px">
${segmented(t, ['Alle', 'Ungelesen', 'Markiert'], 0)}
<span style="flex: 1"></span>
<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 4px; height: 26px; padding: 0 6px; border: 0; border-radius: 5px; background: transparent; color: ${t.subtle}; font-size: 12px">Neueste zuerst${icon('chevronDown', { size: 10, stroke: 1.8 })}</button>
</div>`;
  return `<section aria-label="Nachrichten" style="flex: 1 1 384px; min-width: 0; height: 100%; display: flex; flex-direction: column; overflow: hidden; background: ${t.panel}; border: 1px solid ${focus ? t.selectEdge : t.edge}; border-radius: 8px">
<div style="flex: none; border-bottom: 1px solid ${t.line}">
${head}
</div>
<div style="position: relative; flex: 1; min-height: 0; overflow: hidden">
<ul>
${rows}
</ul>
<span aria-hidden="true" style="position: absolute; top: 4px; right: 3px; width: 5px; height: 190px; border-radius: 3px; background: ${t.thumb}; opacity: 0.8"></span>
</div>
</section>`;
}

// --- right pane: tabs ---------------------------------------------------------------------------------------------

export function tabStrip(t, tabs, { tools = '' } = {}) {
  const tab = ({ ic, label, active = false, closable = true, dirty = false }) =>
    `<div style="flex: 0 1 auto; min-width: 0; display: flex; align-items: center; gap: 2px; height: 36px; padding: 0 ${closable ? 4 : 12}px 0 12px; box-shadow: inset 0 -2px 0 ${active ? t.accent : 'transparent'}; background: ${active ? t.panel : 'transparent'}; border-right: 1px solid ${t.line}">
<button type="button"${active ? ' aria-current="true"' : ''} style="min-width: 0; display: flex; align-items: center; gap: 7px; height: 30px; padding: 0; border: 0; background: transparent; color: ${active ? t.text : t.muted}; font-size: 13px; font-weight: ${active ? 600 : 400}">${icon(ic, { size: 15, color: active ? t.accentText : t.muted })}<span style="min-width: 0; max-width: 220px; ${one}">${e(label)}</span>${dirty ? dotMark(t.muted, 6) : ''}</button>
${closable ? iconButton(t, 'close', label + ' schließen', { size: 22, iconSize: 11, color: t.muted }) : ''}
</div>`;
  return `<div style="flex: none; display: flex; align-items: stretch; min-height: 36px; background: ${t.strip}; border-bottom: 1px solid ${t.line}; border-radius: 7px 7px 0 0; overflow: hidden">
${tabs.map(tab).join('\n')}
<span style="flex: 1"></span>
${tools}
</div>`;
}

const sep = (t) => `<span aria-hidden="true" style="flex: none; width: 1px; height: 18px; margin: 0 4px; background: ${t.edge}"></span>`;

export const defaultTabs = (active) => [
  { ic: 'mail', label: 'Lesen', closable: false, active: active === 'read' },
  { ic: 'pen', label: 'Re: Angebot Solaranlage', active: active === 'compose', dirty: active !== 'compose' },
  { ic: 'globe', label: 'Förderrechner', active: active === 'web' },
];

// --- right pane: reading ------------------------------------------------------------------------------------------

function paperMail(t) {
  const blocked = (w, h, alt) =>
    `<span style="flex: none; display: inline-flex; align-items: center; gap: 6px; width: ${w}px; height: ${h}px; padding: 0 8px; border: 1px dashed #b9b9b9; color: #6a6a6a; font: 11px/1.2 ${fonts.ui}; background: rgba(0,0,0,0.03)">${icon('imageOff', { size: 14, color: '#7a7a7a' })}<span style="${one}">${alt}</span></span>`;
  const cell = 'padding: 7px 12px; border-bottom: 1px solid ' + t.paperLine + ';';
  return `<article id="mail" style="height: 100%; overflow: hidden; background: ${t.paper}; color: ${t.paperText}; border: 1px solid ${t.id === 'dark' ? t.edge : t.line}; padding: 16px 28px; font: 14px/1.55 ${fonts.ui}">
<div style="display: flex; align-items: center; gap: 14px; padding-bottom: 12px; border-bottom: 3px solid #1f1f1f">
${blocked(118, 34, 'Logo')}
<span style="font: 700 21px/1.2 ${fonts.mailSerif}; color: #7a2d24">Solarkontor Nordlicht</span>
</div>
<p style="margin-top: 14px">Hallo Frau Beispiel,</p>
<p style="margin-top: 10px">anbei das überarbeitete Angebot mit dem größeren Speicher. Die wichtigsten Änderungen auf einen Blick:</p>
<table style="margin-top: 12px; border-collapse: collapse; font-size: 13.5px; min-width: 420px"><thead><tr style="text-align: left; color: ${t.paperMuted}"><th style="${cell} font-weight: 600">Position</th><th style="${cell} font-weight: 600">Bisher</th><th style="${cell} font-weight: 600">Neu</th></tr></thead><tbody><tr><td style="${cell}">Speicher</td><td style="${cell}">7,5 kWh</td><td style="${cell} font-weight: 600">10 kWh</td></tr><tr><td style="${cell}">Montage</td><td style="${cell}">Kalenderwoche 9</td><td style="${cell} font-weight: 600">Kalenderwoche 7</td></tr></tbody></table>
<p style="margin-top: 12px">Die Förderung der Stadt können Sie mit unserem Rechner abschätzen: <a href="#mail" style="color: ${t.paperLink}">Förderrechner öffnen</a>. Passt Ihnen ein Telefonat am Donnerstag gegen 10 Uhr?</p>
<p style="margin-top: 12px">Viele Grüße<br>Jonas Richter</p>
<p style="margin-top: 12px; padding-top: 8px; border-top: 1px solid ${t.paperLine}; font-size: 12px; color: ${t.paperMuted}">Solarkontor Nordlicht GmbH · Hafenstraße 12 · 24103 Kiel</p>
</article>`;
}

export function readingPane(t) {
  const act = (ic, label, withText = false) =>
    withText
      ? `<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 6px; height: 28px; padding: 0 9px 0 7px; border: 1px solid transparent; border-radius: 6px; background: transparent; color: ${t.text}; font-size: 13px; white-space: nowrap">${icon(ic, { size: 16, color: t.subtle })}${label}</button>`
      : iconButton(t, ic, label, { size: 28 });
  const earlier = (initials, from, snippet, date, mine = false) =>
    `<li><button type="button" aria-expanded="false" style="display: flex; align-items: center; gap: 10px; width: 100%; height: 38px; padding: 0 20px; border: 0; border-top: 1px solid ${t.line}; background: transparent; color: ${t.text}; text-align: left">
${avatar(t, initials, 24, mine ? { bg: t.select, fg: t.accentText } : {})}
<span style="flex: none; width: 132px; ${one} color: ${t.subtle}">${e(from)}</span>
<span style="flex: 1; min-width: 0; ${one} font-size: 12px; color: ${t.muted}">${e(snippet)}</span>
<span style="flex: none; font-size: 12px; color: ${t.muted}; ${tnum}">${e(date)}</span>
</button></li>`;
  return `<div style="flex: 1; min-height: 0; display: flex; flex-direction: column; overflow: hidden">
<div style="flex: none; display: flex; align-items: center; flex-wrap: wrap; gap: 2px; min-height: 40px; padding: 4px 8px 4px 12px; border-bottom: 1px solid ${t.line}">
${act('reply', 'Antworten', true)}${act('replyAll', 'Allen antworten', true)}${act('forward', 'Weiterleiten', true)}
${sep(t)}
${act('archive', 'Archivieren')}${act('trash', 'Löschen')}${act('junk', 'Als Spam melden')}${act('move', 'Verschieben')}
${sep(t)}
${act('flag', 'Markieren')}${act('mailUnread', 'Als ungelesen kennzeichnen')}
<span style="flex: 1"></span>
${act('arrowUp', 'Vorherige Nachricht')}${act('arrowDown', 'Nächste Nachricht')}${act('more', 'Weitere Befehle')}
</div>
<div style="flex: none; padding: 14px 20px 12px 20px">
<h1 style="font-size: 18px; line-height: 1.3; font-weight: 600; text-wrap: balance">Angebot Solaranlage: Rückfragen zum Speicher</h1>
<div style="display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-top: 7px">
${labelChip(t, 'Privat', { color: t.accounts[0] })}${labelChip(t, 'Posteingang')}
<span style="font-size: 12px; color: ${t.muted}; margin-left: 2px">3 Nachrichten</span>
</div>
</div>
<ul aria-label="Unterhaltung" style="flex: none">
${earlier('AB', 'Ada Beispiel', 'Guten Tag Herr Richter, vielen Dank für das Angebot. Zwei Rückfragen: Lässt sich der Speicher …', '30. Nov.', true)}
${earlier('JR', 'Jonas Richter', 'Hallo Frau Beispiel, gern: Der Speicher lässt sich später erweitern, günstiger ist es aber …', '2. Dez.')}
</ul>
<div style="flex: none; display: flex; gap: 12px; padding: 12px 20px 10px 20px; border-top: 1px solid ${t.line}">
${avatar(t, 'JR', 36)}
<div style="flex: 1; min-width: 0">
<div style="display: flex; align-items: baseline; gap: 8px">
<span style="flex: none; font-weight: 600">Jonas Richter</span>
<span style="flex: 1; min-width: 0; ${one} font-size: 12px; color: ${t.muted}">&lt;jonas.richter@solarkontor-nordlicht.example&gt;</span>
<span style="flex: none; font-size: 12px; color: ${t.muted}; ${tnum}">Heute, 14:07</span>
</div>
<div style="display: flex; align-items: center; gap: 6px; margin-top: 1px; font-size: 12px; color: ${t.subtle}">
<span style="min-width: 0; ${one}">An: Ada Beispiel · Kopie: Lena Brandt</span>
<button type="button" aria-expanded="false" style="flex: none; display: inline-flex; align-items: center; gap: 3px; height: 20px; padding: 0 4px; border: 0; border-radius: 4px; background: transparent; color: ${t.muted}; font-size: 12px">Details${icon('chevronDown', { size: 9, stroke: 1.8 })}</button>
</div>
<div style="display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin-top: 10px">
${attachmentChip(t, 'PDF', 'Angebot_Solaranlage_v2.pdf', '248 KB')}
${attachmentChip(t, 'XLSX', 'Ertragsprognose.xlsx', '31 KB')}
</div>
</div>
</div>
${banner(t, 'warn', 'shield', 'Externe Inhalte wurden blockiert.', bannerButton(t, 'warn', 'Einmal anzeigen') + bannerButton(t, 'warn', 'Absender vertrauen'))}
<div style="flex: 1; min-height: 0; padding: 12px; background: ${t.well}">
${paperMail(t)}
</div>
</div>`;
}

export function rightPane(t, { tabs, body, focus = false }) {
  return `<section aria-label="Lesen und Schreiben" style="flex: 999 1 560px; min-width: 0; height: 100%; display: flex; flex-direction: column; overflow: hidden; background: ${t.panel}; border: 1px solid ${focus ? t.selectEdge : t.edge}; border-radius: 8px">
${tabStrip(t, tabs)}
${body}
</section>`;
}

// --- status line --------------------------------------------------------------------------------------------------

export function statusBar(t, { left, right } = {}) {
  const state = (color, text) => `<span style="display: inline-flex; align-items: center; gap: 6px; white-space: nowrap">${dotMark(color, 7)}${text}</span>`;
  const l = left ?? `<span style="display: inline-flex; align-items: center; gap: 6px; min-width: 0; ${one}">${icon('sync', { size: 13 })}Arbeit: Archiv wird abgeglichen · 1.240 von 5.300</span>`;
  const r = right ?? `${state(t.ok, 'Privat verbunden')}${state(t.ok, 'Arbeit verbunden')}<span style="white-space: nowrap; ${tnum}">Zuletzt abgeglichen 14:32</span>`;
  return `<footer style="flex: none; display: flex; align-items: center; flex-wrap: wrap; gap: 0 18px; min-height: 28px; padding: 0 14px; font-size: 12px; color: ${t.muted}">
<span style="flex: 1 1 240px; min-width: 0; display: flex; align-items: center; gap: 14px">${l}</span>
${r}
</footer>`;
}

// --- the window ---------------------------------------------------------------------------------------------------

export function windowShell(t, { header = {}, side = {}, list = {}, right, status = {} }) {
  return `<div style="height: 100vh; min-height: 600px; display: flex; flex-direction: column; background: ${t.canvas}; color: ${t.text}; font: 13px/1.4 ${fonts.ui}; -webkit-font-smoothing: antialiased">
${windowHeader(t, header)}
<main style="flex: 1 1 0; min-height: 0; display: flex; flex-wrap: wrap; align-content: flex-start; gap: 8px; padding: 8px 8px 0 6px; overflow: auto">
${sidebar(t, side)}
${listPane(t, list)}
${right}
</main>
${statusBar(t, status)}
</div>`;
}

export function screenRead(t) {
  return windowShell(t, { right: rightPane(t, { tabs: defaultTabs('read'), body: readingPane(t) }) });
}

// --- right pane: writing ------------------------------------------------------------------------------------------

export function recipientChip(t, initials, name, { invalid = false } = {}) {
  return `<span style="flex: none; display: inline-flex; align-items: center; gap: 6px; height: 24px; padding: 0 2px 0 3px; border-radius: 12px; background: ${invalid ? t.dangerSoft : t.raised}; border: 1px solid ${invalid ? t.dangerEdge : 'transparent'}; color: ${invalid ? t.danger : t.text}; font-size: 12.5px; white-space: nowrap">${avatar(t, initials, 18)}${e(name)}<button type="button" aria-label="${e(name)} entfernen" style="display: inline-flex; align-items: center; justify-content: center; width: 18px; height: 18px; padding: 0; border: 0; border-radius: 9px; background: transparent; color: ${t.muted}">${icon('close', { size: 9, stroke: 1.8 })}</button></span>`;
}

export function composePane(t) {
  const label = (id, text) => `<label for="${id}" style="flex: none; width: 62px; font-size: 12px; color: ${t.muted}">${text}</label>`;
  const row = (inner) => `<div style="display: flex; align-items: center; gap: 8px; min-height: 38px; padding: 5px 12px 5px 20px; border-bottom: 1px solid ${t.line}">${inner}</div>`;
  const fmt = (ic, name, active = false) => iconButton(t, ic, name, { size: 28, active });
  const letter = (ch, name, style, active = false) =>
    `<button type="button" aria-label="${name}" aria-pressed="${active}" title="${name}" style="flex: none; width: 28px; height: 28px; padding: 0; border: 1px solid transparent; border-radius: 6px; background: ${active ? t.select : 'transparent'}; color: ${active ? t.accentText : t.subtle}; font: ${style} 14px/1 ${fonts.mailSerif}">${ch}</button>`;
  const quoteLine = t.id === 'dark' ? t.edge : t.edge;
  return `<div style="flex: 1; min-height: 0; display: flex; flex-direction: column; overflow: hidden">
<div style="flex: none">
${row(`${label('c-from', 'Von')}<button type="button" id="c-from" style="flex: none; display: inline-flex; align-items: center; gap: 7px; height: 26px; padding: 0 8px; border: 1px solid ${t.edge}; border-radius: 6px; background: ${t.raised}; color: ${t.text}; font-size: 13px">${dotMark(t.accounts[0], 7)}Ada Beispiel &lt;ada@example.org&gt;${icon('chevronDown', { size: 10, stroke: 1.8, color: t.muted })}</button><span style="flex: 1"></span><button type="button" style="flex: none; height: 24px; padding: 0 6px; border: 0; border-radius: 5px; background: transparent; color: ${t.muted}; font-size: 12px">Blindkopie</button>`)}
${row(`${label('c-to', 'An')}<div style="flex: 1; min-width: 0; display: flex; align-items: center; flex-wrap: wrap; gap: 6px">${recipientChip(t, 'JR', 'Jonas Richter')}<input id="c-to" type="text" value="" style="flex: 1 1 80px; min-width: 60px; height: 24px; padding: 0; border: 0; outline: 0; background: transparent; font-size: 13px"></div>`)}
${row(`${label('c-cc', 'Kopie')}<div style="flex: 1; min-width: 0; display: flex; align-items: center; flex-wrap: wrap; gap: 6px">${recipientChip(t, 'LB', 'Lena Brandt')}<input id="c-cc" type="text" value="" style="flex: 1 1 80px; min-width: 60px; height: 24px; padding: 0; border: 0; outline: 0; background: transparent; font-size: 13px"></div>`)}
${row(`${label('c-subject', 'Betreff')}<input id="c-subject" type="text" value="Re: Angebot Solaranlage: Rückfragen zum Speicher" style="flex: 1; min-width: 0; height: 26px; padding: 0; border: 0; outline: 0; background: transparent; font-size: 13px; font-weight: 600">`)}
${row(`<span style="flex: none; width: 62px; font-size: 12px; color: ${t.muted}">Anhänge</span><div style="flex: 1; min-width: 0; display: flex; align-items: center; flex-wrap: wrap; gap: 8px">
<div style="flex: none; display: inline-flex; align-items: center; gap: 8px; height: 28px; padding: 0 2px 0 6px; background: ${t.well}; border: 1px solid ${t.edge}; border-radius: 6px"><span aria-hidden="true" style="flex: none; min-width: 28px; height: 16px; padding: 0 4px; border-radius: 3px; background: ${t.raised}; color: ${t.muted}; font: 600 9.5px/16px ${fonts.ui}; letter-spacing: 0.04em; text-align: center">PDF</span><span style="font-size: 12.5px">Dachskizze.pdf</span><span style="font-size: 11.5px; color: ${t.muted}">412 KB</span>${iconButton(t, 'close', 'Dachskizze.pdf entfernen', { size: 22, iconSize: 10, color: t.muted })}</div>
<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 6px; height: 28px; padding: 0 8px 0 6px; border: 1px dashed ${t.edge}; border-radius: 6px; background: transparent; color: ${t.subtle}; font-size: 12.5px">${icon('clip', { size: 14 })}Datei anhängen</button>
</div>`)}
</div>
<div style="flex: none; display: flex; align-items: center; flex-wrap: wrap; gap: 2px; min-height: 38px; padding: 4px 8px 4px 16px; background: ${t.strip}; border-bottom: 1px solid ${t.line}">
${letter('B', 'Fett', '700')}${letter('I', 'Kursiv', 'italic 400')}${letter('U', 'Unterstrichen', '400').replace('font:', 'text-decoration: underline; font:')}
${sep(t)}
${fmt('listBullet', 'Aufzählung', true)}${fmt('listNumber', 'Nummerierte Liste')}${fmt('quote', 'Zitat')}
${sep(t)}
${fmt('link', 'Link einfügen')}${fmt('image', 'Bild einfügen')}
${sep(t)}
${fmt('eraser', 'Formatierung entfernen')}
<span style="flex: 1"></span>
${segmented(t, ['Formatiert', 'Nur Text'], 0)}
${iconButton(t, 'external', 'In eigenem Fenster öffnen', { size: 28 })}
</div>
<div style="flex: 1; min-height: 0; overflow: hidden; padding: 20px 28px 0 28px; background: ${t.panel}; font-size: 14px; line-height: 1.6">
<p>Hallo Herr Richter,</p>
<p style="margin-top: 10px">vielen Dank für das überarbeitete Angebot. Donnerstag um 10 Uhr passt gut.</p>
<p style="margin-top: 10px">Zwei Punkte vorab:</p>
<ul style="margin-top: 4px; padding-left: 22px; list-style: disc">
<li>Bitte weisen Sie die Wallbox als eigene Position aus.</li>
<li>Gibt es den Speicher auch mit Notstromfunktion?<span aria-hidden="true" style="display: inline-block; width: 1.5px; height: 17px; margin-left: 1px; vertical-align: -3px; background: ${t.accent}"></span></li>
</ul>
<p style="margin-top: 10px">Viele Grüße<br>Ada Beispiel</p>
<div style="display: flex; align-items: center; gap: 8px; margin-top: 18px; font-size: 12px; color: ${t.muted}">
<span style="flex: 1; min-width: 0; ${one}">Am 8. Dezember 2026 um 14:07 schrieb Jonas Richter:</span>
<button type="button" style="flex: none; height: 24px; padding: 0 8px; border: 1px solid ${t.edge}; border-radius: 6px; background: transparent; color: ${t.subtle}; font-size: 12px">In Textzitat umwandeln</button>
</div>
<div style="margin-top: 8px; padding-left: 12px; border-left: 3px solid ${quoteLine}">
<div style="background: ${t.paper}; color: ${t.paperText}; border: 1px solid ${t.id === 'dark' ? t.edge : t.line}; padding: 14px 18px; font-size: 13.5px; line-height: 1.55">
<p>Hallo Frau Beispiel,</p>
<p style="margin-top: 8px">anbei das überarbeitete Angebot mit dem größeren Speicher. Die wichtigsten Änderungen auf einen Blick:</p>
<p style="margin-top: 8px; color: ${t.paperMuted}">Speicher: 10 kWh statt 7,5 kWh · Montage: Kalenderwoche 7 statt 9</p>
<p style="margin-top: 8px">Die Förderung der Stadt können Sie mit unserem Rechner abschätzen. Passt Ihnen ein Telefonat am Donnerstag gegen 10 Uhr?</p>
</div>
</div>
</div>
<div style="flex: none; display: flex; align-items: center; flex-wrap: wrap; gap: 8px; min-height: 50px; padding: 8px 12px 8px 20px; border-top: 1px solid ${t.line}; background: ${t.panel}">
${button(t, 'Senden', { kind: 'primary', ic: 'send', key: 'Strg+Enter', height: 32, pad: 14 })}
${button(t, 'Verwerfen', { kind: 'ghost', height: 32 })}
<span style="flex: 1"></span>
<span style="display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: ${t.muted}">${icon('check', { size: 13, color: t.ok })}Entwurf gespeichert, 14:31</span>
</div>
</div>`;
}

export function screenCompose(t) {
  return windowShell(t, {
    list: { focus: false },
    right: rightPane(t, { tabs: defaultTabs('compose'), body: composePane(t), focus: true }),
  });
}

// --- right pane: a browser tab (profile web) ----------------------------------------------------------------------

function webPage(t) {
  // A page of the web: it brings its own look, here the one of the sender's site.
  const field = (id, text, value, unit) =>
    `<div style="display: flex; flex-direction: column; gap: 4px"><label for="${id}" style="font-size: 12.5px; color: #555">${text}</label><div style="display: flex; align-items: center; gap: 8px"><input id="${id}" type="text" value="${value}" style="width: 110px; height: 34px; padding: 0 10px; border: 1px solid #b9b9b9; border-radius: 3px; background: #fff; color: #1f1f1f; font: 14px ${fonts.ui}"><span style="font-size: 13px; color: #555">${unit}</span></div></div>`;
  return `<div id="page" style="flex: 1; min-height: 0; overflow: hidden; background: #fbf8f3; color: #1f1f1f; font: 14px/1.55 ${fonts.ui}">
<div style="display: flex; align-items: center; flex-wrap: wrap; gap: 8px 24px; padding: 14px 32px; background: #7a2d24; color: #fff">
<span style="font: 700 19px/1.2 ${fonts.mailSerif}">Solarkontor Nordlicht</span>
<span style="flex: 1"></span>
<span style="font-size: 13px; opacity: 0.9">Anlagen</span><span style="font-size: 13px; opacity: 0.9">Speicher</span><span style="font-size: 13px; font-weight: 600; border-bottom: 2px solid #fff">Förderrechner</span><span style="font-size: 13px; opacity: 0.9">Kontakt</span>
</div>
<div style="max-width: 680px; padding: 28px 32px">
<h2 style="font: 700 26px/1.25 ${fonts.mailSerif}; color: #7a2d24">Förderrechner</h2>
<p style="margin-top: 8px; color: #444">Schätzen Sie in zwei Angaben ab, welchen Zuschuss die Stadt für Ihre Anlage vorsieht. Verbindlich ist allein der Bescheid des Förderamts.</p>
<div style="display: flex; flex-wrap: wrap; gap: 16px 28px; margin-top: 20px">
${field('w-kwp', 'Leistung der Anlage', '9,2', 'kWp')}
${field('w-kwh', 'Größe des Speichers', '10', 'kWh')}
</div>
<div style="margin-top: 22px; padding: 16px 18px; background: #fff; border: 1px solid #e2d9cc; border-left: 4px solid #7a2d24">
<div style="font-size: 12.5px; color: #555">Voraussichtlicher Zuschuss</div>
<div style="margin-top: 2px; font: 700 24px/1.3 ${fonts.mailSerif}">1.850 €</div>
<div style="margin-top: 6px; font-size: 12.5px; color: #555">Stand der Richtlinie: 1. Oktober 2026. <a href="#page" style="color: #7a2d24">Antragsformular herunterladen (PDF)</a></div>
</div>
</div>
</div>`;
}

export function webPane(t) {
  return `<div style="flex: 1; min-height: 0; display: flex; flex-direction: column; overflow: hidden">
<div style="flex: none; display: flex; align-items: center; flex-wrap: wrap; gap: 2px; min-height: 40px; padding: 4px 8px 4px 10px; border-bottom: 1px solid ${t.line}">
${iconButton(t, 'arrowLeft', 'Zurück', { size: 28 })}${iconButton(t, 'arrowRight', 'Vor', { size: 28, color: t.edge })}${iconButton(t, 'reload', 'Neu laden', { size: 28 })}
<label style="flex: 1 1 260px; min-width: 0; display: flex; align-items: center; gap: 8px; height: 28px; margin: 0 6px; padding: 0 10px; background: ${t.well}; border: 1px solid ${t.edge}; border-radius: 6px">
${icon('lock', { size: 14, color: t.ok, label: 'Verbindung verschlüsselt' })}
<input type="text" aria-label="Adresse" value="https://solarkontor-nordlicht.example/foerderrechner" style="flex: 1; min-width: 0; height: 24px; padding: 0; border: 0; outline: 0; background: transparent; font-size: 13px; color: ${t.text}">
</label>
${button(t, 'Im Standardbrowser öffnen', { ic: 'external', height: 28, pad: 10 })}
${iconButton(t, 'more', 'Suchen in der Seite, Zoom, Drucken', { size: 28 })}
</div>
${banner(t, 'info', 'shield', 'Tabs in JMail haben keinen Phishing-Schutz wie Chrome. Im Zweifel öffnest du die Seite im Standardbrowser.', bannerButton(t, 'info', 'Verstanden'))}
${webPage(t)}
<div style="flex: none; display: flex; align-items: center; flex-wrap: wrap; gap: 6px 12px; min-height: 40px; padding: 4px 8px 4px 14px; border-top: 1px solid ${t.line}; background: ${t.strip}">
${icon('download', { size: 15, color: t.muted })}
<span style="font-size: 12.5px">Antragsformular.pdf</span>
<span style="font-size: 12px; color: ${t.muted}; ${tnum}">1,2 MB · gespeichert in Downloads</span>
<span style="flex: 1"></span>
${button(t, 'Öffnen', { height: 26, pad: 10 })}${button(t, 'Im Ordner zeigen', { kind: 'ghost', height: 26, pad: 8 })}${iconButton(t, 'close', 'Hinweis schließen', { size: 26, iconSize: 11, color: t.muted })}
</div>
</div>`;
}

export function screenWeb(t) {
  const undoSend = `<span style="display: inline-flex; align-items: center; gap: 8px; min-width: 0">${icon('clock', { size: 13 })}<span style="min-width: 0; ${one}">„Re: Angebot Solaranlage“ wird in 8 s gesendet</span><button type="button" style="flex: none; height: 20px; padding: 0 8px; border: 1px solid ${t.edge}; border-radius: 5px; background: ${t.raised}; color: ${t.text}; font-size: 12px; font-weight: 600">Rückgängig</button></span>`;
  return windowShell(t, {
    header: { search: 'Solaranlage' },
    side: { selected: 'none' },
    list: { mode: 'search', word: 'Solaranlage', selected: 's1', focus: false },
    right: rightPane(t, { tabs: [defaultTabs('web')[0], defaultTabs('web')[2]], body: webPane(t), focus: true }),
    status: { left: undoSend },
  });
}

// --- reading a plain text message without a network ---------------------------------------------------------------

function paperPlain(t) {
  // The shell renders plain text itself, so it follows the theme: light paper, dark paper.
  const dark = t.id === 'dark';
  const bg = dark ? t.panel : t.paper;
  const fg = dark ? t.text : t.paperText;
  const quiet = dark ? t.muted : t.paperMuted;
  const link = dark ? t.accentText : t.paperLink;
  return `<article id="mail" style="height: 100%; overflow: hidden; background: ${bg}; color: ${fg}; border: 1px solid ${dark ? t.edge : t.line}; padding: 20px 28px; font: 14px/1.55 ${fonts.ui}">
<div style="max-width: 640px">
<p>Hallo Ada,</p>
<p style="margin-top: 12px">hättest du am zweiten Wochenende im Januar Zeit? Ich würde die Hütte reservieren, bevor sie weg ist. Zwei Nächte, Anreise am Freitagabend, und am Samstag die große Runde über den Kamm.</p>
<p style="margin-top: 12px">Die Hütte findest du hier: <a href="#mail" style="color: ${link}">https://huettenbuchung.example/kammblick</a></p>
<blockquote style="margin: 14px 0 0 0; padding: 2px 0 2px 12px; border-left: 3px solid ${dark ? t.edge : '#c8c8c8'}; color: ${quiet}">
<p>Am 2. Dezember schrieb Ada Beispiel:</p>
<p style="margin-top: 6px">Gern wieder im Winter. Sag Bescheid, wann du kannst, dann halte ich mir das Wochenende frei.</p>
</blockquote>
<p style="margin-top: 14px">Viele Grüße<br>Paul</p>
</div>
</article>`;
}

function readingPlainPane(t) {
  const act = (ic, label, withText = false) =>
    withText
      ? `<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 6px; height: 28px; padding: 0 9px 0 7px; border: 1px solid transparent; border-radius: 6px; background: transparent; color: ${t.text}; font-size: 13px; white-space: nowrap">${icon(ic, { size: 16, color: t.subtle })}${label}</button>`
      : iconButton(t, ic, label, { size: 28 });
  return `<div style="flex: 1; min-height: 0; display: flex; flex-direction: column; overflow: hidden">
<div style="flex: none; display: flex; align-items: center; flex-wrap: wrap; gap: 2px; min-height: 40px; padding: 4px 8px 4px 12px; border-bottom: 1px solid ${t.line}">
${act('reply', 'Antworten', true)}${act('replyAll', 'Allen antworten', true)}${act('forward', 'Weiterleiten', true)}
${sep(t)}
${act('archive', 'Archivieren')}${act('trash', 'Löschen')}${act('junk', 'Als Spam melden')}${act('move', 'Verschieben')}
${sep(t)}
${act('flag', 'Markieren')}${act('mailUnread', 'Als ungelesen kennzeichnen')}
<span style="flex: 1"></span>
${act('arrowUp', 'Vorherige Nachricht')}${act('arrowDown', 'Nächste Nachricht')}${act('more', 'Weitere Befehle')}
</div>
<div style="flex: none; padding: 14px 20px 12px 20px">
<h1 style="font-size: 18px; line-height: 1.3; font-weight: 600">Wanderung im Januar?</h1>
<div style="display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-top: 7px">
${labelChip(t, 'Privat', { color: t.accounts[0] })}${labelChip(t, 'Posteingang')}
</div>
</div>
<div style="flex: none; display: flex; gap: 12px; padding: 12px 20px 12px 20px; border-top: 1px solid ${t.line}">
${avatar(t, 'PL', 36)}
<div style="flex: 1; min-width: 0">
<div style="display: flex; align-items: baseline; gap: 8px">
<span style="flex: none; font-weight: 600">Paul Lindqvist</span>
<span style="flex: 1; min-width: 0; ${one} font-size: 12px; color: ${t.muted}">&lt;paul@lindqvist.example&gt;</span>
<span style="flex: none; font-size: 12px; color: ${t.muted}; ${tnum}">Sa., 5. Dez. 2026, 18:22</span>
</div>
<div style="display: flex; align-items: center; gap: 6px; margin-top: 1px; font-size: 12px; color: ${t.subtle}">
<span style="min-width: 0; ${one}">An: Ada Beispiel</span>
<button type="button" aria-expanded="false" style="flex: none; display: inline-flex; align-items: center; gap: 3px; height: 20px; padding: 0 4px; border: 0; border-radius: 4px; background: transparent; color: ${t.muted}; font-size: 12px">Details${icon('chevronDown', { size: 9, stroke: 1.8 })}</button>
</div>
</div>
</div>
${banner(t, 'info', 'cloudOff', 'Ohne Netz. Du kannst lesen, ordnen und schreiben; gesendet wird beim nächsten Kontakt.', bannerButton(t, 'info', 'Erneut verbinden'))}
<div style="flex: 1; min-height: 0; padding: 12px; background: ${t.well}">
${paperPlain(t)}
</div>
</div>`;
}

export function screenReadPlain(t) {
  const offline = (text) => `<span style="display: inline-flex; align-items: center; gap: 6px; white-space: nowrap">${dotMark(t.muted, 7)}${text}</span>`;
  const left = `<span style="display: inline-flex; align-items: center; gap: 6px; min-width: 0; ${one}">${icon('cloudOff', { size: 13 })}Ohne Netz seit 13:58 · 2 Änderungen warten im Postausgang</span>`;
  const right = `${offline('Privat ohne Netz')}${offline('Arbeit ohne Netz')}<span style="white-space: nowrap; ${tnum}">Zuletzt abgeglichen 13:57</span>`;
  const pane = `<section aria-label="Lesen" style="flex: 999 1 560px; min-width: 0; height: 100%; display: flex; flex-direction: column; overflow: hidden; background: ${t.panel}; border: 1px solid ${t.edge}; border-radius: 8px">
${readingPlainPane(t)}
</section>`;
  return windowShell(t, {
    side: { selected: 'privat-inbox', offline: true },
    list: { mode: 'account', selected: 'm10' },
    right: pane,
    status: { left, right },
  });
}
