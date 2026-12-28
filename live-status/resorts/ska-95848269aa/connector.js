// The Shuttleberg's lifts and slopes from Ski amadé's list: the page asks for each of its two tables as { success, html }.
// The few of the next mountains on our map come from Snow Space Salzburg's page, with the ids of their own connector (ska-ebc3833ff7).
const LIST = 'https://www.skiamade.com/de/skigebiete/12-gipfel-skiregion/flachauwinkl-kleinarl/anlagen';
const NEIGHBOURS = 'https://www.snow-space.com/offenelifte';
/** "in Vorbereitung" (preparation) doesn't say whether it opens today. */
const STATUS = { opened: 'open', closed: 'closed' };
/** The slope types that are slopes. Not: huts and viewpoints (others), park lines, routes for walking up, timed tracks. */
const SLOPES = new Set(['easy', 'medium', 'hard', 'route-easy', 'route-medium', 'route-hard']);
const NOT_SLOPES = new Set(['others', 'snowpark', 'pistentouren', 'rennstrecke']);
/** The neighbours' tabs, and the rows that are on our map. */
const NEXT_DOOR = {
  4: { key: 'wagrain', rows: /^(14 Topliner - Mulde|14 Kammabfahrt|14 Steilhang Mulde)$/ },
  987: { key: 'zauchensee', rows: /^(Highliner I|Highliner I Piste|Highliner I Skiweg)$/ },
};

function requests(responses) {
  const headers = { 'x-requested-with': 'XMLHttpRequest' };
  return responses.length ? [] : [
    { url: `${LIST}?facility-switch=lifts&ajax=1`, headers },
    { url: `${LIST}?facility-switch=slope&ajax=1`, headers },
    { url: NEIGHBOURS },
  ];
}

const clean = (s) => text(s).replace(/\s+/g, ' ').trim();

/** One of Ski amadé's tables: a tbody per lift or slope. */
function table(body, kind) {
  const html = JSON.parse(body).html || '', out = [];
  if (/live-infos-table--slopes/.test(html) !== (kind === 'slope')) throw new Error(`not the table of ${kind}s`);
  for (const row of html.split('<tbody>').slice(1)) {
    const name = clean(/<td headers="slope-facility-name"[^>]*>([\s\S]*?)<\/td>/.exec(row)?.[1] || '');
    const state = /legend-state-([\w-]+)/.exec(row)?.[1], type = /legend-(?!state-|detail)([\w-]+)/.exec(row)?.[1];
    if (kind === 'slope' && NOT_SLOPES.has(type)) continue;
    if (!name || !state || !type) throw new Error(`a ${kind} without a name, a status or a type`);
    if (kind === 'slope' && !SLOPES.has(type)) throw new Error(`a slope type we don't know: ${type}`);
    out.push({ id: kind === 'lift' ? `lift|${name}` : `slope|${name}|${type}`, name, kind, status: Object.hasOwn(STATUS, state) ? STATUS[state] : 'unknown' });
  }
  if (!out.length) throw new Error(`no ${kind}s in the table`);
  return out;
}

function neighbours(html) {
  const out = [], seen = new Set();
  for (const pane of html.split(/(?=id="tab-pane-\d+")/)) {
    const next = NEXT_DOOR[/^id="tab-pane-(\d+)"/.exec(pane)?.[1]];
    if (!next) continue;
    seen.add(next.key);
    for (const part of pane.split(/(?=<h2[\s>])/).slice(1)) {
      const kind = { Lifte: 'lift', Pisten: 'slope' }[clean(/^<h2[^>]*>([\s\S]*?)<\/h2>/.exec(part)?.[1] || '')];
      if (!kind) continue;
      for (const row of part.split(/(?=<div class="[^"]*\blift-table-row\b)/).slice(1)) {
        const mark = /class="lift-status lift-status--(\w+)"/.exec(row), name = clean(/<div class="(?:col-md-5 col-4|col-5)">([\s\S]*?)<\/div>/.exec(row)?.[1] || '');
        if (!mark || !name) throw new Error(`${next.key}: a row without a status or a name`);
        if (!next.rows.test(name)) continue;
        const color = kind === 'slope' ? /slope-type--([\w-]+)/.exec(row)?.[1] || '' : '';
        out.push({ id: [next.key, kind, name, color].filter(Boolean).join('|'), name, kind, status: { open: 'open', closed: 'closed' }[mark[1]] || 'unknown' });
      }
    }
  }
  if (seen.size !== Object.keys(NEXT_DOOR).length) throw new Error('a tab of the neighbours is missing');
  return out;
}

function read(responses) {
  const lifts = table(responses[0].body, 'lift'), slopes = table(responses[1].body, 'slope');
  if (!lifts.some((l) => /Shuttle/.test(l.name))) throw new Error("not the Shuttleberg's lifts");
  // A name that's there twice, with two statuses, isn't known.
  const found = new Map();
  for (const i of [...lifts, ...slopes, ...neighbours(responses[2].body)]) {
    const before = found.get(i.id);
    found.set(i.id, before && before.status !== i.status ? { ...i, status: 'unknown' } : i);
  }
  return { items: [...found.values()] };
}
