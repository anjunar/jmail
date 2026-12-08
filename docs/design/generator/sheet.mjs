// node sheet.mjs <out> <w> <h> <name...> : several previews side by side in one picture
import fs from 'node:fs'; import path from 'node:path'; import { shoot } from './shoot.mjs';
const [out, w, h, ...names] = process.argv.slice(2);
const dir = path.resolve('..', 'preview');
const html = path.join(dir, `sheet-${out}.html`);
fs.writeFileSync(html, `<!doctype html><meta charset="utf-8"><body style="margin:0;display:flex;gap:16px;padding:16px;background:#777">${names.map((n) => `<iframe src="${n}.html" style="flex:none;border:0;width:${w}px;height:${h}px"></iframe>`).join('')}</body>`);
console.log(shoot(html, path.join(dir, `sheet-${out}.png`), names.length * (+w + 16) + 16, +h + 32));
