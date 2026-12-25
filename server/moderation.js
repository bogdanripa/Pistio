// Safety around typed messages: blocking, reporting, a word filter and a moderator's stop. The App Store (1.2) and
// Google Play (User Generated Content) ask for all four once people can write to each other.
//
//  - Blocking ends the friendship and cuts both ways: no messages, no live location (not even through a shared
//    group), not in each other's list of a group's members, no friend requests, no shake match. The other person isn't told; to them it looks like not being friends.
//  - Reporting copies the last typed messages that person sent me (the originals go after two weeks) and tells the
//    admin. Only words somebody wrote to the reporter are copied, never the reporter's own.
//  - A moderator (Bearer RELEASE_KEY) closes a report and can stop someone's typed messages; one-tap ones still work,
//    so "Need help" always gets through.
import { isSandbox, worldSql } from './testaccounts.js';

/** SQL that's true unless $a or $b has blocked the other. */
export const NOT_BLOCKED = (a, b) => `NOT EXISTS (SELECT 1 FROM blocks bl WHERE (bl.user_id = ${a} AND bl.blocked_id = ${b})
  OR (bl.user_id = ${b} AND bl.blocked_id = ${a}))`;

export const MODERATION_SCHEMA = `
CREATE TABLE IF NOT EXISTS blocks (
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  blocked_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  at double precision NOT NULL,
  PRIMARY KEY (user_id, blocked_id)
);
CREATE INDEX IF NOT EXISTS blocks_blocked ON blocks (blocked_id);
CREATE TABLE IF NOT EXISTS message_reports (
  id text PRIMARY KEY,
  reporter_id text REFERENCES users(id) ON DELETE SET NULL,
  reported_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  messages jsonb NOT NULL,
  at double precision NOT NULL,
  status text NOT NULL DEFAULT 'open',
  closed_at double precision
);
CREATE INDEX IF NOT EXISTS message_reports_reported ON message_reports (reported_id);
ALTER TABLE users ADD COLUMN IF NOT EXISTS texts_stopped boolean NOT NULL DEFAULT false;
`;

/** A closed report goes after a month; an open one after a year at most (site/privacy.html says so). */
export const CLOSED_REPORT_S = 30 * 86400;
export const OPEN_REPORT_S = 365 * 86400;
/** How many of their typed messages a report copies. */
export const REPORTED_MESSAGES = 10;

/**
 * Slurs, sexual violence and "kill yourself", in English and Romanian. Deliberately short: friends swear at each
 * other, and that's theirs to do. Matched as whole words after [normalize].
 */
const REFUSED = [
  'nigger', 'niggers', 'nigga', 'niggas', 'faggot', 'faggots', 'fag', 'fags', 'kike', 'kikes', 'spic', 'spics', 'chink', 'chinks', 'tranny',
  'trannies', 'retard', 'retards', 'kill yourself', 'kys', 'rape you', 'rape her', 'rape him', 'child porn',
  'cioroi', 'cioroiule', 'jidan', 'jidani', 'jidanule', 'poponar', 'poponari', 'poponarule', 'bozgor', 'bozgori', 'bozgorule',
  'omoara te', 'sinucide te', 'te violez', 'o violez',
];
const LOOKALIKES = { 0: 'o', 1: 'i', 3: 'e', 4: 'a', 5: 's', 7: 't', '@': 'a', $: 's', '!': 'i' };

/** Lower case, no accents, look-alike digits as letters, everything else a space. */
export function normalize(s) {
  const plain = String(s).normalize('NFKD').replace(/\p{M}/gu, '').toLowerCase();
  // "!" is a letter only inside a word ("f!g"), not at the end of a sentence.
  return ` ${plain.replace(/[013457@$!](?=\p{L})/gu, (c) => LOOKALIKES[c]).replace(/[^\p{L}\p{N}]+/gu, ' ').trim()} `;
}

/** True when a typed message may not be sent. */
export function refused(text) {
  const n = normalize(text);
  return REFUSED.some((w) => n.includes(` ${w} `));
}

/** The routes. `ctx` brings q, HttpError, readJson, str, now, notifyAdmin, adminKey, limit (reports), log. */
export function moderationRoutes(ctx) {
  const { q, HttpError, readJson, str, now, PIC, notifyAdmin = async () => {}, adminKey, limit = () => true, log = console } = ctx;

  /** Who I blocked, newest first (for GET /api/social: the Friends tab lists them, to unblock). */
  async function blocked(me) {
    return (await q(`SELECT u.id, u.name, ${PIC('u')} AS picture FROM blocks b JOIN users u ON u.id = b.blocked_id
                      WHERE b.user_id = $1 ORDER BY b.at DESC`, [me])).rows
      .map((u) => ({ id: u.id, name: u.name, picture: u.picture || undefined }));
  }

  /** Has [them] blocked [me]? */
  async function blockedBy(me, them) {
    return (await q('SELECT 1 FROM blocks WHERE user_id = $2 AND blocked_id = $1', [me, them])).rowCount > 0;
  }

  /** I asked them to be friends, or opened their invite: that takes my block back. */
  async function unblock(me, them) {
    return (await q('DELETE FROM blocks WHERE user_id = $1 AND blocked_id = $2', [me, them])).rowCount > 0;
  }

  async function purge(t = now()) {
    return (await q(`DELETE FROM message_reports WHERE (status <> 'open' AND closed_at < $1) OR at < $2`,
      [t - CLOSED_REPORT_S, t - OPEN_REPORT_S])).rowCount;
  }

  /** dismiss | stop_texts | allow_texts closes the report. */
  async function closeReport(id, action) {
    if (!['dismiss', 'stop_texts', 'allow_texts'].includes(action)) throw new HttpError(400, 'bad_action');
    const r = (await q(`UPDATE message_reports SET status = $2, closed_at = $3 WHERE id = $1 RETURNING reported_id`,
      [id, action === 'dismiss' ? 'dismissed' : 'handled', now()])).rows[0];
    if (!r) throw new HttpError(404, 'not_found');
    if (action !== 'dismiss') await q('UPDATE users SET texts_stopped = $2 WHERE id = $1', [r.reported_id, action === 'stop_texts']);
    log.log('message report: closed', JSON.stringify({ id, action }));
    return { ok: true };
  }

  /** The page at /admin/messages/ (staff.js). What store reviewers and test accounts report isn't for us. */
  const REAL = `(r.reporter_id IS NULL OR ${worldSql('r.reporter_id')} = 'real')`;
  const staff = {
    list: async () => ({
      reports: (await q(`SELECT r.id, r.messages, r.at, u.name, u.texts_stopped AS "textsStopped",
            (SELECT count(*)::int FROM message_reports o WHERE o.reported_id = r.reported_id) AS reports
          FROM message_reports r JOIN users u ON u.id = r.reported_id WHERE r.status = 'open' AND ${REAL} ORDER BY r.at DESC`)).rows,
      stopped: (await q('SELECT id, name FROM users WHERE texts_stopped ORDER BY name')).rows,
    }),
    /** { id, action } closes a report; { userId, action: allow_texts } lets someone write again, also once their report is gone. */
    decide: async (b) => {
      if (b.userId === undefined) return closeReport(str(b.id, 64), b.action);
      if (b.action !== 'allow_texts') throw new HttpError(400, 'bad_action');
      if (!(await q('UPDATE users SET texts_stopped = false WHERE id = $1', [str(b.userId, 200)])).rowCount) throw new HttpError(404, 'not_found');
      log.log('typed messages: allowed again');
      return { ok: true };
    },
    waiting: async () => (await q(`SELECT count(*)::int AS n FROM message_reports r WHERE status = 'open' AND ${REAL}`)).rows[0].n,
  };

  const routes = {
    /** Block someone: { userId }. Doing it twice is fine (the phone may send it again after a lost answer). */
    'POST /api/blocks': async (req, me) => {
      const them = str((await readJson(req, 4096)).userId, 200);
      if (!them || them === me) throw new HttpError(400, 'bad_block');
      if (!(await q('SELECT 1 FROM users WHERE id = $1', [them])).rowCount) throw new HttpError(404, 'unknown_person');
      // One statement: never blocked but still friends.
      await q(
        `WITH b AS (INSERT INTO blocks (user_id, blocked_id, at) VALUES ($1::text, $2::text, $3::double precision) ON CONFLICT DO NOTHING),
              f AS (DELETE FROM friendships WHERE (user_id = $1 AND friend_id = $2) OR (user_id = $2 AND friend_id = $1)),
              s AS (DELETE FROM ride_share_followers fo USING ride_shares r WHERE r.id = fo.share_id
                      AND ((r.owner_id = $1 AND fo.user_id = $2) OR (r.owner_id = $2 AND fo.user_id = $1)))
         UPDATE friend_requests SET status = 'cancelled', responded_at = $3
          WHERE status = 'pending' AND ((from_id = $1 AND to_id = $2) OR (from_id = $2 AND to_id = $1))`, [me, them, now()]);
      log.log('block: added');
      return { ok: true, blocked: await blocked(me) };
    },

    /** Unblock. We aren't friends again by itself: one of us sends a request or an invite. */
    'DELETE /api/blocks/:id': async (_req, me, params) => {
      if (await unblock(me, params.id)) log.log('block: removed');
      return { ok: true, blocked: await blocked(me) };
    },

    /** Report what someone wrote me: { id, userId }. [id] is made by the phone, so a retry isn't a second report. */
    'POST /api/message-reports': async (req, me) => {
      const b = await readJson(req, 4096);
      const id = typeof b.id === 'string' && /^[A-Za-z0-9_-]{8,64}$/.test(b.id) ? b.id : null;
      const them = str(b.userId, 200);
      if (!id || !them || them === me) throw new HttpError(400, 'bad_report');
      if ((await q('SELECT 1 FROM message_reports WHERE id = $1', [id])).rowCount) return { ok: true };
      // To me, and in groups we're both in (since I joined).
      const texts = (await q(`SELECT id, text, at FROM quick_messages WHERE from_id = $1 AND to_id = $2 AND code = 'text'
                               UNION ALL
                              SELECT m.id, m.text, m.at FROM group_messages m JOIN group_members gm ON gm.group_id = m.group_id AND gm.user_id = $2
                               WHERE m.from_id = $1 AND m.code = 'text' AND m.created_at >= COALESCE(gm.joined_at, 0)
                               ORDER BY at DESC LIMIT ${REPORTED_MESSAGES}`, [them, me])).rows.reverse();
      if (!texts.length) throw new HttpError(404, 'nothing_to_report');
      if (!limit(me)) throw new HttpError(429, 'slow_down');
      const made = await q(`INSERT INTO message_reports (id, reporter_id, reported_id, messages, at) VALUES ($1, $2, $3, $4::jsonb, $5)
                             ON CONFLICT (id) DO NOTHING`, [id, me, them, JSON.stringify(texts), now()]);
      log.log('message report: opened', JSON.stringify({ id }));
      // The words themselves stay on the server: the notice only says there's something to read. Never for store reviewers.
      if (made.rowCount && !isSandbox(me)) {
        notifyAdmin(`Typed messages reported (${id})\n${texts.length} message(s). Read and decide: https://pistioapp.com/admin/messages/`).catch(() => {});
      }
      return { ok: true };
    },

    /** Moderation (Bearer the server's admin key): what was reported. */
    'GET /api/message-reports/:id': async (req, _me, params) => {
      mustBeAdmin(req);
      const r = (await q(`SELECT r.id, r.messages, r.at, r.status, r.reported_id, u.name, u.texts_stopped,
                                 (SELECT count(*)::int FROM message_reports o WHERE o.reported_id = r.reported_id) AS reports
                            FROM message_reports r JOIN users u ON u.id = r.reported_id WHERE r.id = $1`, [params.id])).rows[0];
      if (!r) throw new HttpError(404, 'not_found');
      return { id: r.id, at: r.at, status: r.status, messages: r.messages, reports: r.reports,
        reported: { id: r.reported_id, name: r.name, textsStopped: r.texts_stopped } };
    },

    /** Moderation: { action: dismiss | stop_texts | allow_texts } closes the report. */
    'PUT /api/message-reports/:id': async (req, _me, params) => {
      mustBeAdmin(req);
      return closeReport(params.id, (await readJson(req, 4096)).action);
    },
  };

  function mustBeAdmin(req) {
    if (!adminKey || req.headers.authorization !== `Bearer ${adminKey}`) throw new HttpError(401, 'no_admin_key');
  }

  return { routes, staff, blocked, blockedBy, unblock, purge };
}
