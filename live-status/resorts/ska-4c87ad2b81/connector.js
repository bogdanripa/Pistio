// Two of Livigno's three lift companies, each with its own board: Carosello 3000 and Sitas. The third, Mottolino, refuses our server (notes.md).
const WORD = { aperto: 'open', chiuso: 'closed', 'in apertura': 'scheduled' };
const status = (word) => WORD[text(word).trim().toLowerCase()] || 'unknown';

function requests(responses, ctx) {
  return responses.length ? [] : [
    { url: 'https://www.carosello3000.com/it/inverno/my3000-live/impianti-aperti-livigno' },
    { url: 'https://gestione.sitas.ski/api/open/lifts' },
  ];
}

/** The same table is there three times, for wide and narrow screens. "Stato attuale" is now, "stato stagionale" the season. */
function carosello(html) {
  const lifts = new Map();
  for (const row of html.split(/<div class="kwTableRow(?:Grey)?">/).slice(1)) {
    const name = /<span class="kwTitleBold"><i class="icon-(?:cabinovia|seggiovia|skilift)"><\/i>([^<]+)</.exec(row);
    const number = /<div class="kwTableCol\d+">(\d+)<\/div>/.exec(row), word = /class="kwStatoImpiantoText">([^<]*)</.exec(row);
    if (name && number && !lifts.has(number[1])) lifts.set(number[1], { id: `lift-${number[1]}`, name: `${number[1]} ${text(name[1]).trim()}`, kind: 'lift', status: word ? status(word[1]) : 'unknown' });
  }
  return [...lifts.values()];
}

/** [{ id, name: "25 – LIVIGNO CENTRO-TAGLIEDE", state: true }] */
function sitas(json) {
  return JSON.parse(json).map((l) => {
    const name = /^(\d+)\s*\S\s*(.+)$/.exec(l.name);
    if (!name) throw new Error('Sitas: a lift without a number');
    return { id: `lift-${name[1]}`, name: `${name[1]} ${name[2]}`, kind: 'lift', status: l.state === true ? 'open' : l.state === false ? 'closed' : 'unknown' };
  });
}

function read(responses, ctx) {
  const parts = { 'Carosello 3000 lifts': carosello, 'Sitas lifts': sitas };
  return {
    items: Object.entries(parts).flatMap(([what, part], i) => {
      const found = part(responses[i].body);
      if (!found.length) throw new Error(`no ${what} on the page`);
      return found;
    }),
  };
}
