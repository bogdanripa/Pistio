const FASSA = 'https://www.fassa.com/it/piste-e-impianti/skiarea';
const GARDENA = 'https://www.valgardena.it/it/vacanze-invernali-dolomiti/piste-e-impianti';
/** Both sites' word for it. Any other word is unknown. */
const WORDS = { aperto: 'open', aperta: 'open', chiuso: 'closed', chiusa: 'closed' };
const COLOURS = { blue: 'blu', red: 'rossa', black: 'nera' };
/** The lifts next door that are on our map of Val di Fassa, by number, from valgardena.it. */
const NEXT_LIFTS = {
  'Selva - Dantercepies': ['30', '31', '40', '41', '42'],
  'Selva - Plan de Gralba': ['33', '45', '47', '48', '49'],
  'S. Cristina - Ciampinoi - Selva': ['29'],
  'Alpe di Siusi': ['65'],
  Corvara: ['19', '23'],
  Colfosco: ['34', '36', '39', '40'],
  Arabba: ['3', '5', '6', '7', '8', '9', '127'],
};
/** The slopes next door that are on our map, as "name (difficulty)", from valgardena.it. */
const NEXT_SLOPES = {
  'Selva - Dantercepies': ['Frea (Medio)', 'Val Setus (Medio)', 'Costabella (Medio)', 'Frara - Val Setus (Medio)', 'Dantercepies (Medio)', 'Dantercepies - Selva (Facile)'],
  'Selva - Plan de Gralba': ['Schiappen - Sella (Facile)', 'Falk (Medio)', 'Spacca Ossi / Funtanes (Medio)', 'Piz Seteur - Città dei Sassi (Facile)', 'Plan de Gralba (Facile)',
    'Ciampinoi - Piza Pranseies (Medio)', 'Piz Sella 5 (Medio)', 'Sole/Piz Seteur (Facile)', 'Piz Seteur - Gran Paradiso (Medio)'],
  'Selva - Passo Sella': ['Sas Betit (Facile)', 'Città dei Sassi (Facile)', 'Pradel-Salei-Grohmann (Medio)'],
  'S. Cristina - Ciampinoi - Selva': ['Ciampinoi 5 (Medio)', 'Collegamento Ciampinoi - Costabella (Medio)'],
  'Alpe di Siusi': ['Florian 1 (Medio)', 'Florian 2 (Medio)', 'Florian - Zallinger - Floralpina (Medio)'],
};
/** Slopes that others branch off from or end on. While one of those is open, "closed" can only mean a part, and we can't say which. */
const NEEDED = {
  'Buffaure Panorama (rossa)': ['Salvan (blu)', 'Buffaure di sotto (rossa)', 'Valvacin (rossa)', 'Vulcano (nera)'],
  'Salvan (blu)': ['Buffaure di sotto (rossa)'],
  'Valvacin (rossa)': ['Valvacin B (rossa)'],
  'Aloch (nera)': ['Aloch Variante Checene (rossa)'],
  'Cinque Dita (rossa)': ['3-Tre (rossa)'],
  'Pian Frataces (rossa)': ['Canazei (rossa)'],
  'Vernel + Gherdecia': ['Variante Super Red (rossa)'],
  'Maria (blu)': ['Belvedere 2 (rossa)'],
  'Roseal (rossa)': ['Variante Sella Brunech (nera)'],
  'Thoeni (rossa)': ['Collegamento Ciampedie - Thoeni (rossa)'],
  '3-Tre (rossa)': ['3-Tre - Mortic (rossa)', '3-Tre var. agonistica (rossa)'],
  'Belvedere 1 (rossa)': ['Arabba (blu)', 'Maria (blu)'],
  'Sass Becé (rossa)': ['Variante Marmotte (rossa)'],
  'Canazei (rossa)': ['3-Tre - Mortic (rossa)'],
  'Sella Brunech (rossa)': ['Roseal (rossa)', 'Variante Sella Brunech (nera)'],
  'Pra Martin (rossa)': ['Thoeni (rossa)', 'Cigolade (blu)', 'Alberto Tomba (nera)'],
  'Ciampedie - Pian Pecei (blu)': ['Alberto Tomba (nera)', 'Collegamento Ciampedie - Thoeni (rossa)'],
};

const tidy = (html) => text(html || '').replace(/\s+/g, ' ').trim();
const first = (re, html) => (re.exec(html) || [])[1];
const status = (word) => (Object.hasOwn(WORDS, word.toLowerCase()) ? WORDS[word.toLowerCase()] : 'unknown');

function requests(responses, ctx) {
  return responses.length ? [] : [
    { url: `${FASSA}/belvedere-col-rodella` }, { url: `${FASSA}/buffaure-ciampac` }, { url: `${FASSA}/catinaccio` },
    { url: `${GARDENA}/impianti-aperti/` }, { url: `${GARDENA}/piste-aperte/` },
  ];
}

/** The status in a piece of fassa.com: its icon and the word next to it have to agree. */
function state(html) {
  const m = /td-state-icon">[\s\S]*?alt="([^"]*)"[\s\S]*?<\/td>\s*<td[^>]*>([\s\S]*?)<\/td>/.exec(html);
  if (!m) return null;
  return status(m[1]) === status(tidy(m[2])) ? status(m[1]) : 'unknown';
}

/** One ski area on fassa.com: each lift, followed by the slopes that hang under it. A slope can hang under several. */
function fassa(body, add) {
  const start = body.indexOf('Pista collegata'), end = body.indexOf('Attesa impianto stimata');
  if (start < 0 || end < start) throw new Error('no table of lifts and slopes on fassa.com');
  const parts = body.slice(start, end).split(/<b>([^<]*)<\/b>\s*- n\.(\d+)/);
  if (parts.length < 10) throw new Error('hardly any lifts on fassa.com');
  for (let i = 1; i < parts.length; i += 3) {
    const label = `${Number(parts[i + 1])} ${tidy(parts[i])}`, cells = parts[i + 2], own = state(cells.split('td-slope-name')[0]);
    if (!own) throw new Error(`no status for the lift ${label}`);
    add({ id: label, name: label, kind: 'lift', status: own });
    for (const row of cells.split(/<tr[^>]*>/).filter((r) => r.includes('td-slope-name'))) {
      const colour = first(/icon-pista-(\w+)\.svg/, row);
      if (!colour) continue; // the snow park
      const name = tidy(first(/td-slope-name">([\s\S]*?)<\/td>/, row)).replace(/\s*\([^()]*m\)$/, ''), now = state(row.slice(row.indexOf('td-slope-name')));
      if (!name || !Object.hasOwn(COLOURS, colour) || !now) throw new Error(`a slope we can't read under ${label}`);
      add({ id: `${name} (${COLOURS[colour]})`, name, kind: 'slope', status: now });
    }
  }
}

/** A list on valgardena.it after its header row: [{ part, html }], the part being the caption above the row. */
function rows(body, header, what) {
  const html = body.replace(/<script[\s\S]*?<\/script>/g, ''), start = html.indexOf(header);
  if (start < 0) throw new Error(`no list of ${what} on valgardena.it`);
  const end = html.indexOf('row row-header', start), out = [];
  let part = '';
  for (const row of html.slice(start, end < 0 ? undefined : end).split(/(?=<div class="row (?:row-caption )?gx-3 cq-align-items-start">)/).slice(1)) {
    if (row.startsWith('<div class="row row-caption')) part = tidy(first(/<div class="col">([\s\S]*?)<\/div>/, row));
    else out.push({ part, html: row });
  }
  return out;
}

function read(responses, ctx) {
  const items = new Map();
  // The same slope under two lifts, or one name twice: only known while they all say the same.
  const add = (item) => {
    const same = items.get(item.id);
    if (!same) items.set(item.id, item);
    else if (same.status !== item.status) same.status = 'unknown';
  };
  for (const r of responses.slice(0, 3)) fassa(r.body, add);

  // Our map has Vernel and the lower part of Gherdecia as one line.
  const [vernel, gherdecia] = ['Vernel (rossa)', 'Gherdecia (rossa)'].map((id) => items.get(id));
  if (vernel && gherdecia) add({ id: 'Vernel + Gherdecia', name: 'Vernel + Gherdecia', kind: 'slope', status: vernel.status === gherdecia.status ? vernel.status : 'unknown' });

  const partly = Object.keys(NEEDED).filter((id) => items.get(id)?.status === 'closed' && NEEDED[id].some((other) => items.get(other)?.status === 'open'));
  for (const id of partly) items.get(id).status = 'unknown';

  const lifts = rows(responses[3].body, '<div class="col type">', 'lifts'), slopes = rows(responses[4].body, '<div class="col name">Pist', 'slopes');
  for (const p of Object.keys(NEXT_LIFTS)) if (!lifts.some((l) => l.part === p)) throw new Error(`no lifts under "${p}" on valgardena.it`);
  for (const p of Object.keys(NEXT_SLOPES)) if (!slopes.some((s) => s.part === p)) throw new Error(`no slopes under "${p}" on valgardena.it`);
  for (const { part, html } of lifts) {
    const number = tidy(first(/number"><b[^>]*>([\s\S]*?)<\/b>/, html)), name = tidy(first(/<div><b>([\s\S]*?)<\/b>/, html));
    if (!NEXT_LIFTS[part]?.includes(number) || /icon-skibus/.test(html) || name === 'Mickey Mouse') continue; // a carpet with a gondola's number
    if (!name) throw new Error(`a lift without a name under "${part}"`);
    add({ id: `${number} ${name}`, name: `${number} ${name}`, kind: 'lift', status: status(tidy(first(/data-bs-title="([^"]*)"/, html))) });
  }
  for (const { part, html } of slopes) {
    const name = tidy(first(/<div class="col name">([\s\S]*?)<\/div>/, html)), id = `${name} (${tidy(first(/difficulty[^>]*>([\s\S]*?)<\/div>/, html))})`;
    if (NEXT_SLOPES[part]?.includes(id)) add({ id, name, kind: 'slope', status: status(tidy(first(/state-label[^>]*>([\s\S]*?)<\/div>/, html))) });
  }
  return { items: [...items.values()] };
}
