// Checkmarks on messages: sent, delivered, read.
//
//  - Sent: the server has it (the answer to POST /api/messages).
//  - Delivered: it's on a phone of the person it's for. Kept per message ([message_receipts]), never "everything up to
//    now": a push can get lost while a later one arrives. A phone gets a message in GET /api/social, or in a push that
//    it confirms with POST /api/message-receipts.
//  - Read: they've opened the chat since (chat_reads, groupchat.js).
//  - In a group: once everyone who was in it when the message was written (and still is) has it, or has read it. People
//    blocked either way don't count, so the marks don't give a block away.
//
// Only who wrote a message sees its marks. The sender's phone gets them with GET /api/social?chat=1 and, while that
// chat is open, from GET /api/message-receipts. Someone on an app from before group chat (build 42) gets no further than delivered.

import { ACTIVE, LINKED } from './groups.js';
import { NOT_BLOCKED } from './moderation.js';
import { ID_RE, MESSAGE_RETENTION_S, MESSAGE_SYNC_S } from './messages.js';

export const RECEIPT_SCHEMA = `
CREATE TABLE IF NOT EXISTS message_receipts (
  message_id text NOT NULL,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  at double precision NOT NULL,
  PRIMARY KEY (message_id, user_id)
);
CREATE INDEX IF NOT EXISTS message_receipts_at ON message_receipts (at);
ALTER TABLE push_tokens ADD COLUMN IF NOT EXISTS receipts boolean NOT NULL DEFAULT false;
`;

/** At most this many messages confirmed in one call. */
const MAX_IDS = 50;

export function receiptRoutes({ q, HttpError, readJson, now, log = console }) {
  /** [ids] are on a phone of [me]'s. Only messages written to me count, whatever a phone sends. Returns how many are new. */
  async function delivered(me, ids, t = now()) {
    if (!ids.length) return 0;
    return (await q(
      `INSERT INTO message_receipts (message_id, user_id, at)
         SELECT m.id, $1::text, $3::double precision FROM quick_messages m WHERE m.id = ANY($2) AND m.to_id = $1
         UNION
         SELECT m.id, $1::text, $3::double precision FROM group_messages m JOIN group_members gm ON gm.group_id = m.group_id AND gm.user_id = $1
          WHERE m.id = ANY($2) AND m.from_id <> $1 AND m.created_at >= COALESCE(gm.joined_at, 0)
       ON CONFLICT DO NOTHING`, [me, ids, t])).rowCount;
  }

  /**
   * { message id: 'delivered' | 'read' } for what [me] wrote in the last MESSAGE_SYNC_S, in one [chat] or in all.
   * Messages that are only sent aren't in it.
   */
  async function marks(me, chat = null, t = now()) {
    const r = await q(
      `SELECT x.id, x.read FROM (
         SELECT m.id, COALESCE(r.read_at >= m.created_at, false) AS read,
                EXISTS (SELECT 1 FROM message_receipts d WHERE d.message_id = m.id AND d.user_id = m.to_id) AS got
           FROM quick_messages m LEFT JOIN chat_reads r ON r.user_id = m.to_id AND r.chat = 'u:' || m.from_id
          WHERE m.from_id = $1 AND m.created_at > $2 AND ($4::text IS NULL OR $4 = 'u:' || m.to_id)
            AND ${LINKED('$1::text', 'm.to_id', '$3')}
         UNION ALL
         SELECT m.id, bool_and(COALESCE(r.read_at >= m.created_at, false)),
                bool_and(COALESCE(r.read_at >= m.created_at, false) OR d.message_id IS NOT NULL)
           FROM group_messages m
           JOIN ski_groups g ON g.id = m.group_id AND ${ACTIVE('g', '$3')}
           JOIN group_members me ON me.group_id = m.group_id AND me.user_id = $1
           JOIN group_members gm ON gm.group_id = m.group_id AND gm.user_id <> $1 AND COALESCE(gm.joined_at, 0) <= m.created_at
           LEFT JOIN chat_reads r ON r.user_id = gm.user_id AND r.chat = 'g:' || m.group_id
           LEFT JOIN message_receipts d ON d.message_id = m.id AND d.user_id = gm.user_id
          WHERE m.from_id = $1 AND m.created_at > $2 AND ($4::text IS NULL OR $4 = 'g:' || m.group_id)
            AND ${NOT_BLOCKED('$1', 'gm.user_id')}
          GROUP BY m.id
       ) x WHERE x.read OR x.got`, [me, t - MESSAGE_SYNC_S, t, chat]);
    return Object.fromEntries(r.rows.map((x) => [x.id, x.read ? 'read' : 'delivered']));
  }

  async function purge(t = now()) {
    return (await q('DELETE FROM message_receipts WHERE at < $1', [t - MESSAGE_RETENTION_S])).rowCount;
  }

  const routes = {
    /** A push brought these to my phone: { ids }. Unknown ones, and ones not written to me, are ignored. */
    'POST /api/message-receipts': async (req, me) => {
      const b = await readJson(req, 8192);
      if (!Array.isArray(b.ids) || !b.ids.length || b.ids.length > MAX_IDS || !b.ids.every((x) => typeof x === 'string' && ID_RE.test(x))) {
        throw new HttpError(400, 'bad_receipt');
      }
      const n = await delivered(me, b.ids);
      // How many, never whose or what.
      log.log('messages: delivered', JSON.stringify({ via: 'push', asked: b.ids.length, new: n }));
      return { ok: true };
    },

    /** ?chat=u:<id> or g:<id>: how far my messages there have got. -> { receipts: { id: 'delivered' | 'read' } } */
    'GET /api/message-receipts': async (req, me) => {
      const chat = new URL(req.url, 'http://x').searchParams.get('chat');
      if (!chat || !/^[ug]:.{1,200}$/.test(chat)) throw new HttpError(400, 'bad_chat');
      return { receipts: await marks(me, chat) };
    },
  };

  return { routes, delivered, marks, purge };
}
