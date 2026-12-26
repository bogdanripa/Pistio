# Silvretta Arena Ischgl/Samnaun (ska-7c2f2690d3)

**State:** working since 2026-12-25, from the resort's own page.
**Operator:** Silvrettaseilbahn AG (Ischgl, Austria) and Bergbahnen Samnaun AG (Switzerland). Both are named in the opening times on
www.ischgl.com, the resort's official site, whose list has the lifts of both sides with the codes on our map (A1 to P3).
**Source:** https://www.ischgl.com/en/winter/silvretta-arena/open-facilities, official: 46 lifts and 88 slopes in the plain HTML.
- Two requests: `?type=lift` for the lifts and `?type=slope` for the slopes. The view without a filter shows slopes only under the lifts
  they belong to, and leaves out some 20 of them (3, 60, 80 and others).
- Age: "Last update 25.12.2026, 09:25 o'clock" under each list, local time. It isn't the time of our request: it still said 09:25 at 9:28.
  How often it moves wasn't seen. The older of the two lists' times is used.
- Words: there are none, only icons. A tick (`status-icon--open`) is open, a cross (`status-icon--closed`) closed. Any other is unknown. No
  sign for wind or "opens later" was seen, so such lifts are probably just crosses.
- After closing time it keeps the day's ticks for a while, under a time that moves on: at 16:45 on 2026-12-25 it still had 43 of 46 lifts open.
  The server doesn't believe that (`hours`). What it says later in the evening wasn't seen.
- Ids: a lift's own code; for a slope the id its map button uses (`R_32713`) with the slope's number, as 14 and 21 have the same id there.
- Terms: robots.txt closes only `pimcore_preview`, `ajaxRequestType`, `map-poi-json` and `datefrom` addresses, none of which we use. A
  search of the imprint for copyright, permission and automated reading found nothing.
- Left out: restaurants, cross-country, hiking.

**Hours:** from "Opening times winter 2026/27" on https://www.ischgl.com/en/winter/operating-times-prices, for 26 November 2026 to 27 March 2027.
- `until` is 27 March on purpose: from 28 March to the season's end on 2 May most lifts run half an hour longer, so **the hours need an update then**.
- A1, A2, A3, L1 and L2 have 17:00, the last ride down. The last ride up is at 16:00.
- The Silvrettabahn (A1) also runs for tobogganing on Mondays and Thursdays, 19:00 to 22:00, weather permitting. Left out of `hours`:
  the slopes are closed then, and on the other five days it would be wrong.
- M1 has 16:00 as in the dated table. Its own entry on the board says 16:15, which the table gives only for the spring.
- P1, P2 and P3 pause from 12:00 to 13:00, which `hours` can't say.

**Compared on 2026-12-25 at 9:28:** all 134 rows with the page in a browser, icon by icon: no difference. The page's own total, 25 lifts open, fits too.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-25 | the page above, no filter | Works, but not all slopes are in it | never |
| 2026-12-25 | the page above, `?type=lift` and `?type=slope` | Works, see Source | in use |

winter.intermaps.com (the map inside that page) wasn't tried: it wasn't needed.

## Matched by hand
All slopes: the same number and the same colour on both sides (a "D. route" or "E. route" is a freeride slope on our map), and the ends of
ours on OpenStreetMap were set against the lifts and places in their name. The ones that need more than that:

| Theirs | Ours | How we know |
| --- | --- | --- |
| A1 Silvrettabahn, A3 Fimbabahn | Silvrettabahn I and II, Fimbabahn I and II | Code, name and type. Ours are the two sections of one gondola |
| L1 Double-decker aerial tramway | L1 Twinliner | Code and type; OpenStreetMap notes "Doppelstöckige Pendelbahn" |
| L2 Luftseilbahn, N3 Milolift (Übungslift), N6 Alp Trider Sattelbahn | L2 Luftseilbahn Samnaun, N3 Milolift, N6 Alp Trida Sattelbahn | Code, name and type |
| P2, P3 Förderband Musella 1, 2 | P2 Förderband Musella, P3 | Code and type (carpets) |
| B9 Förderband Übungsareal | Förderband Übungsareal | Name and type |
| 1, two slopes | 1 Idalp - Mittelstation, 1 Mittelstation - Ischgl | Name. Two short nameless pieces of 1 join the lower one. Two advanced pieces have the upper one's name |
| 1a | also the advanced piece | Number, and it leaves 1a and comes back to it |
| 4 (difficult) | also two intermediate pieces | Number, and they go on where the advanced one ends |
| 14 (medium) | also two advanced pieces | Number, and they join its top to the rest of it |
| 15 (difficult) | also two intermediate pieces | Number, and they're its upper part and an end of it |
| 34 Höllspitz - Bodenalpbahn Bergstation | 34, osm-way-32346674 | Number, colour, and it ends at the top of E3 |
| 34 Bodenalpbahn Bergstation - Paznauner Thaya (medium) | 34, osm-way-32346675 (advanced on our map) | Number, and it ends at the foot of E2 at Paznauner Thaya |
| 60 Alp Trida - Samnaun Compatsch | 60 Alp Trida-Samnaun Laret | Number, colour, starts at Alp Trida |
| 63 | also the piece with difficulty "wasy" | Number, a typing mistake for easy, and it joins 63 |
| 64, 66 | also an advanced shortcut each | Number, and both ends are on that slope |
| 80a | also the intermediate piece | Number, and it joins 80 to 80a |
| Mathon | Edelweiss | Easy on both sides, and it runs from the top to the foot of the Mathon lift (G1) |
| Musella | Übungspisten Samnaun - Dorf | A practice slope from the top to the foot of the Musella lift (P1) |

## Not matched
- N7 Alp Trida Förderband: a 30 m carpet that isn't on our map.
- 42 Val Gronda mountain- Val Gronda valley, the ski route: our 42 is the medium slope of that number.
- 62b: nothing on our map has that number.
- Ours, not on the board or not sure: the easy 70 (263 m to the foot of O1: 64, 70 and 71 all end in it), an area called 66, 80-41,
  Dorfstrasse, Südstrasse, Votlasstrasse, Planer Salaasstrasse, Verbindung, Skiweg Laret-West, Skiweg Compatsch, Rennstrecke, and our
  nameless slopes.
