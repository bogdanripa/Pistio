// The published maps the resort pages are made from (server/maps.js), each fetched once per run. The last good one
// stays in build/maps (deploy.yml keeps it), so a page doesn't vanish because its map couldn't be fetched once. RESORT_MAPS: a folder with
// <area id>.json files to use instead, for a machine that can't reach them.

import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { loadMap } from '../articles/map.mjs';

const kept = new Map(), last = new URL('../../build/maps/', import.meta.url);
/** A map younger than this isn't fetched again for a page without live status. */
const WEEK = 7 * 86400e3;
async function get(id, calm) {
  const own = process.env.RESORT_MAPS && `${process.env.RESORT_MAPS}/${id}.json`;
  if (own) { if (!existsSync(own)) throw new Error(`no ${own}`); return JSON.parse(readFileSync(own, 'utf8')).elements; }
  const had = new URL(`${id}.json`, last);
  if (calm && existsSync(had) && Date.now() - statSync(had).mtimeMs < WEEK) return JSON.parse(readFileSync(had, 'utf8'));
  for (let n = 0; ; n++) {
    try { const elements = await loadMap(id); mkdirSync(last, { recursive: true }); writeFileSync(new URL(`${id}.json`, last), JSON.stringify(elements)); return elements; } catch (e) {
      const before = new URL(`${id}.json`, last);
      if (n === 3 && existsSync(before)) { console.log(`::warning::${id}: ${e.message}, using the last map we got`); return JSON.parse(readFileSync(before, 'utf8')); }
      if (n === 3) throw e;
      await new Promise((f) => setTimeout(f, 2000 * (n + 1)));
    }
  }
}
export const mapOf = (id, calm = false) => { if (!kept.has(id)) kept.set(id, get(id, calm)); return kept.get(id); };
