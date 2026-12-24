// "Report a problem" and map corrections from the apps: stored, and emailed to the admin so each one is read.
// The phone keeps a report until this answers, so a repeat of the same id is fine.
import { isSandbox, worldSql } from './testaccounts.js';

export const PROBLEM_SCHEMA = `
CREATE TABLE IF NOT EXISTS problem_reports (
  id text PRIMARY KEY,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  kind text NOT NULL,
  text text NOT NULL,
  area text,
  way_id text,
  poi_id text,
  contribution_id text,
  lat double precision,
  lon double precision,
  client text,
  at double precision NOT NULL,
  created_at double precision NOT NULL
);
ALTER TABLE problem_reports ADD COLUMN IF NOT EXISTS line jsonb;
CREATE INDEX IF NOT EXISTS problem_reports_created ON problem_reports (created_at);
`;

/** Match ProblemKind in ProblemReport.kt. */
export const PROBLEM_KINDS = ['MAP_WRONG', 'DANGER', 'HUT_INFO', 'BAD_REPORT', 'OFFENSIVE', 'APP_BUG', 'OTHER'];
/** Reports go after a year (site/privacy.html says so), or with the account. */
export const PROBLEM_RETENTION_S = 365 * 86400;
export const MAX_PROBLEM_TEXT = 2000;

/** A slope or lift the map misses, as the skier's track drew it: [[lat, lon], ...], or null. */
export function drawnLine(v) {
  if (!Array.isArray(v) || v.length < 2 || v.length > 400) return null;
  const ok = v.every((p) => Array.isArray(p) && p.length === 2 && p.every(Number.isFinite) && Math.abs(p[0]) <= 90 && Math.abs(p[1]) <= 180);
  return ok ? v.map((p) => p.map((n) => Math.round(n * 1e6) / 1e6)) : null;
}

export function problemRoutes({ q, HttpError, readJson, str, now, notifyAdmin, limit, resorts = { name: (id) => id }, places = null, log = console }) {
  const num = (v, max) => (typeof v === 'number' && Math.abs(v) <= max ? v : null);
  const REAL = `${worldSql('user_id')} = 'real'`;
  return {
    /** The page at /admin/problems/ (staff.js). One that's dealt with is deleted, as site/privacy.html promises. */
    staff: {
      list: async () => ({ problems: (await q(`SELECT id, kind, text, area, way_id AS "wayId", poi_id AS "poiId", client, at, line FROM problem_reports
          WHERE ${REAL} ORDER BY created_at DESC LIMIT 500`)).rows.map((p) => ({ ...p, resort: p.area && resorts.name(p.area) })) }),
      decide: async (b) => {
        if (b.done !== true) throw new HttpError(400, 'bad_action');
        if (!(await q('DELETE FROM problem_reports WHERE id = $1', [str(b.id, 64)])).rowCount) throw new HttpError(404, 'not_found');
        return { ok: true };
      },
      waiting: async () => (await q(`SELECT count(*)::int AS n FROM problem_reports WHERE ${REAL}`)).rows[0].n,
    },
    purge: () => q('DELETE FROM problem_reports WHERE created_at < $1', [now() - PROBLEM_RETENTION_S]),
    routes: {
      'POST /api/problems': async (req, me) => {
        const b = await readJson(req, 16384);
        const id = typeof b?.id === 'string' && /^[A-Za-z0-9_-]{8,64}$/.test(b.id) ? b.id : null;
        if (!id || !PROBLEM_KINDS.includes(b.kind)) throw new HttpError(400, 'bad_problem');
        if (!limit(me)) throw new HttpError(429, 'slow_down');
        const t = now();
        const at = typeof b.at === 'number' && b.at > 0 ? Math.min(b.at, t) : t;
        const text = str(b.text, MAX_PROBLEM_TEXT) || '';
        const lat = num(b.lat, 90), lon = num(b.lon, 180);
        const area = str(b.area, 80), way = str(b.wayId, 160), poi = str(b.poiId, 160), client = str(b.client, 40);
        const line = drawnLine(b.line);
        // A restaurant, bar or toilets the map misses goes to its own list (foundplaces.js); taken back, it leaves it.
        const said = str(b.contributionId, 80);
        const own = (event) => { log.log(JSON.stringify({ category: 'problems', event, client, waitedS: Math.round(t - at) })); return { ok: true }; };
        if (places && b.place) { await places.add(me, { contribution: said, area, lat, lon, at }, b.place); return own('place'); }
        if (places && b.takenBack === true && said && await places.takeBack(me, said)) return own('place_taken_back');
        const made = await q(
          `INSERT INTO problem_reports (id, user_id, kind, text, area, way_id, poi_id, contribution_id, lat, lon, client, at, created_at, line)
           VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14) ON CONFLICT (id) DO NOTHING`,
          [id, me, b.kind, text, area, way, poi, said, lat, lon, client, at, t, line && JSON.stringify(line)]);
        log.log(JSON.stringify({ category: 'problems', event: made.rowCount ? 'stored' : 'repeat', kind: b.kind, client, waitedS: Math.round(t - at) }));
        // Where it was stays on the server: the email has the words and what they're about.
        if (made.rowCount && !isSandbox(me)) {
          notifyAdmin([`Problem report: ${b.kind}`, text || '(no text)', '',
            ...[['Area', area], ['Slope or lift', way], ['Place', poi], ['App', client], ['Report', id]].filter(([, v]) => v).map(([k, v]) => `${k}: ${v}`),
            '', 'https://pistioapp.com/admin/problems/',
          ].join('\n')).catch(() => {});
        }
        return { ok: true };
      },
    },
  };
}
