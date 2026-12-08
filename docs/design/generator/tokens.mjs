// JMail design tokens: one vocabulary, two themes. Names follow JCommander's looked-up colours (-jc-*  ->  -jm-*).
import { mix } from './color.mjs';

export const fonts = {
  ui: "'Segoe UI','Open Sans',system-ui,sans-serif",
  mono: "'Cascadia Mono','Cascadia Code',Consolas,'JetBrains Mono',ui-monospace,monospace",
  android: "Roboto,'Segoe UI',system-ui,sans-serif",
  ios: "-apple-system,'SF Pro Text','Inter','Segoe UI',system-ui,sans-serif",
  mailSerif: "Georgia,'Times New Roman',serif",
};

const light = {
  id: 'light', name: 'hell', label: 'Papier',
  canvas: '#eef0f4', panel: '#ffffff', well: '#f6f7fa', raised: '#e8ebf1', edge: '#cfd4df', line: '#e5e7ed',
  strip: '#f2f4f8', hover: '#f1f3f8', pressed: '#dde1e9', navSel: '#ffffff', navSelEdge: '#cfd4df',
  text: '#1b1e26', subtle: '#454b58', muted: '#5f6676',
  accent: '#304ccc', accentHover: '#2841b9', accentText: '#2841b9', onAccent: '#ffffff',
  select: '#eaedfa', selectEdge: '#c1caf0', focus: '#304ccc',
  warn: '#7a5200', warnIcon: '#96610c', warnSoft: '#fff4d6', warnEdge: '#ecd596',
  danger: '#a5361f', dangerSoft: '#fdebe7', dangerEdge: '#f0c0b5', dangerFill: '#b3402a', onDanger: '#ffffff',
  ok: '#086b55', okSoft: '#e3f3ee', okEdge: '#b5dccf',
  flag: '#b7791f',
  paper: '#ffffff', paperText: '#1f1f1f', paperMuted: '#5c5c5c', paperLine: '#e2e2e2', paperLink: '#1a4fb4',
  shadow: 'rgba(27,30,38,0.18)', scrim: 'rgba(27,30,38,0.32)',
  thumb: '#c3c8d2',
  accounts: ['#008a84', '#8560ac', '#9d6800', '#ae5364', '#36884d', '#007eb0'],
};

const dark = {
  id: 'dark', name: 'dunkel', label: 'Graphit',
  canvas: '#101114', panel: '#181a20', well: '#131519', raised: '#24272e', edge: '#34373f', line: '#272a31',
  strip: '#1b1d22', hover: '#20232a', pressed: '#2d3038', navSel: '#24272e', navSelEdge: '#34373f',
  text: '#f0eee9', subtle: '#babcc4', muted: '#9c9fa9',
  accent: '#93aef8', accentHover: '#a2bcff', accentText: '#a2bcff', onAccent: '#101114',
  select: '#2c3243', selectEdge: '#434f73', focus: '#93aef8',
  warn: '#e9c77d', warnIcon: '#e2b565', warnSoft: '#2c2515', warnEdge: '#5a4a22',
  danger: '#f2a391', dangerSoft: '#33201c', dangerEdge: '#6b3a30', dangerFill: '#f2a391', onDanger: '#1d0f0b',
  ok: '#9fdbcd', okSoft: '#17302a', okEdge: '#2f5a4e',
  flag: '#e0bb84',
  paper: '#f0f0f0', paperText: '#1f1f1f', paperMuted: '#5c5c5c', paperLine: '#d9d9d9', paperLink: '#1a4fb4',
  shadow: 'rgba(0,0,0,0.42)', scrim: 'rgba(0,0,0,0.5)',
  thumb: '#444852',
  accounts: ['#59c5bf', '#c0a1e4', '#d6a866', '#e996a2', '#82c38f', '#6dbbe8'],
};

export const themes = { light, dark };
export { mix };
