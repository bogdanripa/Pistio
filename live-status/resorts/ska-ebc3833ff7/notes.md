# Snow Space Salzburg (ska-ebc3833ff7)

**State:** working since 2026-12-28, from the lift company's own page.
**Operator:** Snow Space Salzburg Bergbahnen AG, Wagrain: Flachau, Wagrain and St. Johann-Alpendorf. It signs the imprint of www.snow-space.com, and the
lifts there have the names, seats and places of ours.
**Source:** https://www.snow-space.com/offenelifte, official. All lifts and slopes are in the plain HTML (670 KB), one tab per mountain:
- `tab-pane-3` Flachau, `4` Wagrain, `5` St. Johann: read whole. `1036` Flachauwinkl-Kleinarl (Shuttleberg) and `987` Zauchensee: only the rows our map of
  this area reaches over to. Those two areas (Shuttleberg is ska-95848269aa) can be read from the same page.
- Words: the marks' classes. `open` ("heute geöffnet!") is open, `closed` ("heute geschlossen") closed. `in_preparation` has a cross too, but no word: unknown. Seen on
  2026-12-28 on three Zauchensee lifts, none of them read here. There's no sign for wind.
- Age: the page says "Daten werden laufend aktualisiert" and gives no time, so `updatedAt` is left out. No change was seen in the few minutes between our looks.
- Ids: tab, kind, name and colour, as the page has no ids and gives two slopes the same name in blue and red (31 Hirschkogel, 35 Obergass). A name that's there twice in one
  colour with two statuses is unknown: Bubble Piste.
- Terms: robots.txt closes only `render_poi`. The imprint (https://www.snow-space.com/de/winter/service/impressum) keeps the copyright of its own graphics and texts:
  "Eine Vervielfältigung oder Verwendung […] ist ohne ausdrückliche Zustimmung des Autors nicht gestattet." Nothing on automated reading. We have no agreement.
- Left out, as they aren't slopes: timed races and the film run (`rennstrecke`), Wagrainis Winterwelt, Teufelsroute, the routes for walking up.
- Not covered: the Hahnbaum in St. Johann (see Tried).

**The World Cup slope (1).** On 2026-12-28 the list had it open, while the notice under the list says it's closed from 28.12.2026 to 07.01.2027 for the race. `read()` looks for
that dated notice and makes an "open" of this slope `unknown` on those days. If the notice is written differently, the list's word counts.

**Hours:** https://www.snow-space.com/betriebszeiten: 8:30 to 16:00 daily, until 16:15 from 1 February, last day 4 April 2027. `until` is 31 January on purpose: **the hours
need an update then**. Alpendorf Gondelbahn, Achterjet and Grafenbergbahn start at 8:00, but only from 8 January; until then `hours` has them half an hour early.

**Compared on 2026-12-28 at 13:57:** all 139 rows with the page in a browser (only its own site loaded), mark by mark: the same, apart from the World Cup slope and Bubble Piste,
unknown here on purpose. What the page does after closing time wasn't seen.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-28 | snow-space.com/offenelifte | Works, see Source | in use |
| 2026-12-28 | winter.intermaps.com, the map inside that page | robots.txt closes it to every robot. Not opened | if robots.txt changes |
| 2026-12-28 | www.shuttleberg.com, its page of open lifts | Nothing in the plain HTML, the list is outside content behind a cookie question | not needed |
| 2026-12-28 | www.skiamade.com, facilities of Wagrain | Opens, in plain HTML. Its statuses weren't looked at | if the first one goes away |
| 2026-12-28 | Hahnbaum (Hahnbaumlift, Tellerlift Hetzenbichl): the operator's page on it | No status, only how to get there and a phone number | when the list has it |
| 2026-12-28 | Hahnbaum: www.josalzburg.com, the tourist office, "Pisten & Lifte" and "Familienskigebiet Hahnbaum" | No words on open or closed in the HTML; the first shows the intermaps map | next winter |
| 2026-12-28 | Hahnbaum: www.st.johann.at, the town hall | Its home page has no link to lifts, its tourism page only addresses | never |

## Matched by hand
How we know: the operator's piste map for 2026/27 (https://www.snow-space.com/pistenplan) for numbers, colours and neighbours, and the ends of our ways on OpenStreetMap.
Same name, only written differently ("ÜL", "TL", "Abfahrt", "6 SB", "(links)", I and 1, Obergass and Obergassalm, the Shuttleberg's f and k numbers), with the same type or
colour: not listed. The others:

| Theirs | Ours | How we know |
| --- | --- | --- |
| 5e Rodeljet | Rodelbahn Jet | Name, and the drag lift at the foot of Lackner |
| 2 Abfahrt Skiweg (Starjet 2 …) | starjet 2, and 2 | Number, blue, and it passes the foot of Spacejet 3 as on the map |
| 13a Wagrainis Schnurlift, 13c Edelweiss Schnurlift | WAGRAINi's Übungslift, Übungslift Edelweissalm | Name and rope tow |
| 13a Wagrainis Übungshang | 46 WAGRAINI's Winterwelt, one of its pieces | Blue, runs along lift 13a |
| 13c Übungshang Edelweiss | 45 Übungshang Edelweiss, and the piece of 46 along lift 13c | Name, place. Our 45 along the carpet is 13b on the map: left out |
| 14 Topliner - Mulde | Top Liner | Name, chairlift for four |
| 14 Kammabfahrt, 14 Steilhang Mulde, 15 Kogelalmabfahrt, 15 Giftabfahrt | 24b, 24a, 25a, 25c | Name and colour. New numbers |
| 18c Eggliftabfahrt, 22 Vierer Abfahrt, 23b Übungshang Grafenberg | 43, 21a, 23a | Name and colour. New numbers |
| 25 Spathkogel | 25 Spathkogelabfahrt | Number, red, 500 m and 538 m |
| 25 Spathkogel Steilhang | 25 Sonntagskogelbahn 1 Steilhang | Number, black, along that lift, 500 m and 473 m |
| 31 Hirschkogel, blue and red | 31, blaue and rote Abfahrt | Number and colour. 1240 m and 1108 m for the blue one |
| 33 Einfahrt Kessel | 33 Hirschkogel-Zufahrt, the long piece | Number, blue, leads into the basin at the foot of Hirschkogelbahn |
| 35 Obergass, blue and red | 35 Gernkogel, blaue and rote Abfahrt | Number, colour, along Obergassalmbahn |
| 36 Talabfahrt Alpendorf | 36 Talabfahrt, the blue pieces | Number, blue, 4290 m and some 4200 m |
| Snowpark Alpendorf | 31 Funpark | A park, from the top of Hirschkogelbahn, 700 m and 716 m |
| Speedstrecke Obergass | Speed Check | A speed run, by Obergassalmbahn |
| Family Piste rot | f3 Family Piste Steilhang | Name, red, 1800 m and 1976 m |
| Panorama Piste | f4 Absolut Panoramapiste | Name, blue, 800 m and 821 m |
| Highliner I Skiweg | 15 Schiweg 8-er Highliner I | Name, blue, at that lift |

Short pieces that several slopes or lifts need are left out on purpose, also where they carry one slope's name: by the tops of Hirschkogel, Gernkogel and Sonntagskogel, the
last metres of 31 to Hirschkogelbahn, from Alpendorf Gondelbahn to Obergassalmbahn, the valley pieces by Spacejet 1. So is our "22, 23a", 1 km that both 22 and 23a use.

## Not matched
- 5f Minijet (lift and slope) and Tubingbahn: not on our map.
- L Abfahrt Starjet 2: on the map L is the same blue way as the list's 2, which has ours.
- 4a Verbindungsabfahrt (Waldgasthof - Abfahrt Achterjet): blue. Our 4a is red and starts at the top of Achterjet; our 4b may be it, but only the word "Verbindung" says so.
- 6a Abfahrt Spacejet 2: no 6a on our map or theirs.
- 10 Verbindung Panorama Link – Achterjet: our "31b Skiweg Rote 8er" may be a part of it. Not sure.
- 11 Skiweg Rote 8er, 12 Skiweg Rote 8er: listed in red. The map has a red 11 and a blue 11a by the valley; which one the list means isn't clear, so our red 30b has none.
- 32 Skiroute Alpendorf | Stegbach: ours is a touring route without a sure match.
- Family Run Bubble: our "Family Run Kleinarl" may hold it and others in one.
- Lumberjack, Lumberjack Piste, Lumberjack Piste rot, Schüttalm Piste: no such names on our map. Our Fürstwand Piste is in the same place, with another length.

Ours without a row on their list: 5a Zeitmessstrecke, 4a achterjet, 25b Skiweg Top Liner, 24 Skiweg Sonntagskogel, 34a Buchauabfahrt, the blue 30 Sonntagskogel, the red 36.
