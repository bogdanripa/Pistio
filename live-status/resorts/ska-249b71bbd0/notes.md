# Sinaia (ska-249b71bbd0)

**State:** working from a third party (InfoAlpin), since 2026-12-24. The operator's own site is still closed to us.
**Operator:** Transport Urban Sinaia, sinaiago.ro. Its site gives the timetable and prices of both gondolas, both cable car
sections, the chairlifts and the drag lifts, its slope table has the same names and numbers as our map, and the town hall's
site links to it for the ski area.
**Source:** https://www.infoalpin.ro/starea-partiilor/sinaia/, InfoAlpin, a third party: 22 slopes and 8 lifts by name, in the plain HTML.
- Why not the operator: sinaiago.ro has what we need, but it answers some plain requests with a "One moment, please... Please
  wait while your request is being verified" page, which only a browser gets past. We don't get around those.
- Words: `deschisa` / "Deschisă" and "În funcțiune" are open, `inchisa` / "Închisă" and "Oprită" are closed. An open slope with
  a remark (`stare-nota`) is unknown. Anything else is unknown.
- Where its data comes from: the page credits Unde Schiem next to Sinaia's total, and its terms say slope statuses come from
  third parties. The status of each slope and lift is in InfoAlpin's own database; who fills it in isn't said.
- Age: **the page gives no time**, so `updatedAt` is left out. The HTML is a copy made when the site was last built, and only a
  browser then refreshes it, with a key we don't use. How often it's built wasn't seen.
- How we know a copy is recent: `/partii-romania/`, from the same site, holds every ski area's number of open slopes, and
  `/api/partii` (no key, `actualizat` is minutes old) gives the same numbers now. The connector reads all three each time, and
  fails when Sinaia's number differs or more than a tenth of the areas do. On 2026-12-24 all 50 were equal, 22 with slopes open.
- What that doesn't catch: a lift that stopped, or one slope swapped for another, while the numbers stay the same. Lifts still
  said "În funcțiune" at 17:52, after the chairlift's closing time (16:00).
- If it often fails as "outdated", the site isn't built often enough: that's not a fault in the connector. Don't loosen the
  check; take the connector out and go back to blocked.
- Hours: InfoAlpin still says lifts run at night, so the server closes them by `hours`. They're from the operator's notice of 2026-12-22:
  the two lifts from town 8:00 to 17:00, the upper ones until 16:30.
- Terms (https://www.infoalpin.ro/termeni-si-conditii/): "nu descărca automat paginile într-un volum care încarcă serverele"
  (no automatic downloading in a volume that loads the servers; three small pages per check don't), and "pentru orice altă
  folosire ai nevoie de acordul nostru scris" (other than personal use needs written agreement; we have none).
  robots.txt closes only /files/tracks/.

**Compared on 2026-12-24:** the plain HTML equals the page in the browser, for all 30. The operator's slope table, seen by an
earlier run the same day, agrees: Lăptici 1 open, the others closed. For lifts, the operator's message that Telescaunul Soarelui
runs agrees; the other seven weren't compared with the operator.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-24 | https://sinaiago.ro/, the home page | Two plain requests got the page, the next three got the "One moment, please" check, with status 200. A first request for the prices page had got it too, and a second one the page. It wasn't noticed until later | When the operator says yes |
| 2026-12-24 | The slope table on /partiile-de-schi/ | Best board: open or closed for each of 22 slopes. The statuses aren't in the HTML. The page gets them from a database service with a key that's in its script, and we don't use somebody's key. It was only looked at once, as a page in the browser | When the operator gives us access |
| 2026-12-24 | /partiile-de-schi-tarife/ and /anunturi/ | Timetable and prices only; empty | never |
| 2026-12-24 | www.gondolasinaia.ro | Didn't answer in two runs (502 from our container's proxy) | only if a search shows it's in use |
| 2026-12-24 | teleferic.ro (Genetrix SA) | Another company: its pages are about Predeal | never |
| 2026-12-24 | The town hall's site | Links to sinaiago.ro | never |
| 2026-12-24 | undeschiem.ro (Unde Schiem) | Its robots.txt request got the "One moment, please" check. Nothing else was asked. Where it gets its data wasn't seen | When they give us access |
| 2026-12-24 | https://www.infoalpin.ro/starea-partiilor/sinaia/ | Works, see Source | in use |
| 2026-12-24 | InfoAlpin's live database (supabase.co), which its page asks | Needs the key in the page: not ours to use. Only seen in the browser | When they give us access |
| 2026-12-24 | https://www.infoalpin.ro/api/partii | No key, with a time, but only totals per ski area. Used to tell the page's age | in use |
| 2026-12-24 | web.archive.org, for how often InfoAlpin's page is built | Our container's connection was cut | from elsewhere |
| 2026-12-24 | webcamromania.ro, /partii/ and the Sinaia pages | Retells the operator's notice in free text, with a day but no time, and has no status per slope or lift. The notice on its webcam page was four days old. Its terms don't allow copying its texts | never, unless it gets a status per slope |
| 2026-12-24 | mountlift.com | Its newest Sinaia post is from March 2024 | never |
| 2026-12-24 | snow-online.com | Lists slopes by name, but no status was in the page's text; totals N/A | never |
| 2026-12-24 | snow-forecast.com, skiresort.com, theweather.com, onthesnow | Only totals; snow-forecast's were from 18 December, onthesnow's report from spring | never |
| 2026-12-24 | bergfex.com | 403 to our plain request | never |
| 2026-12-24 | valea-prahovei.com | The "One moment, please" check | never |

## If the operator says yes
The slope table's data is the best source. The home page works too, without a key. A connector for it was written and gave
the right answer on the one page we had, then left out because of the check. What it needs to know:

- An "UPDATE" block with the date and messages, newest first: "Update 08:25 – Telescaunul Soarelui începe programul cu
  public la 08:40 și funcționează până la 16:00", "Banda 1400 pornește cu public", "Este deschisă și amenajată pârtia Lăptici 1".
- Two totals, "Instalații deschise … din 11" and "Pârtii deschise … din 25". The HTML shows 0; the number is `counterValue`
  in `data-options`. They stay as they are after closing time.
- What isn't named is closed only when the named ones add up to the total. On 2026-12-24 one slope of one was named, and the
  slope table agreed: Lăptici 1 open, the other 21 closed. Six lifts of seven were named, so the other five were unknown.

Matching: slopes 2-6 and 10-25 of their table are ours with the same number and name, and slope 2 goes on in the unnumbered
"Drum de Vară" (osm-way-690702589), which starts where it ends.

## Matched by hand
InfoAlpin has no numbers, and all our slopes and most lifts do, so `match.mjs` was sure of few. Every slope but Pârtia Nouă has the
same name as ours, once each, in the same small area. The ones that needed more:

| Theirs | Ours | How we know |
| --- | --- | --- |
| Carp, 1.380 m | 6 Carp (osm-way-33414040) | Name, and its ends are 1.3 km apart. `match.mjs` was sure of the other Carp, which is 40 m long |
| Drumul de Vara | 2 Drumul de Vară and Drum de Vară (osm-way-690702589) | Name, and the second starts where the first ends |
| Varianta | 10 Variantă | Name, and it ends at the bottom of Telescaun Valea Soarelui, which InfoAlpin says serves it |
| Panoramic | both ways of 15 Panoramic | Same name and number, one continues the other |
| Telescaun 1400 - 2000 | 5 Telescaun Expres (osm-way-242343794) | A chairlift, "Telescaun Cota 1400 - Cota 2000" is its other name on OpenStreetMap, and it runs from 1400 to 2000 |
| Telescaun Valea Dorului | 12 Telescaun Dorului | A chairlift, same name but for "Valea", and it starts at the bottom of 15 Panoramic, on the Dorului side |

## Closed for good
- Pârtia Nouă (the operator's 1): it won't open again, though it's still listed. It's off our map on purpose.

## Not matched
- Teleschi Partia Noua: the drag lift at Pârtia Nouă, not on our map.
- Ours, not on InfoAlpin: 9 Teleschi Valea Soarelui, 10 Teleschi Călugărul, Bandă 2000, our unnamed slopes, and the second
  "Carp" (osm-way-690702587, no number, 40 m, about 900 m from the end of slope 6).
- On the operator's board only: Banda 1400 (ours is "Bandă 2000", another place) and Sania Alpină, a sledge track.

## Message to the resort
Sent to the operator by a person on 2026-12-24. No answer yet: don't send it again.

> Bună ziua,
>
> Suntem echipa Pistio (pistioapp.com), o aplicație pentru schiori. Am vrea să le arătăm celor care schiază la
> Sinaia ce pârtii și instalații sunt deschise, exact cum le publicați pe sinaiago.ro, cu link către site-ul dumneavoastră.
>
> Serverul nostru ar citi pagina cel mult o dată la 15 minute, și doar când sunt schiori la Sinaia. Acum, site-ul îi cere
> uneori o verificare de browser. Ne puteți permite accesul (ne prezentăm ca „Pistio-Server/1.0”) sau ne puteți
> indica o adresă de unde putem citi starea pârtiilor și a instalațiilor?
>
> Vă mulțumim și vă dorim un sezon frumos!

## Message to Unde Schiem
Sent by a person on 2026-12-25, asking about Azuga and Poiana Brașov too. No answer yet: don't send it again. The same question can go to InfoAlpin, whose page we read now: an address with each status and its time would be better.

> Bună ziua,
>
> Suntem echipa Pistio (pistioapp.com), o aplicație pentru schiori. Am vrea să le arătăm celor care schiază la Sinaia ce
> pârtii și instalații sunt deschise, folosind datele Unde Schiem, cu numele dumneavoastră afișat ca sursă.
>
> Serverul nostru ar citi datele cel mult o dată la 15 minute, și doar când sunt schiori la Sinaia. Sunteți de acord? Dacă da,
> ne puteți indica o adresă de unde le putem citi, cu ora ultimei actualizări, și ne puteți spune de unde provin?
>
> Vă mulțumim și vă dorim un sezon frumos!
