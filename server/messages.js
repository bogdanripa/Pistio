// Messages between friends. One-tap ones: "You OK? 🙂" → "I'm OK 👍", "ETA?" → "~6 min", "Wait for me at Fortini".
// Each is a code from a short list (plus a place, a pin or an ETA), so the other phone shows it in its own language
// and it fits a push. And typed ones ("Write your own"): code `text`, up to MAX_TEXT characters, shown as written.
// Typed ones pass a word filter, can be reported and stopped, and blocking ends them (moderation.js). The apps pick which codes to offer from the
// context (shared/…/social/QuickMessages.kt); the server only checks, stores and delivers:
//  - only between friends, at most MESSAGE_RATE an hour per sender;
//  - delivered by push (in the recipient's language), silent while they're on a run or a lift, except
//    "Need help", which always rings; and in GET /api/social when the app opens (no polling);
//  - sent offline, a message waits on the phone and goes when it's back online; past MAX_QUEUED_S it's
//    no longer worth sending and is refused (410);
//  - kept MESSAGE_RETENTION_S, then deleted. Logs say which code went, never where (no positions in logs) and
//    never what someone wrote.
// Store-review accounts (review:…) and real people can't be friends, so they never message each other.

import { isSkiing } from './friendrequests.js';
import { LINKED } from './groups.js';
import { distanceM } from './shake.js';
import { allows } from './notifyprefs.js';
import { refused } from './moderation.js';
import { badgeCount } from './groupchat.js';

export const MESSAGE_SCHEMA = `
CREATE TABLE IF NOT EXISTS quick_messages (
  id text PRIMARY KEY,
  from_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  to_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  code text NOT NULL,
  place text,
  place_kind text,
  lat double precision,
  lon double precision,
  eta_min integer,
  reply_to text,
  at double precision NOT NULL,
  created_at double precision NOT NULL
);
CREATE INDEX IF NOT EXISTS quick_messages_to ON quick_messages (to_id, created_at);
CREATE INDEX IF NOT EXISTS quick_messages_from ON quick_messages (from_id, created_at);
ALTER TABLE locations ADD COLUMN IF NOT EXISTS still_since double precision;
ALTER TABLE quick_messages ADD COLUMN IF NOT EXISTS text text;
ALTER TABLE push_tokens ADD COLUMN IF NOT EXISTS texts boolean NOT NULL DEFAULT false;
`;

/** Messages are deleted after two weeks. */
export const MESSAGE_RETENTION_S = 14 * 86400;
/** What GET /api/social carries: the last three days (a ski trip's worth of "where are you?"). */
export const MESSAGE_SYNC_S = 3 * 86400;
/** A message queued offline for longer than this isn't news any more: refused, the phone drops it. */
export const MAX_QUEUED_S = 3 * 3600;
/** At most this many messages an hour per sender. */
export const MESSAGE_RATE = 60;
/** A stop counts as one while the phone stays within this of where it stopped. */
export const STILL_RADIUS_M = 40;

/** Every code the apps may send (shared QuickCode.wire). Prompts first, then replies. */
export const CODES = [
  'you_ok', 'lunch', 'had_lunch', 'which_lift', 'eta', 'on_my_way', 'apres', 'meet_at', 'wait_for_me', 'ill_wait', 'where',
  'im_ok', 'need_help', 'yes', 'not_yet', 'not_now', 'eta_min', 'ok_waiting', 'go_ahead', 'see_you', 'on_lift', 'here', 'ok',
];
/** A typed message. */
export const TEXT = 'text';
/** Longest typed message, in characters as people count them (keep in step with QuickMessages.MAX_TEXT). */
export const MAX_TEXT = 140;
/** Always rings, even mid-run. */
export const URGENT = new Set(['need_help']);
const PLACE_KINDS = new Set(['hut', 'lift_bottom', 'lift_top', 'way']);
export const ID_RE = /^[A-Za-z0-9_-]{8,64}$/;

/** " at the bottom of Fortini" / " la baza Fortini" (empty without a place). */
function at(place, kind, ro) {
  if (!place) return '';
  if (kind === 'lift_bottom') return ro ? ` la baza ${place}` : ` at the bottom of ${place}`;
  if (kind === 'lift_top') return ro ? ` sus la ${place}` : ` at the top of ${place}`;
  if (kind === 'way') return ro ? ` pe ${place}` : ` on ${place}`;
  return ro ? ` la ${place}` : ` at ${place}`;
}

/** The words, as both apps show them (keep in step with QuickMessages.text). */
export function messageText(m, lang) {
  const ro = lang === 'ro';
  const p = m.place || null;
  const k = m.placeKind || m.place_kind || null;
  const eta = Number.isInteger(m.etaMin ?? m.eta_min) ? (m.etaMin ?? m.eta_min) : null;
  const t = (en, r) => (ro ? r : en);
  switch (m.code) {
    case 'you_ok': return t('You OK? 🙂', 'Ești bine? 🙂');
    case 'lunch': return p ? t(`Lunch${at(p, k, false)}?`, `Mâncăm${at(p, k, true)}?`) : t('Lunch?', 'Mâncăm?');
    case 'had_lunch': return t('Had lunch?', 'Ai mâncat?');
    case 'which_lift': return t('Which lift?', 'Pe ce teleschi ești?');
    case 'eta': return t('ETA?', 'În cât timp ajungi?');
    case 'on_my_way': return t('On my way', 'Vin spre tine') + (eta !== null ? ` · ~${eta} min` : '');
    case 'apres': return t('Après?', 'Après-ski?');
    case 'meet_at': return p ? t(`Meet${at(p, k, false)}?`, `Ne vedem${at(p, k, true)}?`) : t('Meet up?', 'Ne vedem?');
    case 'wait_for_me': return t('Wait for me', 'Așteaptă-mă') + at(p, k, ro);
    case 'ill_wait': return t("I'll wait for you", 'Te aștept') + at(p, k, ro);
    case 'where': return t('Where are you?', 'Unde ești?');
    case 'im_ok': return t("I'm OK 👍", 'Sunt bine 👍');
    case 'need_help': return t('Need help', 'Am nevoie de ajutor');
    case 'yes': return t('Yes', 'Da');
    case 'not_yet': return t('Not yet', 'Încă nu');
    case 'not_now': return t('Not now', 'Nu acum');
    case 'eta_min': return eta !== null ? t(`In ~${eta} min`, `În ~${eta} min`) : t('Soon', 'Imediat');
    case 'ok_waiting': return t('OK, waiting 👍', 'OK, aștept 👍');
    case 'go_ahead': return t("Go ahead, don't wait", 'Mergi, nu mă aștepta');
    case 'see_you': return t('See you there 👍', 'Ne vedem acolo 👍');
    case 'on_lift': return p ? t(`On ${p}`, `Pe ${p}`) : t('On a lift', 'Pe teleschi');
    case 'here': return p ? t(`I'm${at(p, k, false)}`, `Sunt${at(p, k, true)}`) : t("Here's where I am 📍", 'Uite unde sunt 📍');
    case 'ok': return 'OK 👍';
    case TEXT: return m.text || '';
    default: return '';
  }
}

/** The same words said to a group: Romanian has its own forms (keep in step with QuickMessages.groupText). */
export function groupText(m, lang) {
  const one = messageText(m, lang);
  if (lang !== 'ro') return one;
  switch (m.code) {
    case 'you_ok': return 'Sunteți bine? 🙂';
    case 'had_lunch': return 'Ați mâncat?';
    case 'which_lift': return 'Pe ce teleschi sunteți?';
    case 'eta': return 'În cât timp ajungeți?';
    case 'where': return 'Unde sunteți?';
    case 'go_ahead': return 'Mergeți, nu mă așteptați';
    case 'on_my_way': return one.replace('Vin spre tine', 'Vin spre voi');
    case 'wait_for_me': return one.replace('Așteaptă-mă', 'Așteptați-mă');
    case 'ill_wait': return one.replace('Te aștept', 'Vă aștept');
    default: return one;
  }
}

/**
 * Since when a phone has stood still: the earlier still_since while it stays STOPPED within STILL_RADIUS_M of
 * where it stopped, the fix's own time when it has just stopped, null when it's moving (or paused).
 */
export function stillSince(prev, cur) {
  if (!cur || cur.activity !== 'STOPPED') return null;
  if (prev && !prev.paused && prev.activity === 'STOPPED' && typeof prev.still_since === 'number'
      && distanceM(prev, cur) <= STILL_RADIUS_M) return Math.min(prev.still_since, cur.at);
  return cur.at;
}

/** What someone typed: one line, no control or invisible direction characters. Null when nothing's left or it's too long. */
export function cleanText(v) {
  if (typeof v !== 'string') return null;
  const s = v.normalize('NFC').replace(/[\u202A-\u202E\u2066-\u2069]/g, '').replace(/[\p{Cc}\s]+/gu, ' ').trim();
  return s && [...new Intl.Segmenter('en', { granularity: 'grapheme' }).segment(s)].length <= MAX_TEXT && s.length <= MAX_TEXT * 8 ? s : null;
}

export function clean(b) {
  const num = (v) => (typeof v === 'number' && Number.isFinite(v) ? v : null);
  const s = (v, max) => (typeof v === 'string' && v.trim() ? v.trim().slice(0, max) : null);
  const lat = num(b.lat), lon = num(b.lon);
  const pin = lat !== null && lon !== null && Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && !(lat === 0 && lon === 0);
  const eta = num(b.etaMin);
  return {
    place: s(b.place, 80),
    placeKind: PLACE_KINDS.has(b.placeKind) ? b.placeKind : null,
    lat: pin ? lat : null,
    lon: pin ? lon : null,
    etaMin: eta !== null && eta >= 0 && eta <= 600 ? Math.round(eta) : null,
    replyTo: typeof b.replyTo === 'string' && ID_RE.test(b.replyTo) ? b.replyTo : null,
  };
}

export function messageJson(r) {
  const o = { id: r.id, fromId: r.from_id, toId: r.to_id, code: r.code, at: r.at, createdAt: r.created_at };
  if (r.place) o.place = r.place;
  if (r.place_kind) o.placeKind = r.place_kind;
  if (r.lat !== null && r.lat !== undefined) { o.lat = r.lat; o.lon = r.lon; }
  if (r.eta_min !== null && r.eta_min !== undefined) o.etaMin = r.eta_min;
  if (r.reply_to) o.replyTo = r.reply_to;
  if (r.text) o.text = r.text;
  return o;
}

/** The routes. `ctx` brings q, HttpError, readJson, now, push ({ send }), limit (a rate limiter), log. */
export function messageRoutes(ctx) {
  const { q, HttpError, readJson, now, push, limit, log = console } = ctx;

  /** Pushes [row] to the recipient's phones, in their language; quiet while they ski, unless it's urgent. */
  async function notify(row, fromName) {
    if (row.to_id.startsWith('review:')) return;
    try {
      const urgent = URGENT.has(row.code);
      // "Need help" always rings; the rest follow the person's Quick messages switch.
      const tokens = (await q(`SELECT token, platform, env, lang, texts, chat FROM push_tokens WHERE user_id = $1${urgent ? '' : ` AND ${allows('messages')}`}`,
        [row.to_id])).rows;
      if (!tokens.length) return;
      const loc = (await q('SELECT activity, paused, updated_at FROM locations WHERE user_id = $1', [row.to_id])).rows[0];
      const quiet = !urgent && isSkiing(loc, now());
      // Data values: strings only (FCM), and nothing that's empty.
      const data = Object.fromEntries(Object.entries({ kind: 'friend_message', name: fromName, ...messageJson(row), urgent: urgent ? '1' : undefined })
        .filter(([, v]) => v !== null && v !== undefined).map(([k, v]) => [k, String(v)]));
      // The app icon's number, for phones that can clear it (groupchat.js).
      const badge = tokens.some((x) => x.chat) ? await badgeCount(q, row.to_id, now()) : undefined;
      let gone = [];
      for (const lang of [...new Set(tokens.map((x) => x.lang || 'en'))]) {
        const mine = tokens.filter((x) => (x.lang || 'en') === lang);
        // Android apps from before typed messages drop a code they don't know: they get it as a plain notice instead.
        const old = row.code === TEXT ? mine.filter((x) => x.platform === 'android' && !x.texts) : [];
        for (const [to, d] of [[mine.filter((x) => !old.includes(x)), data], [old, { kind: 'friend_day', name: fromName }]]) {
          if (!to.length) continue;
          const out = await push.send(to, { title: fromName, body: messageText(row, lang), quiet, data: d, badge });
          gone = gone.concat(out.gone);
        }
      }
      if (gone.length) await q('DELETE FROM push_tokens WHERE token = ANY($1)', [gone]);
    } catch (e) {
      log.error('message push:', e.message);
    }
  }

  /**
   * Messages to or from me in the last MESSAGE_SYNC_S, and older ones I haven't read, oldest first (for GET /api/social). Typed ones apart, in
   * `texts`: apps from before them would show an empty bubble.
   */
  async function recent(me, t = now()) {
    const r = await q(
      `SELECT m.* FROM quick_messages m
         JOIN users u ON u.id = $1 LEFT JOIN chat_reads r ON r.user_id = $1 AND r.chat = 'u:' || m.from_id
        WHERE (m.to_id = $1 OR m.from_id = $1)
          AND (m.created_at > $2 OR (m.to_id = $1 AND u.unread_from IS NOT NULL AND m.created_at > GREATEST(r.read_at, u.unread_from)))
          AND ${LINKED('$1::text', 'CASE WHEN m.to_id = $1 THEN m.from_id ELSE m.to_id END', '$3')}
        ORDER BY m.at DESC, m.created_at DESC LIMIT 300`, [me, t - MESSAGE_SYNC_S, t]);
    const all = r.rows.reverse().map(messageJson);
    return { messages: all.filter((m) => m.code !== TEXT), texts: all.filter((m) => m.code === TEXT) };
  }

  /** Deletes what's past the retention. */
  async function purge(t = now()) {
    return (await q('DELETE FROM quick_messages WHERE created_at < $1', [t - MESSAGE_RETENTION_S])).rowCount;
  }

  const routes = {
    /**
     * Send one: { id, toId, code, text?, place?, placeKind?, lat?, lon?, etaMin?, replyTo?, at? }. [id] is made by the phone,
     * so a retry after a lost answer doesn't send it twice. -> { ok, message }.
     * 400 bad_message, 403 not_friends or texts_stopped (by a moderator), 410 too_old (queued too long),
     * 422 refused_words, 429 slow_down.
     */
    'POST /api/messages': async (req, me) => {
      const b = await readJson(req, 4096);
      const id = typeof b.id === 'string' && ID_RE.test(b.id) ? b.id : null;
      const toId = typeof b.toId === 'string' && b.toId.length <= 200 ? b.toId : null;
      if (!id || !toId || !(b.code === TEXT || CODES.includes(b.code))) throw new HttpError(400, 'bad_message');
      const text = b.code === TEXT ? cleanText(b.text) : null;
      if (b.code === TEXT && !text) throw new HttpError(400, 'bad_message');
      const t = now();
      const sentAt = typeof b.at === 'number' && Number.isFinite(b.at) ? Math.min(b.at, t) : t;
      if (t - sentAt > MAX_QUEUED_S) throw new HttpError(410, 'too_old');
      const same = (await q('SELECT * FROM quick_messages WHERE id = $1', [id])).rows[0];
      if (same) {
        if (same.from_id !== me) throw new HttpError(409, 'id_taken');
        return { ok: true, message: messageJson(same) };
      }
      // Friends, or in a group together (members who aren't friends can still say "Need help" or "Wait for me").
      if (!(await q(`SELECT ${LINKED('$1::text', '$2::text', '$3')} AS ok`, [me, toId, t])).rows[0].ok) {
        throw new HttpError(403, 'not_friends');
      }
      if (text) {
        if ((await q('SELECT texts_stopped FROM users WHERE id = $1', [me])).rows[0]?.texts_stopped) throw new HttpError(403, 'texts_stopped');
        if (refused(text)) throw new HttpError(422, 'refused_words');
      }
      if (!limit(me)) throw new HttpError(429, 'slow_down');
      const c = clean(b);
      const row = (await q(
        `INSERT INTO quick_messages (id, from_id, to_id, code, place, place_kind, lat, lon, eta_min, reply_to, at, created_at, text)
         VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13) ON CONFLICT (id) DO NOTHING RETURNING *`,
        [id, me, toId, b.code, c.place, c.placeKind, c.lat, c.lon, c.etaMin, c.replyTo, sentAt, t, text])).rows[0];
      if (!row) return { ok: true, message: messageJson((await q('SELECT * FROM quick_messages WHERE id = $1', [id])).rows[0]) };
      // The code and how late it went (queued offline), nothing about who or where.
      log.log('message: sent', JSON.stringify({ code: row.code, queuedS: Math.round(t - sentAt) }));
      const fromName = (await q('SELECT name FROM users WHERE id = $1', [me])).rows[0]?.name || 'Skier';
      setImmediate(() => { notify(row, fromName).catch(() => {}); });
      return { ok: true, message: messageJson(row) };
    },
  };

  return { routes, recent, purge, notify };
}
