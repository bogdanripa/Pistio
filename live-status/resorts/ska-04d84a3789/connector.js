const PAGE = 'https://www.altabadia.org/it/mappa-piste-alta-badia/impianti-alta-badia';
const LIFTS = 'https://www.valgardena.it/it/vacanze-invernali-dolomiti/piste-e-impianti/impianti-aperti/';
/** The slope list comes 12 at a time: the first 12 are in the page itself, the rest in these. */
const MORE = [2, 3, 4, 5, 6, 7, 8, 9];
const PLUGIN = 'tx_zeppelinlistdetailplugin_listdetailplugin';
/** altabadia.org's icon. Any other icon is unknown. */
const ICONS = { 'checked-circle': 'open', 'not-checked-circle': 'closed' };
/** valgardena.it's word for the same. */
const WORDS = { aperto: 'open', aperta: 'open', chiuso: 'closed', chiusa: 'closed' };
const GRADES = ['facile', 'medio', 'difficile'];
/** Alta Badia's own parts of valgardena.it's list, and the six lifts next door that altabadia.org counts as its own too: 53 in all. */
const OWN = ['Corvara', 'Colfosco', 'La Villa', 'San Cassiano', 'Badia'];
const SHARED = { 'Selva - Dantercepies': ['42'], Arabba: ['7', '24', '25', '28', '31'] };
/** The other lifts of the neighbours that are on our map of Alta Badia, by number. */
const NEXT = {
  'Selva - Dantercepies': ['30', '31', '40', '41', '43'],
  'Selva - Plan de Gralba': ['33', '45', '47', '48', '49'],
  'Selva - Passo Sella': ['55'],
  'S. Cristina - Ciampinoi - Selva': ['29'],
  'Canazei - Belvedere': ['105', '107'],
  'Campitello Col Rodella': ['154', '155'],
  Arabba: ['3', '5', '6', '8', '9', '10', '11', '124', '126', '127'],
  Marmolada: ['12', '13', '41', '43'],
};

const tidy = (html) => text(html || '').replace(/\s+/g, ' ').trim();
const first = (re, html) => (re.exec(html) || [])[1];
const known = (table, key) => (Object.hasOwn(table, key) ? table[key] : 'unknown');

/** The page's blocks that load more rows: [{ html, action, uid }]. */
function blocks(page) {
  return page.split(/(?=<div class="list-detail-list-items )/).slice(1).map((html) => {
    const head = html.slice(0, html.indexOf('>'));
    return { html, action: (first(/data-action="([^"]*)"/, head) || '').replace(/&amp;/g, '&'), uid: first(/data-content-uid="(\d+)"/, head) };
  });
}
const cells = (html) => (html.match(/<tr class="f_entity-element"[\s\S]*?<\/tr>/g) || []).map((row) => row.match(/<td[\s\S]*?<\/td>/g) || []);
/** Lift rows have seven cells, slope rows five. */
function block(page, width, what) {
  const found = blocks(page).find((b) => cells(b.html).some((c) => c.length === width));
  if (!found) throw new Error(`no list of ${what} on altabadia.org's page`);
  return found;
}

function requests(responses, ctx) {
  if (!responses.length) return [{ url: PAGE }, { url: LIFTS }];
  if (responses.length > 2) return [];
  const { action, uid } = block(responses[0].body, 5, 'slopes');
  if (!action.startsWith('/it/') || !uid) throw new Error("no address for the rest of altabadia.org's slopes");
  const field = (name, value) => `${encodeURIComponent(PLUGIN + name)}=${encodeURIComponent(value)}`;
  return MORE.map((p) => ({
    url: `https://www.altabadia.org${action}`,
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded; charset=UTF-8', referer: PAGE },
    body: [field('[filter][sortedDataList]', '""'), field('[filter][skiresort_name]', ''), field('[content_uid]', uid), field('[p]', String(p))].join('&'),
  }));
}

/** valgardena.it's lifts: [{ part, number, name, status }], the part being the caption above the row. */
function neighbours(body) {
  const html = body.replace(/<script[\s\S]*?<\/script>/g, ''), start = html.indexOf('<div class="col type">');
  if (start < 0) throw new Error('no list of lifts on valgardena.it');
  const end = html.indexOf('row row-header', start), out = [];
  let part = '';
  for (const row of html.slice(start, end < 0 ? undefined : end).split(/(?=<div class="row (?:row-caption )?gx-3 cq-align-items-start">)/).slice(1)) {
    if (row.startsWith('<div class="row row-caption')) { part = tidy(first(/<div class="col">([\s\S]*?)<\/div>/, row)); continue; }
    if (/icon-skibus/.test(row) || /<b>Mickey Mouse<\/b>/.test(row)) continue; // a carpet that has a gondola's number, 40
    out.push({
      part, number: tidy(first(/number"><b[^>]*>([\s\S]*?)<\/b>/, row)), name: tidy(first(/<div><b>([\s\S]*?)<\/b>/, row)),
      status: known(WORDS, tidy(first(/data-bs-title="([^"]*)"/, row)).toLowerCase()),
    });
  }
  return out;
}

function read(responses, ctx) {
  const page = responses[0].body, items = new Map();
  const icon = (cell) => known(ICONS, first(/href="#icon-([\w-]+)"/, cell) || '');
  // One name twice: we can't tell them apart, so it's only known while both say the same.
  const add = (item) => {
    const same = items.get(item.id);
    if (!same) items.set(item.id, item);
    else if (same.status !== item.status) same.status = 'unknown';
  };

  // Lifts. altabadia.org shows its first 12 and a total; the others come from valgardena.it.
  const seen = new Map();
  for (const c of cells(block(page, 7, 'lifts').html)) seen.set(`${tidy(c[3])} ${tidy(c[1])}`, icon(c[0]));
  const lagazuoi = [...seen.keys()].find((k) => /Lagazuoi/.test(k));
  if (lagazuoi) add({ id: lagazuoi, name: lagazuoi, kind: 'lift', status: seen.get(lagazuoi) });
  const total = /Impianti aperti[\s\S]{0,1500}?counter-box[^>]*>\s*(\d+)\s*\/\s*(\d+)/.exec(page);
  if (!total) throw new Error("no total of open lifts on altabadia.org's page");
  const lifts = neighbours(responses[1].body);
  for (const p of [...OWN, ...Object.keys(NEXT)]) if (!lifts.some((l) => l.part === p)) throw new Error(`no lifts under "${p}" on valgardena.it`);
  const own = (l) => OWN.includes(l.part) || !!SHARED[l.part]?.includes(l.number);
  // More lifts open there than Alta Badia counts itself: some "open" there is old, and we can't say which.
  const doubt = lifts.filter((l) => own(l) && l.status === 'open').length > Number(total[1]);
  for (const l of lifts) {
    if (!own(l) && !NEXT[l.part]?.includes(l.number)) continue;
    if (!l.name) throw new Error(`a lift without a name under "${l.part}"`);
    const id = `${l.number} ${l.name}`.trim();
    let status = l.status;
    if (own(l) && seen.has(id)) status = seen.get(id);
    else if (own(l) && doubt && status === 'open') status = 'unknown';
    add({ id, name: id, kind: 'lift', status });
  }

  // Slopes, all from altabadia.org.
  for (const c of [block(page, 5, 'slopes').html, ...responses.slice(2).map((r) => r.body)].flatMap(cells)) {
    if (c.length !== 5) throw new Error(`a slope row with ${c.length} cells`);
    const name = tidy(c[1]), grade = tidy(c[2]), number = tidy(c[3]).replace(/^(\d+) ([A-Z])$/, '$1$2');
    if (!name || !GRADES.includes(grade)) throw new Error(`a slope without a name or a difficulty we know: ${name} ${grade}`);
    add({ id: `${name} (${grade})`, name: name.includes(number) ? name : `${number} ${name}`, kind: 'slope', status: icon(c[0]) });
  }
  return { items: [...items.values()] };
}
