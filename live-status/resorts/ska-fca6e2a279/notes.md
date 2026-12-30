# Val Gardena (ska-fca6e2a279)

**State:** working since 2026-12-30, from the valley's tourist office. Its own slopes and lifts are covered, and the lifts next door that reach
onto our map. Most slopes of Arabba, Corvara, Colfosco, Canazei and Campitello on our map aren't covered yet, see "Not matched".
**Operator:** several lift companies, together in Dolomiti Superski. DOLOMITES Val Gardena, the tourist office of Selva, S. Cristina and Ortisei, runs www.valgardena.it.
**Source:** official, two pages, statuses in the plain HTML. The Italian ones, because their names are closest to our map's.
- https://www.valgardena.it/it/vacanze-invernali-dolomiti/piste-e-impianti/impianti-aperti/ : the lifts of a large part of Dolomiti Superski (870 KB)
- https://www.valgardena.it/it/vacanze-invernali-dolomiti/piste-e-impianti/piste-aperte/ : the slopes of Val Gardena and Alpe di Siusi (280 KB)
- Words: "aperto" open, "chiuso" closed. No others seen; anything else is unknown.
- No time for the lists as a whole, so `updatedAt` is left out. Only the two Sellaronda rows have one: 2026-12-30 13:20, read a few minutes later, and
  2026-12-26 08:10. The count of open slopes does change: search engines hold older copies with "0 of 189".
- We read all of Val Gardena's parts, and by number or name only the rows of Alpe di Siusi, Belvedere, Col Rodella, Corvara, Colfosco and Arabba that are on our map.
  Ski buses and cross-country trails are left out.
- Lift ids are number and name, slope ids name and colour: if they rename one, its match is lost. "Val Setus" and "Dantercepies-collegamento" are twice on the list in
  the same colour: one item each, unknown while the two differ.
- `hours` are those printed on the page on 2026-12-30; Plan da Tieja has none there ("00:00 - 00:00") and gets the usual ones. They end on 2027-02-28,
  because lifts may open earlier in spring: copy them again then. The season runs to 2027-04-04, some lifts stop sooner.
- Not seen yet: how the page looks in the evening, and a day with closures in Val Gardena.
- Terms (https://www.valgardena.it/en/legal-info/): the site's content "my not be copied for commercial use or distrubition, nor may these objects be modified or
  reposted to other sites" (their spelling). Nothing seen there about robots; robots.txt leaves these pages open. **Non-commercial use only**

Checked on 2026-12-30 around 13:30 local time: all 222 items have the status that the page shows in the browser, and all were open. The Seiser Alm tourist office
(www.seiseralm.it) said the same at that time by its totals: slopes 65 of 65 and 178 of 178, winter lifts 24 of 24 and 57 of 57. It may get them from the same place.
"Closed" was tried by changing the saved page, as no lift or slope we read was closed.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-30 | www.valgardena.it | Works, see above | |
| 2026-12-30 | www.seiseralm.it, winter lifts and ski slopes pages | Plain HTML, status as an icon (`status-open`, `status-close`), same lists with slope numbers for Alpe di Siusi. robots.txt open. The spare | if valgardena.it breaks |
| 2026-12-30 | www.dolomitisuperski.com | "Sorry, you have been blocked" | never by us |
| 2026-12-30 | www.val-gardena.com | "Just a moment" page, already on robots.txt | never by us |
| 2026-12-30 | www.snow-online.com, www.skiresort.info | Blocked | never by us |
| 2026-12-30 | www.bergfex.com | robots.txt closes it to ClaudeBot; not opened | never by us |

## Matched by hand
Places are from OpenStreetMap's coordinates: which lift stations a way starts and ends at.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 40 Dantercepies II | 30 Dantercëpies II | name and gondola; ours has the first section's number |
| 47 Plan de Gralba | 47 Senoner | number, drag lift, at Plan de Gralba |
| 48 Piz Seteur/Sole | 48 Sole | number, name, chairlift for 4 |
| 15 S. Cristina - Monte Pana | 15 Santa Cristina - Monte Pana | number, name, chairlift |
| 23 Mont de Seura | 23 Monte Seura | number, name, chairlift for 4 with a bubble |
| 81 Catores Martin | 81 Catores | number, name, chairlift for 2 |
| 11 Gherdeina Ronda | 11 Gherdënia Ronda Express - Gardena Ronda Express | number, underground railway |
| 1 Ortisei - Alpe di Siusi | 1 Mont Sëuc | number, gondola from Ortisei to Alpe di Siusi |
| 59 Al Sole | 59 Zur Sonne - Al Sole | number, name, chairlift |
| 103 Passo Pordoi - Sass Pordoi | 103 Sass Pordoi | number, cable car |
| 153 Norei - Cinque Dita | 153 Norei - 5 Dita | number, name, chairlift |
| 155 Pradel - Salei | 155 Pradel - Rodella | number, gondola, from Pradel |
| 151 Salei - Rodella | 151 Salei | number, chairlift for 4 |
| 126 Fodom, 127 Alpenrose, 5 Burz, 7 Campolongo | 126 Fodom (Vauz - Pordoi), 127 Alpenrose (Vauz - La Viza), 05 Arabba - Monte Burz, 07 Campolongo - Bec de Roces | number, name, type |
| Dantercepies, Sef, Piz Sella 5, Mezdì (each in two colours) | the ways of the same colour | name and colour |
| Paprica | Paprika (48752533) | name, black. The red Paprika (1231665959) isn't on their list |
| Paprika - Comici1 | Paprika - Comici I | name, red |
| Sole/Piz Seteur | Sole | name, blue, along that chairlift |
| Piz Seteur - Gran Paradiso | Piz Secteur - Gran Paradiso | name but for a letter, red, from the top of Piz Seteur |
| Pista di collegamento Gran Paradiso - Sotsasslong | Gran Paradiso - Sotsaslong | name, and it joins those two lifts; blue on our map, red on theirs |
| Saslong | Saslong, Saslong A | black, and the only one beside their Saslong B |
| Rodella | Rodella, 12 Rodella | name, red, from Col Rodella to the Pradel gondola |
| La Ria | La Ria, 3 La Ria | name, black, both above Risaccia |
| Pilat | 85 Pilat, Pilat | name, red, one line |
| Direttissima | 86 Pilat Direttissima, 86 Pilat Diretissima | name, black, beside Pilat |
| Monte Fermeda - Stazione a Monte Seceda | Monte Fermeda | red, from the Fermeda chairlift to the Seceda cable car's top |
| Furdenan - Palmer, Palmer - Furdenan | the same names | told apart by where they start |
| Ciampinoi - Piza Pranseies | the same name | starts at the Ciampinoi gondola, ends at Piza Pranseies |
| Floralpina 27, Floralpina 28 | 27 Floralpina 1, 28 Floralpina 2 | number, name, colour |
| Funivia Ortisei - Mezdí, Mezdì - Cabinovia Ortisei | 36 and 41 with those names | name, and direction |

Left out on purpose, because another slope needs the same piece:
- The last 185 m of Costabella (690233348): Dantercepies ends on it.
- Two pieces of Colraiser - Fermeda (30213203, 1483653801): the way to Gran Pela and Pitla Pela, and the last metres of Fermeda 1.
- The lower part of Città dei Sassi (476055686, 476055687): Martinelli ends on it. Its link to Gran Paradiso (852016326) may be another of their slopes.
- The last 140 m of Pilat (1417550132), shared with the link from Furdenan, and 32 m at the top of Mezdì (1257998132), where several slopes start.

## Closed for good
None on our list.

## Not matched
- Lifts: 40 Mickey Mouse (a moving carpet there; ours, number 54, is a rope tow, and there are carpets without a name beside it), 4 Resciesa (a funicular that isn't on our map as a lift).
- Slopes without that name on our map: Val, Val Setus - Cir, Passo Sella, Sasso Levante, Daniela, Collegamento Ortisei, Collegamento Saslong - Sochers,
  Collegamento Freina - Costabella, collegamento - risaccia dantercepies, Collegamento Gran Paradiso - Città dei Sassi, Piz Seteur-Plan de Gralba,
  Ciampinoi 5 - variante, Verbindung Florian - Floralpina, Mezdí - Leo Demetz, Floralpina - Punta d`Oro.
- Piza Pranseies - Ciampinoi: ours goes the other way. Gran Paradiso - Piz Seteur: blue there, red and black on our map.
  Dantercepies-collegamento: two red ones on their list, one red and one blue "Variante" on ours.
- Ours without a source: 46 Piz Seteur 2 isn't on their list of lifts. The slopes around Arabba, Passo Pordoi, Campolongo, Corvara, Colfosco and Pian Frataces
  aren't on their list of slopes. The tourist offices of those valleys were not looked at yet: that's the next step.
- The Forcella del Sassolungo gondola only runs in summer (OpenStreetMap).
