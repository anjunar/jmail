// Building blocks of the desktop design. Every function takes the theme `t` and returns static markup with inline styles.
import { icon, iconFilled } from './icons.mjs';
import { fonts } from './tokens.mjs';

export const e = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
export const one = 'white-space: nowrap; overflow: hidden; text-overflow: ellipsis;';
export const tnum = 'font-variant-numeric: tabular-nums;';

export function keycap(t, text, { onAccent = false } = {}) {
  const look = onAccent
    ? `background: rgba(255,255,255,0.16); border: 1px solid rgba(255,255,255,0.22); color: ${t.onAccent};`
    : `background: ${t.panel}; border: 1px solid ${t.edge}; color: ${t.muted};`;
  if (onAccent && t.id === 'dark')
    return `<span style="flex: none; font: 10.5px/16px ${fonts.mono}; padding: 0 5px; border-radius: 3px; background: rgba(16,17,20,0.12); border: 1px solid rgba(16,17,20,0.2); color: ${t.onAccent}; white-space: nowrap">${e(text)}</span>`;
  return `<span style="flex: none; font: 10.5px/16px ${fonts.mono}; padding: 0 5px; border-radius: 3px; ${look} white-space: nowrap">${e(text)}</span>`;
}

/** A push button. kind: standard | primary | ghost | danger | quiet(warn bar) */
export function button(t, text, { kind = 'standard', ic, key, height = 30, grow = false, weight, pad = 12, disabled = false, focus = false, state } = {}) {
  let look;
  if (kind === 'primary')
    look = `background: ${state === 'hover' ? t.accentHover : t.accent}; border: 1px solid ${state === 'hover' ? t.accentHover : t.accent}; color: ${t.onAccent}; font-weight: 600;`;
  else if (kind === 'danger')
    look = `background: ${t.dangerFill}; border: 1px solid ${t.dangerFill}; color: ${t.onDanger}; font-weight: 600;`;
  else if (kind === 'ghost')
    look = `background: ${state === 'hover' ? t.hover : 'transparent'}; border: 1px solid transparent; color: ${t.subtle};`;
  else if (kind === 'link')
    look = `background: transparent; border: 1px solid transparent; color: ${t.accentText}; font-weight: 600;`;
  else
    look = `background: ${state === 'hover' ? t.pressed : t.raised}; border: 1px solid ${t.edge}; color: ${t.text};`;
  if (weight) look += ` font-weight: ${weight};`;
  const ring = focus ? ` box-shadow: 0 0 0 2px ${t.canvas === '#101114' ? 'rgba(147,174,248,0.45)' : 'rgba(48,76,204,0.32)'}; border-color: ${t.focus};` : '';
  const dis = disabled ? ' opacity: 0.45;' : '';
  return `<button type="button"${disabled ? ' disabled="disabled"' : ''} style="flex: ${grow ? '1 1 auto' : 'none'}; display: inline-flex; align-items: center; justify-content: center; gap: 7px; height: ${height}px; padding: 0 ${pad}px; border-radius: 6px; font-size: 13px; white-space: nowrap; ${look}${ring}${dis}">${ic ? icon(ic, { size: 16 }) : ''}<span>${e(text)}</span>${key ? keycap(t, key, { onAccent: kind === 'primary' }) : ''}</button>`;
}

/** A square button that shows only an icon; `label` names it. */
export function iconButton(t, ic, label, { size = 30, active = false, color, iconSize = 16, filled = false, state } = {}) {
  const fg = color || (active ? t.accentText : t.subtle);
  const bg = active ? t.select : state === 'hover' ? t.hover : 'transparent';
  const glyph = filled ? iconFilled(ic, { size: iconSize, color: fg }) : icon(ic, { size: iconSize, color: fg });
  return `<button type="button" aria-label="${e(label)}" title="${e(label)}" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: ${size}px; height: ${size}px; padding: 0; border: 1px solid transparent; border-radius: 6px; background: ${bg}; color: ${fg}">${glyph}</button>`;
}

/** One framed row of choices; the chosen one is raised in the accent tint (Scala EE UI: SegmentedBar). */
export function segmented(t, items, chosen = 0, { height = 26 } = {}) {
  const seg = (label, on) =>
    `<button type="button" aria-pressed="${on}" style="height: ${height - 6}px; padding: 0 10px; border: 0; border-radius: 4px; font-size: 12px; white-space: nowrap; background: ${on ? t.select : 'transparent'}; color: ${on ? t.accentText : t.muted}; font-weight: ${on ? 600 : 400}">${e(label)}</button>`;
  return `<div style="flex: none; display: inline-flex; align-items: center; gap: 2px; height: ${height}px; padding: 2px; background: ${t.well}; border: 1px solid ${t.edge}; border-radius: 6px">${items.map((l, i) => seg(l, i === chosen)).join('')}</div>`;
}

export function avatar(t, initials, size = 28, { bg, fg } = {}) {
  return `<span aria-hidden="true" style="flex: none; display: inline-flex; align-items: center; justify-content: center; width: ${size}px; height: ${size}px; border-radius: 50%; background: ${bg || t.raised}; color: ${fg || t.subtle}; font-size: ${Math.round(size * 0.39)}px; font-weight: 600; letter-spacing: 0.01em">${e(initials)}</span>`;
}

export function dotMark(color, size = 8, style = '') {
  return `<span aria-hidden="true" style="flex: none; width: ${size}px; height: ${size}px; border-radius: 50%; background: ${color}; ${style}"></span>`;
}

export function countBadge(t, n, { strong = false } = {}) {
  return strong
    ? `<span style="flex: none; font-size: 12px; font-weight: 600; color: ${t.accentText}; ${tnum}">${n}</span>`
    : `<span style="flex: none; font-size: 12px; color: ${t.muted}; ${tnum}">${n}</span>`;
}

/** A banner of JMail above the mail: kind warn | danger | info | ok. */
export function banner(t, kind, ic, text, actions = '') {
  const c = {
    warn: [t.warnSoft, t.warnEdge, t.warn, t.warnIcon],
    danger: [t.dangerSoft, t.dangerEdge, t.danger, t.danger],
    ok: [t.okSoft, t.okEdge, t.ok, t.ok],
    info: [t.select, t.selectEdge, t.text, t.accentText],
  }[kind];
  return `<div style="display: flex; align-items: center; flex-wrap: wrap; gap: 6px 10px; min-height: 40px; padding: 5px 12px 5px 14px; background: ${c[0]}; border-top: 1px solid ${c[1]}; border-bottom: 1px solid ${c[1]}; color: ${c[2]}">${icon(ic, { size: 16, color: c[3] })}<span style="flex: 1 1 200px; min-width: 0; font-size: 13px">${text}</span>${actions}</div>`;
}

/** A small button inside a banner: quiet frame in the banner's colour. */
export function bannerButton(t, kind, text) {
  const c = { warn: [t.warnEdge, t.warn], danger: [t.dangerEdge, t.danger], ok: [t.okEdge, t.ok], info: [t.selectEdge, t.accentText] }[kind];
  return `<button type="button" style="flex: none; height: 26px; padding: 0 10px; border: 1px solid ${c[0]}; border-radius: 6px; background: ${t.panel}; color: ${c[1]}; font-size: 12px; font-weight: 600; white-space: nowrap">${e(text)}</button>`;
}

/** An attachment as a chip: type mark, name, size, save. */
export function attachmentChip(t, ext, name, size, { warn = false } = {}) {
  const mark = warn ? t.warnIcon : t.muted;
  return `<div style="flex: none; display: inline-flex; align-items: center; gap: 8px; height: 34px; padding: 0 4px 0 8px; max-width: 100%; background: ${t.well}; border: 1px solid ${warn ? t.warnEdge : t.edge}; border-radius: 6px">
<span aria-hidden="true" style="flex: none; min-width: 30px; height: 18px; padding: 0 4px; border-radius: 3px; background: ${t.raised}; color: ${mark}; font: 600 9.5px/18px ${fonts.ui}; letter-spacing: 0.04em; text-align: center">${e(ext)}</span>
<span style="min-width: 0; ${one} font-size: 12.5px; color: ${t.text}">${e(name)}</span>
<span style="flex: none; font-size: 11.5px; color: ${t.muted}; ${tnum}">${e(size)}</span>
${iconButton(t, 'download', name + ' speichern', { size: 26 })}
</div>`;
}

/** A label of the message: folder, keyword. */
export function labelChip(t, text, { color } = {}) {
  return `<span style="flex: none; display: inline-flex; align-items: center; gap: 6px; height: 20px; padding: 0 8px; border-radius: 10px; background: ${t.raised}; color: ${t.subtle}; font-size: 11.5px; white-space: nowrap">${color ? dotMark(color, 6) : ''}${e(text)}</span>`;
}

export { icon, iconFilled, fonts };
