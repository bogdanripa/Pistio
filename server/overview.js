// The staff homepage, /admin/ (site/admin/index.html): how many skiers Pistio has, how that grows, what they do and
// what they run. Totals only, never a name. staff.js has checked who asks.
//
// Not every account is a skier. Every Android build is opened by Google's test robots, and Apple's reviewers sign up
// too; the build Mac has test accounts. The view account_kinds sorts them, for this page and the reports next to it:
//   sandbox  the store reviewers' shared login and our own test accounts: never counted
//   once     signed up over a day ago, gone within the hour, never came back, no friends, no ski day. Mostly store
//            robots, but a real person who only looked counts here too: shown apart, never hidden
//   skier    everyone else; someone new counts as a skier until their first day is over

import { TEST_PREFIX } from './testaccounts.js';

/** The day starts at midnight here, for the charts. */
const TZ = 'Europe/Bucharest';
/** The public store of each platform: "up to date" means on its newest build. */
const STORES = { ios: 'appstore', android: 'play' };
const CACHE_MS = 30_000;

export const OVERVIEW_SCHEMA = `
CREATE TABLE IF NOT EXISTS overview_daily (
  day date PRIMARY KEY,
  opened integer NOT NULL
);
CREATE OR REPLACE VIEW account_kinds AS
SELECT u.id, u.created_at, CASE
    WHEN u.id LIKE 'review:%' OR u.id LIKE '${TEST_PREFIX}%' THEN 'sandbox'
    WHEN u.created_at < now() - interval '1 day'
      AND GREATEST(u.updated_at, s.last, l.last) < u.created_at + interval '1 hour'
      AND NOT EXISTS (SELECT 1 FROM friendships f WHERE f.user_id = u.id)
      AND NOT EXISTS (SELECT 1 FROM ski_visits v WHERE v.user_id = u.id) THEN 'once'
    ELSE 'skier' END AS kind
FROM users u
LEFT JOIN (SELECT user_id, max(last_used) AS last FROM sessions GROUP BY user_id) s ON s.user_id = u.id
LEFT JOIN (SELECT user_id, max(ts) AS last FROM logs WHERE user_id IS NOT NULL GROUP BY user_id) l ON l.user_id = u.id;
`;

/** A log line that means someone had the app open; phones also log while they check in from the background. */
const OPENED = `((category = 'app' AND event = 'foreground') OR (category = 'ui' AND event = 'screen'))`;
const SKIERS = `(SELECT id FROM account_kinds WHERE kind = 'skier')`;

/**
 * How many skiers opened the app on each of the last 12 days, kept because the logs behind it go after 14 days. The
 * last 6 are worked out again each time, for phones that send late; an older day stays as it was first written.
 */
export async function overviewRollup(pool) {
  await pool.query(`WITH days AS (
      SELECT d::date AS day FROM generate_series((now() AT TIME ZONE '${TZ}')::date - 12, (now() AT TIME ZONE '${TZ}')::date - 1, interval '1 day') d
    ), seen AS (
      SELECT DISTINCT (ts AT TIME ZONE '${TZ}')::date AS day, user_id FROM logs WHERE ${OPENED} AND user_id IN ${SKIERS}
    )
    INSERT INTO overview_daily (day, opened) SELECT day, count(user_id) FROM days LEFT JOIN seen USING (day) GROUP BY day
    ON CONFLICT (day) DO UPDATE SET opened = excluded.opened WHERE excluded.day >= (now() AT TIME ZONE '${TZ}')::date - 6`);
}

/** [latestApk] (apk.js) knows how often the Android app was downloaded from the website. */
export function overviewReport(q, latestApk = async () => null) {
  let made = null, at = 0;

  async function work() {
    const one = async (sql, args) => (await q(sql, args)).rows[0];
    const totals = await one(`SELECT
        count(*) FILTER (WHERE kind = 'skier')::int AS skiers,
        count(*) FILTER (WHERE kind = 'once')::int AS once,
        count(*) FILTER (WHERE kind = 'skier' AND created_at > now() - interval '7 days')::int AS new7,
        count(*) FILTER (WHERE kind = 'skier' AND created_at BETWEEN now() - interval '14 days' AND now() - interval '7 days')::int AS before7
      FROM account_kinds WHERE kind <> 'sandbox'`);
    const opened = await one(`WITH o AS (SELECT user_id, max(ts) AS last FROM logs WHERE ${OPENED} AND user_id IN ${SKIERS} GROUP BY user_id)
      SELECT count(*) FILTER (WHERE (last AT TIME ZONE '${TZ}')::date = (now() AT TIME ZONE '${TZ}')::date)::int AS today,
        count(*) FILTER (WHERE last > now() - interval '7 days')::int AS week,
        (SELECT count(DISTINCT s.user_id)::int FROM sessions s WHERE s.last_used > now() - interval '7 days' AND s.user_id IN ${SKIERS}
          AND NOT EXISTS (SELECT 1 FROM logs l WHERE l.user_id = s.user_id AND l.ts > now() - interval '7 days')) AS silent
      FROM o`);
    const days = (await q(`WITH joined AS (
        SELECT (created_at AT TIME ZONE '${TZ}')::date AS day, count(*) FILTER (WHERE kind = 'skier') AS skiers, count(*) FILTER (WHERE kind = 'once') AS once
        FROM account_kinds WHERE kind <> 'sandbox' GROUP BY 1
      ), span AS (SELECT d::date AS day FROM generate_series((SELECT min(day) FROM joined), (now() AT TIME ZONE '${TZ}')::date, interval '1 day') d)
      SELECT to_char(day, 'YYYY-MM-DD') AS day, COALESCE(skiers, 0)::int AS skiers, COALESCE(once, 0)::int AS once, opened, visitors
      FROM span LEFT JOIN joined USING (day) LEFT JOIN overview_daily USING (day) LEFT JOIN site_daily USING (day) ORDER BY day`)).rows;
    if (days.length) days[days.length - 1].opened = opened.today;
    const apkDownloads = (await latestApk().catch(() => null))?.downloads ?? null;
    const doing = await one(`SELECT
        count(*) FILTER (WHERE EXISTS (SELECT 1 FROM friendships f WHERE f.user_id = k.id))::int AS friend,
        count(*) FILTER (WHERE EXISTS (SELECT 1 FROM group_members m WHERE m.user_id = k.id))::int AS "group",
        count(*) FILTER (WHERE EXISTS (SELECT 1 FROM push_tokens t WHERE t.user_id = k.id))::int AS push,
        count(*) FILTER (WHERE EXISTS (SELECT 1 FROM ski_visits v WHERE v.user_id = k.id))::int AS skied
      FROM account_kinds k WHERE kind = 'skier'`);
    // What each skier runs: the newest log line of each platform they use, or else what their phone last registered with.
    const phones = (await q(`WITH seen AS (
        SELECT user_id, platform, max(build::int) AS build FROM logs WHERE build ~ '^[0-9]{1,6}$' AND user_id IN ${SKIERS} GROUP BY 1, 2
        UNION ALL SELECT user_id, platform, app_build FROM push_tokens WHERE user_id IN ${SKIERS}
      ), best AS (SELECT user_id, platform, max(build) AS build FROM seen WHERE platform IN ('ios', 'android') GROUP BY 1, 2),
      newest AS (SELECT CASE channel WHEN '${STORES.ios}' THEN 'ios' ELSE 'android' END AS platform, version, build FROM app_builds WHERE channel IN ('${STORES.ios}', '${STORES.android}'))
      SELECT platform, n.version, n.build, count(b.user_id)::int AS skiers, count(*) FILTER (WHERE b.build >= n.build)::int AS current
      FROM best b FULL JOIN newest n USING (platform) GROUP BY 1, 2, 3 ORDER BY platform DESC`)).rows;
    const snow = await one(`SELECT count(DISTINCT user_id) FILTER (WHERE day = to_char(now() AT TIME ZONE '${TZ}', 'YYYY-MM-DD'))::int AS today,
        count(DISTINCT user_id)::int AS skiers, count(DISTINCT (user_id, day))::int AS days
      FROM ski_visits WHERE first_at > extract(epoch FROM now()) - 30 * 86400 AND user_id IN ${SKIERS}`);
    const resorts = (await q(`SELECT COALESCE(max(area_name), area) AS name, count(DISTINCT user_id)::int AS skiers, count(*)::int AS days
      FROM ski_visits WHERE first_at > extract(epoch FROM now()) - 30 * 86400 AND user_id IN ${SKIERS}
      GROUP BY area ORDER BY skiers DESC, days DESC, name LIMIT 8`)).rows;
    // An iPhone tells of one crash twice, in the same moment: our own trace and Apple's.
    const crashes = await one(`SELECT count(DISTINCT (device_id, date_trunc('minute', ts)))::int AS crashes, count(DISTINCT device_id)::int AS phones,
        max(COALESCE(data->>'build', build)::int) FILTER (WHERE COALESCE(data->>'build', build) ~ '^[0-9]{1,6}$') AS build FROM logs
      WHERE category = 'crash' AND ts > now() - interval '7 days' AND user_id IN ${SKIERS}`);
    return { at: Math.round(Date.now() / 1000), ...totals, opened, days, apkDownloads, doing, phones, snow: { ...snow, resorts }, crashes };
  }

  // Several staff tabs, or an impatient reload, cost the Pi one reading of the logs.
  return () => {
    if (!made || Date.now() - at > CACHE_MS) { at = Date.now(); made = work(); made.catch(() => { made = null; }); }
    return made;
  };
}
