# Bansko (ska-bdd08a0337)

**State:** working, since 2026-12-30
**Operator:** Ulen AD (Юлен), Bansko. Its own site, banskoski.com, names it as the ski area's operator; lift and slope names are those on our map.
**Source:** https://www.banskoski.com/en/page/lifts-and-ski-slopes, official. Every page of the site carries the same board in its HTML (the lift button on
top opens it): 14 lifts and 17 slopes, a row each. One request. robots.txt is open to all.

- Icons: `open.png` (green tick) = open, `close.png` (red cross) = closed. Any other icon = `unknown`. No word for "stopped for now" was seen.
- No time is given, neither on the page nor as Last-Modified, so `updatedAt` is left out. Signs that it's kept up: a search engine's copy from
  2026-12-08 had another list of open slopes and other snow depths; on 2026-12-30 the closed lifts and slopes fit together (Banderitsa 2 with slope 2, Detska kotva).
  Not seen yet: what it says after closing time and early in the morning.
- Hours: from the board itself ("last ride" for Banderitsa 2 and Plato), season 2026-12-01 to 2027-04-11 from https://www.banskoski.com/en/page/ceni.
  The operator may change the dates. The price page sells no night skiing.
- Slopes 9a and 1A have no row of their own: the operator's map (https://www.banskoski.com/en/map) colours their markers together with 9 and Ski road 1. The same for 4a and 10a with 4 and 10.
- "Closed" is read as `unknown` while a slope that needs it is open: 1 (for 4), 4 (for 2 and 6), 10 (for 12 and Ski road 2), 12 (for Ski road 2).
- Terms: the site's general terms are for the ski pass programme and the "Bansko Ski" app: "The application is intended only for personal, non-commercial use by the User"
  (https://www.banskoski.com/en/page/general-terms). Nothing about automated reading. We don't use the app. **Non-commercial use only**. We have no agreement with them.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-30 | Operator's board, banskoski.com | works with the server's client; all 31 rows the same as in the browser | - |
| 2026-12-30 | Town hall, bansko.bg, its ski area page | only opening hours (the same as the operator's), no statuses | not needed while the board works |
| 2026-12-30 | Town's tourist site, visit-bansko.bg, home page | gondola prices and links, no statuses seen | not needed while the board works |

## Matched by hand
"Map" is the operator's piste map of today, an SVG with a named group per slope and lift. Ours were laid beside it, with OpenStreetMap's lines and English names.

| Theirs | Ours | How we know |
| --- | --- | --- |
| Cabin | Банско - Бъндеришка поляна (2 parts) | the only gondola; its two parts meet at Chalin Valog, as on the map |
| Mosta | Железен мост - Плато | OpenStreetMap's Bulgarian name is "Моста"; longest chairlift (2606 m), from the bridge |
| Kolarski | Бъндеришка поляна - Коларски път | English name "Kolarski"; 774 m, ours 745 m |
| Banderitsa 1 | Бъндерица 1 | same name; 1745 m, ours 1641 m |
| Banderitsa 2 | Междинна – Тодорка | English name "Banderitza 2"; 972 m, ours 934 m; starts at the top of Banderitsa 1 |
| Shiligarnik | Шилигарник - Плато | English name; 2042 m, ours 1978 m |
| Todorka | Шилигарник - Тодорка | English name; 2415 m, ours 2201 m, from the same base |
| Panitsa B | Panica B | same name; the long drag at Banderishka Polyana on the map |
| 1 Kolarski | "Шилигарник 1" way 28013485, "1 Балканиада" way 28014350 | number 1 on ours; the map's line 1 from the junction of 6 and 9 to Shiligarnik |
| 2 Banderitsa | 2 Banderitza | number, name, place |
| 4 Balkaniada | 4 Балканиада, 4a Балканиада, "4 Шилигарник 1" way 28013768 | number; the map has these lines in its group 4 and marks 4a with 4 |
| 5 Shiligarnik 1 | 5 Шилигарник 1 | number, name |
| 6 Todorka | "6 Шилигарник 1" way 28014775 | number; the map's line 6 down to the junction with 1 and 9 |
| 7 Stara pista | 7 Старата писта | number, name |
| 8 Ulen | 8 Юлен | number, name |
| 9 Tomba | 9 and 9a Алберто Томба | number, name; 9a is "Tomba's sleeve", marked together with 9 |
| 10 Shiligarnik 2 | 10 Шилигарник 2, "10" way 28013755, "5a Шилигарник 1" way 28013766 | number, place; 28013766 is the connection from 10 to 5, which the map draws as 10A and marks with 10 |
| 3 Plato 1, 11 Plato 2, 12 Strazhite, 15 Chalin Valog 2 | the same numbers and names in Bulgarian | number, name |
| Chalin Valog 1 (16) | 16 Чалин валог 1, ways 28015025 and 911566852 | number, name; its red top and black middle as on the map |
| Ski road 1 | ways 945029795, 605934726, 605934727, 945029796 without a name | the only way down from Banderishka Polyana towards Bansko, the same line as the map's |
| Ski road 1 | 1а Банско (5 ways) | English name "Ski Road 1A"; the map's 1A, which leaves Ski road 1 for Chalin Valog |
| Ski road 2 | 2 Ски път | English name "Ski Road 2"; from the Mosta base to Chalin Valog |

## Closed for good
None on our list.

## Not matched
Theirs:
- Tsarna Mogila (lift) and 14 Tsarna Mogila (slope): not on our map. The operator's lift table says "14 - Closed".

Ours, left out on purpose:
- 28015243, lower part of 16: Ski road 1A and Vlek Chalin use it too. On 2026-12-30 slope 16 was closed with both of those open.
- 945029794 "1 Банско", Shiligarnik to Banderishka Polyana: the map's marker there is always blue and never shows a status, and 7, 8 and 10 need it.
- 28013754 "5a": holds the map's 5a and the end of 10 in one line.
- 28014761 "6" and 28013760 "4": short connections that belong to other slopes on the map than on ours.
- 28013752, 28016351, 1357208429, 1357208430 (around the top of Kolarski, needed by 7 and 8), 584217815 (between 15 and 16), 472694162 (by the baby drag in Bansko): no status of their own.
- Lifts Panica A, C and D, Baby Drag and the carpet at Banderishka Polyana: not on the board, and no other official page seen has them.
