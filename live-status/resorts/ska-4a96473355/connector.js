const STATUS = { DESCHISA: 'open', INCHISA: 'closed' };

/** The slope page's own JSON version: 7 KB instead of 143, which the site often sends too slowly. */
const PAGE = 'https://www.teleferic.ro/wp-json/wp/v2/pages/5211?_fields=modified_gmt,link,content';

function requests(responses, ctx) {
  return responses.length ? [] : [{ url: PAGE }];
}

/** The table is drawn by a script, from JSON the page holds in a hidden field (table_1_data). */
function read(responses, ctx) {
  const page = JSON.parse(responses[0].body), body = page.content && page.content.rendered;
  if (typeof body !== 'string') throw new Error('the slope page has no content');
  const plain = (s) => s.replace(/&#0?39;|&apos;/g, "'").replace(/&quot;/g, '"').replace(/&amp;/g, '&');
  let rows = null;
  for (const [, json] of body.matchAll(/id="table_\d+_data"\s+value='([^']*)'/g)) {
    const list = JSON.parse(plain(json));
    if (Array.isArray(list) && list.some((r) => r && r.LOCATIE && 'FUNCTIUNE' in r)) { rows = list; break; }
  }
  if (!rows) throw new Error('no slope table (table_…_data with LOCATIE and FUNCTIUNE) on the page');
  const word = (s) => String(s ?? '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').trim().toUpperCase();
  // The operator also runs Bușteni, which could join this table.
  const here = rows.filter((r) => word(r.ORAS) === 'PREDEAL' && word(r.LOCATIE));
  if (!here.length) throw new Error('no slopes for PREDEAL in the table');
  return {
    items: here.map((r) => {
      const no = word(r['NO.']), said = STATUS[word(r.FUNCTIUNE)] || 'unknown';
      if (!no) throw new Error(`${r.LOCATIE}: no number`);
      // Open in part doesn't say which part.
      return { id: no, name: String(r.LOCATIE).trim(), kind: 'slope', status: said === 'open' && /PARTIAL/.test(word(r['STARE PARTIE'])) ? 'unknown' : said };
    }),
  };
}
