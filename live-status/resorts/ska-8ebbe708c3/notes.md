# Ski Gastein - Schlossalm/Angertal/Stubnerkogel (ska-8ebbe708c3)

**State:** working since 2026-12-27, from the operator's own page. The slopes' statuses are good, the lifts' "open" isn't always (see below).
**Operator:** Gasteiner Bergbahnen AG, Bad Hofgastein. Its site is www.skigastein.com, and OpenStreetMap names it as the operator of the
lifts. Lift and slope numbers there are the ones on our map.
**Source:** https://www.skigastein.com/lifte-pisten-winter/, official: 17 lifts and 30 slopes of this area, in the plain HTML (1.2 MB).
- Second request: https://srm-reports.intermaps.com/gastein_winter?lang=de, the operator's "Ski Info Gastein" of the day, linked from its site.
  It has one line of text per area; we read only that.
- Words: a mark with the class `openlifts` ("geöffnet") is open, `closedlifts` ("geschlossen") closed. Anything else is unknown. No sign for wind or
  "opens later" was seen.
- Age: neither page says when it was changed, so `updatedAt` is left out.
- Terms: robots.txt closes some addresses with parameters, fonts and `*.js`; not these. srm-reports has no robots.txt (it leads to the provider's
  home page). https://www.skigastein.com/impressum/: "Die Informationen sind nur für die persönliche Verwendung bestimmt. Jede weitergehende Nutzung
  […] und jede Form von gewerblicher Nutzung […] ohne Zustimmung der jeweiligen Organisation ist untersagt." We have no agreement. **Non-commercial use only**
- Left out: ST2 to ST7, which are routes for walking up on touring skis.

**When "open" isn't believed.** On 2026-12-27 the operator wrote that all lifts in Sportgastein (next door, same page) were closed for the day, for avalanche danger
and weather. The page had all its slopes closed, but its three lifts open. After the day all slopes went to closed between 17:11 and 17:12, and the lifts stayed open.
So the lift marks seem not to follow the day, or not always. `read()` makes an "open" lift `unknown` when:
- the report's line for this area speaks of closed or stopped ("geschlossen", "gesperrt", "eingestellt", "außer Betrieb"), or
- not one slope of the area is open, or
- it's the Hohe Scharte Bahn and H1, H2 and H5, the slopes from its top, are all closed (so on 2026-12-27).

A single lift stopped by wind can still say open. Worth a look on a windy day.

**Compared on 2026-12-28 at 9:31, on a running day:** all 47 the same as the page, 16 of 17 lifts and 26 of 30 slopes open.

**Hours:** from the list's own column and https://www.skigastein.com/tickets-lifte/betriebszeiten-lifte/: 8:30 to 15:30 until 31 January, to 16:00 from 1 February.
`until` is 31 January on purpose: **the hours need an update then** (the season ends on 4 April 2027, Schlossalm partly on 11 April).

**Compared on 2026-12-27:** at 17:13, the connector with the page in a browser (its scripts blocked, as robots.txt closes them): all 30 slopes closed on both, 16 lifts open and
one closed on the page, shown as 16 unknown and one closed by the rule above. At 17:11, before the evening change, 21 of 30 slopes were open; the report said "Skischaukel mit
Talabfahrten geöffnet", which fits.

## The neighbours on the same page
The page has one block per area, each with a class: `resort-SAS` is ours. In the lift and the slope part alike:
- `resort-SG`: Sportgastein (ska-b6b13fdcf2), lifts 30 to 32, slopes S1 to S6 (S1b is there twice) and ski routes 1 to 3.
- `resort-GK`: Graukogel (ska-44685c4951), lifts 27 and 28, no slopes. Its touring routes ST2 and ST3 are in our block.
- `resort-DG`: Dorfgastein with Grossarl (ska-fc89413ef2), under two titles: Dorfgastein (lifts 36 to 44, slopes D1c to D13) and Großarl (lifts 51 to 62, slopes
  1 to 12). On 2026-12-27 everything in Dorfgastein was closed there, and most of Großarl open. Whether that's true wasn't looked into.

The report has a line for Sportgastein and one for Graukogel, as a touring mountain. We saw none for Dorfgastein.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-27 | skigastein.com, the list, with the report of the day | Works, see Source | in use |
| 2026-12-27 | www.gastein.com/lifte-pisten/, the tourist office | The same list, but with wrong numbers on some lifts (17 three times) | only if the first one goes away |
| 2026-12-27 | www.skiamade.com, the lift pass association, facilities pages | Plain HTML, one page per mountain. The same lifts open, also Sportgastein's, except Goldbergbahn I. No time | only if the first one goes away |
| 2026-12-27 | winter.intermaps.com, the map on the operator's page | robots.txt closes everything below its first level. Not opened | if robots.txt changes |
| 2026-12-27 | www.bergfex.at | robots.txt names ClaudeBot. Not opened | if robots.txt changes |

## Matched by hand
All 47 of theirs are matched. For slopes, number and name are the same unless it says otherwise here. Many of ours also have short pieces or areas with only
the number: those are matched when they also touch the rest of that slope on OpenStreetMap (H1, H2, H2a, H3a, H4, H5, H5a, H9, H31, H32, B11, B13, B14, B19, B20, B24).

| Theirs | Ours | How we know |
| --- | --- | --- |
| 6 Sendleiten, 19 Jungeralm | 6 Sendleitenbahn, 19 Jungeralmbahn | Number, name, both chairlifts for four |
| 24 Buchebenlift | Bucheben | Name, chairlift for two, and the same climb (149 m) |
| 14 Übungslift Judau | Übungslift Judau | Name, and a short drag lift at Angertal |
| H7 Hochalm | H7 Schlosshochalm | Number, colour, and it lies at the Schlosshochalm lift |
| H9 Familienabfahrt | H9 Familien | Number, name, colour |
| H3 Hamburger | also an intermediate area | Number and name, and it joins H3 |
| H4 Sendleiten | also an area without a number | Name, colour, and it joins H4 |
| B15 Glackfeld | also an intermediate piece | Number and name, and both ends are on B15 |
| B20 Bürgerwald (black) | the advanced pieces, and a nameless one, osm-way-1057994346 | Colour, and the nameless one runs from the end of B20 to B20's run-out |
| 4 Skiroute Katstall | Skiroute Katstall | Name, and a ski route on both sides |

## Not matched
Nothing of theirs. Ours that stay without a status:
- B20's easy run-out at Angertal, some 280 m: H31 and B21 end there too, so a closed B20 mustn't close it.
- The three pieces called B17;B22: they belong to both slopes.
- H6 Kitzstein, the Übungslift Rossalm, ESL Bellevuealm, the carpets near the Schlossalmbahn, the practice slope at Angertal and our nameless pieces: not on the list.
- Graukogel I, B4, B5 and R5: they're on the Graukogel.
