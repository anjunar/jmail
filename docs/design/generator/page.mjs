// Wraps the markup of a screen into (a) a canvas artboard (.dc.html) and (b) a standalone preview page.
import { fonts } from './tokens.mjs';

export const fontLinks = {
  desktop: 'https://fonts.googleapis.com/css2?family=Open+Sans:wght@400;600&family=JetBrains+Mono:wght@400;500&display=swap',
  android: 'https://fonts.googleapis.com/css2?family=Roboto:wght@400;500&display=swap',
  ios: 'https://fonts.googleapis.com/css2?family=Inter:wght@400;500;600;700&display=swap',
  all: 'https://fonts.googleapis.com/css2?family=Open+Sans:wght@400;600&family=JetBrains+Mono:wght@400;500&family=Roboto:wght@400;500&family=Inter:wght@400;600;700&display=swap',
};

export function baseCss(t) {
  return [
    'body{margin:0}',
    '*{box-sizing:border-box}',
    'button{font:inherit;color:inherit;margin:0;cursor:pointer}',
    'input,textarea,select{font:inherit;color:inherit;margin:0}',
    'ul,ol{margin:0;padding:0;list-style:none}',
    'h1,h2,h3,p{margin:0}',
    `a{color:${t.accentText}}a:hover{color:${t.accentHover}}`,
  ].join('\n');
}

const esc = (s) => s.replace(/&/g, '&amp;');

export function artboard({ title, font = 'desktop', t, body, w, h }) {
  return `<!doctype html>
<html lang="de">
<head>
<meta charset="utf-8">
<title>${title}</title>
<script src="./support.js"></script>
</head>
<body>
<x-dc>
<helmet>
<link rel="stylesheet" href="${esc(fontLinks[font])}">
<style>
${baseCss(t)}
</style>
</helmet>
${body}
</x-dc>
<script type="text/x-dc" data-dc-script data-props='{"$preview":{"width":${w},"height":${h}}}'>
class Component extends DCLogic {
renderVals() {
return {};
}
}
</script>
</body>
</html>
`;
}

export function preview({ title, font = 'desktop', t, body, w, h }) {
  return `<!doctype html>
<html lang="de">
<head>
<meta charset="utf-8">
<title>${title}</title>
<meta name="viewport" content="width=device-width, initial-scale=1">
<link rel="stylesheet" href="${esc(fontLinks[font])}">
<style>
${baseCss(t)}
html{background:${t.canvas}}
</style>
</head>
<body>
${body}
</body>
</html>
`;
}

export { fonts };
