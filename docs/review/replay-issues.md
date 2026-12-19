# Replay review: real ski days on the simulators

Real recorded days (Ski Tracks exports, Campiglio, Dec 2026) were played into the iOS simulator as live GPS with
`tools/replay/` (see its README), and screenshots were taken at named moments. The raw tracks stay outside the
repo in `~/.pistio/fixtures/`. The only people shown are the dev account's demo friends.

Contact sheet: `docs/review/replay-contact-sheet.png`. Individual shots: `docs/review/replay/`.

**Coverage.**
- **Captured on iOS:** morning, lift queue, gondola, gondola with sparse GPS, chairlift.
- **Not captured on iOS:** lift top, runs, lunch, offline, bus, Logbook, rerouting. The runs were cut short by the
  release-build pause and by a busy Mac, where `simctl` timed out.
- **Not captured on Android:** the replay emulator's system_server kept being killed by the watchdog because the host
  was overloaded. The Android replay path is built and compiles; rerun with
  `PISTIO_EMU=<serial> tools/replay/moments.sh android` on a quieter machine.

## Issues

| # | Moment | Platform | What's wrong | Status |
|---|--------|----------|--------------|--------|
| 1 | Sign-in / onboarding | both | GPS ran on screens with no map: sign-in and onboarding showed the location arrow, and Android started fused updates before an account existed. | **Fixed here.** The map's location (iOS `mapWantsLocation`, Android `startForegroundUpdates`) now starts only once signed in. A recording still always gets GPS. This lowers GPS duty and makes no network calls. |
| 2 | 03 gondola (10:39) | iOS | Mid-gondola the status says **"Skiing Red 73 Spinale dire…"**, while the same drawer counts the lift and shows "Last queue: Gondola 37". The live state and the Lock Screen/watch mislabel the ride. | Open. See the cross-check below: the shared detector gets this lift right on the raw track, so the start-up path is the suspect. No branch owns it. |
| 3 | 02 lift queue (10:34) | iOS | Standing in the Spinale queue (shuffling forward) reads **"Skiing"**. The queue should read Stopped, or better "In the queue". | Open, same owner as #2. |
| 4 | 05 chairlift (~09:49–09:52) | iOS | On the Nube d'Oro chair the status reads **"Stopped"**. `still()` only keeps LIFT if the previous state was LIFT, so a chair that was never recognised falls straight to Stopped. | Open, same owner as #2. |
| 5 | 04 gondola, a fix every 75 s | iOS | With sparse fixes (cabin, phone in a pocket) the status stays **"Starting…"** for the whole ride. The detector needs 5 fixes within 30 s, and no fallback exists. A fallback could use the day's segments or the lift line when fixes are sparse. | Open, same owner as #2. |
| 6 | 02, 03, 05 while recording | iOS | The map does not follow the skier after START. The track and the blue dot are off-screen (03 shows Pradalago while the skier is on Spinale), and the locate button is not engaged. With the drawer expanded over about 55% of the screen, the map shows nothing useful while skiing. | Open. A camera/drawer design call, kept out of this PR. Suggestion: on START, re-engage follow mode and collapse the drawer to its status line. |
| 7 | 01 morning | iOS | Friend labels collide with map labels: "Ioana · 6 min ago" sits on "56 Miramonti" and a hut icon, and Mihai's pin covers the blue dot at Palù. | Friend markers/icons belong to **claude/lift-tail**. Label collision is generic and still open. |
| 8 | 04 gondola sparse | iOS | The live track uses pink/magenta/yellow speed colours rather than yellow → orange → red, and on the lift its lines dash and break. | **claude/lift-tail** (palette, lift-line continuity). |
| 9 | 02 lift queue | iOS | The map zoomed in to a blank tile grid. MapKit tiles hadn't loaded at that zoom on a loaded simulator; it may be environmental. | Open. Recheck on a device. |
| 10 | Whole day (DB `logs`) | both | Chattiness: 30–50% of live states recorded for real users last **under a minute** (for one user, the lift median was 35 s and the skiing median 56 s). Every flip is a Lock Screen/watch update and possibly a voice line. | Open, same owner as #2. Needs hysteresis (say 45–60 s) before announcing a change. |
| 11 | START card with friends skiing | iOS | "X is already skiing" copy. | **claude/friends-skiing**. Not reviewed here. |
| 12 | Offline | both | Not captured (see Coverage). | **claude/offline-first**. |

### Cross-check: the shared detector on the raw days
`LiveStateReplayTest` was run on day 14 and day 15. It samples the live state every 10 s.

| Day | Hours | State changes | Within a minute of the last change | Mid-lift samples read as lift | Mid-lift samples read as skiing |
|-----|-------|---------------|------------------------------------|-------------------------------|---------------------------------|
| Day 14 | 7.4 h | 106 (14/h) | 30 | 90% | 1% |
| Day 15 | 6.9 h | 84 (12/h) | 21 | 85% | 0% |

So on the raw tracks the core detector rarely calls a lift "skiing". The mislabels in #2–#4 all came within about
2 minutes of START, after the morning so far had been loaded at once. They are therefore most likely in the
app-side start-up path, for example the state carried over at START or which fixes reach the detector, rather than
in the thresholds. A user pressing START late, or the app being relaunched mid-day, would hit the same path. Look
there first. #10 holds on the raw tracks too: about a quarter of changes follow the previous one within a minute.

The serif area names (PRADALAGO, SPINALE) are the intended piste-map look and are not an issue.

## Tools added
- `tools/replay/replay.sh` / `replay.py` plays a fixture on either platform, at real time or N×, and screenshots at
  named times.
- `tools/replay/moments.sh` runs the standard set of moments for a day.
- `tools/replay/contact_sheet.py` builds the contact sheet.
- `LiveStateReplayTest` (jvmTest, a no-op unless `PISTIO_TRACKS` is set) replays .skiz days through the live state
  every 10 s. It reports state changes per hour, the changes made within a minute of the previous one, and how often
  a mid-lift sample reads lift or skiing. It is the yardstick for #2–#5 and #10.
- App side, DEBUG only: a replay feed (`LiveReplay` in shared, plus a debug hook in each app's location
  service/tracker). The feed reads the fixture and ignores real fixes while it runs. Release builds are unchanged.
