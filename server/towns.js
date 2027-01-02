// The town a position is in or next to, for the message about a new account (signups.js). Worked out here, so a position
// never goes to another company for it. The towns (towns.tsv, 2,000 people and more) are from GeoNames (geonames.org,
// CC BY 4.0, credited in site/terms.html), by way of the npm package all-the-cities 3.1.0.

import { existsSync } from 'node:fs';
import { readFile } from 'node:fs/promises';
import { distanceM } from './conditions.js';

const FILE = new URL('./towns.tsv', import.meta.url);
/** Farther than this from a town's edge, no town says where somebody is. */
const FAR_M = 40_000;
/** About how far a town reaches from its middle: 1.1 km with 10,000 people, 15 km with 2 million. */
const reachM = (people) => 350 * Math.sqrt(people / 1000);

/** { name, country, far } of the town at a position, or null; far: metres from its edge. Read each time: it's asked once per new skier. */
export async function townAt(lat, lon) {
  if (!existsSync(FILE)) return null;
  let best = null, far = FAR_M;
  for (const line of (await readFile(FILE, 'utf8')).split('\n').slice(1)) {
    const [name, country, tLat, tLon, people] = line.split('\t');
    if (!people || Math.abs(+tLat - lat) > 0.6) continue;
    const d = distanceM({ lat, lon }, { lat: +tLat, lon: +tLon }) - reachM(+people);
    if (d < far) { far = d; best = { name, country, far: Math.max(0, d) }; }
  }
  return best;
}

/** As wide as the towns and the rounding of the position need: a skier said to be next to a town is within this of it. */
const NEXT_TO_M = 6_000;
/** A ticket area over many resorts (Dolomiti Superski, 80 km across) doesn't say where somebody is. */
const UMBRELLA_M = 50_000;
const plain = (s) => s.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();

/**
 * Where somebody is, for a person to read: { area?, town?, country?, near? }, or null. [id]: the ski area the phone says
 * it's at. In Ortisei that can be Seiser Alm or Dolomiti Superski, whose boxes reach it too: the ski area that has the
 * town among its villages is the one people mean (Val Gardena).
 */
export async function whereIs(lat, lon, id, resorts) {
  const found = await townAt(lat, lon), said = resorts.place(id);
  const town = found && (!said || found.far <= NEXT_TO_M) ? found : null;
  let area = said;
  if (said?.box) {
    const has = (a) => town && a.villages?.some((v) => plain(v) === plain(town.name));
    const width = ({ box: [s, w, n, e] }) => distanceM({ lat: s, lon: w }, { lat: n, lon: e });
    const around = resorts.all().filter((a) => a.box && a.name && lat > a.box[0] - 0.05 && lat < a.box[2] + 0.05 && lon > a.box[1] - 0.05 && lon < a.box[3] + 0.05 && width(a) < UMBRELLA_M)
      .sort((a, b) => distanceM({ lat, lon }, a) - distanceM({ lat, lon }, b));
    // Two resorts can share a village: the bigger one is the better known.
    const home = around.filter(has).sort((a, b) => width(b) - width(a))[0];
    area = home || (width(said) < UMBRELLA_M ? said : around[0] || said);
  }
  if (!area && !town) return null;
  return { area: area?.name, town: town?.name, country: town?.country, near: !!town && town.far > NEXT_TO_M };
}
