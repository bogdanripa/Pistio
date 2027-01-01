// Share a ride (rideshare.js has the rules): offered to friends at the same ski area, followed, ended.

import crypto from 'node:crypto';
import { PIC } from './accounts.js';
import { HttpError, now, readJson, str } from './http.js';
import { LOCATION_MAX_AGE_S, SAME_AREA_M } from './locations.js';
import { ENDED_GRACE_S, SHARE_TTL_S, cleanDestination, isLive, sameWorld, shareJson, visibleShare } from './rideshare.js';

export function shareRoutes({ q, places, meetUps }) {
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

  const routes = {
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
     * share with its followers. Meet-ups I'm in come along (meetups.js), so the apps need no second call.
     * -> { shares: [...], mine: share | null, meetUps: [...] }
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
      return { shares, mine: await myShare(me, t), meetUps: await meetUps.mine(me, t) };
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

  return { routes };
}
