# Pistio — iOS

Track your skiing. Navigate the mountain. Meet your friends. Improve the map together.

This is the iOS MVP scaffold for the product brief *Pistio — Product Vision & Build Brief*:
SwiftUI app (iOS 17+) plus `PistioCore`, a platform-independent Swift package with all the
domain logic, so it can be unit-tested anywhere and reused by a backend later.

## Getting started

```sh
brew install xcodegen
xcodegen generate        # creates Pistio.xcodeproj from project.yml
open Pistio.xcodeproj
```

Set your development team on the Pistio target to run on a device. Background GPS needs a real device;
in the simulator use *Features → Location → Freeway Drive* or a GPX file.

Run the core tests without Xcode:

```sh
cd Packages/PistioCore && swift test
# optional smoke test against a real resort extract (Overpass JSON):
PISTIO_OSM_JSON=/path/to/resort.json swift test --filter RealDataTests
```

## Layout

| Path | What |
| --- | --- |
| `Packages/PistioCore/Sources/PistioCore/Import` | GPX parser, Ski Tracks `.skiz` reader (ZIP + pure-Swift inflate), bulk importer with day splitting and duplicate detection |
| `…/Activity` | Ski / lift / stopped segmentation, day statistics (runs, vertical, top speed, …), `SkiDay` |
| `…/Map` | `ResortMap` (directed piste/lift graph with provenance and status), OpenStreetMap/Overpass importer, catalog search |
| `…/Routing` | Ability-aware time-based router, Smart Meet Up planner (minimises the latest arrival), route deviation / ETA-change detection |
| `…/Community` | Contributions (permanent facts vs expiring reports), moderation policy, applying verified edits to map and routing |
| `Pistio/Services` | GPS recorder (background, crash-safe checkpoints), logbook storage, import queue, resort download/offline cache, contributions, live-location service |
| `Pistio/Views` | Today/Map, slope & lift search, Meet Up, Logbook/Import, Contribute, Settings |

## MVP status vs. the brief

| Brief item | Status |
| --- | --- |
| Background GPS recording, basic stats, day history | ✅ `LocationRecorder`, `ActivitySegmenter`, `StatsCalculator`, Logbook |
| Bulk SKIZ + GPX import, duplicates, retry, original data kept, seasons & lifetime totals | ✅ — SKIZ layout inferred, **validate with real backups** (see below) |
| Offline map + searchable slope/lift catalog with names, numbers, difficulty, status | ✅ seeded from OpenStreetMap, cached on device |
| Directed routing with ordered slope/lift instructions, respecting ability | ✅ |
| Groups with live locations, per-person routes/ETAs, deviation & delay alerts, stale indicator | ✅ logic + UI; ⚠️ **live sharing uses demo friends until a backend exists** |
| Automatic meeting-point recommendation with alternatives | ✅ (brief lists it as next iteration; cheap to include) |
| One-tap reports, “what is this called?” prompts, corrections, verification queue | ✅ locally; ⚠️ needs sync backend to be shared |
| Passive gap detection, queue inference, 3D, Watch, Garmin/Strava | ⏭ next iterations |

## Things to verify early

- **SKIZ format.** It is undocumented. The reader expects a ZIP with `Nodes.csv`
  (`timestamp, lon, lat, alt, course, speed, hAcc, vAcc`) and handles header rows, millisecond
  timestamps and swapped coordinates, with a GPX fallback. Test it against real exports, including older ones.
- **Map data licence.** OSM data is ODbL: keep the attribution (shown in the app) and respect share-alike
  if the derived map database is redistributed. Use an own Overpass/tile service in production;
  the public instances have usage limits.
- **Pilot resort.** Poiana Brașov is preset. Against real OSM data the importer builds a 733-node network,
  64% of slopes/lifts named; 7 of 10 lift bottoms reach each other for an advanced skier. The remaining gaps
  (e.g. the Slalom platter 400 m from anything, Bradul ending 106 m short of the base) are real gaps in OSM data,
  which is what the Contribute flow is for. Check against the official resort map before the pilot.
- **Routing heuristics** (speeds per ability, lift boarding times, station walking radius) are first guesses
  in `SkierProfile`, `LiftType` and `OSMImporter.Options`. Calibrate them with recorded days.

## Next backend pieces

1. Accounts, friends, groups; live location relay (opt-in, per group, with expiry).
2. Contribution sync + moderation API enforcing `ModerationPolicy` server-side; resort override feeds.
3. Pistio-hosted resort data service (pre-built graphs per resort, provenance, rollback).

Trademark, App Store name and domain availability for “Pistio” are still to be verified; the bundle id
`app.pistio.ios` is a placeholder.
