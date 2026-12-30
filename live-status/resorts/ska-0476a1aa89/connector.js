// The lift company's page draws its lists from data in its own scripts. We read that data: it has the company's numbers, a code for each
// status, and today's hours for every lift and slope.
const PAGE = 'https://www.skipass-2alpes.com/fr/ouvertures';
/** The page's own script: O "Ouvert", P "En attente d'ouverture", F "Fermé". H and HP it leaves out of the list, and would draw as closed. */
const STATUS = { O: 'open', P: 'scheduled', F: 'closed', H: 'closed', HP: 'closed' };
/** Sectors that aren't slopes: snowparks and sledging, walks and ski touring. */
const OTHER = /^(Ludique|Piéton)/;

function requests(responses) {
  return responses.length ? [] : [{ url: PAGE }];
}

/** The page's data comes in pieces, each a string inside a script, cut anywhere. */
function pageData(html) {
  const pieces = [...html.matchAll(/self\.__next_f\.push\(\[1,("(?:[^"\\]|\\.)*")\]\)/g)].map((m) => JSON.parse(m[1]));
  if (!pieces.length) throw new Error('no page data (__next_f)');
  return pieces.join('');
}

/** The JSON object after [key]. */
function objectAfter(data, key) {
  const from = data.indexOf(`${key}{`) + key.length;
  if (from < key.length) throw new Error(`no ${key} in the page data`);
  let depth = 0, quoted = false;
  for (let i = from; i < data.length; i++) {
    const c = data[i];
    if (quoted) { if (c === '\\') i++; else if (c === '"') quoted = false; }
    else if (c === '"') quoted = true;
    else if (c === '{') depth++;
    else if (c === '}' && !--depth) return JSON.parse(data.slice(from, i + 1));
  }
  throw new Error(`${key} has no end`);
}

/** "Dernière mise à jour le 30/12/2026 à 13:05", Paris time: +02:00 from the last Sunday of March to that of October. */
function updated(words) {
  const m = /(\d\d)\/(\d\d)\/(\d{4}) à (\d\d):(\d\d)/.exec(words);
  if (!m) throw new Error('no time of the last update (lastUpdate)');
  const [, d, mo, y, h, min] = m;
  const change = (month) => { const last = new Date(Date.UTC(+y, month + 1, 0)); return Date.UTC(+y, month, last.getUTCDate() - last.getUTCDay(), 1); };
  const utc = Date.UTC(+y, mo - 1, +d, h - 1, +min);
  return { day: `${y}-${mo}-${d}`, at: `${y}-${mo}-${d}T${h}:${min}:00+0${utc >= change(2) && utc < change(9) ? 2 : 1}:00` };
}

const TIME = /^\d\d:\d\d$/;

function read(responses, ctx) {
  const board = objectAfter(pageData(responses[0].body), '"dataAten":');
  if (!Array.isArray(board.sector) || !board.sector.length) throw new Error('no sectors on the board');
  const { day, at } = updated(board.lastUpdate), items = [];

  const add = (row, kind) => {
    const name = String(row.nom || '').trim();
    if (!name || row.type === 'vide' || row.niveau === 'vide') return; // the ice cave is among the lifts, a snowpark among the slopes
    let status = Object.hasOwn(STATUS, row.etat) ? STATUS[row.etat] : 'unknown';
    if (status === 'open' || status === 'scheduled') {
      const known = TIME.test(row.heuredeb) && TIME.test(row.heurefin);
      if (day !== ctx.localDate) status = 'unknown'; // yesterday's word
      else if (known && ctx.localTime >= row.heurefin) status = 'closed'; // the company's own last ride, or last descent, of today
      else if (known && ctx.localTime < row.heuredeb) status = 'scheduled';
    }
    items.push({ id: String(row.prl_id), name, kind, status });
  };
  for (const sector of board.sector) {
    if (OTHER.test(sector.nom)) continue;
    // A sector without lifts or slopes has an empty text there instead of a list.
    for (const row of Array.isArray(sector.REMONTEE) ? sector.REMONTEE : []) add(row, 'lift');
    for (const row of Array.isArray(sector.PISTE) ? sector.PISTE : []) add(row, 'slope');
  }
  return { updatedAt: at, items };
}
