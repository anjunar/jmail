// JMail line icons: 16 x 16 grid, stroke 1.5, round caps and joins. Simple geometry, so each glyph carries over
// to JavaFX (SVGPath or polyline, style classes glyph-stroke / glyph-outline as in JCommander).
const p = (d) => `<path d="${d}"></path>`;
const dot = (cx, cy, r = 1) => `<circle cx="${cx}" cy="${cy}" r="${r}" fill="currentColor" stroke="none"></circle>`;
const ring = (cx, cy, r) => `<circle cx="${cx}" cy="${cy}" r="${r}"></circle>`;
const box = (x, y, w, h, rx = 1) => `<rect x="${x}" y="${y}" width="${w}" height="${h}" rx="${rx}"></rect>`;

export const glyphs = {
  // folders and roles
  inbox: [p('M2.5 9.5 4.3 3.5h7.4l1.8 6'), p('M2.5 9.5v3a1 1 0 0 0 1 1h9a1 1 0 0 0 1-1v-3'), p('M2.5 9.5h3.2l.8 1.5h3l.8-1.5h3.2')],
  layers: [p('M8 2.5 13.5 5.5 8 8.5 2.5 5.5z'), p('M2.5 8.5 8 11.5l5.5-3'), p('M2.5 11.2 8 14.2l5.5-3')],
  draft: [p('M4 2.5h5l3 3v8H4z'), p('M9 2.5v3h3'), p('M6.2 9h3.6'), p('M6.2 11.2h2.4')],
  sent: [p('M14 2 7 9'), p('M14 2 9.5 14 7 9 2 6.5z')],
  archive: [box(2.5, 3, 11, 3.2, 0.8), p('M3.5 6.2v6.3a1 1 0 0 0 1 1h7a1 1 0 0 0 1-1V6.2'), p('M6.5 9h3')],
  trash: [p('M3 4.5h10'), p('M6 4.5V3h4v1.5'), p('M4.4 4.5 5 13.5h6l.6-9'), p('M6.9 7v4'), p('M9.1 7v4')],
  junk: [p('M5.5 2.5h5l3 3v5l-3 3h-5l-3-3v-5z'), p('M8 5.4v3.4'), dot(8, 10.9, 0.9)],
  flag: [p('M4 14V2.5'), p('M4 3h7.8l-1.9 2.8L11.8 8.6H4')],
  star: [p('M8 2.2 9.8 5.9l4 .6-2.9 2.8.7 4L8 11.4l-3.6 1.9.7-4L2.2 6.5l4-.6z')],
  folder: [p('M2 4.5a1 1 0 0 1 1-1h3l1.5 1.5H13a1 1 0 0 1 1 1V12a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1z')],
  outbox: [ring(8, 8, 6), p('M8 4.6V8l2.4 1.5')],
  tag: [p('M2.5 2.5h5l6 6-5 5-6-6z'), dot(5.4, 5.4, 0.9)],
  // arrows
  chevronRight: [p('M6 3.5 10.5 8 6 12.5')],
  chevronDown: [p('M3.5 6 8 10.5 12.5 6')],
  chevronLeft: [p('M10 3.5 5.5 8l4.5 4.5')],
  chevronUp: [p('M3.5 10 8 5.5l4.5 4.5')],
  arrowLeft: [p('M13 8H3'), p('M7 4 3 8l4 4')],
  arrowRight: [p('M3 8h10'), p('M9 4l4 4-4 4')],
  arrowUp: [p('M8 13V3'), p('M4 7l4-4 4 4')],
  arrowDown: [p('M8 3v10'), p('M4 9l4 4 4-4')],
  // actions
  search: [ring(7, 7, 4.5), p('M10.5 10.5 14 14')],
  compose: [p('M13.5 8.8v3.7a1 1 0 0 1-1 1h-9a1 1 0 0 1-1-1v-9a1 1 0 0 1 1-1h3.7'), p('M11.8 2.2l2 2L8 10l-2.6.6L6 8z')],
  pen: [p('M10.8 2.7l2.5 2.5L5.5 13l-3 .5.5-3z')],
  reply: [p('M6.5 4l-4 4 4 4'), p('M2.5 8h7a4 4 0 0 1 4 4v.5')],
  replyAll: [p('M5.2 4.3 1.5 8l3.7 3.7'), p('M9 4 5 8l4 4'), p('M5 8h5.5a3.5 3.5 0 0 1 3.5 3.5v1')],
  forward: [p('M9.5 4l4 4-4 4'), p('M13.5 8h-7a4 4 0 0 0-4 4v.5')],
  mail: [box(2, 3.5, 12, 9, 1), p('M2.5 4.5 8 8.5l5.5-4')],
  mailUnread: [p('M9.5 3.5H3a1 1 0 0 0-1 1v7a1 1 0 0 0 1 1h10a1 1 0 0 0 1-1V8'), p('M2.5 4.8 8 8.6l2-1.4'), dot(13, 3.8, 2)],
  move: [p('M2 4.5a1 1 0 0 1 1-1h3l1.5 1.5H13a1 1 0 0 1 1 1V12a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1z'), p('M6 9h4.2'), p('M8.7 7.4 10.3 9l-1.6 1.6')],
  more: [dot(3.5, 8, 1.15), dot(8, 8, 1.15), dot(12.5, 8, 1.15)],
  moreVertical: [dot(8, 3.5, 1.15), dot(8, 8, 1.15), dot(8, 12.5, 1.15)],
  clip: [p('M12.6 7.4 8 12a2.6 2.6 0 0 1-3.7-3.7l5-5a1.75 1.75 0 0 1 2.5 2.5L6.9 10.7a.9.9 0 0 1-1.3-1.3l4.3-4.3')],
  download: [p('M8 2.5v8'), p('M4.5 7.2 8 10.7l3.5-3.5'), p('M3 13.5h10')],
  external: [p('M9.5 2.5h4v4'), p('M13.5 2.5 8 8'), p('M11.5 9.5v3a1 1 0 0 1-1 1h-7a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1h3')],
  print: [p('M4.5 6V2.5h7V6'), box(2.5, 6, 11, 5, 1), p('M4.5 9.5h7v4h-7z')],
  plus: [p('M8 3v10'), p('M3 8h10')],
  close: [p('M4 4l8 8'), p('M12 4l-8 8')],
  check: [p('M3 8.5l3.2 3.2L13 5')],
  sync: [p('M13.2 6.2A5.5 5.5 0 0 0 3.6 5'), p('M2.8 9.8A5.5 5.5 0 0 0 12.4 11'), p('M13.4 2.6v3.6H9.8'), p('M2.6 13.4V9.8h3.6')],
  reload: [p('M13 8a5 5 0 1 1-1.6-3.7'), p('M13 2.5v3.2H9.8')],
  undo: [p('M5.5 3.5l-3 3 3 3'), p('M2.5 6.5h6.3a3.5 3.5 0 0 1 0 7H6')],
  send: [p('M14 2 7 9'), p('M14 2 9.5 14 7 9 2 6.5z')],
  filter: [p('M2.5 3.5h11L9.3 8.6v3.9l-2.6 1V8.6z')],
  sort: [p('M5 3v10'), p('M2.8 10.8 5 13l2.2-2.2'), p('M11 13V3'), p('M8.8 5.2 11 3l2.2 2.2')],
  sliders: [p('M2.5 4.5h4.8'), p('M10.8 4.5h2.7'), ring(9, 4.5, 1.7), p('M2.5 11.5h2.2'), p('M8.2 11.5h5.3'), ring(6.4, 11.5, 1.7)],
  user: [ring(8, 5.5, 2.6), p('M3 13.5a5 5 0 0 1 10 0')],
  menu: [p('M2.5 4.5h11'), p('M2.5 8h11'), p('M2.5 11.5h11')],
  columns: [box(2, 3, 12, 10, 1), p('M6.2 3v10')],
  rows: [p('M2.5 4h11'), p('M2.5 8h11'), p('M2.5 12h11')],
  // state and security
  lock: [box(3.5, 7, 9, 6.5, 1), p('M5.5 7V5a2.5 2.5 0 0 1 5 0v2')],
  shield: [p('M8 2l5 1.8V8c0 2.9-2 5-5 6-3-1-5-3.1-5-6V3.8z')],
  shieldCheck: [p('M8 2l5 1.8V8c0 2.9-2 5-5 6-3-1-5-3.1-5-6V3.8z'), p('M5.8 8.2 7.4 9.8l2.9-3.2')],
  image: [box(2, 3, 12, 10, 1), ring(5.6, 6.6, 1.1), p('M2.5 11.6 6 8.6l2.4 2 2-1.5 3.1 2.6')],
  imageOff: [p('M5 3h8a1 1 0 0 1 1 1v8'), p('M12.5 13H3a1 1 0 0 1-1-1V4.5'), p('M2 2l12 12'), p('M2.5 11.6 5.6 9')],
  warning: [p('M8 2.5 14 13H2z'), p('M8 6.6v3'), dot(8, 11.3, 0.85)],
  info: [ring(8, 8, 6), p('M8 7.3v3.6'), dot(8, 5.2, 0.85)],
  cloudOff: [p('M5.6 12.5h5.9a2.5 2.5 0 0 0 1.9-4.2'), p('M11 7.2A4 4 0 0 0 5.9 4.4'), p('M4.3 6.4a3.2 3.2 0 0 0 .3 6.1'), p('M2.5 2.5l11 11')],
  clock: [ring(8, 8, 6), p('M8 4.6V8l2.4 1.5')],
  globe: [ring(8, 8, 6), p('M2 8h12'), p('M8 2c2.2 2 2.2 10 0 12'), p('M8 2c-2.2 2-2.2 10 0 12')],
  bell: [p('M4 11.5V7.3a4 4 0 0 1 8 0v4.2'), p('M2.8 11.5h10.4'), p('M6.6 13.6a1.5 1.5 0 0 0 2.8 0')],
  key: [ring(5.2, 10.8, 2.7), p('M7.2 8.8 13.5 2.5'), p('M11 5l1.8 1.8'), p('M9.2 6.8l1.4 1.4')],
  // composer
  listBullet: [dot(3, 4, 0.95), dot(3, 8, 0.95), dot(3, 12, 0.95), p('M6.5 4h7'), p('M6.5 8h7'), p('M6.5 12h7')],
  listNumber: [p('M2.4 3h.9v2.6'), p('M2.2 9.2c.2-1 1.9-1 1.9 0 0 .7-1.9 1.4-1.9 2.2h2'), p('M6.8 4h6.7'), p('M6.8 8h6.7'), p('M6.8 12h6.7')],
  quote: [p('M3 3.5v9'), p('M6.5 5h7'), p('M6.5 8h7'), p('M6.5 11h4.4')],
  link: [p('M6.9 9.1a2.8 2.8 0 0 0 4 0l2-2a2.8 2.8 0 0 0-4-4l-.8.8'), p('M9.1 6.9a2.8 2.8 0 0 0-4 0l-2 2a2.8 2.8 0 0 0 4 4l.8-.8')],
  eraser: [p('M3 13.5h10'), p('M5.2 11.3 2.8 8.9a1 1 0 0 1 0-1.4l4.6-4.6a1 1 0 0 1 1.4 0l3.4 3.4a1 1 0 0 1 0 1.4L8.5 11.3z'), p('M6 5.9l3.9 3.9')],
  text: [p('M3.5 4V3h9v1'), p('M8 3v10'), p('M6.3 13h3.4')],
  // window
  winMin: [p('M4 8h8')],
  winMax: [box(4, 4, 8, 8, 0.8)],
  winClose: [p('M4.2 4.2l7.6 7.6'), p('M11.8 4.2l-7.6 7.6')],
};

/** An inline SVG icon. Decoration by default (aria-hidden); pass `label` when the icon stands alone as content. */
export function icon(name, { size = 16, color = 'currentColor', stroke = 1.5, label, style = '' } = {}) {
  const parts = glyphs[name];
  if (!parts) throw new Error('unknown icon ' + name);
  const a11y = label ? `role="img" aria-label="${label}"` : 'aria-hidden="true"';
  return `<svg ${a11y} width="${size}" height="${size}" viewBox="0 0 16 16" fill="none" stroke="${color}" stroke-width="${stroke}" stroke-linecap="round" stroke-linejoin="round" style="flex: none; display: block; color: ${color}; ${style}">${parts.join('')}</svg>`;
}

/** A filled variant for flags and stars that are set. */
export function iconFilled(name, { size = 16, color = 'currentColor', label, style = '' } = {}) {
  const parts = glyphs[name];
  const a11y = label ? `role="img" aria-label="${label}"` : 'aria-hidden="true"';
  return `<svg ${a11y} width="${size}" height="${size}" viewBox="0 0 16 16" fill="${color}" stroke="${color}" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" style="flex: none; display: block; color: ${color}; ${style}">${parts.join('')}</svg>`;
}
