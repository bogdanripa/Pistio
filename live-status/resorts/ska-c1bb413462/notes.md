# Zauchensee-Flachauwinkl (ska-c1bb413462)

**State:** working since 2026-12-28, from the lift company's own board.
**Operator:** Zauchensee Liftgesellschaft Benedikt Scheffer GmbH, Altenmarkt: it signs the imprint of www.zauchensee.at, and its lifts have the numbers, names and
seats of ours.
**Source:** https://www.zauchensee.at/de/winter/lifte-pisten.html, official. 16 lifts and 27 slopes.
- The page draws its two tables from its own open JSON (`ListFacilities.api`, `type=lift` and `type=piste`). No key, no cookie. A plain GET is enough.
- Words, from the page's own scripts: 0 "Kein Status" unknown, 1 "Geöffnet" open, 2 "Geschlossen" closed, 3 "Gesperrt" closed, 4 "Teilgeöffnet" unknown (which part?),
  5 "In Vorbereitung" unknown (it doesn't say whether it opens today), 6 "In Bau" closed, 7 "Störung" hold. Only 1, 2 and 5 were seen in use. There's no word for wind.
- `operatingState` is 1 on every lift, also on the closed one: not used.
- Age: `lastUpdate`, shown on the page as "Zuletzt aktualisiert am". Local time without a zone. It stayed at 14:46:15 between 14:56 and 15:00, so it isn't the time of
  our request. When it moves by itself, and what the board does after closing time, wasn't seen. An unknown `type` answers with an empty list and the time of the request.
- Terms: robots.txt is open to everybody. The imprint (https://www.zauchensee.at/de/impressum-1.html) keeps the copyright of its own graphics and texts: "Eine Vervielfältigung oder
  Verwendung solcher Grafiken, Tondokumente, Videosequenzen und Texte in anderen elektronischen oder gedruckten Publikationen ist ohne ausdrückliche Zustimmung des
  Autors nicht gestattet." Nothing on automated reading was found in it. We have no agreement.

**The next mountain:** our map reaches over to the Shuttleberg with two lifts and two slopes. They come from Ski amadé's list
(https://www.skiamade.com/de/skigebiete/12-gipfel-skiregion/flachauwinkl-kleinarl/anlagen), with the ids and ways of ska-95848269aa, whose notes say more about it.

**Hours:** https://www.zauchensee.at/de/betriebs-und-oeffnungszeiten.html: daily 8:30 to 16:00, Gamskogelbahn I and Highliner I and II from 8:00. Season to 4 April 2027 in
Flachauwinkl and 11 April in Zauchensee. The board gives its lifts' hours only up to 5 February ("Wintersaison 1"), so `until` is that day on purpose: **the hours need a look then**.

**Slopes others need:** the blue 9, 2, the 10 family slope, 14 and the red 6 hold stretches on our map that other slopes need. When the board has one of them closed and a slope that
needs it open, `read()` makes that "closed" `unknown` (`NEEDED_BY`). On 2026-12-28 this changed nothing.

**Compared on 2026-12-28 around 15:00:** all 43 rows with the page in a browser (only its own site loaded), word by word: the same. Ski amadé's list has the same statuses too.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-28 | www.zauchensee.at, its own board | Works, see Source | in use |
| 2026-12-28 | skiamade.com, facilities of Zauchensee-Flachauwinkl | Works, same statuses, no time and no slope 9 in red | if the first one goes away |
| 2026-12-28 | snow-space.com/offenelifte, its tab for Zauchensee | Has slopes 2, 2 Mitte and 9 twice, open and closed. No time | not needed |
| 2026-12-28 | winter.intermaps.com, the piste map inside the operator's page | Closed to robots, by the notes of ska-ebc3833ff7. Not opened | if robots.txt changes |

## Matched by hand
Same number, name and colour or type, only written differently ("8er", "10er", "ÜL", "6 SB", "Weltcupstrecke", our f numbers): not listed. No drawn piste map could be opened,
so lengths and places are from OpenStreetMap.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 13 Kogelalmlift, 14 Highliner II | the same names, without a number | Name and type (drag lift; chairlift for six) |
| 12 Kogelalm, 13 Kogelalm (red) | 12 Kogelalm; 13 Kogelalm, both red ways | Number and colour. The board has their lengths (650 m, 550 m) the other way round from Ski amadé (550 m, 650 m), and ours fit Ski amadé: 508 m and 598 m |
| 13 Kogelalm (blue) | 13 Kogelalm, blue | Number and colour; 500 m and 470 m |
| 9, 14 in two colours | the ways of that number in that colour | Number and colour |
| 3 Skiroute Gamskogel Ost | no name, 320164815, 320164865, 320164816 | Ungroomed, 1500 m and 1562 m. It leaves the blue 9 below the top of Schwarzwandbahn, as Ski amadé's freeride page describes it |

Short pieces that several slopes or lifts need are left out on purpose, also where they carry one slope's name: from the tops of Rosskopfbahn, Highliner II, Unterbergbahn I
and Gamskogelbahn I and II, and the last metres to Gamskogelbahn I, Tauernkarbahn, Unterbergbahn I and Seekarlift.

## Closed for good
None on our list.

## Not matched
- 16 Weltcupexpress: not on our map, only the way over to it.
- Zauberteppich Kinderland: not on our map. Ours there is the drag lift, 11.
- 1 Skiroute Flachauwinkl, 2 Skiroute Rosskopf, 4 Skiroute Panoramahang: no ungroomed way of ours in the right place and length.

Ours without a row on their board: the practice slopes at Kinderland and See, the link to the top of Seekarlift, Oberzauchensee, the touring routes. Family Run Sunshine is left out
for the reason in ska-95848269aa's notes.
