const PAGE = 'https://www.brasovcity.ro/vino-la-ski/starea-partiilor-si-a-instalatiilor';
/** The town hall's words. With restrictions is still open: people ski it, and the page's warnings say what to mind. */
const WORDS = { deschisa: 'open', 'deschisa cu restrictii': 'open', inchisa: 'closed', functioneaza: 'open', 'nu functioneaza': 'closed' };
/** The dates carry no time. From 10:00 the list of the day before is believed, as the server does for boards without a time. */
const SETTLED = '10:00';

function requests(responses, ctx) {
  return responses.length ? [] : [{ url: PAGE }];
}

const plain = (s) => text(s).normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/\s+/g, ' ').trim().toLowerCase();

function read(responses, ctx) {
  const cards = responses[0].body.replace(/<!--[\s\S]*?-->/g, '').split(/<section\b/).slice(1).filter((s) => /ski-zone-card/.test(s.slice(0, 200)));
  const yesterday = new Date(Date.parse(`${ctx.localDate}T12:00:00Z`) - 864e5).toISOString().slice(0, 10);
  const slopes = new Map(), lifts = [], zones = new Set();
  for (const card of cards) {
    const head = plain((/<h2\b[^>]*>([\s\S]*?)<\/h2>/.exec(card) || [])[1] || ''), day = /\b(\d\d)-(\d\d)-(\d{4})\b/.exec(card.split(/ski-partie\b|ski-instalatie\b/)[0]);
    const zone = head === 'zona superioara' ? 'upper' : head === 'zona inferioara' ? 'lower' : null;
    if (!zone && !head.startsWith('starea instalatiilor')) continue;
    if (!day) throw new Error(`no date for "${head}"`);
    zones.add(zone || 'lifts');
    const date = `${day[3]}-${day[2]}-${day[1]}`, fresh = date >= ctx.localDate || (date === yesterday && ctx.localTime >= SETTLED);
    for (const row of card.split(/class="[^"]*\bski-(?:partie|instalatie)"/).slice(1)) {
      const name = text((/<h[34]\b[^>]*>([\s\S]*?)<\/h[34]>/.exec(row) || [])[1] || '').trim();
      const word = plain((/ski-status">([\s\S]*?)<\/span>/.exec(row) || [])[1] || '');
      if (!name || !word) throw new Error(`a row without a name or a status in "${head}"`);
      const said = WORDS[word] || 'unknown', status = said === 'open' && !fresh ? 'unknown' : said, id = plain(name).replace(/ /g, '-');
      if (zone) slopes.set(id, { ...slopes.get(id), name, [zone]: status });
      else lifts.push({ id: `lift-${id}`, name, kind: 'lift', status });
    }
  }
  if (zones.size !== 3) throw new Error(`not all three lists on the page: ${[...zones].join(', ') || 'none'}`);
  const items = [];
  for (const [id, s] of slopes) {
    // A slope in both zones: we don't know where one ends, so it only has a status when both say the same.
    items.push({ id: `slope-${id}`, name: s.name, kind: 'slope', status: s.upper && s.lower && s.upper !== s.lower ? 'unknown' : s.upper || s.lower });
    // Lupului's easy pieces are all at the bottom, so the lower zone speaks for them.
    if (id === 'lupului' && s.lower) items.push({ id: 'slope-lupului-lower', name: `${s.name}, zona inferioară`, kind: 'slope', status: s.lower });
  }
  return { items: [...items, ...lifts] };
}
