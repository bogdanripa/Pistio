# Shuttleberg Flachauwinkl-Kleinarl (ska-95848269aa)

**State:** working since 2026-12-28, from the ski pass alliance's official list.
**Operator:** SHUTTLEBERG GmbH & Co KG, Flachau: it signs the imprint of www.shuttleberg.com, and its lifts have the names, seats and places of ours.
It's a part of Ski amadé, whose list has all its lifts and slopes by name.
**Source:** https://www.skiamade.com/de/skigebiete/12-gipfel-skiregion/flachauwinkl-kleinarl/anlagen, official: Ski amadé GmbH, Radstadt. 12 lifts and 24 slopes.
- The page asks for its two tables as JSON with the HTML in it: the same address with `?facility-switch=lifts&ajax=1` or `slope`, and the header
  `x-requested-with: XMLHttpRequest`. Without the header it always answers with the whole page and the lifts. No key.
- We read the German one: the English one leaves several names empty (Lumberjack, Powder Piste, Speed Course).
- Words, from its legend: `opened` ("geöffnet") is open, `closed` ("geschlossen") closed, `preparation` ("in Vorbereitung") unknown: it doesn't say if it opens today.
  `preparation` wasn't seen in use. There's no sign for wind.
- Left out, as they aren't slopes: huts and viewpoints (`others`), the park's lines (`snowpark`), the routes for walking up (`pistentouren`), the Speed Course (`rennstrecke`).
- Age: the page gives no time, so `updatedAt` is left out.
- Terms: robots.txt is open to everybody. The legal notice says "All content, text and graphics are the property of Ski amadé, all rights reserved"
  (https://www.skiamade.com/en/legal-notice). Nothing on automated reading was found in it. We have no agreement.

**The next mountains:** our map reaches over to Top Liner with two slopes (Wagrain) and Highliner I with two (Zauchensee). They come from
https://www.snow-space.com/offenelifte, with the ids and ways of ska-ebc3833ff7, whose notes say more about that page.

**Hours:** https://www.shuttleberg.com/de/info-service/oeffnungszeiten/: Sunshine Shuttle from 8:30, the other lifts from 8:45, up until 16:00, last day 4 April 2027, and from
February 15 minutes longer. `until` is 31 January on purpose: **the hours need an update then**. The list has 08:45 - 16:00 for most lifts. Top Liner and Highliner I
have the hours the neighbour's connector uses.

**Compared on 2026-12-28 around 14:29:** all 36 rows with the page in a browser (only its own site loaded): the same. The 12 lifts also have the same status on
snow-space.com. What the list does after closing time wasn't seen.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-28 | skiamade.com, the Shuttleberg's list | Works, see Source | in use |
| 2026-12-28 | snow-space.com/offenelifte, its tab for the Shuttleberg | Not used for our own mountain: it has Bubble Piste and Family Run Champion twice, open and closed, and has the Kicker Line and Jib Park closed while Ski amadé has them open. The closed ones look like old rows. In use for the neighbours | if the source goes away |
| 2026-12-28 | www.shuttleberg.com, "Geöffnete Pisten & Lifte" | No statuses in the plain HTML: outside content behind a cookie question | not needed |

## Matched by hand
How we know: the operator's piste map, which is drawn to scale with north on top (https://www.shuttleberg.com/de/skigebiet/pistenplan/). We laid our ways over
it, fitted on 11 lift stations. Same name, only written differently ("6 SB", "4 SB", "Beginners Area", our f and k numbers), with the same type or colour: not listed. The others:

| Theirs | Ours | How we know |
| --- | --- | --- |
| Schüttalm Piste | k5 Fürstwand Piste | Red on the map, passes the Schüttalm hut; 1300 m and 1362 m |
| Lumberjack Piste | no name, 833630329 and its area | Red on the map, along the lower Lumberjack Shuttle. Their 2050 m is "Lumberjack" (1200 m) and the "Lumberjack Piste rot" of snow-space.com (850 m) together, and so are the heights (489 = 289 + 200). Ours is 847 m, so only the lower part |
| Family Run Champion | Family Run Kleinarl | Blue on the map, from the top of Champion Shuttle to its foot; 418 m and some 425 m of height |
| Family Piste rot | f3 Family Piste Steilhang | Red, along Family Shuttle; 1800 m and 1979 m |
| Family Piste blau | f3 Family Piste | Name, blue |
| Panorama Piste | f4 Absolut Panoramapiste | Name, blue; 800 m and 822 m |
| Absolut Piste | f4 Absolut Piste am Park, f4 Absolut Piste | Name, one red line on the map from the top to the foot of the lift |
| Family Trail | no name, 833630330 | Ungroomed, along Family Shuttle on the map; 1300 m and 1351 m |
| 14 Topliner - Mulde, 14 Kammabfahrt, 14 Steilhang Mulde, Highliner I Piste, Highliner I Skiweg | Top Liner, 24b, 24a, 15 Piste, 15 Schiweg (the end by the lift) | As in ska-ebc3833ff7 |

## Closed for good
None on our list.

## Not matched
- Lumberjack and Family Run Bubble: the red upper part of the first and the blue lower part of the second are one way on our map (32654088, "Family Run Kleinarl"),
  so either one closed would close the other. It needs a split on OpenStreetMap, where the slope along the Speed Course ends.
- Family Run Sunshine: closed on 2026-12-28. The first 142 m of our way are also how one gets from Sunshine Shuttle to the open Sunshine Piste. (ska-ebc3833ff7 does match it.)
- Family Run Powder: the first 388 m of our way also lead to Powder Piste. (ska-ebc3833ff7 does match it.)
- Förderband K Magic Carpet, Förderband F Magic Carpet, Fun Run: not on our map.
- Powder Trail, Absolut Trail, Black Trail, Fürstwand Trail: our ungroomed ways there have no names, and the lengths don't settle which is which.

Short pieces that several slopes need are left out on purpose, also where they carry one slope's name: by the tops of Bubble and Lumberjack Shuttle, by the foot of Powder
and Family Shuttle, and the link from Family Run Champion to Lumberjack Shuttle.
