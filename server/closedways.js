// Slopes and lifts that are closed for good stay off the maps (maps.js), so installed apps lose them without an update.
// The shared importer drops the tagged ones too (OsmImporter.closedForGood), for maps a phone gets elsewhere.

import { worldSql } from './testaccounts.js';

/** Raise it when the rules or the list below change: the files already published are then gone through again. */
export const CLOSED_RULES = 1;

/** Closed for good, but OpenStreetMap doesn't say so (yet). Way id -> what it is, and who says it's closed. */
const CLOSED = new Map([
  // azugaski.ro (the operator, 2019: "not opened in recent years"); info-turism-azuga.ro, read 2026-12-23: "nu functioneaza".
  [1469811660, 'Azuga, Teleschi Sorica Sud'],
  // Bogdan, who skis there, 2026-12-23. The operator's list (sinaiago.ro) still has it.
  [239038569, 'Sinaia, Pârtia Nouă'],
]);

/** Ways skiers reported in the app and we checked: they stay off the maps like the ones above, until taken back. */
export const CLOSED_SCHEMA = `
CREATE TABLE IF NOT EXISTS closed_ways (
  way_id bigint PRIMARY KEY,
  area text NOT NULL,
  note text NOT NULL,
  at double precision NOT NULL
);
`;

/** Whether an Overpass element is a slope or lift that no longer runs. Closed for the day or the season isn't that. */
export function closedForGood({ type, id, tags: t }, checked = new Set()) {
  if (type !== 'way' || !t || !(t.aerialway || t['piste:type'] || t.railway === 'funicular')) return false;
  if (CLOSED.has(id) || checked.has(id) || t['piste:abandoned'] === 'yes') return true;
  if (![t.abandoned, t.disused, t.demolished, t.razed].includes('yes')) return false;
  // On a slope that's also a road or an old railway, the tag is about that.
  return !!t.aerialway || t.railway === 'funicular' || !(t.highway || t.railway);
}

/** The number in the apps' "osm-way-123", or null. */
export const osmId = (wayId) => { const m = /^osm-way-(\d{1,15})$/.exec(wayId || ''); return m ? Number(m[1]) : null; };

/**
 * For us (Bearer the server's admin key), once skiers report a slope or lift as closed for good (community.js):
 * read what's waiting, check it (not what an admin reported: `trusted`), then decide. A decision republishes that ski area's map and can be taken back.
 */
export function closedWayRoutes({ q, HttpError, readJson, str, now, adminKey, maps, admins = [] }) {
  const admin = (req) => {
    if (!adminKey || req.headers.authorization !== `Bearer ${adminKey}`) throw new HttpError(401, 'no_admin_key');
  };
  return {
    /** What skiers reported and nobody decided on yet, newest first, and what was decided. */
    'GET /api/closed-ways': async (req) => {
      admin(req);
      const reported = (await q(`SELECT area, way_id AS "wayId", count(*) FILTER (WHERE vote = 'confirm')::int AS closed,
          count(*) FILTER (WHERE vote = 'dispute')::int AS runs, max(observed) AS at,
          coalesce(bool_or(vote = 'confirm' AND user_id IN (SELECT id FROM users WHERE id = ANY($2) OR email_hash = ANY($2))), false) AS trusted
        FROM way_votes v WHERE kind = 'CLOSED_FOR_GOOD' AND expires > $1 AND ${worldSql('user_id')} = 'real'
          AND NOT EXISTS (SELECT 1 FROM closed_ways c WHERE 'osm-way-' || c.way_id = v.way_id)
        GROUP BY area, way_id HAVING bool_or(vote = 'confirm') ORDER BY at DESC`, [now(), admins])).rows;
      return { reported, decided: (await q('SELECT way_id::text AS id, area, note, at FROM closed_ways ORDER BY at DESC')).rows };
    },

    /** { closed: true, area, note (the source) }: off the map. { closed: false, area }: it runs; back on it, and the reports go. */
    'PUT /api/closed-ways/:id': async (req, _me, params) => {
      admin(req);
      const b = await readJson(req);
      const id = osmId(params.id), area = str(b.area, 80), note = str(b.note, 500);
      if (!id || !area || typeof b.closed !== 'boolean' || (b.closed && !note)) throw new HttpError(400, 'bad_decision');
      if (b.closed) {
        await q(`INSERT INTO closed_ways (way_id, area, note, at) VALUES ($1, $2, $3, $4)
                 ON CONFLICT (way_id) DO UPDATE SET area = EXCLUDED.area, note = EXCLUDED.note, at = EXCLUDED.at`, [id, area, note, now()]);
        return { ok: true, published: await maps?.dropFrom(area) ?? false };
      }
      const back = (await q('DELETE FROM closed_ways WHERE way_id = $1', [id])).rowCount;
      await q(`DELETE FROM way_votes WHERE way_id = $1 AND kind = 'CLOSED_FOR_GOOD'`, [`osm-way-${id}`]);
      // It was never off the map: nothing to publish.
      return { ok: true, published: back ? await maps?.fetchAgain(area) ?? false : false };
    },
  };
}
