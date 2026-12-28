// A WhatsApp message to Bogdan each time someone starts their ski day (he asked on 2026-12-28), by whatsapp.js.
//
// It goes by the apps' own log line, not by PUT /api/location: that one never comes from people who don't share their
// location. Phones send their logs within a minute or so, at most 15 minutes later in the pocket, or once back online.
//
// It says who and at which ski area (Bogdan asked for the name, 2026-12-28; privacy.html says so). The name goes nowhere
// else: not into our logs. One message per person per day, so a
// stop and a new start is no news. Nothing for the store reviewers' login and our test accounts, nor for phones without
// an account, which today are our simulators.

import { isSandbox } from './testaccounts.js';
import { nameInText, whatsappToBogdan } from './whatsapp.js';

/** A day starts at midnight here, as on /admin/ (overview.js). */
const TZ = 'Europe/Bucharest';
/** Older than this (a phone that was offline for long) isn't news. */
const NEWS_S = 24 * 3600;
/** Later than this, the message says when it was. */
const LATE_S = 20 * 60;

const clock = new Intl.DateTimeFormat('en-GB', { timeZone: TZ, hour: '2-digit', minute: '2-digit' });

export function skiDayNotice({ q, env, resorts, now, log = console, ...options }) {
  const send = whatsappToBogdan({ env, ...options });

  async function tell(me, e, id) {
    const place = e.area && resorts.place(e.area)?.name; // the id is whatever the phone says: only a name we know goes out
    const before = await q(`SELECT 1 FROM logs WHERE user_id = $1 AND category = 'recording' AND event = 'start' AND id < $2
        AND (ts AT TIME ZONE '${TZ}')::date = (to_timestamp($3) AT TIME ZONE '${TZ}')::date LIMIT 1`, [me, id, e.ts]);
    if (before.rowCount) return;
    const name = nameInText((await q('SELECT name FROM users WHERE id = $1', [me])).rows[0]?.name);
    const late = now() - e.ts > LATE_S ? `, at ${clock.format(e.ts * 1000)} Romanian time` : '';
    await send(`⛷️ ${name || 'Someone'} started their ski day${place ? ` at ${place}` : ''}${late}.`);
  }

  /** Call it once per log line, when it's stored under [id]. Returns at once. */
  return (me, e, id) => {
    if (!send || !me || isSandbox(me) || e.category !== 'recording' || e.event !== 'start' || now() - e.ts > NEWS_S) return;
    setImmediate(() => tell(me, e, id).catch((err) => log.error('ski day notice:', err.message)));
  };
}
