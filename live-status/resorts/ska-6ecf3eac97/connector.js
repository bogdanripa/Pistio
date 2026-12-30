// The lift company's own page, plain HTML: one table for lifts, one for slopes and one for "highlights", of which we read only the timed race track.
const PAGE = 'https://www.schmitten.at/de/Winter-Bergerlebnis/Skifahren/Geoeffnete-Anlagen-und-Pisten';
/** As the server does: an "open" read in the last quarter of an hour before the start counts. */
const EARLY_MIN = 15;
/** The company closes most slopes at 17:00 for the machines, and doesn't say which. */
const SLOPES_CLOSE = 17 * 60;
const MONTHS = ['Jänner', 'Februar', 'März', 'April', 'Mai', 'Juni', 'Juli', 'August', 'September', 'Oktober', 'November', 'Dezember'];
const DAYS = ['Sonntag', 'Montag', 'Dienstag', 'Mittwoch', 'Donnerstag', 'Freitag', 'Samstag'];

const minutes = (s) => { const [h, m] = s.split(':'); return h * 60 + Number(m); };
const clean = (s) => text(s).replace(/\s+/g, ' ').trim();

function requests(responses) {
  return responses.length ? [] : [{ url: PAGE }];
}

/** The rows of the table in one tab: [{ mark, cells }]. */
function rows(html, tab) {
  const start = html.indexOf(`id="${tab}"`), from = html.indexOf('<tbody', start), to = html.indexOf('</table>', from);
  if (start < 0 || from < 0 || to < 0) throw new Error(`no table in ${tab}`);
  const found = html.slice(from, to).split(/<tr>/).slice(1).map((r) => r.split(/<td[^>]*>/).slice(1));
  if (!found.length || found.some((c) => c.length < 2)) throw new Error(`no rows in ${tab}`);
  return found;
}

/** Green tick, the same one blinking in orange ("in Vorbereitung"), red cross. */
function statusOf(cell) {
  const c = (/<i class="([^"]*)"/.exec(cell) || [])[1];
  if (!c) throw new Error('a row without a status');
  if (/\bicon-status-gesperrt\b/.test(c)) return 'closed';
  if (!/\bicon-status-offen\b/.test(c)) return 'unknown';
  if (/\bicon--blink\b/.test(c)) return 'scheduled';
  return /\btext-success\b/.test(c) ? 'open' : 'unknown';
}

/** Today's hours from a lift's row, { opens, closes } in minutes, null when it doesn't run today, undefined when the row doesn't say. */
function hoursOf(cell, date) {
  const t = clean(cell), [y, m, d] = date.split('-').map(Number), today = Date.UTC(y, m - 1, d), day = DAYS[new Date(today).getUTCDay()];
  const shut = /((?:(?:Sonn|Mon|Diens|Donners|Frei|Sams)tag|Mittwoch|&|,|und|\s)+)geschlossen/.exec(t);
  if (shut && shut[1].includes(day)) return null;
  const at = (dd, mm, yy) => Date.UTC(Number(yy), MONTHS.indexOf(mm), Number(dd));
  let hours, any = false;
  // Each time belongs to the words before it: "bis 30. Jänner 2027", "31. Jänner - 5. März 2027", "ab 6. März", "jeden Freitag und Samstag", or none.
  for (const p of t.matchAll(/([^:]*?)(\d\d:\d\d) - (\d\d:\d\d) Uhr/g)) {
    const when = p[1], span = { opens: minutes(p[2]), closes: minutes(p[3]) };
    const range = /(\d+)\. ([A-Za-zä]+)(?: (\d{4}))? - (\d+)\. ([A-Za-zä]+) (\d{4})/.exec(when), end = /bis (\d+)\. ([A-Za-zä]+) (\d{4})/.exec(when), begin = /ab (\d+)\. ([A-Za-zä]+)/.exec(when);
    let fits = true;
    any = true;
    if (range) fits = today >= at(range[1], range[2], range[3] || range[6]) && today <= at(range[4], range[5], range[6]);
    else if (end) fits = today <= at(end[1], end[2], end[3]);
    else if (begin) fits = m < 9 && today >= at(begin[1], begin[2], y);
    else if (/jeden/.test(when)) fits = hours !== undefined && when.includes(day);
    if (fits) hours = span;
  }
  // "31. Dezember 2026 bis 19:00 Uhr": one day with a later end.
  for (const p of t.matchAll(/(\d+)\. ([A-Za-zä]+) (\d{4}) bis (\d\d:\d\d) Uhr/g)) if (hours && today === at(p[1], p[2], p[3])) hours = { ...hours, closes: minutes(p[4]) };
  // Its last date is over.
  return any && !hours ? null : hours;
}

function read(responses, ctx) {
  const html = responses[0].body, now = minutes(ctx.localTime), items = [];
  let lastClose = 0;
  for (const c of rows(html, 'tab-text-img')) {
    const name = clean(c[1]);
    if (!name) throw new Error('a lift without a name');
    let status = statusOf(c[0]);
    const hours = hoursOf(c.slice(2).join(' '), ctx.localDate);
    if (hours) lastClose = Math.max(lastClose, hours.closes);
    // Outside the row's own hours a tick doesn't say that the lift runs.
    if (status === 'open' && (hours === null || (hours && (now < hours.opens - EARLY_MIN || now >= hours.closes)))) status = 'unknown';
    if (status === 'scheduled' && (hours === null || (hours && now >= hours.closes))) status = 'unknown';
    items.push({ id: name, name, kind: 'lift', status });
  }
  const slopes = rows(html, 'tab-table').map((c) => ({ c, name: clean(c[1]) }));
  slopes.push(...rows(html, 'tab-webcam-map').map((c) => ({ c, name: clean(c[1]) })).filter((s) => s.name === 'Skimovie-Strecke'));
  const over = now >= Math.min(lastClose || SLOPES_CLOSE, SLOPES_CLOSE);
  for (const { c, name } of slopes) {
    if (!name) throw new Error('a slope without a name');
    // Ski touring on another mountain, no slope.
    if (/^Ronachkopf/.test(name)) continue;
    // The upper and the lower part of a slope share number and name, and differ only in colour.
    const colour = (/aria-label="([^"]+)"/.exec(c[1]) || [])[1];
    const status = statusOf(c[0]);
    items.push({ id: colour ? `${name} (${colour})` : name, name, kind: 'slope', status: over && status !== 'closed' ? 'unknown' : status });
  }
  // Should two rows ever share an id, they only count when they agree.
  const found = new Map();
  for (const i of items) { const b = found.get(i.id); found.set(i.id, b && b.status !== i.status ? { ...i, status: 'unknown' } : i); }
  return { items: [...found.values()] };
}
