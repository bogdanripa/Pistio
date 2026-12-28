// Becoming friends in person or by link: invites, shaking two phones; and no longer being friends.

import { NO_NAME, PIC } from './accounts.js';
import { attributeSignup, badgeStep } from './founders.js';
import { ACTIVE, MAX_MEMBERS } from './groups.js';
import { HttpError, now, num, readJson, str } from './http.js';
import { sameWorld } from './rideshare.js';

export function inviteRoutes({ q, pool, verify, shakes, social, groups, moderation, saveUser }) {
  async function inGroup(groupId, user) {
    return (await q('SELECT 1 FROM group_members WHERE group_id = $1 AND user_id = $2', [groupId, user])).rowCount > 0;
  }

  /**
   * How long a phone's request may stay open, in ms. Newer apps say ({ wait } in seconds) and ask again. An older
   * Android app doesn't, and there a request without an answer was cut after 15 s and sent again, up to four times,
   * until it said "No connection" (logs of 24 and 26 December 2026): it gets its answer before that.
   */
  function waitFor(req, wait) {
    const s = num(wait);
    if (s !== null) return Math.max(2, Math.min(s, 15)) * 1000;
    return /^Dalvik\//.test(req.headers['user-agent'] || '') ? 12000 : undefined;
  }

  /** How a shake went, in the usage logs from the server's side: the evening review sees who didn't find each other. */
  function logShake(me, at, event, data) {
    q(`INSERT INTO logs (ts, user_id, platform, level, category, event, data)
       VALUES (to_timestamp($1), $2, 'server', 'info', 'friends', $3, $4)`, [at, me, event, JSON.stringify(data)])
      .catch((e) => console.error(`shake log: ${e.message}`));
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

  const routes = {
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
      await saveUser(who, null, { web: true });
      const r = await acceptInvite(who.id, params.id);
      return { joined: r.joined, name: who.name === NO_NAME ? undefined : who.name, friend: r.friend?.name, group: r.group?.name };
    },

    /**
     * Shake to add a friend, step 1 { lat?, lon?, accuracy?, wait?, again? }: waits up to [wait] s (15) for others
     * shaking nearby, on any platform. [again]: the same shake, asked once more. -> { people: [{ id, name, picture? }] }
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
      const ids = await shakes.shake(me, pos, new Set(fr.rows.map((r) => r.friend_id)), { wait: waitFor(req, b.wait), again: b.again === true });
      // Whether it worked, never where: a shake that finds nobody leaves no other trace.
      logShake(me, asked, 'shake', { found: ids.length, position: 'lat' in pos, waited_s: Math.round((now() - asked) * 10) / 10,
        again: b.again === true || undefined, ...shakes.outcome(me) });
      if (!ids.length) return { people: [] };
      const r = await q(`SELECT id, name, ${PIC('users')} AS picture FROM users WHERE id = ANY($1)`, [ids]);
      return { people: ids.map((id) => r.rows.find((u) => u.id === id)).filter(Boolean)
        .map((u) => ({ id: u.id, name: u.name, picture: u.picture || undefined })) };
    },

    /**
     * Step 2 { id, wait? }: I confirmed this person. Waits up to [wait] s (30) for them to confirm me too; only then
     * are we friends (both ways). -> { matched: false } or { matched: true, joined, friend, friends, groups }
     */
    'POST /api/shake/pick': async (req, me) => {
      const b = await readJson(req);
      const them = str(b.id, 200);
      if (!them) throw new HttpError(400, 'no_id');
      let mutual;
      const asked = now();
      // Asked again after the answer got lost: they confirmed too, and it's done.
      const already = (await q("SELECT 1 FROM friendships WHERE user_id = $1 AND friend_id = $2 AND via_invite = 'shake'", [me, them])).rowCount > 0;
      try { mutual = already || await shakes.pick(me, them, { wait: waitFor(req, b.wait) }); } catch { throw new HttpError(409, 'not_shaken'); }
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

    'DELETE /api/friends/:id': async (_req, me, params) => {
      await q('DELETE FROM friendships WHERE (user_id = $1 AND friend_id = $2) OR (user_id = $2 AND friend_id = $1)',
        [me, params.id]);
      return { ok: true };
    },
  };

  return { routes };
}
