![Pistio — the Waze for skiing](docs/brand/banner.jpg)

# Pistio

Track your skiing. Navigate the mountain. Meet your friends. Improve the map together.

MVP for the product brief *Pistio — Product Vision & Build Brief*: native apps on iOS (SwiftUI) and
Android (Jetpack Compose) on top of one **Kotlin Multiplatform core** (`shared/`). The core holds all
the domain logic, so both apps import, compute statistics, route and moderate identically, and a
future backend can run the same rules on the JVM.

```
shared/        Kotlin Multiplatform core → Android library, JVM, and Shared.framework for iOS
androidApp/    Android app (Compose, osmdroid with OpenTopoMap relief, fused location)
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
| `voice` | Voice command parser, in every language of the app ("take me to slope 32", "top of Kanzel", "how long", "mute") |
| `group` | **Regroup** ("where is everyone?"): who's here, coming, took a wrong turn, stopped, or lost signal; time until the group is together; a better meeting point if someone went the wrong way. `DemoGroup` simulates friends until the backend exists |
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

Besides places, food and toilets, it answers, in every language of the app:

- "Which lift has the shortest queue?", "how long is the queue at Fortini?", "is the Fortini chair open?",
  "when do the lifts close?" (what skiers measured or reported, and the lift hours; it says so when it doesn't know)
- "Is there an easier way down?", "my knee hurts, take me down": the gentlest way to the valley, by lift where that's easier
- "Where's Ana?": a friend's place, how old it is, and how far
- "Avoid the Fortini chair", "stop avoiding it": for the rest of the day
- "Somewhere for lunch, but no blacks": the colour is remembered, then the request is handled

Voice is free to run today: recognition, understanding and speech all happen on the device, with no LLM.
(No model on the phone either, decided 2026-12-24: see [docs/voice-costs.md](docs/voice-costs.md).)
How a future LLM fallback would be paid for (Pistio covers it at launch, then a free allowance plus a paid
tier; safety features are never paywalled) is in [docs/voice-costs.md](docs/voice-costs.md).

## Regroup: "where is everyone?"

Whoever reaches the bottom first taps **Wait for the group here**, says "where is everyone?", asks Siri
("Where's my group in Pistio"), or uses the watch. Pistio then shows each friend as here, *n* minutes away,
took another way, stopped, last seen *n* minutes ago, or location paused, plus **"All together in ~4 min"**. The map shows everyone's way
down. It speaks only when something changes:

> "Mihai took a different way and is now 9 minutes away."
> "Ioana hasn't moved for 6 minutes on black 7."
> "Dan was last seen 11 minutes ago on red 53, Lupului. Battery was at 6%."
> "Everyone's here."

- **Wrong turn:** the friend leaves the way they should take to you (same GPS-jitter filter as
  navigation). Their ETA is then recomputed via whatever is open, lifts included.
- **Stop:** no movement beyond 35 m. Shown after 2 minutes, announced after 5. Not raised next to a
  restaurant or hut, and not while on a lift.
- **Last seen:** no update for 3 minutes. Announced after 10, because gaps are common on a mountain.
  Low battery at the last update is mentioned.
- **Location paused:** the friend turned sharing off on purpose (Life360's distinction). It is shown, never raised as a worry.

If someone went down the wrong side, Pistio may suggest a meeting point that brings everyone together
sooner. It ends by itself two minutes after everyone is together. Until the live-location backend exists,
friends are simulated (`DemoGroup`): one arrives quickly, one takes a few minutes, one stops halfway for
six minutes.

## The map

The map is meant to read like the printed piste map at the lift station, not a road map with lines on top:

- **Relief underneath, washed out.** OpenTopoMap tiles (contours and hill shading) with the colour drained and
  lightened (`PisteMapStyle.baseColorMatrix()`), so the snow is pale and the runs stand out.
- **Runs in piste colours** (green, blue, red, black, orange freeride), with a white casing. **Lifts in black.**
- **Number discs** on the runs ("53" in a red disc), repeated every 900 m on long runs, with names when you zoom in.
  **Lift labels** ("32 Fortini Express") run along the line. **Area names** (Spinale, Grostè, 5 Laghi…) appear
  in large serif type.
- **Ski rentals** as a dark teal badge with skis; only the ones in `server/extraplaces.js`, not every shop OpenStreetMap has.
- **Huts and bars** as brown and purple badges. A **WC** tag shows which have toilets, and it is green when
  the toilets are at slope level.
- Labels never overlap. `PisteMapStyle.labels()` picks what to show at each zoom level, in priority order.

All of this lives in the shared core, so Android (osmdroid overlay) and iOS (MapKit, muted, 3D relief) draw the
same map. `PisteMapPreview` (JVM test) renders it to PNG from an OSM extract:

```
PISTIO_PREVIEW=out/ PISTIO_TILES=tiles/ PISTIO_OSM_JSON=campiglio.json \
PISTIO_RESORT_ID=madonna-di-campiglio ./gradlew :shared:jvmTest --tests '*PisteMapPreview*'
```

Tap a hut to see its name, whether it has toilets and whether they are at slope level, plus **Take me there**.

## Local names

Each resort preset seeds the names people actually say (`ResortInfo.names`). For Madonna di Campiglio:

| Said | Means |
|---|---|
| Marilleva / "marileva" | top of the Marilleva 900 gondola (12) |
| Folgarida | top of the Folgarida gondola (1) |
| Spinale | top of the Spinale Express (37) |
| Grostè / "groste" | top of the Grostè gondola (46) |
| 5 Laghi / "5 lague" / "cinci lacuri" | top of the 5 Laghi gondola (55) |
| Pradalago | top of the Pradalago gondola (31) |
| Fortini / "32" | the Fortini Express gondola (32) itself |
| 53 / "red 53" | red slope 53, Pradalago diretta |

An area means "the top of its main lift". "32" alone means the Fortini gondola, while "slope 32" means
red 32 Mastellissima. Matching tolerates accents and small mistakes ("groste", "pradalgo"). Group nicknames still win.

## Huts, bars and toilets

The importer keeps restaurants, mountain huts, bars, cafés and toilets that are within 120 m of a slope or lift,
and drops those down in the village. Campiglio gets about 55 places to eat or drink. Toilets within 60 m of a hut
belong to the hut. A hut mapped twice in OSM appears once. One that isn't there can be added by a skier standing at it:
see "What's on the mountain isn't what's on the map".

**Toilets at slope level.** Hut toilets are often down a flight of stairs, which is hard in ski boots.
OSM almost never says so. Pistio uses three levels:

- **At slope level**: someone reported it, or (shown as "probably") the toilets are tagged wheelchair-accessible.
- **Stairs**: someone reported it, or OSM gives a level other than ground.
- **Unknown**: everything else. That is most huts today.

One tap in the hut sheet (Slope level / Stairs / None) fixes it for everyone. A single report is enough
(`ContributionKind.TOILETS`), and the latest one wins.

**Asking.** Voice ("where are the toilets", "toilets without stairs", "unde e toaleta", "where can we eat",
"o bere") or the **Nearest WC / Food** buttons find the nearest place **by skiing time**, not straight-line
distance (`Nearby.find`). Toilets with stairs count as 4 minutes further, and unknown ones as 1.5 minutes.
If the nearest toilets are not at slope level, the reply also gives the nearest that are.

## Home screen and tabs

Five tabs: **Ski** (home), **Friends**, **Logbook**, **Events**, **More**.

- **Ski** shows the piste map edge to edge. At the top: a search bar (slopes, lifts, huts) and quick chips
  for Toilets, Food and "Wait for group". At the bottom: one big **START** button. While recording, it turns
  into the day's live panel: what you're doing, elapsed time, downhill, runs, top speed and vertical, and a
  Finish button that asks first.
- **Tap any slope or lift** for its details: colour and number, length, lift type, seats, bubble and ride time.
  It also shows where it leads ("At the top"), what feeds it ("Slopes ending here" / "Lifts to its start"),
  huts on the way (with slope-level WC), "Take me there", your nicknames, one-tap reports, and "Something
  wrong?". The details come from `WayDetails` in the shared core. Tapping huts opens the hut sheet as before.
- **Friends** now holds "Plan where to meet" (it was its own tab). Until real live sharing exists, the skiers
  on the map are labelled as demo friends.
- **More** holds ski-day reminders, "Improve the map" (it was its own tab) and settings.

## Events

The Events tab lists events for skiers. The server sends every phone the same list, each event with who it's for
(everyone, or any/all of: lives in, is in, is within N km), and the phone picks (`core/events`, shared). So positions never
reach the server. It knows only the home country, and uses it for "new event" pushes (at most one a day).

- **Where someone is** comes from the last fix the app already had, looked up in small country outlines
  (`shared/catalog/countries.tsv`, `tools/countries`). Nothing is asked in the background.
- **Listings** are written by staff at `/admin/events/` (staff pages are static, `site/admin`; their data is under `/api/admin`); nothing goes live by itself. Partners
  add theirs at `/partners/` (`site/partners`, `server/partners.js`), and staff approve them or send them back. `/add-event` leads there.
- **Staff tabs:** the bar is drawn by `site/admin/staff.js` (`TABS`); a new tab is a line there, a page, and a part in `server/server.js`
  (`staffRoutes`). Pages that are a list and a decision share `site/admin/desk.js` and `desk` in `server/staff.js`.
- **Map of skiers**, `/admin/map/` (`server/usermap.js`): live and last seen, as numbers per ski area, never who or where exactly, as the privacy page says. Drawn with Leaflet over our
  own country outlines (`world.json`, Natural Earth), so no map service learns where our skiers are.
- **Campaign links**, `pistioapp.com/c-<code>` (`server/campaigns.js`): any code works at once, opens the homepage and counts a click. Names and numbers are at
  `/admin/campaigns/`. Link previews and robots don't count.
- **Server env:** `EVENTS_STAFF` (emails that may open the staff page, comma separated; else `ANALYTICS_EMAIL`),
  `EVENTS_APPROVAL=off` (what partners send in goes live without staff).
- **Screenshots:** `-demoEvents list|none|failed` on iPhone, `adb shell setprop debug.pistio.demoevents list` on Android.

## Recording on the Lock Screen

While you record, the ski day stays on the Lock Screen, like Ski Tracks does:
- **What it shows:** the day ("Day 14 · 2026/27"), what you're doing, and the slope or lift you're on.
- **Numbers:** altitude, elapsed time and total distance.
- **STOP button:** finishes and saves the day.
- **While guiding:** the next instruction, so a glance at the phone is enough.

- **iOS:** a Live Activity (`LiveActivity/` + the `PistioWidgets` extension). It also shows in the Dynamic
  Island: activity and distance when compact, everything when expanded. The time ticks on its own. The app
  sends an update only when something it shows changes: stats about every 10 s, altitude in 10 m steps, the
  slope or lift, or the instruction. STOP is a `LiveActivityIntent`, so it works without opening the app.
- **Android:** the recording notification. It is public on the lock screen, shows the same numbers and
  where you are, and the system ticks the elapsed time. The "Finish" button saves the day.

## Ski-day reminders ("you forgot to press Start")

On by default; needs "Allow all the time" (Android) or "Always" (iOS) location, which is asked for from
More, with an explanation, never on first launch. The decisions are the shared `PresencePolicy`
(`core/presence`). The platforms only supply location fixes and show notifications.

| Where you are | How often Pistio looks | How |
|---|---|---|
| Far from any ski area (home) | every 6 h, coarse | Android: WorkManager + geofences; iOS: significant-location changes + region monitoring |
| Within 40 km of a ski area | every 15 min, coarse | Android: WorkManager (15 min is its floor); iOS: significant changes + the "near" region |
| At a ski area, 7:00–18:00 | every 15 min, coarse; plus the "at" geofence | same |
| Recording | continuous, precise | the existing recording service; iOS also has significant-location changes on, only while the day records, so it can start Pistio again if it was ended |

- **Start reminder, at most once a day.** It needs all of: at a ski area, between 7:00 and 15:00, not
  recording, and not told "Not today". It also needs a sign the day has begun: the phone left where it spent
  the night (the last fix between midnight and 5 am) by 300 m or more, is moving, has climbed 80 m or more,
  or just arrived. The notification has **Start** (opens the app and starts recording) and **Not today**.
- **Finish reminder.** It fires while recording after 16:00, once you've stayed within 150 m for 25 minutes
  or left the area. Buttons: **Finish** and **Keep going**.
- Location history for this stays on the phone (one remembered sample, the overnight spot, and which days
  were already reminded).
- Google Play reviews `ACCESS_BACKGROUND_LOCATION`. The store listing needs the declaration and a video of
  the in-app explanation. The feature is the "core functionality" argument: remind skiers to record.
- iOS allows 20 monitored regions, so it watches the 20 nearest (two per ski area) and re-picks after a
  move of 50 km or more. Android allows 100 geofences.

## Screenshots without an emulator

`androidApp/src/test/.../Screenshots.kt` renders the real app (real view model, real Campiglio map) on the
JVM with Robolectric and Roborazzi:

```sh
PISTIO_OSM_JSON=campiglio.json \
PISTIO_TILES_ZIP=campiglio-tiles.zip   # optional: OpenTopoMap/{z}/{x}/{y}.png, else a grey grid
PISTIO_TRACKS=dir-with-skiz            # optional: your own days for the logbook shots (keep them local)
./gradlew :androidApp:testDebugUnitTest --tests '*Screenshots*'
```

Images land in `androidApp/build/screenshots`. Without `PISTIO_OSM_JSON` it only shoots the first-open screen.

## Friends and invites

Inviting works like Life360's circles, with less friction ([docs/life360-notes.md](docs/life360-notes.md)):

1. Tap **Invite a friend** (Friends tab), or **Invite** on a trip group. A link goes out through
   WhatsApp, SMS or any other app: "Ana invited you to ski together on Pistio… https://pistio.app/i/…".
2. Whoever opens it is **your friend straight away**, with no request to accept, and joins the group. They
   see "You and Ana are now friends" and are asked once whether to share their location. A link opened
   before signing in is kept until sign-in.
3. **Trip groups** can be "just for today" and end at midnight. Links expire after 7 days, or with the group.

The Friends list shows each person's place, "updated 2 min ago", battery, "last seen", or "location paused". On a break
indoors the phone has no new fix but still checks in with its usual poll: "Last seen 1 min ago", with "1 h ago" under the slope.

## Your names for lifts and slopes

Every group has its own words. In Samnaun one person says "the chair with the yellow bubble" and another
says "N1". Pistio keeps **nicknames**, either just for you or shared with a trip group (yours win over
the group's):

- Voice requests understand them: "take me to N1", "N1", "take the chair with the yellow bubble".
- Guidance and regroup use them: "Take **N1, the Fortini chairlift**, on your left", "Ioana stopped on N1…".
- Teach a name by voice: "call this lift N1" (the one you're on), "N1 is the Fortini chair for the group",
  "numește telescaunul ăsta N1", "N1 înseamnă telescaunul Fortini pentru grup". You can also add,
  change or remove one on the slope's or lift's card ("Nickname it"), and only there.

Matching ignores case, Romanian diacritics, articles, and "N 1" vs "N1".

## Languages

Pistio is in **English, Romanian, Italian, Polish, French and German**, both what it says and what it shows: the
apps, the watches, the notifications and the permission prompts. The website is in English. It follows the phone's language, or the choice in Settings → Voice → Language.
Romanian talks like a friend: always "tu", short, and with the English words skiers use anyway (friends, live, offline):

> "În 200 de metri, ia telescaunul Fortini, pe stânga. Are 6 locuri și cupolă."
> "Sus, ține stânga spre pârtia roșie 53, Lupului."
> "Ultima locație de la Dan: acum 11 minute, pe pârtia roșie 53, Lupului."

The other languages talk the same way ("tu", "ty", "du"). Slope and lift names come with every gender and case, so
sentences go around them: a colon in Polish ("wsiądź: krzesełko Fortini"), no article in German ("Links halten auf rote
Piste 53"). Of two words that say the same, take the shorter one: German and French are long, and the screens are small.

Text-to-speech uses the phone's best voice for the language, and recognition listens in the chosen language. English and
Romanian requests are understood directly; the others are reworded in English first (`SpokenRequests.kt`). Siri's phrases
are English only.

Every text lives in **`shared/strings/<language>.json`**, used by both apps and the watches:

```json
"hAgo": "{m} h ago",
"runsCount": { "one": "1 coborâre", "few": "{n} coborâri", "other": "{n} de coborâri" }
```

The build (`generateTexts` in `shared/build.gradle.kts`) turns the files into typed names, so the code says
`texts.close`, `texts.runsCount(3)` or, where a language is passed in, `sp.texts.close`. A text missing in one
language stops the build.

- **New or changed text:** edit every language's file. Keep the names in `{braces}`; they can move. In Kotlin, pass two or more by
  name (`texts.liftWithName(name = …, lift = …)`), as their order follows the English text.
- **New language:** add its file, its name in `generateTexts` and `Lang`, its plural rule in `Plural.kt` and what skiers
  ask in `SpokenRequests.kt`, and the same in `WatchTexts.swift` and `server/texts.js`. iOS only
  reports a phone's language if the app declares it, so it also goes in `CFBundleLocalizations` in `project.yml`, with
  its permission prompts in `Resources/<lang>.lproj/InfoPlist.strings`.

The server's notifications work the same way, from `server/strings/<language>.json` (`server/texts.js`).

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

## Arriving at a ski area

- **Where you ski is automatic.** As soon as a location fix lands inside a known ski area (presets or
  ones already downloaded, plus 1.5 km), its map opens. Elsewhere Pistio asks OpenStreetMap once (at most
  every 3 km / 30 min) for a `landuse=winter_sports` area around you with at least 8 slopes or lifts within
  4 km (`ResortFinder`). Picking an area by hand pauses this for two hours. The manual list is only a fallback
  ("Not at the slopes yet? Have a look at one").
- **"Welcome to Madonna di Campiglio".** The first time you're at an area on a trip (a different area, or
  14 days since the last welcome), between 7:00 and 21:00, you get one notification. Before 15:00 it's a
  Start reminder with a welcome title. Later it just says the map, huts and crew are ready. The map is
  downloaded in the background right then. The Ski tab greets you by name until you press Start.

## Friends nearby and your crew

- **"George is nearby".** Spoken and as a notification when a friend comes within 250 m *after being at
  least 600 m away for 45 minutes*, at most once every 2 hours per friend. It only fires while you're out
  skiing (recording, or inside the ski area), so friends in the same car don't trigger it (`NearbyFriends`).
- **Crew.** You can have 100 Pistio friends and ski with 5. The most recent active trip group is "your crew".
  The map, nearby alerts and the Friends header show only them, and the full list is folded away. When
  friends who aren't in the crew show up at the same area, Friends offers "Ana and George are at Campiglio
  too: Start a crew" (a 7-day trip group).

## Report a problem

From a slope or lift, a hut, or More: the map is wrong, something dangerous (with a reminder to call 112
or the ski patrol first), hut or toilet info is wrong, a report or name from others is wrong, offensive or
spam, the app misbehaving, or other. Optional text, your position and the item are attached
(`ProblemReport`). For a slope or lift, "Closed for good" is one of the choices too, but goes its own way (see `CLOSED_FOR_GOOD`). Reports wait on the phone (`ProblemOutbox`) until the server has them (`POST /api/problems`), which emails the team. Flagging someone
else's contribution as wrong or offensive also disputes it, so it stops counting for you straight away.

## What's on the mountain isn't what's on the map

Swipe left on a slope or lift to say "Not here", or tap "Something missing?" (`MapFixes`). Both change only your own
map; the team gets a problem report and changes everyone's.

- **Not here** at the end of a lift or slope, or on a route's step (`NOT_HERE`): routes don't send you onto it within
  150 m of that spot any more, and a route that went over it is planned again. It stays on the map, as it may well
  start somewhere else. In the list of slopes and lifts it means nowhere: that is the `CLOSED_FOR_GOOD` vote.
- **Something missing?** (`MISSING_WAY`): what the sign says, and where it starts (the end of the lift you're on the card
  of, or your position). The next time you ski it while recording, the stretch of your track that is off everything the
  map knows becomes its line, joined to what's at its two ends, and routes use it. The line then goes to the team with
  the report; "Copy the line" on `/admin/problems` gives it as GeoJSON for OpenStreetMap.
- **A restaurant, bar or toilets** (`MapPlaces`, `POINT_OF_INTEREST`): "Add a restaurant or toilets here" in the Report
  sheet and at the end of the nearest food and toilets. It goes where they stand, so only while standing still at the ski
  area with a sharp fix (35 m), and not if the map has it there already. It is on their own map at once. Everyone gets it
  when a second skier adds the same one (within 40 m, same name or both without), or when one of us says yes on
  `/admin/found/`; who added it is forgotten then (`server/foundplaces.js`, put into the resort's map by `maps.js`).
- Undo takes it back, and the team hears so if the report had already left.

## Brand

`docs/brand/` holds the logo, banner and a 512 px icon (store listings). Colours: blue `#0045FB`,
teal `#00D8CC`, navy `#051840` — `Brand` in the Android UI, `Color.brand…` and the accent colour on iOS.
Active routes are drawn in teal so they don't read as a blue slope. The logo is
`docs/brand/logo-mark.svg` (white and `#62D3CB` on `#1C46F0`); `docs/brand/make_logo.py` makes every size of it: app icons
(iOS, Android adaptive + themed, both watches), the logo in the apps, the website's icons and the store pictures.

Look: night-sky hero headers (night `#020B22` → navy → deep blue, with a stylised ridge line), a
blue-to-teal "glow" for the Start button and friend alerts, Signal `#FF4D2E` for warnings and Finish,
Powder `#F3F6FB` backgrounds. Type: **Anton** (condensed poster type, used uppercase for titles and big
numbers) and **Manrope** (everything else). This follows the action-sports pattern of heavy condensed
display type over a clean sans. Both fonts are under the SIL Open Font License (`docs/fonts/`) and cover
Romanian diacritics. Android: `res/font`, `PistioType`, `HeroHeader`, `BigStat`. iOS: `Resources/Fonts`
(registered in `UIAppFonts`), `Font.display` / `Font.body`, `HeroHeader`, `BigStat`.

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
| One-tap slope and lift reports | Shared across a resort with confirmation, dispute, withdrawal and expiry |
| “What is this called?” prompts, corrections, verification queue | Local only |
| Google sign-in (only method) | ✅ both apps — needs your OAuth clients; ⚠️ backend token verification still to build |
| Voice guidance (Waze-style), voice requests, headset button, Siri | ✅ all six languages (Siri: English) |
| Invites (friends straight away), trip groups, nicknames for lifts/slopes | ✅ on the device; ⚠️ the inviter's side, signed links and group-nickname sync need the backend |
| Wear OS + Apple Watch companions | ✅ instruction, haptics, dictation, record/stop |
| Regroup: everyone coming, wrong turns, long stops, lost signal, time until together | ✅ logic + UI on phones and watches; ⚠️ demo friends until the live-location backend exists |
| Passive gap detection, queue inference, 3D, Garmin/Strava, standalone watch | ⏭ next iterations |

## Things to verify early

- **SKIZ format.** Checked against real Ski Tracks 3 exports (2024 and 2026, Madonna di Campiglio). `Nodes.csv` has
  no header and reads `timestamp, latitude, longitude, altitude, course, speed, hAcc, vAcc`. The reader still accepts
  header rows, millisecond timestamps and a GPX fallback. Against those days:
  - Vertical descent matches Ski Tracks within 1–2%.
  - Lift rides on the map (`DayOnMap`) come out at 18/20/17 against Ski Tracks' 17/20/18. Gondolas that run level
    mid-way (Fortini, Grostè, Pradalago) used to count as two or three rides.
  - Modelled lift ride times are mostly within 15%. Queues were 0–2 minutes, with one of 7½.
  - From a lift top to the next lift bottom, real descents took 1.3× the intermediate estimate (stops and waiting
    for each other included). A personal pace factor learned from the logbook is the next step.
  - `TrackReplayTest` replays your own days against a map. Tracks are personal, so they are never committed:
    `PISTIO_TRACKS=dir PISTIO_OSM_JSON=… PISTIO_RESORT_ID=… ./gradlew :shared:jvmTest --tests '*TrackReplayTest*' -i`
- **Map data licence.** OSM data is ODbL: keep the attribution (shown in both apps) and respect share-alike
  if the derived map database is redistributed. Use an own Overpass/tile service in production;
  the public instances have usage limits. The relief tiles come from OpenTopoMap (CC-BY-SA, credited on the map).
  Their servers are for light use only, so self-host or buy tiles before a public launch.
- **Toilet levels.** Seed the slope-level status of the main huts from a visit, since OSM rarely has it.
- **Pilot resort: Madonna di Campiglio** (Skiarea Campiglio Dolomiti di Brenta: Campiglio, Folgarida-Marilleva
  and Pinzolo). It is the first preset. Against real OSM data (December 2026) the importer builds a 2,966-node network
  with 60 lifts and 220 slopes, 74% of them named, and every lift bottom reaches every other for an advanced
  skier, Pinzolo included. Two fixes were needed to get there:
  - consecutive lift sections that meet at one station but share no OSM node are now chained
    (`OsmImporter.Options.liftTransferRadius`);
  - the three Pinzolo–Campiglio Express sections are marked two-way in the preset (`ResortInfo.twoWayLifts`).
    Section I is drawn top-to-bottom in OSM, and the link is ridden in both directions.

  About a quarter of slopes have no name or number, so guidance says "the blue slope" there. Group nicknames and
  the Contribute flow cover this. Check against the official piste map on the mountain.
- **Second resort: Poiana Brașov.** Against real OSM data the importer builds a 733-node network,
  64% of slopes/lifts named; 7 of 10 lift bottoms reach each other for an advanced skier. The remaining gaps
  (e.g. the Slalom platter 400 m from anything, Bradul ending 106 m short of the base) are real gaps in OSM data,
  which is what the Contribute flow is for.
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
   Invites: sign the link payload (or use a short code), tell the inviter "X joined" (`SocialGraph.inviteeJoined`),
   serve `assetlinks.json` / `apple-app-site-association` and a fallback page on the invite domain, and sync group nicknames.
   Relay battery level and "sharing paused" with each fix.
   Regroup needs fixes every ~10–15 s while a group is together. Also push "the group is waiting at X" to those still coming.
   A new meeting point chosen by one person should reach everyone.
2. Cloud assistant endpoint (later): Google-token auth, per-user metering and limits, spend cap and kill switch (docs/voice-costs.md).
3. Contribution sync + moderation API enforcing `ModerationPolicy` server-side (reuse `shared` on the JVM);
   resort override feeds.
4. Pistio-hosted resort data service (pre-built graphs per resort, provenance, rollback).

Trademark, store names and domain availability for “Pistio” are still to be verified; the ids
`app.pistio.ios` and `app.pistio.android` are placeholders.


## Community reports

Reports sync right after the friends poll, so they add no timer or radio wake-up of their own: waiting votes go at once, and while the app is on screen the resort's list is fetched at most once a minute. The authenticated endpoint `/api/community/reports` accepts GET with `area` and PUT with `area`, `wayId`, `kind`, `vote` and `observedAt` (epoch seconds). A vote is `confirm`, `dispute` or `withdraw`. The phone checks its own GPS before it accepts a report, confirmation or dispute (`LiveReports.onSite`: a fix under 30 minutes old, within 1.5 km of the resort's lifts and slopes). The server takes its word, so votes made offline or with location sharing off still count, for as long as the report type lasts. It returns counts and the viewer's vote. Pins use the way geometry. Unattached observations stay on the phone.

"Closed for good" (`CLOSED_FOR_GOOD`) goes the same way but isn't a live report: anyone can say it from anywhere (under "Report a problem" on the slope or lift card), it stands for a year, and it doesn't wait for the poll. Whoever says it loses the slope or lift from their own map and routes at once (it isn't in search or lists either; the card that's still open has Undo); everyone else once three people say so (three more than say it runs), or at once when the admin (`ADMIN_NOTIFY_TO`'s account, or one in `ADMIN_USER_IDS`) says so. A slope the map has in pieces counts whole. Each one is emailed to the admin and waits at `/admin/closed/`, where we decide; the same with a key: listed by `GET /api/closed-ways` (Bearer `RELEASE_KEY`) until someone decides: `PUT /api/closed-ways/osm-way-123` with `{"closed":true,"area":"ska-…","note":"source"}` takes it out of the published map for every app version, `{"closed":false,"area":"ska-…"}` puts it back and clears the reports (`server/closedways.js`).

**Heights and walking.** The server puts the terrain's height on every point of the slopes, lifts and paths in the published maps (`h`, `withHeights` in `server/maps.js`), so they are on the phone offline. Walking up is the last resort: every metre climbed on foot, after the first 3, weighs as much as 10 minutes of slopes and lifts (`Elevation.climbOnFoot`), also over a slope the skier would "rather not" take. Only a colour set to "Avoid" is kept off before that. A map without heights (an old saved copy, or one straight from OpenStreetMap) has them estimated (`Elevation.estimate`), and long walks count longer there because they may be a climb. Places OpenStreetMap lacks are in `server/extraplaces.js`.

**Slope colours.** Green, blue, red and black each are Fine, Rather not or Avoid (`RoutePreferences`; green starts at Rather not, at Fine for beginners). When there's no way without an avoided colour, the app asks first ("There's no route there that avoids green slopes. Go there anyway?", `RouteAdvice.askAnyway`), on screen and by voice.

**Short slopes by voice.** A slope left again within 300 m is said with what follows: "Keep left onto blue 65 for 200 metres, then turn right onto red 66."

Everything is open until skiers say otherwise. Three people saying "closed" (three more than say it's open) close a slope or lift for everyone, today or for good, however busy the resort is. **One ride opens a lift again**: when a phone sends the wait it measured (`POST /api/queues`), what was said about that lift before the skier boarded counts as taken back (`openRidden` in `server/community.js`). Only a ride that can't have been on another lift counts (`alone`: no other lift within 80 m along its line), and only from people who share their lift waits. Lifts on our own checked list aren't on the map, so a ride can't bring them back. A mapper's `piste:status=closed` on a lift is ignored (`OsmImporter`).

**Slopes the map doesn't have** are learned from finished ski days (Bogdan: "even a slope you did not know about"). The phone (`NewSlopes` in shared) picks the stretches (at least 250 m long) skied away from every known slope that start and end at a known slope or lift, and sends only those (`POST /api/found-runs`: line, drop, date). The switch is "Find new slopes from my ski days", on by default; the first time, a note says so before anything goes. The server (`server/foundslopes.js`) puts together lines that run within 35 m of each other: three people on at least two days make a likely slope, which waits at `/admin/found/`. There one of us names it and puts it on the published map, or says it's off-piste; either way the stretches are deleted. A slope we added leaves the map again once OpenStreetMap has it.

For the other reports, net confirmations must reach two plus one for every `COMMUNITY_SKIER_STEP` active skiers (default 50) within `COMMUNITY_ACTIVITY_SECONDS` (default 1800). Review accounts are separate. A confirmed closure affects route calculation only until the earliest supporting evidence needs refreshing. Each observation expires independently. Active guidance warns about closures, ice, accidents and hazards, and offers another way when a confirmed closure is still ahead, even if it takes longer (`RouteOffers`). A missing warning makes no statement about safety.

For daily review, filter diagnostic logs by category `community`. Follow `queued` through `synced`, `sync_failed` and `sync_recovered`. Compare `report_changed` with `routing_changed` for unexpected route exclusions. The clients summarize repeated failures and skip unchanged successful polls.
