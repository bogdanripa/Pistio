-- Seven days of schedules ending 24h before the UTC cutoff. This leaves every
-- notification the same follow-up time, including those near midnight.
WITH events AS (
    SELECT user_id, platform, device_id, ts, category, event,
           data->>'noticeId' AS notice, data->>'kind' AS kind, data->>'action' AS action
    FROM logs
    WHERE ts >= $1::timestamptz - interval '192 hours' AND ts < $1
      AND user_id IN (SELECT id FROM account_kinds WHERE kind = 'skier') AND platform IN ('ios', 'android')
      AND device_id IS NOT NULL AND device_id NOT IN ('', 'unknown')
      AND ((category = 'presence' AND event IN ('scheduled', 'interaction'))
        OR (category = 'recording' AND event = 'start'))
), schedules AS (
    SELECT user_id, platform, device_id, kind, notice, min(ts) AS scheduled
    FROM events
    WHERE event = 'scheduled' AND kind IN ('welcome','start','friends')
      AND notice <> '' AND ts < $1::timestamptz - interval '24 hours'
    GROUP BY user_id, platform, device_id, kind, notice
), outcomes AS (
    SELECT s.*,
        bool_or(e.event = 'interaction') AS interacted,
        bool_or(e.event = 'interaction' AND e.action = 'decline') AS declined,
        min(e.ts) FILTER (WHERE e.event = 'interaction' AND e.action IN ('open','start')) AS opened,
        max(e.ts) FILTER (WHERE e.category = 'recording') AS started
    FROM schedules s LEFT JOIN events e
      ON e.user_id = s.user_id AND e.platform = s.platform AND e.device_id = s.device_id
      AND e.ts >= s.scheduled AND e.ts < s.scheduled + interval '24 hours'
      AND (e.category = 'recording' OR (e.event = 'interaction' AND e.notice = s.notice AND e.kind = s.kind))
    GROUP BY s.user_id, s.platform, s.device_id, s.kind, s.notice, s.scheduled
)
SELECT platform, kind, count(*) AS scheduled, count(DISTINCT user_id) AS accounts,
       count(*) FILTER (WHERE interacted) AS interacted,
       count(*) FILTER (WHERE declined) AS declined, count(opened) AS opened,
       count(started) AS started, count(*) FILTER (WHERE started >= opened) AS after_open
FROM outcomes GROUP BY platform, kind ORDER BY platform, kind
