// Organizers: what the page /partners (site/partners) fetches, under /api/partners/events. Anyone with a Google account can
// sign in (accountRoutes in staff.js); their address is all we keep of them. They see their own events, add one, ask for changes,
// say it's sold out or cancelled, and write to everyone going.
//
// - An event is theirs when events.owner is their address. Every request asks the database for the event and the owner together.
// - A new event and a change to one wait for staff (event_submissions), who publish them. With EVENTS_APPROVAL=off they go
//   live at once when nothing is missing.
// - They learn how many are going, never who.
// - One message an hour per event, taken back or not. It goes out with the next sweep (events.js).

import { GOING } from './events.js';
import { IN_KM, located } from './eventsubmit.js';
import { CATEGORIES, COUNTRIES, audienceSummary, changedFields, cleanEvent, countryName, isCountry } from './eventrules.js';

export const PARTNERS_API = '/api/partners';
export const PARTNERS_COOKIE = '__Secure-pistioPartner';
export const PARTNERS_PAGES = { '/partners': '/partners/' };

export const MESSAGE_EVERY_S = 3600;
export const MESSAGE_MAX = 300;
/** Messages can still be sent this long after the end: thanks, photos, a lost glove. */
const AFTER_S = 2 * 86400;
const MAX_PHOTO = 1024 * 1024;
/** A festival sends in every concert as an event of its own. */
const MAX_WAITING = 60;
/** An answer from staff stays on the page this long. */
const ANSWER_S = 30 * 86400;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** What an organizer can say about an event; the pin and the time zone are staff's. */
const FIELDS = ['title', 'description', 'organizer', 'category', 'venue', 'locality', 'country', 'startDate', 'startTime', 'endDate', 'endTime', 'url', 'free', 'price', 'audience'];
const theirs = (d) => Object.fromEntries(FIELDS.filter((k) => d[k] !== undefined).map((k) => [k, d[k]]));

/**
 * Who sees it, as an organizer chooses: { show: 'country', showFrom }, skiers from there and everyone who is there; 'resort', only
 * people at the event's resort; 'everyone'; or 'same', a rule staff made that is none of these.
 */
const ruleOf = (b, same) => ({ country: isCountry(b?.showFrom) ? { any: [{ home: [b.showFrom] }, { current: [b.showFrom] }] } : undefined, resort: { any: [{ within: IN_KM }] }, everyone: { everyone: true }, same })[b?.show];
export function choiceOf(rule, pin) {
  if (!rule) return {};
  const country = rule.any?.[0]?.home?.[0];
  for (const c of [{ show: 'everyone' }, { show: 'resort' }, { show: 'country', showFrom: country }]) if (JSON.stringify(ruleOf(c)) === JSON.stringify(rule)) return c;
  return { show: 'same', showNow: audienceSummary(rule, pin) };
}

/** What an organizer typed, cleaned: { data, problems }. [was]: the event as it is, for a change. */
export function cleanProposal(b, today, was = {}) {
  const audience = ruleOf(b, was.audience);
  const { data: all, problems: p } = cleanEvent({ ...b, audience, tz: 'Etc/UTC' });
  const data = theirs(all); const problems = {};
  for (const k of ['startTime', 'endDate', 'endTime']) if (p[k]) problems[k] = p[k];
  if (p.url) problems.url = 'That isn’t a web address';
  if (!data.title) problems.title = 'What is it called? One language is enough';
  if (!data.description) problems.description = 'Tell skiers what happens. One language is enough';
  if (!data.organizer) problems.organizer = 'Who organizes it?';
  if (!data.locality) problems.locality = 'Which resort or town?';
  if (!data.country) problems.country = 'Which country?';
  if (!data.startDate) problems.startDate = 'When does it start?';
  else if ((data.endDate || data.startDate) < today) problems[data.endDate ? 'endDate' : 'startDate'] = 'That’s in the past';
  const moved = data.locality !== was.locality || data.country !== was.country;
  if (!audience) problems[b?.show === 'country' ? 'showFrom' : 'show'] = b?.show === 'country' ? 'Choose a country' : 'Who should see it?';
  else if (b.show === 'resort' && data.locality && data.country && !(moved ? located(data).pin : was.pin)) problems.show = 'We don’t know where this place is. Pick a resort from the suggestions, or show it to a country';
  return { data, problems };
}

/** The listing [data] with what an organizer changed, and a new time zone and pin for a new place. */
export function withChanges(data, { event, fields }) {
  const out = { ...data };
  for (const f of fields) if (event[f] === undefined) delete out[f]; else out[f] = event[f];
  if (fields.includes('locality') || fields.includes('country')) {
    const place = located(out); out.locality = place.locality;
    if (place.tz) out.tz = place.tz;
    if (place.pin) out.pin = place.pin; else delete out.pin;
  }
  return out;
}

/** A draft of what an organizer sent in. */
export const draftFrom = ({ event }) => cleanEvent({ ...event, ...located(event) }).data;

/** With nobody to look at it first: one language stands for both. */
export function completed(data) {
  const both = (v) => v && { en: v.en ?? v.ro, ro: v.ro ?? v.en };
  return { ...data, title: both(data.title), description: both(data.description), audience: data.audience ?? ruleOf({ show: 'country', showFrom: data.country }) };
}

export function partnerEvents({ q, HttpError, readJson, now, admin, env, limit = () => true, notifyAdmin = async () => {}, log = console }) {
  const uuid = (v) => (typeof v === 'string' && UUID.test(v) ? v : null);
  const own = async (email, id) => {
    const e = uuid(id) && (await q("SELECT * FROM events WHERE id = $1 AND owner = $2 AND status <> 'archived'", [id, email])).rows[0];
    if (!e) throw new HttpError(404, 'unknown_event');
    return e;
  };
  /** Again under the lock: staff may have given it to someone else meanwhile. */
  const still = (e, email) => { if (e.owner !== email || e.status === 'archived') throw new HttpError(404, 'unknown_event'); };
  const open = (e, t) => ['published', 'cancelled', 'postponed'].includes(e.status) && (e.status === 'postponed' || e.ends_at > t - AFTER_S);

  const api = {
    'GET list': async (email) => {
      const t = now();
      const events = (await q(`SELECT e.*, ${GOING} AS going FROM events e WHERE e.owner = $1 AND e.status <> 'archived' ORDER BY e.starts_at DESC NULLS FIRST, e.created_at DESC`, [email])).rows;
      const ids = events.map((e) => e.id);
      const said = (await q(`SELECT m.id, m.event_id, m.at, m.text, m.removed_at, (SELECT count(*)::int FROM event_notices n WHERE n.event_id = m.event_id AND n.kind = 'message' AND n.occurrence = m.id AND n.pushed) AS notified
        FROM event_messages m WHERE m.event_id = ANY($1::uuid[]) ORDER BY m.id DESC`, [ids])).rows;
      const sent = (await q(`SELECT id, event_id, at, data, status, photo IS NOT NULL AS photo FROM event_submissions
        WHERE owner = $1 AND (status = 'new' OR status = 'dismissed' AND at > $2) ORDER BY at DESC`, [email, t - ANSWER_S])).rows;
      const proposal = (s) => ({ id: s.id, at: s.at, status: s.status, data: s.data.event, who: choiceOf(s.data.event.audience), notes: s.data.notes, photo: s.photo });
      const changed = (e, s) => { const d = withChanges(e.data, s.data); return { ...proposal(s), data: theirs(d), who: choiceOf(d.audience, d.pin) }; };
      return {
        events: events.map((e) => {
          const mine = said.filter((m) => m.event_id === e.id); const next = mine.length ? mine[0].at + MESSAGE_EVERY_S : 0;
          const about = sent.filter((s) => s.event_id === e.id); const waiting = about.find((s) => s.status === 'new');
          return { id: e.id, slug: e.slug, status: e.status, over: e.ends_at !== null && e.ends_at <= t, data: theirs(e.data), who: choiceOf(e.data.audience, e.data.pin), soldOut: e.data.availability === 'soldOut', going: e.going,
            cover: e.cover_version ? `${PARTNERS_API}/events/cover/${e.id}?v=${e.cover_version}` : null, canMessage: open(e, t), nextMessageAt: next > t ? next : null,
            messages: mine.filter((m) => m.removed_at === null).map(({ id, at, text, notified }) => ({ id, at, text, notified })),
            change: waiting ? changed(e, waiting) : null, refused: !waiting && about[0] ? about[0].at : null };
        }),
        sent: sent.filter((s) => !s.event_id).map(proposal), now: t, approval: env.EVENTS_APPROVAL !== 'off',
        choices: { categories: CATEGORIES, countries: COUNTRIES.map((c) => [c, countryName(c)]).sort((a, b) => a[1].localeCompare(b[1], 'en')) },
      };
    },

    /**
     * { id?, event?, data, notes, photo?, rights }: a new event, or with [event] a change to that one. [id]: instead of what
     * they sent before, while it still waits. photo: base64 JPEG; null removes the one they sent; left out keeps it.
     */
    'POST send': async (email, b) => {
      const t = now(); const event = b.event ? await own(email, b.event) : null;
      const waiting = async (where, v) => (await q(`SELECT * FROM event_submissions WHERE ${where} AND owner = $2 AND status = 'new'`, [v, email])).rows[0];
      const before = event ? await waiting('event_id = $1', event.id) : uuid(b.id) ? await waiting('event_id IS NULL AND id = $1', b.id) : null;
      if (!event && b.id && !before) throw new HttpError(409, 'already_taken');
      const { data, problems } = cleanProposal(b.data, new Date(t * 1000).toISOString().slice(0, 10), event?.data ?? before?.data.event);
      const notes = typeof b.notes === 'string' ? b.notes.trim().slice(0, 1000) || undefined : undefined;
      const fresh = typeof b.photo === 'string' && b.photo ? Buffer.from(b.photo, 'base64') : null;
      if (fresh && (fresh.length > MAX_PHOTO || fresh[0] !== 0xff || fresh[1] !== 0xd8)) problems.photo = 'We can’t read this photo. Try another one';
      else if (fresh && b.rights !== true) problems.rights = 'We need your OK to show it';
      const photo = fresh ?? (b.photo === null ? null : before?.photo ?? null);
      const fields = event ? changedFields(theirs(event.data), data) : [];
      if (event && !fields.length && !photo && !notes) problems.nothing = 'Nothing is different yet';
      if (Object.keys(problems).length) return { ok: false, problems };
      if (!limit(`partner:${email}`)) throw new HttpError(429, 'too_many_requests');
      const kept = JSON.stringify({ event: data, fields, notes });
      let s;
      if (before) s = (await q("UPDATE event_submissions SET at = $2, data = $3, photo = $4 WHERE id = $1 AND status = 'new' RETURNING *", [before.id, t, kept, photo])).rows[0];
      else {
        if ((await q("SELECT count(*)::int AS n FROM event_submissions WHERE owner = $1 AND status = 'new'", [email])).rows[0].n >= MAX_WAITING) throw new HttpError(429, 'too_many_waiting');
        s = (await q('INSERT INTO event_submissions (at, data, photo, owner, event_id) VALUES ($1, $2, $3, $4, $5) RETURNING *', [t, kept, photo, email, event?.id ?? null])).rows[0];
      }
      if (!s) throw new HttpError(409, 'already_taken');
      log.log(`events: organizer sent ${event ? 'a change' : 'an event'} photo=${!!photo}`);
      if (await published(email, s, event)) return { ok: true, live: true };
      const title = data.title.en || data.title.ro;
      notifyAdmin(`${event ? 'An organizer changed' : 'New event from an organizer'}: ${title}\n${data.startDate} · ${data.locality}, ${countryName(data.country)}\nhttps://pistioapp.com/admin/events/`).catch(() => {});
      return { ok: true, live: false };
    },
    /** { id }: they don't want it any more, before staff got to it. */
    'POST withdraw': async (email, b) => {
      const r = await q("DELETE FROM event_submissions WHERE id = $1 AND owner = $2 AND status = 'new'", [uuid(b.id), email]);
      if (!r.rowCount) throw new HttpError(409, 'already_taken');
      return { ok: true };
    },

    /** { event, text }: to everyone going. */
    'POST message': async (email, b) => {
      const { id } = await own(email, b.event); const text = typeof b.text === 'string' ? b.text.trim() : ''; const t = now();
      if (!text) throw new HttpError(400, 'empty');
      if (text.length > MESSAGE_MAX) throw new HttpError(400, 'too_long');
      let title;
      await admin.change(id, undefined, email, async (e, c) => {
        still(e, email); if (!open(e, t)) throw new HttpError(400, 'over');
        if ((await c.query('SELECT 1 FROM event_messages WHERE event_id = $1 AND at > $2', [id, t - MESSAGE_EVERY_S])).rowCount) throw new HttpError(429, 'one_an_hour');
        await c.query('INSERT INTO event_messages (event_id, at, text, author) VALUES ($1, $2, $3, $4)', [id, t, text, email]);
        title = e.data.title?.en;
        return { set: {}, action: 'message', changes: { message: [null, text] } };
      });
      notifyAdmin(`An organizer wrote to everyone going: ${title}\n“${text}”\nhttps://pistioapp.com/admin/events/`).catch(() => {});
      return { ok: true };
    },
    /** { event, message }: gone from the event's page, and not sent to anyone it hasn't reached yet. */
    'POST unmessage': async (email, b) => { await own(email, b.event); return admin.unmessage(email, b); },

    /** { event, soldOut } */
    'POST soldout': async (email, b) => {
      const e = await own(email, b.event);
      if (e.status !== 'published') throw new HttpError(400, 'not_published');
      await admin.save(email, { id: e.id, version: e.version, action: 'save', data: { ...e.data, availability: b.soldOut === true ? 'soldOut' : 'available' } });
      return { ok: true };
    },
    /** { event }: everyone going is told. Only staff can bring it back. */
    'POST cancel': async (email, b) => {
      const e = await own(email, b.event);
      if (e.ends_at <= now()) throw new HttpError(400, 'over');
      await admin.save(email, { id: e.id, version: e.version, action: 'cancel', data: e.data });
      notifyAdmin(`An organizer cancelled: ${e.data.title.en}\nhttps://pistioapp.com/admin/events/`).catch(() => {});
      return { ok: true };
    },
  };

  /** Without approval: live at once, unless something only staff can add is missing. */
  async function published(email, s, event) {
    if (env.EVENTS_APPROVAL !== 'off' || (event && !['published', 'draft'].includes(event.status))) return false;
    const data = completed(event ? withChanges(event.data, s.data) : draftFrom(s.data));
    if (Object.keys(cleanEvent(data).problems).length) return false;
    try {
      const e = event ?? (await admin.draft(email, s.id)).event;
      await admin.save(email, { id: e.id, version: e.version, data, action: e.status === 'draft' ? 'publish' : 'save', submission: event ? s.id : undefined });
      return true;
    } catch (e) { if (!(e instanceof HttpError)) throw e; return false; }
  }

  const picture = async (res, sql, params) => {
    const c = (await q(sql, params)).rows[0];
    if (!c?.bytes) throw new HttpError(404, 'no_photo');
    res.writeHead(200, { 'content-type': c.type, 'x-content-type-options': 'nosniff' }); res.end(c.bytes);
  };

  return async function handle(req, res, [name = '', id, ...more], email, json) {
    if (more.length || (id !== undefined && !uuid(id))) throw new HttpError(404, 'not_found');
    if (req.method === 'GET' && name === 'cover' && id) return picture(res, 'SELECT c.type, c.bytes FROM event_covers c JOIN events e ON e.id = c.event_id WHERE e.id = $1 AND e.owner = $2', [id, email]);
    if (req.method === 'GET' && name === 'photo' && id) return picture(res, "SELECT 'image/jpeg' AS type, photo AS bytes FROM event_submissions WHERE id = $1 AND owner = $2", [id, email]);
    const act = id === undefined && Object.hasOwn(api, `${req.method} ${name}`) && api[`${req.method} ${name}`];
    if (!act) throw new HttpError(404, 'not_found');
    const body = req.method === 'POST' ? await readJson(req, name === 'send' ? MAX_PHOTO * 1.4 + 32 * 1024 : 16 * 1024) : null;
    if (req.method === 'POST' && (!body || typeof body !== 'object' || Array.isArray(body))) throw new HttpError(400, 'bad_action');
    return json(await act(email, body));
  };
}
