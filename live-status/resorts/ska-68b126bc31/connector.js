// The alliance of the seven resorts has one page with every lift and slope of all the valleys, drawn as HTML. No numbers of its own, so an
// id is made of the valley, the name and, for a slope, its colour: names repeat from valley to valley, and in two colours inside one.
const PAGE = 'https://www.les3vallees.com/en/live/lifts-and-trails-opening';
const VALLEYS = { 'Courchevel Valley': 'courchevel', 'Meribel Valley': 'meribel', 'Les Menuires - Saint-Martin': 'menuires', 'Val Thorens - Orelle': 'valthorens' };
/** The page's four words. "Forecast" is planned for today and not open yet. */
const STATUS = { Opened: 'open', Closed: 'closed', 'Closed (off season)': 'closed', Forecast: 'scheduled' };
const COLOURS = { '#32A071': 'green', '#00A0FF': 'blue', '#D71B0D': 'red', '#000': 'black' };
/** Two lifts with one name in the same valley: only the icon tells them apart, by the way its drawing starts. */
const SHARED = { 'menuires/preyerand': 1, 'menuires/reberty': 1, 'valthorens/3 vallees': 1 };

function requests(responses) {
  return responses.length ? [] : [{ url: PAGE }];
}

const clean = (s) => text(s).replace(/\s+/g, ' ').trim();
/** "Altiport." and "ALTIPORT" are the same: dots and capitals come and go. */
const key = (s) => s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[.\s]+$/, '').replace(/’/g, "'");
const ICONS = { 'M63.3 ': 'chair', 'M216.3': 'carpet', 'M205.2': 'funitel', 'M56.7 ': 'cabin' };
function iconOf(row) {
  const found = ICONS[(/<path style="fill:none"[^>]*><path d="(.{6})/.exec(row) || [])[1]];
  if (!found) throw new Error('an icon we do not know, for a name two lifts share');
  return found;
}

/** Slopes the page has in parts where our map has one line: together they're one, "unknown" while the parts differ. */
const PARTS = [
  [/^slope\/menuires\/(bettex|gros tougne|preyerand|violette) (bas|haut)\//, /\s+(bas|haut)$/i],
  [/^slope\/menuires\/fred covili partie basse\//, /\s+partie basse$/i],
  [/^slope\/valthorens\/fond (bas|haut)\//, /\s+(bas|haut)$/i],
  [/^slope\/meribel\/(chamois|mauduit) - \d\//, /\s+-\s+\d$/],
];

/** The page prints today's hours next to each lift. An "Opened" left over outside them isn't open. */
function within(status, hours, now) {
  const m = /^(\d\d:\d\d) (\d\d:\d\d)$/.exec(hours);
  if (status !== 'open' || !m) return status;
  return now >= m[2] ? 'closed' : now < m[1] ? 'scheduled' : status;
}

function read(responses, ctx) {
  const items = [], seen = new Map();
  for (const part of responses[0].body.split('<h4>').slice(1)) {
    const title = clean(part.slice(0, part.indexOf('</h4>'))).split(' +')[0], valley = VALLEYS[title];
    if (!valley) throw new Error(`a valley we don't know: ${title.slice(0, 60)}`);
    const lists = {};
    for (const list of part.split('<span class="prl__state-table-action-name">').slice(1)) {
      const of = clean(list.slice(0, list.indexOf('</span>')));
      const kind = { Lifts: 'lift', 'Alpine ski slopes': 'slope' }[of];
      if (kind) lists[kind] = list.split('<div class="prl__state-track-item">').slice(1);
    }
    for (const kind of ['lift', 'slope']) {
      if (!lists[kind]?.length) throw new Error(`no ${kind}s for ${title}`);
      for (const row of lists[kind]) {
        let name = clean((/label-container">([\s\S]*?)<\/span>/.exec(row) || [])[1] || '').replace(/[.\s]+$/, '');
        const word = clean((/<span class="tag [^"]*">([^<]*)</.exec(row) || [])[1] || '');
        const hours = clean((/label-schedule">([^<]*)</.exec(row) || [])[1] || '');
        if (!name || !word) throw new Error(`a ${kind} without a name or a status in ${title}`);
        const colour = COLOURS[(/<circle[^>]*fill="(#\w+)"/.exec(row) || [])[1]] || 'other';
        const idOf = () => {
          const own = `${valley}/${key(name)}`;
          return kind === 'slope' ? `slope/${own}/${colour}` : `lift/${own}${SHARED[own] ? `/${iconOf(row)}` : ''}`;
        };
        let id = idOf(), status = STATUS[word] || 'unknown';
        const part = PARTS.find(([is]) => is.test(id));
        if (part) { name = name.replace(part[1], ''); id = idOf(); }
        if (kind === 'lift') status = within(status, hours, ctx.localTime);
        const twin = seen.get(id);
        if (twin) { if (twin.status !== status) twin.status = 'unknown'; continue; }
        const item = { id, name, kind, status };
        seen.set(id, item); items.push(item);
      }
    }
  }
  if (!items.length) throw new Error('no valleys on the page');
  return { items };
}
