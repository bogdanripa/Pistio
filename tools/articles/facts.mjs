// The numbers of an article, from Pistio's own map. The article's tables are made from this file, never typed.
//   node tools/articles/facts.mjs <area id> <slug>             one ski area  -> articles/posts/<slug>.json, and its map pictures
//   node tools/articles/facts.mjs --longest RO,BG <slug>       the longest slopes of whole countries
//   node tools/articles/facts.mjs --find sinaia                ids of the ski areas with that name

import { writeFileSync } from 'node:fs';
import { catalog, drawn, facts, loadMap, longest } from './map.mjs';
import { draw } from './picture.mjs';

const [first, second, third] = process.argv.slice(2);
const today = new Date().toISOString().slice(0, 10);
const plain = (s) => s.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
const save = (slug, data) => {
  if (!/^[a-z0-9-]{3,80}$/.test(slug || '')) throw new Error('a slug like sinaia-ski-area, please');
  writeFileSync(new URL(`../../articles/posts/${slug}.json`, import.meta.url), `${JSON.stringify(data)}\n`);
  console.log(JSON.stringify(data, null, 1));
};

if (first === '--find') {
  for (const a of catalog().filter((x) => plain(x.name).includes(plain(second)))) console.log(a.id, a.country, a.name);
} else if (first === '--longest') {
  const countries = second.split(','), areas = catalog().filter((a) => countries.includes(a.country));
  const found = []; let failed = 0;
  for (let i = 0; i < areas.length; i += 6) {
    await Promise.all(areas.slice(i, i + 6).map(async (a) => {
      try { found.push(...longest(await loadMap(a.id), a, 3).map((s) => ({ ...s, area: a.name, country: a.country }))); } catch { failed++; }
    }));
  }
  if (failed > areas.length / 20) throw new Error(`${failed} of ${areas.length} maps couldn't be read: a list now could miss the longest one`);
  // The same slope can be on the maps of two neighbours.
  const seen = new Set();
  save(third, { kind: 'longest', at: today, areas: areas.length, slopes: found.sort((x, y) => y.km - x.km).filter((s) => !seen.has(`${s.name}${s.km}`) && seen.add(`${s.name}${s.km}`)).slice(0, 15) });
} else {
  const area = catalog().find((a) => a.id === first);
  if (!area) throw new Error(`no ski area ${first}: try --find <name>`);
  const map = await loadMap(area.id);
  save(second, { kind: 'area', at: today, ...facts(map, area) });
  await draw(drawn(map, area), second);
}
