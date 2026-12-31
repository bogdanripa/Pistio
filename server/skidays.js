// A WhatsApp message to Bogdan each time someone starts their ski day (he asked on 2026-12-28) or ends it (2026-12-31),
// by whatsapp.js.
//
// It goes by the apps' own log line, not by PUT /api/location: that one never comes from people who don't share their
// location. Phones send their logs within a minute or so, at most 15 minutes later in the pocket, or once back online.
//
// It says who and at which ski area (Bogdan asked for the name, 2026-12-28; privacy.html says so). The name goes nowhere
// else: not into our logs. One start per person per day, so a
// stop and a new start is no news. An end is told a little later, and not at all if they started again by then; whoever
// skis on after a long break ends their day twice. The end says how many
// runs they had that day (Bogdan, 2026-12-31). An undone automatic start (`discard`) is no end. Nothing for the store reviewers' login and our test accounts, nor for phones without
// an account, which today are our simulators.

import { isSandbox } from './testaccounts.js';
import { nameInText, wait, whatsappToBogdan } from './whatsapp.js';

/** A day starts at midnight here, as on /admin/ (overview.js). */
const TZ = 'Europe/Bucharest';
/** Older than this (a phone that was offline for long) isn't news. */
const NEWS_S = 24 * 3600;
/** Later than this, the message says when it was. */
const LATE_S = 20 * 60;
/** How long an end waits for a new start: people finish by mistake and go on seconds later. */
const END_WAIT_MS = 3 * 60_000;

const clock = new Intl.DateTimeFormat('en-GB', { timeZone: TZ, hour: '2-digit', minute: '2-digit' });

export function skiDayNotice({ q, env, resorts, now, endWaitMs = END_WAIT_MS, log = console, ...options }) {
  const send = whatsappToBogdan({ env, ...options });

  async function say(me, e, did, area, more = '') {
    const place = area && resorts.place(area)?.name; // the id is whatever the phone says: only a name we know goes out
    const name = nameInText((await q('SELECT name FROM users WHERE id = $1', [me])).rows[0]?.name);
    const late = now() - e.ts > LATE_S ? `, at ${clock.format(e.ts * 1000)} Romanian time` : '';
    await send(`${did === 'started' ? '⛷️' : '🏁'} ${name || 'Someone'} ${did} their ski day${place ? ` at ${place}` : ''}${late}${more}.`);
  }

  async function started(me, e, id) {
    const before = await q(`SELECT 1 FROM logs WHERE user_id = $1 AND category = 'recording' AND event = 'start' AND id < $2
        AND (ts AT TIME ZONE '${TZ}')::date = (to_timestamp($3) AT TIME ZONE '${TZ}')::date LIMIT 1`, [me, id, e.ts]);
    if (!before.rowCount) await say(me, e, 'started', e.area);
  }

  async function ended(me, e) {
    await wait(endWaitMs);
    const again = await q(`SELECT 1 FROM logs WHERE user_id = $1 AND category = 'recording' AND event = 'start'
        AND ts > to_timestamp($2) AND ts <= to_timestamp($2) + $3 * interval '1 millisecond' LIMIT 1`, [me, e.ts, endWaitMs]);
    if (again.rowCount) return;
    // Where the day started: a day often ends by itself on the way home, when the phone names no ski area or the next one.
    const from = await q(`SELECT area FROM logs WHERE user_id = $1 AND category = 'recording' AND event = 'start' AND area IS NOT NULL
        AND ts <= to_timestamp($2) AND ts > to_timestamp($2) - interval '24 hours' ORDER BY ts DESC LIMIT 1`, [me, e.ts]);
    // All of that day's recordings: each counts its own runs. Null when the phone didn't say.
    const runs = (await q(`SELECT sum(CASE WHEN data->>'runs' ~ '^\\d{1,3}$' THEN (data->>'runs')::int END)::int AS n FROM logs
        WHERE user_id = $1 AND category = 'recording' AND event = 'day_finished' AND ts <= to_timestamp($2)
        AND (ts AT TIME ZONE '${TZ}')::date = (to_timestamp($2) AT TIME ZONE '${TZ}')::date`, [me, e.ts])).rows[0].n;
    await say(me, e, 'ended', from.rows[0]?.area || e.area, runs == null ? '' : `, with ${runs || 'no'} run${runs === 1 ? '' : 's'}`);
  }
  const tellers = { start: started, day_finished: ended };

  /** Call it once per log line, when it's stored under [id]. Returns at once. */
  return (me, e, id) => {
    if (!send || !me || isSandbox(me) || e.category !== 'recording' || !Object.hasOwn(tellers, e.event) || now() - e.ts > NEWS_S) return;
    setImmediate(() => tellers[e.event](me, e, id).catch((err) => log.error('ski day notice:', err.message)));
  };
}
