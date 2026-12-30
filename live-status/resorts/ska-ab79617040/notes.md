# Arabba (ska-ab79617040)

**State:** working since 2026-12-30: Arabba with Porta Vescovo, Passo Campolongo, Passo Pordoi and the Marmolada, and what our map shows of the valleys next door.
**Operator:** several lift companies, together in Dolomiti Superski. Funivie Arabba (funiviearabba.it) presents Porta Vescovo, Arabba / Plan Boè and Padon as its ski area.
**Source:** two, both official, neither needs a key.
- Lifts: https://www.valgardena.it/it/vacanze-invernali-dolomiti/piste-e-impianti/impianti-aperti/ , the tourist office of Val Gardena. Its list has the lifts of
  the valleys around the Sella too, Arabba and Marmolada included. Same page, ids and ways as our Val Gardena connector.
  Words: "aperto" open, "chiuso" closed, anything else unknown. The list as a whole gives no time.
- Slopes: the Open Data Hub of South Tyrol, https://tourism.api.opendatahub.com/v1/ODHActivityPoi with `source=dss`: a public API with Dolomiti Superski's own data,
  licence CC0, licence holder dolomitisuperski.com (`LicenseInfo` in each record). `IsOpen` true is open, false closed, anything else unknown. Rows with `Active` false are left out.
  Also 13 lifts of Cortina and Civetta at the edge of our map, which the tourist office's list doesn't have.
- How fresh: each record of the hub has the time it last changed. Those times bunch at every second hour (lifts on the hour, slopes some 20 minutes past), the
  latest from the same day, 2026-12-30. So a slope that closes can stay "open" for up to about two hours. That's why the lifts come from the tourist office.
  No `updatedAt`: a record's time is its last change, not the last look at it.
- `hours`: from the tourist office's page and, for the 13 others, the hub's schedule, both on 2026-12-30. No hours seen for Averau and Croda Negra (usual ones used), and
  Fedare has only summer's. They end on 2027-02-28, because hours can change in spring: copy them again then. Arabba's season runs into April 2027.
- Slopes of the other valleys are read by id, from the list `NEXT_SLOPES`: only those on our map. Arabba's are all read.
- Terms of valgardena.it: see the Val Gardena notes (ska-fca6e2a279). **Non-commercial use only**. Its robots.txt leaves the page open. The hub's address has no robots.txt (404).

Checked on 2026-12-30, about 13:45 to 14:00 local time:
- Lifts: all 63 from the tourist office have the status that the page shows in the browser, all open.
- Slopes of Val di Fassa: the 14 we read against www.fassa.com, all the same, also the closed one (Il Muro).
- Slopes of Arabba: www.dolomitesonski.com showed the same three closed (Burz, Finau, Fodoma) and 36 of 39 open. It names the hub as its source, so that isn't a second opinion.
- Slopes of Alta Badia, Cortina and Civetta: not compared, we found no other list slope by slope.
- Not seen yet: an evening, and a windy day with lifts stopped.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-30 | valgardena.it (lifts), Open Data Hub (slopes) | Work, see above | |
| 2026-12-30 | www.fassa.com, page of Belvedere - Col Rodella | Plain HTML, each lift with its hours and slopes, open or closed. robots.txt open. The spare for Passo Pordoi and Belvedere | if the hub breaks |
| 2026-12-30 | www.arabba.it, the tourist office, page "Impianti" | Only embeds the widget of dolomitisuperski.com, which blocks us (Val Gardena notes); not opened | if they make a page of their own |
| 2026-12-30 | funiviearabba.it, page Arabba / Plan Boè | No statuses, links to dolomitisuperski.com | never |
| 2026-12-30 | www.altabadia.org | Totals only in the HTML (53 / 53 lifts), and a lift table with hours | never |
| 2026-12-30 | arabbaholidays.it, a travel agency | 17 lifts by name with a total, no status per lift | never |
| 2026-12-30 | www.dolomiti.it | No statuses on the page for Arabba; a search result showed totals of 9 November for Porta Vescovo | never |

## Matched by hand
Lengths, seats and start points are the hub's; ours are from OpenStreetMap.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 24 Cherz 1 | 31 Cherz I | name, 4 seats, 928 m and 936 m. The numbers are swapped on our map |
| 31 Cherz 2 | 24 Cherz II | name, 2 seats, 846 m and 854 m |
| 1 Porta Vescovo | 01 Funifor Arabba - Portavescovo | number, cable car, 2522 m and 2543 m |
| 41 Malga - Serauta | 41 Malga Ciapela-Coston d’Antermoja, 42 Coston d’Antermoja - Serauta | its two sections: 2692 m and 1276 + 1439 m, same ends |
| 43 Serauta- P.Rocca | 43 Serauta - Punta Rocca | number, cable car |
| 125 Maria, 126 Fodom, 127 Alpenrose, 5 Burz, 7 Campolongo | 125 Saletei (Maria), 126 Fodom (Vauz - Pordoi), 127 Alpenrose (Vauz - La Viza), 05 Arabba - Monte Burz, 07 Campolongo - Bec de Roces | number, name, type |
| 40 Dantercepies II, 47 Plan de Gralba, 48 Piz Seteur/Sole, 103 Passo Pordoi - Sass Pordoi, 155 Pradel - Salei | 30 Dantercëpies II, 47 Senoner, 48 Sole, 103 Sass Pordoi, 155 Pradel - Rodella | as in the Val Gardena notes |
| 130 Alba - Col dei Rossi | 130 Alba - Col dei Rossi (Dolèda) | number, name, cable car |
| 5 Averau (lift) | 5 Alpe Potor - Nuvolao | number, 946 m and 948 m |
| 7 Fedare | 7 Fedare - Nuvolao | number, 1396 m and 1395 m |
| 1 Alleghe/Piani di Pezzè, 3 Piani di Pezzè/Col dei Baldi, 13 Fertazza | 1 Piani di Pezzè, Col dei Baldi, Seggiovia Fertazza | place, name, length within 50 m |
| 27 Le Pale | 27 Bec de Roces | number, red, 1265 m and 1151 m, top of Campolongo to the foot of Le Pale |
| 28 Variante Le Pale | 28 Variante Bec | number, red, 383 m and 406 m |
| 33 Incisa | 33 Forcella Incisia | number, blue, starts 20 m away |
| 38 Rientro | 38 Due Baite, 38 Due Baite I | number, blue, starts 18 m away |
| 50 Padon | 50 Padon, 50 Padon A, Padon | number, name, red, same top |
| 5 Sourasass | 5 Sourasass, 5 Sourasas | number, black, one line |
| 4 Gherdecia | 4 Gardeccia | number, red, between the Kristiania and Toè lifts, which fassa.com lists for it |
| 1 Boé | 1 Boè, 1 Boé (red ones) | name, 3300 m and 3336 m added up |
| 1 A Boé variante | 1A Crep de Mont - Boè | number, blue, 1668 m and 1812 m, starts 12 m away |
| 5 Arlara | 5 Arlara 1 (upper part, 919755859) | number, blue, 750 m and 652 m |
| 5 Col Alt 5 | 5 Arlara 1 (lower part, 923006221) | number, blue, starts 55 m away, where Arlara ends |
| 9 Skilift Armentarola, 9 Armentarola - Piz Sorega, 9 Piz Sorega B - Armentarola | Skilift Armentarola, Armentarola - Piz Sorega, 9B Piz Sorega B - Armentarola | name, blue, lengths within 50 m |
| 36 A Sodlisia - Frara, 40 Frara - Sodlisia, 40 A Frara variante dx | 36A Collegamento Sodlisia - Frara, 40A Frara Sodlisia, 40A Frara Variante | number or name, blue, start within 85 m |
| Col Alt - Braia Fraida | Col Alta - Braia Fraida | name, blue, 246 m and 283 m |
| 8 Falzarego Bai de Dones | 8 Collegamento Col Gallina - Bai de Dones | number, 1579 m and 1703 m, starts 18 m away |
| 91 Raccordo Nuvolau | Raccordo Nuvolau | name, blue, 264 m and 297 m |
| Collegamento cab. Alleghe - Piani Pezzè | Collegamento Cb. Alleghe -Piani Pezzè | name, blue, 350 m and 310 m |
| Sole/Piz Seteur, 13 Piz Seteur - Gran Paradiso, 13 Collegamento Ciampinoi - Costabella | Sole, Piz Secteur - Gran Paradiso, Collegamento Ciampinoi - Costabella | as in the Val Gardena notes |

## Closed for good
None on our list.

## Not matched
- 14 Campo Scuola (the drag lift at Malga Ciapela), 65 Finau, 35 Variante Sole: not on our map under a name.
- 23 Collegamento Arabba: starts beside 23 Variante Avoie with the same number and length, so we can't tell which is which.
- Lifts and slopes of the other valleys that aren't on our map are not read at all.

Ours, left without a status on purpose:
- 2 Collegamento Lagazuoi - Col Gallina: theirs, "Collegamento Col Gallina-Lagazuoi", goes the other way and has another colour. It's closed.
- 52 Val d'Arei: the number is their Campo Scuola's, the name their 53. 46 Raccordo Salere - Alpenrose: theirs has number 14, and so has another of ours.
- Capanna Nera: may be their slope 8 or their "Collegamento Capanna Nera". 23 Fertazza, the blue piece: the way from Fertazza to Col Fioret, for other slopes too.
- Short pieces at the top or foot of a lift that several slopes share: Belvedere I and 2 Belvedere, 5, 15, 28, Piz Sorega, Costes da l'Ega (58 m), Alpenrose (47 m),
  1 Boé (55 m), 7 Padon 1, 9 Armentarola (36 m), the end of Costabella (690233348) and the lower part of Città dei Sassi.
- 46 Piz Seteur 2 is not active in the hub. Many of our ways here have no name, and moving carpets aren't on the lists.
