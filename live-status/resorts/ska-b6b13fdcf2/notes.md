# Sportgastein (ska-b6b13fdcf2)

**State:** working since 2026-12-27, from the operator's own page.
**Operator:** Gasteiner Bergbahnen AG, Bad Hofgastein, www.skigastein.com. The lifts' names and the slopes' numbers there are the ones on our map.
**Source:** https://www.skigastein.com/lifte-pisten-winter/, official: one page for the whole valley, in plain HTML (1.2 MB). Ours is the block with the class
`resort-SG`: 3 lifts and 13 slopes. The notes of ska-8ebbe708c3 say which block is which neighbour's.
- Second request: https://srm-reports.intermaps.com/gastein_winter?lang=de, the operator's "Ski Info Gastein" of the day, linked from its site.
  We read its date and its line for Sportgastein ("heute geschlossen" on 2026-12-27).
- Words: a mark with the class `openlifts` ("geöffnet") is open, `closedlifts` ("geschlossen") closed. Anything else is unknown. No sign for wind or
  "opens later" was seen.
- Age: neither page gives a time of change, so `updatedAt` is left out.
- Terms: robots.txt doesn't close these addresses; srm-reports has none. https://www.skigastein.com/impressum/, as quoted in the notes of ska-8ebbe708c3, allows
  personal use only. We have no agreement. **Non-commercial use only**
- Left out: ST1, a route for walking up on touring skis. S1b is there twice: read as one, `unknown` if the two rows differ.

**When a lift's "open" isn't believed.** On 2026-12-27 the operator wrote in the report and in a notice on its site that Sportgastein was closed for the day (weather,
avalanche danger, the road too). All its slopes said closed, but its three lifts said open. So `read()` changes an "open" lift:
- to `closed` when the report has today's date, its line begins with "heute geschlossen", and no slope is open: the operator's own words;
- to `unknown` when only part of that holds: no slope open, or the line speaks of closed or stopped.

A single lift stopped by wind can still say open. **Worth a look:** the page on a windy day.

**Compared on 2026-12-28 at 9:31, on a running day:** the same as the page, 2 of 3 lifts and 8 of 13 slopes open. The Kreuzkogellift had a third mark,
`inpreparationlifts` ("in Vorbereitung"), 20 minutes after its opening time. It stays `unknown`: whether such a lift opens later that day isn't known.

**Hours:** 8:30 to 15:30, Kreuzkogellift from 9:10, from the list's own column. https://www.skigastein.com/tickets-lifte/betriebszeiten-lifte/ gives longer days from
1 February for the area next door and no times for Sportgastein, so `until` is 31 January on purpose: **the hours need an update then.** Season: daily to 11 April 2027, then
Friday to Sunday until 2 May.

**Compared on 2026-12-27:** at 17:21, after closing time, all rows with the page in a browser (its scripts off, as robots.txt closes them): all slopes closed on both; the lifts
open on the page and closed here, by the rule above. An open day was only tried by changing the saved page: then all came out open.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-27 | skigastein.com, the list, with the report of the day | Works, see Source | in use |
| 2026-12-27 | The report's own piste map, a picture | Shows Sportgastein's lifts open on the closed day too, and has no slope numbers | never |

Other sources for the valley (tourist office, Ski amadé, bergfex) are in the notes of ska-8ebbe708c3.

## Matched by hand
The other slopes have the same number and name on both sides.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 30 Goldbergbahn I, 31 Goldbergbahn II | the same names | Name, gondola, and the first ends where the second begins |
| 32 Kreuzkogellift | Kreuzkogellift | Name, drag lift for two |
| S5 Schöneck | S5 Schideck | Number, black on both, the only black one from the middle station to the valley, and the length fits (1.2 km, ours 0.95 km). Our name is probably S1's by mistake |

## Not matched
- S1a S1a Permanente and S1b Schideck. Our "S1a Schideck" has S1a's number, but S1b's colour (red; theirs is blue), name and nearly its length (390 m; S1b 500 m, S1a
  740 m). It could be either. A piste map with numbers would settle it.
- 1 Skiroute 1 - Golden Powder, 2 Skiroute 2 - Golden Rush, 3 Skiroute 3 - Golden Ride: our map has no ski routes with these names.

Ours that stay without a status:
- Two short connections at the middle station, osm-way-1125797665 (called S1) and osm-way-1125797666 (called S3, also S6): other slopes use them too, so a closed S1 or S3
  mustn't close them.
- The nameless pieces, and the routes for touring skis (Bananenrinne, Ostflanke, Peter-Sika-Weg).

S6 ends on the last part of S3, which is one piece on our map: when S3 is closed, S6's way down looks closed too.
