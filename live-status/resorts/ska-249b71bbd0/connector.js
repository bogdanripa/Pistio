const SITE = 'https://www.infoalpin.ro';
const SLOPE = { deschisa: 'open', inchisa: 'closed' };
const LIFT = { 'În funcțiune': 'open', Oprită: 'closed' };

/** The statuses, the same site's page with every ski area's total, and the live feed of those totals. */
function requests(responses, ctx) {
  return responses.length ? [] : [{ url: `${SITE}/starea-partiilor/sinaia/` }, { url: `${SITE}/partii-romania/` }, { url: `${SITE}/api/partii` }];
}

/**
 * The pages are made now and then, and hold the statuses of that moment without saying when. The feed is of the last
 * minutes. So a page is only believed while its totals are still the feed's: Sinaia's exactly, the country's nearly all.
 */
function checkFresh(sinaia, country, feed) {
  const now = JSON.parse(feed).domenii;
  if (!Array.isArray(now) || now.length < 20) throw new Error('the feed has no list of ski areas (domenii)');
  const here = now.find((d) => d.slug === 'sinaia');
  const line = /data-undeschiem-line[^>]*>\s*(\d+) din \d+/.exec(sinaia);
  const said = line ? Number(line[1]) : /data-undeschiem-line[^>]*>\s*Închis/.test(sinaia) ? 0 : null;
  if (!here || said === null) throw new Error('no total for Sinaia to tell the page\'s age by');
  if (said !== here.deschise) throw new Error(`the page is outdated: ${said} slopes open, the feed says ${here.deschise}`);
  const then = new Map();
  for (const [, card] of country.matchAll(/<li\b[^>]*class="us-card[^"]*"[^>]*>([\s\S]*?)<\/li>/g)) {
    const name = /<h3[^>]*>([\s\S]*?)<\/h3>/.exec(card), state = /<p[^>]*class="us-stare"[^>]*>([\s\S]*?)<\/p>/.exec(card);
    if (!name || !state) continue;
    const word = text(state[1]).trim(), open = /^(\d+) din /.exec(word);
    if (open || word === 'Închis') then.set(text(name[1]).trim(), open ? Number(open[1]) : 0);
  }
  const both = now.filter((d) => then.has(d.nume)), changed = both.filter((d) => then.get(d.nume) !== d.deschise);
  if (both.length < now.length * 0.8) throw new Error(`only ${both.length} of ${now.length} ski areas found on the country's page`);
  if (changed.length > both.length * 0.1) throw new Error(`the page is outdated: ${changed.length} of ${both.length} ski areas have changed since`);
}

function read(responses, ctx) {
  const html = responses[0].body, items = [];
  checkFresh(html, responses[1].body, responses[2].body);
  for (const [, row] of html.matchAll(/<tr\b[^>]*>([\s\S]*?)<\/tr>/g)) {
    const cell = /<td\b([^>]*\bdata-id-harta="([^"]+)"[^>]*)>([\s\S]*?)<\/td>/.exec(row);
    if (!cell) continue;
    const name = /<th\b[^>]*>([\s\S]*?)<\/th>/.exec(row), state = /data-stare="([^"]*)"/.exec(cell[1]);
    if (!name || !state) throw new Error(`slope ${cell[2]}: no name or status`);
    // A remark ("stare-nota") next to "open" can mean only a part is.
    const status = SLOPE[state[1]] || 'unknown';
    items.push({ id: cell[2], name: text(name[1]).trim(), kind: 'slope', status: status === 'open' && /stare-nota/.test(cell[3]) ? 'unknown' : status });
  }
  if (!items.length) throw new Error('no slopes (data-id-harta) on the page');
  const lifts = [...html.matchAll(/class="row-title"[^>]*>([^<]*)<(?:(?!class="row-title")[\s\S])*?data-lift-key="(\d+)"[^>]*>([^<]*)</g)];
  if (!lifts.length) throw new Error('no lifts (data-lift-key) on the page');
  for (const [, name, key, word] of lifts) items.push({ id: `lift-${key}`, name: text(name).trim(), kind: 'lift', status: LIFT[text(word).trim()] || 'unknown' });
  return { items };
}
