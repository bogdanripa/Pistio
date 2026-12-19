# Replay a ski day into the simulators

`replay.sh` plays a recorded day (a Ski Tracks export, or any `time,lat,lon,alt,…` CSV) into a **debug** build as if it
were the phone's GPS, then screenshots named moments. It's for UI/UX reviews: the morning before START, a lift queue, a
chair, a gondola with sparse fixes, a run, a lunch break, the bus home, the finished day.

## Privacy

Fixtures are real GPS tracks. **They never go in the repo** (it's public). Keep them in `~/.pistio/fixtures/`
(or point `PISTIO_FIXTURES` elsewhere). Only commit screenshots, and check them for real names and emails first.

```sh
mkdir -p ~/.pistio/fixtures
unzip -p "Day_15_-_2026-2027.skiz" Nodes.csv > ~/.pistio/fixtures/day15.csv   # or pass the .skiz itself
```

## How it works

- **iOS** (`#if DEBUG`): launch arguments `-replayTrack <file> -replayFrom <fixture epoch> -replayWallStart <epoch>
  -replaySpeed 1 -replayAutoStart YES`. `LocationRecorder` feeds the fixture's fixes once a second (altitude, speed and
  accuracy kept) and ignores the real ones. The script also moves the simulator's location with `simctl location set`
  so that MapKit's blue dot follows.
- **Android** (debuggable builds): system properties `debug.pistio.replay` (a file in the app's external files dir),
  `.from`, `.wall`, `.speed`, `.autostart`. `LocationTracker` feeds the fixes; the map's "You" dot follows them.
- Both use `LiveReplay` (shared): the fixture moment `--at − --lead` is the launch time. With `--lead 120` (the default) the app has
  two minutes of live fixes before the shot, enough for the live state (lift / skiing / stopped) to settle. START (pressed
  automatically unless `--no-start`) loads the whole day up to then as "the morning so far", re-timed to end now.
- The clock is the real one (the app's times are wall-clock too); the shot names say which fixture moment they are.

`--speed N` skips ahead N× but makes every move N× faster (speeds, lift detection), so prefer `--speed 1` and a
`--lead` that ends where you want.

## Release builds

Fixes are verified on **release** builds too. The test hooks (developer sign-in with demo friends, replay) are compiled
in only when asked, never in store builds:

```sh
# iOS: Release with the PISTIO_REPLAY condition
xcodebuild -scheme Pistio -configuration Release -destination "id=$PISTIO_SIM" -derivedDataPath build/dd \
  'SWIFT_ACTIVE_COMPILATION_CONDITIONS=$(inherited) PISTIO_REPLAY' build
# Android: release with TEST_HOOKS
./gradlew :androidApp:assembleRelease -Ppistio.replay=true
```

`--friend demo-1` opens that demo friend's sheet for the shots (Ana demo-0, Mihai demo-1, Ioana demo-2). Once you're on
the map the demo friends stand around you: Ana half-way up the nearest lift, Mihai stopped on a slope ~600 m below you for
4 minutes, Ioana at the nearest hut. During a replay, quick messages follow the replayed day's time of day ("Lunch?").

## Usage

```sh
# Build and install a debug build first (Xcode Debug / ./gradlew :androidApp:installDebug), sign in once
# (Developer sign-in gives demo friends on the map).
export PISTIO_SIM=<simulator udid> PISTIO_EMU=emulator-5554

tools/replay/replay.sh ios     --fixture day15 --at 09:48:30 --shot chair
tools/replay/replay.sh android --fixture day15 --at 10:37:30 --shot gondola --shot gondola-top@10:42:40
tools/replay/replay.sh ios     --fixture day15 --at 09:25:10 --lead 45 --no-start --shot morning
tools/replay/replay.sh android --fixture day15 --at 12:55 --offline --shot lunch-offline
```

Shots land in `docs/review/replay/<name>-<platform>.png` (`--out` to change). `--hold` leaves the replay running
afterwards so you can drive the app by hand; relaunch the app normally to get the real GPS back.

`moments.sh` runs the whole review set on one platform.
