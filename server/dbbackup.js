// The database's nightly copies in R2, made on the Raspberry Pi by tools/db-backup/backup.sh. Here: old ones go after 30 days,
// and Bogdan gets an email when a night is missing. It's the server that looks, so a script that never ran is noticed too.
//
//   db/<YYYY-MM-DDTHHMMZ>.dump.cms            one night, encrypted
//   db-gone/<unix seconds>-<sha256 of the id>   an account deleted then (backup.js): restore.sh deletes it again

export const KEEP_DAYS = 30;
const DAY_MS = 24 * 3600 * 1000;
/** The copy is made at 03:45 Bucharest time (00:45 or 01:45 UTC), and looked for at 03:00 UTC. */
const LATE_MS = 12 * 3600 * 1000;
const NAME = /^db\/(\d{4}-\d\d-\d\d)T(\d\d)(\d\d)Z\.dump\.cms$/;

export const goneKey = (atS, hash) => `db-gone/${Math.floor(atS)}-${hash}`;

/** Until the next 03:00 UTC. */
export function untilCheck(at = new Date()) {
  const next = new Date(at);
  next.setUTCHours(3, 0, 0, 0);
  if (next <= at) next.setUTCDate(next.getUTCDate() + 1);
  return next.getTime() - at.getTime();
}

/** Looks at the copies, tells [notify] what's wrong, and deletes what's too old. Without a bucket it does nothing. */
export async function checkCopies({ store, notify, now = Date.now() }) {
  if (!store) return;
  let copies;
  try {
    copies = (await store.list('db/')).flatMap(({ key, size }) => {
      const m = NAME.exec(key);
      return m ? [{ key, size, at: Date.parse(`${m[1]}T${m[2]}:${m[3]}:00Z`) }] : [];
    }).sort((a, b) => b.at - a.at);
  } catch (e) {
    await notify(`Couldn't check the database backup\nCloudflare R2 didn't answer (${e.message}). The next check is tomorrow.`);
    return;
  }
  const [last, before] = copies;
  if (!last || now - last.at > LATE_MS) {
    await notify(`Last night's database backup is missing\n${last ? `The newest copy is from ${new Date(last.at).toISOString().slice(0, 16).replace('T', ' ')} UTC.` : 'There is no copy at all.'}\n`
      + 'Why: /var/log/pistio-db-backup.log on the Raspberry Pi.');
  } else if (before && last.size < before.size / 2) {
    await notify(`Last night's database backup is much smaller\n${last.size} bytes, and ${before.size} the time before. Something may have been deleted. The older copies are kept for ${KEEP_DAYS} days.`);
  }
  // Counted back from the newest copy, not from today: when the backups stop, the last ones stay.
  const oldest = last ? Math.min(now, last.at) - KEEP_DAYS * DAY_MS : 0;
  for (const { key, at } of copies) if (at < oldest) await store.del(key);
  for (const { key } of await store.list('db-gone/')) if (Number(/^db-gone\/(\d+)-/.exec(key)?.[1]) * 1000 < oldest - DAY_MS) await store.del(key);
}
