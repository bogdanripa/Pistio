# Clăbucet, Predeal (ska-4a96473355)

**State:** working, slopes only, since 2026-12-25. No source for the lifts.
**Operator:** Genetrix SA, teleferic.ro (@telefericprahova). Its site has the timetable and prices of the chairlift and drag lift in
Predeal, and a piste map with the same slopes as ours. It also runs the cable cars of Bușteni.
**Source:** https://www.teleferic.ro/starea-partiilor/, official: 5 slopes, open or closed. The table is drawn by a script, but its data is
  JSON in the page's plain HTML (hidden field `table_1_data`).
- What we read: the same page's JSON version, https://www.teleferic.ro/wp-json/wp/v2/pages/5211, open and named in the page's own `Link`
  header. The full page is 143 KB and stalled in 5 of 9 plain requests, with any headers, too slow for the server's 20 seconds. The JSON is 7 KB
  and took 2 to 5 seconds. Its `modified_gmt` is from 2023, when the page was made, not when the table changed.
- If it fails with `timeout`, the site is slow, not refusing us. It never gave a browser check or an error.
- Words, in FUNCTIUNE: `DESCHISA` is open, `INCHISA` closed, anything else unknown. An open slope with "partial" in STARE PARTIE would be
  unknown (a precaution, not seen).
- Age: the page says it's updated "în fiecare zi la ora 9:00 dimineața" (daily at 9:00), but gives no date of the last change, so `updatedAt`
  is left out. We can't tell a board that didn't change from one nobody looked at. A slope closed during the day may show only the next morning.
- Doesn't cover: the lifts. The chairlift can stop for weather and this board won't say so.
- Hours: from /program/, valid 25 December 2026 to 10 January 2027. Chairlift 9:00 to 16:30; drag lift 8:30 to 19:00 (23 December to 9
  January). `hours` has the chairlift's, so an open Clăbucet Sosire shows as not known from 16:30, though the drag lift there runs until 19:00.
  On 25 December and 1 January the first ride is at 10:30. **After 10 January, read /program/ again** and set the new hours and date.
- robots.txt closes only /wp-admin/. Terms (https://www.teleferic.ro/termeni-si-conditii/, 5.2 and 5.4): content may be copied and used
  only "in scopuri personale sau non-comerciale", other use needs "acordul scris expres" (written consent). We have none. **Non-commercial use only**: fine while Pistio is free. Nothing
  about automated reading.

**Compared on 2026-12-25, 11:36:** all 5 are the same in the HTML and on the page in the browser: Clabucet Sosire open, the other 4 closed.
The JSON version gave the same at 11:42. zapada.ro noted the same from this board on 21 December. No independent source for today was found.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-25 | https://www.teleferic.ro/starea-partiilor/ | Has everything, but often stalls | only if the JSON goes away |
| 2026-12-25 | Its JSON version | Works, see Source | in use |
| 2026-12-25 | teleferic.ro /program/ and the home page | Timetable and notices, no status per lift | never |
| 2026-12-25 | https://www.infoalpin.ro/starea-partiilor/predeal/ | Third party. Lists both lifts (Telescaun Clabucet, Teleschi Predeal) but said 0 of 5 slopes and 0 of 2 lifts, while the total on the same page and its feed said 2 of 7. So its list was wrong or old | only for the lifts, if its list and total agree |
| 2026-12-25 | https://zapada.ro/statiune/predeal/ | Last status from 21 December, typed in from teleferic.ro | never |
| 2026-12-27 | brasovtourism.app, the county's tourism app, for the lifts | Its Predeal status page is from 21 March 2022 | only if it's dated this winter |
| 2026-12-27 | The town hall's or tourist office's own site | Three searches showed no status page of theirs. Their sites themselves weren't gone through | next time this resort is looked at |
| 2026-12-25 | News sites | Free text, some days | never: not a live source |

undeschiem.ro wasn't asked: it gave its browser check on earlier runs for Sinaia and Poiana Brașov.

## Matched by hand
The numbers are the same on the board and on the operator's piste map (https://www.teleferic.ro/harta-partiilor-predeal/), which shows where each runs.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 1 Clabucet Superior | Clăbucet (osm-way-23853618, osm-way-23853621) | Slope 1 on their map is "Clabucet", medium, from the top of the chairlift to the top of the drag lift, as ours |
| 2 Sub Teleferic | Sub telescaun (osm-way-23853704) | The only difficult one on both, and it runs under the chairlift on both |
| 4 Clabucet Varianta | Clăbucet Variantă (osm-way-309728564) | Same name, and the same side of the drag lift. The board says medium, their map and ours easy |
| 5 Cocosul | all four ways of Cocoșul | Same name, each piece continues the last, together 2.3 km (theirs 2,250 m), on the same side of the chairlift |

On our map Sub telescaun starts 267 m below the top, at the end of osm-way-23853621. If Superior is closed while Sub Teleferic is open, that
shared top piece is left out too.

## Closed for good
None.

## Not matched
- Theirs: none.
- Ours: the lower Clăbucet branch to the chairlift's bottom station (osm-way-309728565, 263 m). Their map draws it as part of slope 1, but the
  board says "Superior" (upper), and it leaves from Clăbucet Sosire, which can be open without the upper part. Left out rather than closed wrongly.
- Ours: Telescaun, Teleschi and the unnamed drag lift (osm-way-309728562). The board has no lifts.
