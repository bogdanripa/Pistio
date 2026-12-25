const LIFTS = 'https://www.ski.it/it/live/impianti-aperti';
const SLOPES = 'https://www.ski.it/it/live/piste';
// On the board, but neither a slope nor a lift: the sledge track, tours made of several slopes, the zip line.
const OTHER = /^(slittino|percorso|forest zip line)$/i;

function requests(responses, ctx) {
  return responses.length ? [] : [{ url: LIFTS }, { url: SLOPES }];
}

/** The rows of one page: a "tr-data" row per lift or slope, sometimes followed by a "tr-note" row with the same number. */
function rows(html, kind) {
  const data = [], notes = {};
  for (const [, what, id, inner] of html.matchAll(/<tr class="[^"]*\btr-(data|note)\b[^"]*" data-index="(\d+)">(?=\n<td)([\s\S]*?)<\/tr>/g)) {
    if (what === 'note') { notes[id] = `${notes[id] || ''} ${text(inner)}`.trim(); continue; }
    const cells = [...inner.matchAll(/<td[^>]*>([\s\S]*?)<\/td>/g)].map((c) => text(c[1]).trim());
    const state = /<td[^>]*\btd-state\b[^>]*>([\s\S]*?)<\/td>/.exec(inner);
    if (cells.length < 4 || !state) throw new Error(`${kind} ${id}: the row has no state`);
    data.push({ id, type: cells[1], name: /^\d+$/.test(cells[0]) ? `${cells[0]} ${cells[2]}` : cells[2], word: text(state[1]).trim().toLowerCase() });
  }
  if (!data.length) throw new Error(`no ${kind} rows (tr-data) on the page`);
  return data.filter((r) => !OTHER.test(r.type)).map((r) => ({ id: r.id, name: r.name, kind, status: status(r.word, notes[r.id] || '') }));
}

function status(word, note) {
  // "Momentaneamente chiuso - vento in quota", "CHIUSA PER VENTO": stopped for now.
  if (word === 'chiuso') return /momentane|vento/i.test(note) ? 'hold' : 'closed';
  // "aperto solo il tratto finale", "tratto finale chiuso", "aperta solo parte alta": only a part is open, and we can't say it per part.
  if (word === 'aperto') return /\b(solo|tratto|parte)\b/i.test(note) ? 'unknown' : 'open';
  return 'unknown';
}

function read(responses, ctx) {
  return { items: [...rows(responses[0].body, 'lift'), ...rows(responses[1].body, 'slope')] };
}
