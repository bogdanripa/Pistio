const PAGE = 'https://www.valgardena.it/it/vacanze-invernali-dolomiti/piste-e-impianti';
/** The page's word next to its icon. Any other word is unknown. */
const WORDS = { aperto: 'open', aperta: 'open', chiuso: 'closed', chiusa: 'closed' };
/** Val Gardena's own parts of the two lists: every row counts. */
const LIFT_PARTS = ['Selva - Dantercepies', 'Selva - Plan de Gralba', 'Selva - Passo Sella', 'S. Cristina - Ciampinoi - Selva', 'S. Cristina - Monte Pana', 'Ortisei - Resciesa - Col Raiser - S. Cristina', 'Ortisei - Palmer - Furdenan'];
const SLOPE_PARTS = ['Selva - Dantercepies', 'Selva - Plan de Gralba', 'Selva - Passo Sella', 'S. Cristina - Ciampinoi - Selva', 'S. Cristina - Monte-Pana - Col Raiser', 'Ortisei - Resciesa - Seceda - Col Raiser - S. Cristina', 'Ortisei - Palmer - Furdenan'];
/** The mountains next door: only the lifts, by number, and the slopes that reach onto our map of Val Gardena. */
const NEXT_LIFTS = {
  'Alpe di Siusi': ['59', '65', '66', '69', '70'],
  'Canazei - Belvedere': ['103', '105', '107'],
  'Campitello Col Rodella': ['151', '152', '153', '154', '155', '156'],
  Corvara: ['19', '23'],
  Colfosco: ['34', '36', '39', '40'],
  Arabba: ['3', '5', '6', '7', '8', '9', '124', '126', '127'],
};
const NEXT_SLOPES = { 'Alpe di Siusi': /floralpina|florian|mezd|ludy|al sole/i };
const GRADES = ['Facile', 'Medio', 'Difficile'];

function requests(responses, ctx) {
  return responses.length ? [] : [{ url: `${PAGE}/impianti-aperti/` }, { url: `${PAGE}/piste-aperte/` }];
}

const tidy = (html) => text(html || '').replace(/\s+/g, ' ').trim();
const first = (re, html) => (re.exec(html) || [])[1];
const status = (word) => (Object.hasOwn(WORDS, word.toLowerCase()) ? WORDS[word.toLowerCase()] : 'unknown');

/** The list after its header row: [{ part, html }], the part being the caption above the row. */
function rows(response, header, what) {
  const html = response.body.replace(/<script[\s\S]*?<\/script>/g, ''), start = html.indexOf(header);
  if (start < 0) throw new Error(`no list of ${what} on the page`);
  const end = html.indexOf('row row-header', start), out = []; // a next list, such as the cross-country trails, isn't ours
  let part = '';
  for (const row of html.slice(start, end < 0 ? undefined : end).split(/(?=<div class="row (?:row-caption )?gx-3 cq-align-items-start">)/).slice(1)) {
    if (row.startsWith('<div class="row row-caption')) part = tidy(first(/<div class="col">([\s\S]*?)<\/div>/, row));
    else out.push({ part, html: row });
  }
  return out;
}

function check(list, parts, what) {
  for (const p of parts) if (!list.some((r) => r.part === p)) throw new Error(`no ${what} under "${p}"`);
}

function read(responses, ctx) {
  const lifts = rows(responses[0], '<div class="col type">', 'lifts'), slopes = rows(responses[1], '<div class="col name">Pist', 'slopes');
  check(lifts, [...LIFT_PARTS, ...Object.keys(NEXT_LIFTS)], 'lifts');
  check(slopes, [...SLOPE_PARTS, ...Object.keys(NEXT_SLOPES)], 'slopes');
  const items = new Map();
  // One name twice in one colour: we can't tell them apart, so it's only known while both say the same.
  const add = (item) => {
    const same = items.get(item.id);
    if (!same) items.set(item.id, item);
    else if (same.status !== item.status) same.status = 'unknown';
  };
  for (const { part, html } of lifts) {
    const number = tidy(first(/number"><b[^>]*>([\s\S]*?)<\/b>/, html));
    if (!LIFT_PARTS.includes(part) && !(NEXT_LIFTS[part] || []).includes(number)) continue;
    if (/icon-skibus/.test(html)) continue;
    const name = tidy(first(/<div><b>([\s\S]*?)<\/b>/, html));
    if (!name) throw new Error(`a lift without a name under "${part}"`);
    const label = `${number} ${name}`.trim();
    add({ id: label, name: label, kind: 'lift', status: status(tidy(first(/data-bs-title="([^"]*)"/, html))) });
  }
  for (const { part, html } of slopes) {
    const name = tidy(first(/<div class="col name">([\s\S]*?)<\/div>/, html));
    if (!name) throw new Error(`a slope without a name under "${part}"`);
    if (!SLOPE_PARTS.includes(part) && !NEXT_SLOPES[part]?.test(name)) continue;
    const grade = tidy(first(/difficulty[^>]*>([\s\S]*?)<\/div>/, html));
    if (!GRADES.includes(grade)) throw new Error(`a slope without a difficulty we know: ${name}`);
    add({ id: `${name} (${grade})`, name, kind: 'slope', status: status(tidy(first(/state-label[^>]*>([\s\S]*?)<\/div>/, html))) });
  }
  return { items: [...items.values()] };
}
