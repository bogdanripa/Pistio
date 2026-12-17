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
wearApp/       Wear OS companion (Compose for Wear, Data Layer to the phone)
Pistio/        iOS app (SwiftUI, MapKit, CoreLocation), project generated from project.yml
PistioWatch/   Apple Watch companion (SwiftUI, WatchConnectivity)
WatchShared/   phone ↔ Apple Watch message format (same JSON as Wear OS)
```

**Sign-in is Google only.** Create the OAuth clients and add their ids before the apps can sign in:
see [docs/google-sign-in.md](docs/google-sign-in.md). Debug builds without ids offer a local developer account.

## Requirements

- JDK 17. Gradle comes with the wrapper (`./gradlew`).
- Android: Android SDK with platform 35 (Android Studio, or set `sdk.dir` in `local.properties`).
- iOS: macOS with Xcode 15+ and [XcodeGen](https://github.com/yonaskolb/XcodeGen); watchOS 10+ for the watch app.
- A Google Cloud project with OAuth clients for sign-in ([setup](docs/google-sign-in.md)).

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
| `guidance` | Turn-by-turn maneuvers from a route (keep left/right, which lift and on which side, bubble/seats, community landmarks) and `VoiceGuide`, which decides *when* to speak |
| `voice` | Voice command parser, English and Romanian ("take me to slope 32", "top of Kanzel", "how long", "mute") |
| `group` | **Regroup** ("where is everyone?"): who's here, coming, took a wrong turn, stopped, or lost signal; time until the group is together; a better meeting point if someone went the wrong way. `DemoGroup` simulates friends until the backend exists |
| `assistant` | When a voice request may use a cloud LLM (it never does today) and monthly usage metering, see [docs/voice-costs.md](docs/voice-costs.md) |
| `account`, `watch` | Google ID token → `Account`; phone → watch state (`WatchState`) |
| `PistioJson`, `PistioCore` | One on-disk JSON format for both apps; Swift-friendly entry points (Objective-C export has no default arguments) |

## Voice

Guidance works like Waze: Pistio is **quiet until something is coming up**. Before each fork or lift it
gives one *prepare* call (about 20 s ahead, 120–350 m depending on speed) and one *act* call (about 6 s ahead),
for example:

> "In 200 metres, take the Fortini chairlift, on your left. It's the one with the blue bubble."
> "At the top, keep left onto the red Lupului slope."

Lift side comes from the approach direction. A community **landmark** ("How to recognise it" in Contribute,
e.g. "the blue bubble") is always spoken. Without one, Pistio describes the lift from OSM tags
(`aerialway:bubble`, `aerialway:occupancy`: "the 6-seater with a bubble"), but only when another lift starts within
250 m, i.e. when you could take the wrong one.

You can talk to Pistio from the mic button, a **headset button** while guiding, **the watch**, or on iPhone with
**Siri** ("Hey Siri, navigate with Pistio" → "Where to?"). Speech recognition runs on the device where the
language supports it. Guidance audio ducks music, and a speaker button mutes it.

Voice is free to run today: recognition, understanding and speech all happen on the device, with no LLM.
How a future LLM fallback would be paid for (Pistio covers it at launch, then a free allowance plus a paid
tier; safety features are never paywalled) is in [docs/voice-costs.md](docs/voice-costs.md).

## Regroup: "where is everyone?"

Whoever reaches the bottom first taps **Wait for the group here**, says "where is everyone?", asks Siri
("Where's my group in Pistio"), or uses the watch. Pistio then shows each friend as here, *n* minutes away,
took another way, stopped, or no signal, plus **"All together in ~4 min"**. The map shows everyone's way
down. It speaks only when something changes:

> "Mihai took a different way and is now 9 minutes away."
> "Ioana hasn't moved for 6 minutes on black 7."
> "No signal from Dan for 11 minutes. Last seen on red 53, Lupului."
> "Everyone's here."

- **Wrong turn:** the friend leaves the way they should take to you (same GPS-jitter filter as
  navigation). Their ETA is then recomputed via whatever is open, lifts included.
- **Stop:** no movement beyond 35 m. Shown after 2 minutes, announced after 5. Not raised next to a
  restaurant or hut, and not while on a lift.
- **No signal:** no update for 3 minutes. Announced after 10, because gaps are common on a mountain.

If someone went down the wrong side, Pistio may suggest a meeting point that brings everyone together
sooner. It ends by itself two minutes after everyone is together. Until the live-location backend exists,
friends are simulated (`DemoGroup`): one arrives quickly, one takes a few minutes, one stops halfway for
six minutes.

## Watches

Both watch apps are companions. The phone does GPS, routing and speech; the watch shows the next
instruction, distance and time left, or the day's stats while recording. Before each instruction it taps
the wrist (**two taps = left, three = right, one long = straight on or a lift**). It also takes dictated
requests and has start/stop buttons. On Wear OS the taps also come while the app is closed (listener
service + notification). On Apple Watch they come while the app is open; keep it frontmost while navigating.

## Android

```sh
./gradlew :androidApp:installDebug         # device or emulator connected
./gradlew :androidApp:assembleDebug :androidApp:lintDebug
```

Recording and guidance run in a foreground service (type `location`, plus `microphone` once audio is
allowed, so voice requests work with the screen off), so they keep going with the screen off without the background-location
permission. Shared `.gpx`/`.skiz` files open straight into the importer; the
Logbook can import whole folders (Storage Access Framework). Map tiles come from the public OpenStreetMap
tile server, which is fine for development but **not for production traffic** — switch to a tile provider
or Pistio's own tiles before release.

Wear OS: `./gradlew :wearApp:installDebug` on a paired watch or Wear emulator. It must keep the application id
`app.pistio.android`, because the Data Layer only connects apps with the same id, and it must be signed with the same key.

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

Before generating, copy `Config/Secrets.xcconfig.example` to `Config/Secrets.xcconfig` and add the Google
client ids (see docs/google-sign-in.md). XcodeGen adds the GoogleSignIn Swift package and the **PistioWatch**
target, which is embedded in the iPhone app. Siri phrases come from `Pistio/Intents/PistioIntents.swift` (App Intents).

Set your development team on the Pistio and PistioWatch targets to run on a device. Background GPS needs a real device;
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
| Google sign-in (only method) | ✅ both apps — needs your OAuth clients; ⚠️ backend token verification still to build |
| Voice guidance (Waze-style), voice requests, headset button, Siri | ✅ English guidance; requests in English + Romanian |
| Wear OS + Apple Watch companions | ✅ instruction, haptics, dictation, record/stop |
| Regroup: everyone coming, wrong turns, long stops, lost signal, time until together | ✅ logic + UI on phones and watches; ⚠️ demo friends until the live-location backend exists |
| Passive gap detection, queue inference, 3D, Garmin/Strava, standalone watch | ⏭ next iterations |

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

- **Voice on the mountain.** Test the guidance timing at real ski speeds, with gloves, wind and a helmet headset.
  Tune `VoiceGuide` thresholds (prepare ≈ 20 s, act ≈ 6 s) from recorded days. Check that on-device recognition
  copes with resort names, especially Romanian ones.
- **Headset buttons.** iOS sends play/pause only to the "now playing" app, and Android sends media buttons
  to the last active media session. If music is playing, the button may go to the music app instead.
- **Apple Watch project.** The project was written without a Mac. Check the watch target and the GoogleSignIn package in the generated project.

## Next backend pieces

1. Accounts (verify Google ID tokens, see docs/google-sign-in.md), friends, groups; live location relay (opt-in, per group, with expiry).
   Regroup needs fixes every ~10–15 s while a group is together. Also push "the group is waiting at X" to those still coming.
   A new meeting point chosen by one person should reach everyone.
2. Cloud assistant endpoint (later): Google-token auth, per-user metering and limits, spend cap and kill switch (docs/voice-costs.md).
3. Contribution sync + moderation API enforcing `ModerationPolicy` server-side (reuse `shared` on the JVM);
   resort override feeds.
4. Pistio-hosted resort data service (pre-built graphs per resort, provenance, rollback).

Trademark, store names and domain availability for “Pistio” are still to be verified; the ids
`app.pistio.ios` and `app.pistio.android` are placeholders.
