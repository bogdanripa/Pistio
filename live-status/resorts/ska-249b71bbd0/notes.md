# Sinaia (ska-249b71bbd0)

**State:** blocked, since 2026-12-24
**Operator:** Transport Urban Sinaia, sinaiago.ro. Its site gives the timetable and prices of both gondolas, both cable car
sections, the chairlifts and the drag lifts, its slope table has the same names and numbers as our map, and the town hall's
site links to it for the ski area.
**Source:** none we may use. The operator's site has what we need, but it answers some plain requests with a "One moment,
please... Please wait while your request is being verified" page, which only a browser gets past. We don't get around those.
Its robots.txt closes nothing we'd read.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-24 | https://sinaiago.ro/, the home page | Two plain requests got the page, the next three got the "One moment, please" check, with status 200. A first request for the prices page had got it too, and a second one the page. It wasn't noticed until later | 2027-01-24: one plain request. If the check is there again, stop and move the date a month |
| 2026-12-24 | The slope table on /partiile-de-schi/ | Best board: open or closed for each of 22 slopes. The statuses aren't in the HTML. The page gets them from a database service with a key that's in its script, and we don't use somebody's key. It was only looked at once, as a page in the browser | 2027-01-24, only if the statuses are in the HTML by then |
| 2026-12-24 | /partiile-de-schi-tarife/ and /anunturi/ | Timetable and prices only; empty | never |
| 2026-12-24 | www.gondolasinaia.ro | Didn't answer (502 from our container's proxy) | next time, once |
| 2026-12-24 | teleferic.ro (Genetrix SA) | Another company: its pages are about Predeal | never |
| 2026-12-24 | The town hall's site | Links to sinaiago.ro | never |
| 2026-12-24 | https://sinaiago.ro/ again, one plain request at 15:32 UTC | The same check | 2027-01-24, as above |
| 2026-12-24 | undeschiem.ro/en/sinaia | Resorts' own staff can enter their status there. Sinaia's page said "Updated by the resort on 12.12.2026", 12 days before, and its terms forbid copying or passing on its content without written consent | If its terms change |
| 2026-12-24 | infoalpin.ro, its page for Sinaia | Lists every slope and lift, with the slopes from undeschiem.ro. Its terms want written consent for anything but personal use | If its terms change |
| 2026-12-24 | mountlift.com | The same "One moment, please" check as the operator's site, and not official | never |
| 2026-12-24 | webcamromania.ro | Not official: about the slopes, with webcams | never |

## If the check is gone
Use the home page: it needs no key. A connector for it was written and gave
the right answer on the one page we had, then left out because of the check. What it needs to know:

- An "UPDATE" block with the date and messages, newest first: "Update 08:25 – Telescaunul Soarelui începe programul cu
  public la 08:40 și funcționează până la 16:00", "Banda 1400 pornește cu public", "Este deschisă și amenajată pârtia Lăptici 1".
- Two totals, "Instalații deschise … din 11" and "Pârtii deschise … din 25". The HTML shows 0; the number is `counterValue`
  in `data-options`. They stay as they are after closing time.
- What isn't named is closed only when the named ones add up to the total. On 2026-12-24 one slope of one was named, and the
  slope table agreed: Lăptici 1 open, the other 21 closed. Six lifts of seven were named, so the other five were unknown.

Matching: slopes 2-6 and 10-25 of their table are ours with the same number and name, and slope 2 goes on in the unnumbered
"Drum de Vară" (osm-way-690702589), which starts where it ends.

## Not matched
- Partia Nouă (their 1): none of our slopes has that name or number.
- Banda 1400: ours is "Bandă 2000", another place.
- Sania Alpină: a sledge track, not on our map.
- Our second "Carp" (osm-way-690702587, no number): about 900 m from the end of slope 6, it may not be the same slope.
- Our unnamed slopes.
