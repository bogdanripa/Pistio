import { createHash } from 'node:crypto';

// 10,000 places, numbered from 37 (Bogdan, 2026-12-28). `issued` counts the places given out, not the last number.
const PLACES = 10000, FIRST_NUMBER = 37, LAST_NUMBER = FIRST_NUMBER + PLACES - 1;

// The badge row is the lifetime entitlement. Never recycle numbers after account deletion.
export const FOUNDER_SCHEMA = `
CREATE TABLE IF NOT EXISTS founder_counter (
  singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
  issued integer NOT NULL DEFAULT 0 CHECK (issued BETWEEN 0 AND ${PLACES})
);
INSERT INTO founder_counter DEFAULT VALUES ON CONFLICT DO NOTHING;
CREATE TABLE IF NOT EXISTS founder_days (
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  ski_day date NOT NULL,
  PRIMARY KEY (user_id, ski_day)
);
CREATE TABLE IF NOT EXISTS founder_referrals (
  skier text PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  referrer text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  CHECK (skier <> referrer)
);
CREATE INDEX IF NOT EXISTS founder_referrer ON founder_referrals(referrer);
CREATE TABLE IF NOT EXISTS badge_awards (
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  kind text NOT NULL,
  badge integer,
  awarded_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, kind), UNIQUE (kind, badge),
  CHECK (kind <> 'founding_skier' OR badge IS NOT NULL)
);
ALTER TABLE badge_awards DROP CONSTRAINT IF EXISTS badge_awards_badge_check;
ALTER TABLE badge_awards ADD CONSTRAINT badge_awards_badge_check CHECK (badge BETWEEN 1 AND ${LAST_NUMBER});
CREATE TABLE IF NOT EXISTS badge_shares (
  invite_id text PRIMARY KEY, owner_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  kind text NOT NULL, earned boolean NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE founder_referrals ADD COLUMN IF NOT EXISTS share_id text;
ALTER TABLE founder_days ADD COLUMN IF NOT EXISTS track_hash text;
CREATE UNIQUE INDEX IF NOT EXISTS founder_tracks ON founder_days(track_hash);`;

const log = (event, data) => console.log(JSON.stringify({ category: 'founders', event, ...data }));

/**
 * Badges come second: an error here must never fail the request that triggered it. Both steps are safe to
 * repeat, so one more try covers a brief database error. After that the credit is lost, and the log says so.
 */
export async function badgeStep(step, work) {
  for (const attempt of [1, 2]) {
    try { return await work(); } catch (e) { log('step_failed', { step, attempt, code: e.code || 'unknown' }); }
  }
}

// Called only for a newly created account with its acquisition invite. An existing friendship,
// an invitation sent, or a later group membership is never sufficient evidence by itself.
export async function attributeSignup(db, skier, inviteId) {
  const result = await db.query(`
    INSERT INTO founder_referrals (skier, referrer, share_id)
    SELECT u.id, i.from_id, s.invite_id FROM users u JOIN invites i ON i.id = $2
    LEFT JOIN badge_shares s ON s.invite_id = i.id AND s.owner_id = i.from_id
    WHERE u.id = $1 AND i.from_id <> u.id AND i.created_at <= u.created_at
      AND u.created_at > now() - interval '24 hours'
      AND i.expires_at > extract(epoch FROM now())
      AND u.id NOT LIKE 'review:%' AND i.from_id NOT LIKE 'review:%'
      AND u.id NOT LIKE 'google:pistio-test-%' AND i.from_id NOT LIKE 'google:pistio-test-%'
      AND NOT EXISTS (SELECT 1 FROM founder_days WHERE user_id = u.id)
      AND NOT EXISTS (SELECT 1 FROM friendships WHERE user_id = u.id AND friend_id = i.from_id)
    ON CONFLICT (skier) DO NOTHING`, [skier, inviteId]);
  log('attribution', { accepted: result.rowCount === 1 });
  return result.rowCount === 1;
}

export async function founderProgress(db, id) {
  const { rows: [row] } = await db.query(`
    SELECT (SELECT count(*)::int FROM founder_days WHERE user_id = $1) AS days,
      (SELECT count(*)::int FROM founder_referrals r WHERE r.referrer = $1
        AND EXISTS (SELECT 1 FROM founder_days d WHERE d.user_id = r.skier)) AS activated,
      a.badge, to_char(a.awarded_at AT TIME ZONE 'UTC','YYYY-MM-DD') AS "earnedOn",
      ${PLACES} - issued AS remaining FROM founder_counter LEFT JOIN badge_awards a
        ON a.user_id = $1 AND a.kind = 'founding_skier'`, [id]);
  return { ...row, lifetime: row.badge !== null };
}

// Internal boundary for the recording validator. Never take a claimed day from a client endpoint.
// Lock both participants in a stable order so simultaneous activations see one another's progress.
export async function recordVerifiedDay(pool, skier, day, hash = null, endedAt = null) {
  if (skier.startsWith('review:') || skier.startsWith('google:pistio-test-')) return;
  const db = await pool.connect();
  const awards = [];
  try {
    await db.query('BEGIN');
    const { rows } = await db.query(`SELECT id, created_at FROM users WHERE id = $1 OR id =
      (SELECT referrer FROM founder_referrals WHERE skier = $1) ORDER BY id FOR UPDATE`, [skier]);
    if (endedAt !== null && endedAt * 1000 < rows.find(r => r.id === skier)?.created_at.getTime()) {
      await db.query('ROLLBACK');
      log('day_skipped', { reason: 'before_signup' });
      return;
    }
    const added = await db.query(`INSERT INTO founder_days(user_id, ski_day, track_hash) VALUES ($1, $2, $3) ON CONFLICT DO NOTHING`, [skier, day, hash]);
    if (added.rowCount) {
      for (const { id } of rows) {
        const p = await founderProgress(db, id);
        if (p.lifetime || p.days < founder.requiredDays || p.activated < founder.requiredFriends) continue;
        // A transactional counter avoids sequence gaps on conflict or rollback.
        const claim = await db.query(`WITH ticket AS (
          UPDATE founder_counter SET issued = issued + 1 WHERE issued < ${PLACES} RETURNING issued
        ) INSERT INTO badge_awards (user_id, kind, badge) SELECT $1, 'founding_skier', issued + ${FIRST_NUMBER - 1} FROM ticket RETURNING badge`, [id]);
        awards.push(claim.rowCount ? 'awarded' : 'capacity_reached');
      }
    }
    await db.query('COMMIT');
    log('verified_day', { duplicate: !added.rowCount, awards: awards.filter(e => e === 'awarded').length });
    for (const event of awards) log(event, {});
  } catch (error) {
    await db.query('ROLLBACK');
    log('claim_failed', { code: error.code || 'unknown' });
    throw error;
  } finally { db.release(); }
}

// One catalog for both clients. Add milestones only after measuring rarity.
const founder = { kind: 'founding_skier', title: 'Founding Skier', requiredDays: 3, requiredFriends: 3, limit: PLACES };

export async function badges(pool, me) {
  const progress = await founderProgress(pool, me);
  log('catalog', { earned: progress.lifetime, days: progress.days, activated: progress.activated });
  return { badges: [{ ...founder, ...progress }] };
}

export async function badgeShare(pool, me, id) {
  const result = await pool.query(`
    INSERT INTO badge_shares (invite_id, owner_id, kind, earned)
    SELECT i.id, i.from_id, 'founding_skier', a.badge IS NOT NULL
    FROM invites i LEFT JOIN badge_awards a ON a.user_id = i.from_id AND a.kind = 'founding_skier'
    WHERE i.id = $1 AND i.from_id = $2 AND i.expires_at > extract(epoch FROM now())
    ON CONFLICT DO NOTHING RETURNING earned`, [id, me]);
  log('share_prepared', { accepted: !!result.rowCount, earned: result.rows[0]?.earned ?? false });
  return !!result.rowCount;
}

// Only examine the incoming upload in memory. Day IDs, filenames and claimed totals are not evidence.
// Free for life is a real prize, so a day needs real skiing: this many runs, and this much descent over the whole day.
// A new run starts only after climbing back up, so stopping halfway down doesn't make two.
const DAY_RUNS = 3, DAY_DESCENT = 300, RUN_DESCENT = 30;

export function checkRecording(day, boxes, now) {
  if (day.source !== 'RECORDED' || day.importedAt != null || day.originalFileName != null) return 'source';
  if (day.demo || day.synthetic || day.replay || day.simulated) return 'simulation';
  const { points, segments } = day;
  if (!Array.isArray(points) || points.length < 20 || !Array.isArray(segments)) return 'incomplete';
  const start = points[0]?.time, end = points.at(-1)?.time;
  if (!Number.isFinite(start) || !Number.isFinite(end) || start < 1e9 || end > now + 60 ||
      end - start < 60 || end - start > 86400) return 'time';
  const inside = (p, b) => Number.isFinite(p?.latitude) && Number.isFinite(p.longitude) && p.latitude >= b[0] && p.longitude >= b[1] && p.latitude <= b[2] && p.longitude <= b[3];
  const box = boxes.get(day.resortId) ?? [...boxes.values()].find(b => inside(points[0]?.coordinate, b));
  if (!box) return 'resort';
  let seconds = 0, metres = 0, descent = 0, samples = 0, last = -1;
  let firstStep, variable = false;
  let runs = 0, drop = 0, low = Infinity;
  for (const segment of segments) {
    if (segment?.kind !== 'SKIING') continue;
    const { startIndex: a, endIndex: b } = segment;
    if (!Number.isInteger(a) || !Number.isInteger(b) || a < last || a < 0 || b < a || b >= points.length) return 'segments';
    last = b;
    for (let i = a + 1; i <= b; i++) {
      const p = points[i-1], q = points[i], x = p?.coordinate, y = q?.coordinate;
      if (![p?.time, q?.time, x?.latitude, x?.longitude, y?.latitude, y?.longitude].every(Number.isFinite) ||
          p.time < start || q.time > end || q.time <= p.time) return 'malformed';
      if (!inside(x, box) || !inside(y, box) || !Number.isFinite(p.altitude) || !Number.isFinite(q.altitude)) continue;
      const dt = q.time - p.time;
      const d = 111195 * Math.hypot(y.latitude - x.latitude, (y.longitude - x.longitude) * Math.cos(x.latitude * Math.PI / 180));
      if (dt > 30 || d < dt || d > dt * 45 || Math.abs(p.altitude - q.altitude) > d) continue;
      // A perfectly constant displacement across an entire descent is a generated trace.
      const step = [y.latitude - x.latitude, y.longitude - x.longitude];
      firstStep ??= step;
      if (Math.hypot(step[0] - firstStep[0], step[1] - firstStep[1]) > 1e-6) variable = true;
      seconds += dt;
      metres += d;
      descent += p.altitude - q.altitude;
      if (p.altitude - low >= RUN_DESCENT) {
        if (drop >= RUN_DESCENT) runs++;
        drop = 0;
        low = Infinity;
      }
      drop += p.altitude - q.altitude;
      low = Math.min(low, q.altitude);
      samples++;
    }
  }
  if (samples >= 10 && !variable) return 'simulation';
  if (drop >= RUN_DESCENT) runs++;
  if (samples < 10 || seconds < 60 || metres < 150 || descent < RUN_DESCENT) return 'motion';
  return runs >= DAY_RUNS && descent >= DAY_DESCENT ? 'qualified' : 'short_day';
}

export async function syncBadgeDay(pool, me, day, boxes, now) {
  const started = Date.now();
  const reason = checkRecording(day, boxes, now);
  if (reason === 'qualified') {
    // Match identical tracks across accounts even when their IDs or start times differ.
    const hash = createHash('sha256');
    for (const p of day.points) hash.update(JSON.stringify([p?.coordinate?.latitude, p?.coordinate?.longitude]));
    const date = new Date(day.points[0].time * 1000).toISOString().slice(0, 10);
    await recordVerifiedDay(pool, me, date, hash.digest('hex'), day.points.at(-1).time);
  }
  log('sync_checked', { reason, ms: Date.now() - started });
}
