// Pistio friends server.
//
// What it does, and nothing more: signs a phone in (from a Google ID token), remembers the invites
// people send, turns an opened invite into a friendship on both sides (and a shared trip group if
// the invite had one), passes live locations between friends, and lets a friend follow a shared ride.
//
// Runs on Pironman next to the static site (same hostname): the site owns the files, every other
// path lands here. Postgres comes in as DATABASE_URL.

import { createShakeMatcher } from './shake.js';
import { FOUNDER_SCHEMA, founderProgress, syncBadgeDay, badgeStep, badges, badgeShare } from './founders.js';
import { COMMUNITY_SCHEMA, communityRoutes } from './community.js';
import { reports, rollup, REACTIVATION_SCHEMA } from './reactivation.js';
import { VISITS_SCHEMA, createVisits, forgetVisitors } from './visits.js';
import { OVERVIEW_SCHEMA, overviewReport, overviewRollup } from './overview.js';
import { userMapReport } from './usermap.js';
import pg from 'pg';
import nodemailer from 'nodemailer';
import { createOverpass, OVERPASS_SCHEMA, PRESETS } from './overpass.js';
import { POINTS_SCHEMA } from './areapoints.js';
import { createMaps, createMapStore, mapAreas, MAPS_SCHEMA } from './maps.js';
import { publishList } from './arealist.js';
import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { createApkResolver } from './apk.js';
import { serve, exitOnSignals } from './lifecycle.js';
import { TESTFLIGHT_SCHEMA, createBudget, createNotifier, createRateLimiter } from './testflight.js';
import { createPlaces } from './places.js';
import { SESSIONS_SCHEMA, createSessions } from './sessions.js';
import { testConfig } from './testaccounts.js';
import { RIDESHARE_SCHEMA, SHARE_RETENTION_S } from './rideshare.js';
import { FRIEND_REQUEST_SCHEMA, friendRequestRoutes, emailHash } from './friendrequests.js';
import { DAY_START_SCHEMA, dayStartRoutes } from './daystart.js';
import { GROUP_SCHEMA, groupRoutes } from './groups.js';
import { PUSH_SCHEMA, createPush } from './push.js';
import { daily, every, untilTomorrow } from './jobs.js';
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
import { checkCopies, untilCheck } from './dbbackup.js';
import { WEBCAM_RETIRED, WEBCAM_SEEDS } from './webcams-seed.js';
import { closedWayRoutes } from './closedways.js';
import { foundSlopeRoutes } from './foundslopes.js';
import { foundPlaceRoutes } from './foundplaces.js';
import { LIVE_SCHEMA, liveRoutes } from './live.js';
import { loadConnectors } from './liveparse.js';
import { RESORT_PAGES_SCHEMA, resortPageRoutes } from './resortpages.js';
import { PACE_SCHEMA, paceRoutes } from './pace.js';
import { PROBLEM_SCHEMA, problemRoutes } from './problems.js';
import { MODERATION_SCHEMA, NOT_BLOCKED, moderationRoutes } from './moderation.js';
import { MESSAGE_SCHEMA, MESSAGE_RATE, MESSAGE_RETENTION_S, messageRoutes } from './messages.js';
import { GROUP_CHAT_SCHEMA, groupChatRoutes } from './groupchat.js';
import { RECEIPT_SCHEMA, receiptRoutes } from './receipts.js';
import { MEETUP_SCHEMA, meetUpRoutes } from './meetups.js';
import { TELEMETRY_SCHEMA, purgeTelemetry } from './telemetry.js';
import { HttpError, RAW, clientIp, now, readJson, send, sha256, str } from './http.js';
import { GOOGLE_WEB_CLIENT, appleRefreshToken, appleRevoke, verifyAny } from './idtokens.js';
import { PIC, userRoutes } from './accounts.js';
import { FIRST_PLACE_SCHEMA, signupNotice } from './signups.js';
import { skiDayNotice } from './skidays.js';
import { inviteRoutes } from './invites.js';
import { areaDataRoutes } from './areadata.js';
import { locationRoutes } from './locations.js';
import { shareRoutes } from './shares.js';
import { siteRoutes } from './site.js';
import { CAMPAIGNS_SCHEMA, campaignRoutes } from './campaigns.js';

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
      // Play's own signing key (Play Console, App integrity), the upload key (sideloaded release APKs) and the debug key.
      '29:39:42:FE:C7:B7:B2:23:97:08:C0:22:B9:3F:29:1B:1D:2B:D1:4C:63:7A:CA:39:F1:D1:7C:18:27:C1:BD:72',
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

/** Routes that answer without a session, besides the ones the route files mark as open themselves. */
const OPEN = new Set([
  'GET /api/health',
  'POST /api/visit',
  'POST /api/invites/:id/web',
  'GET /download/pistio.apk',
  'GET /api/android/latest',
  'POST /api/testflight',
  'POST /api/session',
  'POST /api/auth/apple',
  'POST /api/auth/review',
  'POST /api/auth/test',
  'POST /api/area',
  'GET /api/photos/:id',
  'POST /api/logs',
  'GET /api/app/latest',
  'POST /api/app/builds',
  'PUT /api/webcams/:id',
  'GET /api/message-reports/:id',
  'PUT /api/message-reports/:id',
  'GET /api/closed-ways',
  'PUT /api/closed-ways/:id',
]);

// --- The app --------------------------------------------------------------------------------------

export function createApp({
  pool, verify = verifyAny, apple = { refreshToken: appleRefreshToken, revoke: appleRevoke }, overpass = createOverpass({ pool }), maps = null,
  shakes = createShakeMatcher(), latestApk = createApkResolver(), notifyTestflight = createNotifier(),
  testflightLimit = createRateLimiter({ max: 5, windowMs: 3600 * 1000 }),
  queueLimit = createRateLimiter({ max: 120, windowMs: 3600 * 1000 }),
  paceLimit = createRateLimiter({ max: 30, windowMs: 3600 * 1000 }),
  // Per address: a page open for an hour says so 120 times, and hundreds of phones share one address on mobile internet.
  visitLimit = createBudget({ max: 20_000, windowMs: 3600 * 1000 }),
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
  resortBoxes = new Map(Object.entries(PRESETS)), mapStore = null,
  briefingTiming = {},
  liveOptions = {},
  eventLimit = createRateLimiter({ max: 10, windowMs: 3600 * 1000 }),
  partnerLimit = createRateLimiter({ max: 60, windowMs: 3600 * 1000 }), // a festival's concerts, one after the other
  eventOptions = {},
  signupOptions = {},
  skiDayOptions = {},
  visitOptions = {},
  env = process.env,
  backupStore = createStore(env),
}) {
  const q = (text, params) => pool.query(text, params);

  const sessions = createSessions({ q, HttpError, readJson, str, hash: sha256, testOn: () => testConfig(env) !== null });
  const { auth } = sessions;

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
        WHERE m.user_id = $1 AND ${NOT_BLOCKED('$1', 'm2.user_id')}
        GROUP BY g.id`, [me]);
    return {
      friends: friends.rows.map((f) => ({
        id: f.id, name: f.name, picture: f.picture || undefined, since: f.since, viaInvite: f.via_invite || undefined,
      })),
      groups: groups.rows.map((g) => ({
        id: g.id, name: g.name, ownerId: g.owner_id, memberIds: g.member_ids,
        createdAt: g.created_at, expiresAt: g.expires_at ?? undefined, hasLink: g.has_link,
        // Names for members who aren't my friends (the group view shows everyone, except who I blocked or who blocked me).
        members: g.members.map((m) => ({ id: m.id, name: m.name, picture: m.picture || undefined })),
      })),
    };
  }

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
  const meetUps = meetUpRoutes({ q, HttpError, readJson, str, now, push, limit: messageLimit });
  const receipts = receiptRoutes({ q, HttpError, readJson, now });
  const versions = versionRoutes({ q, HttpError, readJson, str, now, push, releaseKey: env.RELEASE_KEY, notifyAdmin, ...versionTiming });

  const groups = groupRoutes({ q, HttpError, readJson, str, now, push, social });
  const reengage = reengageRoutes({ q, HttpError, readJson, str, now, push, ...reengageTiming });
  const areaPoints = maps?.points;
  const conditions = conditionsRoutes({ q, areaPoints, HttpError, readJson, str, now, notifyAdmin, adminKey: env.RELEASE_KEY, resorts, ...conditionsOptions });
  const briefing = briefingRoutes({ q, areaPoints, HttpError, readJson, str, now, push, weather: conditions.weather, ...briefingTiming });

  const closedWays = closedWayRoutes({ q, HttpError, readJson, str, now, adminKey: env.RELEASE_KEY, maps, admins, resorts });
  const foundSlopes = foundSlopeRoutes({ q, HttpError, readJson, str, now, limit: foundLimit, maps, resorts, notifyAdmin });

  // What the resorts themselves say is open.
  const live = liveRoutes({ q, HttpError, readJson, str, now, env, boxes: resortBoxes, maps, resorts, weather: conditions.weather, notifyAdmin,
    onRead: (area) => { resortPages.wasRead(area).catch((e) => console.error('resort pages:', area, e.message)); }, ...liveOptions });
  // And that, with weather and webcams, for the resorts' pages on the web.
  const resortPages = resortPageRoutes({ q, live, conditions, boxes: resortBoxes, store: mapStore, now });

  // The pages under /admin: one part each, and how many things wait on each for a decision (the numbers on the tabs).
  const found = {
    list: async () => ({ ...await foundSlopes.staff.list(), ...await foundPlaces.staff.list() }),
    decide: (b) => (b.place === undefined ? foundSlopes : foundPlaces).staff.decide(b),
    waiting: async () => await foundSlopes.staff.waiting() + await foundPlaces.staff.waiting(),
  };
  const desks = { closed: closedWays.staff, found, webcams: conditions.staff, messages: moderation.staff, problems: problems.staff };
  const visits = createVisits({ q, ...visitOptions });
  const campaigns = campaignRoutes({ q, cameBy: visits.cameBy });
  const overview = overviewReport(q, latestApk);
  const userMap = userMapReport(q, resorts);
  const staff = staffRoutes({ HttpError, readJson, verify, client: GOOGLE_WEB_CLIENT, env, parts: {
    events: { role: 'events', handle: eventStaff },
    overview: { role: 'analytics', handle: async (_req, _res, _rest, _email, json) => json(await overview()) },
    website: { role: 'analytics', handle: async (req, _res, _rest, _email, json) => json(await visits.report({ 7: 7, 30: 30 }[new URL(req.url, 'http://x').searchParams.get('days')] || 1)) },
    map: { role: 'analytics', handle: async (_req, _res, _rest, _email, json) => json(await userMap()) },
    campaigns: { role: 'moderation', handle: desk({ HttpError, readJson }, campaigns.staff) },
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

  const signups = signupNotice({ q, env, resorts, ...signupOptions });
  const users = userRoutes({ q, env, verify, apple, reviewLimit, testLimit, backup, groups, foundSlopes,
    onSignup: signups.onSignup });

  const routes = {
    ...sessions.routes,
    ...users.routes,
    ...signups.routes,
    ...inviteRoutes({ q, pool, verify, shakes, social, groups, moderation, saveUser: users.saveUser }).routes,
    ...areaDataRoutes({ q, auth, maps, overpass, live, areaLimit, areaFetchLimit, areaFetchTotal, queueLimit, logLimit, logBudget, anonLogBudget,
      onLog: [skiDayNotice({ q, env, resorts, now, ...skiDayOptions }), (me, e) => live.dayStarted(me, e).catch((err) => console.error('live:', err.message))] }).routes,
    ...locationRoutes({ q, places, dayStarts, reengage }).routes,
    ...shareRoutes({ q, places, meetUps }).routes,
    ...siteRoutes({ q, latestApk, notifyTestflight, visits, visitLimit, testflightLimit }).routes,
    ...campaigns.routes,
    ...requests.routes,
    ...backup.routes,
    ...groups.routes,
    ...messages.routes,
    ...groupChat.routes,
    ...meetUps.routes,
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
    ...resortPages.routes(HttpError),
    ...foundSlopes.routes,
    'GET /api/health': async () => ({ ok: true, commit: process.env.GIT_SHA || 'unknown' }),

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
  };

  const compiled = Object.entries(routes).map(([key, handler]) => {
    const [method, path] = key.split(' ');
    const names = [];
    const re = new RegExp('^' + path.replace(/:(\w+)/g, (_, n) => { names.push(n); return '([^/]+)'; }) + '$');
    return { method, re, names, handler, open: OPEN.has(key) || events.open.has(key) || live.open.has(key) || resortPages.open.has(key) || eventPages.open.has(key) || eventForm.open.has(key) || campaigns.open.has(key) };
  });

  // Sweeps (phones don't poll). [sweepMs] 0 in the tests: none.
  const sweep = (timing, ms, name, job) => { if (timing.sweepMs !== 0) every(timing.sweepMs || ms, name, job); };
  const MINUTE = 60_000;
  // Starts and group notices waiting for their batch go out once due, held while on a run.
  sweep(dayStartTiming, MINUTE, 'day start sweep', () => dayStarts.flush());
  sweep(dayStartTiming, MINUTE, 'group sweep', () => groups.flush());
  // Season openings every 30 minutes, fresh snow once each morning (Open-Meteo: one call per recently skied area).
  sweep(reengageTiming, 30 * MINUTE, 'season sweep', () => reengage.seasons());
  let snowDay = '';
  sweep(reengageTiming, 30 * MINUTE, 'snow sweep', () => {
    const d = new Date(now() * 1000);
    const day = d.toISOString().slice(0, 10);
    if (d.getUTCHours() < 7 || day === snowDay) return undefined;
    snowDay = day;
    return reengage.snow();
  });
  // The 7 AM weather briefing: who is staying at a ski area where it's 7:00.
  sweep(briefingTiming, MINUTE, 'briefing sweep', () => briefing.flush());
  // Resorts' live boards, while skiers are there.
  sweep(liveOptions, MINUTE, 'live sweep', () => live.tick());
  if (mapStore) sweep(liveOptions, 60 * MINUTE, 'resort pages copy', () => resortPages.copy());
  // Events: what's new, changed or about to start.
  sweep(eventOptions, 5 * MINUTE, 'event sweep', () => events.flush());
  // Update pushes (phones ask once when opened).
  sweep(versionTiming, 10 * MINUTE, 'update sweep', () => versions.flush());
  // Which builds are out in the stores? Also a minute after a deploy (the tests are done by then).
  if (versionTiming.sweepMs !== 0) every(60 * MINUTE, 'store check', () => versions.checkStores(), { first: MINUTE });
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
  /** What's gathered in memory, written now: before the server stops. */
  handle.flush = () => Promise.all([visits.flush(), campaigns.flush()]);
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
  handle.meetUps = meetUps;
  handle.reengage = reengage;
  handle.conditions = conditions;
  handle.briefing = briefing;
  handle.live = live;
  handle.backup = backup;
  handle.checkCopies = () => checkCopies({ store: backupStore, notify: notifyAdmin });
  handle.events = events; handle.eventForm = eventForm;
  return handle;
}

// --- Start ----------------------------------------------------------------------------------------

export async function migrate(pool) {
  await pool.query(SCHEMA); await pool.query(OVERPASS_SCHEMA); await pool.query(TESTFLIGHT_SCHEMA);
  await pool.query(FOUNDER_SCHEMA); await pool.query(FIRST_PLACE_SCHEMA);
  await pool.query(COMMUNITY_SCHEMA);
  await pool.query(REACTIVATION_SCHEMA);
  await pool.query(TELEMETRY_SCHEMA); await pool.query(RIDESHARE_SCHEMA);
  await pool.query(FRIEND_REQUEST_SCHEMA); await pool.query(PUSH_SCHEMA); await pool.query(DAY_START_SCHEMA);
  await pool.query(MESSAGE_SCHEMA); await pool.query(VERSION_SCHEMA); await pool.query(GROUP_SCHEMA);
  await pool.query(REENGAGE_SCHEMA); await pool.query(CONDITIONS_SCHEMA); await pool.query(BRIEFING_SCHEMA); await pool.query(LIVE_SCHEMA); await pool.query(RESORT_PAGES_SCHEMA);
  await pool.query(MODERATION_SCHEMA); await pool.query(PROBLEM_SCHEMA); await pool.query(PACE_SCHEMA); await pool.query(GROUP_CHAT_SCHEMA); await pool.query(RECEIPT_SCHEMA); await pool.query(MEETUP_SCHEMA);
  await pool.query(BACKUP_SCHEMA); await pool.query(MAPS_SCHEMA); await pool.query(POINTS_SCHEMA);
  await pool.query(EVENTS_SCHEMA); await pool.query(SUBMISSIONS_SCHEMA);
  await pool.query(VISITS_SCHEMA); await pool.query(CAMPAIGNS_SCHEMA); await pool.query(OVERVIEW_SCHEMA); // last: its view reads the other tables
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
    let maps = null, mapStore = null;
    const resortBoxes = new Map(Object.entries(PRESETS));
    try {
      const store = mapStore = createMapStore(process.env);
      const list = readFileSync(new URL('./skiareas.tsv', import.meta.url), 'utf8');
      const areas = mapAreas(list);
      for (const area of areas) resortBoxes.set(area.id, area.box);
      if (store) {
        maps = createMaps({ pool, overpass, store, areas });
        // The phones' list of ski areas: a changed one is out with this deploy (again tomorrow if the bucket didn't answer).
        daily('ski area list', async () => { if (await publishList(store, list)) console.log('ski area list: published'); });
      } else console.log('maps: no bucket configured');
    } catch (e) { console.error('maps:', e.message); }
    // In the image next to this file, in the repo next to server/.
    const connectors = loadConnectors([new URL('./live-status/resorts', import.meta.url), new URL('../live-status/resorts', import.meta.url)].map((u) => fileURLToPath(u)).find((d) => existsSync(d)));
    handle = createApp({ pool, overpass, maps, mapStore, resortBoxes, liveOptions: { connectors } });
    const query = (text, params) => pool.query(text, params);
    // Keep the areas outside the catalog that people open warm (and the presets, without the bucket).
    daily('overpass', () => overpass.warm({ presets: !maps }).then(() => overpass.prune()));
    if (maps) {
      const closed = maps.dropClosed().catch((e) => console.error('maps: closed ways', e.message));
      // One after the other: they all rewrite the published files.
      daily('maps: points', async () => {
        await closed;
        await maps.fillPoints().catch((e) => console.error('maps: points', e.message));
        await maps.fillHeights().catch((e) => console.error('maps: heights', e.message));
      }, { first: 5_000 });
      daily('maps', () => maps.run(), { first: 60_000 });
    }
    // Completed UTC days are counted at startup and shortly after each UTC midnight.
    every(untilTomorrow, 'overview', async () => {
      await rollup(pool).catch((e) => console.error('reactivation:', e.message));
      await forgetVisitors(query);
      await overviewRollup(pool);
    }, { first: 0 });
    // Beta sign-ups are kept at most 12 months (privacy policy, section 12).
    daily('testflight cleanup', () => query(`DELETE FROM testflight_requests WHERE created_at < now() - interval '12 months'`));
    // Diagnostic logs 90 days, raw lift-queue samples 120 days, a last shared position 2 days.
    daily('telemetry cleanup', async () => {
      await purgeTelemetry(query);
      await query(`UPDATE locations SET lat = 0, lon = 0, alt = NULL, way = NULL, heading = NULL, still_since = NULL, seen_at = NULL
        WHERE updated_at < $1 AND NOT (lat = 0 AND lon = 0)`, [now() - 2 * 86400]);
    });
    // Shared rides (and who followed them) are kept two days after they end.
    every(6 * 3600 * 1000, 'ride share cleanup',
      () => query('DELETE FROM ride_shares WHERE COALESCE(ended_at, ends_at) < $1', [now() - SHARE_RETENTION_S]), { first: 0 });
    // Messages, one-to-one and in groups, are kept 14 days.
    daily('message cleanup', () => query('DELETE FROM quick_messages WHERE created_at < $1', [now() - MESSAGE_RETENTION_S]));
    daily('votes cleanup', () => query('DELETE FROM way_votes WHERE expires <= $1', [now()]));
    // Sign-ins nobody used for over a year; pieces of tracks skied off the map and places nobody decided about, a year;
    // backed-up days of deleted accounts that R2 didn't delete at the time; skier weather reports, 7 days.
    for (const what of ['groupChat', 'receipts', 'meetUps', 'sessions', 'foundSlopes', 'foundPlaces', 'backup', 'conditions', 'briefing',
      'moderation', 'problems', 'events', 'eventForm', 'pace']) daily(`${what} cleanup`, () => handle[what].purge());
    // The database's nightly copies: made, and none too old.
    every(untilCheck, 'database copies', () => handle.checkCopies());
    // The seeded webcams, once (never over a moderator's choice).
    handle.conditions.seed(WEBCAM_SEEDS).then(() => handle.conditions.retire(WEBCAM_RETIRED))
      .catch((e) => console.error('webcam seed:', e.message));
  } else {
    // No database attached yet (the platform attaches it after the first deploy): stay up and say so.
    console.error('DATABASE_URL is not set: answering 503 until a database is attached');
    handle = (req, res) => (req.url === '/api/health'
      ? send(res, 200, { ok: true, db: false })
      : send(res, 503, { error: 'no_database' }));
  }
  // Graceful on SIGTERM: a deploy no longer cuts requests in flight (see lifecycle.js).
  const app = serve(handle, { port, host: process.env.HOST || '::', pool: pool && { end: async () => { await handle.flush(); await pool.end(); } } });
  exitOnSignals(app.shutdown);
  await app.listening;
  console.log(`pistio server on :${port} (${process.env.GIT_SHA || 'dev'})`);
}
