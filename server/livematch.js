// Which of a resort's slopes and lifts is which of ours, going by their names (live.js, live-status/match.mjs).
//
// A resort's board and our map (OpenStreetMap) rarely write a name the same way: "Pista nr. 3 Vânturiș" and "Vanturis",
// "Sesselbahn Hochalm II" and "Hochalm 2". Only a name that says the same and fits one of ours alone is a sure match. Anything
// less is for a careful look: a wrong match closes the wrong slope for people, a missing one only shows less.

/** Words that say what a thing is, not which one, in the languages of the places people ski. */
const GENERIC = new Set(`the la le les el il lo los las gli der die das den dem de del della dello dei di da do du des of and und et si e y a al am an im in zu zur zum cu
  nr no num numero numar nummer nummero ski snow sci schi lift lifts lifte slope slopes run runs trail trails track piste pistes pista piste pistas partie partia partii partiile traseu
  abfahrt abfahrten hang strecke proga proge staza staze stok trasa zjazdowka sjezdovka zjazdovka bana loype nedfart rinne lyzarska
  easy medium difficult usoara usor mediu medie dificila grea blue red black green blau rot schwarz albastra rosie neagra blu rossa nera bleue rouge noire verte verde azul roja negra`.split(/\s+/));
/** Words that say how a lift works. They count against a match when they disagree: a gondola and a chairlift often share a name. */
const TYPES = {
  gondola: 'gondola gondel gondelbahn telegondola telecabine telecabina cabinovia kabinenbahn gondolowa gondolova umlaufbahn eub',
  cable_car: 'cableway tram tramway funivia telepherique teleferic teleferico luftseilbahn pendelbahn telecabina telecabine',
  chair: 'chair chairlift chairlifts telescaun telescaunul telesiege seggiovia sessellift sesselbahn sedezniva sedacka sedackova stoleheis stolheis telesilla krzeselkowa krzeselkowy zicara sixpack quad',
  drag: 'teleski teleschi skilift schlepplift schlepper sciovia drag draglift tbar platter button babylift baby bugel tellerlift vlek vlek vlecnica skitrekk orczykowy talerzykowy carpet magic banda transportoare tapis roulant zauberteppich teppichlift forderband',
  funicular: 'funicular funicolare funiculaire funicularul standseilbahn',
};
const OF_WORD = new Map();
for (const [type, words] of Object.entries(TYPES)) for (const w of words.split(' ')) OF_WORD.set(w, new Set([...(OF_WORD.get(w) || []), type]));
for (const w of ['seilbahn', 'bahn', 'cable', 'car', 'lanovka', 'lanova', 'draha', 'kolej', 'telesquí']) OF_WORD.set(w, new Set(Object.keys(TYPES)));
/** Our map's lift types in those terms. */
const OURS = { gondola: ['gondola'], cable_car: ['cable_car'], mixed_lift: ['gondola', 'chair'], chair_lift: ['chair'], funicular: ['funicular'],
  drag_lift: ['drag'], 't-bar': ['drag'], 'j-bar': ['drag'], platter: ['drag'], rope_tow: ['drag'], magic_carpet: ['drag'] };
const ROMAN = { i: '1', ii: '2', iii: '3', iv: '4', v: '5', vi: '6' };

/** A name taken apart: { words, numbers, types, whole }. */
export function nameParts(name) {
  const plain = String(name || '').toLowerCase().replace(/ß/g, 'ss').replace(/[øœ]/g, 'o').replace(/æ/g, 'ae').replace(/ł/g, 'l').replace(/đ/g, 'd')
    .normalize('NFD').replace(/\p{M}/gu, '').replace(/\bt-bar\b/g, 'tbar').replace(/['’`]/g, ' ').replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
  const all = plain ? plain.split(' ') : [], words = [], numbers = []; let types = null;
  all.forEach((w, i) => {
    if (OF_WORD.has(w)) types = types ? new Set([...types].filter((x) => OF_WORD.get(w).has(x))) : OF_WORD.get(w);
    else if (/^\d+[a-z]?$/.test(w)) numbers.push(w.replace(/^0+(?=\d)/, ''));
    // "Hochalm II": a roman number only at the end of a name, "i" is a word in too many languages.
    else if (i > 0 && i === all.length - 1 && ROMAN[w]) numbers.push(ROMAN[w]);
    else if (!GENERIC.has(w)) words.push(w);
  });
  return { words: [...new Set(words)].sort(), numbers: [...new Set(numbers)].sort(), types: types?.size ? types : null, whole: all.join('') };
}

/** At most one letter apart, for words long enough that this is a spelling and not another word. */
function near(a, b) {
  if (a === b) return true;
  if (Math.min(a.length, b.length) < 5 || Math.abs(a.length - b.length) > 1) return false;
  let i = 0; while (i < a.length && a[i] === b[i]) i++;
  const [x, y] = [a.slice(i), b.slice(i)];
  return x.slice(1) === y.slice(1) || x === y.slice(1) || x.slice(1) === y;
}

/** How alike two names are: 'same', 'close' (worth a look) or null. */
export function alike(a, b) {
  const p = nameParts(a), q = nameParts(b);
  const same = p.words.join(' ') === q.words.join(' ') || (p.words.length > 0 && p.words.join('') === q.words.join('')), numbers = p.numbers.join() === q.numbers.join();
  if (p.words.length && q.words.length && ((same && numbers) || p.whole === q.whole)) return 'same';
  // Only a number, or only what kind of thing it is: never enough by itself.
  if (!p.words.length || !q.words.length) return numbers && p.numbers.length ? 'close' : null;
  if (same) return 'close';
  const [few, many] = p.words.length <= q.words.length ? [p.words, q.words] : [q.words, p.words];
  return few.every((w) => many.some((m) => near(w, m))) ? 'close' : null;
}

/** Our names start with the number on the map ("18 Lăptici 1"), and many boards leave theirs out: then the rest has to say the same. */
export function likeOurs(name, our) {
  const how = alike(name, our), bare = our.replace(/^\d+[a-z]?\s+(?=\S)/i, '');
  return how !== 'same' && bare !== our && alike(name, bare) === 'same' ? 'same' : how;
}

/** Whether [item] of a board is one of [closed], the slopes and lifts we know are closed for good (closedways.js closedIn). */
export const knownClosed = (item, closed) => closed.some((c) => {
  if (c.kind && c.kind !== item.kind) return false;
  const a = nameParts(item.name), b = nameParts(c.name);
  return alike(item.name, c.name) === 'same' || (a.words.length > 0 && a.words.join(' ') === b.words.join(' ') && (!a.numbers.length || !b.numbers.length));
});

const typeFits = (name, our) => { const t = nameParts(name).types; return !t || !OURS[our.type] || OURS[our.type].some((x) => t.has(x)); };

/**
 * [items] of a board ({ id, name, kind }) against [ours] ({ kind, name, type, difficulty, ways }): for each item { item, sure, candidates }.
 * [sure] is the one of ours it certainly is, or null; [candidates] are the ones worth looking at.
 */
export function proposeMatches(items, ours) {
  const found = items.map((item) => ({ item, candidates: ours.filter((o) => o.name && o.kind === item.kind).map((o) => ({ ...o, how: likeOurs(item.name, o.name), fits: item.kind !== 'lift' || typeFits(item.name, o) }))
    .filter((o) => o.how).sort((a, b) => (b.how === 'same') - (a.how === 'same') || b.fits - a.fits) }));
  const exact = (f) => f.candidates.filter((c) => c.how === 'same' && c.fits);
  return found.map((f) => {
    const one = exact(f);
    // Two on the board that could both be this one of ours: neither is sure.
    const alone = one.length === 1 && found.every((g) => g === f || !exact(g).some((c) => c.ways[0] === one[0].ways[0]));
    return { ...f, sure: alone ? one[0] : null };
  });
}

/**
 * What's wrong with a connector's matches ({ item id: [way ids] }): { errors, doubts }, lists of { id, name, why, ways }. Errors can't be right
 * (another kind of thing, one of ours matched twice); doubts are names that don't look alike and ways that are no longer on our map.
 */
export function auditMatches(items, matches, ours) {
  const of = new Map(ours.flatMap((o) => o.ways.map((w) => [w, o]))), taken = new Map(), errors = [], doubts = [];
  for (const i of items) {
    for (const w of matches[i.id] || []) taken.set(w, [...(taken.get(w) || []), i]);
  }
  for (const i of items) {
    const ways = matches[i.id] || [], add = (list, why, some) => { if (some.length) list.push({ id: i.id, name: i.name, why, ways: some }); };
    add(errors, `not a ${i.kind} on our map`, ways.filter((w) => of.has(w) && of.get(w).kind !== i.kind));
    add(errors, 'matched to more than one on the board', ways.filter((w) => taken.get(w).length > 1));
    add(doubts, 'not on our map', ways.filter((w) => !of.has(w)));
    const right = ways.filter((w) => of.get(w)?.kind === i.kind);
    add(doubts, 'has no name on our map', right.filter((w) => !of.get(w).name));
    const named = right.filter((w) => of.get(w).name);
    for (const name of new Set(named.map((w) => of.get(w).name))) {
      const some = named.filter((w) => of.get(w).name === name);
      if (likeOurs(i.name, name) !== 'same') add(doubts, `we call it "${name}"`, some);
      else if (i.kind === 'lift' && !typeFits(i.name, of.get(some[0]))) add(doubts, `ours is a ${of.get(some[0]).type}`, some);
    }
  }
  return { errors, doubts };
}
