// How many people look at pistioapp.com each day, for /admin/. The site's own pages say "someone opened me"
// (site/visit.js), so requests from the apps, our tests and robots that run no scripts never count.
//
// No cookie, and nobody can be followed from one day to the next: a visitor is a hash of their address and browser
// with a secret made for that day. Secret and hashes go when the day is over; only the day's total stays.

import crypto from 'node:crypto';

export const VISITS_SCHEMA = `
CREATE TABLE IF NOT EXISTS site_daily (day date PRIMARY KEY, visitors integer NOT NULL);
CREATE TABLE IF NOT EXISTS site_secret (day date PRIMARY KEY, secret text NOT NULL);
CREATE TABLE IF NOT EXISTS site_seen (day date NOT NULL, who text NOT NULL, PRIMARY KEY (day, who));
`;

/** Robots by the name they give, and apps fetching a shared link for its preview. */
export const ROBOT = /bot|crawl|spider|slurp|headless|lighthouse|preview|facebookexternalhit|meta-external|^whatsapp\/|python|curl/i;
const TODAY = `(now() AT TIME ZONE 'Europe/Bucharest')::date`;

/** Forgets who visited on earlier days. */
export async function forgetVisitors(q) {
  await q(`DELETE FROM site_seen WHERE day < ${TODAY}`);
  await q(`DELETE FROM site_secret WHERE day < ${TODAY}`);
}

export async function countVisit(q, ip, browser) {
  if (!browser || ROBOT.test(browser)) return;
  const made = await q(`INSERT INTO site_secret (day, secret) VALUES (${TODAY}, $1) ON CONFLICT DO NOTHING RETURNING day`, [crypto.randomBytes(32).toString('hex')]);
  if (made.rowCount) await forgetVisitors(q);
  const { day, secret } = (await q(`SELECT to_char(day, 'YYYY-MM-DD') AS day, secret FROM site_secret ORDER BY day DESC LIMIT 1`)).rows[0];
  const who = crypto.createHmac('sha256', secret).update(`${ip}\n${browser}`).digest('hex');
  await q(`WITH fresh AS (INSERT INTO site_seen (day, who) VALUES ($1, $2) ON CONFLICT DO NOTHING RETURNING day)
    INSERT INTO site_daily (day, visitors) SELECT day, 1 FROM fresh ON CONFLICT (day) DO UPDATE SET visitors = site_daily.visitors + 1`, [day, who]);
}
