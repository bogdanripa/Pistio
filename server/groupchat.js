// Group chat and unread counts.
//
//  - A group message goes to everyone in the group (friends or not), one-tap or typed, by the same rules as one-to-one
//    ones (messages.js: the codes, the word filter, a moderator's stop, the hourly limit, 14 days, too old after 3 h
//    in a phone's queue). Blocking hides both people's messages from each other here too, and someone who joins sees
//    only what's written from then on.
//  - Unread: a chat is read up to a moment ([chat_reads], by the server's clock: a message's createdAt). Phones send
//    that when a chat is opened, so the numbers agree on all of someone's phones. What arrived before someone's first
//    app with chats ([users.unread_from]) never counts.
//  - The app icon's number is unread messages plus friend requests waiting, the same as on the Friends tab. It goes
//    with each push, only to phones whose app can clear it again ([push_tokens.chat]).
//
// A chat's key: "u:<user id>" for one-to-one, "g:<group id>" for a group (shared ChatKey).

import { isSkiing, REQUEST_TTL_S } from './friendrequests.js';
import { ACTIVE, LINKED } from './groups.js';
import { NOT_BLOCKED, refused } from './moderation.js';
import { allows } from './notifyprefs.js';
import { logPushes } from './push.js';
import { CODES, ID_RE, MAX_QUEUED_S, MESSAGE_RETENTION_S, MESSAGE_SYNC_S, TEXT, URGENT, clean, cleanText, groupText, messageJson } from './messages.js';

export const GROUP_CHAT_SCHEMA = `
CREATE TABLE IF NOT EXISTS group_messages (
  id text PRIMARY KEY,
  group_id text NOT NULL REFERENCES ski_groups(id) ON DELETE CASCADE,
  from_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  code text NOT NULL,
  text text,
  place text,
  place_kind text,
  lat double precision,
  lon double precision,
  eta_min integer,
  reply_to text,
  at double precision NOT NULL,
  created_at double precision NOT NULL
);
CREATE INDEX IF NOT EXISTS group_messages_group ON group_messages (group_id, created_at);
CREATE INDEX IF NOT EXISTS group_messages_from ON group_messages (from_id, created_at);
CREATE TABLE IF NOT EXISTS chat_reads (
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  chat text NOT NULL,
  read_at double precision NOT NULL,
  PRIMARY KEY (user_id, chat)
);
ALTER TABLE users ADD COLUMN IF NOT EXISTS unread_from double precision;
ALTER TABLE push_tokens ADD COLUMN IF NOT EXISTS chat boolean NOT NULL DEFAULT false;
`;

/** At most this many group messages in one GET /api/social. */
const SYNC_MAX = 500;

export const groupMessageJson = (r) => {
  const { toId, ...o } = messageJson(r);
  return { ...o, groupId: r.group_id };
};

/** SQL: group messages [me] may read (`m`), in the groups they're in (`gm`, `g`), since they joined. */
const READABLE = (me, t) => `group_messages m
  JOIN group_members gm ON gm.group_id = m.group_id AND gm.user_id = ${me} AND m.created_at >= COALESCE(gm.joined_at, 0)
  JOIN ski_groups g ON g.id = m.group_id AND ${ACTIVE('g', t)}`;

/** The app icon's number for [me]: unread messages and friend requests waiting for an answer. */
export async function badgeCount(q, me, t) {
  const n = Object.values(await unreadCounts(q, me, t)).reduce((a, b) => a + b, 0);
  const asks = (await q(`SELECT count(*)::int AS n FROM friend_requests WHERE to_id = $1 AND status = 'pending' AND created_at > $2`,
    [me, t - REQUEST_TTL_S])).rows[0].n;
  return n + asks;
}

/** { chat key: unread messages } for [me], without the chats that have none. */
export async function unreadCounts(q, me, t) {
  const r = await q(
    `WITH since AS (SELECT COALESCE((SELECT unread_from FROM users WHERE id = $1), $2) AS at)
     SELECT 'u:' || m.from_id AS chat, count(*)::int AS n
       FROM quick_messages m LEFT JOIN chat_reads r ON r.user_id = $1 AND r.chat = 'u:' || m.from_id
      WHERE m.to_id = $1 AND m.created_at > GREATEST(r.read_at, (SELECT at FROM since)) AND m.created_at > $3
        AND ${LINKED('$1::text', 'm.from_id', '$2')}
      GROUP BY 1
     UNION ALL
     SELECT 'g:' || m.group_id, count(*)::int
       FROM ${READABLE('$1', '$2')} LEFT JOIN chat_reads r ON r.user_id = $1 AND r.chat = 'g:' || m.group_id
      WHERE m.from_id <> $1 AND m.created_at > GREATEST(r.read_at, (SELECT at FROM since)) AND m.created_at > $3
        AND ${NOT_BLOCKED('$1', 'm.from_id')}
      GROUP BY 1`, [me, t, t - MESSAGE_RETENTION_S]);
  return Object.fromEntries(r.rows.map((x) => [x.chat, x.n]));
}

/** The routes. `ctx` is the one messageRoutes gets (the same hourly limit covers both kinds). */
export function groupChatRoutes(ctx) {
  const { q, HttpError, readJson, now, push, limit, log = console } = ctx;

  /** Pushes [row] to everyone else in the group, each in their language; quiet for those on a run, unless it's urgent. */
  async function notify(row, fromName, groupName) {
    try {
      const t = now();
      const urgent = URGENT.has(row.code);
      const to = (await q(
        `SELECT p.user_id, p.token, p.platform, p.env, p.lang, p.chat, p.receipts, l.activity, l.paused, l.updated_at
           FROM group_members gm JOIN push_tokens p ON p.user_id = gm.user_id LEFT JOIN locations l ON l.user_id = gm.user_id
          WHERE gm.group_id = $1 AND gm.user_id <> $2 AND gm.user_id NOT LIKE 'review:%' AND ${NOT_BLOCKED('$2', 'gm.user_id')}
            ${urgent ? '' : `AND ${allows('messages', 'gm.user_id')}`}`, [row.group_id, row.from_id])).rows;
      const data = Object.fromEntries(Object.entries({ kind: 'group_message', name: fromName, groupName, ...groupMessageJson(row), urgent: urgent ? '1' : undefined })
        .filter(([, v]) => v !== null && v !== undefined).map(([k, v]) => [k, String(v)]));
      let gone = [];
      const outs = [];
      // One person's phones at a time (the number on the icon is theirs), a few people at once.
      const people = [...new Set(to.map((x) => x.user_id))];
      const one = async (id) => {
        const phones = to.filter((x) => x.user_id === id);
        const badge = phones.some((x) => x.chat) ? await badgeCount(q, id, t) : undefined;
        for (const p of phones) {
          const lang = p.lang || 'en';
          // Apps from before group chat show it as a group notice (they have no chat to open).
          const out = await push.send([p], { title: groupName, body: `${fromName}: ${groupText(row, lang)}`, quiet: !urgent && isSkiing(p, t),
            data: p.chat ? data : { kind: 'group', groupId: row.group_id }, badge, wake: true });
          gone = gone.concat(out.gone || []);
          outs.push(out);
        }
      };
      for (let i = 0; i < people.length; i += 8) await Promise.all(people.slice(i, i + 8).map(one));
      logPushes(log, 'group message', to.length, outs, urgent ? 0 : to.filter((x) => isSkiing(x, t)).length);
      if (gone.length) await q('DELETE FROM push_tokens WHERE token = ANY($1)', [gone]);
    } catch (e) {
      log.error('group message push:', e.message);
    }
  }

  /**
   * For GET /api/social?chat=1: my groups' messages (the last days and everything unread, oldest first), what I've read
   * up to where, and since when anything counts as unread. The first call from an app with chats starts that clock.
   */
  async function sync(me, t = now()) {
    const from = (await q('UPDATE users SET unread_from = COALESCE(unread_from, $2) WHERE id = $1 RETURNING unread_from', [me, t])).rows[0]?.unread_from ?? t;
    const rows = (await q(
      `SELECT m.* FROM ${READABLE('$1', '$2')} LEFT JOIN chat_reads r ON r.user_id = $1 AND r.chat = 'g:' || m.group_id
        WHERE (m.created_at > $3 OR m.created_at > GREATEST(r.read_at, $4)) AND ${NOT_BLOCKED('$1', 'm.from_id')}
        ORDER BY m.created_at DESC LIMIT ${SYNC_MAX}`, [me, t, t - MESSAGE_SYNC_S, from])).rows;
    const reads = (await q('SELECT chat, read_at FROM chat_reads WHERE user_id = $1', [me])).rows;
    return { groupMessages: rows.reverse().map(groupMessageJson), reads: Object.fromEntries(reads.map((r) => [r.chat, r.read_at])), unreadFrom: from };
  }

  async function purge(t = now()) {
    // A read mark older than any message kept says nothing any more.
    await q('DELETE FROM chat_reads WHERE read_at < $1', [t - MESSAGE_RETENTION_S]);
    return (await q('DELETE FROM group_messages WHERE created_at < $1', [t - MESSAGE_RETENTION_S])).rowCount;
  }

  const routes = {
    /**
     * Write to a group: { id, groupId, code, text?, place?, placeKind?, lat?, lon?, etaMin?, replyTo?, at? }. [id] is made by
     * the phone, so a retry isn't a second message. -> { ok, message }. Errors as in POST /api/messages; 403 not_in_group.
     */
    'POST /api/group-messages': async (req, me) => {
      const b = await readJson(req, 4096);
      const id = typeof b.id === 'string' && ID_RE.test(b.id) ? b.id : null;
      const groupId = typeof b.groupId === 'string' && b.groupId.length <= 64 ? b.groupId : null;
      if (!id || !groupId || !(b.code === TEXT || CODES.includes(b.code))) throw new HttpError(400, 'bad_message');
      const text = b.code === TEXT ? cleanText(b.text) : null;
      if (b.code === TEXT && !text) throw new HttpError(400, 'bad_message');
      const t = now();
      const sentAt = typeof b.at === 'number' && Number.isFinite(b.at) ? Math.min(b.at, t) : t;
      if (t - sentAt > MAX_QUEUED_S) throw new HttpError(410, 'too_old');
      const again = async () => {
        const same = (await q('SELECT * FROM group_messages WHERE id = $1', [id])).rows[0];
        if (same && same.from_id !== me) throw new HttpError(409, 'id_taken');
        return same ? { ok: true, message: groupMessageJson(same) } : null;
      };
      const before = await again();
      if (before) return before;
      const g = (await q(`SELECT g.name FROM ski_groups g JOIN group_members gm ON gm.group_id = g.id AND gm.user_id = $2
                           WHERE g.id = $1 AND ${ACTIVE('g', '$3')}`, [groupId, me, t])).rows[0];
      if (!g) throw new HttpError(403, 'not_in_group');
      if (text) {
        if ((await q('SELECT texts_stopped FROM users WHERE id = $1', [me])).rows[0]?.texts_stopped) throw new HttpError(403, 'texts_stopped');
        if (refused(text)) throw new HttpError(422, 'refused_words');
      }
      if (!limit(me)) throw new HttpError(429, 'slow_down');
      const c = clean(b);
      const row = (await q(
        `INSERT INTO group_messages (id, group_id, from_id, code, text, place, place_kind, lat, lon, eta_min, reply_to, at, created_at)
         VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13) ON CONFLICT (id) DO NOTHING RETURNING *`,
        [id, groupId, me, b.code, text, c.place, c.placeKind, c.lat, c.lon, c.etaMin, c.replyTo, sentAt, t])).rows[0];
      if (!row) return again();
      log.log('group message: sent', JSON.stringify({ code: row.code, queuedS: Math.round(t - sentAt) }));
      const fromName = (await q('SELECT name FROM users WHERE id = $1', [me])).rows[0]?.name || 'Skier';
      setImmediate(() => { notify(row, fromName, g.name).catch(() => {}); });
      return { ok: true, message: groupMessageJson(row) };
    },

    /** I opened a chat: { chat, at }, read up to [at] (the createdAt of the newest message shown). Never goes back. */
    'POST /api/chat-reads': async (req, me) => {
      const b = await readJson(req, 4096);
      const chat = typeof b.chat === 'string' && /^[ug]:.{1,200}$/.test(b.chat) ? b.chat : null;
      if (!chat || typeof b.at !== 'number' || !Number.isFinite(b.at)) throw new HttpError(400, 'bad_read');
      const known = chat[0] === 'g'
        ? await q('SELECT 1 FROM group_members WHERE group_id = $1 AND user_id = $2', [chat.slice(2), me])
        : await q('SELECT 1 FROM users WHERE id = $1', [chat.slice(2)]);
      if (known.rowCount) {
        await q(`INSERT INTO chat_reads (user_id, chat, read_at) VALUES ($1, $2, $3)
                 ON CONFLICT (user_id, chat) DO UPDATE SET read_at = GREATEST(chat_reads.read_at, EXCLUDED.read_at)`, [me, chat, Math.min(b.at, now())]);
      }
      return { ok: true };
    },
  };

  return { routes, sync, purge, notify };
}
