# Kaprun: Kitzsteinhorn, Maiskogel, Lechnerberg (ska-bc0361849d)

**State:** working, since 2026-12-30
**Operator:** Gletscherbahnen Kaprun AG, all three mountains. It's the publisher in the site's imprint (https://www.kitzsteinhorn.at/de/impressum), and the lift stations on its list lie where ours do.
**Source:** https://www.kitzsteinhorn.at/de/winter/informationen/pistenplan-oeffnungszeiten, the operator's own page, one request, about 110 KB. The statuses are in the HTML:
one tab per mountain, with tables for lifts, slopes and freeride routes. Each row has the operator's number (`data-id`), which is our id. robots.txt closes only /gutscheine.

**What its marks mean** (the class `status-N`; the legend has 0, 1 and 3, the site's own style sheet draws 2 like 0, and 5 like 3):

| Theirs | On the page | Ours |
| --- | --- | --- |
| 1 | green tick, "geöffnet" | `open` |
| 0, 2 | red cross, "geschlossen" | `closed` |
| 3, 5 | blinking green tick, "in Vorbereitung" | `scheduled` |
| anything else | not seen yet | `unknown` |

- The page gives no time for its statuses, so there's no `updatedAt`. Its response header `x-pimcore-cache-date` is only the time of our own request.
- The ticks are there long before opening: at 8:26 lifts that start at 9:00 already had one. So `read()` makes a lift's "open" `unknown` more than 15 minutes before its row's hours and after them. After the last lift's
  hours, slopes that aren't closed are `unknown` too. What the page itself does after closing wasn't seen.
- The 3K K-onnection is in two tabs. If they ever disagree, it's `unknown`.
- "Maisilifte" and "Lechnerberglifte" are one row for two lifts each. The Lechnerberg page (https://www.kitzsteinhorn.at/en/winter/lechnerberg) has a row more, "Lechnerberglift 2", closed on
  2026-12-30 while "Lechnerberglifte" was open. It doesn't say which of our lifts that is, so we don't read it: one of the two side by side may stand still while we show both open.

**Hours:** from the same rows. `until` is 4 April 2027, the planned last day at the Maiskogel; the Kitzsteinhorn plans to ski until 17 May. The page says that hours follow the weather, snow and operation of the day: if a lift's
hours in its row change, `hours` needs an update.

**Compared on 2026-12-30 at 8:45**, just before opening: all 56 rows (the 3K K-onnection twice) with the page in a browser, mark by mark: the same. The hours before opening and after closing were tried
with the saved page and another time. The page during the ski day wasn't seen.

**Terms:** **Non-commercial use only.** The imprint says "Die Informationen sind nur für die persönliche Verwendung bestimmt" and wants permission for further use, storing in databases and commercial use included. Nothing in it is about
automated reading. We have no agreement. We take only the statuses, and name and link the source.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-30 | The operator's page, above | Works | |
| 2026-12-30 | winter.intermaps.com, the map inside that page | robots.txt closes nearly everything below its first level. Not opened, not needed | not needed |

## Matched by hand
The rest matched by number and name. The judge was this winter's piste map (https://www.kitzsteinhorn.at/pdfs/panorama-winter.pdf), next to where our ways lie on OpenStreetMap.

| Theirs | Ours | How we know |
| --- | --- | --- |
| Magnetköpfllift (12) | Magnetköpflift, osm-way-49438345 | a letter apart; a drag lift, and the bottom station is where their row's map link points |
| Maisilifte (73) | Maisilift I and II, osm-way-462979775, osm-way-1300051635 | both button lifts, as their row says, starting where its map link points |
| Lechnerberglifte (76) | Lechnerberg 1a and 1b, osm-way-462979776, osm-way-462979777 | "2 button lifts" on their page, two side by side on the map; both start where the row's map link points |
| 6 Easy Run (86) | 6 Easy Run, osm-way-28670496, osm-way-1583746980 | same number, name and colour |
| 1 Alpincenterpiste (30) | "1", osm-way-576775787 | number and colour; the map has a blue 1 in that place, below the Maurerlift |
| 5a, 5b Maurerpiste (37, 38) | the areas "5a" and "5b", osm-way-576775780, osm-way-576775784 | number and colour; they lie around the lines of the same slopes |
| 30 Schermer Steilhang (78) | the areas "30", osm-way-1354862211, osm-way-1354862214, osm-way-1354862222, and osm-way-1354969537 without a name | black like it, and its line runs through them |
| 32 Sauloch - Trainingspiste (80) | the areas "32", osm-way-1354862209, osm-way-1354862213, osm-way-1354862216, and osm-way-1354969549, osm-way-1354969551 without a name | red like it, and its line runs through them |
| 31 Familienabfahrt (79) | areas without a name: osm-way-1354862210, osm-way-1354862212, osm-way-1354862221, osm-way-1354969546, osm-way-1354969548, osm-way-1354969550, osm-way-1354969552, osm-way-1597928440 | blue like it, and its line runs through them; the other slopes that touch them are red or black |
| 33 Schaufelberg Abfahrt (81) | areas without a name: osm-way-1354969541, osm-way-1354969543 | blue, and only its line runs through them |
| 34 Übungspiste Maisi (82) | areas without a name: osm-way-1354969539, osm-way-1354969544 | blue, and only its lines run through them |
| 40 Lechnerbergpiste (50) | areas without a name: osm-way-1355737876, osm-way-1355737877 | blue, and only its two lines run through them |

## Closed for good
None on our list.

## Not matched
- Theirs: Gletschershuttle (6), the funicular between the glacier and the summit station. Our map doesn't have it.
- Ours, on purpose: the areas "Gletscherpiste" (osm-way-551335089) and "Glestscherpiste" (osm-way-551335088), where the slopes 1, 3a, 4a, 4b, 4c, 5a and 7 run side by side, and osm-way-1354969538 and
  osm-way-1354969540, where 30, 31, 33 and 34 meet: one closed slope would close the others' snow too. The small pieces osm-way-1354862215, osm-way-1354969542 and osm-way-1355737878 have no slope's line through them.
- Ours, not on the board: Lechnerberg 2 (a T-bar higher up, marked private), the two carpets at the Lechnerberg, Ice Arena.
- Ours, another ski area: Rudolfshütte I and II, Grünseelift and the slopes and paths around them (Weißsee, Uttendorf); Kerschbaumlift, Bärnbachlift and Nagelköpfl with its slope, down in the Salzach valley. The operator doesn't list them.
  No source was looked for: the job is about the Kitzsteinhorn and the Maiskogel.
