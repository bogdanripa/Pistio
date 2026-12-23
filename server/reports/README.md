# Skier reactivation (#73)

Set `ANALYTICS_EMAIL` to the authorized Gmail address and register `https://pistioapp.com` as a JavaScript origin on the Pistio web client. Open `https://pistioapp.com/admin/analytics/` and sign in with Google. When unconfigured nobody can sign in. The page shows up to 90 daily summaries. Access expires with the Google ID token or after one hour.

The server creates `reactivation_daily` during migration. At startup and shortly after UTC midnight it recalculates the six most recent completed windows. This allows for late uploads while the entire eight days of input still fit inside raw log retention. Summaries contain counts and percentages only. They persist after raw logs expire. A prolonged outage or an upload after the last recalculation can leave gaps.

## Reading the numbers

- An account is active on a platform if an authenticated batch includes a screen view dated within the seven days before the UTC cutoff. A person using both platforms can count on both. Only skiers count: store robots, reviewers and test accounts are left out (the view `account_kinds`, `server/overview.js`). Authentication identifies the uploader of a buffered batch.
- Prefer the latest explicit settings snapshot for that account and platform across devices. Older clients provide partial evidence from monitoring events. Missing evidence is unknown. A missing grant can mean the system never asked. Android notification access is app-wide and individual channels may still be muted.
- For a live rolling seven-day check run `psql "$DATABASE_URL" -f server/reports/background-access.sql` from the repository root using a read-only connection.
- Notification counts cover the seven days ending one day earlier. Only the new clients emit matching random notice IDs. Old nudge logs cannot establish scheduling or interaction. Scheduling means the operating system accepted a request. Delivery and reading are unobserved.
- Each schedule can count once per outcome. Match opens and declines by notice ID and type. Count new recordings on the same account, platform and device in the 24 hours from scheduling, including automatic starts. Resumes are excluded. Several notices may precede the same recording. An open followed by a start must fit in the original window.

## Checking a release

Use a test account on each platform. Change permission and arrival settings, then check snapshot coverage after a sync. Exercise welcome, start and friends-here notices. Open one and start a day, decline another and resume an existing recording. Compare the next eligible summaries with the expected outcomes. A notice needs a full 24 hours before the next UTC cutoff to appear.
