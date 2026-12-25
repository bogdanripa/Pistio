import { readFileSync } from 'node:fs';

const report = name => readFileSync(new URL('./reports/' + name + '.sql', import.meta.url), 'utf8').trim().replace(/;$/, '');
const access = report('background-access').replace('now() AS cutoff', '$1::timestamptz AS cutoff');
const notifications = report('notifications');

export const REACTIVATION_SCHEMA = `
CREATE TABLE IF NOT EXISTS reactivation_daily (
  cutoff date PRIMARY KEY,
  access_counts jsonb NOT NULL,
  notification_counts jsonb NOT NULL
)`;

// Recompute recent complete windows for late uploads. Never rewrite a window
// that may already have lost part of its input to the 90-day purge.
export async function rollup(pool, now = new Date()) {
  const midnight = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate());
  for (let days = 5; days >= 0; days--) {
    const cutoff = new Date(midnight - days * 86400000);
    await pool.query(`
      INSERT INTO reactivation_daily (cutoff, access_counts, notification_counts)
      SELECT ($1::timestamptz AT TIME ZONE 'UTC')::date,
        COALESCE((SELECT jsonb_agg(a) FROM (${access}) a), '[]'),
        COALESCE((SELECT jsonb_agg(n) FROM (${notifications}) n), '[]')
      ON CONFLICT (cutoff) DO UPDATE SET access_counts = excluded.access_counts,
        notification_counts = excluded.notification_counts`, [cutoff]);
  }
}

/** The last 90 daily reports, for the analytics page (site/admin/analytics); staff.js has checked who asks. */
export const reports = async (q) => ({ rows: (await q(`SELECT to_char(cutoff, 'YYYY-MM-DD') AS day, access_counts, notification_counts
    FROM reactivation_daily ORDER BY cutoff DESC LIMIT 90`)).rows });
