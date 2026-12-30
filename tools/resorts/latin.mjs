// The website is in English: a name in another script is shown in Latin letters, the map's own when it has them, else letter by letter
// (Bulgaria's and Serbia's official ways, and the usual one for Russian and Ukrainian). Names in other scripts stay as they are.

const CYRILLIC = /\p{Script=Cyrillic}/u, LATIN = /\p{Script=Latin}/u, OTHER = /\p{Script=Cyrillic}|\p{Script=Greek}|\p{Script=Han}|\p{Script=Hiragana}|\p{Script=Katakana}|\p{Script=Hangul}|\p{Script=Georgian}|\p{Script=Armenian}|\p{Script=Arabic}|\p{Script=Hebrew}/u;
const table = (s) => Object.fromEntries(s.split(' ').map((p) => p.split('=')));
const ALL = table('а=a б=b в=v г=g д=d е=e ж=zh з=z и=i й=y к=k л=l м=m н=n о=o п=p р=r с=s т=t у=u ф=f х=kh ц=ts ч=ch ш=sh щ=shch ъ= ы=y ь= э=e ю=yu я=ya ё=yo є=ye і=i ї=yi ґ=g ј=j љ=lj њ=nj ћ=ć ђ=đ џ=dž');
const OWN = { BG: table('х=h щ=sht ъ=a ь=y'), RS: table('ж=ž х=h ц=c ч=č ш=š'), ME: table('ж=ž х=h ц=c ч=č ш=š'), MK: table('ж=ž х=h ц=c ч=č ш=š') };

/** "Бъндеришка поляна" in BG -> "Banderishka polyana". */
export function latin(s, country) {
  if (!s || !CYRILLIC.test(s)) return s;
  const letters = { ...ALL, ...OWN[country] };
  return (country === 'BG' ? s.replace(/ия(?!\p{L})/gu, 'иа') : s).replace(/\p{Script=Cyrillic}/gu, (c) => {
    const low = c.toLowerCase(), to = letters[low];
    return to === undefined ? c : low === c ? to : to.charAt(0).toUpperCase() + to.slice(1);
  });
}
const SAME = ['name:en', 'int_name', 'name:sr-Latn', 'name:ja-Latn', 'name:ja_rm', 'name:zh-Latn-pinyin', 'name:ko-Latn'];
/** The tags of a slope or lift, named in Latin letters. */
export function latinTags(t, country) {
  if (![t.name, t['piste:name'], t.ref, t['piste:ref']].some((v) => v && OTHER.test(v))) return t;
  const known = SAME.map((k) => t[k]).find((v) => v && LATIN.test(v) && !OTHER.test(v)), name = (v) => (v && OTHER.test(v) ? known || latin(v, country) : v);
  return { ...t, name: name(t.name), 'piste:name': name(t['piste:name']), ref: latin(t.ref, country), 'piste:ref': latin(t['piste:ref'], country) };
}
