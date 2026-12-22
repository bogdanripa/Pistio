// Store reviewer sign-in (Google Play reviewers can't use Google sign-in).
//
// One email/password account, set by PISTIO_REVIEW_EMAIL and PISTIO_REVIEW_PASSWORD. Without both,
// the endpoint doesn't exist (404). A successful sign-in opens a session for the fixed user
// `review:play` and (re)seeds two demo friends skiing at Madonna di Campiglio, so the friends
// features have something to show. Only ever touches `review:` ids.

import crypto from 'node:crypto';

export const REVIEW_USER = { id: 'review:play', name: 'Play Reviewer' };
export const REVIEW_AREA = 'madonna-di-campiglio';
/** Demo friends, placed a few hundred metres apart around Madonna di Campiglio's slopes. */
export const REVIEW_FRIENDS = [
  { id: 'review:friend-1', name: 'Elena', lat: 46.2305, lon: 10.8235, alt: 1720, activity: 'SKIING', battery: 78 },
  { id: 'review:friend-2', name: 'Marco', lat: 46.2268, lon: 10.8312, alt: 1890, activity: 'LIFT', battery: 54,
    // Navigating to Elena, so a tap on Marco shows "Heading to Elena · ETA ~7 min".
    heading: { name: 'Elena', lat: 46.2305, lon: 10.8235, kind: 'friend', etaInS: 420 } },
];

/** A demo friend's heading as stored: the ETA counts from the moment of seeding. */
const seededHeading = (f, t) => (f.heading
  ? JSON.stringify({ name: f.heading.name, lat: f.heading.lat, lon: f.heading.lon, kind: f.heading.kind, etaAt: Math.round(t + f.heading.etaInS) })
  : null);

/** Where the reviewer is placed when their phone hasn't shared a recent position. */
export const REVIEW_HOME = { lat: 46.2290, lon: 10.8270 };
/** A reviewer position older than this is replaced by REVIEW_HOME on sign-in. */
export const REVIEW_STALE_S = 3600;

/** The configured account, or null when either variable is missing (the endpoint then answers 404). */
export function reviewConfig(env = process.env) {
  const email = typeof env.PISTIO_REVIEW_EMAIL === 'string' ? env.PISTIO_REVIEW_EMAIL.trim() : '';
  const password = typeof env.PISTIO_REVIEW_PASSWORD === 'string' ? env.PISTIO_REVIEW_PASSWORD : '';
  return email && password ? { email, password } : null;
}

const digest = (s) => crypto.createHash('sha256').update(String(s), 'utf8').digest();
const sameSecret = (a, b) => crypto.timingSafeEqual(digest(a), digest(b));

/** Constant-time check of both fields (email case-insensitive). Both are always compared. */
export function reviewCredentialsMatch(cfg, email, password) {
  if (!cfg || typeof email !== 'string' || typeof password !== 'string') return false;
  const emailOk = sameSecret(email.trim().toLowerCase(), cfg.email.toLowerCase());
  const passwordOk = sameSecret(password, cfg.password);
  return emailOk && passwordOk;
}

/**
 * Creates the demo friends (if missing), friends them both ways with the reviewer, and gives each a
 * fresh live location at Campiglio. `q(text, params)` is a pg query; `t` is now in epoch seconds.
 */
export async function seedReviewFriends(q, t) {
  for (const f of REVIEW_FRIENDS) {
    await q(
      `INSERT INTO users (id, name) VALUES ($1, $2)
       ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, updated_at = now()`, [f.id, f.name]);
    await q(
      `INSERT INTO friendships (user_id, friend_id, since) VALUES ($1, $2, $3), ($2, $1, $3)
       ON CONFLICT (user_id, friend_id) DO NOTHING`, [REVIEW_USER.id, f.id, t]);
    await q(
      `INSERT INTO locations (user_id, lat, lon, alt, activity, way, battery, paused, updated_at, area, heading)
       VALUES ($1, $2, $3, $4, $5, NULL, $6, false, $7, $8, $9::jsonb)
       ON CONFLICT (user_id) DO UPDATE SET lat = EXCLUDED.lat, lon = EXCLUDED.lon, alt = EXCLUDED.alt,
         activity = EXCLUDED.activity, way = NULL, battery = EXCLUDED.battery, paused = false,
         updated_at = EXCLUDED.updated_at, area = EXCLUDED.area, heading = EXCLUDED.heading`,
      [f.id, f.lat, f.lon, f.alt, f.activity, f.battery, t, REVIEW_AREA, seededHeading(f, t)]);
  }
  // Something typed, so the reviewer can try answering, reporting and blocking. A new sign-in takes old blocks back.
  await q(`DELETE FROM blocks WHERE user_id = $1`, [REVIEW_USER.id]);
  await q(`INSERT INTO quick_messages (id, from_id, to_id, code, text, at, created_at) VALUES ('review-text-1', $1, $2, 'text', $3, $4, $4)
           ON CONFLICT (id) DO UPDATE SET at = EXCLUDED.at, created_at = EXCLUDED.created_at`,
    [REVIEW_FRIENDS[0].id, REVIEW_USER.id, 'Got us a table by the window ☕', t - 60]);
  // Friends are only handed out to someone at the same area with a recent position. Until the
  // reviewer's phone shares its own (it then wins), place the reviewer at Campiglio too.
  await q(
    `INSERT INTO locations (user_id, lat, lon, paused, updated_at, area) VALUES ($1, $2, $3, false, $4, $5)
     ON CONFLICT (user_id) DO UPDATE SET lat = EXCLUDED.lat, lon = EXCLUDED.lon, paused = false,
       updated_at = EXCLUDED.updated_at, area = EXCLUDED.area
     WHERE locations.updated_at < $4 - $6 OR (locations.lat = 0 AND locations.lon = 0)`,
    [REVIEW_USER.id, REVIEW_HOME.lat, REVIEW_HOME.lon, t, REVIEW_AREA, REVIEW_STALE_S]);
}
