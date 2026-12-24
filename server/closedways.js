// Slopes and lifts that are closed for good stay off the maps (maps.js), so installed apps lose them without an update.
// The shared importer drops the tagged ones too (OsmImporter.closedForGood), for maps a phone gets elsewhere.

import { worldSql } from './testaccounts.js';

/** Raise it when the rules or the list below change: the files already published are then gone through again. */
export const CLOSED_RULES = 1;

/** Closed for good, but OpenStreetMap doesn't say so (yet). Way id -> what it is (with its number, if it has one), and who says it's closed. */
const CLOSED = new Map([
  // azugaski.ro (the operator, 2019: "not opened in recent years"); info-turism-azuga.ro, read 2026-12-23: "nu functioneaza".
  [1469811660, { area: 'ska-752b2fef10', name: 'Teleschi Sorica Sud', kind: 'lift' }],
  // Bogdan, who skis there, 2026-12-23. The operator's list (sinaiago.ro) still has it.
  [239038569, { area: 'ska-249b71bbd0', name: '1 Pârtia Nouă', kind: 'slope' }],
]);

/** Ways skiers reported in the app and we checked: they stay off the maps like the ones above, until taken back. */
export const CLOSED_SCHEMA = `
CREATE TABLE IF NOT EXISTS closed_ways (
  way_id bigint PRIMARY KEY,
  area text NOT NULL,
  note text NOT NULL,
  at double precision NOT NULL
);
ALTER TABLE closed_ways ADD COLUMN IF NOT EXISTS name text;
`;

/** Whether an Overpass element is a slope or lift that no longer runs. Closed for the day or the season isn't that. */
export function closedForGood({ type, id, tags: t }, checked = new Set()) {
  if (type !== 'way' || !t || !(t.aerialway || t['piste:type'] || t.railway === 'funicular')) return false;
  if (CLOSED.has(id) || checked.has(id) || t['piste:abandoned'] === 'yes') return true;
  if (![t.abandoned, t.disused, t.demolished, t.razed].includes('yes')) return false;
  // On a slope that's also a road or an old railway, the tag is about that.
  return !!t.aerialway || t.railway === 'funicular' || !(t.highway || t.railway);
}

/** What's on the lists above in one ski area, by name: [{ name, kind (or null), ways }]. A resort's own board may still have them. */
export async function closedIn(q, area) {
  const ours = [...CLOSED].filter(([, c]) => c.area === area).map(([id, c]) => ({ name: c.name, kind: c.kind, ways: [`osm-way-${id}`] }));
  const checked = (await q('SELECT way_id::text AS id, name FROM closed_ways WHERE area = $1 AND name IS NOT NULL ORDER BY way_id', [area])).rows;
  return [...ours, ...checked.map((r) => ({ name: r.name, kind: null, ways: [`osm-way-${r.id}`] }))];
}

/** The number in the apps' "osm-way-123", or null. */
export const osmId = (wayId) => { const m = /^osm-way-(\d{1,15})$/.exec(wayId || ''); return m ? Number(m[1]) : null; };

/** What to call a slope or lift, from its tags: { name, lift }. */
export function wayName(t = {}) {
  const ref = t['piste:ref'] || t.ref || '';
  const name = t['piste:name'] || t.name || '';
  return { name: [ref && !name.includes(ref) ? ref : '', name].filter(Boolean).join(' ') || null, lift: !!t.aerialway || t.railway === 'funicular' };
}

/**
 * For us (at /admin/closed/, or Bearer the server's admin key), once skiers report a slope or lift as closed for good (community.js):
 * read what's waiting, check it (not what an admin reported: `trusted`), then decide. A decision republishes that ski area's map and can be taken back.
 */
export function closedWayRoutes({ q, HttpError, readJson, str, now, adminKey, maps, admins = [], resorts = { name: (id) => id }, log = console }) {
  const admin = (req) => {
    if (!adminKey || req.headers.authorization !== `Bearer ${adminKey}`) throw new HttpError(401, 'no_admin_key');
  };
  /** What skiers reported and nobody decided on yet, newest first. */
  const reported = async () => (await q(`SELECT area, way_id AS "wayId", count(*) FILTER (WHERE vote = 'confirm')::int AS closed,
      count(*) FILTER (WHERE vote = 'dispute')::int AS runs, max(observed) AS at,
      coalesce(bool_or(vote = 'confirm' AND user_id IN (SELECT id FROM users WHERE id = ANY($2) OR email_hash = ANY($2))), false) AS trusted
    FROM way_votes v WHERE kind = 'CLOSED_FOR_GOOD' AND expires > $1 AND ${worldSql('user_id')} = 'real'
      AND NOT EXISTS (SELECT 1 FROM closed_ways c WHERE 'osm-way-' || c.way_id = v.way_id)
    GROUP BY area, way_id HAVING bool_or(vote = 'confirm') ORDER BY at DESC`, [now(), admins])).rows;
  const decided = async () => (await q('SELECT way_id::text AS id, area, name, note, at FROM closed_ways ORDER BY at DESC')).rows;

  /** One decision about the pieces ([wayIds]) of one slope or lift, so its map is published once. */
  async function decide(wayIds, b) {
    const ids = Array.isArray(wayIds) && wayIds.length && wayIds.length <= 100 ? wayIds.map(osmId) : [null];
    const area = str(b.area, 80), note = str(b.note, 500);
    if (ids.includes(null) || !area || typeof b.closed !== 'boolean' || (b.closed && !note)) throw new HttpError(400, 'bad_decision');
    if (b.closed) {
      const names = await namesOf(area, ids);
      await q(`INSERT INTO closed_ways (way_id, area, note, at, name) SELECT w.id, $2, $3, $4, w.name FROM unnest($1::bigint[], $5::text[]) AS w (id, name)
               ON CONFLICT (way_id) DO UPDATE SET area = EXCLUDED.area, note = EXCLUDED.note, at = EXCLUDED.at, name = COALESCE(EXCLUDED.name, closed_ways.name)`,
      [ids, area, note, now(), ids.map((id) => names.get(id)?.name ?? null)]);
      return { ok: true, published: await maps?.dropFrom(area) ?? false };
    }
    const back = (await q('DELETE FROM closed_ways WHERE way_id = ANY($1)', [ids])).rowCount;
    await q(`DELETE FROM way_votes WHERE way_id = ANY($1) AND kind = 'CLOSED_FOR_GOOD'`, [ids.map((id) => `osm-way-${id}`)]);
    // It was never off the map: nothing to publish.
    return { ok: true, published: back ? await maps?.fetchAgain(area) ?? false : false };
  }

  /** The names on the area's published map, kept: reading one is a download. Without a map there are none. */
  const known = new Map();
  async function namesOf(area, ids) {
    if (known.size > 5000) known.clear();
    if (ids.some((id) => !known.has(id))) {
      const found = await maps?.ways(area).catch((e) => { log.error('closed ways: names', e.message); return null; });
      if (found) for (const id of ids) known.set(id, found.has(id) ? wayName(found.get(id)) : null);
    }
    return known;
  }

  /** The pieces of a slope that carry the same name are one thing to decide. */
  async function grouped(rows, idOf) {
    for (const area of new Set(rows.map((r) => r.area))) await namesOf(area, rows.filter((r) => r.area === area).map(idOf));
    const out = new Map();
    for (const r of rows) {
      const way = idOf(r), name = r.name || known.get(way)?.name || null;
      const { id, wayId, ...rest } = r;
      const key = `${r.area}/${name || way}/${r.note ?? ''}`;
      const g = out.get(key);
      if (!g) out.set(key, { ...rest, name, lift: known.get(way)?.lift ?? null, ids: [`osm-way-${way}`] });
      else { g.ids.push(`osm-way-${way}`); if (r.closed !== undefined) Object.assign(g, { closed: Math.max(g.closed, r.closed), runs: Math.max(g.runs, r.runs), trusted: g.trusted || r.trusted }); }
    }
    return [...out.values()].map((g) => ({ ...g, resort: resorts.name(g.area) }));
  }
  const waiting = async () => grouped((await reported()).filter((r) => osmId(r.wayId)), (r) => osmId(r.wayId));

  return {
    /** The page at /admin/closed/ (staff.js). */
    staff: {
      list: async () => ({ reported: await waiting(), decided: await grouped(await decided(), (r) => Number(r.id)) }),
      decide: async (b) => decide(b.ids, b),
      waiting: async () => (await waiting()).length,
    },
    routes: {
      'GET /api/closed-ways': async (req) => { admin(req); return { reported: await reported(), decided: await decided() }; },

      /** { closed: true, area, note (the source) }: off the map. { closed: false, area }: it runs; back on it, and the reports go. */
      'PUT /api/closed-ways/:id': async (req, _me, params) => { admin(req); return decide([params.id], await readJson(req)); },
    },
  };
}
