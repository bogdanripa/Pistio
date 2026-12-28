# Filzmoos-Neuberg (ska-f9f0996b40)

**State:** working since 2026-12-28, from the lift company's own feed.
**Operator:** Bergbahnen Filzmoos GmbH, Filzmoos: it signs the imprint of filzmoos.ski ("Betrieb von Seilbahnen"), and its eight lifts have the names, types and places of ours.
**Source:** https://filzmoos.ski/winter/lifte-und-pisten, official. 8 lifts and 18 slopes.
- The page fills itself from an open JSON, `https://filzmoos.ski/_w/skigebiet?id=FM`. No key, no cookie. It may be kept for 5 minutes (`max-age=300`); the page asks again every minute.
- Words: `offen` true is open, false closed ("offen", "geschlossen" on the page). There's nothing for wind, a fault or "opens later".
- It has ids, no names. The names are in `connector.js`, as the page keeps them for the same ids. If a slope gets a new id, it's missing from our list until somebody adds it.
- The page also knows 2a and 2b Piste Grossberg (8989, 8686), but the feed doesn't have them and the page doesn't count them. We leave out what the feed doesn't have.
- Left out, as they aren't slopes: Höhenloipe Rossbrand, SkiMovie sixpack, Skitour Papageno and Skitour sixpack.
- Age: the feed gives no time for its statuses, so `updatedAt` is left out. (`stand` is the snow report's day, `datum` belongs to the hours.) We didn't see a status change, so how fast
  it follows the mountain isn't known.
- **After closing** the feed keeps the day's "open". The page's own script then shows the lifts as closed from 16:00, and the slopes from 17:00. Our server does the lifts by `hours`.
- Terms: robots.txt is open to everybody and allows Claude's robots by name; only /feedback, /analytics, /cookies, /options and /components are closed. Nothing on automated
  reading was found in the imprint or the privacy page. We have no agreement.

**Hours:** https://filzmoos.ski/winter/informationen/betriebszeiten: daily 5 December to 28 March 2027, 8:30 to 16:00, Bögrainlift and Rettenegglift from 9:00. The feed has the same hours.

**Slopes others need:** by OpenStreetMap, 1b and 1c start from 1a, 1c ends on Piste Bögrain, 2 red and 2 black end on the Familienabfahrt a and 3 starts from it, 2 black starts from 2 red,
the Halsegg ski route starts from 3, 3 ends on 4a, and the link from Geierberg ends on 5. When such a slope is closed and one that needs it is open, `read()` makes that "closed" `unknown`.
On 2026-12-28 this changed nothing.

**Compared on 2026-12-28 at 15:59,** a minute before closing: all 26 rows with the page in a browser: the same (only 2 Grossberg Schwarze Abfahrt was closed). Ski amadé's list had the same
statuses. At 16:01 the feed hadn't changed, and the page had the lifts closed.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-28 | filzmoos.ski, the feed behind its page of lifts and slopes | Works, see Source | in use |
| 2026-12-28 | skiamade.com, facilities of Filzmoos (`12-gipfel-skiregion/filzmoos/anlagen`) | Works, same statuses, no time either. ska-6d993fe595 reads a part of it | if the first one goes away |
| 2026-12-28 | www.filzmoos.at, the tourist office: its pages on ski holidays and skiing | No statuses found in the HTML | not needed |
| 2026-12-28 | www.filzmoos.gv.at, a guess at the town hall's address | No connection from here | not needed |

## Matched by hand
Same name, only written differently, with the same type or colour: not listed. "Map" is the operator's piste map on the source page.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 6er-KB Papageno | Papagenobahn | Name, and the only gondola; the map calls it Papagenobahn |
| Rettenegglift | Übungslift Rettenegg | Name, drag lift, the only one there on the map |
| 4a Piste sixpack | 4a Mooslehen | Number, blue, and it runs from the top of the sixpack Mooslehen to its foot |
| 5 Piste Schwaigalm blau | 5 Schwaigalm | Number, name and blue; from the top of the Schwaigalmlift to its foot |
| 1c Verbindungspiste | 1c Papageno blau | Number and blue; it leads from 1a to the Bögrain slope, and Ski amadé calls it "Verbindung Papageno-Bögrain" |
| Piste Rettenegg | two slopes without a name (1073992770, 1073992771) | Blue, and both run from the top of the Rettenegg lift to its foot |
| Skiroute Halsegg | Skiroute Halsegg | Name, and it ends at the foot of the Halsegg lift. Theirs is blue, ours red |

## Closed for good
None on our list.

## Not matched
- 2 Familienabfahrt Grossberg b: all of our pieces of this slope are called "a", and neither the map nor the lists say where "b" runs.
- 4b Piste sixpack and 5 Piste Schwaigalm rot: red on the map, and we have no red slope there.
- Funslope filZOO: not on our map.

Ours without a row: 5a Schwaigalm (blue, from the middle of 5 to the Geierberg slope; the list has no 5a, and nothing says which row it belongs to) and the footpath from the Bögrainlift to
the Grossberg lift.
