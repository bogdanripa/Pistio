// Les Portes du Soleil, both sides of the border. 10 requests, all the server allows:
//   most French resorts and Torgon              the alliance's page for each resort
//   Les Gets, and the Charniaz Express          Skipass.com: the alliance's pages leave them out, and lesgets.com forbids automated reading
//   Champéry, Les Crosets, Champoussin, Morgins the Région Dents du Midi's page (the alliance's copy of it lags behind)
const ALLIANCE = 'https://www.portesdusoleil.com/en-hiver/pistes-et-remontees-mecaniques/';
const FRENCH = {
  avoriaz: `${ALLIANCE}avoriaz1800/`,
  morzine: `${ALLIANCE}morzine/`,
  chatel: `${ALLIANCE}chatel/`,
  'la-chapelle': `${ALLIANCE}la-chapelle-dabondance/`,
  torgon: `${ALLIANCE}torgon/`,
  abondance: `${ALLIANCE}abondance/`,
  'st-jean-daulps': `${ALLIANCE}saint-jean-daulps/`,
};
const SKIPASS = { 'les-gets': 'https://www.skipass.com/neige/les-gets.html', morzine: 'https://www.skipass.com/neige/morzine.html' };
const SWISS = 'https://www.regiondentsdumidi.ch/en/lifts-26805/';
/** Ouverte, Fermée, En préparation (expected to open). */
const STATUS = { open: 'open', closed: 'closed', prepare: 'scheduled' };
const SKIPASS_WORDS = { ouvert: 'open', ouverte: 'open', ferme: 'closed', fermee: 'closed', 'ouverture prevue': 'scheduled' };
const MONTHS = ['janvier', 'fevrier', 'mars', 'avril', 'mai', 'juin', 'juillet', 'aout', 'septembre', 'octobre', 'novembre', 'decembre'];
/** On Skipass.com, what isn't a ski slope: whole lists, and walks and snowshoe trails in the others. */
const OTHER_LIST = /ski de fond|randonnee|luge|vtt/;
const OTHER_ROW = /^(ski de fond |tour du |les gets village via |belvedere des nauchets|sous le ranfoilly|le pleney$|mont-caly$|l'envers du mont-chery|les cornuts via )|raquettes$/;
/** A Skipass.com page that wasn't updated for this long says nothing about now. */
const OLD_MS = 12 * 3600e3;
const SWISS_WORDS = { open: 'open', closed: 'closed', 'out of service': 'closed' };
/** A slope listed in parts ("Le linga superieure", "Hermine partie basse") is one line on our map. */
const PART = / (partie )?(superieure|inferieure|intermediaire|haute|basse)$/;
/** From here on "en préparation" is about tomorrow. */
const DAY_ENDS = '16:00';

function requests(responses) {
  return responses.length ? [] : [...Object.values(FRENCH), ...Object.values(SKIPASS), SWISS].map((url) => ({ url }));
}

/** Entities that text() leaves: "PR&Eacute;" and the apostrophe. */
const MARKS = { acute: '\u0301', grave: '\u0300', circ: '\u0302', uml: '\u0308', cedil: '\u0327' };
const tidy = (html) => text(html.replace(/&([a-z])(acute|grave|circ|uml|cedil);/gi, (_, c, m) => (c + MARKS[m]).normalize('NFC'))).replace(/&#0?39;|&#8217;/g, "'").replace(/\s+/g, ' ').trim();
/** Their capitals with accents stay capitals ("Tapis super-chÂtel"): ids go without either. */
const plain = (s) => s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase();

/** One resort's page: cards per sector, in each a list of slopes, of lifts, of links between resorts and of activities. */
function french(html, resort, ctx) {
  const items = [];
  for (const card of html.split(/<span class="sector-name">/).slice(1)) {
    const sector = plain(tidy(card.slice(0, card.indexOf('</span>'))));
    for (const block of card.split(/<div class="sector-sub-header">/).slice(1)) {
      const title = tidy((/<span class="title">([\s\S]*?)<\/span>/.exec(block) || [])[1] || '');
      const kind = { Pistes: 'slope', 'Remontées mécaniques': 'lift' }[title];
      if (!kind) continue;
      for (const row of block.split(/<li class="item"/).slice(1)) {
        // A ski slope has its colour and the skier's icon. Walks, touring routes, cross-country, snowparks and ticket offices don't have both.
        if (kind === 'slope' && !/station-ski-alpin[\s\S]*Piste (verte|bleue|rouge|noire)<\/span>/.test(row)) continue;
        const name = tidy((/<span class="title">([\s\S]*?)<\/span>/.exec(row) || [])[1] || '');
        const word = (/<span class="status ([\w-]*)/.exec(row) || [])[1];
        if (!name || word === undefined) throw new Error(`${resort}: a row without a name or a status`);
        const [from, to] = [...row.matchAll(/<span class="heuredeb">(\d\d:\d\d)<\/span>/g)].map((m) => m[1]);
        let status = Object.hasOwn(STATUS, word) ? STATUS[word] : 'unknown';
        if (status === 'scheduled' && ctx.localTime >= DAY_ENDS) status = 'unknown';
        // Some lifts keep their "open" after the last ride: outside the day's hours it says nothing about skiing.
        if (status === 'open' && kind === 'lift' && from && to && (ctx.localTime < from || ctx.localTime > to)) status = 'unknown';
        items.push({ id: `${resort}:${kind}:${sector}:${plain(name)}`, name, kind, status });
      }
    }
  }
  for (const kind of ['lift', 'slope']) if (!items.some((i) => i.kind === kind)) throw new Error(`${resort}: no ${kind}s on the page`);
  return joined(items, resort);
}

/** The parts of a slope as one: their status when they agree, else unknown. */
function joined(items, resort) {
  const whole = (i) => plain(i.name).replace(PART, ''), count = {};
  for (const i of items) if (i.kind === 'slope' && PART.test(plain(i.name))) count[whole(i)] = (count[whole(i)] || 0) + 1;
  return once(items.map((i) => (i.kind === 'slope' && count[whole(i)] > 1 ? { ...i, id: `${resort}:slope:${whole(i)}`, name: whole(i) } : i)));
}

/** When (ms) the page was updated: "Dernière mise à jour le 2 janvier 2027 à 17:50", which is Paris time. */
function skipassTime(html, resort) {
  const line = plain(tidy((/class="dateline"[^>]*>([\s\S]*?)<\/div>/.exec(html) || [])[1] || ''));
  const said = /derniere mise a jour le (\d{1,2})(?:er)? (\S+) (\d{4}) a (\d{1,2}):(\d\d)/.exec(line), month = said ? MONTHS.indexOf(said[2]) : -1;
  if (month < 0) throw new Error(`Skipass.com, ${resort}: no date and time of the last update (dateline)`);
  const [y, d, h, min] = [said[3], said[1], said[4], said[5]].map(Number), winter = Date.UTC(y, month, d, h - 1, min);
  // Summer time: from the last Sunday of March to the last one of October, 01:00 UTC.
  const change = (m) => { const last = new Date(Date.UTC(y, m + 1, 0)); return Date.UTC(y, m, last.getUTCDate() - last.getUTCDay(), 1); };
  return winter >= change(2) && winter < change(9) ? winter - 3600e3 : winter;
}

/** One resort's page on Skipass.com: lists per sector, the open ones first. */
function skipass(html, resort, ctx) {
  const items = [], old = Date.parse(ctx.now) - skipassTime(html, resort) > OLD_MS;
  for (const block of html.split(/<div class="openings">/).slice(1)) {
    const kind = { Pistes: 'slope', 'Remontées mécaniques': 'lift' }[tidy((/<h3>([\s\S]*?)<\/h3>/.exec(block) || [])[1] || '')];
    if (!kind) continue;
    for (const [, heading, list] of block.matchAll(/<strong>([^<]*)<\/strong>\s*<ul>([\s\S]*?)<\/ul>/g)) {
      const sector = plain(tidy(heading));
      if (kind === 'slope' && OTHER_LIST.test(sector)) continue;
      for (const [, row] of list.matchAll(/<li class="snow-report-slopes">([\s\S]*?)<\/li>/g)) {
        const parts = /^([\s\S]*)<span class="[^"]*">([^<]*)<\/span>([\s\S]*)$/.exec(row.trim());
        if (!parts) throw new Error(`Skipass.com, ${resort}: a row without a status`);
        const name = tidy(parts[1]), word = plain(tidy(parts[2]));
        if (kind === 'slope' && OTHER_ROW.test(plain(name))) continue;
        // Anything written after the status is a remark we can't judge.
        let status = !old && Object.hasOwn(SKIPASS_WORDS, word) && !tidy(parts[3]) ? SKIPASS_WORDS[word] : 'unknown';
        if (status === 'scheduled' && ctx.localTime >= DAY_ENDS) status = 'unknown';
        items.push({ id: `${resort}:${kind}:${sector}:${plain(name)}`, name, kind, status });
      }
    }
  }
  for (const kind of ['lift', 'slope']) if (!items.some((i) => i.kind === kind)) throw new Error(`Skipass.com, ${resort}: no ${kind}s on the page`);
  return once(items);
}

/** The Swiss page: a tab each for lifts, slopes and more. Every row has its type: "Chairlift - 4 persons", "Slope - red". */
function swiss(html) {
  const items = [];
  for (const row of html.split(/<div class="row (?=[A-Z])/).slice(1)) {
    const type = tidy(row.slice(0, row.indexOf('"')));
    const colour = (/^Slope - (\w+)$/.exec(type) || [])[1];
    const lift = /^(Ski lift|Chairlift|Magic carpet|Aerial cableway|Cable car|Pony lift|Gondola)/.test(type);
    if (!colour && !lift) continue;
    const name = tidy((/<span class="text">([\s\S]*?)<\/span>/.exec(row) || [])[1] || '');
    const word = tidy((/<span class="state [^"]*">([\s\S]*?)<\/span>/.exec(row) || [])[1] || '').toLowerCase();
    if (!name || !word) throw new Error('Dents du Midi: a row without a name or a status');
    // One name can be a blue, a red and a black slope, or a slope and a lift.
    items.push({ id: colour ? `suisse:slope:${colour}:${plain(name)}` : `suisse:lift:${plain(name)}`, name: colour ? `${name} (${colour})` : name, kind: colour ? 'slope' : 'lift', status: Object.hasOwn(SWISS_WORDS, word) ? SWISS_WORDS[word] : 'unknown' });
  }
  for (const kind of ['lift', 'slope']) if (!items.some((i) => i.kind === kind)) throw new Error(`Dents du Midi: no ${kind}s on the page`);
  return once(items);
}

/** What's there twice under one id: one status if they agree, else unknown. */
function once(items) {
  const all = new Map();
  for (const i of items) {
    const had = all.get(i.id);
    if (!had) all.set(i.id, { ...i }); else if (had.status !== i.status) had.status = 'unknown';
  }
  return [...all.values()];
}

function read(responses, ctx) {
  const body = (url) => { const r = responses.find((x) => x.url === url); if (!r) throw new Error(`no answer from ${url}`); return r.body; };
  const own = Object.entries(FRENCH).flatMap(([resort, url]) => french(body(url), resort, ctx));
  const charniaz = skipass(body(SKIPASS.morzine), 'morzine', ctx).filter((i) => i.kind === 'lift' && /charniaz/.test(i.id));
  if (!charniaz.length) throw new Error('Skipass.com, morzine: no Charniaz lift on the page');
  return { items: once([...own, ...charniaz, ...skipass(body(SKIPASS['les-gets']), 'les-gets', ctx), ...swiss(body(SWISS))]) };
}
