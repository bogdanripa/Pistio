// The operator's list of lifts and slopes, and its report of the day. The list's lifts can say "open" on a day when the
// report says the area is closed, so an "open" lift is only believed when nothing else the operator says speaks against it.
const LIST = 'https://www.skigastein.com/lifte-pisten-winter/';
const REPORT = 'https://srm-reports.intermaps.com/gastein_winter?lang=de';
const AREA = 'Schlossalm-Angertal-Stubnerkogel';

function requests(responses) {
  return responses.length ? [] : [{ url: LIST }, { url: REPORT }];
}

/** The rows of our area's table: the page has one for its lifts and one for its slopes, and others for the areas nearby. */
function rows(html, wrap) {
  const from = html.search(new RegExp(`class="resortwrap ${wrap} resort-SAS"`));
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

function read(responses) {
  const list = responses.find((r) => r.url.startsWith(LIST)).body;
  const report = responses.find((r) => r.url.startsWith('https://srm-reports.')).body;

  const slopes = rows(list, 'sloperesortwrap')
    // Routes for walking up on touring skis aren't slopes.
    .filter((r) => !r.includes('pistentourenroute'))
    .map((r) => {
      const [, , number, name] = cells(r);
      return { id: number, name: `${number} ${name}`, kind: 'slope', status: statusOf(r) };
    });
  const lifts = rows(list, 'liftresortwrap').map((r) => {
    const name = cells(r)[2];
    return { id: name.replace(/^\d+ /, ''), name, kind: 'lift', status: statusOf(r) };
  });

  // The report's line for our area: "Skischaukel mit Talabfahrten geöffnet", or "heute geschlossen".
  const line = new RegExp(`<h3>\\s*${AREA}\\s*</h3>\\s*<span class="gastein-notice">([\\s\\S]*?)</span>`).exec(report);
  if (!line) throw new Error(`the report has no line for ${AREA}`);
  const isOpen = (id) => slopes.some((s) => s.id === id && s.status === 'open');
  const doubt = /geschlossen|gesperrt|eingestellt|außer Betrieb|kein(en)? (Lift)?betrieb/i.test(text(line[1])) || !slopes.some((s) => s.status === 'open');
  for (const l of lifts) {
    if (l.status !== 'open') continue;
    // All three slopes from the top of the Hohe Scharte closed: its lift can hardly be running for skiers.
    if (doubt || (l.id === 'Hohe Scharte Bahn' && !['H1', 'H2', 'H5'].some(isOpen))) l.status = 'unknown';
  }
  return { items: [...lifts, ...slopes] };
}
