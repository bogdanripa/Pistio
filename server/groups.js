// Ski groups: a crew that lasts (a yearly trip, a club), not just a day.
//
//  - Whoever makes a group picks members from their friends; any member can add more of their own
//    friends or share the group's link (one per group, valid as long as the group). Only the creator
//    removes people, renames, or turns the link off / makes a new one.
//  - Members see each other on the map at the same ski area even if they aren't friends, and can send
//    each other quick messages; two people who are blocked, either way, don't see each other in it at all. Friendship stays a separate, two-sided thing ("Add friend" in the group).
//  - Which group a phone shows ("group mode") is the app's choice and only filters what that phone
//    sees; the server never hides anyone because of it.
//  - Members are told who joined (by the link, or added by whom), who left, and when they were removed.
//    Notices are batched (BATCH_S after the first one) and held while the recipient is on a run or a
//    lift, so a burst of joins is one quiet push between runs.

import crypto from 'node:crypto';
import { isSkiing } from './friendrequests.js';
import { allows } from './notifyprefs.js';
import { NOT_BLOCKED } from './moderation.js';
import { texts } from './texts.js';
import { sendEach } from './push.js';

export const GROUP_SCHEMA = `
ALTER TABLE ski_groups ADD COLUMN IF NOT EXISTS link_id text;
ALTER TABLE group_members ADD COLUMN IF NOT EXISTS joined_at double precision;
ALTER TABLE invites ADD COLUMN IF NOT EXISTS group_link boolean NOT NULL DEFAULT false;
CREATE TABLE IF NOT EXISTS group_notices (
  id bigserial PRIMARY KEY,
  recipient_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  group_id text,
  group_name text NOT NULL,
  kind text NOT NULL,
  who text,
  by_name text,
  created_at double precision NOT NULL,
  sent_at double precision
);
CREATE INDEX IF NOT EXISTS group_notices_due ON group_notices (recipient_id) WHERE sent_at IS NULL;
`;

/** Wait this long after the first notice, so a burst of joins is one push. */
export const BATCH_S = 90;
/** Held while the recipient is on a run; past this it goes anyway (quietly). */
export const MAX_HOLD_S = 3 * 3600;
/** A link lasts as long as the group; the invite row needs a date, so: far away. */
const LINK_TTL_S = 20 * 365 * 86400;
export const MAX_MEMBERS = 50;

/** A group that hasn't ended (groups made by older apps could end on a date). */
export const ACTIVE = (g, t) => `(${g}.expires_at IS NULL OR ${g}.expires_at > ${t})`;

/**
 * SQL that's true when $a and $b may see each other at the same ski area and message each other:
 * friends, or in a group together, and neither has blocked the other. [t] is the SQL for "now".
 */
export const LINKED = (a, b, t) => `(${NOT_BLOCKED(a, b)} AND (EXISTS (SELECT 1 FROM friendships f WHERE f.user_id = ${a} AND f.friend_id = ${b})
  OR EXISTS (SELECT 1 FROM group_members ga JOIN group_members gb ON gb.group_id = ga.group_id
               JOIN ski_groups gg ON gg.id = ga.group_id
              WHERE ga.user_id = ${a} AND gb.user_id = ${b} AND ${ACTIVE('gg', t)})))`;

/** Names that already say "group", so the sentence doesn't say it twice. */
const SAYS_GROUP = { en: /\b(group|crew)$/i, ro: /\b(grup|grupul|gașca|gasca)\b/i,
  it: /\b(gruppo|crew)\b/i, pl: /\b(grupa|ekipa|crew)\b/i, fr: /\b(groupe|bande|crew)\b/i, de: /(gruppe|crew)\b/i };

function groupPhrase(groupName, lang) {
  const t = texts(lang);
  const name = (groupName || '').trim() || t('crew');
  return t(SAYS_GROUP[t.lang].test(name) ? 'groupNamedAlready' : 'groupNamed', { name });
}

/** One notice as a sentence, in the recipient's language. */
export function noticeText(n, lang) {
  const t = texts(lang);
  const group = groupPhrase(n.group_name, lang);
  const who = n.who || t('someone');
  switch (n.kind) {
    case 'joined_link': return t('joinedByLink', { who, group });
    case 'joined_by': return t('joinedByInvite', { who, group, by: n.by_name });
    case 'added_you': return t('addedYou', { group, by: n.by_name });
    case 'left': return t('leftGroup', { who, group });
    case 'removed_you': return t('removedYou', { group });
    default: return '';
  }
}

/** The push for a batch of notices (oldest first): one sentence, or the first few and "N more". */
export function noticePush(list, lang) {
  const t = texts(lang);
  const lines = list.map((n) => noticeText(n, lang)).filter(Boolean);
  const names = [...new Set(list.map((n) => n.group_name))];
  const title = names.length === 1 ? names[0] : t('yourGroups');
  const shown = lines.slice(0, 3);
  const more = lines.length - shown.length;
  if (more > 0) shown.push(t('andMore', { n: more }));
  return { title, body: shown.join('\n') };
}

export function groupRoutes(ctx) {
  const { q, HttpError, readJson, str, now, push, social, log = console, batchS = BATCH_S } = ctx;

  async function group(id) {
    const g = (await q(`SELECT id, name, owner_id, link_id, expires_at FROM ski_groups WHERE id = $1`, [id])).rows[0];
    if (!g || (g.expires_at && g.expires_at <= now())) throw new HttpError(404, 'no_group');
    return g;
  }
  async function memberIds(groupId) {
    return (await q('SELECT user_id FROM group_members WHERE group_id = $1', [groupId])).rows.map((r) => r.user_id);
  }
  async function mustBeMember(groupId, me) {
    const g = await group(groupId);
    const ids = await memberIds(groupId);
    if (!ids.includes(me)) throw new HttpError(403, 'not_in_group');
    return { g, ids };
  }
  async function nameOf(id) {
    return (await q('SELECT name FROM users WHERE id = $1', [id])).rows[0]?.name || null;
  }
  /** Of [ids], those who are my friends (the only people I can put in a group). */
  async function myFriends(me, ids) {
    if (!ids.length) return [];
    return (await q('SELECT friend_id FROM friendships WHERE user_id = $1 AND friend_id = ANY($2)', [me, ids])).rows
      .map((r) => r.friend_id);
  }
  /** [about]: the ids of the people it names. Whoever is blocked with one of them, either way, isn't told. */
  async function notice(recipients, g, kind, who, by, about = []) {
    const t = now();
    const to = (await q(`SELECT r.id FROM unnest($1::text[]) AS r(id)
                          WHERE NOT EXISTS (SELECT 1 FROM unnest($2::text[]) AS a(id) WHERE NOT ${NOT_BLOCKED('r.id', 'a.id')})`,
      [recipients, about])).rows.map((r) => r.id);
    for (const r of to) {
      if (r.startsWith('review:')) continue;
      await q(`INSERT INTO group_notices (recipient_id, group_id, group_name, kind, who, by_name, created_at)
               VALUES ($1, $2, $3, $4, $5, $6, $7)`, [r, g.id, g.name, kind, who, by, t]);
    }
  }
  async function addMembers(g, ids) {
    const t = now();
    for (const id of ids) {
      await q('INSERT INTO group_members (group_id, user_id, joined_at) VALUES ($1, $2, $3) ON CONFLICT DO NOTHING', [g.id, id, t]);
    }
  }

  /** Someone came in through an invite: tell the others. Called from POST /api/invites/:id/accept. */
  async function joined(groupId, me, viaLink, inviterId) {
    const g = await group(groupId);
    const others = (await memberIds(groupId)).filter((id) => id !== me && (viaLink || id !== inviterId));
    const who = await nameOf(me);
    if (viaLink) await notice(others, g, 'joined_link', who, null, [me]);
    else await notice(others, g, 'joined_by', who, await nameOf(inviterId), [me, inviterId]);
  }

  /** Sends what's due: one push per person with everything since their last one. */
  async function flush(t = now()) {
    await q('DELETE FROM group_notices WHERE created_at < $1', [t - 7 * 86400]);
    const due = (await q(
      `SELECT recipient_id, min(created_at) AS first FROM group_notices WHERE sent_at IS NULL GROUP BY recipient_id`)).rows;
    let sent = 0;
    for (const { recipient_id: to, first } of due) {
      if (t < first + batchS) continue;
      const loc = (await q('SELECT activity, paused, updated_at FROM locations WHERE user_id = $1', [to])).rows[0];
      const onRun = isSkiing(loc, t);
      if (onRun && t < first + MAX_HOLD_S) continue;
      const pending = (await q(
        'SELECT id, group_id, group_name, kind, who, by_name FROM group_notices WHERE recipient_id = $1 AND sent_at IS NULL ORDER BY created_at',
        [to])).rows;
      if (!pending.length) continue;
      await q('UPDATE group_notices SET sent_at = $2 WHERE id = ANY($1)', [pending.map((p) => p.id), t]);
      try {
        const tokens = (await q(`SELECT token, platform, env, lang FROM push_tokens WHERE user_id = $1 AND ${allows('groups')}`, [to])).rows;
        const out = await sendEach(q, push, tokens, (lang) => ({
          ...noticePush(pending, lang), quiet: onRun,
          data: { kind: 'group', groupId: pending[pending.length - 1].group_id || '' },
        }));
        sent += out.sent ? 1 : 0;
      } catch (e) {
        log.error('group push:', e.message);
      }
    }
    return sent;
  }

  async function linkInvite(g, me, reset) {
    if (g.link_id && !reset) {
      const inv = (await q('SELECT id, from_id, extract(epoch FROM created_at)::float8 AS created_at, expires_at FROM invites WHERE id = $1',
        [g.link_id])).rows[0];
      if (inv) return inv;
    }
    if (g.link_id) await q('DELETE FROM invites WHERE id = $1', [g.link_id]);
    const id = crypto.randomUUID();
    const t = now();
    await q(`INSERT INTO invites (id, from_id, group_id, group_name, expires_at, group_link)
             VALUES ($1, $2, $3, $4, $5, true)`, [id, me, g.id, g.name, t + LINK_TTL_S]);
    await q('UPDATE ski_groups SET link_id = $2 WHERE id = $1', [g.id, id]);
    return { id, from_id: me, created_at: t, expires_at: t + LINK_TTL_S };
  }

  /** My account is going: groups I made pass to their longest-standing other member, and notices lose my name. */
  async function forget(me) {
    await q(`UPDATE ski_groups g SET owner_id = COALESCE((SELECT m.user_id FROM group_members m WHERE m.group_id = g.id AND m.user_id <> $1
               ORDER BY m.joined_at NULLS FIRST, m.user_id LIMIT 1), g.owner_id) WHERE g.owner_id = $1`, [me]);
    await q(`DELETE FROM group_notices n USING users u WHERE u.id = $1 AND (n.who = u.name OR n.by_name = u.name)
               AND n.group_id IN (SELECT group_id FROM group_members WHERE user_id = $1)`, [me]);
  }

  const routes = {
    /** A new group: { id?, name, memberIds: [friend ids] }. -> { group, ...social } */
    'POST /api/groups': async (req, me) => {
      const b = await readJson(req);
      const name = str(b.name, 80);
      if (!name) throw new HttpError(400, 'no_name');
      const id = str(b.id, 64) || crypto.randomUUID();
      const ex = (await q('SELECT owner_id FROM ski_groups WHERE id = $1', [id])).rows[0];
      if (ex && ex.owner_id !== me) throw new HttpError(409, 'group_taken');
      const wanted = Array.isArray(b.memberIds) ? b.memberIds.filter((x) => typeof x === 'string').slice(0, MAX_MEMBERS) : [];
      const friends = await myFriends(me, wanted);
      if (!ex) await q('INSERT INTO ski_groups (id, name, owner_id, created_at) VALUES ($1, $2, $3, $4)', [id, name, me, now()]);
      const g = { id, name };
      const before = await memberIds(id);
      await addMembers(g, [me, ...friends]);
      const fresh = friends.filter((f) => !before.includes(f));
      await notice(fresh, g, 'added_you', null, await nameOf(me));
      log.log(`group made: ${fresh.length} member(s) added`);
      const state = await social(me);
      return { group: state.groups.find((x) => x.id === id), ...state };
    },

    /** Any member adds their own friends: { memberIds }. */
    'POST /api/groups/:id/members': async (req, me, params) => {
      const { g, ids } = await mustBeMember(params.id, me);
      const b = await readJson(req);
      const wanted = Array.isArray(b.memberIds) ? b.memberIds.filter((x) => typeof x === 'string') : [];
      const fresh = (await myFriends(me, wanted)).filter((f) => !ids.includes(f)).slice(0, Math.max(0, MAX_MEMBERS - ids.length));
      await addMembers(g, fresh);
      const by = await nameOf(me);
      await notice(fresh, g, 'added_you', null, by);
      for (const f of fresh) await notice(ids.filter((x) => x !== me), g, 'joined_by', await nameOf(f), by, [f, me]);
      const state = await social(me);
      return { group: state.groups.find((x) => x.id === g.id), ...state };
    },

    /** The creator removes someone. */
    'DELETE /api/groups/:id/members/:uid': async (_req, me, params) => {
      const g = await group(params.id);
      if (g.owner_id !== me) throw new HttpError(403, 'not_owner');
      if (params.uid === me) throw new HttpError(400, 'leave_instead');
      const r = await q('DELETE FROM group_members WHERE group_id = $1 AND user_id = $2', [g.id, params.uid]);
      // The link they came in with, and any invite they sent for this group, stop working: removed means removed.
      // The next time someone shares the group, it gets a new link.
      await q('DELETE FROM invites WHERE group_id = $1 AND (group_link OR from_id = $2)', [g.id, params.uid]);
      await q('UPDATE ski_groups SET link_id = NULL WHERE id = $1', [g.id]);
      if (r.rowCount) await notice([params.uid], g, 'removed_you', null, null);
      return social(me);
    },

    /** The creator renames the group: { name }. */
    'PUT /api/groups/:id': async (req, me, params) => {
      const g = await group(params.id);
      if (g.owner_id !== me) throw new HttpError(403, 'not_owner');
      const name = str((await readJson(req)).name, 80);
      if (!name) throw new HttpError(400, 'no_name');
      await q('UPDATE ski_groups SET name = $2 WHERE id = $1', [g.id, name]);
      await q('UPDATE invites SET group_name = $2 WHERE group_id = $1', [g.id, name]);
      return social(me);
    },

    /**
     * The group's link (any member), made on first ask and kept for the group's life. { reset: true }
     * (creator only) replaces it, so the old one stops working. -> { invite } for the app to encode.
     */
    'POST /api/groups/:id/link': async (req, me, params) => {
      const { g } = await mustBeMember(params.id, me);
      const reset = (await readJson(req))?.reset === true;
      if (reset && g.owner_id !== me) throw new HttpError(403, 'not_owner');
      const inv = await linkInvite(g, me, reset);
      // The link carries the name of whoever made it; when we're blocked, either way, it carries mine.
      const from = (await q(`SELECT ${NOT_BLOCKED('$1::text', '$2::text')} AS ok`, [me, inv.from_id])).rows[0].ok ? inv.from_id : me;
      return {
        invite: {
          id: inv.id, fromId: from, fromName: (await nameOf(from)) || '', groupId: g.id, groupName: g.name,
          createdAt: inv.created_at ?? now(), expiresAt: inv.expires_at,
        },
      };
    },

    /** The creator turns the link off. */
    'DELETE /api/groups/:id/link': async (_req, me, params) => {
      const g = await group(params.id);
      if (g.owner_id !== me) throw new HttpError(403, 'not_owner');
      if (g.link_id) await q('DELETE FROM invites WHERE id = $1', [g.link_id]);
      await q('UPDATE ski_groups SET link_id = NULL WHERE id = $1', [g.id]);
      return { ok: true };
    },

    /** I leave. The others are told; if I made it, the longest-standing member takes over. */
    'POST /api/groups/:id/leave': async (_req, me, params) => {
      const g = (await q('SELECT id, name, owner_id FROM ski_groups WHERE id = $1', [params.id])).rows[0];
      const r = await q('DELETE FROM group_members WHERE group_id = $1 AND user_id = $2', [params.id, me]);
      if (!g || !r.rowCount) return { ok: true };
      const left = await q(
        'SELECT user_id FROM group_members WHERE group_id = $1 ORDER BY joined_at NULLS FIRST, user_id', [g.id]);
      if (!left.rowCount) {
        await q('DELETE FROM ski_groups WHERE id = $1', [g.id]);
        await q('DELETE FROM invites WHERE group_id = $1 AND group_link', [g.id]);
        return { ok: true };
      }
      if (g.owner_id === me) await q('UPDATE ski_groups SET owner_id = $2 WHERE id = $1', [g.id, left.rows[0].user_id]);
      await notice(left.rows.map((x) => x.user_id), g, 'left', await nameOf(me), null, [me]);
      return { ok: true };
    },
  };

  return { routes, flush, joined, forget };
}
