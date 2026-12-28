# Großarltal-Dorfgastein (ska-fc89413ef2)

**State:** working since 2026-12-27, from the tourist office's page.
**Operator:** two lift companies share the ski area: Großarler Bergbahnen GmbH & Co KG (Großarl, lifts 51 to 63) and Dorfgasteiner Bergbahnen AG
(Dorfgastein, lifts 36 to 44). The tourist office's imprint names the Großarl one, the Dorfgastein one signs its own pages on www.gastein.com.
**Source:** https://www.grossarltal.info/de/winter/skiurlaub/aktueller-lift-pistenstatus.html, official: Tourismusverband Großarltal, a public body.
Both sides are on it, by name: 17 lifts and 37 slopes, in the plain HTML.
- We read the data the page is built from (`allFacilities`, in its scripts), not the drawn list: it has the operator's numbers, and two lifts are both called "Kreuzkogel".
- Codes, from the page's own word list: 1 Geöffnet = open; 2 Geschlossen, 3 Gesperrt, 6 In Bau = closed; 7 Störung = hold; 0 Kein Status, 4 Teilgeöffnet,
  5 In Vorbereitung and anything else = unknown. Only 1 and 2 were seen in use.
- Age: `lastUpdate`, Austrian time without a zone; the page shows it too ("Zuletzt aktualisiert am"). It isn't the time of our request: it stayed at 16:45:28 from
  17:19 to 17:23. Whether somebody's change or a timer sets it isn't known yet.
- Terms: robots.txt allows everything. The imprint (https://www.grossarltal.info/de/impressum.html) says nothing about reading or reusing the statuses. We have no agreement.
- Left out, as they aren't slopes: Kinderareal Funslope, Snowpark Großarltal, WISBI (a timed race).
- Not covered: D1b and D2a. The Großarl company lists D2a (Schuhflickerpiste), this page doesn't.

**Evenings.** At 16:45, after the last lift, Dorfgastein was all closed but Großarl still had 8 lifts and 13 slopes open. Our server takes an "open" said after closing time for an
evening session once half of the lifts are closed, which would be wrong here. So `read()` makes an "open" `unknown` when the list's time is after the lifts' last closing time.
A real evening session (Dorfgastein announces one for 30 December, 18:00 to 20:00) shows as unknown.

**Hours:** each lift's own, from the same list; season 4 December 2026 to 4 April 2027, from the same page. On 24 December the lifts stop at 14:00, which `hours` can't say.

**Compared on 2026-12-27, 17:23:** all 54 with the page in a browser: the same, apart from the evening rule. With the page's time set back to 14:45 in a test, that rule stays out
and all 54 come out as the page draws them. **Compared on 2026-12-28 at 9:31, on a running day:** the same as the lift company's list on skigastein.com for every lift and slope on both. The list's time was 8:00.
The Großarl company's list, from about 15:00 that day, had the same open and closed on the Großarl side. It had Dorfgastein open except D6 and D8, so that side's closing in the
evening is a real change on our page.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-27 | grossarltal.info, the tourist office | Works, see Source | in use |
| 2026-12-27 | www.grossarler-bergbahnen.at/en/service/live-info/, the Großarl lift company | Plain HTML, both sides, by name, also D2a. But "last updated daily at approximately 3 p.m.": too old for the day | if the first one goes away, or if it's updated more often |
| 2026-12-27 | www.skigastein.com/lifte-pisten-winter/, the block `resort-DG` (see ska-8ebbe708c3) | The same statuses at 17:19, but no time, and no D1a | second choice |
| 2026-12-27 | www.gastein.com/dorfgasteiner-bergbahnen/lifte-pisten/, the Dorfgastein lift company | The same list as skigastein.com, for the whole valley. No time seen | only if the others go away |
| 2026-12-27 | www.skiamade.com, facilities of Großarltal | Opens with totals only; its pages per mountain weren't opened | only if the others go away |
| 2026-12-27 | The town halls (www.grossarl.gv.at, www.dorfgastein.gv.at) | Addresses guessed, no answer from here. Not needed | no |

## Matched by hand
Slopes with the same number and name aren't listed, also when we have them in several pieces (1a, 3a, D2).

| Theirs | Ours | How we know |
| --- | --- | --- |
| Kieserlbahn I, II | 61 and 62 10er Kieserlbahn I, II | Name and section, both gondolas. Their data calls the first one 53, its number elsewhere is 61 |
| Panoramabahn I, II | 51 6er Panoramabahn Großarltal I, II | Name and section, both gondolas. Ours has 51 on both |
| Harbach | 54 6er Harbachbahn | Number, name, chairlift for six |
| 55 Kreuzkogel | 55 Doppelsessellift Kreuzkogel | Number, name, chairlift for two |
| 57 Kreuzkogel | 6er Kreuzkogelbahn | Name, chairlift for six |
| Übungslift Fischbacher | Tellerlift Fischbacherwiese (2 pieces) | Name, a drag lift, on the slope of that name |
| 63 Stricklift Harbachgraben | Seillift Harbachgraben | Name, a rope tow |
| Kühageralm | Kühhageralm | Name, chairlift for four |
| Rauchleiten (lift) | Übungslift Rauchleit'n | Name, a drag lift, on slope D12 |
| 6 RSL Harbach, 6a RSL Hedegg | 6 Harbach, 6a Hedegg | Number, name, colour |
| 8 Sennleiten 1+2 | 8 Sennleitn 1+2 | Number, name, colour |
| 3b Familien | also a piece with only "3b" | Number, colour, and it joins 3b |
| 11 Roslehenalm | also the pieces without a number, and one called "11" | Name or number, colour, and end to end they make one run from the top of the Kieserlbahn |
| Fischbacherwiese | all four pieces, also the "novice" ones | Name, and they join |
| D1c Wengerhochalmbahn - Mittelstation | also Mittelstation Wengerhochalmbahn | Both names, colour, and it lies in D1c |
| D3b Kühhageralm | D3b Kühhager | Number, name, colour |
| D5 Gruberwald | D5 Gruberwaldweg | Number, name, colour. D8, also "Gruberwaldweg", is another one, easy |
| D7a Familienabfahrt Kristall | also the pieces without a number | Name, colour, and they join D7a |
| D9 Buckelpiste | also a piece without a number | Name, colour, and it lies at D6 as D9 does |
| D11 Gratabfahrt | also "11 Gratabfahrt", 19 m | Name, colour, and it joins D11 |
| D12 Rauchleiten | D12 Rauchleit'n | Number, name, colour |

## Not matched
Theirs: 12 Skiroute Kreuzkogel, a ski route that isn't on our map.

Ours that stay without a status:
- D1b, D2a: not on the board. D1a Verbindungsweg: it has D1a's number but another name, and leads to D2, so a closed D1a mustn't close it.
- 58 4er Sonnenbahn: on none of the lists. Perhaps it's gone; we found nothing that says so.
- The carpet Alm Express, Heimalm (not groomed), "Skiweg" without a number (400 m between 1 and 4), Unterbergstraße, Bergstraße and our nameless pieces: not on the board.
