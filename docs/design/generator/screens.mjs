// The registry of artboards: key (file stem), title, size, page of the canvas and the function that draws it.
import { screenRead, screenCompose, screenWeb, screenReadPlain } from './desktop.mjs';
import { screenDialogs } from './dialogs.mjs';
import { screenColors, screenType, screenComponents, screenAccents } from './system.mjs';
import { androidFolders, androidList, androidRead, androidCompose, iosFolders, iosList, iosRead, iosCompose } from './mobile.mjs';

const phone = (key, title, platform, render) => ({ key, title, font: platform, w: 390, h: 844, page: 'mobil', row: platform, rowPerTheme: true, render });

export const pages = [
  { id: 'desktop', name: 'Desktop' },
  { id: 'mobil', name: 'Android und iOS' },
  { id: 'system', name: 'Grundlagen' },
];

export const screens = [
  { key: 'Lesen', main: true, title: 'Hauptfenster: Lesen', font: 'desktop', w: 1440, h: 900, page: 'desktop', fill: true, render: screenRead },
  { key: 'Verfassen', title: 'Hauptfenster: Verfassen', font: 'desktop', w: 1440, h: 900, page: 'desktop', fill: true, render: screenCompose },
  { key: 'Web', title: 'Hauptfenster: Suche und Browser-Tab', font: 'desktop', w: 1440, h: 900, page: 'desktop', fill: true, render: screenWeb },
  { key: 'Text-ohne-Netz', title: 'Hauptfenster: Textnachricht ohne Netz', font: 'desktop', w: 1440, h: 900, page: 'desktop', fill: true, render: screenReadPlain },
  { key: 'Dialoge', title: 'Dialoge und Popover', font: 'desktop', w: 1440, h: 1400, page: 'desktop', render: screenDialogs },
  phone('Android-Ordner', 'Android: Postfächer', 'android', androidFolders),
  phone('Android-Liste', 'Android: Nachrichten', 'android', androidList),
  phone('Android-Lesen', 'Android: Lesen', 'android', androidRead),
  phone('Android-Verfassen', 'Android: Verfassen', 'android', androidCompose),
  phone('IOS-Ordner', 'iOS: Postfächer', 'ios', iosFolders),
  phone('IOS-Liste', 'iOS: Nachrichten', 'ios', iosList),
  phone('IOS-Lesen', 'iOS: Lesen', 'ios', iosRead),
  phone('IOS-Verfassen', 'iOS: Verfassen', 'ios', iosCompose),
  { key: 'Farben', row: 'grund', single: true, themes: ['light'], title: 'Farben', font: 'desktop', w: 1440, h: 1240, page: 'system', render: screenColors },
  { key: 'Schrift-Masse-Symbole', row: 'grund', single: true, themes: ['light'], title: 'Schrift, Maße, Symbole', font: 'all', w: 1440, h: 1240, page: 'system', render: screenType },
  { key: 'Komponenten', title: 'Komponenten', font: 'desktop', w: 1440, h: 1560, page: 'system', render: screenComponents },
  { key: 'Akzente', single: true, themes: ['light'], title: 'Akzent-Varianten', font: 'desktop', w: 1440, h: 880, page: 'system', render: screenAccents },
];
