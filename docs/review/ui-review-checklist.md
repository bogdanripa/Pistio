# UI/UX review checklist

Run through this for every build that touches a screen, on both platforms, before it ships.

## Long names + largest text, both platforms

Cut-off names are the bug skiers notice first ("Top of Red 66 Rastk…"). Check with:

- **Names**: resort "Mayrhofen Hippach" / "Campiglio Dolomiti di Brenta", slope "Red 66 Rastkogel Panoramaabfahrt",
  a long lift name ("Penkenbahn Gondola 8er Kabinenbahn"), people "Alexandru-Constantin Popescu-Ionescu",
  group "Mayrhofen Hippach Freeride Crew 2026".
- **Text size**: iOS Dynamic Type Accessibility XL and XXXL; Android font scale 1.3 and 2.0.
- **Language**: one, picked at random (Bogdan, 25 Dec 2026). The tests pick it themselves and name it in their pictures and failures.
  To repeat a finding: `TEST_RUNNER_TOUR_LANG=ro` (iPhone), `GRADLE_EXTRA=-Pandroid.testInstrumentationRunnerArguments.tourLang=ro` (Android).
- **Screens**: ski map top bar, conditions line and chips; Start card (welcome / today at, friends skiing);
  exploring card; away card; recording drawer (status line, last queue, today's rides); slope / lift sheet
  (title, TAKE ME TO buttons, leads to / reached from, huts); hut / POI sheet; Explore list and resort page
  (forecast rows, webcams); Friends, group card, friend sheet (name, stats, quick replies); Groups; Logbook
  list, day, timeline, highlights; notification and banner texts; live report sheet; Settings.

What to look for:

- No name ends in "…" or is clipped at an edge. A name may wrap to 2 lines or shrink a little (iOS
  `.fitLines(2, scale: 0.8)`, Android `maxLines = 2` + `TextOverflow.Ellipsis` only as a last resort).
- No text repeats what the header already says (the TAKE ME TO buttons say "Top" / "Bottom", not the slope's name again).
- Rows grow with their text; buttons side by side still read whole, or stack.
- Fixed-width columns (forecast day labels, stat tiles) shrink their text rather than cut it.

Automated (run both before a release):

- iOS: `PistioUITests/LongNamesUITests` — launches with `-truncationProbe YES -longNames YES` at Accessibility XL / XXXL; any text drawn with `.fitLines(…)` that was cut carries the accessibility value "TRUNCATED" and
  fails the test (FitText.swift). New name texts must use `.fitLines(…)`, not `.lineLimit(1)`.
- Android: `androidApp/uitest/run_android_tests.sh LongNamesTest` — font scale 2.0; fails on any Text
  whose layout was ellipsized or overflowed (`GetTextLayoutResult`), so it covers every Text on screen.
