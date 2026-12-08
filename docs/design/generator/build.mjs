// node build.mjs [filter] [--shoot] : draws every screen of screens.mjs in both themes. It writes the artboards of the
// design canvas to ../out/project and the same markup as standalone pages to ../preview; --shoot adds a PNG of each page.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { themes } from './tokens.mjs';
import { artboard, preview } from './page.mjs';
import { shoot } from './shoot.mjs';
import { screens } from './screens.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const outDir = path.resolve(here, '..', 'out', 'project');
const prevDir = path.resolve(here, '..', 'preview');
fs.mkdirSync(outDir, { recursive: true });
fs.mkdirSync(prevDir, { recursive: true });

const args = process.argv.slice(2);
const doShoot = args.includes('--shoot');
const filter = args.find((a) => !a.startsWith('--'));

export function fileOf(screen, t) {
  if (screen.main && t.id === 'light') return 'Main.dc.html';
  if (screen.single) return `${screen.key}.dc.html`;
  return `${screen.key}-${t.name}.dc.html`;
}

for (const screen of screens) {
  for (const t of Object.values(themes)) {
    if (screen.themes && !screen.themes.includes(t.id)) continue;
    const name = fileOf(screen, t);
    if (filter && !name.toLowerCase().includes(filter.toLowerCase())) continue;
    const body = screen.render(t, themes);
    const title = screen.single ? screen.title : `${screen.title} · ${t.name}`;
    fs.writeFileSync(path.join(outDir, name), artboard({ title, font: screen.font, t, body, w: screen.w, h: screen.h }));
    const html = path.join(prevDir, name.replace('.dc.html', '.html'));
    fs.writeFileSync(html, preview({ title, font: screen.font, t, body, w: screen.w, h: screen.h }));
    let note = '';
    if (doShoot) {
      const png = html.replace(/\.html$/, '.png');
      shoot(html, png, screen.w, screen.h, screen.scale || 1);
      note = ' -> ' + path.basename(png);
    }
    console.log(name, (fs.statSync(path.join(outDir, name)).size / 1024).toFixed(1) + ' KB' + note);
  }
}
