const PAGE = 'https://www.skipass.com/neige/serre-chevalier.html';
const MONTHS = ['janvier', 'février', 'mars', 'avril', 'mai', 'juin', 'juillet', 'août', 'septembre', 'octobre', 'novembre', 'décembre'];
const WORDS = { ouvert: 'open', ouverte: 'open', fermé: 'closed', fermée: 'closed', 'ouverture prévue': 'scheduled' };
/** Lists on the same page that aren't slopes: snowshoe trails, snowparks, cross-country. */
const OTHER = /^(ESPACES RAQUETTES|ESPACES LUDIQUES|SKI NORDIQUE)$/;

function requests(responses, ctx) {
  return responses.length ? [] : [{ url: PAGE }];
}

const tidy = (html) => text(html).replace(/\s+/g, ' ').trim();

/** Minutes Paris is ahead of UTC: 120 from the last Sunday of March to the last Sunday of October (01:00 UTC), else 60. */
function parisOffset(y, m, d, h, min) {
  const change = (month) => { const last = new Date(Date.UTC(y, month + 1, 0)); return Date.UTC(y, month, last.getUTCDate() - last.getUTCDay(), 1); };
  const utc = Date.UTC(y, m, d, h - 1, min);
  return utc >= change(2) && utc < change(9) ? 120 : 60;
}

/** "Dernière mise à jour le 25 décembre 2026 à 08:40" */
function updated(html) {
  const said = /Dernière mise à jour le (\d{1,2})(?:er)? (\S+) (\d{4}) à (\d{1,2}):(\d\d)/.exec(tidy((/class="dateline"[^>]*>([\s\S]*?)<\/div>/.exec(html) || [])[1] || ''));
  const month = said ? MONTHS.indexOf(said[2].toLowerCase()) : -1;
  if (month < 0) throw new Error('no date and time of the last update (dateline)');
  const [y, d, h, min] = [said[3], said[1], said[4], said[5]].map(Number), two = (n) => String(n).padStart(2, '0');
  const day = `${y}-${two(month + 1)}-${two(d)}`;
  return { day, at: `${day}T${two(h)}:${two(min)}:00+0${parisOffset(y, month, d, h, min) / 60}:00` };
}

function read(responses, ctx) {
  const html = responses[0].body, { day, at } = updated(html), items = [];
  const blocks = html.split(/<div class="openings">/).slice(1);
  if (!blocks.length) throw new Error('no lists of slopes and lifts (openings) on the page');
  for (const block of blocks) {
    const title = tidy((/<h3>([\s\S]*?)<\/h3>/.exec(block) || [])[1] || '');
    if (title === 'Liaisons') continue; // "Briançon vers Chantemerle": a way through several slopes and lifts
    if (title !== 'Pistes' && title !== 'Remontées mécaniques') throw new Error(`a list we don't know: ${title}`);
    const kind = title === 'Pistes' ? 'slope' : 'lift';
    for (const [, sector, list] of block.matchAll(/<strong>([^<]*)<\/strong>\s*<ul>([\s\S]*?)<\/ul>/g)) {
      if (OTHER.test(tidy(sector))) continue;
      for (const [, row] of list.matchAll(/<li class="snow-report-slopes">([\s\S]*?)<\/li>/g)) {
        const parts = /^([\s\S]*)<span class="[^"]*">([^<]*)<\/span>([\s\S]*)$/.exec(row.trim());
        if (!parts) throw new Error('a row without a status');
        const name = tidy(parts[1]), word = tidy(parts[2]).toLowerCase();
        let status = Object.hasOwn(WORDS, word) && !tidy(parts[3]) ? WORDS[word] : 'unknown';
        // Outside its hours (9:00-16:15) the resort calls everything "ouverture prévue": then it's about another day.
        if (status === 'scheduled' && (day !== ctx.localDate || ctx.localTime >= '16:15')) status = 'unknown';
        items.push({ id: `${kind}:${name}`, name, kind, status });
      }
    }
  }
  return { updatedAt: at, items };
}
