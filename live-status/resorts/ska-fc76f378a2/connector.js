// Two official boards:
// - cervinia.it/smart-tv (Cervino SpA), the big screen version of its own page: rows of a name and a status, one block per valley.
// - the feed behind cervinia.it/en/skirama for the Swiss side: { quando: when it was filled, stati: { id: a | p | c | f } }.
//   It has only ids. The names below are the ones the map on that page gives them.
const ITALY = 'https://www.cervinia.it/smart-tv';
const SWISS = 'https://cervinia-api.devtherocks.it/it/wp-json/cervinia-skirama/v1/zermatt';

// Two ids: one line on our map. The last two are Italian slopes that only this feed has.
const SWISS_NAMES = [
  ['613757', 'lift', 'Zermatt - Furi (Matterhorn Express)'],
  ['614137', 'lift', 'Zermatt - Furi'],
  ['614138', 'lift', 'Furi - Schwarzsee (Matterhorn Express)'],
  ['614147', 'lift', 'Schwarzsee - Furgg (Matterhorn Express)'],
  ['614148', 'lift', 'Furgg - Trockener Steg (Matterhorn Express)'],
  ['614139', 'lift', 'Furi - Trockener Steg'],
  ['614143', 'lift', 'Furi - Riffelberg'],
  ['614140', 'lift', 'Trockener Steg - Klein Matterhorn'],
  ['614145', 'lift', '3S Matterhorn Glacier Ride'],
  ['824853', 'lift', '3S Matterhorn Glacier Ride II'],
  ['614144', 'lift', 'Furggsattel'],
  ['614141', 'lift', 'Furgg - Sandiger Boden'],
  ['614142', 'lift', 'Hirli'],
  ['613980', 'lift', 'Gifthittli'],
  ['613979', 'lift', 'Gant - Hohtälli'],
  ['613756', 'lift', 'Zermatt - Sunnegga'],
  ['614105', 'lift', 'Sunnegga - Blauherd'],
  ['614106', 'lift', 'Blauherd - Rothorn'],
  ['614108', 'lift', 'Gant - Blauherd (Hublot Express)'],
  ['614109', 'lift', 'Eja - Sunnegga'],
  ['614110', 'lift', 'Eja - Breitboden'],
  ['614103', 'lift', 'Eisfluh'],
  ['614104', 'lift', 'Patrullarve'],
  ['614111', 'lift', 'Tuftern - Tufternkumme'],
  ['614112', 'lift', 'Tufternkumme - Rothorn'],
  ['614107', 'lift', 'Leisee Shuttle'],
  ['613978', 'lift', 'Rote Nase'],
  ['824846', 'lift', 'Plateau Rosa 1'],
  ['824850', 'lift', 'Plateau Rosa 2'],
  ['824847', 'lift', 'Plateau Rosa 3'],
  ['824848', 'lift', 'Gobba di Rollin'],
  ['613994', 'slope', '36 Gornergrat'],
  ['613998', 'slope', '45 Iglupiste'],
  ['613995', 'slope', '37 Riffelhorn'],
  ['613997', 'slope', '38 Rotenboden'],
  ['613990', 'slope', '28 White Hare'],
  ['613991', 'slope', '29 Kelle'],
  ['613993', 'slope', '26 Grünsee'],
  ['613992', 'slope', '27 Balmbrunnen'],
  ['613996', 'slope', '35 Gifthittli'],
  ['614000', 'slope', '39 Riffelalp'],
  ['613999', 'slope', '40 Riffelboden'],
  ['614001', 'slope', '41 Landtunnel'],
  ['614002', 'slope', '42 Schweigmatten'],
  ['614005', 'slope', '44 Hohtälli'],
  ['614004', 'slope', '25 Berter'],
  ['614006', 'slope', '29 Kelle Schwarz'],
  ['614172', 'slope', '88 Testa II'],
  ['614175', 'slope', '87 Verbindungspiste'],
  ['614169', 'slope', '83 Plateau Rosa'],
  ['614181', 'slope', '84 Ventina Glacier'],
  ['614168,1980683', 'slope', '85 Matterhorn Glacier Paradise'],
  ['614170', 'slope', '81 Fiererpiste'],
  ['614171', 'slope', '80 Testa Grigia'],
  ['1982676', 'slope', '80 Testa Grigia, tratto Teodulo'],
  ['614173', 'slope', '73 Gandegg'],
  ['614165', 'slope', '71 Theodulgletscher'],
  ['614164', 'slope', '72 Furggsattel'],
  ['614167', 'slope', '70 Schusspiste'],
  ['614166', 'slope', '69 Matterhorn'],
  ['614177', 'slope', '66 Theodulsee'],
  ['614182', 'slope', '65 Rennstrecke'],
  ['614158', 'slope', '64 Garten'],
  ['614160', 'slope', '63 Sandiger Boden'],
  ['614174', 'slope', '61 Skiweg'],
  ['614149', 'slope', '57 Aroleid'],
  ['614153', 'slope', '51 Weisse Perle'],
  ['614154', 'slope', '52 Stafelalp'],
  ['614157', 'slope', '50 Blatten'],
  ['614162', 'slope', '53 Oberer Tiefbach'],
  ['614163', 'slope', '55 Hirli'],
  ['614176', 'slope', '56 Kuhbodmen'],
  ['614161', 'slope', '54 Hörnli'],
  ['614156', 'slope', '62 Furgg - Furi'],
  ['614115', 'slope', '7 Standard'],
  ['614118', 'slope', '6 Easy run'],
  ['1983599', 'slope', '6a Adlerpiste'],
  ['614120', 'slope', '5 Eisfluh'],
  ['614122', 'slope', '14 Kumme'],
  ['614128', 'slope', '12 Schneehuhn'],
  ['614114', 'slope', '1 Untere National'],
  ['614130', 'slope', '2 Ried'],
  ['614132', 'slope', '2a Riedweg'],
  ['614131', 'slope', '3 Howette'],
  ['614116', 'slope', '4 Brunnjeschbord'],
  ['614113', 'slope', '8 Obere National'],
  ['614117', 'slope', '9 Tuftern'],
  ['614127,996216', 'slope', '11 Rotweng'],
  ['614129', 'slope', '13 Downhill'],
  ['614123', 'slope', '15 Tufternkumme'],
  ['614125', 'slope', '19 Fluhalp'],
  ['1983637', 'slope', '75 Verbindung Theodulsee'],
  ['614058', 'slope', '3bis Falliniere'],
  ['613743', 'slope', '8a Becca d’Aran'],
];
const VALLEYS = ['cervinia', 'valtournenche', 'chamois', 'torgnon', 'zermatt'];
/** O open, F closed, P expected to open, H and HP out of service. */
const ITALIAN = { O: 'open', F: 'closed', P: 'scheduled', H: 'hold', HP: 'hold' };
const SWISS_WORDS = { a: 'open', c: 'closed', p: 'scheduled', f: 'hold' };
const TYPES = { lift: 'cable car', gondola: 'gondola', 'seggiovia-4': 'chairlift', skilift: 'ski tow', 'carpet-lift': 'magic carpet' };
const COLOURS = { B: 'blue', R: 'red', N: 'black' };

/** The site writes the names in small letters and draws them with capitals. */
const title = (s) => s.replace(/(^|[\s-])([^\s-])/g, (all, before, letter) => before + letter.toUpperCase());

function requests(responses) {
  return responses.length ? [] : [{ url: ITALY }, { url: SWISS }];
}

function italy(html) {
  const rows = [...html.split('__NUXT__=')[0].matchAll(/(?:#icon-([\w-]+)"|pista-level-(\w*)")((?:(?!#icon-|pista-level-|impianto-status-)[\s\S])*)impianto-status-(\w*)/g)];
  const items = new Map(), seen = [];
  let valley = null;
  for (const [, icon, level, middle, code] of rows) {
    const kind = icon ? 'lift' : 'slope';
    if (icon && !TYPES[icon]) continue; // the links between valleys
    let name = text(`<i ${middle}">`);
    if (!name) throw new Error('a row without a name on the Italian board');
    // Each block starts with a row for the valley as a whole.
    if (icon === 'lift' && VALLEYS.includes(name)) { valley = name; seen.push(name); continue; }
    if (valley !== 'cervinia' && valley !== 'valtournenche') continue;
    // On our map 29bis is one line: its two halves go together, unknown while they differ.
    if (/^29bis /.test(name)) name = name.replace(/ (alta|bassa)$/, '');
    const what = icon ? TYPES[icon] : COLOURS[level] || 'other';
    const id = `${valley} ${what} ${name}`, status = ITALIAN[code] || 'unknown', before = items.get(id);
    items.set(id, { id, name: icon ? `${title(name)} (${what})` : title(name), kind, status: before && before.status !== status ? 'unknown' : status });
  }
  if (!seen.includes('cervinia') || !seen.includes('valtournenche')) throw new Error('the Italian board has no block for Cervinia or Valtournenche');
  return [...items.values()];
}

function swiss(body, ctx) {
  const feed = JSON.parse(body);
  if (!feed.stati || !Number.isFinite(feed.quando)) throw new Error('the Swiss feed has no statuses or no time');
  // The resort's own page doesn't use it either once it's half an hour old.
  const old = Date.parse(ctx.now) / 1000 - feed.quando > 1800;
  const items = SWISS_NAMES.map(([id, kind, name]) => {
    let status = id.split(',').map((i) => SWISS_WORDS[feed.stati[i]] || 'unknown').reduce((a, b) => (a === b ? a : 'unknown'));
    if (old) status = 'unknown';
    // Every lift there starts by 09:30: one still "in preparation" later in the day is stopped (seen with strong wind).
    if (kind === 'lift' && status === 'scheduled' && ctx.localTime >= '10:00') status = 'hold';
    return { id: `z${id.split(',')[0]}`, name, kind, status };
  });
  if (items.filter((i) => !old && i.status === 'unknown').length > items.length / 4) throw new Error('the Swiss feed no longer has the ids we know');
  return { items, updatedAt: old ? null : new Date(feed.quando * 1000).toISOString() };
}

function read(responses, ctx) {
  for (const r of responses) if (r.status !== 200) throw new Error(`${r.url} answered ${r.status}`);
  const z = swiss(responses[1].body, ctx);
  return { updatedAt: z.updatedAt, items: [...italy(responses[0].body), ...z.items] };
}
