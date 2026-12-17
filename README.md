![Pistio — the Waze for skiing](docs/brand/banner.jpg)

# Pistio

Track your skiing. Navigate the mountain. Meet your friends. Improve the map together.

MVP for the product brief *Pistio — Product Vision & Build Brief*: native apps on iOS (SwiftUI) and
Android (Jetpack Compose) on top of one **Kotlin Multiplatform core** (`shared/`). The core holds all
the domain logic, so both apps import, compute statistics, route and moderate identically, and a
future backend can run the same rules on the JVM.

```
shared/        Kotlin Multiplatform core → Android library, JVM, and Shared.framework for iOS
androidApp/    Android app (Compose, osmdroid/OpenStreetMap tiles, fused location)
Pistio/        iOS app (SwiftUI, MapKit, CoreLocation), project generated from project.yml
```

## Requirements

- JDK 17. Gradle comes with the wrapper (`./gradlew`).
- Android: Android SDK with platform 35 (Android Studio, or set `sdk.dir` in `local.properties`).
- iOS: macOS with Xcode 15+ and [XcodeGen](https://github.com/yonaskolb/XcodeGen).

## Shared core

```sh
./gradlew :shared:jvmTest                  # fast tests on any machine
./gradlew :shared:allTests                 # + iOS simulator tests (macOS)
# optional smoke test against a real resort extract (Overpass JSON):
PISTIO_OSM_JSON=/path/to/resort.json ./gradlew :shared:jvmTest --tests '*RealDataTest*' --rerun-tasks -i
```

| Package (`shared/src/commonMain/kotlin/app/pistio/core/…`) | What |
| --- | --- |
| `importing` | GPX parser, Ski Tracks `.skiz` reader (ZIP + pure-Kotlin inflate), bulk importer with day splitting and duplicate detection |
| `activity` | Ski / lift / stopped segmentation, day statistics (runs, vertical, top speed, …), `SkiDay`, seasons and lifetime totals, GPX export |
| `map` | `ResortMap` (directed piste/lift graph with provenance and status), OpenStreetMap/Overpass importer, catalog search, resort presets |
| `routing` | Ability-aware time-based router, Smart Meet Up planner (minimises the latest arrival), route deviation / ETA-change detection |
| `community` | Contributions (permanent facts vs expiring reports), `ModerationPolicy`, `ContributionBook`, applying verified edits to map and routing |
| `PistioJson`, `PistioCore` | One on-disk JSON format for both apps; Swift-friendly entry points (Objective-C export has no default arguments) |

## Android

```sh
./gradlew :androidApp:installDebug         # device or emulator connected
./gradlew :androidApp:assembleDebug :androidApp:lintDebug
```

Recording runs in a foreground service (type `location`), so it keeps going with the screen off without
the background-location permission. Shared `.gpx`/`.skiz` files open straight into the importer; the
Logbook can import whole folders (Storage Access Framework). Map tiles come from the public OpenStreetMap
tile server, which is fine for development but **not for production traffic** — switch to a tile provider
or Pistio's own tiles before release.

## iOS

```sh
brew install xcodegen
xcodegen generate        # creates Pistio.xcodeproj from project.yml
open Pistio.xcodeproj
```

The Xcode build runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode` first, which compiles the
Kotlin core into `Shared.framework` (the first build takes a few minutes). Swift code does `import Shared`;
`Pistio/Services/Interop.swift` holds the small conveniences for Kotlin types (epoch seconds ↔ `Date`,
`KotlinDouble?` for nullable numbers, `Identifiable` conformances).

Set your development team on the Pistio target to run on a device. Background GPS needs a real device;
in the simulator use *Features → Location → Freeway Drive* or a GPX file.

## Brand

`docs/brand/` holds the logo, banner and a 512 px icon (store listings). Colours: blue `#0045FB`,
teal `#00D8CC`, navy `#051840` — `Brand` in the Android UI, `Color.brand…` and the accent colour on iOS.
Active routes are drawn in teal so they don't read as a blue slope. App icons are generated from the mark
in `docs/brand/logo.png` (Android adaptive + themed icon, iOS 1024 px icon).

## Build note

`settings.gradle.kts` lists Google's Maven Central mirror before Maven Central because Maven Central
rate-limited the build machine. Either works; reorder if you prefer.

## MVP status vs. the brief

| Brief item | Status |
| --- | --- |
| Background GPS recording, basic stats, day history | ✅ both apps |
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
- **Map data licence.** OSM data is ODbL: keep the attribution (shown in both apps) and respect share-alike
  if the derived map database is redistributed. Use an own Overpass/tile service in production;
  the public instances have usage limits.
- **Pilot resort.** Poiana Brașov is preset. Against real OSM data the importer builds a 733-node network,
  64% of slopes/lifts named; 7 of 10 lift bottoms reach each other for an advanced skier. The remaining gaps
  (e.g. the Slalom platter 400 m from anything, Bradul ending 106 m short of the base) are real gaps in OSM data,
  which is what the Contribute flow is for. Check against the official resort map before the pilot.
- **Routing heuristics** (speeds per ability, lift boarding times, station walking radius) are first guesses
  in `SkierProfile`, `LiftType` and `OsmImporter.Options`. Calibrate them with recorded days.

## Next backend pieces

1. Accounts, friends, groups; live location relay (opt-in, per group, with expiry).
2. Contribution sync + moderation API enforcing `ModerationPolicy` server-side (reuse `shared` on the JVM);
   resort override feeds.
3. Pistio-hosted resort data service (pre-built graphs per resort, provenance, rollback).

Trademark, store names and domain availability for “Pistio” are still to be verified; the ids
`app.pistio.ios` and `app.pistio.android` are placeholders.
