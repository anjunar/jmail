// Renders a standalone preview page to a PNG with a headless Edge or Chrome: node shoot.mjs <html> <png> <width> <height> [scale]
// The browser comes from JMAIL_DESIGN_BROWSER, else Edge at its usual place on Windows. Only the page is captured, never the screen.
import { spawnSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';
import path from 'node:path';
import fs from 'node:fs';

const edge = process.env.JMAIL_DESIGN_BROWSER || 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';

export function shoot(html, png, width, height, scale = 1) {
  const profile = path.resolve(path.dirname(new URL(import.meta.url).pathname.replace(/^\/(\w:)/, '$1')), '..', 'edge-profile');
  fs.mkdirSync(profile, { recursive: true });
  if (fs.existsSync(png)) fs.unlinkSync(png);
  const args = [
    '--headless=new', '--disable-gpu', '--hide-scrollbars', '--no-first-run', '--no-default-browser-check',
    '--disable-extensions', '--disable-sync', '--disable-background-networking',
    `--user-data-dir=${profile}`,
    `--force-device-scale-factor=${scale}`,
    `--window-size=${width},${height}`,
    '--virtual-time-budget=6000',
    `--screenshot=${png}`,
    pathToFileURL(html).href,
  ];
  const r = spawnSync(edge, args, { encoding: 'utf8', timeout: 60000 });
  if (!fs.existsSync(png)) throw new Error('no screenshot: ' + (r.stderr || r.error));
  return png;
}

if (process.argv[1] && process.argv[1].endsWith('shoot.mjs')) {
  const [html, png, w, h, s] = process.argv.slice(2);
  console.log(shoot(path.resolve(html), path.resolve(png), +w, +h, s ? +s : 1));
}
