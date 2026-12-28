const PAGE = 'https://www.brasovcity.ro/vino-la-ski/starea-partiilor-si-a-instalatiilor';
/** The town hall's words. With restrictions is still open: people ski it, and the page's warnings say what to mind. */
const WORDS = { deschisa: 'open', 'deschisa cu restrictii': 'open', inchisa: 'closed', functioneaza: 'open', 'nu functioneaza': 'closed' };
/** The dates carry no time. From 10:00 the list of the day before is believed, as the server does for boards without a time. */
const SETTLED = '10:00';
/** The lifts' list keeps its date while nothing changes. It's believed this many days, on a day the slopes' list is current. */
const LIFT_DAYS = 7;

function requests(responses, ctx) {
  return responses.length ? [] : [{ url: PAGE }];
}

const plain = (s) => text(s).normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/\s+/g, ' ').trim().toLowerCase();

function read(responses, ctx) {
  const cards = responses[0].body.replace(/<!--[\s\S]*?-->/g, '').split(/<section\b/).slice(1).filter((s) => /ski-zone-card/.test(s.slice(0, 200)));
  const yesterday = new Date(Date.parse(`${ctx.localDate}T12:00:00Z`) - 864e5).toISOString().slice(0, 10);
  const weekAgo = new Date(Date.parse(`${ctx.localDate}T12:00:00Z`) - LIFT_DAYS * 864e5).toISOString().slice(0, 10);
  const slopes = new Map(), lifts = [], zones = new Set();
  for (const card of cards) {
    const head = plain((/<h2\b[^>]*>([\s\S]*?)<\/h2>/.exec(card) || [])[1] || ''), day = /\b(\d\d)-(\d\d)-(\d{4})\b/.exec(card.split(/ski-partie\b|ski-instalatie\b/)[0]);
    const zone = head === 'zona superioara' ? 'upper' : head === 'zona inferioara' ? 'lower' : null;
    if (!zone && !head.startsWith('starea instalatiilor')) continue;
    if (!day) throw new Error(`no date for "${head}"`);
    zones.add(zone || 'lifts');
    const date = `${day[3]}-${day[2]}-${day[1]}`, fresh = date >= ctx.localDate || (date === yesterday && ctx.localTime >= SETTLED);
    const recent = date >= weekAgo;
    for (const row of card.split(/class="[^"]*\bski-(?:partie|instalatie)"/).slice(1)) {
      const name = text((/<h[34]\b[^>]*>([\s\S]*?)<\/h[34]>/.exec(row) || [])[1] || '').trim();
      const word = plain((/ski-status">([\s\S]*?)<\/span>/.exec(row) || [])[1] || '');
      if (!name || !word) throw new Error(`a row without a name or a status in "${head}"`);
      const said = WORDS[word] || 'unknown', status = said === 'open' && !fresh ? 'unknown' : said, id = plain(name).replace(/ /g, '-');
      if (zone) slopes.set(id, { ...slopes.get(id), name, [zone]: status });
      else lifts.push({ id: `lift-${id}`, name, kind: 'lift', status, said, recent });
    }
  }
  if (zones.size !== 3) throw new Error(`not all three lists on the page: ${[...zones].join(', ') || 'none'}`);
  // An open slope here is one from a current list: the resort is running and the page is looked after.
  const running = [...slopes.values()].some((s) => s.upper === 'open' || s.lower === 'open');
  for (const l of lifts) {
    if (l.said === 'open' && l.recent && running) l.status = 'open';
    delete l.said;
    delete l.recent;
  }
  const items = [], slope = (id, name, status) => items.push({ id: `slope-${id}`, name, kind: 'slope', status });
  // What may be skied least goes first: closed, not known, open.
  const least = ['closed', 'unknown', 'open'], NAMES = { upper: 'zona superioară', lower: 'zona inferioară' };
  for (const [id, s] of slopes) {
    const parts = ['upper', 'lower'].filter((z) => s[z]);
    if (id === 'lupului') {
      // Our map has Lupului in two, so each zone has its own ways.
      for (const z of parts) slope(`${id}-${z}`, `${s.name}, ${NAMES[z]}`, s[z]);
    } else if (parts.length === 1 || s.upper === s.lower) slope(id, s.name, s[parts[0]]);
    else {
      // We don't know where one zone ends and the other starts, so all our ways of this slope go with the zone that's closed:
      // better no route over the open part than one down the closed part. The other zone is only a line in the list.
      parts.sort((a, b) => least.indexOf(s[a]) - least.indexOf(s[b]));
      parts.forEach((z, i) => slope(i ? `${id}-other-zone` : id, `${s.name}, ${NAMES[z]}`, s[z]));
    }
  }
  return { items: [...items, ...lifts] };
}
