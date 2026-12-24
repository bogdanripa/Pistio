# Sinaia (ska-249b71bbd0)

**State:** blocked, since 2026-12-24
**Operator:** Transport Urban Sinaia, sinaiago.ro. Its site gives the timetable and prices of both gondolas, both cable car
sections, the chairlifts and the drag lifts, its slope table has the same names and numbers as our map, and the town hall's
site links to it for the ski area.
**Source:** none we may use. The operator's site has what we need, but it answers some plain requests with a "One moment,
please... Please wait while your request is being verified" page, which only a browser gets past. We don't get around those.
Its robots.txt closes nothing we'd read. Third parties were looked at too, on 2026-12-24. The only ones found with a status for
each slope and lift are Unde Schiem and InfoAlpin, which shows Unde Schiem's data. The first has the same browser check. The
second asks for a written agreement, which no longer rules it out (see its line below).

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
| 2026-12-24 | https://www.infoalpin.ro/starea-partiilor/sinaia/ | Open or closed for 22 slopes and 8 lifts by name, in the plain HTML. But its terms allow only personal use without written agreement, and the page has no update time. It credits Unde Schiem for the data; live changes come from a database service | Now: the rules changed on 2026-12-24, and terms that ask for permission no longer rule a source out. Its terms (https://www.infoalpin.ro/termeni-si-conditii/) don't mention automated reading, and its robots.txt doesn't close the page. Still to settle: whether the plain HTML is today's |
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

## Closed for good
- Partia Nouă (their 1): it won't open again, though the operator still lists it. It's off our map on purpose.

## Not matched
- Banda 1400: ours is "Bandă 2000", another place.
- Sania Alpină: a sledge track, not on our map.
- Our second "Carp" (osm-way-690702587, no number): about 900 m from the end of slope 6, it may not be the same slope.
- Our unnamed slopes.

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
A draft, not sent. The same question can go to InfoAlpin, which shows their data.

> Bună ziua,
>
> Suntem echipa Pistio (pistioapp.com), o aplicație pentru schiori. Am vrea să le arătăm celor care schiază la Sinaia ce
> pârtii și instalații sunt deschise, folosind datele Unde Schiem, cu numele dumneavoastră afișat ca sursă.
>
> Serverul nostru ar citi datele cel mult o dată la 15 minute, și doar când sunt schiori la Sinaia. Sunteți de acord? Dacă da,
> ne puteți indica o adresă de unde le putem citi, cu ora ultimei actualizări, și ne puteți spune de unde provin?
>
> Vă mulțumim și vă dorim un sezon frumos!
