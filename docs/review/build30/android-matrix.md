# Android build 30: emulator test matrix

Emulators only (no Android phone). Four AVDs, run one at a time:

| AVD | Android | Screen | Image |
|---|---|---|---|
| pistio28small | 9 (API 28) | 1080x1920, 420 dpi (5", 731 dp tall) | google_apis arm64 |
| pistio33 | 13 (API 33) | 1080x2400 (Pixel 6) | google_apis arm64 |
| pistio36xl | 16 (API 36) | 1344x2992 (Pixel 9 Pro XL) | google_apis arm64 |
| pistio35tablet | 15 (API 35) | 2560x1600 (Pixel Tablet) | google_play arm64 |

## How to run

```
# instrumented UI tests (28 on API 29+, 24 on API 28; Test Orchestrator, fresh app data per test)
./gradlew :androidApp:connectedDebugAndroidTest
# same, plus animations off, screenshots pulled, logcat saved and checked for crashes/ANRs (exit 3 if any)
SHOTS=docs/review/build30 androidApp/uitest/run_android_tests.sh [SkiExploreTest]
# lifecycle over adb (google_apis image, needs adb root): rotation, process death, Doze, arrival, battery
SHOTS=docs/review/build30 python3 androidApp/uitest/lifecycle_test.py [case_name ...]
```

## Instrumented tests (flow x device)

PASS = green in the final run on that device. "PASS (after fix)" = failed first, fixed (bug or test), re-run green.
`-` = not applicable (SdkSuppress: background location is a separate permission from Android 10, notifications from 13).

| Flow (test) | API 28 small | API 33 | API 36 XL | API 35 tablet |
|---|---|---|---|---|
| First launch: allow location, sign-in screen (`firstLaunch_allowLocation_thenSignInScreen`) | PASS | PASS | PASS | PASS |
| First launch: deny location, app usable, away card waits (`firstLaunch_denyLocation_appStillUsable`) | PASS (after fix: sign-in off screen) | PASS | PASS | PASS |
| Reviewer email sign-in dialog opens, disabled until filled, cancels | PASS (after fix) | PASS | PASS | PASS |
| Name step: "At least 2 letters", "no email or link", saves (`nameStep_validatesAndSaves`) | PASS (after fix) | PASS | PASS | PASS |
| Name step: Skip keeps suggestion | PASS (after fix) | PASS | PASS | PASS |
| Existing user confirms name once | PASS | PASS | PASS | PASS |
| Notifications permission asked with location | - | PASS | PASS | PASS |
| Background disclosure: decline | - | PASS | PASS | PASS |
| Background disclosure: accept, "Allow all the time" | - | PASS | PASS | PASS |
| Background disclosure: accept, then refuse in system settings | - | PASS | PASS | PASS |
| Android 9: no disclosure, background comes with location | PASS | - | - | - |
| START, record, auto-pause, resume, Finish, Logbook day, full-screen map | PASS | PASS | PASS | PASS |
| Pause and resume by hand | PASS | PASS | PASS | PASS |
| Away card, Explore row opens resort page (one tap), close page, Back | PASS | PASS (after test fix) | PASS | PASS |
| Open slope map: Exploring bar, no START; Back: away card + camera on me | PASS | PASS | PASS | PASS |
| Back after closing the away card with X (before/after shots) | PASS | PASS | PASS | PASS |
| Location button away: camera on me, no Explore, no START | PASS | PASS (after test fix) | PASS | PASS |
| Location button while exploring: stays in Explore, both in view | PASS | PASS | PASS | PASS |
| Relaunch while exploring (recreate + close/reopen): bar or away card, Back works | PASS | PASS | PASS | PASS |
| At a resort, START; explore another (fresh-snow notification > page > Open slope map); Back: START at mine | PASS | PASS (after app fix) | PASS | PASS |
| At Sinaia, explore Poiana Brasov while fixes arrive: Exploring bar, no START; Back: START at Sinaia | PASS | PASS (after app fix) | PASS | PASS |
| Conditions panel opens/closes, webcams on resort page, webcam browser | PASS | PASS (after test fix) | PASS | PASS |
| Friends: Add a friend > shake > QR code | PASS | PASS (after test fix) | PASS | PASS |
| Friends: send a link > system share sheet | PASS (after test fix) | PASS | PASS | PASS |
| Groups: create | PASS | PASS | PASS | PASS |
| Quick message to a (demo) friend shows in the thread | PASS | PASS (after app fix) | PASS | PASS |
| Settings switches (share live location) | PASS | PASS | PASS | PASS |
| Settings > Notifications: "Start my ski day automatically" + disclosure decline | PASS | PASS | PASS | PASS |
| Update banner shows and dismisses | PASS | PASS | PASS | PASS |
| Logcat: FATAL EXCEPTION / ANR from app.pistio.android | none | none | none | PASS |
| Logcat: raw coordinates in `Pistio` lines | none | none | none | PASS |

## Lifecycle over adb (API 33, `lifecycle_test.py`)

| Case | Result | Notes |
|---|---|---|
| Rotation (user_rotation 0/1/3/0) | PASS | App is portrait-locked: stays portrait, no restart, no crash |
| Process death while exploring (HOME, `am kill`, relaunch) | PASS | Opens where I am (away card), Back/Explore state not resurrected, no START |
| Process death while recording (HOME, `kill -9`, relaunch) | PASS | Recording service brought back; `recording/resume`; same day on screen; Finish works |
| Doze (`deviceidle force-idle`, battery unplugged) while recording | PASS | RecordingService still running in Doze; process alive; GPS fixes keep arriving |
| Doze + WorkManager presence job | PASS | Periodic job (6 h, BATTERY_NOT_LOW) still scheduled in Doze; presence check runs in Doze (debug hook). WorkManager won't run a periodic job early, so the job itself isn't forced |
| Geofences | PASS (seen once) | Armed around home (`presence/armed regions=20`) after `am kill`; a real `presence/check reason=geofence_enter` was delivered by Play services at Poiana (the process was in the background, started by the arrival check). Geofencing with the process dead and only `geo fix` moving the emulator didn't fire reliably: real phone |
| Arrival with app killed: notice, lift, automatic start, Undo | PASS (by hand for the Undo tap) | `DEBUG_CHECK --ef lat/lon` at Poiana: "start" notice shown; `DEBUG_LIFT`: `auto_start ok=true`, "Started your ski day at Poiana Brasov" with Undo; Undo: `auto_undo`, `recording/discard`, notification gone. The script can't see the shade in uiautomator on this image, the Undo tap was by coordinate |
| Battery: 10 min away (5 on screen, 5 in background) | PASS | No GPS registration attributed to the app in the window (`dumpsys location` history), no GPS time in batterystats. GPS only on the location button (one fix) and while recording |

Screenshots: `android-*-api<SDK>-<WxH>.png` in this folder (from the tests), plus
`android-back-after-x-before/after-*`, `android-locate-away-before/after-*`, `android-locate-away-after-realgps-api33-*`
(real GPS via `geo fix`, not mocked), `android-signin-small-before/after-api28-*`, `android-arrival-notification-*`,
`android-autostart-notification-*`, `android-relaunch-after-kill-*`.

Tablet: Pistio is portrait-locked, so on the Pixel Tablet (landscape) it runs letterboxed in a phone-width column
with Android's "See and do more" letterbox hint the first time (`android-*-api35-2560x1600.png`). Everything works;
no tablet layout.

Final runs: API 28 24/24 (5 fixed, then re-run green), API 33 28/28 (last 3 re-run green after fixes), API 36 28/28,
API 35 tablet 28/28 in one run each.

## Bugs found and fixed (androidApp only)

1. Explore cancelled at a resort, fix while loading (coordinator's report): `data/AutoResort.kt:94` (inside-open-area branch ignores fixes while a different, explored area is loading) with `exploringId` set in `explore()`/`browse()`, cleared in `endExplore()`.
2. Explore cancelled by the camera settling over my own area: `data/AutoResort.kt:222` `browse()` ignores camera reports during a deliberate explore until the explored area is open and the camera has been over it (`reached`, set at `:159`). Root cause on Android: `ui/SkiScreen.kt:267` never moved the camera to an area opened from Explore/a resort page while exploring (it returned early when browsing), so the camera stayed over my resort and the next settle ended Explore. The camera now flies to a deliberately explored area (`AutoResort.exploringOnPurpose`, `:214`).
3. Quick message didn't appear in the friend sheet after sending: `ui/FriendSheet.kt:115` the messages version was collected but never read (a delegated state that's never read doesn't trigger recomposition); the thread is now `remember(msgVersion, friendId)`. Same latent pattern remains (not fixed, unverified impact) at `ui/SkiScreen.kt:284` (friends' photos version) and `ui/ContributeScreen.kt:75`.
4. Sign-in unreachable on short phones: `ui/SignInScreen.kt:126` the 4-line 60 sp headline pushed "Sign in with Google", reviewer and developer sign-in below the screen on a 5" 1080x1920 (731 dp). Under 800 dp the page now scrolls, with fixed gaps and a 48 sp headline; taller screens unchanged.
5. At a ski area that isn't built in, a busy Overpass meant "You're not at a ski area" for 30 minutes: `data/AutoResort.kt:117` a failed lookup now falls back to the bundled ski-area list (no network) and is retried after 2 minutes, not 30 (one request at most); logged as `area/lookup_failed` with the error class only.
6. A fix that arrived while an area was opening was dropped: `data/AutoResort.kt:88`/`:147` it's looked at again once the area is open (no new location request).
7. Raw coordinates in logcat: `Diag.kt:68` logcat now prints the sanitized event data (positions rounded like telemetry), not the raw map (e.g. `report/sent at`, `nav/off_route at`).

Test seams (debug/test only, no behaviour change): `testTag`s (start_panel, exploring_bar, recording_panel, away_card,
logbook_day, quick_suggestion, toggle:*), `ConditionsRepository.showForTest`, `AppUpdate.showForTest`.

## Not fixed / to note

- Settings > Display name saves without the name step's validation (email/link/2-letter rules), `ui/SkiParts.kt` SettingsSheet.
- Away from the slopes with the app on screen, Pistio doesn't notice arriving at a ski area by itself (no GPS while away, by design; the background geofence or the location button does it).
- The location button when no fix comes within 20 s (`explore/locate_no_fix`): nothing on screen says so.
- Automatic start from a background lift detection needs Android's background-FGS allowance: from the debug broadcast it was refused (`fgs_not_allowed`, the app then shows the "Tap Start" notice). With a real geofence/activity-recognition event Android grants it; to confirm on a real phone.

## Needs a real phone

- Arrival geofence on the road (Play services location, cell/Wi-Fi), and the automatic start's foreground-service allowance on Android 12+.
- Barometer lift detection, GPS accuracy on the slopes, auto-pause at a real lift queue.
- Doze/App Standby buckets over hours (OEM battery savers: Samsung, Xiaomi), notification delivery while idle.
- Battery drain numbers (batterystats on an emulator has no real GPS/radio cost).
- Google sign-in (Credential Manager), push (FCM), share sheet targets, camera QR scan, shake to add.
