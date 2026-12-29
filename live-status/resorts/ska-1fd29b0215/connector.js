// Schladming-Dachstein from the tourist office's page per mountain: each has all its lifts and slopes with their status in the HTML.
// The edge of Filzmoos on our map comes from its lift company's own feed, with the ids of ska-f9f0996b40.
const LIST = 'https://www.schladming-dachstein.at/de/info-und-service/betriebszeiten-bergbahnen-winter/';
const FILZMOOS = 'https://filzmoos.ski/_w/skigebiet?id=FM';
/** slopes: false where the page's "slopes" are only cross-country tracks and ski tours. */
const MOUNTAINS = [
  { key: 'kaibling', page: 'hauser-kaibling_resort_6323', slopes: true },
  { key: 'planai', page: 'planai_resort_6324', slopes: true },
  { key: 'hochwurzen', page: 'hochwurzen_resort_6325', slopes: true },
  { key: 'reiteralm', page: 'reiteralm_resort_6326', slopes: true },
  { key: 'dachstein', page: 'dachstein-gletscher_resort_6321', slopes: false },
  { key: 'rittisberg', page: 'rittisberg-ramsau-am-dachstein_resort_6320', slopes: true },
  { key: 'galsterberg', page: 'galsterberg_resort_6328', slopes: true },
  { key: 'fageralm', page: 'fageralm_resort_6329', slopes: true },
];
/** The page's three marks: geöffnet, geschlossen, Wartung (maintenance). */
const STATUS = { open: 'open', closed: 'closed', maintenance: 'closed' };
/** Rows among the lifts and slopes that are neither: ski tours, the evening's skiing, and the sum of the link between two mountains. */
const NEITHER = /^(Skitour|Nachtskifahren|Skischaukel Schladming$)/;
/** Filzmoos: only what's on our map. */
const NEXT_LIFTS = { 9205: '4SB Grossberg', 9207: '6er-KB Papageno', 9211: 'Bögrainlift', 9212: 'Rettenegglift' };
const NEXT_SLOPES = {
  8685: '1a Piste Papageno', 8988: '1b Papageno', 945591: '1c Verbindungspiste', 290508: '2 Familienabfahrt Grossberg a',
  290509: '2 Grossberg Rote Abfahrt', 290510: '2 Grossberg Schwarze Abfahrt', 8691: 'Piste Bögrain', 8692: 'Piste Rettenegg',
};
/** On our map these slopes hold a stretch that the others need to be reached or left. When one is closed while one of those is open, only a
 *  part can be closed, so its "closed" is unknown. */
const NEEDED_BY = {
  kaibling: {
    '1A FIS-Talabfahrt|red': ['1B Skiweg Markt Haus|blue'],
    '2 Ennslingalm-Abfahrt|red': ['1 FIS-Abfahrt|red', '3B Skiweg Seilbahn|blue', '9A Osthang|black', '2A Prenner-Talabfahrt|red'],
    '2A Prenner-Talabfahrt|red': ['2B Skiweg Ennsling|red', '3C Skiweg Prenner-Talabfahrt|red'],
    '3 Höfi-Abfahrt|blue': ['3 Höfi-Abfahrt|red', '3A Skiweg Höfi-Express|blue', '3B Skiweg Seilbahn|blue', '3C Skiweg Prenner-Talabfahrt|red'],
    '4 Weltcup-Abfahrt|blue': ['4 Weltcup-Abfahrt|red', '1A FIS-Talabfahrt|red'],
    '6 Die Schönste|blue': ['6 Die Schönste|black', '8 Kaiblingalm-Abfahrt|blue', '6A Skiweg Kaiblingalm|blue'],
    '6A Skiweg Kaiblingalm|blue': ['6 Die Schönste|blue', '6 Die Schönste|black', '7 Panorama-Abfahrt|black'],
  },
  planai: {
    '1 WM Herrenstrecke oben|red': ['1 WM Herrenstrecke unten|black', '1a WM Startstrecke|red', '2 WM Damenstrecke mitte|red', '5 Lärchkogelabfahrt|red', '6a Skiweg zur Jagerabfahrt|black', '9 Burgstallalmabfahrt|red'],
    '2 WM Damenstrecke oben|red': ['2 WM Damenstrecke mitte|red', '3 Streicherabfahrt|red', '9a Burgstallalm Ostabfahrt|red'],
    '2 WM Damenstrecke mitte|red': ['2 WM Damenstrecke unten|red', '3a Wieslechnerwiese|blue'],
    '3 Streicherabfahrt|red': ['2 WM Damenstrecke unten|red', '3a Wieslechnerwiese|blue'],
    '4 Kraiterabfahrt|red': ['6 Jagerabfahrt|black'],
    '5 Lärchkogelabfahrt|red': ['4 Kraiterabfahrt|red', '3a Wieslechnerwiese|blue'],
    '6 Jagerabfahrt|black': ['6a Skiweg zur Jagerabfahrt|black'],
    '7 Märchenwieseabfahrt|red': ['7a Rittiserhang|red'],
    '7a Rittiserhang|red': ['7 Märchenwieseabfahrt|red'],
    '8 Weitmoosabfahrt|blue': ['10 Mitterhausabfahrt|red', '13 Skiroute Mitterhaus|skiroute', '8a Weitmoosmittelabfahrt|blue'],
    '8a Weitmoosmittelabfahrt|blue': ['8b Lärchkogel Südabfahrt|blue'],
    '9 Burgstallalmabfahrt|red': ['9a Burgstallalm Ostabfahrt|red', '12 Skiroute Burgstallalm|skiroute'],
    '10 Mitterhausabfahrt|red': ['11 Sonneckabfahrt|red', '13 Skiroute Mitterhaus|skiroute'],
  },
  hochwurzen: {
    '31 FIS-Abfahrt|red': ['34 Verbindungsabfahrt|blue', '35 Mittelabfahrt|red', '40 Abfahrt Pichl|red'],
    '32 Sepp Walcher-Abfahrt|red': ['36 Primpsabfahrt|blue'],
    '33 Ostabfahrt|red': ['32 Sepp Walcher-Abfahrt|red', '34 Verbindungsabfahrt|blue', '35 Mittelabfahrt|red', '41 Obertalabfahrt|red'],
    '34 Verbindungsabfahrt|blue': ['32 Sepp Walcher-Abfahrt|red'],
    '37 Rohrmooser-Plateau|blue': ['37a Rohrmooser-Plateau|blue', '37 Abfahrt bis Schladming|red', '38 Golden Line|blue'],
  },
  reiteralm: {
    '1 Gasselhöhe Abfahrt, Weltcupstrecke|red': ['3a Gasselhöhe Steilhang|black', "2 Hahn'l Steilhang|black", 'S Skiweg Reiteralmabfahrt zur Weltcupstrecke Gasselhöhe|blue'],
    '2 Reiteralm-Abfahrt|red': ['25 Preunegg Abfahrt|red', 'S Skiweg Reiteralmabfahrt zur Weltcupstrecke Gasselhöhe|blue'],
    '2a Pichl Talabfahrt|red': ['24a Rauner Skiweg|blue'],
    '2a Pichl Talabfahrt - Mitte|red': ['2a Pichl Talabfahrt|red', '4 Finale Grande - Talabfahrt|red', '4 Finale Grande über Schnepfen|red', '25a Skiweg Bänklinger zu Preunegg Jet Talstation|blue', 'S Skiweg zum Preunegg Jet ab Pichl Talabfahrt|blue'],
    '3 Muldenlift-Abfahrt|red': ['3a Gasselhöhe Steilhang|black'],
    '4 Finale Grande - Talabfahrt|red': ['24a Rauner Skiweg|blue', '4 Finale Grande Steilhang|black'],
    '4 Finale Grande über Schnepfen|red': ['4 Finale Grande Steilhang|black'],
    '5 Holzer Abfahrt|red': ['25 Preunegg Abfahrt|red', '25a Skiweg Bänklinger zu Preunegg Jet Talstation|blue', 'S Skiweg Holzerabfahrt zu Seppn Jet|blue', 'S Skiweg zum Preunegg Jet ab Pichl Talabfahrt|blue'],
  },
  galsterberg: {
    '1 Talabfahrt|blue': ['1 Talabfahrt|red', '1a Leichte Umfahrung Mauthang|blue', '1b Talabfahrt Mauthang|red', '2 Vorderkar|red', '3 Häuslrücken|red', '4 Maresihang|red'],
    '2 Vorderkar|red': ['10 Vorderkarabfahrt|red'],
    '10 Vorderkarabfahrt|red': ['2a FIS-Vorderkar-Abfahrt|black', '2 Vorderkar|red'],
  },
  fageralm: {
    '1a Talabfahrt, Skiweg|blue': ['1 Forstau, Talabfahrt|red'],
    '3 Vorderfager I|blue': ['1 Forstau, Talabfahrt|red', '1a Talabfahrt, Skiweg|blue', '2 Jägerlift-Abfahrt|red', '2a Jägerlift-Skiweg|blue'],
    '4 Mitterfager|blue': ['6 Hüttenabfahrt|blue', '7 permanente Rennstrecke|red'],
    '5 Hinterfager|red': ['6 Hüttenabfahrt|blue', '7 permanente Rennstrecke|red'],
    '6 Hüttenabfahrt|blue': ['7 permanente Rennstrecke|red'],
  },
  filzmoos: { 8685: ['8988', '945591'], 8691: ['945591'], 290508: ['290509', '290510'], 290509: ['290510'] },
};

function requests(responses) {
  return responses.length ? [] : [...MOUNTAINS.map((m) => ({ url: LIST + m.page })), { url: FILZMOOS }];
}

const clean = (s) => text(s).replace(/\s+/g, ' ').trim();

function mountain(html, { key, page, slopes }) {
  if (!html.includes(page)) throw new Error(`${key}: another page`);
  const out = [];
  for (const row of html.split(/(?=<tr[\s>])/).slice(1).map((r) => r.split('</tr>')[0])) {
    if (!/^<tr[^>]*table-area__table-row/.test(row)) continue;
    const mark = /table-area__indicator--([\w-]+)/.exec(row)?.[1];
    const lift = /^<tr[^>]*table-row--facilities/.test(row);
    let name, color = '';
    if (lift) name = clean(/lift-item-title">([\s\S]*?)<\/div>/.exec(row)?.[1] || '');
    else {
      const cells = [...row.matchAll(/<td[^>]*>([\s\S]*?)<\/td>/g)].map((c) => c[1]);
      // Two or three cells: the extras under the slopes (parks, walks, sledge runs).
      if (cells.length !== 4) continue;
      color = /table-area__category--([\w-]+)/.exec(cells[1])?.[1] || '';
      const number = clean(cells[2]), title = clean(cells[3]);
      name = number && !title.toLowerCase().startsWith(`${number.toLowerCase()} `) ? `${number} ${title}` : title;
    }
    if (!mark || !name) throw new Error(`${key}: a row without a status or a name`);
    if (NEITHER.test(name) || (!lift && !slopes)) continue;
    const kind = lift ? 'lift' : 'slope';
    out.push({ id: [key, kind, name, color].filter(Boolean).join('|'), name, kind, status: Object.hasOwn(STATUS, mark) ? STATUS[mark] : 'unknown' });
  }
  if (!out.some((i) => i.kind === 'lift') || (slopes && !out.some((i) => i.kind === 'slope'))) throw new Error(`${key}: no lifts or no slopes on the page`);
  return out;
}

function filzmoos(body) {
  const feed = JSON.parse(body);
  const part = (rows, names, kind) => {
    const found = (Array.isArray(rows) ? rows : []).filter((r) => Object.hasOwn(names, r.id));
    if (!found.length) throw new Error(`filzmoos: no ${kind}s we know`);
    return found.map((r) => ({ id: String(r.id), name: names[r.id], kind, status: r.offen === true ? 'open' : r.offen === false ? 'closed' : 'unknown' }));
  };
  return [...part(feed.lifte, NEXT_LIFTS, 'lift'), ...part(feed.pisten, NEXT_SLOPES, 'slope')];
}

function read(responses) {
  // A name that's there twice with two statuses isn't known.
  const found = new Map();
  for (const i of [...MOUNTAINS.flatMap((m, n) => mountain(responses[n].body, m)), ...filzmoos(responses[MOUNTAINS.length].body)]) {
    const before = found.get(i.id);
    found.set(i.id, before && before.status !== i.status ? { ...i, status: 'unknown' } : i);
  }
  const items = [...found.values()], open = new Set(items.filter((i) => i.status === 'open').map((i) => i.id));
  for (const i of items) {
    // The mountain's part of an id, and the slope's. Filzmoos has only its feed's ids.
    const at = i.id.indexOf('|slope|'), before = at < 0 ? '' : i.id.slice(0, at + 7);
    const needs = at < 0 ? NEEDED_BY.filzmoos[i.id] : NEEDED_BY[i.id.slice(0, at)]?.[i.id.slice(at + 7)];
    if (i.kind === 'slope' && i.status === 'closed' && needs?.some((id) => open.has(before + id))) i.status = 'unknown';
  }
  return { items };
}
