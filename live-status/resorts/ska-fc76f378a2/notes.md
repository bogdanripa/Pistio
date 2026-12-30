# Zermatt - Breuil-Cervinia (ska-fc76f378a2)

**State:** working since 2026-12-30, from the two operators' own data.
**Operator:** Zermatt Bergbahnen AG (matterhornparadise.ch, its footer says so) in Switzerland, Cervino S.p.A. (cervinia.it, same) for Breuil-Cervinia and Valtournenche in Italy.
**Source:** https://www.cervinia.it/en/impianti, official, both sides on one page. Two requests:

- **Italy:** https://www.cervinia.it/smart-tv, the same board for big screens, plain HTML, and what that page itself reads every two minutes. One block per valley; we read Cervinia and
  Valtournenche, not Chamois and Torgnon (other mountains). Codes, from the page's script and legend: `O` open, `F` closed, `P` expected to open (`scheduled`), `H` and `HP` out of service (`hold`).
  On 2026-12-30 only `O` was there for Italy. No ids: ours are valley, type or colour, and name. The first row of each block is the valley as a whole and is left out.
  Its Zermatt block is **not** used: it said Furggsattel was open while Zermatt said closed.
- **Switzerland:** https://cervinia-api.devtherocks.it/it/wp-json/cervinia-skirama/v1/zermatt, which cervinia.it reads to correct that block. `quando` is when it was filled, `stati` has an id and a letter:
  `a` open, `p` scheduled, `c` closed, `f` out of service. The names of the ids come from the map on https://www.cervinia.it/en/skirama (`pagina-14.js`) and are in `connector.js`. If a winter brings
  new ids, look there. It also has what Zermatt's own list leaves out: the cable cars beside the gondolas, the glacier's ski tows and the slopes closed for the season, all `c` now.
- `p` on a lift after 10:00 is `hold`: every lift there starts by 09:30. Seen on 2026-12-30 at 13:20 on the Matterhorn Express above Furi, "in preparation" while Zermatt's notice said "Closure
  Matterhorn-Express Furi - Trockener Steg. Strong wind". The other lifts stopped by wind were plainly `c`.
- 29bis is in two halves on the board and one line on our map, slope 11 and slope 85 are two ids in the feed: joined, `unknown` while they differ.
- Age: `updatedAt` is `quando`, so when Cervinia's server last asked for Zermatt's data, not when a status last changed. The Italian board gives no time; it says "information is updated in real time"
  after 8:30 and is a forecast before. If `quando` is over half an hour old, the Swiss side is `unknown`, the same limit as the site's own.
- Robots and terms: cervinia.it and its data address have no robots.txt (404). matterhornparadise.ch's is open to all. Its legal notice
  (https://www.matterhornparadise.ch/en/legal-notice): "Duplication of this material, or parts thereof, in any written or electronic form is permitted only with a specific mention of Zermatt
  Bergbahnen AG." Nothing on automated reading there. cervinia.it links no terms for the use of the site, only credits, privacy and ticket rules. We have no agreement with either.

**Hours:** Italy: each lift's on cervinia.it, one set for the season. Zermatt: matterhornparadise.ch, per lift and date. Its lifts close later as the days get longer, so we have the latest of the closing times seen for
30 December, 15 February and 10 April (up to an hour late now). Lifts without hours have the usual 8:30 to 17:30. `until` is Valtournenche's last day, 25 April 2027.

**Compared on 2026-12-30, 13:20 to 13:27:** all 50 Swiss slopes and 23 lifts (without the railway) on matterhornparadise.ch have the same status as ours; there the three stopped sections of the Matterhorn Express
are "in preparation". Its lists for Cervinia and Valtournenche have every slope open, as ours. In a browser cervinia.it didn't draw its list, so that side was compared with its HTML. After closing time wasn't seen.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-30 | cervinia.it, smart-tv and the feed for Zermatt | Works, see Source | in use |
| 2026-12-30 | matterhornparadise.ch, `/en/facility-tab?tab=<id>&date=` with 3000416, 3000415, 3000412 (Zermatt), 3000414, 3000413 (Italy) | Works: JSON with HTML, ids, hours and a "last update" every few minutes. Leaves out many Italian lifts, the glacier's tows and what's closed for the season | if the feed goes away |
| 2026-12-30 | cervinia.it's `cervinia-impianti/v1/stato` | A picture of one or two pixels, a switch for the page's design, no statuses | never |
| 2026-12-30 | Tourist office, zermatt.swiss, snow report | Opens; its HTML has no lift or slope by name that we saw | not needed |
| 2026-12-30 | Town hall of Valtournenche | Connection reset, twice | not needed |

## Matched by hand
Same name and number, or same name and type of lift, only with a letter or an accent more: not listed. Positions are OpenStreetMap's, compared with cervinia.it's map.

| Theirs | Ours | How we know |
| --- | --- | --- |
| Breuil-Plan Maison (cable car), Breuil-Plan Maison (gondola) | B Plan Maison, A Plan Maison | Type of lift, both from Cervinia to Plan Maison |
| Goillet, Cielo Alto | Z Lago Goillet, Cieloalto | Name, chairlift |
| Tappeto Plan Maison, Tappeto Cretaz | Plan Maison, Cretaz | Magic carpets, name, by the stations of that name |
| Matterhorn Express, four sections | Matterhorn Express 1 to 4 | Gondolas, by their end stations: 1 Zermatt - Furi, 2 Furi - Schwarzsee, 3 Schwarzsee - Furgg, 4 Furgg - Trockener Steg |
| Furi - Riffelberg | Q Riffelberg-Express | Gondola, end stations |
| Trockener Steg - Klein Matterhorn | Trockener Steg - Matterhorn glacier paradise | Cable car, end stations |
| 3S Matterhorn Glacier Ride | Trockener Steg - Klein Matterhorn Glacier Ride | Gondola, name, end stations |
| Tuftern - Tufternkumme, Tufternkumme - Rothorn | Kumme, one way each | Gondola, end stations |
| Eja - Breitboden | C2 Findelbahn (Eja-Breitenboden) | Chairlift, end stations |
| Gobba di Rollin | X7 Plateau Breithorn | Ski tow from the Klein Matterhorn, ends on the Gobba di Rollin |
| 5 Plan Maison-Cervinia | 5 Plan Maison - Cervinia, only the part below the Pancheron lift | Number, blue; on their map it starts there |
| 5a | 5 Plan Maison-Cervinia, the part above | Blue; their map has "5a Plan Maison - Plan Torrette" from Plan Maison to the foot of Pancheron |
| 6 Plan Maison | 6.00 Plan Maison 1 | Name, blue; Zermatt's list has it as 6.00 |
| 6 Teodulo-Bontadini | 6 Plateau Rosa - Bontadini, from the Teodulo pass down | Number, red, position |
| 6a Plateau Rosà-Teodulo | 6 Plateau Rosa - Bontadini, above the pass | Red, position; Zermatt's list has it as 6a too |
| 3. Pre De Veau-Pirovano | 3.0 Plan Torrette-Pre de Veau, and the last part of 3 | Number, red; between the 3 and the start of 3.00 Pirovano |
| 46 Bontadini 2 | 46 Bontadini 2 and 46 Bontadini | Number, red; starts at the top of Bontadini, and both lists have one 46 |
| 7 Ventina-Cime Bianche Laghi | 7 Ventina Ghiacciaio | Number, red, ends at Cime Bianche Laghi. Their map calls the top part 7a, the board doesn't list it |
| 7 100 Fontaine | 7 Rientro 1 | Number, blue, down to the Salette station |
| 1 Reine Blanche Alta | 1 Reine Bianche | Number, red, from the Du Col lift |
| 1 Reine Blanche Media, 1 Reine Blanche Bassa | 1 Gran Pista di Valtournenche, above and below Becca d'Aran's foot | Number, red, position; Zermatt's list calls it "Raine Blanche - Pistone" |
| 8bis Salette | 8b Salette | Name, red |
| 29 Kelle Schwarz | 29a Kelle | Name, black |
| 85 Matterhorn Glacier Paradise | 85.1 Matterhorn Glacier Paradise | Name, red, position |
| 2a Riedweg | 2a Ried | Number, red; OpenStreetMap has Riedweg too |

## Not matched
Italy:
- "5", "6 Bassa", "Percorso Battuto Cime Biance Laghi", "Percorso Battuto Fornet": nothing says where they are.
- "16bis Cielo Alto-Cervinia": maybe our 17 Cieloalto-Cervinia, same name and colour as 16; the number doesn't fit.
- "70 Snowpark", "18 Parco Giochi": a park and a children's area. "Desert (magic carpet)": two carpets without a name near Salette.

Switzerland:
- "Leisee Shuttle": not on our map. "75 Verbindung Theodulsee": no slope of ours with that name or number.
- "80 Testa Grigia, tratto Teodulo": ours is under 80 as a whole.
- "6a Adlerpiste": ours is 6a Easy Run via Paradies, red and longer. Same number only.
- "3 Howette": our 3 Untere National is only the last 350 m to the funicular, which 2a Riedweg needs too: 3 was closed while 2a was open.
- The Gornergrat railway's four sections and Zermatt's snowpark are in the feed and left out: we have no lift or slope for them.

Ours without a status: the yellow freeride runs (16 to 18, 32 to 34, 43, 49, 58 to 60, 67, 68), which neither list names, and 86 Gobba di Rollin. The feed has more ids without a name.
Left out on purpose, as other slopes start there: the first 200 m of 6 below Plateau Rosa, shared with 80, the first 230 m of 5 at Plan Maison and the 120 m of 15 at the foot of Bec Carré.
Also our 54 Hörnli's red lower part, which doesn't join their black 54.
