// The lift company's own list, drawn as plain HTML: one tab per mountain, in it a table of lifts ("Lifte") and one of slopes ("Pisten").
const PAGE = 'https://www.snow-space.com/offenelifte';
/** The tabs with this resort's own mountains, by the number in their id. The third part of an id says which one. */
const OWN = { 3: 'flachau', 4: 'wagrain', 5: 'stjohann' };
/** The neighbours' tabs on the same page: only the rows our map of this area reaches over to. */
const NEXT_DOOR = {
  1036: { key: 'shuttleberg', rows: /^(6 SB (Absolut|Family|Lumberjack|Powder|Sunshine) Shuttle|4 SB Bubble Shuttle|Beginnerlift Flachauwinkl|Beginners Area Flachauwinkl|Family Piste (blau|rot)|Family Run (Absolut - Family|Bubble|Powder|Sunshine)|Panorama Piste|(Absolut|Bubble|Lumberjack|Powder|Schüttalm|Sunshine) Piste|Lumberjack|Lumberjack Piste rot)$/ },
  987: { key: 'zauchensee', rows: /^(Highliner I|Highliner I Piste|Highliner I Skiweg)$/ },
};
/** in_preparation has a cross like closed, and no word on the page. */
const STATUS = { open: 'open', closed: 'closed' };
/** Listed under the slopes, but no slopes: timed races, the film run, and two attractions without a colour. */
const OTHER_TYPE = 'rennstrecke', OTHER = /^(Wagrainis Winterwelt|Teufelsroute)$/;

function requests(responses) {
  return responses.length ? [] : [{ url: PAGE }];
}

/** Is the World Cup slope closed today, by the notice under the list ("Von 28.12.2026 bis einschließlich 07.01.2027 ist die ... gesperrt")? */
function worldCupClosed(html, today) {
  const iso = (d, m, y) => `${y}-${m.padStart(2, '0')}-${d.padStart(2, '0')}`;
  const notice = /von (\d\d?)\.(\d\d?)\.(\d{4}) bis (?:einschließlich )?(\d\d?)\.(\d\d?)\.(\d{4}) ist die Hermann Maier Weltcup[^.]{0,200}gesperrt/i.exec(text(html).replace(/\s+/g, ' '));
  return !!notice && today >= iso(notice[1], notice[2], notice[3]) && today <= iso(notice[4], notice[5], notice[6]);
}

function read(responses, ctx) {
  const html = responses[0].body, found = new Map(), clean = (s) => text(s).replace(/\s+/g, ' ').trim();
  const start = html.indexOf('id="tab-pane-');
  if (start < 0) throw new Error('no tabs with lifts and slopes');
  const raceOff = worldCupClosed(html.slice(start), ctx.localDate), seen = new Set();
  for (const pane of html.slice(start).split(/(?=id="tab-pane-\d+")/)) {
    const tab = /^id="tab-pane-(\d+)"/.exec(pane)[1], next = NEXT_DOOR[tab], where = OWN[tab] || (next && next.key);
    if (!where) continue;
    seen.add(where);
    for (const part of pane.split(/(?=<h2[\s>])/).slice(1)) {
      const title = clean(/^<h2[^>]*>([\s\S]*?)<\/h2>/.exec(part)?.[1] || ''), kind = { Lifte: 'lift', Pisten: 'slope' }[title];
      if (!kind) continue; // the routes for walking up, and what stands under the list
      const rows = part.split(/(?=<div class="[^"]*\blift-table-row\b)/).slice(1);
      if (!rows.length) throw new Error(`${where}: no rows under ${title}`);
      for (const row of rows) {
        const mark = /class="lift-status lift-status--(\w+)"/.exec(row), named = /<div class="(?:col-md-5 col-4|col-5)">([\s\S]*?)<\/div>/.exec(row), name = named && clean(named[1]);
        if (!mark || !name) throw new Error(`${where}: a row without a status or a name`);
        if (next && !next.rows.test(name)) continue;
        const color = kind === 'slope' ? (/slope-type--([\w-]+)/.exec(row) || /lift-table-slope-icon[^>]*>\s*<i class="icon icon-([\w-]+)/.exec(row) || [])[1] || '' : '';
        if (kind === 'slope' && (color === OTHER_TYPE || (!color && OTHER.test(name)))) continue;
        let status = Object.hasOwn(STATUS, mark[1]) ? STATUS[mark[1]] : 'unknown';
        // The list kept this one open on the first day of its closure for the race.
        if (raceOff && status === 'open' && /Weltcupstrecke \(Abfahrt Starjet 1\)/.test(name)) status = 'unknown';
        // Some names are there twice, in two colours (two slopes) or in one (the same slope).
        const id = [where, kind, name, color].filter(Boolean).join('|'), before = found.get(id);
        found.set(id, { id, name, kind, status: before && before.status !== status ? 'unknown' : status });
      }
    }
  }
  for (const w of Object.values(OWN)) if (!seen.has(w)) throw new Error(`no tab for ${w}`);
  return { items: [...found.values()] };
}
