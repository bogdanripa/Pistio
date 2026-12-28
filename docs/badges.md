# Pistio badges

The initial catalog contains Founding Skier. A signed-in skier can see their own progress in Settings. "Invite friends" opens the native share sheet with a personal friend invitation. After qualification a second button, "Share my badge", shares the same invitation with the award number and date. The recipient should reopen the same link after installation. No public profile is created.

## Qualification

- The first 10,000 accounts to reach three recorded days and three activated referrals receive lifetime access. Numbers start at 37, so the 10,000 places run from 37 to 10,036. The server allocates each number and records the entitlement in one transaction. Account deletion retires the number.
- The first eligible invitation accepted within 24 hours of signup wins. It must have been registered before the account was created and must still be valid. An existing friendship, self-invite, review account or account with a qualifying day cannot generate a new referral. One verified day activates a referral.
- Release apps flag new uploads for verification. Older uploads are never scanned. Debug and replay builds are excluded. Skiing can be recorded offline with live sharing off. Progress appears after sync when Settings is reopened.
- A day counts once per UTC start date. A recording must finish after signup. GPX, SKIZ and marked simulations are excluded. A qualifying track has at least 20 points and 10 plausible downhill intervals in a known ski area totaling at least 60 seconds and 150 metres. The day needs at least 3 runs and 300 metres of descent in total. A run is at least 30 metres of descent, and a new one starts only after climbing back up at least 30 metres. Identical coordinate sequences cannot earn credit twice. These are plausibility checks. A modified client can fabricate a plausible track.
- Deleting a backup leaves earned progress intact. Account deletion clears personal records. An earned badge survives removal of a referred account.

## Measuring rarity

Run `server/reports/badges.sql` on a read-only connection. A prepared invite is a link created for the share sheet. A user can still cancel sharing. The conversion denominator is prepared links and the numerator counts links that activated at least one skier. Review real day percentiles before proposing a lifetime milestone. Explorer and community contribution awards need separate evidence of distinct resorts and corroboration. No candidate threshold is approved.

## Release checks

Use a staging server and release clients. Record a private outing offline, sync, then reinstall on the other platform. Verify the same progress and no extra day. Confirm an imported track stays in the logbook without advancing the badge. Open a shared invitation after installation, sign in, and verify activation only after the invited skier syncs a qualifying day. Check the awarded number and date in the share sheet. Inspect the badges and founders log categories for failed loads, skipped recordings and retries.
