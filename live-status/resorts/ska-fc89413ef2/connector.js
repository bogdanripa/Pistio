// The tourist office's page has its lists twice: drawn as HTML, and as the data the page is built from. We read the data: it has the
// operator's own numbers (two lifts are both called "Kreuzkogel") and a code for each status.
const PAGE = 'https://www.grossarltal.info/de/winter/skiurlaub/aktueller-lift-pistenstatus.html';
/** The page's own words: 0 Kein Status, 1 Geöffnet, 2 Geschlossen, 3 Gesperrt, 4 Teilgeöffnet, 5 In Vorbereitung, 6 In Bau, 7 Störung. */
const STATUS = { 1: 'open', 2: 'closed', 3: 'closed', 6: 'closed', 7: 'hold' };
const SLOPE = /piste|^skiroute$/;
/** On the slopes' list, but not slopes: the snowpark, the timed race and the funslope. */
const OTHER = /^(funpark|speedtrack|children-and-beginners)$/;

function requests(responses) {
  return responses.length ? [] : [{ url: PAGE }];
}

/** The page's data comes in pieces, each a string inside a script, cut anywhere. */
function pageData(html) {
  const pieces = [...html.matchAll(/self\.__next_f\.push\(\[1,("(?:[^"\\]|\\.)*")\]\)/g)].map((m) => JSON.parse(m[1]));
  if (!pieces.length) throw new Error('no page data (__next_f)');
  return pieces.join('');
}

/** The JSON list that starts at [from]. */
function listAt(data, from) {
  let depth = 0, quoted = false;
  for (let i = from; i < data.length; i++) {
    const c = data[i];
    if (quoted) { if (c === '\\') i++; else if (c === '"') quoted = false; }
    else if (c === '"') quoted = true;
    else if (c === '[' || c === '{') depth++;
    else if ((c === ']' || c === '}') && !--depth) return { list: JSON.parse(data.slice(from, i + 1)), end: i + 1 };
  }
  throw new Error('a list without an end');
}

/** A time in Austria without its zone ("2026-12-27T16:45:28"), with it: +02:00 from the last Sunday of March to that of October. */
function withZone(local) {
  const [y, m, d, h] = local.split(/\D/).map(Number);
  const change = (month) => { const last = new Date(Date.UTC(y, month + 1, 0)); return Date.UTC(y, month, last.getUTCDate() - last.getUTCDay(), 1); };
  const utc = Date.UTC(y, m - 1, d, h - 1);
  return `${local}+0${utc >= change(2) && utc < change(9) ? 2 : 1}:00`;
}

function read(responses) {
  const data = pageData(responses[0].body), found = new Map(), times = [];
  const KEY = '"allFacilities":';
  for (let at = data.indexOf(`${KEY}[`); at >= 0; at = data.indexOf(`${KEY}[`, at + 1)) {
    const { list, end } = listAt(data, at + KEY.length);
    const time = /^[^[\]]*?"lastUpdate":"(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)"/.exec(data.slice(end, end + 1000));
    if (!time) throw new Error('a list without the time of its last update');
    times.push(time[1]);
    // Each list is in the data more than once.
    for (const f of list) if (!OTHER.test(f.type)) found.set(String(f.id), { ...f, said: time[1] });
  }
  const all = [...found.values()], isSlope = (f) => SLOPE.test(f.type);
  const lifts = all.filter((f) => !isSlope(f)), closes = lifts.map((f) => (/- (\d\d:\d\d)$/.exec(f.openingHours) || [])[1]).filter(Boolean).sort().pop();
  if (!closes) throw new Error('no lifts with their hours');
  const twice = (f) => all.some((o) => o !== f && o.title === f.title);

  const items = all.map((f) => {
    let status = Object.hasOwn(STATUS, f.status) ? STATUS[f.status] : 'unknown';
    // Großarl's side keeps its "open" in the evening, also under a time after the last lift stopped: that's the day's, not an evening session.
    if (status === 'open' && f.said.slice(11, 16) >= closes) status = 'unknown';
    const name = isSlope(f) ? `${f.identifier} ${f.title.replace(/\s*\([^)]*\)$/, '')}` : twice(f) ? `${f.identifier} ${f.title}` : f.title;
    return { id: String(f.id), name: name.trim(), kind: isSlope(f) ? 'slope' : 'lift', status };
  });
  // Four lists, all with one time so far. If they ever differ, the oldest is the honest one.
  return { updatedAt: withZone(times.sort()[0]), items };
}
