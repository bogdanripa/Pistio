# Borșa (ska-9f9b233192)

**State:** unsupported, since 2026-12-27. We found nobody who publishes, by name and kept up to date, which lifts or slopes are open.
**Operator:** two, side by side in Complexul Turistic Borșa:
- The gondola and Pârtia Olimpică: SC Skiborsa SRL, skiborsa.eu. Its email address is on the town hall's domain. Its site has the
  gondola's data (2.6 km, 847 to 1633 m, middle station at 1308 m) and a red and a blue slope of about 3 km each.
- The Cascada Cailor chairlift and a drag lift: SC Malec&Lory SRL, www.telescauncascadacailor.com.
**Source:** none. Both operators publish hours only, and hours are never a status.

Hours, only for whoever writes a connector later (both read on 2026-12-27):
- Gondola: 8:30 to 18:00 from 19 December to 15 January, until 15:30 on 24 and 31 December. After 15 January, read skiborsa.eu again.
- Chairlift: 9:00 to 17:00 daily, October to April, last ride down 16:45. It only starts with at least 10 people, so even within its
  hours it can stand still.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-27 | skiborsa.eu: home, ski-area, winter, anunturi, info-point, telegondola-borsa, live-webcam, technoalpinform | Answers our server's name well; robots.txt closes only /wp-admin/. Hours, prices, a 3D model, a webcam. No status anywhere. "Anunțuri" has one notice, about the company's board | When a search or a skier says it has a status page |
| 2026-12-27 | www.telescauncascadacailor.com: home, prices | Hours and prices, no status | Same |
| 2026-12-27 | Town hall, primariaborsamm.ro | The page stays empty in the browser. Its menu's data was read once and has nothing about ski, lifts or tourism. The request for its news got 403, "Access denied by Imunify360 bot-protection". We stopped there, so its articles weren't seen | When the town hall lets us in, or a person finds a status page there |
| 2026-12-27 | primariaborsa.ro | Its robots.txt request got the "One moment, please" check. Not asked further | never |
| 2026-12-27 | Tourist office: the town's tourist information centre has only a page on skiborsa.eu (info-point); the county's site is www.visitmaramures.ro (home and attractions read) | Address and phone; sights, places to stay, trails. No ski status | never |
| 2026-12-27 | webcamromania.ro, the page of the Pârtia Olimpică webcam | It says "Pârtia este deschisă" (the slope is open). That's an announcement next to a phone number, in the page's data too without a time or a source. Only for one slope, nothing for the gondola, the other slopes or the chairlift. Not used: nothing shows it's from today | If it's seen to change to closed on a day the slope closes, or it gets a time |
| 2026-12-27 | https://zapada.ro/statiune/borsa-partia-olimpica/ and /borsa-cascada-cailor/ | "1 of 3 open", from the "press" of 26 December: its source is the webcamromania.ro line above. For Cascada Cailor: no status | When it names an operator's board as its source |
| 2026-12-27 | InfoAlpin | No page for Borșa. Its feed has only a total from Unde Schiem: 0 of 6 slopes open | never |
| 2026-12-27 | undeschiem.ro (Unde Schiem) | Not asked: it gave its browser check on earlier runs for other resorts. A search shows that it lists slopes by name, but its total of 0 open doesn't fit the operator's daily hours and the news, so it doesn't look kept up here | When they give us access and the total fits |
| 2026-12-27 | money.ro, list of open resorts | Text from the news. It says itself that the operator doesn't publish the slopes' state | never |
| 2026-12-27 | OnTheSnow, Borsa | "Closed for the season", last report of 4 April | If it has a report from this winter |
| 2026-12-27 | snow-forecast.com | Only seen in search results: lifts "unreported", 20 October | never |
| 2026-12-27 | skiresort.info, bergfex.com | Not asked: their robots.txt closes them to Claude's robots by name. From search results, skiresort.info has a page for each Borșa area; whether its status is current wasn't seen | A person can look whether it has today's status by lift, and save the page |

## Matched by hand
Nothing to match yet. For later: the operator's gondola is our `osm-way-1056639647` (named "Pârtia Olimpica Borșa"), and the other
operator's chairlift our `osm-way-38228473`. Our nameless t-bar `osm-way-570310233` is probably its drag lift, not checked.

## Closed for good
None on our list.

## Not matched
No board, so nothing of theirs to list.

## Message to the resort
Sent to Ski Borșa by a person on 2026-12-27, reworded. No answer yet: don't send it again. The chairlift's company wasn't asked.

> Bună ziua,
>
> Pistio este o aplicație gratuită pentru schiori, cu harta pârtiilor. Avem deja schiori la Borșa și am vrea să le arătăm ce este deschis
> chiar acum: telegondola, Pârtia Olimpică (partea de sus și cea de jos), pârtia albastră. Pe site-ul dumneavoastră am găsit programul,
> dar nu și starea instalațiilor și a pârtiilor.
>
> Ați putea publica pe skiborsa.eu un tabel simplu, cu numele fiecărei instalații și pârtii, „deschis” sau „închis”, și ora ultimei
> actualizări? L-am citi automat de acolo, cu link către dumneavoastră. Dacă țineți deja evidența în altă parte, ne ajută și un acces la ea.
>
> Vă mulțumim!
