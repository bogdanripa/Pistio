// The town a position is in or next to, for the message about a new account (signups.js). Worked out here, so a position
// never goes to another company for it. The towns (towns.tsv, 3,000 people and more) are from GeoNames (geonames.org,
// CC BY 4.0, credited in site/terms.html), by way of the npm package all-the-cities 3.1.0.

import { existsSync } from 'node:fs';
import { readFile } from 'node:fs/promises';
import { distanceM } from './conditions.js';

const FILE = new URL('./towns.tsv', import.meta.url);
/** Farther than this from a town's edge, no town says where somebody is. */
const FAR_M = 40_000;
/** About how far a town reaches from its middle: 1.1 km with 10,000 people, 15 km with 2 million. */
const reachM = (people) => 350 * Math.sqrt(people / 1000);

/** { name, country } of the town at a position, or null. Read each time: it's asked once per new skier. */
export async function townAt(lat, lon) {
  if (!existsSync(FILE)) return null;
  let best = null, far = FAR_M;
  for (const line of (await readFile(FILE, 'utf8')).split('\n').slice(1)) {
    const [name, country, tLat, tLon, people] = line.split('\t');
    if (!people || Math.abs(+tLat - lat) > 0.6) continue;
    const d = distanceM({ lat, lon }, { lat: +tLat, lon: +tLon }) - reachM(+people);
    if (d < far) { far = d; best = { name, country }; }
  }
  return best;
}
