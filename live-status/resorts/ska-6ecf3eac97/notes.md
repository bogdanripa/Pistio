# Schmittenhöhe, Zell am See (ska-6ecf3eac97)

**State:** working, since 2026-12-30
**Operator:** Schmittenhöhebahn AG, also for the zellamseeXpress from Viehhofen. It's the publisher in the site's imprint (https://www.schmitten.at/de/Impressum), and its lifts have the numbers and names ours have.
**Source:** https://www.schmitten.at/de/Winter-Bergerlebnis/Skifahren/Geoeffnete-Anlagen-und-Pisten, the operator's own page, one request, about 290 KB. The statuses are in the HTML: a tab for lifts, one for slopes and one for
"Highlights", of which we read only the Skimovie-Strecke. robots.txt closes only a few addresses with `?type`, `?ref`, `?amp`, `?sa` and `?pimcore_preview`.

**What its marks mean** (the page's own legend):

| Theirs | On the page | Ours |
| --- | --- | --- |
| `icon-status-offen text-success` | green tick, "geöffnet" | `open` |
| `icon-status-offen icon--blink text-orange` | blinking orange tick, "in Vorbereitung" (only seen in the legend) | `scheduled` |
| `icon-status-gesperrt text-red` | red cross, "geschlossen" | `closed` |
| anything else | not seen | `unknown` |

- The page gives no time for its statuses, so there's no `updatedAt`.
- The upper and lower part of a slope share number and name and differ in colour. So a slope's id is its name with the colour the page gives.
- The order of the slopes follows their status, so it's never part of an id.
- Each lift's row has its hours, some with dates and weekdays. `read()` works out today's, and makes a tick `unknown` more than 15 minutes before them, after them, on a day the row says "geschlossen", and after its last date.
- From 17:00 slopes that aren't closed are `unknown`: the page says "wird abends ab 17:00 Uhr bereits der Großteil der Pisten gesperrt", without saying which.
- What the page draws in the evening and early morning wasn't seen.
- The Bambilift's days off differ: "Donnerstag, Freitag, Samstag" in German, "Friday, Saturday & Sunday" in English. We read the German page.
- The Nightslope (slope 6 in the evening) is a row under "Highlights" and isn't read. On those evenings slope 6 is `unknown`.

**Hours:** from the same rows. `hours` in `connector.json` holds the widest ones of the season (areitXpress and cityXpress start at 8:00 only from 31 January to 5 March); `read()` has the exact ones. `until` is 4 April 2027, the last day most valley lifts give.
The Schmittenhöhebahn stops on 29 March. On 31 December it runs until 19:00.

**Compared on 2026-12-30 around 11:00**, during the ski day: all 79 rows we read with the page in a browser, mark by mark: the same. 27 of 27 lifts and 45 of 52 slopes were open. Other hours and dates were tried with the saved page and another time.

**Terms:** **Non-commercial use only.** The imprint says "Die Informationen sind nur für die persönliche Verwendung bestimmt" and wants permission for further use, storing in databases and commercial use included. Nothing in it is about
automated reading. We have no agreement. We take only the statuses, and name and link the source.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-30 | The operator's page, above | Works | |
| 2026-12-30 | winter.intermaps.com, the map inside the operator's piste map page | robots.txt closes nearly everything there (seen for Kaprun, ska-bc0361849d). Not opened, not needed | not needed |
| 2026-12-30 | A piste map as a picture or PDF on the operator's site | The winter folder 2025/26 has none. No other found | when somebody has one: it would settle the LOOKs below |

## Matched by hand
Our map is older than OpenStreetMap, where these slopes were renumbered or redrawn on 27 to 29 December 2026. There most of our ways now have the operator's own number and name. That and the colour (or the type of lift) are the two signs, unless the
table says otherwise. For ways that OpenStreetMap deleted: the number they had, and a slope redrawn in the same place. No piste map was at hand to check against.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 12 Kettingbahn | Kettingalmbahn, osm-way-51522516 | number 12, a chairlift |
| 23 Bambilift | the rope tow without a name, osm-way-115328459 | "Bambililift", 23, on OpenStreetMap; a tow by the valley station of the areitXpress |
| 24 Schmidolins Zauberteppich, 27 Schmidolins Drachentunnel | the two carpets, osm-way-29874067, osm-way-319924703 | number, name and type |
| 29 and 28 zellamseeXpress Sektion I and II | zellamseeXpress I and II, osm-way-1255225714, osm-way-447200480 | section and type; I starts in Viehhofen, II goes on from its top |
| 1 Breiteckpiste (blue) | "1" and "1 Trassabfahrt", osm-way-750898785 | number, name and colour on OpenStreetMap |
| 4a Skiweg Schüttabfahrt | "4a", osm-way-103450234 and osm-way-230169128 | number and name; blue on our map, red on theirs and on OpenStreetMap |
| 4b, 4c Skiweg Schüttabfahrt | "4b", "4c" | number and name; the same about the colour |
| 5 Nordabfahrt (blue) | "5 Skiweg Nord b", osm-way-104515850, and two of "5 Nordabfahrt" | number, name and colour on OpenStreetMap |
| 7 Zeller Skiweg | the ways "7" | number, colour and place |
| 9 Kettingpiste (blue) | "9", osm-way-51817394, and "4", osm-way-739671050 | number, name and colour on OpenStreetMap |
| 9 Kettingpiste (black) | "9 Kettingpiste" and "9 Wilder Kaiser", osm-way-104403119 | the same |
| 9a Skiweg Kapellen | "9", osm-way-104403130 | the same |
| 10 Hochzellerpiste | "10", osm-way-712730685 | the same |
| 15 Sonnkogelpiste (red) | also "20 Sonnengalerie", osm-way-30473238 | red like it, and 15 is now drawn along its whole length |
| Piste Fallegglift | "26", osm-way-115245723, and osm-way-1355897636 | named so on OpenStreetMap; both run beside that lift |
| Piste Zauberteppich | "18 Käferpark", osm-way-102414341 | named so on OpenStreetMap; it goes from the carpet's top to its bottom |
| Verbindung Pinzgauer Hütte | also osm-way-759922193, without a name | its whole length lies along that route |
| X4 Viehhofen-Abfahrt | both X4, osm-way-513219368, osm-way-1456228266 | number and name of both |
| X5 Sonnkogel Route | X5 Sonnenkogel Route, osm-way-712730694 | number, a letter or two apart |
| most slopes | areas without a name | same colour, and at least 85% of the slope lines inside the area are that slope's |

## Closed for good
None on our list.

## Not matched
- Theirs, not on our map: X1 Breiteck Route, Piste Enzianlift, Piste Drachentunnel, Piste Bambilift.
- Theirs, not read: Ronachkopf - Skitouren & Schneeschuhwandern, a ski tour on another mountain, and the other "Highlights" (Funslope XXL, Snowpark, winter walks and the like).
- Ours, on purpose: areas and short pieces where several slopes meet, such as "3 Glocknerwiese" (osm-way-413667505), "2 Hirschkogelpiste" (osm-way-1015324677), "6 Rennstrecke" (osm-way-1015934461) and "5 Nordabfahrt" (osm-way-759916632,
  osm-way-1015714928): one closed slope would close the others' snow too.
- Ours, not clear: "6 Wilder Kaiser" (osm-way-739671049), black on our map and a blue 9 on OpenStreetMap; "X2 Wilder Kaiser" (osm-way-319889215), now a red 9, a colour the board doesn't have for it.
- Ours, not on the board: 18 Schmidolinlift with its slope, 13a, the blue 4 (osm-way-115245710), Drachenpiste, "8 Sisi Hang", "33 Sonnenkogel Route", the tow and practice slopes in Viehhofen, Abfahrt Viehhofen (168, it comes from the other side of the valley).
