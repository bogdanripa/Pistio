# Val di Fassa (ska-9b2093b6f5)

**State:** working since 2026-12-30. All of Belvedere, Col Rodella, Passo Pordoi, Buffaure, Ciampac and Ciampedie, and the lifts next door on our map. Of the slopes
next door only Val Gardena's and Alpe di Siusi's; those of Arabba, Corvara and Colfosco have no source, see "Not matched".
**Operator:** several lift companies, together in Dolomiti Superski. The valley's tourist office (APT Val di Fassa) runs www.fassa.com.
**Source:** official, two sites, five pages, statuses in the plain HTML. The Italian ones, because their names are closest to our map's.
- https://www.fassa.com/it/piste-e-impianti/skiarea/ + belvedere-col-rodella, buffaure-ciampac and catinaccio: each lift with its number, today's hours, and the slopes under it with colour and length.
  Status is an icon and a word: "Aperto" open, "Chiuso" closed. No others seen; anything else is unknown, also when icon and word differ.
- https://www.valgardena.it/it/vacanze-invernali-dolomiti/piste-e-impianti/ + impianti-aperti and piste-aperte: the valley next door's tourist office, for the lifts and slopes on the edge
  of our map. "aperto" open, "chiuso" closed. We read only the numbers and names listed in `connector.js`. See Val Gardena's notes (ska-fca6e2a279).
- A slope that hangs under several lifts is one item, unknown while its rows differ. A slope's id is its name and colour, a lift's its number and name: if they rename one, its match is lost.
- When a slope that others branch off from or end on is closed while one of those is open, we say unknown (`NEEDED` in `connector.js`): "closed" may then only be its lower part,
  as with Buffaure Panorama, whose first metres everybody at the gondola's top needs.
- Neither site gives a time for its lists, so `updatedAt` is left out.
- `hours` are those printed on fassa.com on 2026-12-30, and for the lifts next door those in Val Gardena's connector. They end on 2027-02-28, because lifts may keep other hours in spring:
  copy them again then. The season runs to 2027-04-04, Ciampedie to 2027-03-29. Col de Lin stops from 13:00 to 14:00, which `hours` can't say.
- Aloch (205) is open by day for training only, says the page.
- The snow park (SkiFunArena) is left out. The waiting times on the page were empty.
- Terms: no terms of use seen on fassa.com; robots.txt leaves these pages open. valgardena.it's content "my not be copied for commercial use" (their spelling), robots.txt open. **Non-commercial use only**

Checked on 2026-12-30 around 13:50 local time: all 107 rows of lifts and slopes on the three fassa.com pages have the status shown in the browser, 1 lift and 6 slopes closed.
On valgardena.it all 65 lifts and 23 slopes we compared in the browser had the status we read: all open but Avisio.
Its list of lifts says the same as fassa.com for the valley's lifts, all but Baby Buffaure, which it doesn't have.
Everything closed, an unknown word, an icon that differs and an empty page were tried by changing the saved pages. Not seen yet: how the pages look in the evening or in a storm.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-30 | www.fassa.com and www.valgardena.it | Work, see above | |
| 2026-12-30 | www.arabba.it, lifts page | No list of its own: its slopes are a link to dolomitisuperski.com, its lifts a widget from there | if they add their own |
| 2026-12-30 | www.dolomitisuperski.com | Not opened: it blocked us on the same day, in the run for Val Gardena | never by us |
| 2026-12-30 | www.altabadia.org for Corvara's and Colfosco's slopes | Not used: its list needs 9 requests, and with our 5 that's over the 10 per check | if the server may ask more |
| 2026-12-30 | catinacciobuffaure.it, fassaski.com | Home pages only: no link to a list of open lifts or slopes seen | if fassa.com breaks |

## Matched by hand
Places are from OpenStreetMap's coordinates: which lift stations and slopes a way touches. Lengths are theirs / ours. Lifts have the same number on both sides, except the ones below.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 141 Campitello - Col Rodella | the gondola without a number | name, both ends |
| 161 Col de Lin, 162 Avisio | the platters without a number | name, type |
| 204 Baby Buffaure | the 122 m carpet (1030955551) | carpet, and it runs beside the slope Baby Buffaure from end to end |
| 40 Dantercepies II, and the other lifts and slopes from valgardena.it | as in Val Gardena's connector | see its notes |
| Gherdecia | 4 Gardeccia | red, from Col dei Rossi towards the Toè lift, which their list puts it under |
| Vernel + Gherdecia (our own item) | 2 Vernel (199413987) | One way of ours holds two of theirs: Vernel from Sass Becé to the Toè lift's top (727 / about 630 m), then Gherdecia down to the lifts (2292 / about 2230 m with its upper part). Open or closed when both are, else unknown |
| Canazei | 6 Canazei, 6a Canazei | name, red, one line, 1595 / 1674 m |
| Belvedere | 3 Belvedere | name, blue, 792 / 815 m |
| Belvedere 1, Belvedere 2 | 40 Belvedere I (and its side loop Belvedere I), 41 Belvedere II | name, red, 1536 / 1421 and 1130 / 1271 m |
| Pordoi | 7 Pordoi | name, red, 948 / 976 m, from Passo Pordoi. The blue 4 Pordoi is Arabba's |
| 3-Tre - Mortic | 11 Bis Mortic, 11 Rodella 3 / Tre | name, red, one line, 978 / 996 m |
| 3-Tre var. agonistica | 11 3-Tre variante Agonistica | name, red, 680 / 608 m |
| Aloch | 7 Aloch SL, Aloch GS | name, black, 1000 / 995 and 947 m, side by side on one lift |
| Aloch Variante Checene | 8 Aloch Checene | name, red, 630 / 673 m |
| Ciampac - Alba | 10 Ciampac, 6 Ciampac | name, black, 2200 / 2104 m; the second starts and ends on the first |
| Variante Sella Brunech | 14b Variante Roseal | black, 248 / 255 m, from the top of Roseal to the Sella Brunech slope |
| Delle Baite - Campo scuola | 15 Delle Baite | name, blue, 500 / 605 m |
| Thoeni | 1 Thöni, the red one | name, red, from Pra Martin to Vigo |
| Collegamento Ciampedie - Thoeni | 1 Thöni, the blue one (839380273) | starts at Ciampedie and ends on Thöni; the page's text describes it like that. Theirs is red and 500 m, ours blue and 955 m |
| Alberto Tomba | 2 Tomba | name, black |

Left out on purpose, because other slopes or lifts need the same short piece:
- 24310197, 175 m from the Gherdecia lift, and 135176800, 270 m on to the Sass Becé lift: the way of the Sellaronda.
- 32212417, the 450 m from Col dei Rossi: Gherdecia and Vernel both use it. 837232178, 47 m at Belvedere's top; 262804547, 40 m at Sass Becé's; 209194333, 39 m at Passo Pordoi.
- 1155880552, 1155880554, 1155880555 and 1155880553 between the lifts at Pian Pecei.

## Closed for good
None on our list. The Avisio lift is closed for the whole winter 2026-2027, says the page.

## Not matched
- Variante Gare, Sasso Levante, Passo Sella, Campo scuola Col da Faè, Col de Lin (the slope): nothing with that name on our map.
- Vernel: it has no line of its own on our map, see "Vernel + Gherdecia" above.
- Avisio Fraina: our 172 m beside the Avisio lift (475335393) may be it, but it has no name, and a carpet that isn't on the list uses it too.
- Ours without a row: the black 11 3-Tre (1337140555), the black Thöni (904659816), 14c Roseal 2, 43 Raccordo 1, 44, collegamento Col Rodella, collegamento Gabia,
  collegamento Roseal - Sella Brunech, Collegamento Pordoi, Joel Couloir (off-piste) and many short pieces without a name.
- Ours without a source: the slopes of Arabba (Salere, Alpenrose, Portados, 4 Pordoi, Avoie, Due Baite, Campolongo, Plan Boè), Corvara and Colfosco (Boè, Savinè, Rientro, Frara, Sodlisia, Gardena,
  Costoratta), Punta d'Oro 2, and the lifts 71 Goldknopf and 46 Piz Seteur 2. The Forcella del Sassolungo gondola only runs in summer (Val Gardena's notes).
