-- Prepared links are not confirmed sends. Count each link once even if multiple people activate.
SELECT kind, count(*) AS awards, min(awarded_at)::date AS first_award, max(awarded_at)::date AS latest_award
FROM badge_awards GROUP BY kind;

WITH links AS (
  SELECT s.kind, s.earned, s.invite_id, count(r.skier) AS signups,
    count(r.skier) FILTER (WHERE EXISTS (
      SELECT 1 FROM founder_days d WHERE d.user_id = r.skier
    )) AS activations
  FROM badge_shares s LEFT JOIN founder_referrals r ON s.invite_id = r.share_id
  GROUP BY s.kind, s.earned, s.invite_id
)
SELECT kind, earned, count(*) AS prepared, sum(signups) AS signups, sum(activations) AS activated_skiers,
  round(100.0 * count(*) FILTER (WHERE activations > 0) / count(*), 2) AS activated_link_pct
FROM links GROUP BY kind, earned;

-- Measure before choosing a lifetime milestone. Includes only skiers with qualifying recordings.
SELECT count(*) AS skiers, percentile_disc(ARRAY[0.5, 0.9, 0.99]) WITHIN GROUP (ORDER BY days) AS day_percentiles
FROM (SELECT count(*) AS days FROM founder_days GROUP BY user_id) totals;
