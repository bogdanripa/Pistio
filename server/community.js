import { areaIds } from './areaids.js';
import { isSandbox, worldOf, worldSql } from './testaccounts.js';
import { createRateLimiter } from './testflight.js';
import { HERE_S } from './conditions.js';
import { osmId } from './closedways.js';

// Match ContributionKind.isShared in Community.kt. Measured waits use the queues API.
const minutes = { CLOSURE: 180, LONG_QUEUE: 45, CROWDING: 45, ICY: 240,
  HAZARD: 240, ACCIDENT: 60, FOG: 120, GREAT_SNOW: 240,
  // Not a live report: what someone who knows the place says, from anywhere. It stands for a year, and we check each one.
  CLOSED_FOR_GOOD: 365 * 1440 };
const GOOD = 'CLOSED_FOR_GOOD';
/**
 * Everything is open until skiers say otherwise. This many more must say it's closed (today, or for good) than say it runs, before
 * everyone's map and routes leave it out. For good, an admin's word is enough. One ride opens a lift again ([openRidden]).
 */
const CLOSED_REQUIRED = 3;

export const COMMUNITY_SCHEMA = `
CREATE TABLE IF NOT EXISTS way_votes (
  area text NOT NULL, way_id text NOT NULL, kind text NOT NULL,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  vote text NOT NULL CHECK (vote IN ('confirm','dispute','withdraw')),
  observed double precision NOT NULL, expires double precision NOT NULL,
  PRIMARY KEY (area, way_id, kind, user_id)
);
CREATE INDEX IF NOT EXISTS way_votes_expiry ON way_votes (expires);
CREATE INDEX IF NOT EXISTS locations_area_activity ON locations (area, updated_at);
`;

const positive = (v, fallback) => Number.isSafeInteger(+v) && +v > 0 ? +v : fallback;
const validId = (v, max) => typeof v === 'string' && v.length <= max && v.trim() === v && !!v && !/[\x00-\x1f]/.test(v);

/**
 * [me] rode these lifts ({liftId, measuredAt, alone}): what others at [area] said before is out of date, so each lift is open again.
 * Only for a lift the ride can't have been mistaken for (`alone`: no other lift runs along it). Returns the lifts it opened.
 */
export async function openRidden(q, area, me, rides) {
  const last = new Map();
  for (const r of rides) if (r.alone) last.set(r.liftId, Math.max(r.measuredAt, last.get(r.liftId) ?? 0));
  if (!last.size) return [];
  // Kept as taken back at the time of the ride, so an older report that waited offline can't bring it back.
  const { rows } = await q(`UPDATE way_votes v SET vote = 'withdraw', observed = r.at
    FROM unnest($2::text[], $3::double precision[]) AS r (id, at)
    WHERE v.area = ANY($1) AND v.way_id = r.id AND v.kind IN ('CLOSURE', '${GOOD}') AND v.vote = 'confirm' AND v.observed < r.at
      AND ${worldSql('v.user_id')} = $4 RETURNING v.way_id AS id, v.kind`, [areaIds(area), [...last.keys()], [...last.values()], worldOf(me)]);
  if (rows.length) console.log(JSON.stringify({ category: 'community', event: 'ridden_open', votes: rows.length, kinds: [...new Set(rows.map((r) => r.kind))] }));
  return [...new Set(rows.map((r) => r.id))];
}

export function communityRoutes({ q, readJson, HttpError, now, env, notifyAdmin = async () => {}, admins = [], tellAfterMs = 60000 }) {
  const step = positive(env.COMMUNITY_SKIER_STEP, 50);
  const window = positive(env.COMMUNITY_ACTIVITY_SECONDS, HERE_S);
  const limit = createRateLimiter({ max: 30, windowMs: 60000 });

  /**
   * We hear about each slope or lift once when it's first reported, and once when enough people agree. The pieces of
   * one slope come right after each other, so what comes in within [tellAfterMs] is one message.
   */
  const told = new Set();
  let waiting = new Map(), sending = null;
  function tell(report, area) {
    const key = `${report.wayId}/${report.confirmed}`;
    if (told.has(key)) return;
    if (told.size > 5000) told.clear();
    told.add(key);
    waiting.set(report.wayId, { ...report, area });
    sending ??= setTimeout(send, tellAfterMs);
    sending.unref?.();
  }
  function send() {
    const all = [...waiting.values()];
    waiting = new Map(); sending = null;
    notifyAdmin([`Closed for good? ${all[0].wayId}${all.length > 1 ? ` and ${all.length - 1} more` : ''}`,
      ...all.flatMap(({ wayId, area, confirmations, disputes, confirmed }) => {
        const osm = osmId(wayId);
        return ['', `${wayId}: ${confirmations} say it's closed for good, ${disputes} say it runs.${confirmed ? " It's off everyone's map in the app now." : ''}`,
          `Area: ${area}`, ...(osm ? [`https://www.openstreetmap.org/way/${osm}`] : []),
        ];
      }), '', 'Decide: https://pistioapp.com/admin/closed/'].join('\n')).catch(() => {});
  }

  // A skier's phone may have used two ids for this ski area: only their newest word on a slope counts.
  // One snapshot replaces the client's previous list for this resort. Never return individual votes.
  async function snapshot(area, me, t) {
    const world = worldOf(me);
    const { rows: [traffic] } = await q(`SELECT count(*)::int AS active FROM locations
      WHERE area = ANY($1) AND updated_at > $2 AND NOT paused AND day_start IS NOT NULL
        AND ${worldSql('user_id')} = $3`, [areaIds(area), t - window, world]);
    const required = 2 + Math.floor(traffic.active / step);
    const { rows } = await q(`SELECT way_id AS "wayId", kind,
      count(*) FILTER (WHERE vote = 'confirm')::int AS confirmations,
      count(*) FILTER (WHERE vote = 'dispute')::int AS disputes,
      max(observed) FILTER (WHERE vote = 'confirm') AS "observedAt",
      min(expires) AS "refreshAt", max(expires) FILTER (WHERE vote = 'confirm') AS "expiresAt",
      max(vote) FILTER (WHERE user_id = $4) AS mine,
      coalesce(bool_or(vote = 'confirm' AND kind = '${GOOD}' AND user_id IN (SELECT id FROM users WHERE id = ANY($5) OR email_hash = ANY($5))), false) AS trusted
      FROM (SELECT DISTINCT ON (way_id, kind, user_id) * FROM way_votes WHERE area = ANY($1)
        ORDER BY way_id, kind, user_id, observed DESC) v
      WHERE expires > $2 AND vote <> 'withdraw'
        AND ${worldSql('user_id')} = $3
      GROUP BY way_id, kind HAVING bool_or(vote = 'confirm')
      ORDER BY "observedAt" DESC, way_id, kind`, [areaIds(area), t, world, me, admins]);
    return { area, asOf: t, required, reports: rows.map(({ trusted, ...r }) => {
      const good = r.kind === GOOD;
      const closed = good || r.kind === 'CLOSURE';
      const needed = !closed ? required : good && trusted ? 1 : CLOSED_REQUIRED;
      const confirmed = r.confirmations - r.disputes >= needed;
      return { ...r, confirmed, avoid: confirmed && closed, ...(closed ? { required: needed } : {}) };
    }) };
  }

  return {
    'GET /api/community/reports': async (req, me) => {
      const area = new URL(req.url, 'http://x').searchParams.get('area');
      if (!validId(area, 80)) throw new HttpError(400, 'bad_area');
      return snapshot(area, me, now());
    },
    'PUT /api/community/reports': async (req, me) => {
      const started = Date.now();
      const log = (event, data) => console.log(JSON.stringify({
        category: 'community', event, elapsedMs: Date.now() - started, ...data,
      }));
      const reject = (status, reason) => {
        log('vote_rejected', { status, reason });
        throw new HttpError(status, reason);
      };
      if (!limit(me)) reject(429, 'slow_down');
      const { area, wayId, kind, vote, observedAt } = await readJson(req, 2048) || {};
      const t = now();
      if (!validId(area, 80) || !validId(wayId, 160) || typeof kind !== 'string' ||
          !Object.hasOwn(minutes, kind) || !['confirm','dispute','withdraw'].includes(vote) ||
          !Number.isFinite(observedAt) || observedAt > t + 86400) reject(400, 'bad_report');
      // A phone clock running ahead must not cost the skier their report.
      const observed = Math.min(observedAt, t);
      const expires = observed + minutes[kind] * 60;
      if (expires <= t) reject(400, 'expired_report');
      // The phone queues a vote only when its own GPS puts it at this resort (LiveReports.onSite). The server
      // can't repeat that check: it has no past positions for a vote that waited offline, and none at all from
      // skiers who don't share their location. CLOSED_FOR_GOOD may come from anywhere.
      // Preserve withdrawals until older observations expire. An offline retry cannot revive them.
      const result = await q(`INSERT INTO way_votes (area,way_id,kind,user_id,vote,observed,expires)
        VALUES ($1,$2,$3,$4,$5,$6,$7)
        ON CONFLICT (area,way_id,kind,user_id) DO UPDATE SET
          vote = excluded.vote, observed = excluded.observed, expires = excluded.expires
        WHERE excluded.observed > way_votes.observed`, [area, wayId, kind, me, vote, observed, expires]);
      const state = await snapshot(area, me, t);
      const report = state.reports.find(r => r.kind === kind && r.wayId === wayId);
      log(result.rowCount ? 'vote_applied' : 'vote_stale', {
        kind, vote, required: state.required, confirmations: report?.confirmations ?? 0,
        disputes: report?.disputes, confirmed: report?.confirmed ?? false, avoid: report?.avoid ?? false,
      });
      if (kind === GOOD && vote === 'confirm' && result.rowCount && report && !isSandbox(me)) tell(report, area);
      return state;
    },
  };
}
