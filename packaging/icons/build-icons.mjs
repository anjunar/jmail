// Builds JMail's application icon in every size the three systems ask for, from one drawing.
// Needs Node and rsvg-convert (MSYS2 "mingw-w64-ucrt-x86_64-librsvg", or librsvg on Linux/macOS).
//   node packaging/icons/build-icons.mjs
// Writes next to this script: jmail.svg, jmail-macos.svg, png/jmail-<n>.png,
// jmail.ico (Windows) and jmail.icns (macOS). The results are checked in; run it again after a change.
import { execFileSync } from "node:child_process";
import { mkdirSync, readFileSync, unlinkSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));

/** The drawing: an ink tile (the accent -jm-accent of DESIGN.md, option A of Q-D1) with a letter of paper on it,
 *  its flap drawn in ink. The shapes are bold so that the letter still reads at 16 px. `inset` is the empty margin
 *  around the tile (macOS draws its icons on a smaller body within the canvas), `radius` its corners. */
function svg({ inset, radius }) {
  const size = 1024 - 2 * inset;
  // The letter is laid out for the full 1024 tile and scaled into the body.
  const scale = size / 1024;
  return `<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">
  <defs>
    <linearGradient id="tile" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0" stop-color="#4a64e0"/>
      <stop offset="1" stop-color="#2438a8"/>
    </linearGradient>
    <linearGradient id="paper" x1="0" y1="0" x2="0" y2="1">
      <stop offset="0" stop-color="#ffffff"/>
      <stop offset="1" stop-color="#e6eafa"/>
    </linearGradient>
  </defs>
  <rect x="${inset}" y="${inset}" width="${size}" height="${size}" rx="${radius}" fill="url(#tile)"/>
  <rect x="${inset + 6}" y="${inset + 6}" width="${size - 12}" height="${size - 12}" rx="${radius - 6}" fill="none"
        stroke="#6c83ea" stroke-opacity="0.55" stroke-width="12"/>
  <g transform="translate(${inset} ${inset}) scale(${scale})">
    <rect x="196" y="300" width="632" height="440" rx="64" fill="url(#paper)"/>
    <path d="M 236 352 L 512 560 L 788 352" fill="none" stroke="#2841b9" stroke-width="64"
          stroke-linecap="round" stroke-linejoin="round"/>
  </g>
</svg>
`;
}

const flat = svg({ inset: 40, radius: 210 });
const mac = svg({ inset: 100, radius: 185 });
writeFileSync(join(here, "jmail.svg"), flat);
writeFileSync(join(here, "jmail-macos.svg"), mac);

mkdirSync(join(here, "png"), { recursive: true });
const tmp = join(here, "png");
function render(source, size, name) {
  const out = join(tmp, name);
  execFileSync("rsvg-convert", ["-w", String(size), "-h", String(size), "-o", out, join(here, source)]);
  return readFileSync(out);
}

// Linux (hicolor) and the window: 16 … 512.
const linuxSizes = [16, 24, 32, 48, 64, 128, 256, 512];
const png = Object.fromEntries(linuxSizes.map(s => [s, render("jmail.svg", s, `jmail-${s}.png`)]));

// Windows: an ICO of PNG frames 16, 20, 24, 32, 40, 48, 64, 256 (the sizes Explorer and the taskbar ask for).
const icoSizes = [16, 20, 24, 32, 40, 48, 64, 256];
const icoFrames = icoSizes.map(s => png[s] ?? render("jmail.svg", s, `jmail-${s}.png`));
{
  const header = Buffer.alloc(6 + 16 * icoFrames.length);
  header.writeUInt16LE(0, 0); header.writeUInt16LE(1, 2); header.writeUInt16LE(icoFrames.length, 4);
  let offset = header.length;
  icoFrames.forEach((data, i) => {
    const e = 6 + 16 * i, s = icoSizes[i];
    header.writeUInt8(s >= 256 ? 0 : s, e); header.writeUInt8(s >= 256 ? 0 : s, e + 1);
    header.writeUInt8(0, e + 2); header.writeUInt8(0, e + 3);
    header.writeUInt16LE(1, e + 4); header.writeUInt16LE(32, e + 6);
    header.writeUInt32LE(data.length, e + 8); header.writeUInt32LE(offset, e + 12);
    offset += data.length;
  });
  writeFileSync(join(here, "jmail.ico"), Buffer.concat([header, ...icoFrames]));
}

// macOS: an ICNS with every PNG type from 16 to 1024 (512@2x), drawn on the macOS body.
const icnsTypes = [["icp4", 16], ["ic11", 32], ["icp5", 32], ["ic12", 64], ["ic07", 128], ["ic13", 256],
                   ["ic08", 256], ["ic14", 512], ["ic09", 512], ["ic10", 1024]];
{
  const chunks = icnsTypes.map(([type, size]) => {
    const data = render("jmail-macos.svg", size, `macos-${size}.png`);
    unlinkSync(join(tmp, `macos-${size}.png`));
    const head = Buffer.alloc(8);
    head.write(type, 0, "ascii"); head.writeUInt32BE(data.length + 8, 4);
    return Buffer.concat([head, data]);
  });
  const body = Buffer.concat(chunks);
  const head = Buffer.alloc(8);
  head.write("icns", 0, "ascii"); head.writeUInt32BE(body.length + 8, 4);
  writeFileSync(join(here, "jmail.icns"), Buffer.concat([head, body]));
}
console.log("icons written to", here);
