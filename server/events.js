// Events: listings Pistio's staff publish, for skiers (issue 159). Rules in eventrules.js, web pages in eventpages.js,
// the staff page in eventadmin.js.
//
// - The feed is the same for everyone and carries each listing's audience rule. The phone decides what matches, so where
//   someone is never comes here. The server knows only the home country, and uses it for "new event" pushes.
// - Pushes, all through push.js: new listings (one a day at most, everything new in one notice); reminders, changes and the
//   organizer's messages (partners.js) for the events someone is going to (event_saves). Nothing routine from 21:00 to 8:00
//   where the recipient is, and nothing while they ski; only a message close to the event still comes, without sound.
// - Every notice is claimed in event_notices first, so an event is announced or reminded of once per account and date,
//   on however many phones. One that couldn't be sent is tried again while it's still useful.
// - Only phones that say their time zone (builds with Events) get any.

import { allows } from './notifyprefs.js';
import { onlyDayPosition, DAY_POSITION_QUIET_S } from './friendrequests.js';
import { RECORDING_WINDOW_S } from './versions.js';
import { texts } from './texts.js';
import { NOT_BLOCKED } from './moderation.js';
import { addDays, dateRange, discoverableUntil, isCountry, isMultiDay, isQuiet, isZone, localParts, matches, placeOf, reminder } from './eventrules.js';

export const EVENTS_SCHEMA = `
CREATE TABLE IF NOT EXISTS events (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  slug text NOT NULL UNIQUE,
  status text NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'published', 'postponed', 'cancelled', 'archived')),
  data jsonb NOT NULL,
  starts_at double precision,
  ends_at double precision,
  published_at double precision,
  occurrence integer NOT NULL DEFAULT 1,
  change_seq integer NOT NULL DEFAULT 0,
  changed_at double precision,
  cover_version bigint,
  version integer NOT NULL DEFAULT 1,
  created_at double precision NOT NULL,
  updated_at double precision NOT NULL
);
CREATE TABLE IF NOT EXISTS event_covers (
  event_id uuid PRIMARY KEY REFERENCES events(id) ON DELETE CASCADE,
  type text NOT NULL,
  bytes bytea NOT NULL
);
CREATE TABLE IF NOT EXISTS event_history (
  id bigserial PRIMARY KEY,
  event_id uuid NOT NULL REFERENCES events(id) ON DELETE CASCADE,
  at double precision NOT NULL,
  staff text NOT NULL,
  action text NOT NULL,
  changes jsonb NOT NULL DEFAULT '{}'
);
CREATE INDEX IF NOT EXISTS event_history_event ON event_history(event_id, id);
CREATE TABLE IF NOT EXISTS event_saves (
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  event_id uuid NOT NULL REFERENCES events(id) ON DELETE CASCADE,
  saved_at double precision NOT NULL,
  change_seq integer NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id, event_id)
);
CREATE INDEX IF NOT EXISTS event_saves_event ON event_saves(event_id);
CREATE TABLE IF NOT EXISTS event_notices (
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  event_id uuid NOT NULL REFERENCES events(id) ON DELETE CASCADE,
  kind text NOT NULL,
  occurrence integer NOT NULL,
  at double precision NOT NULL,
  tries integer NOT NULL DEFAULT 1,
  done boolean NOT NULL DEFAULT false,
  pushed boolean NOT NULL DEFAULT false,
  PRIMARY KEY (user_id, event_id, kind, occurrence)
);
-- Whose event it is: the Google address that manages it at /partners. Whoever made it, unless staff say otherwise.
ALTER TABLE events ADD COLUMN IF NOT EXISTS owner text;
UPDATE events e SET owner = (SELECT lower(h.staff) FROM event_history h WHERE h.event_id = e.id ORDER BY h.id LIMIT 1) WHERE owner IS NULL;
CREATE INDEX IF NOT EXISTS events_owner ON events(owner);
-- What an organizer wrote to everyone going. One that was taken back stays, unseen, so that it still counts for the limit.
CREATE TABLE IF NOT EXISTS event_messages (
  id serial PRIMARY KEY,
  event_id uuid NOT NULL REFERENCES events(id) ON DELETE CASCADE,
  at double precision NOT NULL,
  text text NOT NULL,
  author text NOT NULL,
  removed_at double precision
);
CREATE INDEX IF NOT EXISTS event_messages_event ON event_messages(event_id, id);
-- They tapped "I'm going", which says that friends see it. An event saved in an app before that (build 46) stays private.
ALTER TABLE event_saves ADD COLUMN IF NOT EXISTS friends boolean NOT NULL DEFAULT false;
ALTER TABLE users ADD COLUMN IF NOT EXISTS home_country text;
ALTER TABLE push_tokens ADD COLUMN IF NOT EXISTS tz text;
`;

/** A listing is news for this long after it was published. */
export const FRESH_S = 7 * 86400;
/** Listings published together go out as one notice: wait until nothing new has been published for this long. */
export const SETTLE_S = 30 * 60;
/** At most one "new events" notice a day. */
const DIGEST_EVERY_S = 20 * 3600;
const CHANGE_TTL_S = 48 * 3600;
/** From this long before the start until the end, a message can't wait for a ski day to finish. */
const SOON_S = 3 * 3600;
/** Someone going, as counted: not the stores' reviewers. */
export const GOING = "(SELECT count(*)::int FROM event_saves s WHERE s.event_id = e.id AND s.user_id NOT LIKE 'review:%')";
const MAX_TRIES = 4;
/** Saves are deleted this long after the event, and marks of what was sent after two months. */
const SAVE_KEPT_S = 30 * 86400;
const NOTICE_KEPT_S = 60 * 86400;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const PUBLIC = "('published', 'postponed', 'cancelled')";

/** A listing as the apps get it. */
export function eventJson(e) {
  return {
    id: e.id, slug: e.slug, status: e.status, ...e.data, startsAt: e.starts_at, endsAt: e.ends_at, publishedAt: e.published_at,
    occurrence: e.occurrence, cover: e.cover_version ? `/api/events/${e.slug}/cover?v=${e.cover_version}` : undefined,
  };
}

export const isDiscoverable = (e, t) => e.status === 'published' && discoverableUntil(e.data) > t;

/** What a notice says, in [lang]. kind: 'new' (one or several events), 'remind', 'change', 'message' (from its organizer). */
export function noticeText(kind, events, lang, t, tz) {
  const say = texts(lang); const e = events[0]; const d = e.data;
  const title = d.title[say.lang] || d.title.en;
  if (kind === 'message') return { title, body: e.message };
  const dates = dateRange(d, say.lang, localParts(t, tz).date.slice(0, 4));
  const about = [dates, placeOf(d, say.lang), ...(d.availability === 'soldOut' ? [say('eventSoldOut')] : [])].join(' · ');
  if (kind === 'new' && events.length > 1) {
    const names = events.map((x) => x.data.title[say.lang] || x.data.title.en);
    const shown = names.slice(0, 3);
    return { title: say('eventsNew', { n: names.length }), body: names.length > 3 ? `${shown.join(', ')} ${say('andMore', { n: names.length - 3 })}` : shown.join(', ') };
  }
  if (kind === 'new') return { title: `${title} · ${dates}`, body: about.slice(dates.length + 3) };
  if (kind === 'change') {
    const what = e.status === 'cancelled' ? 'eventCancelled' : e.status === 'postponed' ? 'eventPostponed' : 'eventChanged';
    return { title: say(what, { title }), body: e.status === 'postponed' ? say('eventPostponedBody') : [about, d.startTime].filter(Boolean).join(' · ') };
  }
  const today = localParts(t, d.tz).date;
  const when = isMultiDay(d) ? 'eventInAWeek' : !d.startTime ? 'eventTomorrow'
    : e.starts_at - t <= 75 * 60 ? 'eventInAnHour' : d.startDate === addDays(today, 1) ? 'eventTomorrowAt' : 'eventTodayAt';
  return { title: say(when, { title, time: d.startTime }), body: about };
}

export function eventRoutes({ q, HttpError, readJson, now, push, RAW, limit = () => true, notifyAdmin = async () => {}, log = console }) {
  const publicEvent = async (slug) => {
    const e = (await q(`SELECT * FROM events WHERE slug = $1 AND status IN ${PUBLIC}`, [slug])).rows[0];
    if (!e) throw new HttpError(404, 'unknown_event');
    return e;
  };
  const routes = {
    /** Every listing still worth going to (discoverableUntil), soonest first, with its audience rule: the phone decides which it shows. */
    'GET /api/events': async () => {
      const t = now();
      const r = await q("SELECT * FROM events WHERE status = 'published' AND ends_at > $1 ORDER BY starts_at, slug", [t]);
      return { now: t, events: r.rows.filter((e) => isDiscoverable(e, t)).map(eventJson) };
    },

    /** One listing by its address, also while it's on, cancelled or over. */
    'GET /api/events/:slug': async (_req, _me, { slug }) => ({ now: now(), event: eventJson(await publicEvent(slug)) }),

    'GET /api/events/:slug/cover': async (_req, _me, { slug }, res) => {
      const c = (await q(`SELECT c.type, c.bytes FROM event_covers c JOIN events e ON e.id = c.event_id WHERE e.slug = $1 AND e.status IN ${PUBLIC}`, [slug])).rows[0];
      if (!c) throw new HttpError(404, 'no_cover');
      res.writeHead(200, { 'content-type': c.type, 'cache-control': 'public, max-age=31536000, immutable', 'content-length': c.bytes.length, 'x-content-type-options': 'nosniff' });
      res.end(c.bytes);
      return RAW;
    },

    /**
     * The events I'm going to, as they are now, with what their organizers wrote, newest first, and whether friends see it
     * (shown). friends: { event id: [user id] }, my friends going to any event that's still ahead or on.
     */
    'GET /api/event-saves': async (_req, me) => {
      const r = await q(`SELECT e.*, s.saved_at, s.friends AS shown FROM event_saves s JOIN events e ON e.id = s.event_id WHERE s.user_id = $1 AND e.status IN ${PUBLIC} ORDER BY e.starts_at`, [me]);
      const said = (await q('SELECT id, event_id, at, text FROM event_messages WHERE event_id = ANY($1::uuid[]) AND removed_at IS NULL ORDER BY id DESC', [r.rows.map((e) => e.id)])).rows;
      const friends = {};
      for (const f of (await q(`SELECT s.event_id, s.user_id FROM friendships f JOIN event_saves s ON s.user_id = f.friend_id AND s.friends JOIN events e ON e.id = s.event_id
        WHERE f.user_id = $1 AND e.status IN ('published', 'postponed') AND e.ends_at > $2 AND ${NOT_BLOCKED('f.user_id', 'f.friend_id')} ORDER BY s.saved_at`, [me, now()])).rows) (friends[f.event_id] ||= []).push(f.user_id);
      return { now: now(), friends, events: r.rows.map((e) => {
        const messages = said.filter((m) => m.event_id === e.id).slice(0, 50).map((m) => ({ id: String(m.id), at: m.at, text: m.text }));
        return { ...eventJson(e), ...(e.shown ? { shown: true } : {}), ...(messages.length ? { messages } : {}) };
      }) };
    },
    /** An organizer's message that isn't all right: staff hear of it and can take it down. */
    'POST /api/event-messages/:id/report': async (_req, me, { id }) => {
      const m = /^\d{1,9}$/.test(id) ? (await q(`SELECT m.text, e.data, e.id FROM event_messages m JOIN events e ON e.id = m.event_id JOIN event_saves s ON s.event_id = e.id AND s.user_id = $2
        WHERE m.id = $1 AND m.removed_at IS NULL`, [id, me])).rows[0] : null;
      if (!m) throw new HttpError(404, 'unknown_message');
      if (!limit(`event-report:${me}`)) throw new HttpError(429, 'too_many_requests');
      notifyAdmin(`A message from an organizer was reported: ${m.data.title.en}\n“${m.text}”\nhttps://pistioapp.com/admin/events/`).catch(() => {});
      return { ok: true };
    },
    /** I'm going. { friends: true }: said where it's clear that friends see it. */
    'PUT /api/event-saves/:id': async (req, me, { id }) => {
      const t = now(); const shown = (await readJson(req, 1024))?.friends === true;
      const e = UUID.test(id) ? (await q(`SELECT id, change_seq FROM events WHERE id = $1 AND status IN ${PUBLIC}`, [id])).rows[0] : null;
      if (!e) throw new HttpError(404, 'unknown_event');
      await q('INSERT INTO event_saves (user_id, event_id, saved_at, change_seq, friends) VALUES ($1, $2, $3, $4, $5) ON CONFLICT (user_id, event_id) DO UPDATE SET friends = event_saves.friends OR $5', [me, id, t, e.change_seq, shown]);
      await markSeen(me, [id], t);
      return { ok: true };
    },
    'DELETE /api/event-saves/:id': async (_req, me, { id }) => {
      if (UUID.test(id)) await q('DELETE FROM event_saves WHERE user_id = $1 AND event_id = $2', [me, id]);
      return { ok: true };
    },

    /** { ids }: listings this account has seen in the app, so no notice about them goes out any more. */
    'POST /api/events/seen': async (req, me) => {
      const { ids } = await readJson(req, 16 * 1024);
      await markSeen(me, (Array.isArray(ids) ? ids : []).filter((x) => typeof x === 'string' && UUID.test(x)).slice(0, 200), now());
      return { ok: true };
    },

    /** Where I live, as I said, for events back home: { country: 'RO' | null }. */
    'GET /api/home-country': async (_req, me) => ({ country: (await q('SELECT home_country FROM users WHERE id = $1', [me])).rows[0]?.home_country || null }),
    /**
     * The country this request comes from, as Cloudflare says, to fill in the answer to "Where do you live?". The person
     * confirms it or picks another; this isn't stored or logged.
     */
    'GET /api/country-guess': async (req) => {
      const code = String(req.headers['cf-ipcountry'] || '').toUpperCase();
      return { country: isCountry(code) ? code : null };
    },
    'PUT /api/home-country': async (req, me) => {
      const { country } = await readJson(req, 1024);
      if (country !== null && !isCountry(country)) throw new HttpError(400, 'bad_country');
      await q('UPDATE users SET home_country = $2 WHERE id = $1', [me, country]);
      return { country };
    },
  };
  const open = new Set(['GET /api/events', 'GET /api/events/:slug', 'GET /api/events/:slug/cover']);

  async function markSeen(me, list, t) {
    if (!list.length) return;
    await q(`INSERT INTO event_notices (user_id, event_id, kind, occurrence, at, done) SELECT $1, id, 'new', 0, $3, true FROM events WHERE id = ANY($2::uuid[])
             ON CONFLICT (user_id, event_id, kind, occurrence) DO UPDATE SET done = true`, [me, list, t]);
  }

  const toldToday = async (user, t) => (await q("SELECT 1 FROM event_notices WHERE user_id = $1 AND kind = 'new' AND pushed AND at > $2", [user, t - DIGEST_EVERY_S])).rowCount > 0;

  /** True when this notice is ours to send now: nobody sent it, and it isn't switched off at this very moment. */
  async function claim(user, e, kind, occurrence, pref, t) {
    return (await q(
      `INSERT INTO event_notices AS n (user_id, event_id, kind, occurrence, at)
       SELECT $1, $2, $3, $4, $5 WHERE ${allows('events', '$1')} AND ${allows(pref, '$1')}
       ON CONFLICT (user_id, event_id, kind, occurrence) DO UPDATE SET at = $5, tries = n.tries + 1
         WHERE NOT n.done AND n.tries < ${MAX_TRIES} AND n.at < $5 - 600 * n.tries
       RETURNING event_id`, [user, e.id, kind, occurrence, t])).rowCount > 0;
  }
  const settle = (user, kind, list, pushed, occurrence = null) => (list.length
    ? q('UPDATE event_notices SET done = true, pushed = $3 WHERE user_id = $1 AND event_id = ANY($2::uuid[]) AND kind = $4 AND ($5::int IS NULL OR occurrence = $5) AND NOT done', [user, list, pushed, kind, occurrence]) : null);

  /** One notice to all of someone's phones, each in its language. */
  async function send(p, kind, events, t, ttlS, { occurrence = null, quiet = false } = {}) {
    let sent = 0; const gone = [];
    for (const lang of new Set(p.tokens.map((x) => x.lang || 'en'))) {
      const out = await push.send(p.tokens.filter((x) => (x.lang || 'en') === lang), {
        ...noticeText(kind, events, lang, t, p.tz), ttlS: Math.max(60, Math.round(ttlS)), ...(quiet ? { quiet } : {}),
        data: { kind: 'event', what: kind, ...(events.length === 1 ? { slug: events[0].slug } : {}) },
      });
      sent += out.sent; gone.push(...out.gone);
    }
    if (gone.length) await q('DELETE FROM push_tokens WHERE token = ANY($1)', [gone]);
    // Nothing got through though there was a phone to send to: it stays claimed but not done, and is tried again.
    const failed = !sent && gone.length < p.tokens.length;
    if (!failed) await settle(p.id, kind, events.map((e) => e.id), sent > 0, occurrence);
    count(failed ? `${kind}_failed` : `${kind}_sent`);
    return sent;
  }

  let counts = {};
  const count = (k) => { counts[k] = (counts[k] || 0) + 1; };

  /** Everyone with a phone that knows Events, and Events switched on; not while they ski, or marked busy with [skiers]. [only]: just these. */
  async function people(t, only = null, { skiers = false } = {}) {
    const r = await q(
      `SELECT u.id, u.home_country, json_agg(json_build_object('token', p.token, 'platform', p.platform, 'env', p.env, 'lang', p.lang, 'tz', p.tz)
                ORDER BY p.updated_at DESC) AS tokens,
              (EXISTS (SELECT 1 FROM locations l WHERE l.user_id = u.id AND l.updated_at > $1) OR ${onlyDayPosition('u.id', '$2')}) AS busy
         FROM users u JOIN push_tokens p ON p.user_id = u.id
        WHERE p.tz IS NOT NULL AND u.id NOT LIKE 'review:%' AND ${allows('events', 'u.id')} AND ($3::text[] IS NULL OR u.id = ANY($3))
        GROUP BY u.id`, [t - RECORDING_WINDOW_S, t - DAY_POSITION_QUIET_S, only]);
    return new Map(r.rows.filter((u) => skiers || !u.busy).map((u) => [u.id, { id: u.id, busy: u.busy, home: u.home_country, tokens: u.tokens, tz: isZone(u.tokens[0].tz) ? u.tokens[0].tz : 'Etc/UTC' }]));
  }

  let running = false;
  /** Every few minutes: whatever is due goes out. */
  async function flush(t = now()) {
    if (running) return { sent: 0 };
    running = true; counts = {};
    try {
      let sent = 0;
      for (const [name, step] of [['change', changes], ['message', messages], ['remind', reminders], ['new', listings]]) {
        try { sent += (await step(t)) || 0; } catch (e) { count(`${name}_error`); log.error(`events: ${name}`, e.message); }
      }
      if (Object.keys(counts).length) log.log(`events: ${JSON.stringify(counts)}`);
      return { sent };
    } finally { running = false; }
  }

  /** New dates, a new place, postponed or cancelled: to those who saved it, soon; at night only when it's within a day. */
  async function changes(t) {
    const due = (await q(
      `SELECT e.*, s.user_id FROM event_saves s JOIN events e ON e.id = s.event_id
        WHERE s.change_seq < e.change_seq AND e.status IN ${PUBLIC} AND e.changed_at > $1 AND e.ends_at > $2`, [t - CHANGE_TTL_S, t])).rows;
    if (!due.length) return 0;
    const all = await people(t, due.map((e) => e.user_id));
    let sent = 0;
    for (const e of due) {
      const p = all.get(e.user_id);
      if (!p || (isQuiet(t, p.tz) && e.starts_at - t > 86400)) continue;
      if (!(await claim(p.id, e, 'change', e.change_seq, 'eventReminders', t))) continue;
      sent += await send(p, 'change', [e], t, CHANGE_TTL_S - (t - e.changed_at));
      await q('UPDATE event_saves SET change_seq = $3 WHERE user_id = $1 AND event_id = $2 AND EXISTS (SELECT 1 FROM event_notices n WHERE n.user_id = $1 AND n.event_id = $2 AND n.kind = \'change\' AND n.occurrence = $3 AND n.done)',
        [p.id, e.id, e.change_seq]);
    }
    return sent;
  }

  /** What organizers wrote, to those who were going by then. When several waited (the night, a ski day), only the newest is pushed; all are on the event's page. */
  async function messages(t) {
    const due = (await q(
      `SELECT x.* FROM (SELECT DISTINCT ON (s.user_id, m.event_id) e.*, s.user_id, m.id AS message_id, m.at AS message_at, m.text AS message
          FROM event_messages m JOIN events e ON e.id = m.event_id JOIN event_saves s ON s.event_id = m.event_id AND s.saved_at <= m.at
         WHERE m.removed_at IS NULL AND m.at > $1 AND e.status IN ${PUBLIC} ORDER BY s.user_id, m.event_id, m.id DESC) x
        WHERE NOT EXISTS (SELECT 1 FROM event_notices n WHERE n.user_id = x.user_id AND n.event_id = x.id AND n.kind = 'message' AND n.occurrence >= x.message_id AND n.done)`,
      [t - CHANGE_TTL_S])).rows;
    if (!due.length) return 0;
    const all = await people(t, due.map((e) => e.user_id), { skiers: true });
    let sent = 0;
    for (const e of due) {
      const p = all.get(e.user_id); if (!p) continue;
      const soon = e.status === 'published' && e.starts_at - t < SOON_S && e.ends_at > t; const night = isQuiet(t, p.tz);
      // On skis: only close to the event. At night: only for that evening's event, not all week long at a festival.
      if ((p.busy && !soon) || (night && !(soon && !isMultiDay(e.data)))) continue;
      if (!(await claim(p.id, e, 'message', e.message_id, 'eventMessages', t))) continue;
      sent += await send(p, 'message', [e], t, CHANGE_TTL_S - (t - e.message_at), { occurrence: e.message_id, quiet: p.busy || night });
    }
    return sent;
  }

  async function reminders(t) {
    const saved = (await q(
      `SELECT e.*, s.user_id, s.saved_at FROM event_saves s JOIN events e ON e.id = s.event_id
        WHERE e.status = 'published' AND e.starts_at > $1 AND e.starts_at < $1 + 9 * 86400
          AND NOT EXISTS (SELECT 1 FROM event_notices n WHERE n.user_id = s.user_id AND n.event_id = e.id AND n.kind = 'remind' AND n.occurrence = e.occurrence AND n.done)`, [t])).rows;
    if (!saved.length) return 0;
    const all = await people(t, saved.map((e) => e.user_id));
    let sent = 0;
    for (const e of saved) {
      const p = all.get(e.user_id);
      if (!p) continue;
      const r = reminder(e.data, p.tz);
      // Saved after it was due: they know. Too late: nothing.
      if (t < r.at || t >= r.until || e.saved_at >= r.at) continue;
      if (await claim(p.id, e, 'remind', e.occurrence, 'eventReminders', t)) sent += await send(p, 'remind', [e], t, r.until - t);
    }
    return sent;
  }

  /** New listings, to those whose home country (or "everyone") is enough to match. Where someone is, the server doesn't know. */
  async function listings(t) {
    const fresh = (await q("SELECT * FROM events WHERE status = 'published' AND published_at > $1 ORDER BY starts_at", [t - FRESH_S])).rows.filter((e) => isDiscoverable(e, t));
    if (!fresh.length || Math.max(...fresh.map((e) => e.published_at)) > t - SETTLE_S) return 0;
    const known = new Set((await q("SELECT user_id, event_id FROM event_notices WHERE kind = 'new' AND done AND event_id = ANY($1::uuid[])", [fresh.map((e) => e.id)]))
      .rows.map((n) => `${n.user_id} ${n.event_id}`));
    let sent = 0;
    for (const p of (await people(t)).values()) {
      if (isQuiet(t, p.tz)) continue;
      const news = fresh.filter((e) => !known.has(`${p.id} ${e.id}`) && matches(e.data.audience, { home: p.home, current: [], at: null }, e.data.pin) === 'yes');
      if (!news.length || await toldToday(p.id, t)) continue;
      const mine = [];
      for (const e of news) if (await claim(p.id, e, 'new', 0, 'eventsNew', t)) mine.push(e);
      if (mine.length) sent += await send(p, 'new', mine, t, 12 * 3600);
    }
    return sent;
  }

  async function purge(t = now()) {
    await q('DELETE FROM event_saves s USING events e WHERE e.id = s.event_id AND e.ends_at < $1', [t - SAVE_KEPT_S]);
    await q('DELETE FROM event_messages m USING events e WHERE e.id = m.event_id AND e.ends_at < $1', [t - SAVE_KEPT_S]);
    await q('DELETE FROM event_notices WHERE at < $1', [t - NOTICE_KEPT_S]);
  }

  return { routes, open, flush, purge };
}
