# Alta Badia (ska-04d84a3789)

**State:** working since 2026-12-30. Alta Badia's own lifts and slopes are covered, and the neighbours' lifts that reach onto our map. The neighbours' slopes
aren't, see "Not matched".
**Operator:** several lift companies, together in Dolomiti Superski. Alta Badia Brand, the valley's tourist office, runs www.altabadia.org.
**Source:** official, two sites, statuses in the plain HTML.
- https://www.altabadia.org/it/mappa-piste-alta-badia/impianti-alta-badia : 54 lifts, 101 slopes and a total of open lifts. The page holds the first 12 of each
  list, and its "Carica di più" button asks for 12 more at a time (a POST to an address that's in the page). An icon is the status: `checked-circle` open, `not-checked-circle` closed. No others seen.
- https://www.valgardena.it/it/vacanze-invernali-dolomiti/piste-e-impianti/impianti-aperti/ : the neighbour valley's tourist office lists all of Alta Badia's lifts too, with the same names and numbers,
  and those of Arabba, Marmolada and Val Gardena. "aperto" open, "chiuso" closed, anything else unknown.
- Why two: the server may make 10 requests per check, and altabadia.org's lists alone take 13. All the slopes (9) and the neighbour's lift page (1) are exactly 10.
- So the lifts are checked against altabadia.org each time: its first 12 lifts win over the neighbour's word, and when its total ("53 / 53", all but Lagazuoi) is
  lower than the number of those lifts the neighbour calls open, the other lifts' "open" becomes unknown. The Lagazuoi cable car comes from altabadia.org itself.
- If the slope list grows past 108, the last ones are left out, as there's no request left for them.
- Neither page gives a time, so `updatedAt` is left out.
- The board has no number for the parts of a slope: a slope's id is its name and difficulty, a lift's its number and name. If they rename one, its match is lost.
- `hours` are those printed on the two pages on 2026-12-30. The season runs to 2027-04-04, but lifts may keep other hours in spring, so they end on 2027-02-28: copy them again then.
- Terms (https://www.altabadia.org/it/impressum): texts and pictures are the property of Alta Badia Brand. Nothing about robots; robots.txt leaves the page open.
  valgardena.it's content "my not be copied for commercial use" (their spelling), and its robots.txt leaves the page open. **Non-commercial use only**

Checked on 2026-12-30 around 13:35 local time: all 54 lifts and 101 slopes have the status that altabadia.org shows in the browser with every row loaded. All lifts were open and 8 slopes
closed. A closed lift, an unknown word and a total that disagrees were tried by changing the saved pages. Not seen yet: how the pages look in the evening or in a storm.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-30 | www.altabadia.org and www.valgardena.it | Work, see above | |
| 2026-12-30 | www.dolomitisuperski.com | Not opened: it blocked us on the same day, in the run for Val Gardena | never by us |

## Matched by hand
"Map" is the resort's piste map 2025-2026, a PDF on the same page. Places are from OpenStreetMap's coordinates.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 40 Dantercepies II | 30 Dantercëpies II | name and gondola; ours has the first section's number |
| 47 Plan de Gralba | 47 Senoner | number, drag lift, at Plan de Gralba |
| 48 Piz Seteur/Sole | 48 Sole | number, name, chairlift |
| 155 Pradel - Salei | 155 Pradel - Rodella | number, gondola from Pradel |
| 126 Fodom, 127 Alpenrose, 5 Burz, 7 Campolongo | 126 Fodom (Vauz - Pordoi), 127 Alpenrose (Vauz - La Viza), 05 Arabba - Monte Burz, 07 Campolongo - Bec de Roces | number, name, type |
| 24 Cherz 1, 31 Cherz 2 | 31 Cherz I, 24 Cherz II | name and seats: 1 has 4, 2 has 2. The board swaps the numbers; the map has them as we do |
| 41 Malga - Serauta | 41 Malga Ciapela-Coston d'Antermoja and 42 Coston d'Antermoja - Serauta | number, and the two sections together go from Malga Ciapela to Serauta |
| 43 Serauta- P.Rocca | 43 Serauta - Punta Rocca | number, name |
| Arlara | 5 Arlara 1 | number, name, colour |
| Boé | 1 Boè (24310390) | number, name, red, from Costoratta's top to Corvara |
| Boé variante | 1A Crep de Mont - Boè | number, colour, and its place on the map |
| Col Alt - Braia Fraida | also "Col Alta - Braia Fraida" | name but for a letter, and it's the lower half |
| Seggiovia Pralongiá (Rif. Punta Trieste - Rif. La Marmotta) | 21B Seggiovia Pralongiá | number, name, blue, starts at Punta Trieste |
| Bamby | 16A Bamby 1 | number, red, beside 16B Bamby 2 |
| Pista di collegamento Bamby - Altin | 24 Bamby | number, blue, from Bamby to the Altin slope |
| La Brancia - n.15 | 15A La Brancia 15 | number, name, colour |
| Braia Fraida intermedia - Roby | 20 (95083109) | number, and it starts at Braia Fraida's middle station |
| Sponata | 27 Sponata and 24 Sponata | name, red, one line down to the Sponata chairlift |
| Pralongiá - San Cassiano | 9B Piz Sorega B - Armentarola (48800393) | starts at Pralongiá and goes down to the San Cassiano slope: 9A on the map, blue |
| Piz Sorega B - Armentarola | the other piece with that name (923054907) | name, and it goes from Piz Sorega B to the Armentarola lift |
| Baby La Crusc | 51 | number, blue, beside the Baby La Crusc lift |
| La Crusc 1, La Crusc 1 variante | 52 La Crusc, 52A La Crusc | number, colour, from the top of La Crusc 1 |
| Colfosco 2 | 45 Colfosco 2, Colfosco 2 | name, blue. Theirs is 46; the map has 45 on its upper part and 46 on the lower |
| Colfosco 1, Col Pradat, Variante Col Pradat, Stella Alpina, Gran Risa | also our outlines with the same name and no number | name, colour, same place |
| Sodlisia - Frara | 36A Collegamento Sodlisia - Frara | number, name |
| Frara | 40 Frara, the blue pieces | number, name, colour |
| Frara - Sodlisia | 40A Frara Sodlisia | name, blue, from the Frara slope to the Sodlisia slope |
| Frara variante dx | 40A Frara Variante | number, name |
| Frara - Val Setus | Frara - Val Setus | name, red |
| Gardena | also 41 Val Setus - Plans | number, red, the outline of the same slope |
| Pezzei | also "36 Sodlisia" (444543395) | runs beside the Pezzei lift from top to bottom, as long as the lift |
| La Vizza | 32 La Vizza, both | number, name; one is the outline of the other |

Left out on purpose, because other slopes or lifts need the same short piece:
- 1504498354, 34 m to the Pralongiá II chairlift: it's named after Punta Trieste - La Baita, which was closed on a day the lift ran.
- The first 550 m of Boé (42217193) and the 154 m of Boé - Campolongo at the gondola's top; the last 209 m of Boé to its base (923006217, 30074423) and the 55 m from Borest (1110233869).
- 32151010 to the Costes da l'Ega chairlift, 923054903 at Lagazuoi's top, 923054909 at La Brancia's, 208446675 and 1505386325 at both ends of Ciampai, 1149728052 at
  Campolongo, 327245145 to the Sodlisia chairlift, 1109078263 at the top of Frara, 1596818938 at the top of Col Pradat.

## Closed for good
None on our list.

## Not matched
- Lift: 10 Codes, a short drag lift at Piz Sorega that isn't on our map.
- 30 Codes, Bordercross La Para, Val Setus - Cir: no such name on our map.
- Col Alt 5: ours near it is Arlara, which has its own row.
- 21B P.ta Trieste - Rif. Marmotta: red on their list, and our only 21B there is blue and has its own row.
- 35 Crep de Munt - Boé: the name of our 1A, but 35 isn't there on the map, and 1A is Boé variante on their list.
- 35 Borest - Costes da l'Ega, 35 Collegamento Capanna Nera, 25 Boé - Costes da l'Ega: short links in Corvara. Ours there have no number, or another name.
- 51 Baby La Crusc - La Crusc 1, 52 La Crusc 1 - Baby La Crusc: links between two lifts that start side by side; ours beside them has its own row.
- 33 Incisa: that number is "Forcella Incisia" on our map, and "Incisa" is number 21. The two signs point at different slopes.
- Ours without a row: the red 40 Frara (145024395), Gardenaccia nera, Skilift Armentarola, Collegamento Pralongià II - Pralongià I.
- The neighbours' slopes on our map (Arabba, Marmolada, Val Gardena, Passo Pordoi) and the lifts and slopes of Cinque Torri, Col Gallina, Falzarego and Monte Civetta: not on
  these two pages, and there's no request left for more.
