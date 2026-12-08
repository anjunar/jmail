// Sample content of the mock-ups. Everything is invented; the addresses use reserved example domains.
export const me = { name: 'Ada Beispiel', initials: 'AB', address: 'ada@example.org' };

export const accounts = [
  { id: 'privat', name: 'Privat', address: 'ada@example.org', color: 0 },
  { id: 'arbeit', name: 'Arbeit', address: 'ada.beispiel@werkstatt.example', color: 1 },
];

export const inbox = [
  { group: 'Heute' },
  { id: 'm1', from: 'Jonas Richter', initials: 'JR', subject: 'Angebot Solaranlage: Rückfragen zum Speicher', preview: 'Hallo Frau Beispiel, anbei das überarbeitete Angebot mit dem größeren Speicher. Die wichtigsten Änderungen …', date: '14:07', thread: 3, attach: true, account: 0 },
  { id: 'm2', from: 'Lena Brandt', initials: 'LB', subject: 'Sprintplanung: Themen für Donnerstag', preview: 'Kurze Liste vorab, damit wir am Donnerstag schneller durchkommen: Abgleich, Postausgang, Suche …', date: '13:42', unread: true, account: 1 },
  { id: 'm3', from: 'Mira Okafor', initials: 'MO', subject: 'Fotos vom Wochenende', preview: 'Die Auswahl ist fertig! Im Anhang die besten zwölf, den Rest bringe ich am Freitag auf dem Stick mit.', date: '11:15', unread: true, attach: true, account: 0 },
  { id: 'm4', from: 'Buchhandlung Seitenweise', initials: 'BS', subject: 'Neuigkeiten im Dezember', preview: 'Lesungen, Geschenktipps und unsere Öffnungszeiten zwischen den Jahren', date: '09:30', account: 0 },
  { id: 'm5', from: 'Tomás Vega', initials: 'TV', subject: 'Protokoll Architekturrunde', preview: 'Anbei das Protokoll von gestern. Die offenen Punkte stehen am Ende, bitte bis Freitag ergänzen.', date: '08:52', flagged: true, attach: true, account: 1 },
  { group: 'Gestern' },
  { id: 'm6', from: 'Stadtwerke Nordhafen', initials: 'SN', subject: 'Ihre Abrechnung für November', preview: 'Guten Tag, Ihre Abrechnung liegt als PDF bei. Der Betrag wird am 15. Dezember abgebucht.', date: 'Mo.', unread: true, attach: true, account: 0 },
  { id: 'm7', from: 'Verein Alte Mühle e. V.', initials: 'AM', subject: 'Einladung zur Mitgliederversammlung', preview: 'Liebe Mitglieder, wir laden herzlich ein zur Versammlung am 16. Januar um 19 Uhr im Mühlensaal.', date: 'Mo.', answered: true, account: 0 },
  { id: 'm8', from: 'Henrike Sommer', initials: 'HS', subject: 'Re: Zugang zum Testsystem', preview: 'Danke, hat geklappt. Ich melde mich, falls noch etwas fehlt.', date: 'Mo.', thread: 4, account: 1 },
  { group: 'Letzte Woche' },
  { id: 'm9', from: 'Reiseportal Fernweh', initials: 'RF', subject: 'Buchungsbestätigung: Ferienhaus an der Ostsee', preview: 'Ihre Buchung vom 27. Dezember bis 3. Januar ist bestätigt. Anreise ist ab 16 Uhr möglich.', date: 'So.', flagged: true, account: 0 },
  { id: 'm10', from: 'Paul Lindqvist', initials: 'PL', subject: 'Wanderung im Januar?', preview: 'Hättest du am zweiten Wochenende Zeit? Ich würde die Hütte reservieren.', date: 'Sa.', account: 0 },
  { id: 'm11', from: 'Lena Brandt', initials: 'LB', subject: 'Urlaubsplanung erstes Quartal', preview: 'Bitte tragt eure Wünsche bis zum 12. Dezember in die Liste ein.', date: 'Fr.', account: 1 },
];

export const searchHits = [
  { group: 'Treffer im lokalen Bestand' },
  { id: 's1', from: 'Jonas Richter', subject: 'Angebot Solaranlage: Rückfragen zum Speicher', preview: 'anbei das überarbeitete Angebot mit dem größeren Speicher. Die Förderung der Stadt …', date: '14:07', thread: 3, attach: true, account: 0, folder: 'Posteingang' },
  { id: 's2', from: 'Ada Beispiel', subject: 'Re: Angebot Solaranlage', preview: 'vielen Dank für das Angebot. Zwei Rückfragen zur Solaranlage: Lässt sich der Speicher …', date: '30. Nov.', account: 0, folder: 'Gesendet' },
  { id: 's3', from: 'Jonas Richter', subject: 'Angebot Solaranlage', preview: 'wie besprochen erhalten Sie unser Angebot für die Solaranlage mit 22 Modulen …', date: '26. Nov.', attach: true, account: 0, folder: 'Archiv' },
  { id: 's4', from: 'Stadtwerke Nordhafen', subject: 'Einspeisung: Anmeldung Ihrer Solaranlage', preview: 'für die Anmeldung der Solaranlage benötigen wir das Datenblatt des Wechselrichters …', date: '19. Nov.', account: 0, folder: 'Archiv / 2026' },
  { group: 'Vom Server' },
  { id: 's5', from: 'Paul Lindqvist', subject: 'Re: Dach', preview: 'Wir haben unsere Solaranlage seit zwei Jahren und würden es wieder so machen …', date: '3. Okt.', account: 0, folder: 'Alle Nachrichten' },
];
