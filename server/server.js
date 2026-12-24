// Pistio friends server.
//
// What it does, and nothing more: signs a phone in (from a Google ID token), remembers the invites
// people send, turns an opened invite into a friendship on both sides (and a shared trip group if
// the invite had one), passes live locations between friends, and lets a friend follow a shared ride.
//
// Runs on Pironman next to the static site (same hostname): the site owns the files, every other
// path lands here. Postgres comes in as DATABASE_URL.

import { createShakeMatcher } from './shake.js';
import crypto from 'node:crypto';
import { FOUNDER_SCHEMA, founderProgress, attributeSignup, syncBadgeDay, badgeStep, badges, badgeShare } from './founders.js';
import { COMMUNITY_SCHEMA, communityRoutes, openRidden } from './community.js';
import { reports, rollup, REACTIVATION_SCHEMA } from './reactivation.js';
import { VISITS_SCHEMA, countVisit, forgetVisitors } from './visits.js';
import { OVERVIEW_SCHEMA, overviewReport, overviewRollup } from './overview.js';
import pg from 'pg';
import nodemailer from 'nodemailer';
import zlib from 'node:zlib';
import { createRemoteJWKSet, jwtVerify, SignJWT, importPKCS8 } from 'jose';
import { createOverpass, OVERPASS_SCHEMA, validBox, PRESETS } from './overpass.js';
import { POINTS_SCHEMA } from './areapoints.js';
import { createMaps, createMapStore, mapAreas, MAPS_SCHEMA } from './maps.js';
import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { createApkResolver } from './apk.js';
import { serve, exitOnSignals } from './lifecycle.js';
import { TESTFLIGHT_SCHEMA, createBudget, createNotifier, createRateLimiter, validEmail } from './testflight.js';
import { createPlaces } from './places.js';
import { areaCache } from './areacache.js';
import { SESSIONS_SCHEMA, createSessions } from './sessions.js';
import { reviewConfig, reviewCredentialsMatch, seedReviewFriends, REVIEW_USER } from './review.js';
import { testConfig, testKeyMatches, testUser, isSandbox } from './testaccounts.js';
import { RIDESHARE_SCHEMA, SHARE_TTL_S, ENDED_GRACE_S, SHARE_RETENTION_S, cleanDestination, cleanHeading, fixTime, sameArea, sameWorld, visibleShare, isLive, shareJson } from './rideshare.js';
import { FRIEND_REQUEST_SCHEMA, friendRequestRoutes, emailHash } from './friendrequests.js';
import { DAY_START_SCHEMA, dayStartRoutes } from './daystart.js';
import { GROUP_SCHEMA, ACTIVE, MAX_MEMBERS, groupRoutes } from './groups.js';
import { PUSH_SCHEMA, createPush } from './push.js';
import { VERSION_SCHEMA, versionRoutes } from './versions.js';
import { REENGAGE_SCHEMA, reengageRoutes } from './reengage.js';
import { CONDITIONS_SCHEMA, conditionsRoutes } from './conditions.js';
import { BRIEFING_SCHEMA, briefingRoutes } from './briefing.js';
import { EVENTS_SCHEMA, eventRoutes } from './events.js';
import { eventPageRoutes } from './eventpages.js';
import { SUBMISSIONS_SCHEMA, eventSubmitRoutes } from './eventsubmit.js';
import { eventAdmin } from './eventadmin.js';
import { accountRoutes, desk, resortNames, staffRoutes } from './staff.js';
import { PARTNERS_API, PARTNERS_COOKIE, PARTNERS_PAGES, partnerEvents } from './partners.js';
import { BACKUP_SCHEMA, backupRoutes, createStore } from './backup.js';
import { WEBCAM_RETIRED, WEBCAM_SEEDS } from './webcams-seed.js';
import { ACTIVE_S } from './daystart.js';
import { closedWayRoutes } from './closedways.js';
import { foundSlopeRoutes } from './foundslopes.js';
import { foundPlaceRoutes } from './foundplaces.js';
import { LIVE_SCHEMA, liveRoutes } from './live.js';
import { loadConnectors } from './liveparse.js';
import { PACE_SCHEMA, paceRoutes } from './pace.js';
import { PROBLEM_SCHEMA, problemRoutes } from './problems.js';
import { MODERATION_SCHEMA, NOT_BLOCKED, moderationRoutes } from './moderation.js';
import { MESSAGE_SCHEMA, MESSAGE_RATE, MESSAGE_RETENTION_S, messageRoutes, stillSince } from './messages.js';
import { GROUP_CHAT_SCHEMA, groupChatRoutes } from './groupchat.js';
import { RECEIPT_SCHEMA, receiptRoutes } from './receipts.js';
import { TELEMETRY_SCHEMA, forgetTelemetry, purgeTelemetry, cleanSamples, plausibleRide, TYPICAL_RIDE_SAMPLES, liveWaits, liftRides, typicalWaits, todayForecast, HISTORY_DAYS, cleanLogs, LIVE_WINDOW_S } from './telemetry.js';

const GOOGLE_WEB_CLIENT = '1034522380993-5hkufctglrlm0ssbnrp7e972ur8i04mg.apps.googleusercontent.com';
const GOOGLE_CLIENT_IDS = (process.env.GOOGLE_CLIENT_IDS ||
  GOOGLE_WEB_CLIENT + ',' +
  '1034522380993-16ri25kqc8h1uvttphcaq70afpavssfu.apps.googleusercontent.com')
  .split(',').map((s) => s.trim()).filter(Boolean);

/** Friends' locations older than this are not handed out at all. */
const LOCATION_MAX_AGE_S = 12 * 3600;
/** ...and not older than this to someone who only says they're at the ski area and shares no position there. */
const LOOKING_MAX_AGE_S = 3 * 3600;
/**
 * A friend counts as skiing (recording a day) while their phone has shared a position this recently. Recording
 * phones send one every 10 s while moving and every minute while paused; this leaves room for a lift with no signal.
 */
const SKIING_WINDOW_S = 30 * 60;
/** A phone that checks in is noted at most this often (it asks every 15 s on screen, every minute in the pocket). */
const CHECK_IN_EVERY_S = 45;
/** Friends see each other only at the same ski area: same area id when both apps send one, else this close. */
const SAME_AREA_M = 25000;
const MAX_BODY = 64 * 1024;

// --- App links (served by the backend so they get application/json, which the static host can't
// give a file with no extension) ------------------------------------------------------------------

const AASA = {
  applinks: {
    details: [{ appIDs: ['Y6SUP9Q5H2.app.pistio.ios'], components: [
      { '/': '/i/*', comment: 'Friend invites' },
      { '/': '/events/*', comment: 'Events' },
    ] }],
  },
};
const ASSETLINKS = [{
  relation: ['delegate_permission/common.handle_all_urls'],
  target: {
    namespace: 'android_app',
    package_name: 'app.pistio.android',
    sha256_cert_fingerprints: [
      // Upload key (sideloaded release APKs) and debug key. Add the Play App Signing key when Play is live.
      '2E:5A:9C:4E:3F:97:D2:FE:2D:9E:2D:8B:75:73:58:AC:54:40:BB:5C:9E:81:4A:3F:0B:53:DA:38:94:F7:E6:BE',
      'D9:68:DD:75:88:93:4B:A7:2E:28:BD:8A:72:9F:7F:82:31:BD:BC:13:4D:C8:36:40:9F:75:F2:48:64:2F:3D:7B',
    ],
  },
}];

// --- Schema ---------------------------------------------------------------------------------------

export const SCHEMA = `
CREATE TABLE IF NOT EXISTS users (
  id text PRIMARY KEY,
  name text NOT NULL,
  picture text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE users ADD COLUMN IF NOT EXISTS apple_refresh_token text;
ALTER TABLE users ADD COLUMN IF NOT EXISTS photo bytea;
ALTER TABLE users ADD COLUMN IF NOT EXISTS photo_type text;
ALTER TABLE users ADD COLUMN IF NOT EXISTS photo_version bigint;
CREATE TABLE IF NOT EXISTS sessions (
  token_hash text PRIMARY KEY,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  last_used timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS sessions_user ON sessions(user_id);
${SESSIONS_SCHEMA}
CREATE TABLE IF NOT EXISTS invites (
  id text PRIMARY KEY,
  from_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  group_id text,
  group_name text,
  group_expires_at double precision,
  expires_at double precision NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS friendships (
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  friend_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  since double precision NOT NULL,
  via_invite text,
  PRIMARY KEY (user_id, friend_id)
);
CREATE TABLE IF NOT EXISTS ski_groups (
  id text PRIMARY KEY,
  name text NOT NULL,
  owner_id text NOT NULL,
  expires_at double precision,
  created_at double precision NOT NULL
);
CREATE TABLE IF NOT EXISTS group_members (
  group_id text NOT NULL REFERENCES ski_groups(id) ON DELETE CASCADE,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  PRIMARY KEY (group_id, user_id)
);
CREATE TABLE IF NOT EXISTS locations (
  user_id text PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  lat double precision NOT NULL,
  lon double precision NOT NULL,
  alt double precision,
  activity text,
  way text,
  battery integer,
  paused boolean NOT NULL DEFAULT false,
  updated_at double precision NOT NULL
);
ALTER TABLE locations ADD COLUMN IF NOT EXISTS area text;
ALTER TABLE locations ADD COLUMN IF NOT EXISTS heading jsonb;
ALTER TABLE locations ADD COLUMN IF NOT EXISTS charging boolean;
ALTER TABLE locations ADD COLUMN IF NOT EXISTS seen_at double precision;
`;

// --- Helpers --------------------------------------------------------------------------------------

/** A handler that already wrote its own response. */
const RAW = Symbol('raw');
const MAX_PHOTO = 400 * 1024;
/** A user's picture: their uploaded photo (served here) wins over the one from Google. */
const PIC = (u) => `CASE WHEN ${u}.photo_version IS NOT NULL THEN '/api/photos/' || ${u}.id || '?v=' || ${u}.photo_version ELSE ${u}.picture END`;

class HttpError extends Error {
  constructor(status, code, message) { super(message || code); this.status = status; this.code = code; }
}

const now = () => Date.now() / 1000;
/** The name of an account that never gave one. */
const NO_NAME = 'Skier';
const sha256 = (s) => crypto.createHash('sha256').update(s).digest('hex');
const str = (v, max = 200) => (typeof v === 'string' && v.trim() ? v.trim().slice(0, max) : null);
const num = (v) => (typeof v === 'number' && Number.isFinite(v) ? v : null);
/** Where the app says it is now, from ?lat=&lon=&area= (all optional but lat/lon); null if missing or nonsense. */
export function placeFrom(params) {
  const lat = Number(params.get('lat')), lon = Number(params.get('lon'));
  if (!params.has('lat') || !params.has('lon') || !Number.isFinite(lat) || !Number.isFinite(lon)) return null;
  if (Math.abs(lat) > 90 || Math.abs(lon) > 180 || (lat === 0 && lon === 0)) return null;
  return { lat, lon, area: str(params.get('area'), 80) };
}

/** Raw JSON text (an Overpass answer can be several MB), gzipped when the client accepts it. */
function sendRaw(req, res, text, headers = {}) {
  const gzip = /\bgzip\b/.test(req.headers['accept-encoding'] || '');
  const data = gzip ? zlib.gzipSync(text) : Buffer.from(text);
  res.writeHead(200, { 'content-type': 'application/json', 'cache-control': 'no-store', ...(gzip ? { 'content-encoding': 'gzip' } : {}), ...headers });
  res.end(data);
}

/** The visitor's address as the edge proxy saw it. */
function clientIp(req) {
  const xff = String(req.headers['x-forwarded-for'] || '').split(',')[0].trim();
  return String(req.headers['cf-connecting-ip'] || '').trim() || xff || req.socket.remoteAddress || 'unknown';
}

function send(res, status, body, headers = {}) {
  const data = body === undefined ? '' : JSON.stringify(body);
  res.writeHead(status, { 'content-type': 'application/json', 'cache-control': 'no-store', ...headers });
  res.end(data);
}

async function readJson(req, limit = MAX_BODY) {
  let size = 0;
  const chunks = [];
  for await (const c of req) {
    size += c.length;
    if (size > limit) throw new HttpError(413, 'too_large');
    chunks.push(c);
  }
  if (!chunks.length) return {};
  try { return JSON.parse(Buffer.concat(chunks).toString('utf8')); } catch { throw new HttpError(400, 'bad_json'); }
}

// --- Google sign-in -------------------------------------------------------------------------------

const googleKeys = createRemoteJWKSet(new URL('https://www.googleapis.com/oauth2/v3/certs'));

/** Checks a Google ID token and returns who it is. Same id scheme as the apps: "google:<sub>". */
export async function verifyGoogle(idToken) {
  try {
    const { payload } = await jwtVerify(idToken, googleKeys, {
      issuer: ['https://accounts.google.com', 'accounts.google.com'],
      audience: GOOGLE_CLIENT_IDS,
    });
    if (!payload.sub) throw new Error('no sub');
    return {
      id: `google:${payload.sub}`,
      emailVerified: payload.email_verified === true,
      audience: payload.aud,
      name: str(payload.given_name, 80) || str(payload.name, 80) || NO_NAME,
      picture: str(payload.picture, 500),
      // Only to find people by exact email (hashed before it's stored); never kept as text.
      email: payload.email_verified === false ? null : str(payload.email, 254),
    };
  } catch {
    throw new HttpError(401, 'bad_id_token');
  }
}

// --- Sign in with Apple (iOS) -----------------------------------------------------------------------

const APPLE_AUDIENCES = (process.env.APPLE_AUDIENCES || 'app.pistio.ios').split(',').map((x) => x.trim()).filter(Boolean);
const appleKeys = createRemoteJWKSet(new URL('https://appleid.apple.com/auth/keys'));

/** Checks an Apple identity token. Apple sends no name in it (the app passes the one it got once). */
export async function verifyApple(idToken) {
  try {
    const { payload } = await jwtVerify(idToken, appleKeys, { issuer: 'https://appleid.apple.com', audience: APPLE_AUDIENCES });
    if (!payload.sub) throw new Error('no sub');
    // Apple's email may be a private relay address; it's only hashed, for finding friends by exact email.
    return { id: `apple:${payload.sub}`, name: NO_NAME, picture: null, email: str(payload.email, 254) };
  } catch {
    throw new HttpError(401, 'bad_id_token');
  }
}

// Revoking Apple access on account deletion (App Store 5.1.1(v)) needs a Sign in with Apple key:
// APPLE_TEAM_ID, APPLE_KEY_ID and APPLE_PRIVATE_KEY (the .p8 contents). Without them sign-in still
// works; only the revoke step is skipped.
const APPLE_CLIENT_ID = APPLE_AUDIENCES[0];

async function appleClientSecret() {
  const { APPLE_TEAM_ID, APPLE_KEY_ID, APPLE_PRIVATE_KEY } = process.env;
  if (!APPLE_TEAM_ID || !APPLE_KEY_ID || !APPLE_PRIVATE_KEY) return null;
  const key = await importPKCS8(APPLE_PRIVATE_KEY.replace(/\\n/g, '\n'), 'ES256');
  return new SignJWT({})
    .setProtectedHeader({ alg: 'ES256', kid: APPLE_KEY_ID })
    .setIssuer(APPLE_TEAM_ID).setIssuedAt().setExpirationTime('5m')
    .setAudience('https://appleid.apple.com').setSubject(APPLE_CLIENT_ID)
    .sign(key);
}

async function appleForm(path, fields) {
  const secret = await appleClientSecret();
  if (!secret) return null;
  const r = await fetch(`https://appleid.apple.com${path}`, {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ client_id: APPLE_CLIENT_ID, client_secret: secret, ...fields }),
  });
  return r.ok ? r.json().catch(() => ({})) : null;
}

/** The one-time authorization code from the app, traded for a refresh token we can revoke later. */
export async function appleRefreshToken(code) {
  try { return (await appleForm('/auth/token', { code, grant_type: 'authorization_code' }))?.refresh_token || null; } catch { return null; }
}

export async function appleRevoke(refreshToken) {
  try { await appleForm('/auth/revoke', { token: refreshToken, token_type_hint: 'refresh_token' }); } catch { /* best effort */ }
}

/** { provider: 'google' | 'apple', idToken } */
export const verifyAny = (idToken, provider) => (provider === 'apple' ? verifyApple(idToken) : verifyGoogle(idToken));

// --- The app --------------------------------------------------------------------------------------

export function createApp({
  pool, verify = verifyAny, apple = { refreshToken: appleRefreshToken, revoke: appleRevoke }, overpass = createOverpass({ pool }), maps = null,
  shakes = createShakeMatcher(), latestApk = createApkResolver(), notifyTestflight = createNotifier(),
  testflightLimit = createRateLimiter({ max: 5, windowMs: 3600 * 1000 }),
  queueLimit = createRateLimiter({ max: 120, windowMs: 3600 * 1000 }),
  paceLimit = createRateLimiter({ max: 30, windowMs: 3600 * 1000 }),
  visitLimit = createRateLimiter({ max: 60, windowMs: 3600 * 1000 }),
  logLimit = createRateLimiter({ max: 240, windowMs: 3600 * 1000 }),
  // Logs come in without signing in too, so what a day of them may take is capped: per account, and for everyone
  // who isn't signed in together (December 2026: about 2 MB a day).
  logBudget = createBudget({ max: 20 * 1024 * 1024 }),
  anonLogBudget = createBudget({ max: 40 * 1024 * 1024 }),
  // Maps: asking is cheap when we have the map; each one we don't have goes to the shared public map servers.
  areaLimit = createRateLimiter({ max: 600, windowMs: 3600 * 1000 }),
  areaFetchLimit = createRateLimiter({ max: 10, windowMs: 3600 * 1000 }),
  areaFetchTotal = createRateLimiter({ max: 40, windowMs: 3600 * 1000 }),
  places = createPlaces(),
  reviewLimit = createRateLimiter({ max: 10, windowMs: 3600 * 1000 }),
  testLimit = createRateLimiter({ max: 30, windowMs: 3600 * 1000 }),
  friendRequestLimit = createRateLimiter({ max: 30, windowMs: 3600 * 1000 }),
  emailLookupLimit = createRateLimiter({ max: 10, windowMs: 3600 * 1000 }),
  messageLimit = createRateLimiter({ max: MESSAGE_RATE, windowMs: 3600 * 1000 }),
  reportLimit = createRateLimiter({ max: 20, windowMs: 3600 * 1000 }),
  problemLimit = createRateLimiter({ max: 30, windowMs: 3600 * 1000 }),
  foundLimit = createRateLimiter({ max: 30, windowMs: 3600 * 1000 }),
  push = createPush(),
  dayStartTiming = {},
  versionTiming = {},
  reengageTiming = {},
  conditionsOptions = {},
  resortBoxes = new Map(Object.entries(PRESETS)),
  briefingTiming = {},
  liveOptions = {},
  eventLimit = createRateLimiter({ max: 10, windowMs: 3600 * 1000 }),
  partnerLimit = createRateLimiter({ max: 60, windowMs: 3600 * 1000 }), // a festival's concerts, one after the other
  eventOptions = {},
  env = process.env,
  backupStore = createStore(env),
}) {
  const q = (text, params) => pool.query(text, params);

  const sessions = createSessions({ q, HttpError, readJson, str, hash: sha256, testOn: () => testConfig(env) !== null });
  const { auth } = sessions;

  /** How a shake went, in the usage logs from the server's side: the evening review sees who didn't find each other. */
  function logShake(me, at, event, data) {
    q(`INSERT INTO logs (ts, user_id, platform, level, category, event, data)
       VALUES (to_timestamp($1), $2, 'server', 'info', 'friends', $3, $4)`, [at, me, event, JSON.stringify(data)])
      .catch((e) => console.error(`shake log: ${e.message}`));
  }

  async function social(me) {
    const friends = await q(
      `SELECT u.id, u.name, ${PIC('u')} AS picture, f.since, f.via_invite
         FROM friendships f JOIN users u ON u.id = f.friend_id
        WHERE f.user_id = $1 ORDER BY f.since`, [me]);
    const groups = await q(
      `SELECT g.id, g.name, g.owner_id, g.expires_at, g.created_at, g.link_id IS NOT NULL AS has_link,
              array_agg(m2.user_id ORDER BY m2.joined_at NULLS FIRST, m2.user_id) AS member_ids,
              json_agg(json_build_object('id', u.id, 'name', u.name, 'picture', ${PIC('u')}) ORDER BY m2.joined_at NULLS FIRST, m2.user_id) AS members
         FROM group_members m JOIN ski_groups g ON g.id = m.group_id
         JOIN group_members m2 ON m2.group_id = g.id JOIN users u ON u.id = m2.user_id
        WHERE m.user_id = $1
        GROUP BY g.id`, [me]);
    return {
      friends: friends.rows.map((f) => ({
        id: f.id, name: f.name, picture: f.picture || undefined, since: f.since, viaInvite: f.via_invite || undefined,
      })),
      groups: groups.rows.map((g) => ({
        id: g.id, name: g.name, ownerId: g.owner_id, memberIds: g.member_ids,
        createdAt: g.created_at, expiresAt: g.expires_at ?? undefined, hasLink: g.has_link,
        // Names for members who aren't my friends (the group view shows everyone).
        members: g.members.map((m) => ({ id: m.id, name: m.name, picture: m.picture || undefined })),
      })),
    };
  }

  /**
   * Creates or updates the user and opens a session. A new account takes the name the app sent, else the token's.
   * An account that exists keeps the name friends know: only PUT /api/me changes it. `known` tells the app so, and
   * it doesn't ask for the name again.
   */
  /** The account row for whoever signed in (Google or Apple), made on first sign-in: in the app, or on an invite page. */
  async function saveUser(who, sentName) {
    const name = sentName || who.name;
    return q(
      `INSERT INTO users (id, name, picture, email_hash) VALUES ($1, $2, $3, $4)
       ON CONFLICT (id) DO UPDATE SET name = CASE WHEN users.name = '${NO_NAME}' THEN EXCLUDED.name ELSE users.name END,
                                      picture = COALESCE(EXCLUDED.picture, users.picture),
                                      email_hash = COALESCE(EXCLUDED.email_hash, users.email_hash), updated_at = now()
       RETURNING name, xmax <> 0 AS existed`,
      [who.id, name, who.picture, emailHash(who.email, env.EMAIL_HASH_SALT || '')]);
  }

  async function startSession(who, sentName) {
    const saved = await saveUser(who, sentName);
    const token = crypto.randomBytes(32).toString('base64url');
    await q('INSERT INTO sessions (token_hash, user_id) VALUES ($1, $2)', [sha256(token), who.id]);
    const me = await q(`SELECT ${PIC('users')} AS picture FROM users WHERE id = $1`, [who.id]);
    const u = saved.rows[0];
    return { token, user: { id: who.id, name: u.name, known: (u.existed && u.name !== NO_NAME) || undefined, picture: me.rows[0]?.picture || undefined } };
  }

  /**
   * I opened an invite. A person's invite makes us friends (and puts me in their group if it had one); a
   * group's link only puts me in the group: members see each other without being friends.
   */
  async function acceptInvite(me, id) {
    const r = await q(
      `SELECT i.id, i.from_id, i.group_id, i.group_link, i.expires_at, u.name, ${PIC('u')} AS picture
         FROM invites i JOIN users u ON u.id = i.from_id WHERE i.id = $1`, [id]);
    const inv = r.rows[0];
    // Store reviewers, test accounts and real people never meet: across worlds an invite doesn't exist.
    if (!inv || !sameWorld(me, inv.from_id)) throw new HttpError(404, 'unknown_invite');
    const t = now();
    if (t > inv.expires_at) throw new HttpError(410, 'expired');
    let group = null;
    if (inv.group_id) {
      group = (await q(`SELECT id, owner_id FROM ski_groups g WHERE id = $1 AND ${ACTIVE('g', '$2')}`, [inv.group_id, t])).rows[0];
      if (group && !sameWorld(me, group.owner_id)) throw new HttpError(404, 'unknown_invite');
      if (!group && inv.group_link) throw new HttpError(410, 'expired');
      // Whoever sent a personal invite must still be in the group: once they're out, it only makes us friends.
      if (group && !inv.group_link && !(await inGroup(group.id, inv.from_id))) group = null;
      if (group && !(await inGroup(group.id, me))) {
        const n = (await q('SELECT count(*)::int AS n FROM group_members WHERE group_id = $1', [group.id])).rows[0].n;
        if (n >= MAX_MEMBERS) {
          if (inv.group_link) throw new HttpError(409, 'group_full');
          group = null;
        }
      }
    }
    if (inv.from_id === me && !(inv.group_link && group)) throw new HttpError(409, 'own_invite');
    if (!inv.group_link) {
      // They blocked me since: the same answer as an old link. I blocked them: opening their invite takes it back.
      if (await moderation.blockedBy(me, inv.from_id)) throw new HttpError(410, 'expired');
      await moderation.unblock(me, inv.from_id);
    }
    if (inv.from_id !== me) await badgeStep('attribution', () => attributeSignup(pool, me, inv.id));
    const made = inv.group_link ? { rowCount: 0 } : await q(
      `INSERT INTO friendships (user_id, friend_id, since, via_invite)
       VALUES ($1, $2, $3, $4), ($2, $1, $3, $4) ON CONFLICT DO NOTHING`, [me, inv.from_id, t, inv.id]);
    let joined = false;
    if (group) {
      joined = (await q('INSERT INTO group_members (group_id, user_id, joined_at) VALUES ($1, $2, $3) ON CONFLICT DO NOTHING',
        [group.id, me, t])).rowCount > 0;
      if (joined) await groups.joined(group.id, me, inv.group_link, inv.from_id);
    }
    const state = await social(me);
    return {
      joined: made.rowCount > 0 || joined,
      groupLink: inv.group_link || undefined,
      friend: inv.group_link ? undefined : { id: inv.from_id, name: inv.name, picture: inv.picture || undefined },
      group: group ? state.groups.find((g) => g.id === group.id) : undefined,
      ...state,
    };
  }

  // GET /api/queues: live waits, usual ones and today's forecast at a ski area.
  const queues = areaCache(async (area) => {
    const t = now();
    const r = await q('SELECT lift_id, wait_s, measured_at, ride_s, slot, day_type FROM queue_samples WHERE area = $1 AND measured_at > $2',
      [area, t - HISTORY_DAYS * 86400]);
    return { area, now: t, lifts: liveWaits(r.rows, t), rides: liftRides(r.rows, t), typical: typicalWaits(r.rows, t),
      today: todayForecast(r.rows, t) };
  });

  const dayStarts = dayStartRoutes({ q, readJson, now, push, ...dayStartTiming });
  // Moderation (webcams, reported messages): an email to Bogdan (SMTP_URL; ADMIN_NOTIFY_TO, else TESTFLIGHT_NOTIFY_TO), and WhatsApp
  // when WHATSAPP_NOTIFY_URL is set (a webhook that takes { text }). No Telegram (Bogdan's choice).
  const adminMailer = env.SMTP_URL ? nodemailer.createTransport(env.SMTP_URL) : null;
  const adminTo = env.ADMIN_NOTIFY_TO || env.TESTFLIGHT_NOTIFY_TO;
  // Whose "closed for good" needs nobody else to agree: whoever signs in with that address, and the accounts in ADMIN_USER_IDS
  // (one that last signed in before the address's hash was kept has none).
  const list = (v) => (v || '').split(',').map((a) => a.trim()).filter(Boolean);
  const admins = [...list(adminTo).map((a) => emailHash(a, env.EMAIL_HASH_SALT || '')), ...list(env.ADMIN_USER_IDS)];
  const notifyAdmin = async (text) => {
    const jobs = [];
    if (adminMailer && adminTo) {
      const from = env.SMTP_FROM || `Pistio <${decodeURIComponent(new URL(env.SMTP_URL).username)}>`;
      jobs.push(adminMailer.sendMail({ from, to: adminTo, subject: `Pistio: ${text.split('\n')[0]}`, text }));
    }
    if (env.WHATSAPP_NOTIFY_URL) {
      jobs.push(fetch(env.WHATSAPP_NOTIFY_URL, {
        method: 'POST', headers: { 'content-type': 'application/json', ...(env.WHATSAPP_NOTIFY_TOKEN ? { authorization: `Bearer ${env.WHATSAPP_NOTIFY_TOKEN}` } : {}) },
        body: JSON.stringify({ text }), signal: AbortSignal.timeout(10000),
      }));
    }
    const out = await Promise.allSettled(jobs);
    for (const r of out) if (r.status === 'rejected') console.error('admin notice:', r.reason?.message);
  };
  // Events: the feed, saves and notices; the web page; and the staff page.
  const eventCtx = { q, pool, HttpError, readJson, now, push, RAW, env, verify, client: GOOGLE_WEB_CLIENT, clientIp, limit: eventLimit, notifyAdmin, maps, ...eventOptions };
  const events = eventRoutes(eventCtx);
  const eventPages = eventPageRoutes(eventCtx);
  const eventForm = eventSubmitRoutes(eventCtx);
  const eventStaff = eventAdmin(eventCtx);
  const resorts = resortNames();
  const moderation = moderationRoutes({ q, HttpError, readJson, str, now, PIC, notifyAdmin, adminKey: env.RELEASE_KEY, limit: reportLimit });

  const pace = paceRoutes({ q, readJson, HttpError, now, limit: paceLimit });
  const foundPlaces = foundPlaceRoutes({ q, HttpError, str, now, maps, resorts, notifyAdmin });
  const problems = problemRoutes({ q, HttpError, readJson, str, now, notifyAdmin, limit: problemLimit, resorts, places: foundPlaces });

  const requests = friendRequestRoutes({
    q, HttpError, readJson, str, now, PIC, social, push, moderation, salt: env.EMAIL_HASH_SALT || '',
    limits: { send: friendRequestLimit, email: emailLookupLimit },
  });

  const messages = messageRoutes({ q, HttpError, readJson, now, push, limit: messageLimit });
  const groupChat = groupChatRoutes({ q, HttpError, readJson, now, push, limit: messageLimit });
  const receipts = receiptRoutes({ q, HttpError, readJson, now });
  const versions = versionRoutes({ q, HttpError, readJson, str, now, push, releaseKey: env.RELEASE_KEY, ...(versionTiming.quiet ? { quiet: versionTiming.quiet } : {}) });

  const groups = groupRoutes({ q, HttpError, readJson, str, now, push, social });
  const reengage = reengageRoutes({ q, HttpError, readJson, str, now, push, ...reengageTiming });
  const areaPoints = maps?.points;
  const conditions = conditionsRoutes({ q, areaPoints, HttpError, readJson, str, now, notifyAdmin, adminKey: env.RELEASE_KEY, resorts, ...conditionsOptions });
  const briefing = briefingRoutes({ q, areaPoints, HttpError, readJson, str, now, push, weather: conditions.weather, ...briefingTiming });

  const closedWays = closedWayRoutes({ q, HttpError, readJson, str, now, adminKey: env.RELEASE_KEY, maps, admins, resorts });
  const foundSlopes = foundSlopeRoutes({ q, HttpError, readJson, str, now, limit: foundLimit, maps, resorts, notifyAdmin });

  // What the resorts themselves say is open.
  const live = liveRoutes({ q, HttpError, readJson, str, now, env, boxes: resortBoxes, maps, resorts, weather: conditions.weather, notifyAdmin, ...liveOptions });

  // The pages under /admin: one part each, and how many things wait on each for a decision (the numbers on the tabs).
  const found = {
    list: async () => ({ ...await foundSlopes.staff.list(), ...await foundPlaces.staff.list() }),
    decide: (b) => (b.place === undefined ? foundSlopes : foundPlaces).staff.decide(b),
    waiting: async () => await foundSlopes.staff.waiting() + await foundPlaces.staff.waiting(),
  };
  const desks = { closed: closedWays.staff, found, webcams: conditions.staff, messages: moderation.staff, problems: problems.staff };
  const overview = overviewReport(q, latestApk);
  const staff = staffRoutes({ HttpError, readJson, verify, client: GOOGLE_WEB_CLIENT, env, parts: {
    events: { role: 'events', handle: eventStaff },
    overview: { role: 'analytics', handle: async (_req, _res, _rest, _email, json) => json(await overview()) },
    analytics: { role: 'analytics', handle: async (_req, _res, _rest, _email, json) => json(await reports(q)) },
    ...Object.fromEntries(Object.entries(desks).map(([name, d]) => [name, { role: 'moderation', handle: desk({ HttpError, readJson }, d) }])),
    waiting: { handle: async (_req, _res, _rest, _email, json, may) => {
      const counts = [...(may.events ? [['events', q("SELECT count(*)::int AS n FROM event_submissions WHERE status = 'new'").then((r) => r.rows[0].n)]] : []),
        ...(may.moderation ? Object.entries(desks).map(([name, d]) => [name, d.waiting()]) : [])];
      json(Object.fromEntries(await Promise.all(counts.map(async ([name, n]) => [name, await n]))));
    } },
  } });

  // Partners, who organize events, at /partners: anyone with a Google account, and only their own events.
  const partners = accountRoutes({ HttpError, readJson, verify, client: GOOGLE_WEB_CLIENT, api: PARTNERS_API, cookieName: PARTNERS_COOKIE, pages: PARTNERS_PAGES,
    roles: () => ({ organizer: true }), parts: { events: { handle: partnerEvents({ ...eventCtx, limit: partnerLimit, admin: eventStaff }) } } });

  const backup = backupRoutes({ q, HttpError, env, raw: RAW, store: backupStore,
    onRecording: (me, day) => badgeStep('day', () => syncBadgeDay(pool, me, day, resortBoxes, now())) });

  const routes = {
    ...sessions.routes,
    ...requests.routes,
    ...backup.routes,
    ...groups.routes,
    ...messages.routes,
    ...groupChat.routes,
    ...receipts.routes,
    ...moderation.routes,
    ...pace.routes,
    ...problems.routes,
    ...dayStarts.routes,
    ...versions.routes,
    ...reengage.routes,
    ...conditions.routes,
    'GET /api/badges': async (_req, me) => badges(pool, me),
    'POST /api/badges/share': async (req, me) => {
      const id = str((await readJson(req)).id, 64);
      if (!id || !await badgeShare(pool, me, id)) throw new HttpError(404, 'unknown_invite');
      return { ok: true };
    },
    'GET /api/founders/progress': async (_req, me) => founderProgress(pool, me),
    ...briefing.routes,
    ...events.routes,
    ...eventPages.routes,
    ...eventForm.routes,
    ...communityRoutes({ q, readJson, HttpError, now, env, notifyAdmin, admins }),
    ...closedWays.routes,
    ...live.routes,
    ...foundSlopes.routes,
    'GET /api/health': async () => ({ ok: true, commit: process.env.GIT_SHA || 'unknown' }),

    /** Someone opened a page of the website. Never an error: nobody waits for it. */
    'POST /api/visit': async (req) => {
      const ip = clientIp(req);
      if (visitLimit(ip)) await countVisit(q, ip, str(req.headers['user-agent'], 300));
      return { ok: true };
    },

    /** Always the newest Android build: a redirect to the APK on the newest published GitHub release. */
    'GET /download/pistio.apk': async (_req, _me, _p, res) => {
      const apk = await latestApk().catch(() => null);
      if (!apk) throw new HttpError(503, 'no_apk');
      res.writeHead(302, { location: apk.url, 'cache-control': 'no-store' });
      res.end();
      return RAW;
    },

    /** What the download button offers: { available, version?, size?, playTest }. */
    'GET /api/android/latest': async () => {
      const apk = await latestApk().catch(() => null);
      // PLAY_TEST_OPEN=1 (Pironman env) shows the Google Play test sign-up on the site. Off until testers
      // can actually install from the closed track; until then Android visitors get the APK only.
      const playTest = process.env.PLAY_TEST_OPEN === '1';
      return apk
        ? { available: true, version: apk.version, size: apk.size, url: '/download/pistio.apk', playTest }
        : { available: false, playTest };
    },

    /**
     * Beta request from the website: { email, name?, platform: 'ios' | 'android' (default ios), website (honeypot, must stay empty), t (ms the
     * form was open) }. Stored, then Bogdan is told so he can add them to TestFlight. Bots get a quiet
     * "ok" so they learn nothing.
     */
    'POST /api/testflight': async (req) => {
      const body = await readJson(req, 4096);
      const ip = clientIp(req);
      if (!testflightLimit(ip)) throw new HttpError(429, 'too_many_requests');
      if (str(body.website) || (typeof body.t === 'number' && body.t < 1500)) return { ok: true };
      const email = str(body.email, 254)?.toLowerCase();
      if (!validEmail(email)) throw new HttpError(400, 'bad_email');
      const name = str(body.name, 80);
      const platform = body.platform === 'android' ? 'android' : 'ios';
      const dup = await q(
        `SELECT 1 FROM testflight_requests
          WHERE lower(email) = $1 AND platform = $2 AND created_at > now() - interval '1 day' LIMIT 1`, [email, platform]);
      const r = await q(
        `INSERT INTO testflight_requests (email, name, ip_hash, user_agent, platform) VALUES ($1, $2, $3, $4, $5)
         RETURNING id, created_at`,
        [email, name, sha256(`testflight:${ip}`), str(req.headers['user-agent'], 300), platform]);
      if (!dup.rowCount) {
        const { id, created_at: createdAt } = r.rows[0];
        // After answering: the visitor shouldn't wait on SMTP.
        setImmediate(() => notifyTestflight({ email, name, platform, createdAt })
          .then((warn) => q('UPDATE testflight_requests SET notified_at = now(), notify_error = $2 WHERE id = $1', [id, warn]))
          .catch((e) => {
            console.error('testflight notify failed:', e.message);
            return q('UPDATE testflight_requests SET notify_error = $2 WHERE id = $1', [id, String(e.message).slice(0, 500)]);
          })
          .catch(() => {}));
      }
      return { ok: true };
    },

    /**
     * Google ID token or Apple identity token in ({ idToken, provider?: 'apple' }), a long-lived
     * Pistio session out (those tokens expire within minutes to an hour).
     */
    'POST /api/session': async (req) => {
      const body = await readJson(req);
      const idToken = str(body.idToken, 4096);
      if (!idToken) throw new HttpError(400, 'no_id_token');
      const provider = body.provider === 'apple' ? 'apple' : 'google';
      return startSession(await verify(idToken, provider), str(body.name, 80));
    },

    /**
     * Sign in with Apple: { identityToken, authorizationCode?, fullName?, email? } -> same answer as
     * /api/session. Apple sends the name only on the very first sign-in, so the app passes it then.
     */
    'POST /api/auth/apple': async (req) => {
      const body = await readJson(req);
      const idToken = str(body.identityToken, 4096);
      if (!idToken) throw new HttpError(400, 'no_id_token');
      const who = await verify(idToken, 'apple');
      const fullName = str(body.fullName, 80);
      const session = await startSession(who, fullName ? fullName.split(/\s+/)[0] : null);
      const code = str(body.authorizationCode, 2048);
      if (code) {
        const refresh = await apple.refreshToken(code);
        if (refresh) await q('UPDATE users SET apple_refresh_token = $2 WHERE id = $1', [who.id, refresh]);
      }
      return session;
    },

    /**
     * Store reviewer sign-in: { email, password } -> same answer as /api/session, for the fixed user
     * review:play. Exactly one account, from PISTIO_REVIEW_EMAIL / PISTIO_REVIEW_PASSWORD; 404 when
     * either is unset. Each sign-in also refreshes two demo friends at Madonna di Campiglio.
     */
    'POST /api/auth/review': async (req) => {
      const cfg = reviewConfig(env);
      if (!cfg) throw new HttpError(404, 'not_found');
      const ip = clientIp(req);
      if (!reviewLimit(ip)) {
        console.log('review sign-in: rate limited', JSON.stringify({ ip }));
        throw new HttpError(429, 'too_many_requests');
      }
      const body = await readJson(req, 4096);
      const email = typeof body.email === 'string' ? body.email.slice(0, 254) : '';
      const ok = reviewCredentialsMatch(cfg, email, typeof body.password === 'string' ? body.password.slice(0, 256) : '');
      console.log('review sign-in:', ok ? 'ok' : 'failed', JSON.stringify({ ip, email: email.trim().toLowerCase() }));
      if (!ok) throw new HttpError(401, 'bad_credentials');
      const session = await startSession(REVIEW_USER, REVIEW_USER.name);
      await seedReviewFriends(q, now());
      return session;
    },

    /**
     * Test accounts for the build Mac (testaccounts.js): { key, slot } -> same answer as /api/session, for
     * `google:pistio-test-<slot>`. 404 unless PISTIO_TEST_KEY is set; only debug app builds call it.
     */
    'POST /api/auth/test': async (req) => {
      const cfg = testConfig(env);
      if (!cfg) throw new HttpError(404, 'not_found');
      const ip = clientIp(req);
      if (!testLimit(ip)) {
        console.log('test sign-in: rate limited', JSON.stringify({ ip }));
        throw new HttpError(429, 'too_many_requests');
      }
      const body = await readJson(req, 4096);
      const ok = testKeyMatches(cfg, typeof body.key === 'string' ? body.key : '');
      const who = testUser(body.slot);
      console.log('test sign-in:', ok && who ? 'ok' : 'failed', JSON.stringify({ ip, slot: who ? body.slot : null }));
      if (!ok) throw new HttpError(401, 'bad_key');
      if (!who) throw new HttpError(400, 'bad_slot');
      return startSession(who, who.name);
    },

    /** The name friends see (the app lets people pick their own). */
    'PUT /api/me': async (req, me) => {
      const body = await readJson(req);
      const name = str(body.name, 80);
      if (!name) throw new HttpError(400, 'no_name');
      await q('UPDATE users SET name = $2, updated_at = now() WHERE id = $1', [me, name]);
      return { ok: true };
    },

    /** Me as friends see me: { id, name, picture? } (picture: an https URL or a /api/photos path). */
    'GET /api/me': async (_req, me) => {
      const r = await q(`SELECT id, name, ${PIC('users')} AS picture, photo_version FROM users WHERE id = $1`, [me]);
      const u = r.rows[0];
      return { id: u.id, name: u.name, picture: u.picture || undefined, customPhoto: u.photo_version !== null };
    },

    /** My own photo instead of Google's: { image: base64 JPEG/PNG, ≤400 KB }. -> { picture } */
    'PUT /api/me/photo': async (req, me) => {
      const b = await readJson(req, MAX_PHOTO * 1.4 + 1024);
      const bytes = typeof b.image === 'string' ? Buffer.from(b.image, 'base64') : null;
      if (!bytes || bytes.length < 100 || bytes.length > MAX_PHOTO) throw new HttpError(400, 'bad_image');
      const type = bytes[0] === 0xff && bytes[1] === 0xd8 ? 'image/jpeg'
        : bytes[0] === 0x89 && bytes[1] === 0x50 ? 'image/png' : null;
      if (!type) throw new HttpError(400, 'bad_image');
      const r = await q(
        `UPDATE users SET photo = $2, photo_type = $3, photo_version = $4, updated_at = now() WHERE id = $1
         RETURNING ${PIC('users')} AS picture`, [me, bytes, type, Date.now()]);
      return { picture: r.rows[0].picture };
    },

    /** Back to the Google photo (or none). */
    'DELETE /api/me/photo': async (_req, me) => {
      const r = await q(
        `UPDATE users SET photo = NULL, photo_type = NULL, photo_version = NULL, updated_at = now() WHERE id = $1
         RETURNING picture`, [me]);
      return { picture: r.rows[0]?.picture || undefined };
    },

    /** An uploaded photo (open: friends' apps load it as an image; the URL changes with each upload). */
    'GET /api/photos/:id': async (_req, _me, params, res) => {
      const r = await q('SELECT photo, photo_type FROM users WHERE id = $1 AND photo IS NOT NULL', [params.id]);
      if (!r.rowCount) throw new HttpError(404, 'no_photo');
      res.writeHead(200, { 'content-type': r.rows[0].photo_type, 'cache-control': 'public, max-age=31536000, immutable',
        'content-length': r.rows[0].photo.length });
      res.end(r.rows[0].photo);
      return RAW;
    },

    /** Removes the account and everything tied to it (friendships, groups, location, invites, logs, lift waits, backed-up ski days). */
    'DELETE /api/me': async (_req, me) => {
      await backup.forget(me);
      await groups.forget(me);
      await forgetTelemetry(q, me);
      await foundSlopes.forget(me);
      await q('UPDATE webcams SET added_by = NULL WHERE added_by = $1', [me]);
      const u = await q('DELETE FROM users WHERE id = $1 RETURNING apple_refresh_token', [me]);
      const refresh = u.rows[0]?.apple_refresh_token;
      if (refresh) await apple.revoke(refresh);
      await q('DELETE FROM ski_groups g WHERE NOT EXISTS (SELECT 1 FROM group_members m WHERE m.group_id = g.id)');
      // After answering: hundreds of days take a while. What fails is tried again daily.
      setImmediate(() => backup.purge().catch((e) => console.error('backup purge', e.message)));
      return { ok: true };
    },

    /** Registers an invite I'm about to send, so only invites I really made can befriend me. */
    'POST /api/invites': async (req, me) => {
      const b = await readJson(req);
      const id = str(b.id, 64);
      const expiresAt = num(b.expiresAt);
      if (!id || !expiresAt) throw new HttpError(400, 'bad_invite');
      const groupId = str(b.groupId, 64);
      // Before anything is stored: an invite into a group works only from someone who is in it.
      const g = groupId ? (await q('SELECT 1 FROM ski_groups WHERE id = $1', [groupId])).rowCount > 0 : false;
      if (g && !(await inGroup(groupId, me))) throw new HttpError(403, 'not_in_group');
      const r = await q(
        `INSERT INTO invites (id, from_id, group_id, group_name, group_expires_at, expires_at)
         VALUES ($1, $2, $3, $4, $5, $6) ON CONFLICT (id) DO NOTHING RETURNING from_id`,
        [id, me, groupId, str(b.groupName, 80), num(b.groupExpiresAt), Math.min(expiresAt, now() + 8 * 86400)]);
      if (!r.rowCount) {
        const ex = await q('SELECT from_id FROM invites WHERE id = $1', [id]);
        if (ex.rows[0]?.from_id !== me) throw new HttpError(409, 'invite_taken');
      }
      if (groupId && !g) {
        const made = await q(`INSERT INTO ski_groups (id, name, owner_id, expires_at, created_at) VALUES ($1, $2, $3, $4, $5) ON CONFLICT DO NOTHING`,
          [groupId, str(b.groupName, 80) || 'Crew', me, num(b.groupExpiresAt), now()]);
        if (made.rowCount) await q('INSERT INTO group_members (group_id, user_id) VALUES ($1, $2) ON CONFLICT DO NOTHING', [groupId, me]);
      }
      return { ok: true };
    },

    'POST /api/invites/:id/accept': async (_req, me, params) => acceptInvite(me, params.id),

    /**
     * The invite page (site/invite.html), for someone without the app: { credential } from Google's sign-in button.
     * Makes their Pistio account and accepts the invite at once, so it isn't lost on the way through the store; the app,
     * signed in with the same Google account, finds the friend already there. No session and no cookie: the page gets
     * only who it was with, never anyone's friends.
     */
    'POST /api/invites/:id/web': async (req, _me, params) => {
      const body = await readJson(req);
      const credential = str(body.credential, 4096);
      if (!credential) throw new HttpError(400, 'no_id_token');
      let who;
      try { who = await verify(credential, 'google'); } catch (e) { throw e instanceof HttpError ? e : new HttpError(401, 'bad_id_token'); }
      await saveUser(who);
      const r = await acceptInvite(who.id, params.id);
      return { joined: r.joined, name: who.name === NO_NAME ? undefined : who.name, friend: r.friend?.name, group: r.group?.name };
    },

    /** Friends, groups, and friend requests waiting for an answer ({ incoming, outgoing }). */
    'GET /api/social': async (req, me) => {
      const chat = new URL(req.url, 'http://x').searchParams.get('chat') === '1';
      const mine = await messages.recent(me);
      const out = {
        ...(await social(me)), ...(await requests.pending(me)), skiing: await dayStarts.notices(me), ...mine, blocked: await moderation.blocked(me),
        // Group chat, what's read and the checkmarks, for the apps that have them (they ask with ?chat=1).
        ...(chat ? { ...(await groupChat.sync(me)), receipts: await receipts.marks(me) } : {}),
      };
      // What this phone now has of what others wrote. Older apps don't show typed or group messages: those don't count.
      const got = [...mine.messages, ...(chat ? [...mine.texts, ...out.groupMessages] : [])].filter((m) => m.fromId !== me).map((m) => m.id);
      await receipts.delivered(me, got);
      return out;
    },

    /**
     * Shake to add a friend, step 1 { lat?, lon?, accuracy? }: waits up to 15 s for others shaking
     * nearby, on any platform. -> { people: [{ id, name, picture? }] }
     */
    'POST /api/shake': async (req, me) => {
      const b = await readJson(req);
      const lat = num(b.lat); const lon = num(b.lon);
      const pos = lat !== null && lon !== null && Math.abs(lat) <= 90 && Math.abs(lon) <= 180
        ? { lat, lon, acc: Math.max(0, Math.min(num(b.accuracy) ?? 0, 1000)) } : {};
      // People I'm already friends with never match me (we'd just see each other again), nor do blocked ones.
      const fr = await q(`SELECT friend_id FROM friendships WHERE user_id = $1 UNION SELECT blocked_id FROM blocks WHERE user_id = $1
                          UNION SELECT user_id FROM blocks WHERE blocked_id = $1`, [me]);
      const asked = now();
      const ids = await shakes.shake(me, pos, new Set(fr.rows.map((r) => r.friend_id)));
      // Whether it worked, never where: a shake that finds nobody leaves no other trace.
      logShake(me, asked, 'shake', { found: ids.length, position: 'lat' in pos, waited_s: Math.round((now() - asked) * 10) / 10 });
      if (!ids.length) return { people: [] };
      const r = await q(`SELECT id, name, ${PIC('users')} AS picture FROM users WHERE id = ANY($1)`, [ids]);
      return { people: ids.map((id) => r.rows.find((u) => u.id === id)).filter(Boolean)
        .map((u) => ({ id: u.id, name: u.name, picture: u.picture || undefined })) };
    },

    /**
     * Step 2 { id }: I confirmed this person. Waits up to 30 s for them to confirm me too; only then
     * are we friends (both ways). -> { matched: false } or { matched: true, joined, friend, friends, groups }
     */
    'POST /api/shake/pick': async (req, me) => {
      const b = await readJson(req);
      const them = str(b.id, 200);
      if (!them) throw new HttpError(400, 'no_id');
      let mutual;
      const asked = now();
      try { mutual = await shakes.pick(me, them); } catch { throw new HttpError(409, 'not_shaken'); }
      logShake(me, asked, 'shake_pick', { matched: mutual, waited_s: Math.round((now() - asked) * 10) / 10 });
      if (!mutual) return { matched: false };
      // Both phones get here at the same moment. Insert the two rows in the same order on both sides
      // (smaller id first), or the two inserts lock each other (deadlock) and one phone gets an error.
      const [lo, hi] = me < them ? [me, them] : [them, me];
      const insert = () => q(
        `INSERT INTO friendships (user_id, friend_id, since, via_invite)
         VALUES ($1, $2, $3, 'shake'), ($2, $1, $3, 'shake') ON CONFLICT DO NOTHING`, [lo, hi, now()]);
      let made;
      try { made = await insert(); } catch (e) { if (e?.code !== '40P01') throw e; made = await insert(); }
      const u = await q(`SELECT id, name, ${PIC('users')} AS picture FROM users WHERE id = $1`, [them]);
      if (!u.rowCount) return { matched: false };
      return {
        matched: true, joined: made.rowCount > 0,
        friend: { id: u.rows[0].id, name: u.rows[0].name, picture: u.rows[0].picture || undefined },
        ...(await social(me)),
      };
    },

    /**
     * A ski area's map data: { id, name, bbox: [minLat, minLon, maxLat, maxLon], query? } -> the raw
     * Overpass JSON the apps would get from a public mirror. The query is built here from bbox (the
     * client's is ignored), cached 7 days, then served stale while it refreshes. Catalog areas come from the
     * published files (maps.js), which newer apps read directly.
     */
    'POST /api/area': async (req, _me, _params, res) => {
      const b = await readJson(req);
      const box = validBox(b.bbox);
      if (!box) throw new HttpError(400, 'bad_bbox');
      const ip = clientIp(req);
      if (!areaLimit(ip)) throw new HttpError(429, 'slow_down');
      try {
        const file = await maps?.get(box);
        if (file) { sendRaw(req, res, file, { 'x-pistio-cache': 'file' }); return RAW; }
        if (overpass.has && !(await overpass.has(box))) {
          if (!areaFetchLimit(ip) || !areaFetchTotal('all')) throw new HttpError(429, 'slow_down');
          setImmediate(() => overpass.prune().catch((e) => console.error('area cleanup', e.message)));
        }
        const { body, cache } = await overpass.area(box);
        sendRaw(req, res, body, { 'x-pistio-cache': cache });
        return RAW;
      } catch (e) {
        if (e instanceof HttpError) throw e;
        console.error('area', str(b.id, 80), e.message);
        throw new HttpError(502, 'overpass_unavailable');
      }
    },

    'DELETE /api/friends/:id': async (_req, me, params) => {
      await q('DELETE FROM friendships WHERE (user_id = $1 AND friend_id = $2) OR (user_id = $2 AND friend_id = $1)',
        [me, params.id]);
      return { ok: true };
    },

    /** Lift waits my phone measured from my track: {area, samples: [{liftId, wait, measuredAt}]}. */
    'POST /api/queues': async (req, me) => {
      if (!queueLimit(me)) throw new HttpError(429, 'slow_down');
      const { area, samples } = cleanSamples(await readJson(req), now());
      if (!area) throw new HttpError(400, 'no_area');
      // Store reviewers and test accounts never feed the waits real skiers see.
      if (!samples.length || isSandbox(me)) return { ok: true, stored: 0 };
      // The crowd's usual ride per lift, to judge rides sent without the lift's length (apps before build 12).
      const t = now();
      const hist = await q('SELECT lift_id, ride_s, measured_at FROM queue_samples WHERE area = $1 AND lift_id = ANY($2) AND ride_s IS NOT NULL AND measured_at > $3',
        [area, [...new Set(samples.map((x) => x.liftId))], t - HISTORY_DAYS * 86400]);
      const typical = liftRides(hist.rows, t, TYPICAL_RIDE_SAMPLES);
      let stored = 0, longer = 0;
      for (const x of samples) {
        const ride = plausibleRide(x.ride, x.liftLength, typical[x.liftId]);
        // Each measurement once: older apps send it again on every launch. The first copy stays; a re-send only
        // brings a longer plausible ride (the first was sent mid-ride).
        const r = await q(`INSERT INTO queue_samples (area, lift_id, wait_s, measured_at, user_id, ride_s, slot, day_type)
          VALUES ($1, $2, $3, $4, $5, $6, $7, $8) ON CONFLICT DO NOTHING`,
          [area, x.liftId, x.wait, x.measuredAt, me, ride, x.slot, x.dayType]);
        if (r.rowCount) stored++;
        else if (ride != null) {
          const u = await q('UPDATE queue_samples SET ride_s = $4 WHERE user_id = $1 AND lift_id = $2 AND measured_at = $3 AND (ride_s IS NULL OR ride_s < $4)',
            [me, x.liftId, x.measuredAt, ride]);
          longer += u.rowCount;
        }
      }
      if (stored || longer) queues.forget(area);
      await openRidden(q, area, me, samples);
      await live.ridden(area, samples);
      return { ok: true, stored };
    },

    /**
     * At a ski area: live waits (last half hour), usual waits by time of day, median ride times per lift, and
     * today: how busy today is against usual (factor, per lift too) and the usual waits × that for the rest of today.
     * The same for everyone there, so it's worked out once a minute per area, and again when a new wait comes in.
     */
    'GET /api/queues': async (req) => {
      const area = str(new URL(req.url, 'http://x').searchParams.get('area'), 80);
      if (!area) throw new HttpError(400, 'no_area');
      return queues.get(area);
    },

    /**
     * Diagnostic logs from the apps, in batches. Works before sign-in too (the token is optional);
     * rate-limited per account (or address) and capped in size.
     */
    'POST /api/logs': async (req) => {
      let me = null;
      if ((req.headers.authorization || '').startsWith('Bearer ')) me = await auth(req).catch(() => null);
      // Without an account the limit goes by address: the device id is whatever the phone says it is.
      if (!logLimit(me || `ip:${clientIp(req)}`)) throw new HttpError(429, 'slow_down');
      const events = cleanLogs(await readJson(req, 256 * 1024), now());
      const bytes = events.reduce((n, e) => n + 200 + (e.data?.length || 0), 0);
      if (!(me ? logBudget(me, bytes) : anonLogBudget('all', bytes))) throw new HttpError(429, 'slow_down');
      let stored = 0;
      for (const e of events) {
        // An event this device already sent (same id) is skipped: the apps may resend after a lost reply.
        const r = await q(
          `INSERT INTO logs (ts, user_id, device_id, platform, app_version, build, level, category, event, area, data, event_id)
           VALUES (to_timestamp($1), $2, $3, $4, $5, $6, $7, $8, $9, $10, $11::jsonb, $12)
           ON CONFLICT (device_id, event_id) WHERE event_id IS NOT NULL DO NOTHING`,
          [e.ts, me, e.device, e.platform, e.appVersion, e.build, e.level, e.category, e.event, e.area, e.data, e.id]);
        stored += r.rowCount ?? 0;
      }
      return { ok: true, stored, received: events.length };
    },

    /**
     * My latest position, or `paused: true` when I've turned sharing off. `at` is when the fix was taken (a phone
     * that was offline sends its latest one late); an older fix than the one stored is ignored. `heading`
     * ({ name, lat, lon, kind?, ref?, etaAt? }) is where I'm navigating to; null or missing clears it.
     *
     * Apps send it live only from inside a ski area and only when a friend or group-mate could see it. With nobody
     * to see it they send one position per ski day, for the visit noted below. `away: true` (no position) says I've
     * left the ski area: the position is dropped, so I and my friends there stop seeing each other. updated_at stays,
     * so a fix taken before I left can't bring it back as new.
     */
    'PUT /api/location': async (req, me) => {
      const b = await readJson(req);
      if (b.away === true) {
        await q(`UPDATE locations SET lat = 0, lon = 0, alt = NULL, area = NULL, way = NULL, heading = NULL, still_since = NULL, seen_at = NULL
                  WHERE user_id = $1`, [me]);
        return { ok: true };
      }
      const paused = b.paused === true;
      const lat = num(b.lat), lon = num(b.lon);
      const t = now();
      if (paused) {
        await q(
          `INSERT INTO locations (user_id, lat, lon, paused, updated_at) VALUES ($1, 0, 0, true, $2)
           ON CONFLICT (user_id) DO UPDATE SET paused = true, heading = NULL, seen_at = NULL, updated_at = EXCLUDED.updated_at`, [me, t]);
        return { ok: true };
      }
      if (lat === null || lon === null || Math.abs(lat) > 90 || Math.abs(lon) > 180) throw new HttpError(400, 'bad_location');
      const battery = num(b.battery);
      const at = fixTime(b.at, t, LOCATION_MAX_AGE_S);
      const heading = cleanHeading(b.heading, t);
      // One place too many for a day (places.js): my friends still get the position, but it opens no ski area to me.
      const here = places(me, { lat, lon });
      // When my ski day started (sent while recording): a new one tells friends at the same area.
      const before = (await q('SELECT day_start, lat, lon, activity, paused, still_since FROM locations WHERE user_id = $1', [me])).rows[0];
      const prev = before?.day_start ?? null;
      const dayStart = num(b.dayStart);
      // Standing still since when (a stop on a slope for minutes: "You OK?" on friends' phones).
      const still = stillSince(before, { lat, lon, activity: str(b.activity, 20), at });
      const r = await q(
        `INSERT INTO locations (user_id, lat, lon, alt, activity, way, battery, paused, updated_at, area, heading, charging, day_start, still_since)
         VALUES ($1, $2, $3, $4, $5, $6, $7, false, $8, $9, $10::jsonb, $11, $12, $13)
         ON CONFLICT (user_id) DO UPDATE SET lat = EXCLUDED.lat, lon = EXCLUDED.lon, alt = EXCLUDED.alt,
           activity = EXCLUDED.activity, way = EXCLUDED.way, battery = EXCLUDED.battery, paused = false,
           updated_at = EXCLUDED.updated_at, area = EXCLUDED.area, heading = EXCLUDED.heading, charging = EXCLUDED.charging,
           day_start = COALESCE(EXCLUDED.day_start, locations.day_start), still_since = EXCLUDED.still_since
         WHERE locations.updated_at <= EXCLUDED.updated_at`,
        [me, lat, lon, num(b.alt), str(b.activity, 20), str(b.way, 120),
          battery === null ? null : Math.max(0, Math.min(100, Math.round(battery))), at, here ? str(b.area, 80) : null,
          heading ? JSON.stringify(heading) : null, typeof b.charging === 'boolean' ? b.charging : null, dayStart, still]);
      await dayStarts.located(me, b, prev, t);
      if (here && r.rowCount > 0 && dayStart !== null) await reengage.visited(me, b, at);
      return { ok: true, stored: r.rowCount > 0 };
    },

    /**
     * Just arrived at a ski area ({ area, lat, lon }): which friends are skiing here right now, so the phone can
     * say "Bogdan is also skiing here" next to its own "Welcome to Sinaia". Only friends really skiing (a fix in the
     * last 15 minutes, not paused, a day started) at the same area. My place is used for the check only, never stored.
     */
    'POST /api/arrival': async (req, me) => {
      const b = await readJson(req);
      const lat = num(b.lat), lon = num(b.lon);
      if (lat === null || lon === null || Math.abs(lat) > 90 || Math.abs(lon) > 180) throw new HttpError(400, 'bad_location');
      const mine = { lat, lon, area: str(b.area, 80) };
      if (!places(me, mine)) return { skiing: [] };
      const t = now();
      const r = await q(
        `SELECT u.id, u.name, l.lat, l.lon, l.area, l.day_start FROM friendships f
           JOIN locations l ON l.user_id = f.friend_id JOIN users u ON u.id = f.friend_id
          WHERE f.user_id = $1 AND l.updated_at > $2 AND NOT l.paused AND l.day_start IS NOT NULL
          ORDER BY l.day_start`, [me, t - ACTIVE_S]);
      return { skiing: r.rows.filter((l) => sameArea(mine, l, SAME_AREA_M)).map((l) => ({ id: l.id, name: l.name, since: l.day_start })) };
    },

    /**
     * Where my friends (and people in a group with me) are: only them, only recent, and only those at the same ski area as me
     * right now (same area id when both apps send one, otherwise within 25 km). Someone at home
     * never sees friends on the slopes, and the other way round. "Location paused" follows the
     * same rule, by the last place they shared. `skiing: true` marks friends recording a day now.
     *
     * Before my own day starts my last shared position is old (it's only sent while recording), so
     * the app may say where it is now: ?lat=&lon=&area=. It's used for the same-area check only, never
     * stored or shown to anyone, and not when I've paused sharing: no sharing, no friends.
     *
     * The phone's word is all there is for where it is, so it gets a few places a day (places.js), and until I
     * share a position at the ski area myself I see friends' last hours there, not their whole day.
     *
     * ?live=1: a day is being recorded and shared live, and this call is also a sign of life. A phone on a hut's table
     * has no new fix for an hour, so its position (`updatedAt`) is old, but friends read "last seen 1 min ago"
     * (`seenAt`, only when newer). It never makes a position newer: who sees whom, `skiing` and everything else
     * goes by the fix. Nothing is noted without a position friends can see now (paused, left the area).
     */
    'GET /api/locations': async (req, me) => {
      const t = now();
      const stored = (await q('SELECT lat, lon, area, paused, updated_at FROM locations WHERE user_id = $1', [me])).rows[0];
      const params = new URL(req.url, 'http://x').searchParams;
      if (params.get('live') === '1') {
        await q(`UPDATE locations SET seen_at = $2 WHERE user_id = $1 AND NOT paused AND NOT (lat = 0 AND lon = 0)
                    AND updated_at >= $3 AND (seen_at IS NULL OR seen_at < $4)`, [me, t, t - LOCATION_MAX_AGE_S, t - CHECK_IN_EVERY_S]);
      }
      const here = placeFrom(params);
      const mine = stored?.paused ? null
        : here ?? (stored && stored.updated_at >= t - LOCATION_MAX_AGE_S ? stored : null);
      if (!mine || (mine.lat === 0 && mine.lon === 0) || !places(me, mine)) return { friends: [] };
      const sharing = stored && stored.updated_at >= t - LOCATION_MAX_AGE_S && sameArea(mine, stored, SAME_AREA_M);
      const r = await q(
        `SELECT u.id, u.name, l.lat, l.lon, l.alt, l.activity, l.way, l.battery, l.paused, l.updated_at, l.area, l.heading, l.charging, l.still_since, l.seen_at,
                EXISTS (SELECT 1 FROM friendships f WHERE f.user_id = $1 AND f.friend_id = p.id) AS friend
           FROM (SELECT friend_id AS id FROM friendships WHERE user_id = $1
                 UNION
                 SELECT m2.user_id FROM group_members m JOIN group_members m2 ON m2.group_id = m.group_id
                   JOIN ski_groups g ON g.id = m.group_id
                  WHERE m.user_id = $1 AND m2.user_id <> $1 AND ${ACTIVE('g', '$3')}) p
           JOIN locations l ON l.user_id = p.id JOIN users u ON u.id = p.id
          WHERE l.updated_at > $2 AND ${NOT_BLOCKED('$1', 'p.id')}`, [me, t - (sharing ? LOCATION_MAX_AGE_S : LOOKING_MAX_AGE_S), t]);
      return {
        friends: r.rows.filter((l) => sameArea(mine, l, SAME_AREA_M)).map((l) => (l.paused
          ? { id: l.id, name: l.name, paused: true, skiing: false, updatedAt: l.updated_at, friend: l.friend }
          : {
            id: l.id, name: l.name, friend: l.friend, lat: l.lat, lon: l.lon, alt: l.alt ?? undefined, activity: l.activity || undefined,
            way: l.way || undefined, battery: l.battery ?? undefined, paused: false,
            skiing: l.updated_at >= t - SKIING_WINDOW_S, updatedAt: l.updated_at,
            seenAt: l.seen_at > l.updated_at ? l.seen_at : undefined,
            heading: l.heading || undefined, charging: l.charging ?? undefined, stillSince: l.still_since ?? undefined,
          })),
      };
    },

    // --- Share a ride (see rideshare.js) ---------------------------------------------------------

    /**
     * I'm navigating somewhere and share it: { destination: { lat, lon, name, kind?, ref? }, area? }.
     * Ends any share of mine still going (one at a time). Friends live at the same ski area see it
     * until I arrive, stop, or 30 minutes pass. -> { share } (with followers: [])
     */
    'POST /api/shares': async (req, me) => {
      const b = await readJson(req);
      const destination = cleanDestination(b.destination);
      if (!destination) throw new HttpError(400, 'bad_destination');
      const t = now();
      const loc = (await q('SELECT area FROM locations WHERE user_id = $1', [me])).rows[0];
      const area = str(b.area, 80) || loc?.area || null;
      await q('UPDATE ride_shares SET ended = true, ended_at = $2 WHERE owner_id = $1 AND NOT ended', [me, t]);
      const id = crypto.randomUUID();
      const r = await q(
        `INSERT INTO ride_shares (id, owner_id, area, destination, created_at, ends_at) VALUES ($1, $2, $3, $4::jsonb, $5, $6)
         RETURNING *`, [id, me, area, JSON.stringify(destination), t, t + SHARE_TTL_S]);
      return { share: shareJson(r.rows[0], { owner: await person(me), followers: [], t }) };
    },

    /**
     * Shares from my friends that I can follow now (live at my ski area, under the live-location
     * rules), plus the ones I follow (as `ended: true` for a while after they end), and my own live
     * share with its followers. -> { shares: [...], mine: share | null }
     */
    'GET /api/shares': async (_req, me) => {
      const t = now();
      const r = await q(
        `SELECT s.*, u.name AS owner_name, ${PIC('u')} AS owner_picture,
                l.lat, l.lon, l.area AS loc_area, l.paused, l.updated_at,
                EXISTS (SELECT 1 FROM ride_share_followers f WHERE f.share_id = s.id AND f.user_id = $1) AS following,
                (SELECT count(*)::int FROM ride_share_followers f WHERE f.share_id = s.id) AS follower_count
           FROM ride_shares s
           JOIN friendships fr ON fr.user_id = $1 AND fr.friend_id = s.owner_id
           JOIN users u ON u.id = s.owner_id
           LEFT JOIN locations l ON l.user_id = s.owner_id
          WHERE (NOT s.ended AND s.ends_at > $2)
             OR (COALESCE(s.ended_at, s.ends_at) > $2 - $3
                 AND EXISTS (SELECT 1 FROM ride_share_followers f WHERE f.share_id = s.id AND f.user_id = $1))
          ORDER BY s.created_at DESC`, [me, t, ENDED_GRACE_S]);
      const viewerLoc = r.rowCount ? (await q('SELECT lat, lon, area, paused, updated_at FROM locations WHERE user_id = $1', [me])).rows[0] : null;
      const here = viewerLoc && !(viewerLoc.lat === 0 && viewerLoc.lon === 0) && places(me, viewerLoc);
      const shares = r.rows.filter((s) => sameWorld(me, s.owner_id) && (s.following || here && visibleShare({
        viewerId: me, viewerLoc, ownerId: s.owner_id,
        ownerLoc: s.updated_at == null ? null : { lat: s.lat, lon: s.lon, area: s.loc_area, paused: s.paused, updated_at: s.updated_at },
        share: s, t, maxAgeS: LOCATION_MAX_AGE_S, maxM: SAME_AREA_M,
      }))).map((s) => shareJson(s, {
        owner: { id: s.owner_id, name: s.owner_name, picture: s.owner_picture || undefined },
        following: s.following, followerCount: s.follower_count, t,
      }));
      return { shares, mine: await myShare(me, t) };
    },

    /** I follow a friend's live share (and stop following any other). -> { share } */
    'POST /api/shares/:id/follow': async (_req, me, params) => {
      const t = now();
      const s = (await q(
        `SELECT s.*, u.name AS owner_name, ${PIC('u')} AS owner_picture, l.lat, l.lon, l.area AS loc_area, l.paused, l.updated_at
           FROM ride_shares s JOIN users u ON u.id = s.owner_id
           JOIN friendships fr ON fr.user_id = $2 AND fr.friend_id = s.owner_id
           LEFT JOIN locations l ON l.user_id = s.owner_id
          WHERE s.id = $1`, [params.id, me])).rows[0];
      if (!s || !sameWorld(me, s.owner_id)) throw new HttpError(404, 'unknown_share');
      if (!isLive(s, t)) throw new HttpError(410, 'ended');
      const viewerLoc = (await q('SELECT lat, lon, area, paused, updated_at FROM locations WHERE user_id = $1', [me])).rows[0];
      const ok = viewerLoc && places(me, viewerLoc) && visibleShare({ viewerId: me, viewerLoc, ownerId: s.owner_id,
        ownerLoc: s.updated_at == null ? null : { lat: s.lat, lon: s.lon, area: s.loc_area, paused: s.paused, updated_at: s.updated_at },
        share: s, t, maxAgeS: LOCATION_MAX_AGE_S, maxM: SAME_AREA_M });
      if (!ok) throw new HttpError(404, 'unknown_share');
      await q('DELETE FROM ride_share_followers WHERE user_id = $1 AND share_id <> $2', [me, s.id]);
      await q('INSERT INTO ride_share_followers (share_id, user_id, since) VALUES ($1, $2, $3) ON CONFLICT DO NOTHING', [s.id, me, t]);
      const n = (await q('SELECT count(*)::int AS n FROM ride_share_followers WHERE share_id = $1', [s.id])).rows[0].n;
      return { share: shareJson(s, { owner: { id: s.owner_id, name: s.owner_name, picture: s.owner_picture || undefined },
        following: true, followerCount: n, t }) };
    },

    /** I stop following (closed my route, or picked another). */
    'DELETE /api/shares/:id/follow': async (_req, me, params) => {
      await q('DELETE FROM ride_share_followers WHERE share_id = $1 AND user_id = $2', [params.id, me]);
      return { ok: true };
    },

    /** The sharer arrived or stopped navigating. Only the sharer can end it. */
    'POST /api/shares/:id/end': async (_req, me, params) => {
      const r = await q('UPDATE ride_shares SET ended = true, ended_at = COALESCE(ended_at, $3) WHERE id = $1 AND owner_id = $2 RETURNING id',
        [params.id, me, now()]);
      if (!r.rowCount) throw new HttpError(404, 'unknown_share');
      return { ok: true };
    },

  };

  async function inGroup(groupId, user) {
    return (await q('SELECT 1 FROM group_members WHERE group_id = $1 AND user_id = $2', [groupId, user])).rowCount > 0;
  }

  async function person(id) {
    const u = (await q(`SELECT id, name, ${PIC('users')} AS picture FROM users WHERE id = $1`, [id])).rows[0];
    return { id: u.id, name: u.name, picture: u.picture || undefined };
  }

  /** Followers of my share, oldest first. Never someone from the other world (review vs real). */
  async function followersOf(shareId, me) {
    const r = await q(
      `SELECT u.id, u.name, ${PIC('u')} AS picture FROM ride_share_followers f JOIN users u ON u.id = f.user_id
        WHERE f.share_id = $1 ORDER BY f.since`, [shareId]);
    return r.rows.filter((u) => sameWorld(me, u.id)).map((u) => ({ id: u.id, name: u.name, picture: u.picture || undefined }));
  }

  async function myShare(me, t) {
    const r = await q('SELECT * FROM ride_shares WHERE owner_id = $1 AND NOT ended AND ends_at > $2 ORDER BY created_at DESC LIMIT 1', [me, t]);
    if (!r.rowCount) return null;
    return shareJson(r.rows[0], { owner: await person(me), followers: await followersOf(r.rows[0].id, me), t });
  }

  const compiled = Object.entries(routes).map(([key, handler]) => {
    const [method, path] = key.split(' ');
    const names = [];
    const re = new RegExp('^' + path.replace(/:(\w+)/g, (_, n) => { names.push(n); return '([^/]+)'; }) + '$');
    return { method, re, names, handler, open: ['GET /api/health', 'POST /api/visit', 'POST /api/invites/:id/web', 'GET /download/pistio.apk', 'GET /api/android/latest', 'POST /api/testflight', 'POST /api/session', 'POST /api/auth/apple', 'POST /api/auth/review', 'POST /api/auth/test', 'POST /api/area', 'GET /api/photos/:id', 'POST /api/logs', 'GET /api/app/latest', 'POST /api/app/builds', 'PUT /api/webcams/:id',
      'GET /api/message-reports/:id', 'PUT /api/message-reports/:id', 'GET /api/closed-ways', 'PUT /api/closed-ways/:id'].includes(key) || events.open.has(key) || live.open.has(key) || eventPages.open.has(key) || eventForm.open.has(key) };
  });

  // Starts waiting for their batch go out once due: a cheap server-side sweep (phones don't poll).
  if (dayStartTiming.sweepMs !== 0) {
    setInterval(() => dayStarts.flush().catch((e) => console.error('day start sweep:', e.message)), dayStartTiming.sweepMs || 60000).unref();
  }
  // Group notices: batched, held while on a run; same cadence as day starts.
  if (dayStartTiming.sweepMs !== 0) {
    setInterval(() => groups.flush().catch((e) => console.error('group sweep:', e.message)), dayStartTiming.sweepMs || 60000).unref();
  }
  // Season openings every 30 minutes, fresh snow once each morning (Open-Meteo: one call per recently skied area).
  if (reengageTiming.sweepMs !== 0) {
    setInterval(() => reengage.seasons().catch((e) => console.error('season sweep:', e.message)), reengageTiming.sweepMs || 30 * 60000).unref();
    let snowDay = '';
    setInterval(() => {
      const d = new Date(now() * 1000);
      if (d.getUTCHours() < 7 || d.toISOString().slice(0, 10) === snowDay) return;
      snowDay = d.toISOString().slice(0, 10);
      reengage.snow().catch((e) => console.error('snow sweep:', e.message));
    }, reengageTiming.sweepMs || 30 * 60000).unref();
  }
  // The 7 AM weather briefing: a look every minute at who is staying at a ski area where it's 7:00 (phones don't poll).
  if (briefingTiming.sweepMs !== 0) {
    setInterval(() => briefing.flush().catch((e) => console.error('briefing sweep:', e.message)), briefingTiming.sweepMs || 60000).unref();
  }
  // Resorts' live boards, while skiers are there.
  if (liveOptions.sweepMs !== 0) {
    setInterval(() => live.tick().catch((e) => console.error('live sweep:', e.message)), liveOptions.sweepMs || 60000).unref();
  }
  // Events: what's new, changed or about to start.
  if (eventOptions.sweepMs !== 0) {
    setInterval(() => events.flush().catch((e) => console.error('event sweep:', e.message)), eventOptions.sweepMs || 5 * 60000).unref();
  }
  // Update pushes: a sweep every 10 minutes (phones never poll; they ask once when opened).
  if (versionTiming.sweepMs !== 0) {
    setInterval(() => versions.flush().catch((e) => console.error('update sweep:', e.message)), versionTiming.sweepMs || 600000).unref();
  }
  const handle = async function handle(req, res) {
    const url = new URL(req.url, 'http://x');
    const path = url.pathname;
    try {
      if (req.method === 'GET' && path === '/.well-known/apple-app-site-association') return send(res, 200, AASA);
      if (req.method === 'GET' && path === '/.well-known/assetlinks.json') return send(res, 200, ASSETLINKS);
      if (await staff(req, res, path) || await partners(req, res, path)) return undefined;
      for (const r of compiled) {
        const m = r.re.exec(path);
        if (!m) continue;
        if (r.method !== req.method) continue;
        const params = Object.fromEntries(r.names.map((n, i) => [n, decodeURIComponent(m[i + 1])]));
        const me = r.open ? null : await auth(req);
        const out = await r.handler(req, me, params, res);
        if (out === RAW) return undefined;
        return send(res, 200, out);
      }
      return send(res, 404, { error: 'not_found' });
    } catch (e) {
      if (e instanceof HttpError) return send(res, e.status, { error: e.code });
      console.error(req.method, path, e);
      return send(res, 500, { error: 'server_error' });
    }
  };
  handle.sessions = sessions;
  handle.foundSlopes = foundSlopes;
  handle.foundPlaces = foundPlaces;
  handle.dayStarts = dayStarts;
  handle.versions = versions;
  handle.moderation = moderation;
  handle.pace = pace;
  handle.problems = problems;
  handle.groups = groups;
  handle.groupChat = groupChat;
  handle.receipts = receipts;
  handle.reengage = reengage;
  handle.conditions = conditions;
  handle.briefing = briefing;
  handle.live = live;
  handle.backup = backup;
  handle.events = events; handle.eventForm = eventForm;
  return handle;
}

// --- Start ----------------------------------------------------------------------------------------

export async function migrate(pool) {
  await pool.query(SCHEMA); await pool.query(OVERPASS_SCHEMA); await pool.query(TESTFLIGHT_SCHEMA);
  await pool.query(FOUNDER_SCHEMA);
  await pool.query(COMMUNITY_SCHEMA);
  await pool.query(REACTIVATION_SCHEMA);
  await pool.query(TELEMETRY_SCHEMA); await pool.query(RIDESHARE_SCHEMA);
  await pool.query(FRIEND_REQUEST_SCHEMA); await pool.query(PUSH_SCHEMA); await pool.query(DAY_START_SCHEMA);
  await pool.query(MESSAGE_SCHEMA); await pool.query(VERSION_SCHEMA); await pool.query(GROUP_SCHEMA);
  await pool.query(REENGAGE_SCHEMA); await pool.query(CONDITIONS_SCHEMA); await pool.query(BRIEFING_SCHEMA); await pool.query(LIVE_SCHEMA);
  await pool.query(MODERATION_SCHEMA); await pool.query(PROBLEM_SCHEMA); await pool.query(PACE_SCHEMA); await pool.query(GROUP_CHAT_SCHEMA); await pool.query(RECEIPT_SCHEMA);
  await pool.query(BACKUP_SCHEMA); await pool.query(MAPS_SCHEMA); await pool.query(POINTS_SCHEMA);
  await pool.query(EVENTS_SCHEMA); await pool.query(SUBMISSIONS_SCHEMA);
  await pool.query(VISITS_SCHEMA); await pool.query(OVERVIEW_SCHEMA); // last: its view reads the other tables
}

if (process.argv[1] && import.meta.url === new URL(`file://${process.argv[1]}`).href) {
  const port = Number(process.env.PORT || 80);
  let handle, pool = null;
  if (process.env.DATABASE_URL) {
    pool = new pg.Pool({ connectionString: process.env.DATABASE_URL, max: 5 });
    // An idle client whose connection drops (Postgres restarted) emits 'error' on the pool; without a
    // listener that kills the process. The pool replaces the client on the next query.
    pool.on('error', (e) => console.error('pg pool:', e.message));
    await migrate(pool);
    const overpass = createOverpass({ pool });
    // Every catalog ski area as a file in the public maps bucket: published once, then kept fresh (checked daily).
    let maps = null;
    const resortBoxes = new Map(Object.entries(PRESETS));
    try {
      const store = createMapStore(process.env);
      const areas = mapAreas(readFileSync(new URL('./skiareas.tsv', import.meta.url), 'utf8'));
      for (const area of areas) resortBoxes.set(area.id, area.box);
      if (store) maps = createMaps({ pool, overpass, store, areas });
      else console.log('maps: no bucket configured');
    } catch (e) { console.error('maps:', e.message); }
    // In the image next to this file, in the repo next to server/.
    const connectors = loadConnectors([new URL('./live-status/resorts', import.meta.url), new URL('../live-status/resorts', import.meta.url)].map((u) => fileURLToPath(u)).find((d) => existsSync(d)));
    handle = createApp({ pool, overpass, maps, resortBoxes, liveOptions: { connectors } });
    // Keep the areas outside the catalog that people open warm (and the presets, without the bucket): now and daily.
    const warm = () => overpass.warm({ presets: !maps }).then(() => overpass.prune()).catch(() => {});
    warm(); setInterval(warm, 24 * 3600 * 1000).unref();
    if (maps) {
      const publish = () => maps.run().catch((e) => console.error('maps:', e.message));
      setTimeout(publish, 60_000).unref();
      const closed = maps.dropClosed().catch((e) => console.error('maps: closed ways', e.message));
      const points = () => maps.fillPoints().catch((e) => console.error('maps: points', e.message))
        .then(() => maps.fillHeights()).catch((e) => console.error('maps: heights', e.message));
      // One after the other: both rewrite the published files.
      setTimeout(() => closed.then(points), 5_000).unref();
      setInterval(points, 24 * 3600 * 1000).unref();
      setInterval(publish, 24 * 3600 * 1000).unref();
    }
    // Beta sign-ups are kept at most 12 months (privacy policy, section 12).
    const purge = () => pool.query(`DELETE FROM testflight_requests WHERE created_at < now() - interval '12 months'`).catch(() => {});
    purge(); setInterval(purge, 24 * 3600 * 1000).unref();
    // Refresh completed UTC days at startup and shortly after each UTC midnight.
    const refreshMetrics = async () => {
      try { await rollup(pool); }
      catch (e) { console.error('reactivation:', e.message); }
      try { await forgetVisitors((text, params) => pool.query(text, params)); await overviewRollup(pool); }
      catch (e) { console.error('overview:', e.message); }
      const next = new Date();
      next.setUTCHours(24, 5, 0, 0);
      setTimeout(refreshMetrics, next.getTime() - Date.now()).unref();
    };
    void refreshMetrics();
    // Diagnostic logs 14 days, raw lift-queue samples 120 days, a last shared position 2 days.
    const cleanup = () => purgeTelemetry((text, params) => pool.query(text, params))
      .then(() => pool.query(`UPDATE locations SET lat = 0, lon = 0, alt = NULL, way = NULL, heading = NULL, still_since = NULL, seen_at = NULL
        WHERE updated_at < $1 AND NOT (lat = 0 AND lon = 0)`, [Date.now() / 1000 - 2 * 86400]))
      .catch((e) => console.error('telemetry cleanup:', e.message));
    cleanup(); setInterval(cleanup, 24 * 3600 * 1000).unref();
    // Shared rides (and who followed them) are kept two days after they end.
    const purgeShares = () => pool.query('DELETE FROM ride_shares WHERE COALESCE(ended_at, ends_at) < $1',
      [Date.now() / 1000 - SHARE_RETENTION_S]).catch(() => {});
    purgeShares(); setInterval(purgeShares, 6 * 3600 * 1000).unref();
    // Messages, one-to-one and in groups, are kept 14 days.
    const purgeMessages = () => Promise.all([
      pool.query('DELETE FROM quick_messages WHERE created_at < $1', [Date.now() / 1000 - MESSAGE_RETENTION_S]), handle.groupChat.purge(), handle.receipts.purge(),
    ]).catch((e) => console.error('message cleanup:', e.message));
    purgeMessages(); setInterval(purgeMessages, 24 * 3600 * 1000).unref();
    // Sign-ins nobody used for over a year.
    const purgeSessions = () => handle.sessions.purge().catch((e) => console.error('session cleanup:', e.message));
    purgeSessions(); setInterval(purgeSessions, 24 * 3600 * 1000).unref();
    // Pieces of tracks skied off the map, and places nobody decided about, a year.
    const purgeFound = () => Promise.all([handle.foundSlopes.purge(), handle.foundPlaces.purge()]).catch((e) => console.error('found on the mountain cleanup:', e.message));
    purgeFound(); setInterval(purgeFound, 24 * 3600 * 1000).unref();
    // Backed-up days of deleted accounts that R2 didn't delete at the time.
    const purgeBackups = () => handle.backup.purge().catch((e) => console.error('backup purge', e.message));
    purgeBackups(); setInterval(purgeBackups, 24 * 3600 * 1000).unref();
    // Skier weather reports 7 days; the seeded webcams once (never over a moderator's choice).
    handle.conditions.seed(WEBCAM_SEEDS).then(() => handle.conditions.retire(WEBCAM_RETIRED))
      .catch((e) => console.error('webcam seed:', e.message));
    const purgeReports = () => Promise.all([
      handle.conditions.purge(),
      handle.briefing.purge(),
      handle.moderation.purge(),
      handle.problems.purge(),
      handle.events.purge(), handle.eventForm.purge(),
      handle.pace.purge(),
      pool.query('DELETE FROM way_votes WHERE expires <= $1', [now()]),
    ]).catch(e => console.error('report cleanup:', e.message));
    purgeReports(); setInterval(purgeReports, 24 * 3600 * 1000).unref();
  } else {
    // No database attached yet (the platform attaches it after the first deploy): stay up and say so.
    console.error('DATABASE_URL is not set: answering 503 until a database is attached');
    handle = (req, res) => (req.url === '/api/health'
      ? send(res, 200, { ok: true, db: false })
      : send(res, 503, { error: 'no_database' }));
  }
  // Graceful on SIGTERM: a deploy no longer cuts requests in flight (see lifecycle.js).
  const app = serve(handle, { port, host: process.env.HOST || '::', pool });
  exitOnSignals(app.shutdown);
  await app.listening;
  console.log(`pistio server on :${port} (${process.env.GIT_SHA || 'dev'})`);
}
