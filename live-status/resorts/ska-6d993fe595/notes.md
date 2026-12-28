# Radstadt - Altenmarkt (ska-6d993fe595)

**State:** working since 2026-12-28, from the lift company's own board.
**Operator:** Zauchensee Liftgesellschaft Benedikt Scheffer GmbH, Altenmarkt: it signs the imprint of www.radstadt-altenmarkt.at, and its lifts have the names, seats and
places of ours. The other mountains on our map have other operators (below).
**Source:** https://www.radstadt-altenmarkt.at/de/lifte-und-pisten-in-radstadt-altenmarkt.html, official. 7 lifts and 6 slopes.
- The page draws its tables from its own open JSON (`ListFacilities.api`, `region=radstadt`, `type=lift` and `type=piste`), the same system as Zauchensee's. No key, no cookie.
- Words, as in the notes of ska-c1bb413462: 1 "Geöffnet" open, 2 "Geschlossen" closed, 3 "Gesperrt" closed, 6 "In Bau" closed, 7 "Störung" hold; 0 "Kein Status",
  4 "Teilgeöffnet" and 5 "In Vorbereitung" unknown. Only 1 and 2 were seen in use here.
- Left out, as they aren't slopes: Touren-Aufstiegsspur Radstadt and Altenmarkt, Rodelbahn Königslehen.
- Age: `lastUpdate`, on the page "Zuletzt aktualisiert am". Local time without a zone. It's the time of this board only: the other lists, apart from Zauchensee's, give none.
- Terms: robots.txt is open to everybody. The imprint (https://www.radstadt-altenmarkt.at/de/impressum.html) has the same copyright sentence as Zauchensee's ("[…] ist ohne
  ausdrückliche Zustimmung des Autors nicht gestattet"). Nothing on automated reading was found in it. We have no agreement.

**The other mountains.** Our map of this area reaches over to six of them, so they're read too. All official:
| Mountain | From | Words |
| --- | --- | --- |
| Eben (Monte Popolo), Fageralm, Filzmoos (only Papageno, Grossberg and Bögrain) | Ski amadé's lists, `…/anlagen?facility-switch=lifts&ajax=1` or `slope`, with the header `x-requested-with` | `opened` open, `closed` closed, else unknown |
| Flachau | https://www.snow-space.com/offenelifte, tab 3, ids and ways of ska-ebc3833ff7 | `open`, `closed`; `in_preparation` unknown |
| Shuttleberg | the same page, tab 1036, only the rows on our map, ways of ska-95848269aa | the same |
| Zauchensee | lifts: the same page, tab 987. Slopes: its own board (ids and ways of ska-c1bb413462) | the same; as above |
- That's 10 requests, all the server allows. So Zauchensee's lifts don't come from its own board, and Ski amadé's list for Radstadt-Altenmarkt isn't asked.
- Fageralm is run by Reiteralm Bergbahnen (imprint of www.reiteralm.at). Who runs Eben's and Filzmoos' lifts wasn't looked up: Ski amadé, their ski pass alliance, is official for both.
- robots.txt of all of them is open. What their terms say is in the notes of the three neighbours.
- Ski amadé puts two of Filzmoos' slopes among its "others" (Familienabfahrt Grossberg a, Piste Bögrain): they're picked by name.
- The World Cup slope in Flachau was "open" while the notice under the list said closed from 28.12.2026 to 07.01.2027: `unknown` on those days, as in ska-ebc3833ff7.

**Slopes others need:** by OpenStreetMap, slope 2 starts from 1, 3 and 4 use parts of 2, 4 starts from 5, and 5 ends on 6. Fageralm: 3 leads from the top of the gondola to 2 and
2a, 1 uses a part of 1a, and 4, 5 and 6 lead to 6 and 7. Filzmoos: 1b and 1c start from 1a, 1c ends on Piste Bögrain. When such a slope is closed and one that needs it is open, `read()` makes
that "closed" `unknown`. On 2026-12-28 this changed nothing.

**Hours:** https://www.radstadt-altenmarkt.at/de/betriebs-und-oeffnungszeiten.html: daily 8:30 to 16:00, planned to 28 March 2027. Fageralm (https://www.reiteralm.at/de/info-und-service/betriebszeiten):
gondola from 8:30, the other lifts from 8:45, to 16:00. Eben and Filzmoos: 8:30 to 16:00 on Ski amadé's list, Bögrainlift from 9:00. The others as in the neighbours' connectors.
`until` is 31 January on purpose, as Flachau and the Shuttleberg run longer from February: **the hours need an update then**.

**Compared on 2026-12-28, 15:29 to 15:33:** the 13 rows of Radstadt-Altenmarkt with the page in a browser, word by word: the same. Ski amadé's list has the same statuses for them. The rows of
the other mountains with Ski amadé's and Snow Space's pages in a browser: the same, apart from the World Cup slope (Highliner II was "in preparation", so `unknown`). What the boards do after closing time wasn't seen.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-28 | www.radstadt-altenmarkt.at, its own board | Works, see Source | in use |
| 2026-12-28 | skiamade.com, facilities of Radstadt-Altenmarkt | Works, same statuses, no time. It also has the two practice slopes, 7 Übungshang Fichtelland and 8 Übungshang Königslehen | if the first one goes away |
| 2026-12-28 | winter.intermaps.com, the map inside the operator's page | Closed to robots, by the notes of ska-ebc3833ff7. Not opened | if robots.txt changes |

## Matched by hand
Same name, only written differently ("ÜL", "8er", "10er", "4SB", "EUB", "SBK", "P" and "T" before the number), with the same type or colour: not listed. The Hochbifang lifts and
Fichtelland have other numbers on the board (5, 6, 7) than on our map (6, 7, 8): name, seats and type settle them. The neighbours' matches are explained in their own notes.
The others, with places from OpenStreetMap:

| Theirs | Ours | How we know |
| --- | --- | --- |
| ÜL Topolino 1, T1 Topolino I | Übungslift Topolinie I, and the slope without a name along it (1339586870) | Name and type; the slope is the easy one from the top of that lift to its foot, in the valley |
| P2a Popolo II a | 2a Popolo, both pieces | Number and name. Our upper piece is red, theirs is blue as a whole, but it's the only way from the lift's top to the rest |
| 2a Jägerlift-Skiweg | 2a Skiweg Jägerlift | Number and name, 1700 m and 1628 m. Ours is red, theirs blue |
| 1 Forstau, Talabfahrt | 1 Talabfahrt Forstau, 1 Forstau - Talabfahrt | Number, name, red; two pieces with a part of 1a between them |
| Übungslift (Fageralm) | Übungslift Tal | Name, and 955 m of height: the only drag lift in the valley there |
| 9 Mitterfagerroute | 9 Verbindungspiste | Number, blue, and it ends at the foot of the Mitterfager lift |
| 1a Piste Papgeno, 1b Piste Papageno 1b, 1c Verbindung Papageno-Bögrain | 1a Papageno, 1b Papageno, 1c Papageno blau | Number and colour; 1c leads from 1a to the Bögrain slope |

## Closed for good
None on our list.

## Not matched
- 8 Übungspiste (Fageralm): not on our map.
- K1 Luna Loop, K2 Funny Fox, K3 Chilly Joe: the three children's routes of Fageralm. Ours are called Tiere im Fagerwald, Wikingerland and Indianerland, and the lengths
  don't settle which is which.
- 5f Minijet (lift and slope), L Abfahrt Starjet 2, 6a Abfahrt Spacejet 2, 4a Verbindungsabfahrt (Waldgasthof - Abfahrt Achterjet): Flachau, see ska-ebc3833ff7.

Ours without a row: Eben (425728062, red), the practice slopes at Königslehen and Hochbifang, Speedy and the Atomic test track, short links without a name, touring routes. Family Run Sunshine and
Family Run Powder are left out for the reasons in ska-95848269aa's notes.
