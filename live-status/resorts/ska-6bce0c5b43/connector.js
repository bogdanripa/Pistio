const LIFTS = 'https://www.ski.it/it/live/impianti-aperti';
const SLOPES = 'https://www.ski.it/it/live/piste';
// On the board, but neither a slope nor a lift: the zip line, tours made of several slopes, sledge tracks.
const OTHER = /^(slittino|percorso|forest zip line)$/i;

function requests(responses, ctx) {
  return responses.length ? [] : [{ url: LIFTS }, { url: SLOPES }];
}

/** Each page has three lists, one per resort, each in a block with data-locality. R_PI is Pinzolo's. */
function pinzolo(html, kind) {
  const block = html.split(/<div class="container\b/).find((b) => /^[^>]*\bdata-locality="R_PI"/.test(b));
  if (!block) throw new Error(`no list for Pinzolo (data-locality R_PI) on the ${kind} page`);
  return block.split('</table>')[0];
}

/** A "tr-data" row per lift or slope, sometimes followed by a "tr-note" row with the same number. */
function rows(html, kind) {
  const data = [], notes = {};
  for (const [, what, id, inner] of pinzolo(html, kind).matchAll(/<tr class="[^"]*\btr-(data|note)\b[^"]*" data-index="(\d+)">([\s\S]*?)<\/tr>/g)) {
    if (what === 'note') { notes[id] = `${notes[id] || ''} ${text(inner)}`.trim(); continue; }
    const cells = [...inner.matchAll(/<td[^>]*>([\s\S]*?)<\/td>/g)].map((c) => text(c[1]).trim());
    const state = /<td[^>]*\btd-state\b[^>]*>([\s\S]*?)<\/td>/.exec(inner);
    if (cells.length < 4 || !state) throw new Error(`${kind} ${id}: the row has no state`);
    data.push({ id, type: cells[1], name: /^\d+$/.test(cells[0]) ? `${cells[0]} ${cells[2]}` : cells[2], word: text(state[1]).trim().toLowerCase() });
  }
  if (!data.length) throw new Error(`no ${kind} rows (tr-data) in Pinzolo's list`);
  return data.filter((r) => !OTHER.test(r.type)).map((r) => ({ id: r.id, name: r.name, kind, status: status(r.word, notes[r.id] || '') }));
}

function status(word, note) {
  // "Momentaneamente chiuso - vento in quota", "CHIUSA PER VENTO": stopped for now.
  if (word === 'chiuso') return /momentane|vento/i.test(note) ? 'hold' : 'closed';
  // Only a part is open ("tratto finale chiuso", "PARTE BASSA CHIUSA"), and we can't say which of ours.
  if (word === 'aperto') return /\b(solo|tratto|parte)\b/i.test(note) ? 'unknown' : 'open';
  return 'unknown';
}

function read(responses, ctx) {
  return { items: [...rows(responses[0].body, 'lift'), ...rows(responses[1].body, 'slope')] };
}
