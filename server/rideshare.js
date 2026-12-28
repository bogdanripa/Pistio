import { liveArea } from './areaids.js';
import { worldOf } from './testaccounts.js';
// Share a ride: "I'm heading to Rifugio Graffer, follow me?"
//
// While navigating, a skier can share where they're going with friends who are live at the same ski
// area (the live-location rules). A friend who taps Follow routes there themselves, with their own
// route and ETA; the sharer sees who follows. A share ends when the sharer arrives, stops navigating,
// or after 30 minutes. Only the destination is shared here, never a position.
//
// Pure logic lives here (tested without a database); server.js does the queries.

import { distanceM } from './shake.js';

export const RIDESHARE_SCHEMA = `
CREATE TABLE IF NOT EXISTS ride_shares (
  id text PRIMARY KEY,
  owner_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  area text,
  destination jsonb NOT NULL,
  created_at double precision NOT NULL,
  ends_at double precision NOT NULL,
  ended boolean NOT NULL DEFAULT false,
  ended_at double precision
);
CREATE INDEX IF NOT EXISTS ride_shares_owner ON ride_shares(owner_id);
CREATE INDEX IF NOT EXISTS ride_shares_live ON ride_shares(ends_at) WHERE NOT ended;
CREATE TABLE IF NOT EXISTS ride_share_followers (
  share_id text NOT NULL REFERENCES ride_shares(id) ON DELETE CASCADE,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  since double precision NOT NULL,
  PRIMARY KEY (share_id, user_id)
);
CREATE INDEX IF NOT EXISTS ride_share_followers_user ON ride_share_followers(user_id);
`;

/** A share lasts at most this long (the sharer usually arrives or stops first). */
export const SHARE_TTL_S = 30 * 60;
/** A share I followed stays listed (as ended) this long after it ends, so my app can say so once. */
export const ENDED_GRACE_S = 15 * 60;
/** Shares and their followers are deleted this long after they end. */
export const SHARE_RETENTION_S = 2 * 86400;

const KINDS = new Set(['slope', 'lift_bottom', 'lift_top', 'poi', 'friend', 'place']);

const text = (v, max) => (typeof v === 'string' && v.trim() ? v.trim().slice(0, max) : null);
const finite = (v) => (typeof v === 'number' && Number.isFinite(v) ? v : null);

/**
 * Where the sharer is going, as the apps send it: { lat, lon, name, kind?, ref? } (ref: the slope,
 * lift or hut id, so a follower's app can match it on its own map). Null when it isn't usable.
 */
export function cleanDestination(d) {
  if (!d || typeof d !== 'object') return null;
  const lat = finite(d.lat), lon = finite(d.lon);
  const name = text(d.name, 120);
  if (lat === null || lon === null || Math.abs(lat) > 90 || Math.abs(lon) > 180 || (lat === 0 && lon === 0) || !name) return null;
  const out = { lat: Math.round(lat * 1e6) / 1e6, lon: Math.round(lon * 1e6) / 1e6, name };
  const kind = text(d.kind, 20);
  if (kind && KINDS.has(kind)) out.kind = kind;
  const ref = text(d.ref, 80);
  if (ref) out.ref = ref;
  return out;
}

/** Store-reviewer (`review:`) accounts and real people never see each other's shares, either way. */
export const isReview = (id) => typeof id === 'string' && id.startsWith('review:');
export const sameWorld = (a, b) => worldOf(a) === worldOf(b);

/** No ski area is wider than this: the same area id from further apart means one of the two isn't really there. */
const AREA_SPAN_M = 60000;

/** The live-location rule: same area id when both sides have one, otherwise within [maxM]. A paused or empty spot never matches. */
export function sameArea(mine, theirs, maxM) {
  if (!mine || !theirs) return false;
  if ((mine.lat === 0 && mine.lon === 0) || (theirs.lat === 0 && theirs.lon === 0)) return false;
  const apart = distanceM(mine, theirs);
  return mine.area && theirs.area ? liveArea(mine.area) === liveArea(theirs.area) && apart <= AREA_SPAN_M : apart <= maxM;
}

/** Still going: not ended by the sharer and not past its 30 minutes. */
export const isLive = (row, t) => !row.ended && row.ends_at > t;

/**
 * Whether [viewer] (with their latest location row) may see a friend's share. The caller has already
 * checked the friendship. [owner] is the sharer's location row: they must still be live at the same
 * area, not paused, and the share must belong to the same world (review accounts vs real ones).
 */
export function visibleShare({ viewerId, viewerLoc, ownerId, ownerLoc, share, t, maxAgeS, maxM }) {
  if (!sameWorld(viewerId, ownerId)) return false;
  if (!viewerLoc || viewerLoc.paused || viewerLoc.updated_at < t - maxAgeS) return false;
  if (!ownerLoc || ownerLoc.paused || ownerLoc.updated_at < t - maxAgeS) return false;
  if (share.area && viewerLoc.area && liveArea(share.area) !== liveArea(viewerLoc.area)) return false;
  return sameArea(viewerLoc, ownerLoc, maxM);
}

/** A share as the apps get it. [followers]: [{ id, name, picture? }] (only the sharer gets the people). */
export function shareJson(row, { owner, following = false, followers, followerCount = 0, t }) {
  return {
    id: row.id,
    owner,
    destination: row.destination,
    area: row.area || undefined,
    createdAt: row.created_at,
    endsAt: row.ends_at,
    ended: !isLive(row, t),
    following,
    followerCount: followers ? followers.length : followerCount,
    ...(followers ? { followers } : {}),
  };
}

/**
 * Where a skier is heading, sent with their live location while navigating: a destination like a share's plus
 * `etaAt` (expected arrival, epoch s). Null when missing or unusable; an ETA outside the next 12 h is dropped.
 */
export function cleanHeading(h, now) {
  const d = cleanDestination(h);
  if (!d) return null;
  const eta = finite(h.etaAt);
  if (eta !== null && eta > now - 12 * 3600 && eta < now + 12 * 3600) d.etaAt = Math.round(eta);
  return d;
}

/**
 * When a position was taken, as the app says (`at`, epoch s): a phone that was offline sends its latest fix
 * late, and friends should see its real age. Never in the future, never older than [maxAgeS]; now without one.
 */
export function fixTime(at, now, maxAgeS) {
  const t = finite(at);
  if (t === null) return now;
  return Math.max(now - maxAgeS, Math.min(now, t));
}
