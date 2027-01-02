# Pinzolo (ska-6bce0c5b43)

**State:** working, since 2027-01-01
**Operator:** the lift companies of the Skiarea Campiglio Dolomiti di Brenta (Pinzolo, Madonna di Campiglio, Folgarida
Marilleva), whose shared site is ski.it. Its lift and slope numbers and names are the ones on our map.
**Source:** Pinzolo's list on two plain HTML pages, https://www.ski.it/it/live/impianti-aperti and
https://www.ski.it/it/live/piste. Official. robots.txt closes neither. The page says it's updated in real time, but gives no
time of its last update. Madonna di Campiglio's connector (`../madonna-di-campiglio/`) reads the same two pages, all three
lists: the ids, the matches and the meaning of the words come from there. A change in the pages breaks both.

Each page has one block per resort: `data-locality` is `R_PI` for Pinzolo, `R_MC` for Campiglio, `R_FM` for Folgarida
Marilleva. We read only `R_PI`. Each lift or slope is a table row (`tr-data`) with the site's own number in `data-index`,
which is our id. A remark is a second row (`tr-note`) with the same number.

| Their words | What we take it to mean |
| --- | --- |
| Aperto | open |
| Chiuso | closed |
| Chiuso, with a remark that has "momentaneamente" or "vento" | hold |
| Aperto, with a remark about a part ("tratto", "parte", "solo") | unknown: we can't say which part of ours is open |
| Anything else | unknown |

Other remarks change nothing: on 2027-01-01 three lifts had "Apertura anticipata-SCIA PRIMA ANNULLATA" (the early opening was
called off). Pinzolo's list had no stopped lift and no partly open slope that day, so those two words are only known from Campiglio's list.

At 20:50 the board still showed the day's "Aperto" for every lift. `hours` takes care of that: they're each lift's from the same
board, read on 2027-01-01, and the season there ends on 31/03/2027. `closes` is the end of the most usual hours (16:30).

Left out by the connector, as they're neither slopes nor lifts: Forest Zip Line Pra' Rodont, Dolomitica Star and DoloMitica
Tour (tours made of several slopes).

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2027-01-01 | Pinzolo's list on the two ski.it pages | Works with plain requests. Compared with the drawn page in the browser at about 20:50, after closing time: all 36 agree, 14 of 14 lifts and 19 of 22 slopes open | in use |
| 2027-01-01 | https://www.campigliodolomiti.it/en/live-info/lift-and-slopes (tourist board) | Not opened: the operator's own board has everything | if ski.it stops working |

## Matched by hand
All of these were matched before for Madonna di Campiglio, where the map has the same ways.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 63 Tapis Roulant Biancaneve | 73 Biancaneve (magic carpet) | Same name and type, and ours is at Prà Rodont, where the board has it. The number differs |
| 70 Pinzolo Campiglio express I Puza dai Fo-Plaza | 70 Plaza-Puza dai Fò - Pinzolo Campiglio express I | Same number, name and stations, in another order |
| 100 Tulot A, 100 Tulot B | 100a Tulot; 100b Tulot and 100b | Same number and letter, both black; the short 100b goes on from the end of 100b Tulot |
| 101 Rododendro | 101 Rododendro and the unnumbered Rododendro | Same name and difficulty, and it lies in the same place |

## Not matched
- 71 Pinzolo Campiglio express II Plaza-Colarin, 72 Pinzolo Campiglio express III Colarin-Patascoss: on Madonna di
  Campiglio's map, not on Pinzolo's. That resort's connector has them.
- 116 Brenta Snowpark: not on our map by name. 112 Brenta is a slope of its own.

Ours that the board doesn't have, or not clearly: the easy 118 Tulot (their 118 is Skiweg Fossadei - Cioca2, which has its own
way), Antica discesa a valle Pinzolo (an ungroomed freeride line), three lift areas without a name, and the short slopes without a name.
