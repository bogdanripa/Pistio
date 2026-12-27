# Graukogel (ska-44685c4951)

**State:** working since 2026-12-27, from the operator's own page. The Graukogel's lifts don't run this winter or the next two (see below).
**Operator:** Gasteiner Bergbahnen AG, Bad Hofgastein, www.skigastein.com. Its list has both Graukogel lifts, with the heights on our map.
**Source:** https://www.skigastein.com/lifte-pisten-winter/, official: one page for the whole valley, in plain HTML (1.2 MB). The Graukogel is the block with the
class `resort-GK`: 2 lifts, and a slope table that's there but empty. Our map also holds the foot of the Stubnerkogel across the valley, so
Stubnerkogelbahn I, Buchebenlift, B13 and B14 are read from `resort-SAS`, the block of ska-8ebbe708c3, whose notes say more about the page.
- Second request: https://srm-reports.intermaps.com/gastein_winter?lang=de, the operator's "Ski Info Gastein" of the day. We read its line for the Stubnerkogel's area.
- Words: a mark with the class `openlifts` ("geöffnet") is open, `closedlifts` ("geschlossen") closed. Anything else is unknown.
- Age: neither page gives a time of change, so `updatedAt` is left out.
- Terms: robots.txt doesn't close these addresses; srm-reports has none. https://www.skigastein.com/impressum/, as quoted in the notes of ska-8ebbe708c3, allows
  personal use only. We have no agreement. **Non-commercial use only**
- Left out: ST2 and ST3, the routes for walking up the Graukogel on touring skis.

**The Graukogel's lifts stand still for three winters, 2026/27 to 2028/29.** The head of the Gasteiner Bergbahnen said so to 5min.at on 3 December 2026
(https://www.5min.at/salzburg/5202612031557/ehemaliges-wm-skigebiet-drei-winter-lang-zu-was-am-graukogel-jetzt-gilt/), also for days with enough snow. In summer they run.
It stays a mountain for ski touring, free, with one groomed way down. On 2026-12-27 the day's report called it "Skitourenberg Graukogel" and said its touring routes weren't
released, for lack of snow. The connector takes "closed" from the board, not from the news.

**When a lift's "open" isn't believed.** The page's lift marks can stay open on a closed day (notes of ska-8ebbe708c3). `read()` makes an "open" lift `unknown` when
no slope of its mountain is open, or when the report's line for the Stubnerkogel's area speaks of closed or stopped. As the Graukogel has no slopes on the list,
its lifts can't show as open at all until the operator lists some.

**Hours:** as in ska-8ebbe708c3, from the list's own column: 8:30 to 15:30, Buchebenlift 8:15 to 16:00. The list's 8:30 to 16:00 for the Graukogel's lifts is left out, as they
don't run. `until` is 31 January on purpose: **the hours need an update then**, to 16:00.

**Compared on 2026-12-27:** after closing time, with the page in a browser (its scripts off, as robots.txt closes them): both Graukogel lifts, B13 and B14
closed on both. Stubnerkogelbahn I and Buchebenlift are still open on the page and unknown here, by the rule above.
An open day was only tried by changing the saved page.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-27 | skigastein.com, the list, with the report of the day | Works, see Source. No statuses for the Graukogel's slopes | in use. For slopes: when the lifts run again, winter 2029/30 at the earliest |
| 2026-12-27 | www.gastein.com/lifte-pisten/, the tourist office | The same list: 2 lifts, an empty slope table for the Graukogel | when the lifts run again |
| 2026-12-27 | www.bad-gastein.at, the town hall | Its home page and menu have nothing on lifts or slopes | never |
| 2026-12-27 | www.skiamade.com, its "Open lifts" page for the Graukogel | Leads to the page for all of Gastein now | when the lifts run again |
| 2026-12-27 | www.bergfex.at | robots.txt names ClaudeBot (notes of ska-8ebbe708c3). Not opened | if robots.txt changes |

## Matched by hand
| Theirs | Ours | How we know |
| --- | --- | --- |
| 27 Graukogelbahn I | Graukogel I | Name, chairlift for two, and the same foot (1079 m) and climb (403 m) on OpenStreetMap |
| 28 Graukogelbahn II | Graukogel II | Name, and a chairlift for two |
| 24 Buchebenlift | Bucheben | As in ska-8ebbe708c3: name, chairlift for two, the same climb |

16 Stubnerkogelbahn I, B13 Buchebenabfahrt and B14 Almabfahrt have the same number and name on both sides, with the same ways as in ska-8ebbe708c3.

## Not matched
Nothing of theirs. Ours that stay without a status:
- The Graukogel's slopes: B1 Familien, B2 Standard, B3 Toni-Sailer-Strecke (also with Zirbenweg), B4 Heimalm, B5 Schachenbauer and the route R5. No source lists them. That
  their lifts are closed doesn't say a slope is: one is groomed for ski touring.
- Reichebenlift, ESL Bellevuealm, Übungslift Rossalm, Verbindungsweg and our nameless pieces: not on the list.
