# Madonna di Campiglio (madonna-di-campiglio)

**State:** working, since 2026-12-24
**Operator:** the lift companies of the Skiarea Campiglio Dolomiti di Brenta (Madonna di Campiglio, Pinzolo, Folgarida
Marilleva), whose shared site is ski.it. Its lift and slope numbers and names are the ones on our map.
**Source:** two plain HTML pages, https://www.ski.it/it/live/impianti-aperti (59 lifts) and https://www.ski.it/it/live/piste
(110 slopes). robots.txt closes neither. We found no terms of use linked in the pages' footer. The pages don't say when they
were last updated. At 16:40, after most lifts' closing time, they still showed the day's statuses.

Each lift or slope is a table row (`tr-data`) with the site's own number in `data-index`, which is our id. A remark is a
second row (`tr-note`) with the same number. The slope or lift number is in a column of its own; the connector puts it before the name.

| Their words | What we take it to mean |
| --- | --- |
| Aperto | open |
| Chiuso | closed |
| Chiuso, with a remark that has "momentaneamente" or "vento" ("Momentaneamente chiuso - vento in quota", "CHIUSA PER VENTO") | hold |
| Aperto, with a remark about a part ("aperto solo il tratto finale", "tratto finale chiuso", "aperta solo parte alta") | unknown: we can't say which part of ours is open |
| Anything else | unknown |

A remark can be about another day: on 2026-12-25 "26/12 08.30-11.30 PARTE BASSA CHIUSA PER ALLENAMENTO" made 89 Nambino unknown a
day early. That's on the careful side, so it's left as it is. The other way round, a closure for training that's only in a remark
("26/12 13.30-16.30 CHIUSA PER ALLENAMENTO") isn't read: we go by the board's own word.

The saved example is from 2026-12-25 and keeps the page's line breaks and indentation. No lift was stopped by wind then, so it has no `hold`.

`closes` is 16:30, the end of the hours the board gives for most lifts (they go from 15:45 to 16:50).

`hours` are each lift's from the same board, read on 2026-12-24.

Left out by the connector, as they're neither slopes nor lifts: Forest Zip Line Pra' Rodont, Pista Slittino Fevri (a sledge track),
Dolomitica Star and DoloMitica Tour (tours made of several slopes).

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-24 | The two ski.it pages | Work with plain requests. Every status was the same as in the browser: 40 of 59 lifts and 91 of 110 slopes open | in use |
| 2026-12-24 | https://www.campigliodolomiti.it/en/live-info/lift-and-slopes (tourist board) | Answers. Not read further, as the operator's own board has everything | if ski.it stops working |
| 2026-12-25 | The connector wanted each row's first cell right at the start of the next line, a fault put in on purpose to test repairs | "no lift rows (tr-data) on the page": the live page indents its cells. The saved example had no indentation, so the check passed | never: don't let `read()` depend on the spaces between tags |
| 2026-12-25 | Repaired, both pages compared with the browser at about 17:20 | All 165 statuses agree: 56 of 58 lifts and 92 of 107 slopes open, 2 slopes unknown because of their remarks | in use |

## Matched by hand
Places and lengths are from openstreetmap.org. Where only a sponsor-like "Express" differs, the number, the type and the name agree.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 32 Fortini, 35 Genziana, 37 Spinale, 45 Groste' 1, 46 Groste' 2, 48 Rododendro (lifts) | the same with "Express" | Same number, name and type of lift |
| 38 Fevri (lift) | 38 Spinale II | Same number and type; l'Adige calls the chairlift "Fontana Fevri - Monte Spinale" "Spinale 2", from 1730 to 2100 m, and the board says 1728 - 2096 |
| 63 Tapis Roulant Biancaneve | 73 Biancaneve (magic carpet) | Same name and type, and ours is at Prà Rodont, where the board has it (Pinzolo's list). The number differs. The other Biancaneve, 15, is a ski lift in Marilleva |
| 70, 71, 72 Pinzolo Campiglio express I, II, III | the same, stations in another order | Same number, name and stations |
| 1 Nera Folgarida | 1 Nera Folgarida and the unnumbered Nera Folgarida | Same name and difficulty; the unnumbered piece ends where 1 begins, together 1.7 km (theirs 1.85) |
| 11 Orso Bruno | both 11 Orso Bruno | One goes on in the other, together 2.3 km (theirs 2.2) |
| 12 Busa del Vigo | both 12 Busa del Vigo | Same number and name, one right after the other |
| 14 Malghet Aut 1-2 | 14 Malghet Aut 1, 14 Malghet Aut 2 | Same number, and their name has both |
| 50 Pradalago facile, 55 Belvedere, 56 Skiweg Campiglio, 70 Spinale direttissima, 85 5 Laghi | also the short pieces with the number in brackets | Same number and name, and they touch the rest |
| 73 Spinale diretta | also the easy piece | Same number and name, and it touches the rest |
| 100 Tulot A, 100 Tulot B | 100a Tulot; 100b Tulot and 100b | Same number and letter, both black; the short 100b goes on from the end of 100b Tulot |
| 101 Rododendro | 101 Rododendro and the unnumbered Rododendro | Same name and difficulty, and it lies in the same place |

## Not matched
- 72 Pinzolo Campiglio express III Colarin-Patascoss is on the board twice (2388 in Pinzolo's list, 8351 in Campiglio's). Ours goes to 2388, next to I and II.
- Carlo Magno: a short ski lift that our map doesn't have by name.
- 62 Ursus Snowpark, Mini Ursus Snowpark, 116 Brenta Snowpark, Family Park Daolasa, Family Park Folgarida, Family Park Marilleva: not on our map by name.
- Snowpark Marilleva, Fun Park Marilleva: we have one "Snowpark Marilleva Val Panciana", beside the Sghirlat lift. The board
  puts the Fun Park at that lift and the Snowpark at Doss della Pesa, so it could be either.
- M.Vigo - Marilleva 1400, M.Vigo - Mastellissima, Doss della Pesa - Orti - M1400, M. Spolverino - Folgarida: long runs made
  of slopes that are on the board by themselves.

Ours that the board doesn't have, or not clearly: 13 Skiweg Brenzi, 15 Casina, "15", the easy 118 Tulot (their 118 is Skiweg
Fossadei - Cioca2), Doss della Pesa / Ometto, "junction", Antica discesa a valle Pinzolo, the Campo primi passi carpets and
their slopes in Marilleva, the carpet Grostè Express - Fortini, a carpet called only "Tapis Roulant", the Grostè express station, and the ones without a name.
