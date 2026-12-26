// How many people look at pistioapp.com each day, for /admin/. The site's own pages say "someone opened me"
// (site/visit.js), so requests from the apps, our tests and robots that run no scripts never count.
//
// No cookie, and nobody can be followed from one day to the next: a visitor is a hash of their address and browser
// with a secret made for that day. Secret and hashes go when the day is over; only the day's total stays.

import crypto from 'node:crypto';
import { BlockList, isIPv6 } from 'node:net';

export const VISITS_SCHEMA = `
CREATE TABLE IF NOT EXISTS site_daily (day date PRIMARY KEY, visitors integer NOT NULL);
CREATE TABLE IF NOT EXISTS site_secret (day date PRIMARY KEY, secret text NOT NULL);
CREATE TABLE IF NOT EXISTS site_seen (day date NOT NULL, who text NOT NULL, PRIMARY KEY (day, who));
`;

/** Robots by the name they give, and apps fetching a shared link for its preview. */
const ROBOT = /bot|crawl|spider|slurp|headless|lighthouse|preview|facebookexternalhit|meta-external|^whatsapp\/|python|curl/i;
// Meta opens an ad's link over and over to check it, often as an ordinary Chrome, so only the address gives it away.
// Its networks: what AS32934 announces (whois -h whois.radb.net -- '-i origin AS32934', 2026-12-25). Phones never browse from them.
const META = new BlockList();
for (const net of ['31.13.24.0/21', '31.13.64.0/18', '45.64.40.0/22', '57.141.0.0/19', '57.141.32.0/22', '57.144.0.0/14', '66.220.144.0/20', '69.63.176.0/20', '69.171.224.0/19',
  '74.119.76.0/22', '102.132.96.0/20', '103.4.96.0/22', '129.134.0.0/16', '157.240.0.0/16', '163.70.128.0/17', '163.77.128.0/17', '173.252.64.0/18', '179.60.192.0/22', '185.60.216.0/22',
  '185.89.216.0/22', '204.15.20.0/22', '2401:db00::/32', '2620:0:1c00::/40', '2803:6080::/29', '2a03:2880::/31', '2a03:83e0::/30']) {
  const [at, bits] = net.split('/'); META.addSubnet(at, +bits, isIPv6(at) ? 'ipv6' : 'ipv4');
}
/** Whether nobody is behind a request: no browser name, a robot's, or an address of Meta's own. */
export const robot = (ip, browser) => !browser || ROBOT.test(browser) || META.check(ip, isIPv6(ip) ? 'ipv6' : 'ipv4');
const TODAY = `(now() AT TIME ZONE 'Europe/Bucharest')::date`;

/** Forgets who visited on earlier days. */
export async function forgetVisitors(q) {
  await q(`DELETE FROM site_seen WHERE day < ${TODAY}`);
  await q(`DELETE FROM site_secret WHERE day < ${TODAY}`);
}

export async function countVisit(q, ip, browser) {
  if (robot(ip, browser)) return;
  const made = await q(`INSERT INTO site_secret (day, secret) VALUES (${TODAY}, $1) ON CONFLICT DO NOTHING RETURNING day`, [crypto.randomBytes(32).toString('hex')]);
  if (made.rowCount) await forgetVisitors(q);
  const { day, secret } = (await q(`SELECT to_char(day, 'YYYY-MM-DD') AS day, secret FROM site_secret ORDER BY day DESC LIMIT 1`)).rows[0];
  const who = crypto.createHmac('sha256', secret).update(`${ip}\n${browser}`).digest('hex');
  await q(`WITH fresh AS (INSERT INTO site_seen (day, who) VALUES ($1, $2) ON CONFLICT DO NOTHING RETURNING day)
    INSERT INTO site_daily (day, visitors) SELECT day, 1 FROM fresh ON CONFLICT (day) DO UPDATE SET visitors = site_daily.visitors + 1`, [day, who]);
}
