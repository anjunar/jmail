// Dialogs and popovers of the desktop: windows of their own, so they may lie over a web area (ARCHITECTURE 11.5).
import { domainToASCII } from 'node:url';
import { e, one, tnum, keycap, button, iconButton, segmented, avatar, dotMark, banner, icon, fonts } from './kit.mjs';

const shadow = (t) => `0 16px 44px ${t.shadow}, 0 2px 6px ${t.shadow}`;

/** A dialog window: its own header with the title and the close button of the system, content, button bar. */
export function dialog(t, { title, width, body, footer = '', pad = '6px 18px 14px 18px' }) {
  return `<section aria-label="${e(title)}" style="flex: none; width: ${width}px; max-width: 100%; display: flex; flex-direction: column; background: ${t.panel}; border: 1px solid ${t.edge}; border-radius: 8px; box-shadow: ${shadow(t)}; overflow: hidden">
<header style="flex: none; display: flex; align-items: center; height: 40px; padding: 0 0 0 18px">
<h2 style="flex: 1; min-width: 0; ${one} font-size: 15px; font-weight: 600">${e(title)}</h2>
<button type="button" aria-label="Schließen" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 46px; height: 40px; padding: 0; border: 0; background: transparent; color: ${t.subtle}">${icon('winClose', { size: 16, stroke: 1.1 })}</button>
</header>
<div style="flex: 1; padding: ${pad}">
${body}
</div>
${footer ? `<footer style="flex: none; display: flex; align-items: center; flex-wrap: wrap; justify-content: flex-end; gap: 8px; padding: 10px 14px 14px 18px">${footer}</footer>` : ''}
</section>`;
}

export function field(t, id, label, value, { type = 'text', mono = false, help = '', focus = false, width = '100%' } = {}) {
  const ring = focus ? `border: 1px solid ${t.focus}; box-shadow: 0 0 0 2px ${t.id === 'dark' ? 'rgba(147,174,248,0.4)' : 'rgba(48,76,204,0.28)'};` : `border: 1px solid ${t.edge};`;
  return `<div style="display: flex; flex-direction: column; gap: 4px; width: ${width}">
<label for="${id}" style="font-size: 12px; color: ${t.subtle}">${label}</label>
<input id="${id}" type="${type}" value="${e(value)}" style="width: 100%; height: 32px; padding: 0 10px; background: ${t.well}; ${ring} border-radius: 6px; outline: 0; font-size: 13px;${mono ? ` font-family: ${fonts.mono};` : ''} color: ${t.text}">
${help ? `<span style="font-size: 12px; color: ${t.muted}">${help}</span>` : ''}
</div>`;
}

export function radio(t, on) {
  return `<span aria-hidden="true" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 16px; height: 16px; border-radius: 50%; border: 1.5px solid ${on ? t.accent : t.muted}; background: ${t.well}">${on ? dotMark(t.accent, 8) : ''}</span>`;
}

export function checkbox(t, on, text, id) {
  const boxLook = on ? `background: ${t.accent}; border: 1px solid ${t.accent}; color: ${t.onAccent};` : `background: ${t.well}; border: 1px solid ${t.muted}; color: transparent;`;
  return `<label for="${id}" style="display: flex; align-items: center; gap: 9px; min-height: 24px; font-size: 13px"><input id="${id}" type="checkbox"${on ? ' checked="checked"' : ''} style="position: absolute; opacity: 0; width: 1px; height: 1px"><span aria-hidden="true" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 16px; height: 16px; border-radius: 4px; ${boxLook}">${icon('check', { size: 11, stroke: 2.2 })}</span>${text}</label>`;
}

function selectBox(t, text, width = 180) {
  return `<button type="button" style="flex: none; display: inline-flex; align-items: center; gap: 8px; width: ${width}px; height: 30px; padding: 0 9px 0 10px; border: 1px solid ${t.edge}; border-radius: 6px; background: ${t.raised}; color: ${t.text}; font-size: 13px; text-align: left"><span style="flex: 1; min-width: 0; ${one}">${text}</span>${icon('chevronDown', { size: 10, stroke: 1.8, color: t.muted })}</button>`;
}

// --- Konto hinzufügen ---------------------------------------------------------------------------------------------

function accountSetup(t) {
  const step = (n, label, state) => {
    const look = state === 'done'
      ? `background: ${t.select}; color: ${t.accentText};`
      : state === 'now' ? `background: ${t.accent}; color: ${t.onAccent};` : `background: ${t.raised}; color: ${t.muted};`;
    return `<li style="flex: none; display: flex; align-items: center; gap: 7px"${state === 'now' ? ' aria-current="step"' : ''}><span aria-hidden="true" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: 22px; height: 22px; border-radius: 50%; font-size: 11.5px; font-weight: 600; ${look}">${state === 'done' ? icon('check', { size: 11, stroke: 2.2 }) : n}</span><span style="font-size: 12.5px; font-weight: ${state === 'now' ? 600 : 400}; color: ${state === 'next' ? t.muted : t.text}">${label}</span></li>`;
  };
  const line = `<li aria-hidden="true" style="flex: 1 1 12px; height: 1px; background: ${t.edge}"></li>`;
  const server = (role, host) => `<div style="display: flex; align-items: baseline; gap: 10px"><span style="flex: none; width: 138px; font-size: 12px; color: ${t.muted}">${role}</span><span style="min-width: 0; ${one} font: 12.5px ${fonts.mono}; color: ${t.text}">${host}</span></div>`;
  const option = (on, title, text, extra = '') => `<div style="display: flex; gap: 10px; padding: 10px 12px; border: 1px solid ${on ? t.accent : t.edge}; border-radius: 6px; background: ${on ? t.select : 'transparent'}">
<span style="padding-top: 2px">${radio(t, on)}</span>
<div style="flex: 1; min-width: 0"><div style="font-weight: 600">${title}</div><div style="margin-top: 1px; font-size: 12px; color: ${t.subtle}">${text}</div>${extra}</div>
</div>`;
  const body = `<ol style="display: flex; align-items: center; gap: 8px; padding: 6px 0 14px 0">
${step(1, 'Adresse', 'done')}${line}${step(2, 'Server', 'done')}${line}${step(3, 'Anmeldung', 'now')}${line}${step(4, 'Probe', 'next')}
</ol>
<div style="display: flex; flex-direction: column; gap: 12px">
<div style="padding: 10px 12px; background: ${t.well}; border: 1px solid ${t.edge}; border-radius: 6px">
<div style="display: flex; align-items: center; gap: 8px; margin-bottom: 6px">
${icon('check', { size: 14, color: t.ok })}<span style="flex: 1; font-weight: 600">Einstellungen für example.org gefunden</span>
<button type="button" style="flex: none; height: 22px; padding: 0 4px; border: 0; background: transparent; color: ${t.accentText}; font-size: 12px; font-weight: 600">Von Hand ändern</button>
</div>
<div style="display: flex; flex-direction: column; gap: 3px">
${server('Posteingang (IMAP)', 'imap.example.org : 993 · TLS')}
${server('Postausgang (SMTP)', 'smtp.example.org : 465 · TLS')}
</div>
<div style="margin-top: 7px; font-size: 12px; color: ${t.muted}">Aus der mitgelieferten Anbietertabelle. Niemand wurde gefragt.</div>
</div>
<div style="font-size: 12px; font-weight: 600; color: ${t.muted}">So meldet sich JMail an</div>
${option(true, 'Passwort oder App-Passwort', 'Es liegt im Schlüsselspeicher von Windows, nie in einer Datei.', `<div style="margin-top: 9px">${field(t, 'd-pass', 'Passwort für ada@example.org', 'correct-horse', { type: 'password', focus: true })}</div>`)}
${option(false, 'Beim Anbieter anmelden', 'Öffnet deinen Standardbrowser. JMail sieht dein Passwort nicht.')}
</div>`;
  const footer = `${button(t, 'Zurück', { kind: 'ghost' })}<span style="flex: 1"></span>${button(t, 'Abbrechen')}${button(t, 'Verbindung prüfen', { kind: 'primary' })}`;
  return dialog(t, { title: 'Konto hinzufügen', width: 520, body, footer });
}

// --- Einstellungen ------------------------------------------------------------------------------------------------

function settings(t) {
  const nav = (ic, label, on = false) =>
    `<li><button type="button"${on ? ' aria-current="page"' : ''} style="display: flex; align-items: center; gap: 9px; width: 100%; height: 30px; padding: 0 10px; border-radius: 6px; border: 1px solid ${on ? t.navSelEdge : 'transparent'}; background: ${on ? t.navSel : 'transparent'}; color: ${t.text}; font-weight: ${on ? 600 : 400}; text-align: left">${icon(ic, { size: 16, color: on ? t.accentText : t.muted })}${label}</button></li>`;
  const row = (label, control, help = '') => `<div style="display: flex; align-items: flex-start; flex-wrap: wrap; gap: 6px 16px; padding: 12px 0; border-bottom: 1px solid ${t.line}">
<div style="flex: 1 1 190px; min-width: 0"><div style="font-weight: 600">${label}</div>${help ? `<div style="margin-top: 2px; font-size: 12px; color: ${t.subtle}">${help}</div>` : ''}</div>
<div style="flex: none">${control}</div>
</div>`;
  const body = `<div style="display: flex; flex-wrap: wrap; min-height: 100%">
<nav aria-label="Bereiche" style="flex: 1 1 180px; max-width: 200px; padding: 6px 8px 14px 10px; background: ${t.canvas}; border-right: 1px solid ${t.line}">
<ul style="display: flex; flex-direction: column; gap: 1px">
${nav('sliders', 'Allgemein', true)}${nav('user', 'Konten')}${nav('mail', 'Lesen')}${nav('pen', 'Verfassen')}${nav('bell', 'Benachrichtigungen')}${nav('sync', 'Abgleich')}${nav('globe', 'Browser')}${nav('key', 'Tastatur')}
</ul>
</nav>
<div style="flex: 999 1 380px; min-width: 0; padding: 0 20px 14px 20px">
${row('Darstellung', segmented(t, ['System', 'Hell', 'Dunkel'], 0, { height: 30 }), 'System folgt der Einstellung von Windows.')}
${row('HTML-Post im dunklen Thema', segmented(t, ['Papier', 'Gedimmt', 'Dunkel'], 1, { height: 30 }), 'Gedimmt nimmt hellen Nachrichten das Grelle, ohne ihre Farben zu ändern.')}
${row('Nachrichtenliste', segmented(t, ['Drei Zeilen', 'Zwei Zeilen', 'Tabelle'], 0, { height: 30 }), 'Drei Zeilen zeigen die Vorschau des Textes.')}
${row('Sprache', selectBox(t, 'Deutsch', 150))}
<div style="display: flex; flex-direction: column; gap: 6px; padding: 12px 0 0 0">
<div style="font-weight: 600">Start und Ende</div>
${checkbox(t, true, 'JMail öffnet sich, wie es geschlossen wurde', 'd-restore')}
${checkbox(t, true, 'Im Infobereich weiterlaufen, wenn das Fenster schließt', 'd-tray')}
${checkbox(t, false, 'Mit Windows starten', 'd-autostart')}
</div>
</div>
</div>`;
  const footer = `<span style="flex: 1; font-size: 12px; color: ${t.muted}">Änderungen gelten sofort.</span>${button(t, 'Schließen')}`;
  return dialog(t, { title: 'Einstellungen', width: 800, body, footer, pad: '0' });
}

// --- Link öffnen --------------------------------------------------------------------------------------------------

function urlBox(t, scheme, host, rest, { danger = false, note = '' } = {}) {
  return `<div style="padding: 9px 11px; background: ${t.well}; border: 1px solid ${danger ? t.dangerEdge : t.edge}; border-radius: 6px; font: 12px/1.5 ${fonts.mono}; overflow-wrap: anywhere">
<span style="white-space: nowrap"><span style="color: ${t.muted}">${scheme}</span><span style="color: ${t.text}; font-weight: 500">${host}</span></span><wbr><span style="color: ${t.muted}">${rest}</span>
${note ? `<div style="margin-top: 4px; color: ${t.danger}">${note}</div>` : ''}
</div>`;
}

function linkDialog(t) {
  const body = `<div style="display: flex; flex-direction: column; gap: 10px">
<p style="color: ${t.subtle}">Im Brief steht <span style="color: ${t.text}; font-weight: 600">„Förderrechner öffnen“</span>. Der Link führt zu:</p>
${urlBox(t, 'https://', 'solarkontor-nordlicht.example', '/foerderrechner?ref=angebot')}
<div style="display: flex; align-items: center; gap: 7px; font-size: 12px; color: ${t.muted}">${icon('lock', { size: 13 })}Verschlüsselte Verbindung. Der Absender erfährt, dass du den Link geöffnet hast.</div>
</div>`;
  const footer = `${button(t, 'Abbrechen', { kind: 'ghost' })}<span style="flex: 1"></span>${button(t, 'Im Standardbrowser', { ic: 'external' })}${button(t, 'In JMail öffnen', { kind: 'primary' })}`;
  return dialog(t, { title: 'Link öffnen', width: 430, body, footer });
}

function linkWarning(t) {
  const shown = 'meіne-bank.example';
  const puny = domainToASCII(shown);
  const host = `me<span style="background: ${t.dangerSoft}; color: ${t.danger}; border-radius: 2px; padding: 0 1px">і</span>ne-bank.example`;
  const body = `<div style="display: flex; flex-direction: column; gap: 10px">
<div style="display: flex; gap: 10px; padding: 10px 12px; background: ${t.dangerSoft}; border: 1px solid ${t.dangerEdge}; border-radius: 6px; color: ${t.danger}">${icon('warning', { size: 16 })}<div style="flex: 1; min-width: 0"><div style="font-weight: 600">Verwechslungsgefahr</div><div style="margin-top: 1px; font-size: 12.5px">Die Adresse mischt lateinische und kyrillische Buchstaben. So werden bekannte Namen nachgeahmt.</div></div></div>
<p style="color: ${t.subtle}">Im Brief steht <span style="color: ${t.text}; font-weight: 600">„meine-bank.example/konto“</span>. Der Link führt zu:</p>
${urlBox(t, 'https://', host, '/konto/anmelden', { danger: true, note: `In Reinschrift: ${e(puny)}` })}
</div>`;
  const footer = `${button(t, 'Trotzdem im Standardbrowser öffnen', { kind: 'ghost' })}<span style="flex: 1"></span>${button(t, 'Nicht öffnen', { kind: 'primary' })}`;
  return dialog(t, { title: 'Link öffnen', width: 430, body, footer });
}

// --- Anhang -------------------------------------------------------------------------------------------------------

function attachmentWarning(t) {
  const body = `<div style="display: flex; flex-direction: column; gap: 10px">
<div style="display: flex; align-items: center; gap: 10px; padding: 9px 11px; background: ${t.well}; border: 1px solid ${t.warnEdge}; border-radius: 6px">
<span aria-hidden="true" style="flex: none; min-width: 34px; height: 20px; padding: 0 4px; border-radius: 3px; background: ${t.warnSoft}; color: ${t.warn}; font: 600 10px/20px ${fonts.ui}; letter-spacing: 0.04em; text-align: center">EXE</span>
<span style="flex: 1; min-width: 0; overflow-wrap: anywhere">Rechnung_Dezember.pdf<span style="font-weight: 600; color: ${t.warn}">.exe</span></span>
<span style="flex: none; font-size: 12px; color: ${t.muted}; ${tnum}">1,4 MB</span>
</div>
<p style="color: ${t.subtle}">Die Datei sieht aus wie ein PDF, ist aber ein Programm. Programme aus Briefen können deinem Rechner schaden.</p>
<p style="font-size: 12px; color: ${t.muted}">Von buchhaltung@rechnungs-service.example, bisher kein vertrauter Absender.</p>
</div>`;
  const footer = `${button(t, 'Trotzdem öffnen', { kind: 'ghost' })}<span style="flex: 1"></span>${button(t, 'Speichern unter …')}${button(t, 'Nicht öffnen', { kind: 'primary' })}`;
  return dialog(t, { title: 'Dieser Anhang ist ein Programm', width: 430, body, footer });
}

// --- Zertifikat ---------------------------------------------------------------------------------------------------

function certificate(t) {
  const pair = (k, v, mono = false) => `<div style="display: flex; align-items: baseline; gap: 10px"><span style="flex: none; width: 96px; font-size: 12px; color: ${t.muted}">${k}</span><span style="flex: 1; min-width: 0; overflow-wrap: anywhere;${mono ? ` font: 12px/1.5 ${fonts.mono};` : ''} color: ${t.text}">${v}</span></div>`;
  const body = `<div style="display: flex; flex-direction: column; gap: 10px">
<div style="display: flex; gap: 10px; padding: 10px 12px; background: ${t.dangerSoft}; border: 1px solid ${t.dangerEdge}; border-radius: 6px; color: ${t.danger}">${icon('warning', { size: 16 })}<div style="flex: 1; min-width: 0"><div style="font-weight: 600">JMail hat die Verbindung abgebrochen</div><div style="margin-top: 1px; font-size: 12.5px">Das Zertifikat von mail.werkstatt.example ist von keiner Stelle ausgestellt, der Windows vertraut. Es wurde nichts gesendet, auch kein Passwort.</div></div></div>
<div style="display: flex; flex-direction: column; gap: 4px; padding: 10px 12px; background: ${t.well}; border: 1px solid ${t.edge}; border-radius: 6px">
${pair('Konto', 'Arbeit')}
${pair('Ausgestellt für', 'mail.werkstatt.example')}
${pair('Aussteller', 'Werkstatt Interne CA')}
${pair('Gültig bis', '14. März 2027')}
${pair('Fingerabdruck', '7A:1F:C2:90:5B:E4:33:0D<br>8C:61:F7:2A:9E:04:B8:D5<br>36:CF:10:7B:E9:42:A8:5D<br>03:FE:6C:91:27:B4:D0:5A', true)}
</div>
${checkbox(t, false, 'Ich habe den Fingerabdruck mit meinem Anbieter verglichen', 'd-fp')}
</div>`;
  const footer = `${button(t, 'Ausnahme für dieses Konto speichern', { disabled: true })}<span style="flex: 1"></span>${button(t, 'Nicht verbinden', { kind: 'primary' })}`;
  return dialog(t, { title: 'Der Server ließ sich nicht prüfen', width: 470, body, footer });
}

// --- Befehlspalette (Popover) -------------------------------------------------------------------------------------

function palette(t) {
  const item = (label, hit, key, on = false, ic = 'archive') => {
    const i = label.toLowerCase().indexOf(hit);
    const text = i < 0 ? e(label) : `${e(label.slice(0, i))}<span style="color: ${t.accentText}; font-weight: 600">${e(label.slice(i, i + hit.length))}</span>${e(label.slice(i + hit.length))}`;
    return `<li><button type="button"${on ? ' aria-current="true"' : ''} style="display: flex; align-items: center; gap: 10px; width: 100%; height: 34px; padding: 0 10px; border: 0; border-radius: 4px; background: ${on ? t.select : 'transparent'}; color: ${t.text}; text-align: left">${icon(ic, { size: 16, color: on ? t.accentText : t.muted })}<span style="flex: 1; min-width: 0; ${one}">${text}</span>${key ? key.split(' ').map((k) => keycap(t, k)).join('<span style="width: 3px"></span>') : ''}</button></li>`;
  };
  return `<section aria-label="Befehlspalette" style="flex: none; width: 520px; max-width: 100%; padding: 6px; background: ${t.panel}; border: 1px solid ${t.edge}; border-radius: 8px; box-shadow: ${shadow(t)}">
<label style="display: flex; align-items: center; gap: 9px; height: 36px; padding: 0 10px; background: ${t.well}; border: 1px solid ${t.focus}; border-radius: 6px; box-shadow: 0 0 0 2px ${t.id === 'dark' ? 'rgba(147,174,248,0.4)' : 'rgba(48,76,204,0.28)'}; color: ${t.muted}">
${icon('search', { size: 15 })}
<input type="text" aria-label="Befehl suchen" value="arch" style="flex: 1; min-width: 0; height: 28px; padding: 0; border: 0; outline: 0; background: transparent; font-size: 14px; color: ${t.text}">
${keycap(t, 'Esc')}
</label>
<ul style="display: flex; flex-direction: column; gap: 1px; margin-top: 6px">
${item('Nachricht archivieren', 'arch', 'E', true, 'archive')}
${item('Gehe zu: Archiv (Privat)', 'arch', '', false, 'folder')}
${item('Gehe zu: Archiv (Arbeit)', 'arch', '', false, 'folder')}
${item('Unterhaltung archivieren und nächste öffnen', 'arch', 'Umschalt+E', false, 'archive')}
${item('Suche: nur im Archiv', 'arch', '', false, 'search')}
</ul>
<div style="display: flex; align-items: center; gap: 12px; margin-top: 6px; padding: 7px 10px 3px 10px; border-top: 1px solid ${t.line}; font-size: 12px; color: ${t.muted}">
<span style="display: inline-flex; align-items: center; gap: 5px">${keycap(t, '↑')}${keycap(t, '↓')}wählen</span>
<span style="display: inline-flex; align-items: center; gap: 5px">${keycap(t, 'Enter')}ausführen</span>
<span style="flex: 1"></span><span>Gilt für 1 gewählte Nachricht</span>
</div>
</section>`;
}

// --- Konten (Popover an der Kopfleiste) ---------------------------------------------------------------------------

function accountsPopover(t) {
  const account = (color, name, address, state) => `<li style="display: flex; align-items: center; gap: 10px; padding: 8px 10px">
${dotMark(color, 9)}
<div style="flex: 1; min-width: 0"><div style="font-weight: 600">${name}</div><div style="${one} font-size: 12px; color: ${t.muted}">${address}</div></div>
${state}
</li>`;
  const ok = `<span style="flex: none; display: inline-flex; align-items: center; gap: 5px; font-size: 12px; color: ${t.ok}">${icon('check', { size: 13 })}verbunden</span>`;
  const login = `<button type="button" style="flex: none; height: 26px; padding: 0 10px; border: 1px solid ${t.warnEdge}; border-radius: 6px; background: ${t.warnSoft}; color: ${t.warn}; font-size: 12px; font-weight: 600">Anmelden</button>`;
  const cmd = (ic, label, key = '', toggle = null) => `<li><button type="button" style="display: flex; align-items: center; gap: 10px; width: 100%; height: 32px; padding: 0 10px; border: 0; border-radius: 4px; background: transparent; color: ${t.text}; text-align: left">${icon(ic, { size: 16, color: t.muted })}<span style="flex: 1">${label}</span>${key ? keycap(t, key) : ''}${toggle === null ? '' : `<span aria-hidden="true" style="flex: none; display: inline-flex; align-items: center; width: 30px; height: 18px; padding: 2px; border-radius: 9px; background: ${toggle ? t.accent : t.edge}; justify-content: ${toggle ? 'flex-end' : 'flex-start'}"><span style="width: 14px; height: 14px; border-radius: 50%; background: ${toggle ? t.onAccent : t.panel}"></span></span>`}</button></li>`;
  return `<section aria-label="Konten" style="flex: none; width: 300px; max-width: 100%; padding: 4px; background: ${t.panel}; border: 1px solid ${t.edge}; border-radius: 8px; box-shadow: ${shadow(t)}">
<ul>
${account(t.accounts[0], 'Privat', 'ada@example.org', ok)}
${account(t.accounts[1], 'Arbeit', 'ada.beispiel@werkstatt.example', login)}
</ul>
<div style="margin: 0 10px 4px 29px; font-size: 12px; color: ${t.warn}">Arbeit: Der Zugang ist abgelaufen. Deine Post bleibt lesbar.</div>
<ul style="padding-top: 4px; border-top: 1px solid ${t.line}">
${cmd('plus', 'Konto hinzufügen …')}
${cmd('cloudOff', 'Offline arbeiten', '', false)}
${cmd('sync', 'Alle Konten abgleichen', 'F5')}
${cmd('sliders', 'Einstellungen', 'Strg+,')}
</ul>
</section>`;
}

export function screenDialogs(t) {
  const row = (inner) => `<div style="display: flex; align-items: flex-start; flex-wrap: wrap; gap: 32px">${inner}</div>`;
  return `<div style="width: 1440px; min-height: 1400px; display: flex; flex-direction: column; gap: 36px; padding: 44px 40px; background: ${t.canvas}; color: ${t.text}; font: 13px/1.4 ${fonts.ui}; -webkit-font-smoothing: antialiased">
${row(accountSetup(t) + settings(t))}
${row(linkDialog(t) + linkWarning(t) + attachmentWarning(t))}
${row(certificate(t) + palette(t) + accountsPopover(t))}
</div>`;
}
