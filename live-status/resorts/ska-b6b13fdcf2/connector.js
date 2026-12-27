// The operator's list of lifts and slopes for the whole valley, and its report of the day. The list's lifts can say "open"
// on a day when the report says the area is closed, so an "open" lift is only believed when nothing else speaks against it.
const LIST = 'https://www.skigastein.com/lifte-pisten-winter/';
const REPORT = 'https://srm-reports.intermaps.com/gastein_winter?lang=de';
const AREA = 'Sportgastein';
const MONTHS = ['Januar|Jänner', 'Februar|Feber', 'März', 'April', 'Mai', 'Juni', 'Juli', 'August', 'September', 'Oktober', 'November', 'Dezember'];

function requests(responses) {
  return responses.length ? [] : [{ url: LIST }, { url: REPORT }];
}

/** The rows of our area's table: the page has one for its lifts and one for its slopes, and others for the areas nearby. */
function rows(html, wrap) {
  const from = html.search(new RegExp(`class="resortwrap ${wrap} resort-SG"`));
  if (from < 0) throw new Error(`no ${wrap} for ${AREA}`);
  const to = html.indexOf('</table>', from);
  if (to < 0) throw new Error(`${wrap} has no end`);
  return html.slice(from, to).split('<tr>').slice(1).filter((r) => r.includes('<td'));
}

const cells = (row) => row.split(/<td[^>]*>/).slice(1).map((c) => text(c).replace(/\s+/g, ' ').trim());

function statusOf(row) {
  const open = /class="openlifts"/.test(row), closed = /class="closedlifts"/.test(row);
  return open === closed ? 'unknown' : open ? 'open' : 'closed';
}

/** Is the report's own date ("27. Dezember 2026") today's? */
function isToday(report, localDate) {
  const d = /<span>\s*(\d{1,2})\.\s*([A-Za-zä]+)\s+(\d{4})\s*<\/span>/.exec(report);
  const month = d ? MONTHS.findIndex((m) => m.split('|').includes(d[2])) + 1 : 0;
  return month > 0 && `${d[3]}-${String(month).padStart(2, '0')}-${d[1].padStart(2, '0')}` === localDate;
}

function read(responses, ctx) {
  const list = responses.find((r) => r.url.startsWith(LIST)).body;
  const report = responses.find((r) => r.url.startsWith('https://srm-reports.')).body;

  const slopes = [];
  for (const r of rows(list, 'sloperesortwrap')) {
    // Routes for walking up on touring skis aren't slopes.
    if (r.includes('pistentourenroute')) continue;
    const [, , number, name] = cells(r), status = statusOf(r);
    // S1b is listed twice: one slope, and unknown when the two rows disagree.
    const same = slopes.find((s) => s.id === number);
    if (same) { if (same.status !== status) same.status = 'unknown'; continue; }
    slopes.push({ id: number, name: `${number} ${name}`, kind: 'slope', status });
  }
  const lifts = rows(list, 'liftresortwrap').map((r) => {
    const name = cells(r)[2];
    return { id: name.replace(/^\d+ /, ''), name, kind: 'lift', status: statusOf(r) };
  });

  // The report's line for our area, "heute geschlossen" on a day without skiing.
  const found = new RegExp(`<h3>\\s*${AREA}\\s*</h3>\\s*<span class="gastein-notice">([\\s\\S]*?)</span>`).exec(report);
  if (!found) throw new Error(`the report has no line for ${AREA}`);
  const line = text(found[1]).trim();
  const noSlope = !slopes.some((s) => s.status === 'open');
  // The operator says so in words, today, and its slopes agree: closed. Any lesser doubt: not known.
  const shut = noSlope && /^heute geschlossen/i.test(line) && isToday(report, ctx.localDate);
  const doubt = noSlope || /geschlossen|gesperrt|eingestellt|außer Betrieb|kein(en)? (Lift)?betrieb/i.test(line);
  for (const l of lifts) if (l.status === 'open' && doubt) l.status = shut ? 'closed' : 'unknown';
  return { items: [...lifts, ...slopes] };
}
