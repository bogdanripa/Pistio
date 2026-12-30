// The lift company's own list, drawn as plain HTML: one tab per mountain, in it a table each for lifts, slopes and freeride routes.
const PAGE = 'https://www.kitzsteinhorn.at/de/winter/informationen/pistenplan-oeffnungszeiten';
/** The tables we read, by the id of their block. The rest is ski touring, huts, snow parks and ticket desks. */
const TABLES = {
  'kitzsteinhorn-lift': 'lift', 'kitzsteinhorn-pisten': 'slope', 'kitzsteinhorn-freeride': 'slope',
  'maiskogel-lift': 'lift', 'maiskogel-pisten': 'slope',
  'lechnerberg-lift': 'lift', 'lechnerberg-pisten': 'slope',
};
/** 1: green tick. 0 and 2: red cross. 3 and 5: blinking green tick, "in Vorbereitung". */
const STATUS = { 0: 'closed', 1: 'open', 2: 'closed', 3: 'scheduled', 5: 'scheduled' };
/** As the server does: an "open" read in the last quarter of an hour before the start counts. */
const EARLY_MIN = 15;

const minutes = (s) => { const [h, m] = s.split(':'); return h * 60 + Number(m); };

function requests(responses) {
  return responses.length ? [] : [{ url: PAGE }];
}

function read(responses, ctx) {
  const html = responses[0].body, now = minutes(ctx.localTime), found = new Map(), clean = (s) => text(s).replace(/\s+/g, ' ').trim();
  let lastClose = 0;
  for (const [table, kind] of Object.entries(TABLES)) {
    const start = html.indexOf(`id="collapse-${table}"`);
    if (start < 0) throw new Error(`no table ${table}`);
    const next = html.indexOf('id="collapse-', start + 10), part = html.slice(start, next < 0 ? undefined : next);
    const rows = part.split(/(?=<div class="live-status__table-row [^"]*" data-id=")/).slice(1);
    if (!rows.length) throw new Error(`no rows in ${table}`);
    for (const row of rows) {
      const m = /^<div class="[^"]*" data-id="(\d+)">\s*<div>\s*<span class="status status-(\w+)"><\/span>\s*<\/div>\s*<div>([\s\S]*?)<\/div>/.exec(row), name = m && clean(m[3]);
      if (!name) throw new Error(`${table}: a row without an id, a status or a name`);
      let status = Object.hasOwn(STATUS, m[2]) ? STATUS[m[2]] : 'unknown';
      const hours = kind === 'lift' && /<div>\s*(\d\d:\d\d) - (\d\d:\d\d)\s*<\/div>/.exec(row);
      if (hours) {
        const opens = minutes(hours[1]), closes = minutes(hours[2]);
        lastClose = Math.max(lastClose, closes);
        // The tick is there in the early morning too, so outside the row's own hours it doesn't say that the lift runs.
        if (status === 'open' && (now < opens - EARLY_MIN || now >= closes)) status = 'unknown';
        if (status === 'scheduled' && now >= closes) status = 'unknown';
      }
      // The 3K K-onnection is on two mountains' lists.
      const before = found.get(m[1]);
      found.set(m[1], { id: m[1], name, kind, status: before && before.status !== status ? 'unknown' : status });
    }
  }
  // Slopes have no hours. After the last lift a tick or "in preparation" is left over from the day.
  const items = [...found.values()];
  if (lastClose && now >= lastClose) for (const i of items) if (i.kind === 'slope' && i.status !== 'closed') i.status = 'unknown';
  return { items };
}
