// The badge row is the lifetime entitlement. Never recycle numbers after account deletion.
export const FOUNDER_SCHEMA = `
CREATE TABLE IF NOT EXISTS founder_counter (
  singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
  issued integer NOT NULL DEFAULT 0 CHECK (issued BETWEEN 0 AND 10000)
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
CREATE TABLE IF NOT EXISTS founders (
  user_id text PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  badge integer UNIQUE NOT NULL CHECK (badge BETWEEN 1 AND 10000),
  awarded_at timestamptz NOT NULL DEFAULT now()
);`;

const log = (event, data) => console.log(JSON.stringify({ category: 'founders', event, ...data }));

// Called only for a newly created account with its acquisition invite. An existing friendship,
// an invitation sent, or a later group membership is never sufficient evidence by itself.
export async function attributeSignup(db, skier, inviteId) {
  const result = await db.query(`
    INSERT INTO founder_referrals (skier, referrer)
    SELECT u.id, i.from_id FROM users u JOIN invites i ON i.id = $2
    WHERE u.id = $1 AND i.from_id <> u.id AND i.created_at <= u.created_at
      AND i.expires_at > extract(epoch FROM now())
      AND u.id NOT LIKE 'review:%' AND i.from_id NOT LIKE 'review:%'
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
      (SELECT badge FROM founders WHERE user_id = $1) AS badge,
      10000 - issued AS remaining FROM founder_counter`, [id]);
  return { ...row, lifetime: row.badge !== null };
}

// Internal boundary for the recording validator. Never take a claimed day from a client endpoint.
// Lock both participants in a stable order so simultaneous activations see one another's progress.
export async function recordVerifiedDay(pool, skier, day) {
  if (skier.startsWith('review:')) return;
  const db = await pool.connect();
  const awards = [];
  try {
    await db.query('BEGIN');
    const { rows } = await db.query(`SELECT id FROM users WHERE id = $1 OR id =
      (SELECT referrer FROM founder_referrals WHERE skier = $1) ORDER BY id FOR UPDATE`, [skier]);
    const added = await db.query(`INSERT INTO founder_days VALUES ($1, $2) ON CONFLICT DO NOTHING`, [skier, day]);
    if (added.rowCount) {
      for (const { id } of rows) {
        const p = await founderProgress(db, id);
        if (p.lifetime || p.days < 3 || p.activated < 3) continue;
        // A transactional counter avoids sequence gaps on conflict or rollback.
        const claim = await db.query(`WITH ticket AS (
          UPDATE founder_counter SET issued = issued + 1 WHERE issued < 10000 RETURNING issued
        ) INSERT INTO founders (user_id, badge) SELECT $1, issued FROM ticket RETURNING badge`, [id]);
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
