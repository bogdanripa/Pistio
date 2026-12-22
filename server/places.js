// How many different places one account may ask about.
//
// Friends see each other only at the same ski area, and the only thing that says where a phone is, is the phone.
// So an account gets a few places a day (home, the way there, a resort or two), not every resort in turn. A place
// is about as wide as a ski area. Kept in memory only, for a day: nothing here is stored, logged or shown.

import { distanceM } from './shake.js';

const DAY_MS = 24 * 3600 * 1000;

/** allow(user, { lat, lon }): true at a place this account was already seen at, or while it has places left. */
export function createPlaces({ max = 4, radiusM = 25000, windowMs = DAY_MS, now = Date.now } = {}) {
  const byUser = new Map();
  let swept = now();

  function sweep(t) {
    if (t - swept < windowMs / 24) return;
    swept = t;
    for (const [user, list] of byUser) if (!list.some((p) => t - p.at < windowMs)) byUser.delete(user);
  }

  return function allow(user, { lat, lon }) {
    const t = now();
    sweep(t);
    const list = (byUser.get(user) || []).filter((p) => t - p.at < windowMs);
    byUser.set(user, list);
    const known = list.find((p) => distanceM(p, { lat, lon }) <= radiusM);
    if (known) { known.at = t; return true; }
    if (list.length >= max) return false;
    list.push({ lat, lon, at: t });
    return true;
  };
}
