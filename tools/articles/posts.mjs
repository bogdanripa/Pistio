// Reads and checks the articles (articles/posts). Used by build.mjs, and by check.mjs before anything is merged.

import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { catalog } from './map.mjs';

const dir = new URL('../../articles/posts/', import.meta.url);
const photos = new URL('../../articles/photos/', import.meta.url);
/** A photo of articles/photos (made by photo.mjs): its file, what it shows, who took it, the licence. Null when there's none. */
export function photo(name) {
  const file = new URL(`${name}.jpg`, photos), about = new URL(`${name}.json`, photos);
  return /^[a-z0-9-]+$/.test(name || '') && existsSync(file) && existsSync(about) ? { name, file, ...JSON.parse(readFileSync(about, 'utf8')) } : null;
}
/** Lines that are a picture: ![caption](name). */
export const pictures = (p) => [...p.body.matchAll(/^!\[([^\]]*)\]\(([^)]*)\)$/gm)].map(([, caption, name]) => ({ caption, name }));
/** Pictures of the app, for "With Pistio": what each one shows. */
export const SCREENS = {
  map: 'Friends on the piste map of Madonna di Campiglio in Pistio, with the ski day being recorded below',
  skiing: 'A notice in Pistio: two friends are skiing at Madonna di Campiglio',
  chat: 'A ski group’s chat in Pistio, with big one-tap answers',
  meetup: 'Meet up in Pistio: the friends to include and three suggested meeting points',
  route: 'The way to a friend in Pistio: the map with the route, and the steps below it',
  way: 'On the way to a friend in Pistio: the next turn, over the running ski day',
  voice: 'Pistio hears the words “Take me to Folgarida”',
  open: 'Open slopes and running lifts at Madonna di Campiglio in Pistio',
};
const covers = readdirSync(new URL('covers/', import.meta.url)).map((f) => f.replace('.svg', ''));

/** What an article can be, and what it must have. `data`: the file with its numbers; `needs`: tables it must show. */
export const KINDS = {
  area: { group: 'Ski areas', at: 'ski-areas', about: 'Slopes, longest runs, lifts, races and parties, one ski area at a time.', data: 'area', photo: true, links: 3, needs: ['{{facts}}', '{{longest}}'] },
  weekend: { group: 'This weekend', at: 'weekend', about: 'Where the sun is and how cold it gets, before every weekend.', data: 'weekend', photo: true, links: 3, needs: ['{{forecast}}'] },
  news: { group: 'Races and events', at: 'races-events', about: 'World Cup races, festivals and big parties in the snow.', photo: true, links: 2, needs: [] },
  friends: { group: 'Skiing with friends', at: 'with-friends', about: 'Groups, mixed levels, skiers and boarders together. Always better with friends.', needs: [] },
  story: { group: 'Stories', at: 'stories', about: 'Made-up stories about very real ski days.', needs: [] },
  longest: { group: 'Longest runs', at: 'longest-runs', about: 'Measured on our own maps, country by country.', data: 'longest', photo: true, links: 2, needs: ['{{longest}}'] },
  gear: { group: 'Equipment', at: 'equipment', about: 'What’s new in skis, boards, boots and clothes, in plain words.', needs: [] },
  guide: { group: 'Guides', at: 'guides', about: 'Short answers to what skiers ask.', needs: [] },
};
/** Photos we may show, always with who took it and the licence. */
const by = (v) => [`CC BY ${v}`, `https://creativecommons.org/licenses/by/${v}/`], sa = (v) => [`CC BY-SA ${v}`, `https://creativecommons.org/licenses/by-sa/${v}/`];
export const LICENCES = Object.fromEntries([['CC0', 'https://creativecommons.org/publicdomain/zero/1.0/'], ['Public domain', 'https://en.wikipedia.org/wiki/Public_domain'],
  ...['2.0', '2.5', '3.0', '4.0'].flatMap((v) => [by(v), sa(v)])]);

const SECRET = /plj_[\w-]{20}|sk-ant-[\w-]{10}|gh[pousr]_\w{20}|github_pat_\w{20}|eyJ[\w-]{20,}\.eyJ[\w-]{10,}|-----BEGIN [A-Z ]*PRIVATE KEY/;

export function readPosts() {
  return readdirSync(dir).filter((f) => f.endsWith('.md')).map((f) => {
    const slug = f.slice(0, -3), text = readFileSync(new URL(f, dir), 'utf8').replace(/\r/g, '');
    const m = text.match(/^---\n([\s\S]*?)\n---\n([\s\S]*)$/);
    if (!m) throw new Error(`${slug}: the first lines must be --- fields ---`);
    const meta = Object.fromEntries(m[1].split('\n').map((l) => { const i = l.indexOf(':'); return [l.slice(0, i).trim(), l.slice(i + 1).trim()]; }));
    const file = new URL(`${slug}.json`, dir);
    return { slug, ...meta, body: m[2].trim(), text, data: existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')) : null };
  }).sort((a, b) => (a.date < b.date ? 1 : a.date > b.date ? -1 : a.slug < b.slug ? -1 : 1));
}

/** The part under "## [title]", up to the next "## ". */
export const section = (p, title) => p.body.split(/^## /m).find((s) => s.startsWith(`${title}\n`))?.slice(title.length).trim() ?? null;
const words = (s) => s.split(/\s+/).filter((w) => /\p{L}|\d/u.test(w)).length;

/** What's wrong with [p]: a list, empty when all is well. */
export function problems(p, areas = catalog()) {
  const out = [], no = (ok, what) => { if (!ok) out.push(`${p.slug}: ${what}`); };
  const kind = KINDS[p.kind];
  no(/^[a-z0-9]+(-[a-z0-9]+)*$/.test(p.slug) && p.slug.length <= 80, 'the file name must be plain words with dashes');
  no(kind, `kind must be one of ${Object.keys(KINDS).join(', ')}`);
  if (!kind) return out;
  no(!Object.values(KINDS).some((k) => k.at === p.slug), 'that address is a category\'s');
  no(p.type && p.type.length <= 40, 'type: the kind of article in a few words (articles/TYPES.md)');
  no(p.title && p.title.length <= 75, 'a title of up to 75 characters');
  no(p.description && p.description.length >= 70 && p.description.length <= 170, 'a description of 70 to 170 characters');
  no(/^20\d\d-\d\d-\d\d$/.test(p.date) && !Number.isNaN(Date.parse(p.date)) && Date.parse(p.date) <= Date.now() + 86400000, 'a real date, not in the future');
  no(!SECRET.test(p.text) && !SECRET.test(JSON.stringify(p.data)), 'something that looks like a secret');
  no(!/—|–\s/.test(p.text), 'no long dashes');
  no(!/<[a-z!/]/i.test(p.body), 'no HTML');
  const n = words(p.body);
  no(n >= 250 && n <= 1400, `250 to 1400 words (it has ${n})`);
  no(p.text.length < 20000 && JSON.stringify(p.data).length < 400000, 'too big');
  // An assistant quotes the first lines: the answer goes there, before any heading.
  const first = words(p.body.split(/^(## |\{\{)/m)[0]);
  no(first >= 25 && first <= 110, `starts with the answer in 25 to 110 words (it has ${first})`);

  const pistio = section(p, 'With Pistio');
  no(pistio && words(pistio) >= 25 && /\bPistio\b/.test(pistio), 'a "## With Pistio" part of at least 25 words, about this article\'s subject');
  const questions = section(p, 'Questions');
  no(questions && (questions.match(/^### .+\?$/gm) || []).length >= 2, 'a "## Questions" part with at least two "### ...?"');
  const sources = section(p, 'Sources');
  no(sources && (p.kind === 'story' || /\]\(https:\/\//.test(sources)), 'a "## Sources" part with links');
  for (const [, url] of p.body.matchAll(/\]\(([^)\s]*)\)/g)) no(/^https:\/\/[^\s"<>]+$/.test(url) || pictures(p).some((x) => x.name === url) || /^\/articles\/[a-z0-9-]+\/$/.test(url), `a link that isn't https: ${url}`);

  const events = p.body.split(/^## /m).filter((s) => /^[^\n]*(event|part(y|ies)|race)/i.test(s));
  for (const s of events) for (const line of s.split('\n').filter((l) => l.startsWith('- '))) no(line.includes('](https://'), `an event without a link to where its date comes from: ${line.slice(0, 50)}`);

  for (const t of kind.needs) no(p.body.includes(t), `the table ${t}`);
  for (const [, t] of p.body.matchAll(/(\{\{.*?\}\})/g)) no(kind.needs.includes(t), `a table this kind doesn't have: ${t}`);
  if (kind.data) {
    no(p.data?.kind === kind.data, `its numbers, ${p.slug}.json, made with tools/articles`);
    if (p.kind === 'area') no(areas.some((a) => a.id === p.data?.id), 'a ski area from the catalog');
  } else no(covers.includes(p.cover), `cover must be one of ${covers.join(', ')}`);
  // Never only text.
  no(!kind.photo || p.photo, 'photo: a real photo at the top (tools/articles/photo.mjs)');
  no(SCREENS[p.screen], `screen: the picture of the app beside "With Pistio", one of ${Object.keys(SCREENS).join(', ')}`);
  no(!p.photo || p.caption, 'caption: a line under the photo');
  for (const x of [...(p.photo ? [{ name: p.photo, caption: p.caption }] : []), ...pictures(p)]) {
    const f = photo(x.name);
    no(f, `no photo called ${x.name}`);
    no(x.caption, `a caption for ${x.name}`);
    if (!f) continue;
    const jpg = readFileSync(f.file);
    no(jpg[0] === 0xff && jpg[1] === 0xd8 && jpg.length < 600000, `${x.name} must be a JPEG under 600 KB`);
    no(typeof f.alt === 'string' && f.alt.length >= 20 && f.alt.length <= 200, `${x.name}: alt, 20 to 200 characters on what it shows`);
    no(typeof f.by === 'string' && f.by.length <= 80 && LICENCES[f.licence], `${x.name}: who took it, and one of our licences`);
    no(/^https:\/\/commons\.wikimedia\.org\/wiki\/File:[^\s"<>]+$/.test(f.url), `${x.name}: its page on Wikimedia Commons`);
  }
  // We send people on to whoever knows best: the resort, the forecast, the organizer.
  if (kind.links) no((section(p, 'Useful links')?.match(/\]\(https:\/\/(?!pistioapp)/g) || []).length >= kind.links, `a "## Useful links" part with at least ${kind.links} links (the resort's own site, its lifts and slopes today, the weather...)`);
  // Nobody may take an invented skier for a real one, or an app for a rescue.
  if (p.kind === 'story') {
    no(/^(Imagine|Picture this|Let's say)\b/.test(p.body), 'a story starts with "Imagine", "Picture this" or "Let\'s say"');
    no(/\b112\b/.test(p.body), 'a story says to call mountain rescue (112 in Europe) in danger');
  }
  return out;
}
