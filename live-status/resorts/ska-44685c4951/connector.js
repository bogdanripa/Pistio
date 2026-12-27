// The operator's list of lifts and slopes for the whole valley, and its report of the day. This area's map holds the Graukogel,
// whose lifts have a block of their own, and the foot of the Stubnerkogel across the valley, which is in the block next door.
const LIST = 'https://www.skigastein.com/lifte-pisten-winter/';
const REPORT = 'https://srm-reports.intermaps.com/gastein_winter?lang=de';
const NEXT_DOOR = 'Schlossalm-Angertal-Stubnerkogel';
// What of the block next door is on this area's map.
const FROM_NEXT_DOOR = ['Stubnerkogelbahn I', 'Buchebenlift', 'B13', 'B14'];

function requests(responses) {
  return responses.length ? [] : [{ url: LIST }, { url: REPORT }];
}

/** The rows of one block: the page has one for the lifts and one for the slopes of each mountain. */
function rows(html, wrap, resort) {
  const from = html.search(new RegExp(`class="resortwrap ${wrap} resort-${resort}"`));
  if (from < 0) throw new Error(`no ${wrap} for ${resort}`);
  const to = html.indexOf('</table>', from);
  if (to < 0) throw new Error(`${wrap} for ${resort} has no end`);
  return html.slice(from, to).split('<tr>').slice(1).filter((r) => r.includes('<td'));
}

const cells = (row) => row.split(/<td[^>]*>/).slice(1).map((c) => text(c).replace(/\s+/g, ' ').trim());

function statusOf(row) {
  const open = /class="openlifts"/.test(row), closed = /class="closedlifts"/.test(row);
  return open === closed ? 'unknown' : open ? 'open' : 'closed';
}

function block(list, resort) {
  const lifts = rows(list, 'liftresortwrap', resort).map((r) => {
    const name = cells(r)[2];
    return { id: name.replace(/^\d+ /, ''), name, kind: 'lift', status: statusOf(r) };
  });
  const slopes = rows(list, 'sloperesortwrap', resort)
    // Routes for walking up on touring skis aren't slopes.
    .filter((r) => !r.includes('pistentourenroute'))
    .map((r) => {
      const [, , number, name] = cells(r);
      return { id: number, name: `${number} ${name}`, kind: 'slope', status: statusOf(r) };
    });
  return { lifts, slopes };
}

/** The list's lifts can say "open" on a closed day: without an open slope on their mountain, or with [doubt], that isn't believed. */
function believed({ lifts, slopes }, doubt) {
  const not = doubt || !slopes.some((s) => s.status === 'open');
  return [...lifts.map((l) => (l.status === 'open' && not ? { ...l, status: 'unknown' } : l)), ...slopes];
}

function read(responses) {
  const list = responses.find((r) => r.url.startsWith(LIST)).body;
  const report = responses.find((r) => r.url.startsWith('https://srm-reports.')).body;

  const graukogel = block(list, 'GK');
  if (!graukogel.lifts.length) throw new Error('no lifts listed for the Graukogel');

  const line = new RegExp(`<h3>\\s*${NEXT_DOOR}\\s*</h3>\\s*<span class="gastein-notice">([\\s\\S]*?)</span>`).exec(report);
  if (!line) throw new Error(`the report has no line for ${NEXT_DOOR}`);
  const doubt = /geschlossen|gesperrt|eingestellt|außer Betrieb|kein(en)? (Lift)?betrieb/i.test(text(line[1]));
  const nextDoor = believed(block(list, 'SAS'), doubt).filter((i) => FROM_NEXT_DOOR.includes(i.id));
  if (nextDoor.length !== FROM_NEXT_DOOR.length) throw new Error(`only ${nextDoor.length} of ${FROM_NEXT_DOOR.length} at the Stubnerkogel's foot`);

  return { items: [...believed(graukogel, false), ...nextDoor] };
}
