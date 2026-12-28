// The lift company's own board: the data its page asks for, one list of lifts and one of slopes, with ids and the time of the last change.
// The few of the next mountain (the Shuttleberg) on our map come from Ski amadé's list, with the ids of their own connector (ska-95848269aa).
const LIST = 'https://www.zauchensee.at/SkigebieteManager/Micado.SkigebieteManager.Plugin.FacilityApi/ListFacilities.api?client=https://ski.salzburgersportwelt.com&region=altenmarkt-zauchensee&lang=de&type=';
const NEIGHBOURS = 'https://www.skiamade.com/de/skigebiete/12-gipfel-skiregion/flachauwinkl-kleinarl/anlagen';
/** The page's own words: 1 geöffnet, 2 geschlossen, 3 gesperrt, 6 in Bau, 7 Störung. 0 kein Status, 4 teilgeöffnet and 5 in Vorbereitung don't say enough. */
const STATUS = { 1: 'open', 2: 'closed', 3: 'closed', 6: 'closed', 7: 'hold' };
/** On our map these slopes hold a stretch that others need. The board can close one's upper part while the others run, so then its "closed" is unknown. */
const NEEDED_BY = { 388: ['389', '390', '391', '404'], 395: ['393'], 397: ['396', '398', '399', '400', '414'], 399: ['400', '402'], 406: ['403', '407'] };
const NEXT_DOOR = { lift: /^(6 SB Sunshine Shuttle|Beginnerlift Flachauwinkl)$/, slope: /^(Beginners Area Flachauwinkl|Sunshine Piste)$/ };
const NEXT_STATUS = { opened: 'open', closed: 'closed' };

function requests(responses) {
  const headers = { 'x-requested-with': 'XMLHttpRequest' };
  return responses.length ? [] : [
    { url: `${LIST}lift` },
    { url: `${LIST}piste` },
    { url: `${NEIGHBOURS}?facility-switch=lifts&ajax=1`, headers },
    { url: `${NEIGHBOURS}?facility-switch=slope&ajax=1`, headers },
  ];
}

const clean = (s) => text(s).replace(/\s+/g, ' ').trim();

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

function own(body, kind) {
  const board = JSON.parse(body);
  if (board.meta?.skiRegionIdentifier !== 'altenmarkt-zauchensee') throw new Error('not the board of Zauchensee');
  if (!board.facilities?.length) throw new Error(`no ${kind}s on the board`);
  return {
    at: board.meta.lastUpdate,
    items: board.facilities.map((f) => {
      if (!f.id || !f.title || typeof f.status !== 'number') throw new Error(`a ${kind} without an id, a name or a status`);
      return { id: String(f.id), name: clean(f.title), kind, status: STATUS[f.status] || 'unknown' };
    }),
  };
}

/** Ski amadé's table: a tbody per lift or slope. */
function neighbours(body, kind) {
  const html = JSON.parse(body).html || '', found = new Map();
  if (/live-infos-table--slopes/.test(html) !== (kind === 'slope')) throw new Error(`not the neighbours' table of ${kind}s`);
  for (const row of html.split('<tbody>').slice(1)) {
    const name = clean(/<td headers="slope-facility-name"[^>]*>([\s\S]*?)<\/td>/.exec(row)?.[1] || '');
    if (!NEXT_DOOR[kind].test(name)) continue;
    const state = /legend-state-([\w-]+)/.exec(row)?.[1], type = /legend-(?!state-|detail)([\w-]+)/.exec(row)?.[1];
    if (!state || !type) throw new Error(`${name}: no status or type`);
    const id = kind === 'lift' ? `lift|${name}` : `slope|${name}|${type}`, status = NEXT_STATUS[state] || 'unknown', before = found.get(id);
    found.set(id, { id, name, kind, status: before && before.status !== status ? 'unknown' : status });
  }
  return [...found.values()];
}

function read(responses) {
  const lifts = own(responses[0].body, 'lift'), slopes = own(responses[1].body, 'slope');
  const open = new Set(slopes.items.filter((s) => s.status === 'open').map((s) => s.id));
  for (const s of slopes.items) if (s.status === 'closed' && NEEDED_BY[s.id]?.some((id) => open.has(id))) s.status = 'unknown';
  return {
    updatedAt: withZone(lifts.at < slopes.at ? lifts.at : slopes.at),
    items: [...lifts.items, ...slopes.items, ...neighbours(responses[2].body, 'lift'), ...neighbours(responses[3].body, 'slope')],
  };
}
