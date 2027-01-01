// Meet-ups: one skier picks the meeting point, everyone asked gets it on their phone, and each phone guides its own
// skier there (its own route, level and ETA; only the place goes through here, never a route or a position).
//
//  - Whoever makes it picks the people: friends, or people in a group with them (groups.js LINKED), and only those at
//    the same ski area are asked. Someone at home isn't bothered.
//  - They hear it by push, silent while on a run or a lift like a message, and the app gets it with friends' rides
//    (GET /api/shares), so there is no call of its own.
//  - Planned for a group, it's in the group's chat too, for everyone who reads that (groupchat.js), with one tap to be
//    guided there. No second push: whoever is at the ski area has just had the meet-up's.
//  - Each answers: going, declined, and "here" once their phone is at the place. Everyone who didn't decline is here:
//    the meet-up is over. Otherwise it ends when its owner ends it, makes another one, or after MEETUP_TTL_S.
//  - People see who else is asked only when they're linked to them too, and nobody sees anyone blocked either way.
//  - Logs say how many people and which answer, never who or where.

import { PIC } from './accounts.js';
import { isSkiing } from './friendrequests.js';
import { ACTIVE, LINKED } from './groups.js';
import { LOCATION_MAX_AGE_S, SAME_AREA_M } from './locations.js';
import { ID_RE, clean } from './messages.js';
import { refused } from './moderation.js';
import { allows } from './notifyprefs.js';
import { logPushes, sendEach } from './push.js';
import { cleanDestination, sameArea, sameWorld } from './rideshare.js';
import { texts } from './texts.js';

export const MEETUP_SCHEMA = `
CREATE TABLE IF NOT EXISTS meet_ups (
  id text PRIMARY KEY,
  owner_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  area text,
  destination jsonb NOT NULL,
  created_at double precision NOT NULL,
  ends_at double precision NOT NULL,
  ended_at double precision
);
CREATE INDEX IF NOT EXISTS meet_ups_owner ON meet_ups(owner_id);
CREATE TABLE IF NOT EXISTS meet_up_people (
  meet_up_id text NOT NULL REFERENCES meet_ups(id) ON DELETE CASCADE,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  status text NOT NULL,
  updated_at double precision NOT NULL,
  PRIMARY KEY (meet_up_id, user_id)
);
CREATE INDEX IF NOT EXISTS meet_up_people_user ON meet_up_people(user_id);
`;

/** A meet-up nobody ended is over after this long. */
export const MEETUP_TTL_S = 2 * 3600;
/** It stays listed (as ended) this long, so every phone can say so once. */
export const MEETUP_GRACE_S = 15 * 60;
/** Made without signal and sent later than this: the others have moved on, so it's refused. */
export const MEETUP_MAX_QUEUED_S = 20 * 60;
/** Deleted this long after they end. */
export const MEETUP_RETENTION_S = 2 * 86400;
/** A group's meet-up in its chat is this and its id (shared MeetUps.MESSAGE_PREFIX). */
export const MESSAGE_PREFIX = 'mu_';
const MAX_PEOPLE = 50;
const ANSWERS = new Set(['going', 'declined', 'here']);

export function meetUpRoutes({ q, HttpError, readJson, str, now, push, limit, log = console }) {
  const over = (m, t) => m.ended_at !== null || m.ends_at <= t;

  async function notify(m, fromName, people, groupId) {
    try {
      const t = now();
      const to = (await q(
        `SELECT p.user_id, p.token, p.platform, p.env, p.lang, l.activity, l.paused, l.updated_at
           FROM push_tokens p LEFT JOIN locations l ON l.user_id = p.user_id
          WHERE p.user_id = ANY($1) AND p.user_id NOT LIKE 'review:%' AND ${allows('messages', 'p.user_id')}`, [people])).rows;
      const outs = await Promise.all(to.map((p) => sendEach(q, push, [p], (lang) => {
        const say = texts(lang);
        return { title: say('meetUpTitle', { place: m.destination.name }), body: say('meetUpBody', { name: fromName }),
          quiet: isSkiing(p, t), data: { kind: 'meet_up', id: m.id, ...(groupId ? { groupId } : {}) } };
      })));
      logPushes(log, 'meet-up', to.length, outs, to.filter((x) => isSkiing(x, t)).length);
    } catch (e) {
      log.error('meet-up push:', e.message);
    }
  }

  /** The meet-ups I made or was asked to, newest first; the ones just over too. For GET /api/shares. */
  async function mine(me, t = now()) {
    const list = (await q(
      `SELECT m.*, mp.status, u.name AS owner_name, ${PIC('u')} AS owner_picture
         FROM meet_up_people mp JOIN meet_ups m ON m.id = mp.meet_up_id JOIN users u ON u.id = m.owner_id
        WHERE mp.user_id = $1 AND COALESCE(m.ended_at, m.ends_at) > $2
          AND (m.owner_id = $1 OR ${LINKED('$1::text', 'm.owner_id', '$3')})
        ORDER BY m.created_at DESC LIMIT 20`, [me, t - MEETUP_GRACE_S, t])).rows;
    if (!list.length) return [];
    const people = (await q(
      `SELECT mp.meet_up_id, mp.status, u.id, u.name, ${PIC('u')} AS picture
         FROM meet_up_people mp JOIN users u ON u.id = mp.user_id
        WHERE mp.meet_up_id = ANY($1) AND u.id <> $2 AND ${LINKED('$2::text', 'u.id', '$3')}
        ORDER BY u.name, u.id`, [list.map((m) => m.id), me, t])).rows;
    return list.map((m) => ({
      id: m.id,
      owner: { id: m.owner_id, name: m.owner_name, picture: m.owner_picture || undefined },
      destination: m.destination,
      area: m.area || undefined,
      createdAt: m.created_at,
      endsAt: m.ends_at,
      ended: over(m, t),
      mine: m.owner_id === me,
      status: m.status,
      people: people.filter((p) => p.meet_up_id === m.id)
        .map((p) => ({ id: p.id, name: p.name, picture: p.picture || undefined, status: p.status })),
    }));
  }

  const routes = {
    /**
     * A meeting point for these people: { id, destination: { lat, lon, name, kind?, ref? }, area?, people: [ids], groupId?, at? }.
     * [groupId]: in that group's chat too, if I'm in it. The phone makes [id], so a retry isn't a second one. Ends the one I made before. -> { ok, people: how many were asked }.
     * 400 bad_meet_up, 403 nobody_here, 409 id_taken, 422 refused_words, 410 too_old (queued too long), 429 slow_down.
     */
    'POST /api/meetups': async (req, me) => {
      const b = await readJson(req, 16384);
      const id = typeof b.id === 'string' && ID_RE.test(b.id) ? b.id : null;
      const destination = cleanDestination(b.destination);
      const wanted = Array.isArray(b.people) ? [...new Set(b.people.filter((x) => typeof x === 'string' && x !== me))].slice(0, MAX_PEOPLE) : [];
      if (!id || !destination || !wanted.length) throw new HttpError(400, 'bad_meet_up');
      if (refused(destination.name)) throw new HttpError(422, 'refused_words'); // it lands on their lock screens
      const t = now();
      const sentAt = typeof b.at === 'number' && Number.isFinite(b.at) ? Math.min(b.at, t) : t;
      if (t - sentAt > MEETUP_MAX_QUEUED_S) throw new HttpError(410, 'too_old');
      const same = (await q('SELECT owner_id, (SELECT count(*)::int FROM meet_up_people WHERE meet_up_id = $1) AS n FROM meet_ups WHERE id = $1', [id])).rows[0];
      if (same) {
        if (same.owner_id !== me) throw new HttpError(409, 'id_taken');
        return { ok: true, people: same.n - 1 };
      }
      if (!limit(me)) throw new HttpError(429, 'slow_down');
      const area = str(b.area, 80);
      const there = { lat: destination.lat, lon: destination.lon, area };
      // Someone who paused sharing keeps their last place on the server: enough to know they're at this ski area.
      const people = (await q(
        `SELECT u.id, l.lat, l.lon, l.area FROM users u JOIN locations l ON l.user_id = u.id
          WHERE u.id = ANY($2) AND l.updated_at > $3 AND ${LINKED('$1::text', 'u.id', '$4')}`,
        [me, wanted, t - LOCATION_MAX_AGE_S, t])).rows
        .filter((p) => sameWorld(me, p.id) && sameArea(there, p, SAME_AREA_M)).map((p) => p.id);
      if (!people.length) throw new HttpError(403, 'nobody_here');
      const groupId = typeof b.groupId === 'string' && (await q(
        `SELECT 1 FROM ski_groups g JOIN group_members gm ON gm.group_id = g.id AND gm.user_id = $2 WHERE g.id = $1 AND ${ACTIVE('g', '$3')}`,
        [b.groupId, me, t])).rowCount ? b.groupId : null;
      const c = clean({ place: destination.name, placeKind: 'hut', lat: destination.lat, lon: destination.lon });
      // One statement, so nobody ever sees a meet-up without its people.
      const made = await q(
        `WITH before AS (UPDATE meet_ups SET ended_at = $5 WHERE owner_id = $2 AND ended_at IS NULL AND ends_at > $5),
              m AS (INSERT INTO meet_ups (id, owner_id, area, destination, created_at, ends_at) VALUES ($1, $2, $3, $4::jsonb, $5, $6)
                    ON CONFLICT (id) DO NOTHING RETURNING id),
              line AS (INSERT INTO group_messages (id, group_id, from_id, code, place, place_kind, lat, lon, at, created_at)
                       SELECT $8 || m.id, $9, $2, 'meet_at', $10, $11, $12, $13, $14, $5 FROM m WHERE $9::text IS NOT NULL
                       ON CONFLICT (id) DO NOTHING)
         INSERT INTO meet_up_people (meet_up_id, user_id, status, updated_at)
         SELECT m.id, p.id, CASE WHEN p.id = $2 THEN 'going' ELSE 'asked' END, $5 FROM m, unnest($7::text[]) AS p(id)`,
        [id, me, area, JSON.stringify(destination), t, t + MEETUP_TTL_S, [me, ...people],
          MESSAGE_PREFIX, groupId, c.place, c.placeKind, c.lat, c.lon, sentAt]);
      if (!made.rowCount) return { ok: true, people: people.length }; // the same one, sent twice at once
      log.log('meet-up: made', JSON.stringify({ people: people.length, notHere: wanted.length - people.length, group: groupId !== null, queuedS: Math.round(t - sentAt) }));
      const fromName = (await q('SELECT name FROM users WHERE id = $1', [me])).rows[0]?.name || 'Skier';
      setImmediate(() => { notify({ id, destination }, fromName, people, groupId).catch(() => {}); });
      return { ok: true, people: people.length };
    },

    /** I'm going, can't make it, or I'm there: { status }. Everyone who's coming is there: it's over. */
    'POST /api/meetups/:id/answer': async (req, me, params) => {
      const status = (await readJson(req)).status;
      if (!ANSWERS.has(status)) throw new HttpError(400, 'bad_answer');
      const t = now();
      const r = await q(
        `UPDATE meet_up_people p SET status = $3, updated_at = $4 FROM meet_ups m
          WHERE m.id = p.meet_up_id AND m.id = $1 AND p.user_id = $2 AND m.ended_at IS NULL AND m.ends_at > $4 RETURNING p.status`,
        [params.id, me, status, t]);
      if (!r.rowCount) throw new HttpError(404, 'unknown_meet_up');
      const done = await q(
        `UPDATE meet_ups SET ended_at = $2 WHERE id = $1 AND ended_at IS NULL
            AND NOT EXISTS (SELECT 1 FROM meet_up_people WHERE meet_up_id = $1 AND status IN ('asked', 'going'))
          RETURNING created_at`, [params.id, t]);
      log.log('meet-up: answer', JSON.stringify({ status, over: done.rowCount > 0,
        ...(done.rowCount ? { tookS: Math.round(t - done.rows[0].created_at) } : {}) }));
      return { ok: true };
    },

    /** Its owner calls it off, for everyone. */
    'POST /api/meetups/:id/end': async (_req, me, params) => {
      const r = await q('UPDATE meet_ups SET ended_at = COALESCE(ended_at, $3) WHERE id = $1 AND owner_id = $2 RETURNING id', [params.id, me, now()]);
      if (!r.rowCount) throw new HttpError(404, 'unknown_meet_up');
      log.log('meet-up: ended by its owner');
      return { ok: true };
    },
  };

  async function purge(t = now()) {
    return (await q('DELETE FROM meet_ups WHERE ends_at < $1', [t - MEETUP_RETENTION_S])).rowCount;
  }

  return { routes, mine, purge };
}
