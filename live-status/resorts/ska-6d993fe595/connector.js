// Radstadt-Altenmarkt from the lift company's own board: the data its page asks for, with ids and the time of the last change.
// Our map of this area reaches over to six more mountains. Theirs come from official lists too:
//   Eben, Fageralm, Filzmoos   Ski amadé's lists, one table of lifts and one of slopes each
//   Flachau, Shuttleberg       Snow Space Salzburg's page, one tab per mountain (ids as in ska-ebc3833ff7)
//   Zauchensee                 its lifts from that same page, its slopes from the lift company's board (ids as in ska-c1bb413462)
// That's 10 requests, all the server allows.
const API = '/SkigebieteManager/Micado.SkigebieteManager.Plugin.FacilityApi/ListFacilities.api?client=https://ski.salzburgersportwelt.com&lang=de';
const AMADE = 'https://www.skiamade.com/de/skigebiete/';
const SNOW_SPACE = 'https://www.snow-space.com/offenelifte';
/** The board's words: 1 geöffnet, 2 geschlossen, 3 gesperrt, 6 in Bau, 7 Störung. 0 kein Status, 4 teilgeöffnet and 5 in Vorbereitung don't say enough. */
const STATUS = { 1: 'open', 2: 'closed', 3: 'closed', 6: 'closed', 7: 'hold' };
/** The two other lists' words. "In preparation" doesn't say whether it opens today. */
const WORDS = { opened: 'open', open: 'open', closed: 'closed' };
/** Ski amadé's mountains; rows: only these, where our map has just a part of the mountain. */
const MOUNTAINS = [
  { key: 'eben', path: '12-gipfel-skiregion/eben' },
  { key: 'fageralm', path: 'schladming-dachstein/fageralm' },
  { key: 'filzmoos', path: '12-gipfel-skiregion/filzmoos', rows: /^(4SB Grossberg|6er-KB Papageno|Bögrainlift|2 Familienabfahrt Grossberg a|Piste Bögrain|1a .*|1b .*|1c .*)$/ },
];
/** Slope types that aren't slopes: huts and walks, park lines, routes for walking up, timed tracks, play areas, sledge runs. */
const NOT_SLOPES = new Set(['others', 'snowpark', 'pistentouren', 'rennstrecke', 'kids', 'rodelbahn']);
const SLOPES = new Set(['easy', 'medium', 'hard', 'route-easy', 'route-medium', 'route-hard']);
/** Snow Space's tabs. */
const TABS = {
  3: { key: 'flachau' },
  1036: { key: 'shuttleberg', rows: /^(6 SB (Absolut|Family|Powder|Sunshine) Shuttle|Beginnerlift Flachauwinkl|Beginners Area Flachauwinkl|Family Piste (blau|rot)|Family Run Absolut - Family|Family Trail|Panorama Piste|(Absolut|Powder|Sunshine) Piste)$/ },
  987: { key: 'zauchensee', lifts: true, rows: /^(Highliner I|Highliner II|Rosskopfbahn|Unterbergbahn I|Unterbergbahn II|Kogelalmlift|Übungslift See|Übungslift Kinderland)$/ },
};
/** On the Radstadt board among the slopes: two routes for walking up and the sledge run. */
const NOT_SLOPES_THERE = /^(Touren-|Rodelbahn)/;
/** Zauchensee's slopes that are on our map. */
const ZAUCHENSEE = new Set(['387', '388', '389', '390', '391', '392', '397', '399', '401', '403', '404', '405', '406', '407', '408', '409']);
/** On our map these slopes hold a stretch that the others need to be reached or left. When one is closed while one of those is open, only a part
 *  can be closed, so its "closed" is unknown. */
const NEEDED_BY = {
  // Radstadt-Altenmarkt, by name: see own().
  1: ['2', '3'], 2: ['3', '4'], 5: ['4'], 6: ['5'],
  // Zauchensee, as in ska-c1bb413462.
  388: ['389', '390', '391', '404'], 397: ['396', '398', '399', '400', '414'], 399: ['400', '402'], 406: ['403', '407'],
};
const NEEDED_BY_NUMBER = {
  fageralm: { '1a': ['1'], 3: ['1', '1a', '2', '2a'], 4: ['6', '7'], 5: ['6', '7'], 6: ['7'] },
  filzmoos: { '1a': ['1b', '1c'], Piste: ['1c'] },
};

function requests(responses) {
  const headers = { 'x-requested-with': 'XMLHttpRequest' };
  return responses.length ? [] : [
    { url: `https://www.radstadt-altenmarkt.at${API}&region=radstadt&type=lift` },
    { url: `https://www.radstadt-altenmarkt.at${API}&region=radstadt&type=piste` },
    { url: `https://www.zauchensee.at${API}&region=altenmarkt-zauchensee&type=piste` },
    { url: SNOW_SPACE },
    ...MOUNTAINS.flatMap((m) => ['lifts', 'slope'].map((k) => ({ url: `${AMADE}${m.path}/anlagen?facility-switch=${k}&ajax=1`, headers }))),
  ];
}

const clean = (s) => text(s).replace(/\s+/g, ' ').trim();
const word = (w) => (Object.hasOwn(WORDS, w) ? WORDS[w] : 'unknown');

/** The board's times are the resort's own clock, without a zone. */
function withZone(local) {
  if (!/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d/.test(local || '')) throw new Error('no time of the last update');
  const asUtc = Date.parse(`${local.slice(0, 19)}Z`);
  const wall = (t) => {
    const p = Object.fromEntries(new Intl.DateTimeFormat('en-GB', { timeZone: 'Europe/Vienna', hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit' }).formatToParts(new Date(t)).map((x) => [x.type, x.value]));
    return Date.parse(`${p.year}-${p.month}-${p.day}T${p.hour}:${p.minute}:${p.second}Z`);
  };
  return new Date(asUtc - (wall(asUtc) - asUtc)).toISOString();
}

/** Makes a "closed" unknown when a slope that needs its stretch is open. keyOf: what the table of needs calls a slope. */
function ease(slopes, needs, keyOf) {
  const open = new Set(slopes.filter((s) => s.status === 'open').map(keyOf));
  for (const s of slopes) if (s.status === 'closed' && needs[keyOf(s)]?.some((k) => open.has(k))) s.status = 'unknown';
  return slopes;
}

/** A board of the lift company. */
function own(body, region, kind) {
  const board = JSON.parse(body);
  if (board.meta?.skiRegionIdentifier !== region) throw new Error(`not the board of ${region}`);
  if (!board.facilities?.length) throw new Error(`${region}: no ${kind}s on the board`);
  return {
    at: board.meta.lastUpdate,
    items: board.facilities.map((f) => {
      if (!f.id || !f.title || typeof f.status !== 'number') throw new Error(`${region}: a ${kind} without an id, a name or a status`);
      return { id: String(f.id), name: clean(f.title), kind, status: STATUS[f.status] || 'unknown' };
    }),
  };
}

/** One of Ski amadé's tables: a tbody per lift or slope. */
function amade(body, kind, { key, rows }) {
  const html = JSON.parse(body).html || '', out = [];
  if (/live-infos-table--slopes/.test(html) !== (kind === 'slope')) throw new Error(`${key}: not the table of ${kind}s`);
  for (const row of html.split('<tbody>').slice(1)) {
    // The number stands on its own before the name, or only in the name, or in both.
    const cell = /<div>([^<]*)<\/div>\s*<div class="live-infos-table__name">/.exec(row), number = clean(cell?.[1] || '');
    const title = clean(/<td headers="slope-facility-name"[^>]*>([\s\S]*?)<\/td>/.exec(row)?.[1] || '');
    const name = title && number && !title.startsWith(`${number} `) ? `${number} ${title}` : title;
    const state = /legend-state-([\w-]+)/.exec(row)?.[1], type = /legend-(?!state-|detail)([\w-]+)/.exec(row)?.[1];
    if (rows ? !rows.test(name) : kind === 'slope' && NOT_SLOPES.has(type)) continue;
    if (!name || !state || !type) throw new Error(`${key}: a ${kind} without a name, a status or a type`);
    if (!rows && kind === 'slope' && !SLOPES.has(type)) throw new Error(`${key}: a slope type we don't know: ${type}`);
    out.push({ id: [key, kind, name, ...(kind === 'slope' ? [type] : [])].join('|'), name, kind, status: word(state) });
  }
  if (!out.length) throw new Error(`${key}: no ${kind}s in the table`);
  const needs = kind === 'slope' && NEEDED_BY_NUMBER[key];
  return needs ? ease(out, needs, (s) => s.name.split(' ')[0]) : out;
}

/** Is the World Cup slope closed today, by the notice under the list ("Von 28.12.2026 bis einschließlich 07.01.2027 ist die ... gesperrt")? */
function worldCupClosed(html, today) {
  const iso = (d, m, y) => `${y}-${m.padStart(2, '0')}-${d.padStart(2, '0')}`;
  const n = /von (\d\d?)\.(\d\d?)\.(\d{4}) bis (?:einschließlich )?(\d\d?)\.(\d\d?)\.(\d{4}) ist die Hermann Maier Weltcup[^.]{0,200}gesperrt/i.exec(text(html).replace(/\s+/g, ' '));
  return !!n && today >= iso(n[1], n[2], n[3]) && today <= iso(n[4], n[5], n[6]);
}

function snowSpace(html, today) {
  const out = [], seen = new Set(), raceOff = worldCupClosed(html.slice(html.indexOf('id="tab-pane-')), today);
  for (const pane of html.split(/(?=id="tab-pane-\d+")/)) {
    const tab = TABS[/^id="tab-pane-(\d+)"/.exec(pane)?.[1]];
    if (!tab) continue;
    seen.add(tab.key);
    for (const part of pane.split(/(?=<h2[\s>])/).slice(1)) {
      const kind = { Lifte: 'lift', Pisten: 'slope' }[clean(/^<h2[^>]*>([\s\S]*?)<\/h2>/.exec(part)?.[1] || '')];
      if (!kind || (tab.lifts && kind !== 'lift')) continue;
      const rows = part.split(/(?=<div class="[^"]*\blift-table-row\b)/).slice(1);
      if (!rows.length) throw new Error(`${tab.key}: no rows of ${kind}s`);
      for (const row of rows) {
        const mark = /class="lift-status lift-status--(\w+)"/.exec(row), name = clean(/<div class="(?:col-md-5 col-4|col-5)">([\s\S]*?)<\/div>/.exec(row)?.[1] || '');
        if (!mark || !name) throw new Error(`${tab.key}: a row without a status or a name`);
        if (tab.rows && !tab.rows.test(name)) continue;
        const color = kind === 'slope' ? /slope-type--([\w-]+)/.exec(row)?.[1] || '' : '';
        if (color === 'rennstrecke') continue;
        let status = word(mark[1]);
        // The list kept this one open while the notice under it said closed for the race.
        if (raceOff && status === 'open' && /Weltcupstrecke \(Abfahrt Starjet 1\)/.test(name)) status = 'unknown';
        out.push({ id: [tab.key, kind, name, color].filter(Boolean).join('|'), name, kind, status });
      }
    }
  }
  for (const t of Object.values(TABS)) if (!seen.has(t.key)) throw new Error(`no tab for ${t.key}`);
  return out;
}

function read(responses, ctx) {
  const lifts = own(responses[0].body, 'radstadt', 'lift'), slopes = own(responses[1].body, 'radstadt', 'slope');
  const next = own(responses[2].body, 'altenmarkt-zauchensee', 'slope');
  const all = [
    ...lifts.items, ...ease(slopes.items.filter((s) => !NOT_SLOPES_THERE.test(s.name)), NEEDED_BY, (s) => s.name.split(' ')[0]),
    ...ease(next.items, NEEDED_BY, (s) => s.id).filter((s) => ZAUCHENSEE.has(s.id)),
    ...snowSpace(responses[3].body, ctx.localDate),
    ...MOUNTAINS.flatMap((m, i) => [...amade(responses[4 + 2 * i].body, 'lift', m), ...amade(responses[5 + 2 * i].body, 'slope', m)]),
  ];
  // A name that's there twice with two statuses isn't known.
  const found = new Map();
  for (const i of all) {
    const before = found.get(i.id);
    found.set(i.id, before && before.status !== i.status ? { ...i, status: 'unknown' } : i);
  }
  return { updatedAt: withZone(lifts.at < slopes.at ? lifts.at : slopes.at), items: [...found.values()] };
}
