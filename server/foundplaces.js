// Restaurants, bars and toilets the maps don't have, added by skiers standing at them (shared MapPlaces.kt). It's on that
// skier's own map at once. Everyone gets it (maps.js) when a second skier adds the same one, or when one of us says yes at
// /admin/found/. Who added it is forgotten then.

import { distanceM } from './conditions.js';
import { normalize, refused } from './moderation.js';
import { isSandbox, worldSql } from './testaccounts.js';

/** What each kind is on the map (OpenStreetMap's tags, as the phones read them). */
const AMENITY = { RESTAURANT: 'restaurant', BAR: 'bar', TOILETS: 'toilets' };
const TOILETS = ['SLOPE_LEVEL', 'STAIRS', 'NO_TOILETS'];
/** Two of a kind this close (m) are the same place, as in MapPlaces.SAME. */
const SAME_M = 40;
const KEEP_DAYS = 365;
/** Our own ids: 15 digits, above the slopes skiers found (foundslopes.js). */
const FIRST_ID = 900_000_000_000_000, LAST_ID = 1_000_000_000_000_000;

export const PLACE_SCHEMA = `
CREATE TABLE IF NOT EXISTS found_places (
  id serial PRIMARY KEY,
  area text NOT NULL,
  user_id text REFERENCES users(id) ON DELETE CASCADE,
  contribution text NOT NULL UNIQUE,
  kind text NOT NULL,
  name text,
  toilets text,
  lat double precision NOT NULL,
  lon double precision NOT NULL,
  at double precision NOT NULL,
  added boolean NOT NULL DEFAULT false
);
CREATE INDEX IF NOT EXISTS found_places_area ON found_places (area);
`;

const food = (kind) => kind !== 'TOILETS';
const called = (name) => normalize(name || '').trim();
/** Whether [a] and [b] ({ kind, name, lat, lon }) are the same place: next to each other, and not two names. */
export const samePlace = (a, b) => food(a.kind) === food(b.kind) && distanceM(a, b) <= SAME_M
  && (!called(a.name) || !called(b.name) || called(a.name) === called(b.name));

/** [elements] of a map (Overpass) with [places] (rows of found_places) on it; not one the map has by itself. */
export function withFoundPlaces(elements, places) {
  const osm = elements.filter((e) => !(e.type === 'node' && e.id >= FIRST_ID && e.id < LAST_ID));
  if (!places.length) return osm.length < elements.length ? osm : elements;
  const nodes = new Map(osm.filter((e) => e.type === 'node').map((e) => [e.id, e]));
  const kindOf = (t) => (t?.amenity === 'toilets' ? 'TOILETS' : t?.tourism === 'alpine_hut' || ['restaurant', 'fast_food', 'cafe', 'bar', 'pub'].includes(t?.amenity) ? 'RESTAURANT' : null);
  const known = osm.filter((e) => kindOf(e.tags)).flatMap((e) => {
    const at = e.type === 'node' ? [e] : (e.nodes || []).map((id) => nodes.get(id)).filter(Boolean);
    const middle = (k) => at.reduce((sum, n) => sum + n[k], 0) / at.length;
    return at.length ? [{ kind: kindOf(e.tags), name: e.tags.name, lat: middle('lat'), lon: middle('lon') }] : [];
  });
  return [...osm, ...places.filter((p) => !known.some((k) => samePlace(p, k))).map((p) => ({ type: 'node', id: FIRST_ID + p.id, lat: p.lat, lon: p.lon,
    tags: { amenity: AMENITY[p.kind], ...(p.name ? { name: p.name } : {}), ...toiletTags(p), pistio: p.toilets === 'SLOPE_LEVEL' ? 'slope_level' : 'yes' } }))];
}
function toiletTags({ kind, toilets }) {
  if (!toilets) return {};
  if (kind === 'TOILETS') return toilets === 'STAIRS' ? { level: '1' } : {};
  return toilets === 'NO_TOILETS' ? { toilets: 'no' } : { toilets: 'yes', ...(toilets === 'STAIRS' ? { 'toilets:level': '1' } : {}) };
}

/** The places we put on [area]'s map. */
export const placesOn = async (q, area) => (await q('SELECT id, kind, name, toilets, lat, lon FROM found_places WHERE area = $1 AND added ORDER BY id', [area])).rows;

export function foundPlaceRoutes({ q, HttpError, str, now, maps, resorts = { name: (id) => id }, notifyAdmin = async () => {} }) {
  const WAITING = `NOT added AND ${worldSql('user_id')} = 'real'`;

  /** Puts [p] on everyone's map, with what [others] who added it said too. */
  async function publish(p, others = []) {
    await q('DELETE FROM found_places WHERE id = ANY($1::int[])', [others.map((o) => o.id)]);
    // Whose it was isn't needed any more.
    await q('UPDATE found_places SET added = true, user_id = NULL, kind = $2, name = $3, toilets = $4, lat = $5, lon = $6 WHERE id = $1', [p.id, p.kind, p.name, p.toilets, p.lat, p.lon]);
    return await maps?.dropFrom(p.area) ?? false;
  }

  /** One from a phone, with a map correction (problems.js): { kind, name?, toilets? } at [lat], [lon]. */
  async function add(me, { contribution, area, lat, lon, at }, place) {
    const kind = Object.hasOwn(AMENITY, place?.kind) ? place.kind : null, name = str(place?.name, 60) || null;
    const toilets = TOILETS.includes(place?.toilets) ? place.toilets : null;
    if (!kind || !area || !contribution || lat === null || lon === null) throw new HttpError(400, 'bad_place');
    if (isSandbox(me)) return;
    const mine = { kind, name, toilets, lat, lon };
    const near = (await q(`SELECT id, area, user_id, kind, name, toilets, lat, lon, added FROM found_places WHERE area = $1 AND (added OR ${WAITING}) ORDER BY id`, [area])).rows.filter((p) => samePlace(p, mine));
    if (near.some((p) => p.added)) return;
    const row = (await q(`INSERT INTO found_places (area, user_id, contribution, kind, name, toilets, lat, lon, at) VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
      ON CONFLICT (contribution) DO NOTHING RETURNING id`, [area, me, contribution, kind, name, toilets, lat, lon, at])).rows[0];
    if (!row) return;
    // A second skier says the same, name included: then nobody has to look at it.
    const other = near.find((p) => p.user_id !== me && called(p.name) === called(name) && !(name && refused(name)));
    if (other) {
      await publish({ ...mine, id: row.id, area, toilets: toilets ?? other.toilets, lat: (lat + other.lat) / 2, lon: (lon + other.lon) / 2 }, near);
      return;
    }
    notifyAdmin(`A place we don't have: ${resorts.name(area)}\n\n${AMENITY[kind]}${name ? `, "${name}"` : ', no name'}\n\nLook at it: https://pistioapp.com/admin/found/`).catch(() => {});
  }

  return {
    add,
    /** They took it back. False when it isn't waiting (any more): then one of us has to look. */
    takeBack: async (me, contribution) => (await q('DELETE FROM found_places WHERE contribution = $1 AND user_id = $2 AND NOT added', [contribution, me])).rowCount > 0,
    /** On the page at /admin/found/ (staff.js), with the slopes. */
    staff: {
      list: async () => {
        const rows = (await q(`SELECT id, area, kind, name, toilets, lat, lon, at, added FROM found_places WHERE added OR ${WAITING} ORDER BY at DESC LIMIT 500`)).rows.map((p) => ({ ...p, resort: resorts.name(p.area) }));
        return { places: rows.filter((p) => !p.added), placesOn: rows.filter((p) => p.added) };
      },
      /** { place, add: true, kind, name, toilets } puts it on the map; { place, add: false } drops it, also one that's on. */
      decide: async (b) => {
        const p = Number.isSafeInteger(b.place) ? (await q('SELECT id, area, kind, name, toilets, lat, lon, added FROM found_places WHERE id = $1', [b.place])).rows[0] : null;
        if (!p) throw new HttpError(404, 'not_found');
        if (b.add === false) {
          await q('DELETE FROM found_places WHERE id = $1', [p.id]);
          return { ok: true, published: p.added ? await maps?.dropFrom(p.area) ?? false : false };
        }
        if (b.add !== true || !Object.hasOwn(AMENITY, b.kind) || (b.toilets && !TOILETS.includes(b.toilets))) throw new HttpError(400, 'bad_decision');
        const mine = { ...p, kind: b.kind, name: str(b.name, 60) || null, toilets: b.toilets || null };
        const same = (await q('SELECT id, kind, name, lat, lon FROM found_places WHERE area = $1 AND id <> $2 AND NOT added', [p.area, p.id])).rows.filter((x) => samePlace(x, mine));
        return { ok: true, published: await publish(mine, same) };
      },
      waiting: async () => (await q(`SELECT count(*)::int AS n FROM found_places WHERE ${WAITING}`)).rows[0].n,
    },
    purge: () => q('DELETE FROM found_places WHERE NOT added AND at < $1', [now() - KEEP_DAYS * 86400]),
  };
}
