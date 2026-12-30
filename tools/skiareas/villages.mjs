// The cities, towns and villages next to every ski area, so that "Itter" finds the SkiWelt in the apps and on the website:
// the last column of shared/catalog/skiareas.tsv, nearest first, with | between them.
//
//   node tools/skiareas/villages.mjs shared/catalog/skiareas.tsv > new.tsv
//
// From the places on our own published maps (OpenStreetMap, ODbL), so it runs where maps.pistioapp.com can be reached. An area
// whose map can't be read keeps what it had. Run it again after build.py, which writes the list without them.

import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const MAPS = 'https://maps.pistioapp.com/v1/', NEAR = 3000, KINDS = ['city', 'town', 'village'];
/** The two whose map goes by the apps' own id. */
const OWN = { fd830ae87b: 'madonna-di-campiglio', e057dafbfd: 'poiana-brasov' };
const cos = (lat) => Math.cos((lat * Math.PI) / 180);
const metres = (a, b) => Math.hypot(a.lat - b.lat, (a.lon - b.lon) * cos(a.lat)) * 111320;

/** What people may type for a place: its name, or each of its names where it has several, and the English one for another script. */
export function namesOf(t) {
  const all = (t.name || '').split(/ - | \/ | – |;/).map((n) => n.trim()).filter(Boolean), en = t['name:en'] || t.int_name;
  if (en && !all.includes(en)) all.push(en.trim());
  return all.filter((n) => /[a-z]/i.test(n) && !/[\t|]/.test(n));
}

/** The places up to 3 km from a slope or lift on a map, nearest first. */
export function villages(elements) {
  const nodes = new Map(), at = [];
  for (const e of elements) if (e.type === 'node') nodes.set(e.id, e);
  for (const e of elements) if (e.type === 'way' && (e.tags?.aerialway || e.tags?.['piste:type'] || e.tags?.railway)) {
    for (const p of e.geometry || (e.nodes || []).map((id) => nodes.get(id))) if (p) at.push(p);
  }
  const found = elements.filter((e) => e.type === 'node' && KINDS.includes(e.tags?.place)).map((e) => [e, at.reduce((m, p) => Math.min(m, metres(p, e)), Infinity)]);
  return [...new Set(found.filter(([, m]) => m <= NEAR).sort((a, b) => a[1] - b[1]).flatMap(([e]) => namesOf(e.tags)))];
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const [, ...rows] = readFileSync(process.argv[2], 'utf8').trimEnd().split('\n'), todo = rows.map((_, i) => i);
  let failed = 0;
  await Promise.all(Array.from({ length: 6 }, async () => {
    for (let i; (i = todo.shift()) !== undefined;) {
      const f = rows[i].split('\t');
      try {
        const r = await fetch(`${MAPS}${OWN[f[0]] || `ska-${f[0]}`}.json`, { signal: AbortSignal.timeout(30000) });
        if (!r.ok) throw new Error(r.status);
        f[7] = villages((await r.json()).elements).join('|');
      } catch { failed++; f[7] ??= ''; }
      rows[i] = f.join('\t');
    }
  }));
  console.log(['id\tname\tcountry\tminLat\tminLon\tmaxLat\tmaxLon\tvillages', ...rows].join('\n'));
  console.error(`${rows.length} areas, ${failed} without a map`);
}
