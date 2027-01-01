# Pistio design system

Living version (with comments): https://claude.ai/artifact/9ysx4jCi6X3q1TxRVSW5Ay. This file is the copy every build follows. Update both together.

## How Pistio feels

Pistio should feel like a snowboard brand that happens to be a map: loud type, cold night-blue, a hit of neon, and every tap answered instantly. If a screen could pass for a settings page or a bank app, it is wrong.

Six principles, in priority order when they clash:

1. **Stoked, not stock.** Every screen gets one hero moment: a big Anton number, a colored tile, a gradient, a piste badge. No screen is only system rows of blue text.
2. **Glove-first, glance-first.** Used on a chairlift with gloves, in sun glare, in 3 seconds. Targets are big, the one thing to do is obvious, text is short and high contrast.
3. **Instant.** Every tap answers within 100 ms with motion or haptics, even when the real work (route, upload) takes longer. Nothing waits silently.
4. **The mountain is the hero.** The map and the user's own day (runs, speed, friends) carry the color. Chrome around them stays quiet and compact; no new tabs or map buttons.
5. **Same soul on both phones.** iOS and Android share layout, color, type and copy. Only system controls (sheets, back, share) follow each platform.
6. **Likely actions loud, rare ones tucked away.** On every screen, ask what people will most probably do there. Those actions are big buttons, easy to spot without reading. Actions people rarely take stay possible and easy to find, but tucked away: in a menu, under "Report a problem" or "Fix the map", or at the bottom of the screen, never a big card in the middle (Bogdan, 23 Dec 2026). Example: "Closed for good?" on a lift is rare, so it lives under Report a problem, not as a card on every lift.

Reference mood: Burton and Red Bull snow graphics, Strava's bold stats, Apple Fitness rings, Duolingo's celebratory micro-moments. Not: Apple Settings, Google Forms, enterprise dashboards.

## What we never ship

Two screens from build 35 (21 Dec 2026) show the failures this system exists to stop.

**Slope sheet, "Take me to" buttons.** Labels read "Top of Red 66 Rastk..." and "Bottom of Red 66 R...": the piste name is repeated from the header and then cut off. Fix: the buttons say only **Top** and **Bottom**, with an icon (summit / base) and the ETA ("12 min") as the second line.

**Slope sheet, Report list.** Eight rows of blue system text (Crowded, Long queue, Accident, Icy, Closed, Fog, Great snow, Hazard) in a Settings-style grouped list. No icons, no color, nothing that invites a tap. Fix: a grid of chunky report tiles, each with a bold icon and its own color, one tap to send, with a burst animation and haptic on send.

Never:

- Truncated text with "..." on any button, chip or title. Shorten the copy, wrap to two lines, or shrink one step.
- Repeating the screen's subject inside its own controls.
- Plain grouped lists of blue text for actions a skier takes on the mountain. Lists are only for settings and long data.
- Stock system blue as the only accent.
- Screens with no hero element: just rows, just a form.
- Silent taps: a button that does work with no press state, motion or haptic.
- Targets under 48 pt for anything used on the slope.
- Secondary links stacked as a second list next to the main actions.

## Foundations

Tokens live in `Pistio/Views/Shared.swift` and `androidApp/src/main/res/values/colors.xml` (+ the Compose `Brand` object). They are the only palette.

### Color

| Token | Hex | Use |
| --- | --- | --- |
| Night | #020B22 | Hero backgrounds, Start panel, dark mode base |
| Navy | #051840 | Ink on light, cards in dark mode |
| Blue | #0045FB | Primary action, links, selection |
| Teal | #00D8CC | Live, "now", friends online, glow gradient end |
| Signal | #FF4D2E | Finish, warnings, hazards |
| Ice | #D9F9F6 | Soft fills behind teal content |
| Powder | #F3F6FB | Light-mode screen background |

- **Glow gradient** (Blue → #0091FF → Teal): main CTA of a screen, progress, celebrations. At most one glow element visible at a time.
- **Hero gradient** (Night → Navy → #0A2F9E): headers, stats panels, full-screen moments.
- **Meaning colors** are fixed: pistes use the map's green/blue/red/black. Reports: Icy = ice blue, Fog = slate, Great snow = teal, Crowded / Long queue = amber, Closed / Accident / Hazard = Signal.
- Never stock system blue or red. iOS accentColor and Android primary are brand Blue.

### Type

- **Anton**, uppercase: screen titles, hero numbers (speed, km, vertical), celebration headlines. Line height 1.1.
- **Manrope**: 17 pt Medium body, 15 pt SemiBold labels, 13 pt Bold uppercase +8% tracking for eyebrows.
- A stat is at least 2x the size of its label.
- Dynamic Type / font scale wrap layouts, never clip.

### Shape and depth

- Radius: 24 sheets, 20 cards, 16 tiles and buttons, pill chips.
- Light: shadow y 6, blur 20, Navy 10%. Dark: 1 px white-8% hairline.
- 8 pt grid, 20 pt screen padding, 12 pt between tiles.

### Logo

- The mark (Bogdan, 30 Dec 2026): a white mountain with two runs down it, one white, one teal, on its own blue tile. File: `docs/brand/logo-mark.svg`. Its colours (#1C46F0, #62D3CB) belong to the logo only; buttons and links keep Blue and Teal.
- Always on the blue tile, on light and on dark. Next to it "pistio" is navy on light, white on dark. Never one flat colour, except where the phone asks for it (Android's themed icon and status bar, the iPhone's tinted icon).
- Never edit a picture of it by hand: change the SVG, then run `docs/brand/make_logo.py` and `docs/brand/make_splash.py`.

### Icons and imagery

- SF Symbols (iOS) / Material Symbols Rounded (Android), filled, 24–32 pt in tiles; matching glyphs on both.
- Piste badge (colored rounded square, number in Anton) wherever a slope is named.
- Photography/illustration only in onboarding, empty states, share cards.

### Dark and light

Both first class. Dark is Night/Navy with teal glows, not grey.

- The app follows the phone's setting, like WhatsApp. No switch in the app (Bogdan, 26 Dec 2026).
- The map stays light in dark mode, everything drawn on it too (pins, names, friend bubbles): black slopes must stay easy to see. What floats over it (search, chips, cards) is solid Navy with a thin white edge, not see-through.
- Dark: pages Night, cards and tiles #0B1F4D, words white, small words #B4C0D8, blue words, icons and edges #7EA2FF. Blue behind white words, teal and Signal stay as they are. A slope's badge gets a thin white edge, or a black one would vanish.
- In code, a colour that changes comes from `Look` (Android, Common.kt), or `CardColor` and `Color.brandInk`, `.brandLink`, `.brandPage`, `.brandCard`, `.brandPaper`, `.brandTile`, `.brandSoft`, `.brandPick` (iPhone, Shared.swift). `Brand.Navy`, `brandNavy`, `Color.White` and `.white` never change: only on the map, on night-sky headers and on teal. An iPhone List or Form has its rows in `BrandRows` and ends in `.brandList()`.

## Motion and haptics

| Moment | Motion | Haptic |
| --- | --- | --- |
| Tap on tile/button | Scale 0.96 on press, spring back (0.3 s, damping 0.7) | Light impact |
| Report sent | Tile pops 1.08x, icon bursts into 6–8 particles in its color, label flips to "Sent" ✓ | Success |
| Route found | Line draws from you to target in 0.6 s, ETA counts up | Soft impact |
| Day started / finished | Full-screen hero, Anton headline slides in, stats count up | Heavy, then success |
| Personal best | Badge drops in with bounce + glow ring | Success |
| Friend nearby / arrived | Avatar pulses teal ring twice | Light impact |
| Sheet open | System spring; content fades up 8 pt, 30 ms stagger | – |
| Error | 3 horizontal shakes (6 pt), Signal color | Error |

- Feedback within 100 ms of touch. Longer work shows a skeleton or in-place progress, not a blocking spinner.
- UI 150–400 ms; celebrations ≤ 1.2 s and skippable.
- Reduce Motion / Remove animations: fade instead, keep haptics.
- Battery wins: no idle loops, nothing animates in the background.

## Components

- **Action tile**: default for on-mountain action sets (reports, quick replies, Take me to). 2 or 4 per row, ≥ 72 pt tall, 16 radius, filled icon 28 pt, 1–2 word Manrope Bold label. Background = meaning color at 14% (light) / 24% (dark). Sent/selected: full color, white icon, check badge.
- **Primary button**: full width, 56 pt, glow gradient or Blue, Manrope ExtraBold 17. One per screen.
- **Destination button**: "Top" / "Bottom" side by side: icon, one word, ETA second line. First filled Blue, second Ice-tinted. Never repeats the slope name.
- **Hero header**: piste badge or lift icon (56 pt), name in Manrope ExtraBold 22 wrapping to 2 lines, meta line ("Red · 2.5 km · 12 min down"), optional live strip ("3 friends here", "Queue 4 min").
- **Stat block**: big Anton number, small uppercase label, smaller inline unit. Rows of 2–3 in a hero gradient card.
- **Chip**: pill, 36 pt, icon + word.
- **Live strip**: horizontal scroll of recent nearby reports (icon, word, age: "Icy · 4 min").
- **Friend card** (approved Dec 22, mockup https://claude.ai/artifact/BAHaUfZKMWb9sCmPuFxPTC): the sheet a tap on a person opens. Night header (Navy in dark mode), bottom radius 28, teal and blue diagonal stripes; 76 pt photo with a 4 pt teal ring while live; teal kicker ("Live · 1 min ago"), name in Anton 32; distance, slope or lift (Anton, shrinks before it wraps) and an iPhone-style battery with the number inside; "Heading to …" on dark glass only while they're going somewhere; for someone who isn't a friend yet, a teal "Add friend" as the last row, then "Request sent". Then the conversation (mine teal, theirs white; the time shows only while a message is slid sideways; a failed or waiting one says so under it), a 2 pt separator, up to four one-tap tiles (32 pt icon square, ≥ 64 pt, replies in teal), "Write your own", GET TOGETHER, and a quiet "Report or block" (both stores require it). No helper text. Words in `FriendCard` (shared).
- **Group chat** (approved Dec 22, mockup https://claude.ai/artifact/3sQnF7aURxSR43LoYhuYLU): a tap on a group in Friends. Night header (Navy in dark mode), bottom radius 28: back with my other unread messages on it, the group's name, a teal "4 of 5 here now", the people button (members page), then everyone's photo, first name and place, teal ring while live; in friends mode "Show group on map", and people who aren't my friends show no place. Bubbles, tiles and "Write your own" are the friend card's. Someone's name stands once above their messages in a row and their photo once beside the last; "3 new" on a red line above the first unseen one. No tab bar, no helper text. With little room (small phone, big text, keyboard) the people scroll with the messages and the tiles become one sideways row. Words in `GroupChat` (shared). At large text: the two likeliest answers whole, the rest behind "More replies", one tile per row.
- **Shake together** (approved Dec 28): the picture on top (two gloved hands shaking their phones, each at their own speed, always well apart, then each phone shows the other person), bottom radius 28, on a Night page; the white X stays on it in every state, and the words scroll below. It shows the friend for real only once they are friends; while looking they just shake. It rests after ten rounds, and stands still with Reduce Motion. Drawn once for both phones in `ShakeArt` (shared), no video or GIF.
- **Red number**: unseen messages, white on #D3260C (Signal, darkened so the white reads), up to "99+"; app icon, Friends tab, group and friend rows. Opening that chat clears it.
- **Sheet**: 24 radius, grabber, hero header first, max three sections (what is here, what you can do, details). Secondary links (nickname, fix the map, report a bug) as a compact row of small text buttons at the end.
- **Slope card** (approved Dec 22, mockup https://claude.ai/artifact/5KUjAJcAajHFetBtkqAGF1): the sheet a tap on a slope or lift opens. Night-navy header with bottom radius 28, a slope-coloured diagonal stripe plus a thin white one, 72 pt badge with a white border, teal kicker ("RED SLOPE · 2.5 KM"), name in Anton 30 uppercase (wraps, never cut), and a live line on dark glass (#1A2338 at 82%) so text never sits on the white stripe. Then TAKE ME TO (two 104 pt tiles, Anton 28), HOW IS IT RIGHT NOW? (eight one-line report tiles: 36 pt colour icon square + Anton 18 label, ≥ 60 pt tall; sent = filled colour, dark border, ✓), what's at the bottom (or the top, on a lift) as rows, huts, and the quiet footer row. Section titles Anton 20. Words in `SlopeCard` (shared). At large text: badge, then the name across the full width, then the facts. A sent report says where it went ("Sent to skiers here", or saved and sent later when offline) and can be undone; on a lift the lift's reports come first. "Closed for good" is a choice under "Report a problem", not a question on every card (Bogdan, Dec 23: "too in your face"); the card shows it only once someone has said so.
- **Not here, something missing** (Bogdan, Dec 24: "swipe on a slope or a chair and say 'not here'"; adding is "not an 'in your face' option, but something possible and findable"): slopes and lifts at the end of a card, in the slopes and lifts list and in a route's steps swipe left to a red "Not here". One quiet line under the rows says so; TalkBack and VoiceOver have it as an action. The row turns grey and keeps Undo where it was. On a card or a route it means "not at this spot" (off my routes there, still on the map); in the list "nowhere" (off my map, same as closed for good). "Something missing?" is a text link under the rows on the card, "Add a missing slope or lift" at the end of the list: slope or lift, colour or kind, the sign (optional). It draws itself the next time they ski it. At the largest text Undo goes under the words. Rules in `MapFixes` (shared).
- **Add a restaurant or toilets** (Bogdan, Dec 24: "I should also be able to add a restaurant / toilet when stationary ... like waze"): the same quiet text link, at the end of the Report sheet and of the nearest food and toilets (what they looked for is picked already). "What's here?" has three big picks and one button; the name and the toilets are extras and stay below. One line says where it goes: "Right where you stand", or why it can't (moving, looking for you, not at a ski area). A place the map has says so and the button is off. Once added, the row says so with Undo, also on the place's own card. No map button, no prompt. Rules in `MapPlaces` (shared).
- **Skis or snowboard** (Bogdan, Jan 1): two big tiles with an icon, above the levels in the first questions; side by side, one under the other at large text. Later it's in Settings, towards the end (just above Account), because nobody changes it often, and nowhere else: "just a question for getting started". On skis greens are fine, on a snowboard rather not (fine for beginners); greens someone set themselves stay. Rules in `Sport` and `RoutePreferences` (shared).
- **Dotted lines** mean one thing: a slope or lift that's closed today (the resort or three skiers say so, until someone rides that lift again; for a slope, also by the map's own data). A piece of slope the resort's list doesn't have follows what it joins: whole when it connects something open at both ends, or ends in a town, dotted otherwise (`LoosePieces`, Bogdan, Dec 27). Small round dots in its own colour, see-through, half as wide as an open slope and under everything that's open; the number sits in a white disc with a coloured ring, a closed lift's name is grey. What's open is what you see first, also with one slope open out of 21 (Bogdan, Dec 26). Everything else is a whole line: lift rides on your track, a route's lifts and walks, a friend's way. What's closed for good isn't on the map at all, a lift that only stopped for the evening stays whole, and a past day's map shows no closings.
- **Town names on the map**: only in a ski area that goes across several towns (two of them at least 3 km apart), so you know which valley you're looking at. Semibold 13 pt navy with a white edge, normal case: quieter than a ski area's name. Villages called like a ski area (Méribel) come first, then other towns and villages, then hamlets, each by how many lifts they have; fewer when zoomed out, none once a valley fills the screen, never over each other or over a ski area's name. Not on a past day's map. Rules in `Towns` and `PisteMapStyle` (shared).
- **Route preview** (issue 227): "Take me there" and the Top / Bottom tiles on a resort they aren't at. The map stays, with one night panel at the bottom for all three steps (question, start, route); search bar, chips, cards and microphone step aside. While choosing, the pin stays still and the map moves under it, with the hint in a navy bubble on top, round 48 pt zoom buttons at the right, and at the left a button that opens arrows around itself for who can't drag. One filled Teal button a step (56 pt), then the rare ones as outlines or plain text. The route says PREVIEW in teal, its time first, and never starts guidance; every step and the list of steps close with an X in the top corner (no Cancel, Back or Done), and another start is offered only when this one leads nowhere. Scrolling the steps never makes their sheet taller, so the map stays above them; only its handle does. Its words scroll at big text (the last line fades), its switch and buttons don't.
- **First questions** (after sign-in, both phones in the same order): level, name, country, then "Slopes on my routes" closed under one row, then Skip. **Done stays at the bottom of the screen at any scroll and text size.** It used to end a long page: on 27 Dec 2026 a new skier tapped the levels 11 times and never pressed it. It isn't greyed out for a name that can't be used, it shows the field instead. The same goes for any page someone must finish to go on.
- **Map overlays**: friend bubbles with colored ring, piste badges, lift icons. No new floating map buttons (only a route preview's, while its pin is up).
- **Empty state**: illustration or big icon, Anton one-liner, one action.
- **Finished day**: "Finish ski day" opens the day in the Logbook: place and date, the map, the best run on a night card, then the numbers. Only finishing by hand opens it; "who did you ski with?" waits until it's closed.
- **Share your day** (Bogdan, 29 Dec 2026: "make it worth sharing"): one blue button under the day's map, on every day in the logbook. It opens the picture first: Share is the big button, and a round arrow on the picture's corner draws another one (never part of what's sent). The picture is 1080 x 1350, always night, with date and place (the ski area the runs are in, worked out from the track, never an imported file's name; in none, the date alone), one huge number, up to three more, one line to smile about, the Pistio logo and pistioapp.com.
  - **Five drawings**, at random, each one shown before any comes back: cartoon mountains with lifts and a skier; the resort's real map with what they skied; the mountain in 3D; the descent in Eiffel Towers; the piste signs of the slopes they skied. A stranger must see "a day of skiing" at a glance (Bogdan on a bare 3D track: "whats that map about?"). A drawing the day has too little for is left out.
  - **Numbers** are drawn by weight: the more a number stands out against a usual day and the skier's own other days, the more often it comes up. Never a zero.
  - **The line** compares the descent or the distance to something everyone knows (Eiffel Towers, Big Ben, Everest, Mont Blanc, Burj Khalifa, a marathon, Golden Gate, football pitches), only when it's true.
  - Never on it: top speed (nobody should ski faster for a post), the skier's name, the time of day, or where they went outside runs and lifts. The two drawings made with map data say "© OpenStreetMap contributors". A day without runs has no button. All in `DayPicture` (shared).
- **Permissions**: never at launch. Location is asked when the skier taps START or "Turn on location"; notifications when they turn on an alert or have friends to hear from. The words before the prompt say what it's for.
- **Guided**: the map keeps the skier's dot in the middle of what's left of it between the search bar and the cards, until a finger moves the map. The location button, or closing the list of steps, brings it back.
- **Location is off** (Bogdan, 28 Dec 2026): there is no START without it, so the Ski screen's card has "Turn on location" as its one big blue button (64 pt, Anton 20), with "to start your ski day" under it, and Explore as an outline below. Once refused, the title says location is off and the second line that the button leads to the settings. With location on, Explore is the big one again. Words in `LocationWords` (shared).
- **The number on the app icon** is what waits in Pistio: unread messages and friend requests, nothing else. On Android every other notification goes through a channel from `Channels.offIcon`.
- **Room for the map** (Bogdan, 28 Dec 2026, after a skier's "too much info, little room left for the map"): while skiing the map has about half the screen, also on a small phone and with large text. On top, one line with three places to tap (search, "☁ −7°", where I am), then one row of chips, Report first. At the bottom the live drawer opens at a peek: what I'm doing in one line, then the clock, runs, top speed and km in one row. Counts, "Available offline", the weather's height, webcams, the last run and "resumes when you move" are one tap or pull away. Before adding anything over the map, find it a place behind one of these.
- **A resort's map on its way** (Bogdan, 28 Dec 2026: the loading screen "did not look too nice"): the resort's own dark card, already in its place, with its name in big letters and a bar that moves; the top bar has the new name too. Never the old resort's name or START over another valley, never a map's bare grid. After 20 s: the first time can take a minute, and Try again.
- **Tab bar** (Bogdan, 30 Dec 2026: "on the iPhone SE just show the icons as today, but in a pro show it as it was"): the phone's own bar, icons with words: iOS's glass bar, Material's `NavigationBar`. Only on screens under 700 pt/dp high, where the map needs every point, icons without words: `TabStrip` on the iPhone (48 pt; iOS's own stays 83 with or without words), 56 dp on Android. There each icon keeps its name for VoiceOver and TalkBack, its red number or dot, and at least 48 pt to tap, and lights up under the finger, before its page is drawn. A page with the whole screen says so (`wholeScreen(in:)`) and hides the iPhone's own bar (`ownHeader`).
- **Friends in one place** share a marker: the one seen last in front, up to two faces beside, "Marc +2 · 20 min ago". They come apart as you zoom in; a tap lists them. Rules in `FriendsTogether` (shared).
- **Map credits** (OpenStreetMap, OpenTopoMap) are in More, with their licences, and on the website; never on the map (Bogdan's decision, 28 Dec 2026).
- **Map status**: loading, and offline when there's no signal or the area isn't saved yet, show inside the search pill, not as a badge over the map. All well says nothing there; the list search opens does.
- **Lists**: Settings, logbook history, long search results only. Rows ≥ 56 pt, leading icon or badge on every row.

## Voice and copy

Like a friend on the lift: short, warm, a bit cheeky, never corporate.

| Instead of | Write |
| --- | --- |
| Top of Red 66 Rastkogel Panoramaabfahrt, from the lifts | Top · 12 min |
| Report | What's it like? |
| Great snow | Powder! |
| Long queue | Big queue |
| Something wrong? Correct it | Fix the map |
| Your ski day has been saved | Day saved. 42 km, legend. |
| No friends found | No crew yet. Shake phones to add one. |
| An error occurred | Couldn't reach the mountain. We'll retry. |

- Buttons 1–2 words; titles 1–4 words. Numbers over words.
- Celebrate, never scold. Safety copy (Accident, Closed) stays plain, no jokes.
- Every text ships in all six languages (English, Romanian, Italian, Polish, French, German). They talk like a friend: always "tu", "ty" or "du", short. Romanian is always "tu", short and spoken, and keeps the English words skiers use (friends, live, crew, ski day, offline). German and French run longest: when a text doesn't fit, look for a shorter word first and change the layout second (Bogdan, 25 Dec 2026).
- Every string fits the smallest phone at the largest default text size, and no word splits in two.

## Layout, platforms and accessibility

- Main action in the bottom half (one-thumb zone).
- Targets ≥ 48 pt; on-slope actions ≥ 64 pt. Off the slope a button beside another is 48 pt, not more (Bogdan, Dec 23: Friends header at 64 pt was "too big").
- Contrast ≥ 4.5:1; key numbers and map labels ≥ 7:1.
- Design and screenshot at iPhone SE / 360 dp width first.
- iOS and Android share tokens; a look change ships on both in the same build. Native only for sheets, back, share, permission prompts.
- Every icon-only control has an accessibility label; color is never the only signal.
- Offline and battery product rules apply: a screen looks complete with no network (cached data + its age).

## UI/UX review checklist

Every build that touches UI passes this before shipping. Open each changed screen on the smallest phone, light and dark, iOS and Android. A failure blocks the release: fix it, or take that change out of the build. Web pages count too: see "Web pages" below.

### Screen tour: only the screens a build changes

The tour takes pictures of the screens a change touches, not the whole app (Bogdan, 23 Dec 2026). Each stop is one screen or sheet, on a small and a regular iPhone and Android phone, in ONE language picked at random (Bogdan, 25 Dec 2026: "when you do a UI/UX test, choose a random language and do the test. dont let a new language add to the overall test time"). `tools/screens/langs.sh` draws it from `shared/strings/*.json`, so a new language joins the draw without making the tour longer; `LANGS=all` (or `lang: all` on GitHub) walks every language, only when asked for. Light or dark is drawn the same way (`tools/screens/look.sh`; `LOOK=dark`, or `look: dark` on GitHub, to choose). On iPhone it is one walk per phone. Run the stops `tools/screens/touched.py` picks and nothing else. No build is uploaded until those stops pass and someone has looked at their pages.

- Nothing starts it by itself: no pull request, no new version number (Bogdan, 25 Dec 2026: "They should not start automatically. You need to have a step that decides what ui tests need to run, based on the changes").
- First decide: `tools/screens/touched.py` compares the screens' code before and after, leaves out what a picture can't show (what a tap does, waiting for the server, logs), and names the stops for each platform, often none. It prints the lines it goes by: read them, and leave out a stop when they can't change its picture. Add one when code behind the screens changes what a screen shows.
- When: before a build goes out, for everything since the last build. On a pull request only when its new look needs checking before it merges.
- `tools/screens/stops.json` says which stop shows which screen. A new screen file goes in there (`checks` fails without it), also when no stop shows it (`""`).
- On GitHub: the `screens` workflow, by hand. Without `only`, its first job decides the same way, and starts no phone when nothing is needed: `gh api -X POST repos/bogdanripa/pistio/actions/workflows/screens.yml/dispatches -f ref=<branch> -f 'inputs[phones]=all'`. On main it counts from the last build.
- Stops you name, on any branch: `gh api -X POST repos/bogdanripa/pistio/actions/workflows/screens.yml/dispatches -f ref=<branch> -f 'inputs[phones]=all' -f 'inputs[only]=05 09b'`. Phones: all, iphone, iphone-se, iphone-17, android. After a fix, run only the stops it changes, on the phone where it showed.
- On the Mac: `ONLY="05 09b" tools/screens/ios.sh` and, with an emulator running, `ONLY="05 09b" tools/screens/android.sh`.
- The whole tour (`only: all`) only when asked for, or when something shared by every screen changes (fonts, colours, the tab bar, the language switch). On GitHub two machines then share each iPhone's walk (artifacts end in `-part1` and `-part2`: look at both).
- The tour fails by itself on cut-off text, on buttons side by side with different heights, and on a screen it can't reach. The rest takes eyes: uneven lines and edges, wrapped labels with room to spare, things on top of each other, the wrong language, empty areas, and what is missing: compare each page with the same page on the other platform and in the build before.
- On iPhone, a question (a dialog) keeps the language it was asked in: photograph it with `question(…)`, everything else with `shot(…)`. Stops started with the same switches share one start of the app.
- Pictures of something that happens during a ski day show a day that's running, not START (Bogdan, 1 Jan 2027: "when taking screenshots during a ski day, assume the user started the day").
- A new screen, sheet or empty state joins the tour in the pull request that adds it (`ScreenTourUITests.swift`, `ScreenTourTest.kt`).

### Before a release: every touched screen, one by one

Nothing is released (TestFlight, the App Store, Google Play or the APK on the website) before a UI review of each screen it touches. No exceptions for small or urgent builds.

1. List them: `tools/screens/touched.py <the last build's commit>` (screens, texts and code changed since). Code behind a screen counts when it changes what the screen shows.
2. Look at each one in the build's own pictures, not an earlier run's: both platforms, small and regular phone, in the language the tour drew (check which: it's in the artifact's name), and at the largest text size, next to the same screen in the build before. Go through the list below for it. A passing tour is not a review.
3. A touched screen, or a state of it, that the tour doesn't show: add it to the tour, or open it by hand and take the picture.
4. Write the result in the build's pull request: every touched screen, what was looked at, and what was found. A build without that list isn't released.

### Web pages: before anyone gets the link

Every page we serve (site, forms, event pages, `/admin`) is reviewed like a screen, before Bogdan or anybody else gets its link. Take pictures with Playwright at 1280 and 375 px wide, in one language picked at random if it has several; forms empty, filled in, with every error showing, and after sending. Then use it like a person: tab through, type half a word, pick a file.

- [ ] Everything on a row lines up: fields, checkboxes and buttons share one middle line, labels one baseline, and the edges match.
- [ ] No bare browser controls: dropdowns, checkboxes, file pickers and dates look like Pistio. The dropdown's arrow has as much room on its side as the text.
- [ ] A field with known answers suggests them while typing (resorts, towns, countries).
- [ ] A field with a format shows it (`https://`), and takes what people type without it.
- [ ] Limits are written next to the field before anyone hits them: photo size and shape, length, what's required.
- [ ] An error sits at its field, says what to do, and keeps everything already typed, also when offline.

### For each screen

- [ ] The tour's stops for the touched screens pass and someone has looked at their pages.
- [ ] Every touched screen is on the build's list, with its result.
- [ ] No text truncated with "..." at default and largest text size.
- [ ] No control repeats the name shown in the header.
- [ ] List what people can do on the screen and how likely each is. The most likely actions are big and easy to spot; rare ones are possible and easy to find, but tucked away (a menu, Report a problem, Fix the map, the bottom). No rare action as a big card or button in everyone's way.
- [ ] The screen has a hero element, not only rows.
- [ ] On-mountain actions are tiles/buttons with icons and meaning colors, not a plain list.
- [ ] Only brand tokens; no stock system blue or red.
- [ ] Every tap has press state + haptic; sends/saves have a success animation.
- [ ] Targets ≥ 48 pt, on-slope ≥ 64 pt, main action in the bottom half.
- [ ] Copy follows Voice.
- [ ] Contrast passes in both themes.
- [ ] iOS and Android match.
- [ ] Looks complete offline.
- [ ] Before/after screenshots posted with the build.
