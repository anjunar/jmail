// node zoom.mjs <previewName> <x> <y> [scale=2] [w=1440] [h=900] [outW=1400] [outH=800]: a magnified region of a preview page
import fs from 'node:fs'; import path from 'node:path'; import { shoot } from './shoot.mjs';
const [name, x = 0, y = 0, scale = 2, w = 1440, h = 900, ow = 1400, oh = 800] = process.argv.slice(2);
const dir = path.resolve('..', 'preview');
const html = path.join(dir, `zoom-${name}.html`);
fs.writeFileSync(html, `<!doctype html><meta charset="utf-8"><body style="margin:0;overflow:hidden;background:#888"><iframe src="${name}.html" style="border:0;width:${w}px;height:${h}px;transform:scale(${scale});transform-origin:0 0;margin-left:${-x * scale}px;margin-top:${-y * scale}px"></iframe></body>`);
const png = path.join(dir, `zoom-${name}-${x}-${y}.png`);
console.log(shoot(html, png, +ow, +oh));
