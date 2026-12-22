// Friend requests: "Bogdan wants to be your friend" → Accept / Decline on the other phone.
//
// Invite links and shaking phones make friends at once (opening the link, or both shaking, is the
// consent). A request is for someone you can't hand a link to right now: the other person sees it the
// next time they open Pistio (and as a push when push is set up), and you're friends only once they accept.
//
// Finding someone, without an open directory of everyone on Pistio:
//  - "People you skied near": someone whose app was at the same ski area on the same day as yours in
//    the last 14 days (diagnostic logs, lift-queue samples, last shared position), or who's in one of
//    your trip groups. Only their display name and photo are shown, never where or when.
//  - An exact email: the address someone signed in with (Google, or Apple, which may be a private relay
//    address). Only a salted hash is stored. The answer says only "request sent" or "no match"; lookups
//    are rate-limited so nobody can test a list of addresses.
//  - Otherwise the app falls back to an invite link.
// Store-review accounts (review:…) and real people never see or reach each other.

import crypto from 'node:crypto';
import { sameWorld } from './rideshare.js';
import { NOT_BLOCKED } from './moderation.js';
import { allows } from './notifyprefs.js';
import { badgeCount } from './groupchat.js';

export const FRIEND_REQUEST_SCHEMA = `
ALTER TABLE users ADD COLUMN IF NOT EXISTS email_hash text;
CREATE INDEX IF NOT EXISTS users_email_hash ON users(email_hash) WHERE email_hash IS NOT NULL;
CREATE TABLE IF NOT EXISTS friend_requests (
  id text PRIMARY KEY,
  from_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  to_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  status text NOT NULL DEFAULT 'pending',
  via text,
  created_at double precision NOT NULL,
  responded_at double precision
);
ALTER TABLE friend_requests ADD COLUMN IF NOT EXISTS sender_seen_at double precision;
CREATE UNIQUE INDEX IF NOT EXISTS friend_requests_pending_pair ON friend_requests(from_id, to_id) WHERE status = 'pending';
CREATE INDEX IF NOT EXISTS friend_requests_to ON friend_requests(to_id) WHERE status = 'pending';
CREATE INDEX IF NOT EXISTS logs_user_ts ON logs (user_id, ts) WHERE user_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS logs_area_ts ON logs (area, ts) WHERE area IS NOT NULL;
`;

/** How far back "skied near you" looks (diagnostic logs are kept this long too). */
export const NEARBY_DAYS = 14;
/** At most this many requests waiting for an answer, per sender. */
export const MAX_OUTGOING = 30;
/** After a decline, the same person can't ask again for this long (it's answered "sent", quietly). */
export const DECLINE_QUIET_S = 7 * 86400;
/** "Sergiu accepted your friend request" waits in the app this long for the sender to open it. */
export const ACCEPTED_NOTICE_S = 14 * 86400;
/** Pending requests older than this are dropped. */
export const REQUEST_TTL_S = 30 * 86400;

const EMAIL_RE = /^[^\s@<>()",;:]+@[^\s@<>()",;:]+\.[a-z]{2,}$/i;
export const looksLikeEmail = (e) => typeof e === 'string' && e.length <= 254 && EMAIL_RE.test(e.trim());

/** What's stored instead of an email: a salted SHA-256 of the trimmed, lower-cased address. */
export function emailHash(email, salt = '') {
  if (typeof email !== 'string' || !looksLikeEmail(email)) return null;
  return crypto.createHash('sha256').update(`pistio-email:${salt}:${email.trim().toLowerCase()}`).digest('hex');
}

/** The push a request (or an answer) sends, in the recipient's language. */
export function pushText(kind, name, lang) {
  const ro = lang === 'ro';
  if (kind === 'accepted') {
    return ro ? { title: `${name} a acceptat cererea ta de prietenie`, body: 'Acum sunteți prieteni pe Pistio. Vă vedeți pe hartă.' }
      : { title: `${name} accepted your friend request`, body: "You're friends on Pistio now: you'll see each other on the map." };
  }
  return ro ? { title: `${name} vrea să fie prietenul tău`, body: 'Deschide Pistio ca să accepți. Schiul e mai frumos cu prietenii.' }
    : { title: `${name} wants to be your friend`, body: 'Open Pistio to accept. Skiing is better with friends.' };
}

/** Recently on a run or a lift (fresh position): a push lands quietly, no sound. */
export function isSkiing(loc, t) {
  return !!loc && !loc.paused && (loc.activity === 'SKIING' || loc.activity === 'LIFT') && loc.updated_at > t - 600;
}

/** How long after a day's only position (see onlyDayPosition) someone is taken to be still skiing. */
export const DAY_POSITION_QUIET_S = 6 * 3600;

/**
 * SQL: [user] skied today with nobody to share with, so all we got is the day's one position (it is the ski visit
 * itself) and we can't tell if they're mid-run. Not once they've left the ski area (`away`). [since]: a parameter, the oldest one that counts.
 */
export const onlyDayPosition = (user, since) => `EXISTS (SELECT 1 FROM ski_visits v JOIN locations vl ON vl.user_id = v.user_id
  WHERE v.user_id = ${user} AND v.first_at = vl.updated_at AND v.first_at > ${since} AND vl.lat <> 0)`;

/**
 * The routes. `ctx` brings what server.js has: q (pg query), HttpError, readJson, str, now, PIC,
 * social(me), push ({ send }), limits ({ send, email }), salt, log.
 */
export function friendRequestRoutes(ctx) {
  const { q, HttpError, readJson, str, now, PIC, social, push, limits, moderation, salt = '', log = console } = ctx;

  const person = (id, name, picture) => ({ id, name, picture: picture || undefined });

  /** People I could send a request to: skied near me lately, or in a trip group with me, not friends yet. */
  async function nearby(me) {
    const t = now();
    const r = await q(
      `WITH mine AS (
         SELECT DISTINCT area, (ts AT TIME ZONE 'UTC')::date AS d FROM logs
          WHERE user_id = $1 AND area IS NOT NULL AND ts > now() - make_interval(days => $3)
         UNION SELECT DISTINCT area, (to_timestamp(measured_at) AT TIME ZONE 'UTC')::date FROM queue_samples
          WHERE user_id = $1 AND measured_at > $2
         UNION SELECT area, (to_timestamp(updated_at) AT TIME ZONE 'UTC')::date FROM locations
          WHERE user_id = $1 AND area IS NOT NULL AND updated_at > $2
         UNION SELECT area, day::date FROM ski_visits WHERE user_id = $1 AND first_at > $2
       ), near AS (
         SELECT l.user_id, max(l.ts) AS last FROM logs l
           JOIN mine m ON m.area = l.area AND (l.ts AT TIME ZONE 'UTC')::date = m.d
          WHERE l.user_id IS NOT NULL AND l.area IS NOT NULL AND l.ts > now() - make_interval(days => $3) GROUP BY l.user_id
         UNION ALL
         SELECT s.user_id, max(to_timestamp(s.measured_at)) FROM queue_samples s
           JOIN mine m ON m.area = s.area AND (to_timestamp(s.measured_at) AT TIME ZONE 'UTC')::date = m.d
          WHERE s.user_id IS NOT NULL AND s.measured_at > $2 GROUP BY s.user_id
         UNION ALL
         SELECT x.user_id, to_timestamp(x.updated_at) FROM locations x
           JOIN mine m ON m.area = x.area AND (to_timestamp(x.updated_at) AT TIME ZONE 'UTC')::date = m.d
          WHERE x.updated_at > $2
         UNION ALL
         SELECT v.user_id, to_timestamp(v.first_at) FROM ski_visits v JOIN mine m ON m.area = v.area AND v.day::date = m.d
          WHERE v.first_at > $2
         UNION ALL
         SELECT g2.user_id, now() FROM group_members g1 JOIN group_members g2 ON g2.group_id = g1.group_id
          WHERE g1.user_id = $1
       )
       SELECT u.id, u.name, ${PIC('u')} AS picture, max(n.last) AS last,
              EXISTS (SELECT 1 FROM friend_requests r WHERE r.from_id = $1 AND r.to_id = u.id AND r.status = 'pending') AS requested
         FROM near n JOIN users u ON u.id = n.user_id
        WHERE u.id <> $1
          AND NOT EXISTS (SELECT 1 FROM friendships f WHERE f.user_id = $1 AND f.friend_id = u.id)
          AND ${NOT_BLOCKED('$1', 'u.id')}
        GROUP BY u.id
        ORDER BY max(n.last) DESC
        LIMIT 200`, [me, t - NEARBY_DAYS * 86400, NEARBY_DAYS]);
    return r.rows.filter((u) => sameWorld(me, u.id));
  }

  async function pending(me) {
    const t = now();
    const r = await q(
      `SELECT r.id, r.from_id, r.to_id, r.created_at, f.name AS from_name, ${PIC('f')} AS from_picture,
              t.name AS to_name, ${PIC('t')} AS to_picture
         FROM friend_requests r JOIN users f ON f.id = r.from_id JOIN users t ON t.id = r.to_id
        WHERE r.status = 'pending' AND (r.from_id = $1 OR r.to_id = $1) AND r.created_at > $2
        ORDER BY r.created_at`, [me, t - REQUEST_TTL_S]);
    const rows = r.rows.filter((x) => sameWorld(x.from_id, x.to_id));
    // My requests that were accepted and that I haven't seen in the app yet (the push may not have arrived).
    const ok = await q(
      `SELECT r.id, r.to_id, r.responded_at, t.name AS to_name, ${PIC('t')} AS to_picture
         FROM friend_requests r JOIN users t ON t.id = r.to_id
        WHERE r.from_id = $1 AND r.status = 'accepted' AND r.sender_seen_at IS NULL AND r.responded_at > $2
        ORDER BY r.responded_at`, [me, t - ACCEPTED_NOTICE_S]);
    return {
      accepted: ok.rows.map((x) => ({ id: x.id, to: person(x.to_id, x.to_name, x.to_picture), createdAt: x.responded_at })),
      incoming: rows.filter((x) => x.to_id === me).map((x) => ({ id: x.id, from: person(x.from_id, x.from_name, x.from_picture), createdAt: x.created_at })),
      outgoing: rows.filter((x) => x.from_id === me).map((x) => ({ id: x.id, to: person(x.to_id, x.to_name, x.to_picture), createdAt: x.created_at })),
    };
  }

  /** Pushes [kind] to [userId]'s phones, in their language, quietly if they're skiing. Never to review accounts. */
  async function notify(userId, kind, name, data) {
    if (userId.startsWith('review:')) return;
    try {
      const tokens = (await q(`SELECT token, platform, env, lang, chat FROM push_tokens WHERE user_id = $1 AND ${allows('requests')}`, [userId])).rows;
      if (!tokens.length) return;
      const loc = (await q('SELECT activity, paused, updated_at FROM locations WHERE user_id = $1', [userId])).rows[0];
      const quiet = isSkiing(loc, now())
        || (await q(`SELECT ${onlyDayPosition('$1', '$2')} AS y`, [userId, now() - DAY_POSITION_QUIET_S])).rows[0].y;
      // The app icon's number: a request waiting counts too (groupchat.js).
      const badge = tokens.some((x) => x.chat) ? await badgeCount(q, userId, now()) : undefined;
      let gone = [];
      for (const lang of [...new Set(tokens.map((x) => x.lang || 'en'))]) {
        const out = await push.send(tokens.filter((x) => (x.lang || 'en') === lang),
          { ...pushText(kind, name, lang), quiet, badge, data: { kind: `friend_${kind}`, name, ...data } });
        gone = gone.concat(out.gone);
      }
      if (gone.length) await q('DELETE FROM push_tokens WHERE token = ANY($1)', [gone]);
    } catch (e) {
      log.error('friend request push:', e.message);
    }
  }

  async function befriend(a, b, t) {
    // Same row order on both sides so two accepts at once can't deadlock (see /api/shake/pick).
    const [lo, hi] = a < b ? [a, b] : [b, a];
    return q(`INSERT INTO friendships (user_id, friend_id, since, via_invite)
              VALUES ($1, $2, $3, 'request'), ($2, $1, $3, 'request') ON CONFLICT DO NOTHING`, [lo, hi, t]);
  }

  async function myName(me) {
    return (await q('SELECT name FROM users WHERE id = $1', [me])).rows[0]?.name || 'Skier';
  }

  /** Answers an incoming request: accepted makes us friends both ways. */
  async function answer(me, id, accept) {
    const r = await q(
      `UPDATE friend_requests SET status = $3, responded_at = $4 WHERE id = $1 AND to_id = $2 AND status = 'pending'
       RETURNING from_id`, [id, me, accept ? 'accepted' : 'declined', now()]);
    if (!r.rowCount) throw new HttpError(404, 'unknown_request');
    const from = r.rows[0].from_id;
    if (!accept) {
      log.log('friend request: declined', JSON.stringify({ id }));
      return { ok: true, ...(await pending(me)) };
    }
    const t = now();
    await befriend(me, from, t);
    // Anything the other way round is answered too.
    await q(`UPDATE friend_requests SET status = 'accepted', responded_at = $3 WHERE from_id = $1 AND to_id = $2 AND status = 'pending'`, [me, from, t]);
    log.log('friend request: accepted', JSON.stringify({ id }));
    const f = (await q(`SELECT id, name, ${PIC('users')} AS picture FROM users WHERE id = $1`, [from])).rows[0];
    setImmediate(() => { myName(me).then((n) => notify(from, 'accepted', n, { requestId: id, userId: me })).catch(() => {}); });
    return { ok: true, friend: f ? person(f.id, f.name, f.picture) : undefined, ...(await social(me)), ...(await pending(me)) };
  }

  return {
    pending,

    routes: {
      /** Incoming and outgoing requests waiting for an answer. */
      'GET /api/friend-requests': async (_req, me) => pending(me),

      /**
       * People I could ask (skied near me lately or share a trip group), optionally filtered by name:
       * ?q=ser -> { people: [{ id, name, picture?, requested }] } (at most 20).
       */
      'GET /api/friend-requests/people': async (req, me) => {
        const needle = (str(new URL(req.url, 'http://x').searchParams.get('q'), 80) || '').toLowerCase();
        const people = (await nearby(me)).filter((u) => !needle || u.name.toLowerCase().includes(needle)).slice(0, 20);
        return { people: people.map((u) => ({ ...person(u.id, u.name, u.picture), requested: u.requested })) };
      },

      /**
       * Send a request: { toId } (someone from /people) or { email } (exact match on a sign-in email).
       * -> { status: 'sent', request } | { status: 'no_match' } | { status: 'already_friends', friend }
       *    | { status: 'accepted', friend, friends, groups } (they had asked me too: friends now).
       */
      'POST /api/friend-requests': async (req, me) => {
        const b = await readJson(req, 4096);
        const toId = str(b.toId, 200);
        const email = str(b.email, 254);
        if (!toId && !email) throw new HttpError(400, 'no_recipient');
        if (!limits.send(me)) throw new HttpError(429, 'slow_down');
        let them = null;
        let via;
        if (toId) {
          via = 'nearby';
          if ((await q('SELECT 1 FROM friendships WHERE user_id = $1 AND friend_id = $2', [me, toId])).rowCount) {
            them = toId;
          } else {
            const ok = (await nearby(me)).some((u) => u.id === toId);
            if (!ok) throw new HttpError(404, 'unknown_person');
            them = toId;
          }
        } else {
          via = 'email';
          if (!limits.email(me)) throw new HttpError(429, 'slow_down');
          if (!looksLikeEmail(email)) throw new HttpError(400, 'bad_email');
          const r = await q('SELECT id FROM users WHERE email_hash = $1', [emailHash(email, salt)]);
          them = r.rows.map((x) => x.id).find((id) => id !== me && sameWorld(me, id)) || null;
          if (!them) {
            log.log('friend request: no match', JSON.stringify({ via }));
            return { status: 'no_match' };
          }
        }
        if (them === me) throw new HttpError(409, 'own_request');
        const u = (await q(`SELECT id, name, ${PIC('users')} AS picture FROM users WHERE id = $1`, [them])).rows[0];
        if (!u) throw new HttpError(404, 'unknown_person');
        const who = person(u.id, u.name, u.picture);
        if ((await q('SELECT 1 FROM friendships WHERE user_id = $1 AND friend_id = $2', [me, them])).rowCount) {
          return { status: 'already_friends', friend: who };
        }
        // Asking someone I blocked takes my block back.
        await moderation.unblock(me, them);
        // They already asked me: that's a yes from both sides.
        const theirs = (await q(`SELECT id FROM friend_requests WHERE from_id = $1 AND to_id = $2 AND status = 'pending'`, [them, me])).rows[0];
        if (theirs) {
          const out = await answer(me, theirs.id, true);
          return { status: 'accepted', ...out };
        }
        const t = now();
        const existing = (await q(`SELECT id, created_at FROM friend_requests WHERE from_id = $1 AND to_id = $2 AND status = 'pending'`, [me, them])).rows[0];
        if (existing) return { status: 'sent', request: { id: existing.id, to: who, createdAt: existing.created_at } };
        const outgoing = (await q(`SELECT count(*)::int AS n FROM friend_requests WHERE from_id = $1 AND status = 'pending' AND created_at > $2`,
          [me, t - REQUEST_TTL_S])).rows[0].n;
        if (outgoing >= MAX_OUTGOING) throw new HttpError(429, 'too_many_pending');
        const declined = (await q(`SELECT 1 FROM friend_requests WHERE from_id = $1 AND to_id = $2 AND status = 'declined' AND responded_at > $3`,
          [me, them, t - DECLINE_QUIET_S])).rowCount > 0 || await moderation.blockedBy(me, them);
        if (declined) {
          // Declined lately, or they blocked me: the sender isn't told, and the other person isn't asked again.
          log.log('friend request: quiet after decline', JSON.stringify({ via }));
          return { status: 'sent', request: { id: `quiet-${crypto.randomUUID()}`, to: who, createdAt: t } };
        }
        const id = crypto.randomUUID();
        // Stale pending ones (past the TTL) would block the unique index.
        await q(`UPDATE friend_requests SET status = 'expired' WHERE from_id = $1 AND to_id = $2 AND status = 'pending'`, [me, them]);
        await q(`INSERT INTO friend_requests (id, from_id, to_id, via, created_at) VALUES ($1, $2, $3, $4, $5)`, [id, me, them, via, t]);
        log.log('friend request: sent', JSON.stringify({ id, via }));
        setImmediate(() => { myName(me).then((n) => notify(them, 'request', n, { requestId: id, userId: me })).catch(() => {}); });
        return { status: 'sent', request: { id, to: who, createdAt: t } };
      },

      'POST /api/friend-requests/:id/accept': async (_req, me, params) => answer(me, params.id, true),

      'POST /api/friend-requests/:id/decline': async (_req, me, params) => answer(me, params.id, false),

      /** The sender saw "Sergiu accepted your friend request" in the app: don't show it again. */
      'POST /api/friend-requests/:id/seen': async (_req, me, params) => {
        await q(`UPDATE friend_requests SET sender_seen_at = $3 WHERE id = $1 AND from_id = $2 AND status = 'accepted'`, [params.id, me, now()]);
        return { ok: true, ...(await pending(me)) };
      },

      /** The sender takes it back. */
      'DELETE /api/friend-requests/:id': async (_req, me, params) => {
        if (params.id.startsWith('quiet-')) return { ok: true, ...(await pending(me)) };
        const r = await q(`UPDATE friend_requests SET status = 'cancelled', responded_at = $3 WHERE id = $1 AND from_id = $2 AND status = 'pending'`,
          [params.id, me, now()]);
        if (r.rowCount) log.log('friend request: cancelled', JSON.stringify({ id: params.id }));
        return { ok: true, ...(await pending(me)) };
      },

      /**
       * This phone's push token: { token, platform: 'ios' | 'android', env?: 'sandbox' | 'production', lang? }.
       * A token moves to whoever signed in on the phone last.
       */
      'PUT /api/push-token': async (req, me) => {
        const b = await readJson(req, 4096);
        const token = str(b.token, 400);
        const platform = b.platform === 'ios' ? 'ios' : b.platform === 'android' ? 'android' : null;
        if (!token || !platform || !/^[A-Za-z0-9:_\-.]+$/.test(token)) throw new HttpError(400, 'bad_token');
        const env = platform === 'ios' ? (b.env === 'sandbox' ? 'sandbox' : 'production') : null;
        const lang = b.lang === 'ro' ? 'ro' : 'en';
        // Which build and store this phone runs (see versions.js): an update push goes to older ones only.
        const build = Number.isInteger(b.build) && b.build > 0 ? b.build : null;
        // [texts]: this app shows typed messages (messages.js). [chat]: it has group chat and clears the icon's number (groupchat.js).
        const channel = ['appstore', 'testflight', 'play', 'apk'].includes(b.channel) ? b.channel : null;
        await q(`INSERT INTO push_tokens (token, user_id, platform, env, lang, updated_at, app_build, channel, texts, chat) VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10)
                 ON CONFLICT (token) DO UPDATE SET user_id = EXCLUDED.user_id, platform = EXCLUDED.platform, env = EXCLUDED.env,
                   lang = EXCLUDED.lang, updated_at = EXCLUDED.updated_at, texts = EXCLUDED.texts, chat = EXCLUDED.chat,
                   app_build = COALESCE(EXCLUDED.app_build, push_tokens.app_build), channel = COALESCE(EXCLUDED.channel, push_tokens.channel)`,
          [token, me, platform, env, lang, now(), build, channel, b.texts === true, b.chat === true]);
        // A handful of phones per person at most.
        await q(`DELETE FROM push_tokens WHERE user_id = $1 AND token NOT IN
                   (SELECT token FROM push_tokens WHERE user_id = $1 ORDER BY updated_at DESC LIMIT 5)`, [me]);
        return { ok: true };
      },

      /** Signing out: this phone gets no more pushes for me. */
      'DELETE /api/push-token': async (req, me) => {
        const b = await readJson(req, 4096);
        const token = str(b.token, 400);
        if (token) await q('DELETE FROM push_tokens WHERE token = $1 AND user_id = $2', [token, me]);
        return { ok: true };
      },
    },
  };
}
