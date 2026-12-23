-- #73. Run with psql -f against the Pistio database. Counts are per platform.
-- Only skiers (the view account_kinds, server/overview.js): no store robots, reviewers or test accounts.
-- Active = authenticated upload of a ui/screen event dated within the last 168 hours.
-- Upload identity may differ from identity at capture for buffered events.
-- Prefer the latest explicit snapshot across devices in the window. Only use
-- legacy events for accounts with no snapshot. Settings counts cover snapshots only.
-- "Not granted" includes never asked. "Enabled" describes the monitoring gate,
-- not successful geofence registration, notification delivery or ski-day activation.
WITH bounds AS (SELECT now() AS cutoff), recent AS (
    SELECT user_id, platform, ts, id, category, event, data
    FROM logs CROSS JOIN bounds
    WHERE ts >= cutoff - interval '168 hours' AND ts < cutoff
      AND user_id IN (SELECT id FROM account_kinds WHERE kind = 'skier')
      AND platform IN ('ios', 'android')
      AND ((category = 'ui' AND event = 'screen')
        OR (category = 'presence' AND (
            event = 'access' OR (platform = 'ios' AND event IN ('armed', 'off'))
            OR (platform = 'android' AND event = 'refresh'))))
), active AS (
    SELECT DISTINCT platform, user_id FROM recent WHERE category = 'ui'
), latest AS (
    SELECT DISTINCT ON (platform, user_id) platform, user_id,
        event, data,
        CASE WHEN event = 'access' THEN data->'monitoring'
             WHEN event = 'armed' THEN 'true'::jsonb
             WHEN event = 'off' THEN 'false'::jsonb
             ELSE data->'on' END AS enabled,
        CASE WHEN event = 'off' THEN data->'always'
             WHEN event = 'refresh' THEN data->'background' END AS permission
    FROM recent WHERE category = 'presence'
    ORDER BY platform, user_id, (event = 'access') DESC, ts DESC, id DESC
), states AS (
    SELECT platform, enabled, event, data,
        CASE WHEN event = 'access' THEN
                 CASE data->>'background' WHEN 'granted' THEN true WHEN 'not_granted' THEN false END
             WHEN enabled = 'true'::jsonb AND permission IS NULL THEN true
             WHEN enabled = 'false'::jsonb THEN
                 CASE permission WHEN 'true'::jsonb THEN true WHEN 'false'::jsonb THEN false END
             WHEN enabled = 'true'::jsonb AND permission = 'true'::jsonb THEN true
        END AS granted
    FROM active LEFT JOIN latest USING (platform, user_id)
)
SELECT platform, count(*) AS active_users,
    count(granted) AS known_users,
    round(100.0 * count(granted) / count(*), 1) AS coverage_pct,
    count(*) FILTER (WHERE granted) AS granted_users,
    round(100.0 * count(*) FILTER (WHERE granted) / count(*), 1) AS granted_pct_of_active,
    count(*) FILTER (WHERE NOT granted) AS not_granted_users,
    count(*) - count(granted) AS unknown_users,
    count(*) FILTER (WHERE enabled = 'true'::jsonb) AS monitoring_enabled,
    count(*) FILTER (WHERE enabled = 'false'::jsonb) AS monitoring_disabled,
    count(*) FILTER (WHERE granted AND enabled = 'false'::jsonb) AS granted_but_disabled,
    count(*) FILTER (WHERE event = 'access') AS snapshots,
    count(*) FILTER (WHERE event = 'access' AND data->'autoStart' = 'true'::jsonb) AS auto_start,
    count(*) FILTER (WHERE event = 'access' AND data->'reminders' = 'true'::jsonb) AS reminders,
    count(*) FILTER (WHERE event = 'access' AND data->'arrival' = 'true'::jsonb) AS arrival,
    count(*) FILTER (WHERE event = 'access' AND data->>'notifications' = 'granted') AS notifications_granted,
    count(*) FILTER (WHERE event = 'access' AND data->>'notifications' = 'provisional') AS notifications_provisional,
    count(*) FILTER (WHERE event = 'access' AND data->>'notifications' = 'not_granted') AS notifications_off
FROM states GROUP BY platform ORDER BY platform;
