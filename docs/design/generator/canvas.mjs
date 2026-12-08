// node canvas.mjs [createdAt] : writes out/project/canvas.json from the registry. Rows of one page stack downwards;
// a screen with two themes puts hell left and dunkel right.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { themes } from './tokens.mjs';
import { screens, pages } from './screens.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const outDir = path.resolve(here, '..', 'out', 'project');
const createdAt = process.argv[2] || new Date().toISOString().replace(/\.\d+Z$/, 'Z');

const GAP_X = 80, GAP_Y = 120;
const boards = {};
const order = [];
const cursorY = {};   // next free y per page
const rowY = {};      // y of a named row per page
const rowX = {};      // next free x of a named row

for (const s of screens) {
  const list = Object.values(themes).filter((t) => !s.themes || s.themes.includes(t.id));
  for (const t of list) {
    const rowKey = `${s.page}/${s.row ?? s.key}${s.rowPerTheme ? '/' + t.id : ''}`;
    if (!(rowKey in rowY)) {
      rowY[rowKey] = cursorY[s.page] ?? 0;
      rowX[rowKey] = 0;
      cursorY[s.page] = rowY[rowKey] + s.h + GAP_Y;
    }
    const name = s.main && t.id === 'light' ? 'Main.dc.html' : s.single ? `${s.key}.dc.html` : `${s.key}-${t.name}.dc.html`;
    const entry = { x: rowX[rowKey], y: rowY[rowKey], w: s.w, h: s.h, title: s.single ? s.title : `${s.title} · ${t.name}`, page: s.page };
    if (s.fill) entry.expand = 'fill';
    boards[name] = entry;
    order.push(name);
    rowX[rowKey] += s.w + GAP_X;
    cursorY[s.page] = Math.max(cursorY[s.page] ?? 0, rowY[rowKey] + s.h + GAP_Y);
  }
}

const usedPages = pages.filter((p) => Object.values(boards).some((b) => b.page === p.id));
const index = {
  v: 3,
  createdOnFiles: { v: 1, at: createdAt },
  title: 'JMail Design',
  launch: { view: 'canvas', page: usedPages[0].id },
  pages: usedPages,
  boards,
  order,
  notes: {},
  designSystems: [],
};
fs.writeFileSync(path.join(outDir, 'canvas.json'), JSON.stringify(index, null, 1));
console.log(JSON.stringify(index, null, 1));
