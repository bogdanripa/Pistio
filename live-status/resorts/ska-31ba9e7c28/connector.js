// The lifts and slopes of Hochkönig's own status page. Each part (Maria Alm, Hinterreit, Dienten, Mühlbach, Hochkeil) has two
// lists, lifts and slopes, as JSON in the HTML, with the time it was last updated under each.
const PAGE = 'https://www.hochkoenig.at/de/winter/skigebiet/lift-und-pistenstatus.html';
/** The page draws 1 as "Geöffnet" and 2 as "Geschlossen". */
const STATUS = { 1: 'open', 2: 'closed' };
/** Slopes and ungroomed routes. "skiroute" is mostly tracks for walking up, see SKIP. */
const SLOPES = new Set(['easy-piste', 'medium-piste', 'difficult-piste', 'difficult-piste2', 'skiroute']);
const SKIP = /^Aufstiegsspur/;
/** Slopes that others need a part of, to start or to get back to a lift. While one of those is open, "closed" can't be true of the
 * whole slope on our map, so it's unknown. By the start of the name. */
const NEEDED_BY = {
  '10 Familienabfahrt Aberg': ['15 ', '16 ', '22 '],
  '19 Schwarzeckalmabfahrt': ['10a '],
  '23 Karliftabfahrt b': ['16 ', '23 Karliftabfahrt oberer Teil', '24 '],
  '25 Familienabfahrt Simmerllift': ['26 ', '26a '],
  '26a Skiweg Natrun': ['26 '],
  '29 Familienabfahrt Hinterthal': ['30 ', '31 '],
  '13 Familienabfahrt Zachhofalm': ['14b '],
  '14 Bürglalmabfahrt': ['14b '],
  '1 Schneebergabfahrt': ['2 Schneebergabfahrt'],
};
/** On our map these two are one line, so it's only known when both say the same. */
const ONE_LINE = ['1 Schneebergabfahrt', '1 Karbachalmabfahrt'];

function requests(responses) {
  return responses.length ? [] : [{ url: PAGE }];
}

const clean = (s) => text(s).replace(/\s+/g, ' ').trim();

/** "29.12.2026 08:30:07" in Austria, with its zone: +02:00 from the last Sunday of March to that of October. */
function time(d, m, y, clock) {
  const lastSunday = (month) => { const e = new Date(Date.UTC(+y, month, 0)); return e.getUTCDate() - e.getUTCDay(); };
  const day = +m * 100 + +d, summer = day >= 300 + lastSunday(3) && day < 1000 + lastSunday(10);
  return `${y}-${m}-${d}T${clock}${summer ? '+02:00' : '+01:00'}`;
}

function read(responses) {
  const html = responses[0].body, found = new Map(), times = [], seen = { lift: 0, slope: 0 };
  const lists = /<h[23] class="headline[23]">([^<]*)<\/h[23]>\s*<mski-core-(lift|pist)state>[\s\S]*?<script type="application\/json">([\s\S]*?)<\/script>[\s\S]*?<\/mski-core-\2state>\s*<p class="footer[^"]*">([^<]*)<\/p>/g;
  for (const [, title, what, json, footer] of html.matchAll(lists)) {
    const kind = what === 'lift' ? 'lift' : 'slope', part = clean(title);
    const when = /(\d\d)\.(\d\d)\.(\d{4}) (\d\d:\d\d:\d\d)/.exec(footer);
    if (!when) throw new Error(`${part}: no time under the ${kind}s`);
    times.push(time(...when.slice(1)));
    seen[kind]++;
    for (const row of JSON.parse(json).items) {
      const name = clean(row.title || '');
      if (!name || row.state === undefined) throw new Error(`${part}: a ${kind} without a name or a status`);
      if (kind === 'slope' && !SLOPES.has(row.type)) throw new Error(`a slope type we don't know: ${row.type}`);
      if (kind === 'slope' && SKIP.test(name)) continue;
      // Two slopes can share a number and a name in two colours.
      const id = kind === 'lift' ? `lift|${part}|${name}` : `slope|${part}|${name}|${row.type}`;
      const status = Object.hasOwn(STATUS, row.state) ? STATUS[row.state] : 'unknown', before = found.get(id);
      found.set(id, { id, name, kind, status: before && before.status !== status ? 'unknown' : status });
    }
  }
  if (seen.lift < 5 || seen.slope < 5) throw new Error(`expected 5 lists of lifts and 5 of slopes, got ${seen.lift} and ${seen.slope}`);
  const items = [...found.values()], slopes = items.filter((i) => i.kind === 'slope');
  const open = slopes.filter((i) => i.status === 'open').map((i) => i.name);
  const [upper, lower] = ONE_LINE.map((name) => slopes.find((i) => i.name === name));
  if (!upper || !lower) throw new Error(`no ${ONE_LINE.join(' or ')}`);
  const differ = upper.status !== lower.status;
  for (const i of slopes) {
    if (i.status === 'closed' && NEEDED_BY[i.name]?.some((start) => open.some((name) => name.startsWith(start)))) i.status = 'unknown';
  }
  if (differ) upper.status = 'unknown';
  // The parts are updated apart from each other: the oldest time is true for all of them.
  return { updatedAt: times.sort((a, b) => Date.parse(a) - Date.parse(b))[0], items };
}
