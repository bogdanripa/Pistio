# Pârtia Kalinderu, Bușteni (ska-728ca28d6c)

**State:** blocked, since 2026-12-25, looked at again on 2026-12-27. The sites that have Kalinderu's status put a browser check in front of robots; the ones that let us in don't have it slope by slope, or are wrong.
**Operator:** Caraiman Comserv SRL, a company of Bușteni's town council, since autumn 2022. webcamromania.ro names it as the administrator, the
tourist office gives its email for the Fun Park, and search results show news of the takeover. We found no site of its own; the tourist office links to a Facebook page.
The Bușteni - Babele cable car, also on our map, is another company's: Genetrix SA, teleferic.ro (see Predeal's notes, ska-4a96473355).
**Source:** none yet.

partiakalinderu.ro is probably **not** the operator's: the older domeniulschiabilkalinderu.ro now sends its home page there, and that older site's
footer says "© copyright 2026 infoalpin.ro", with InfoAlpin's Facebook and Instagram. So it would be a third party, and `thirdParty` if it ever opens.
Not proven: its own pages are closed to us.

## Tried
Those of 2026-12-25 were between 22:20 and 22:35 UTC, after midnight there. Those of 2026-12-27 were from 09:00 UTC, 11:00 there, a Sunday with skiers.

| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-25 | https://partiakalinderu.ro/ | The "One moment, please" check, with status 200, on the first page we asked for. We stopped there. Its robots.txt came, and allows robots. Search results show that its `/en` and `/conditii-meteo` pages list the chairlift and three slopes (Kalinderu 1, Kalinderu 2, beginners), and give no time of update | When they let our server in. The best candidate |
| 2026-12-25 | undeschiem.ro (Unde Schiem) | Not asked: it gave the same check for Sinaia and Poiana Brașov. Search results show 3 slopes and the chairlift | When they give us access |
| 2026-12-25 | https://www.infoalpin.ro/starea-partiilor/busteni/ (used for Sinaia) | Lets us read it, but contradicts itself: its own list has 0 of 4 slopes open and both lifts stopped, while the same page credits Unde Schiem with 3 of 3 open. `/api/partii` said 3 of 3 too, minutes old. In the browser, after its live refresh, still 0 of 4. It isn't the late hour: Sinaia's list and total agreed at the same time | When its own list and that total agree, on a day with slopes open |
| 2026-12-25 | https://www.infoalpin.ro/api/partii | Open to us and timed, but only a total. See the question below | see below |
| 2026-12-25 | https://zapada.ro/statiune/busteni-kalinderu/ | "Today's status isn't announced". Its last word is from 16 December, from a news article, without slopes. Its slope list is OpenStreetMap's | only if it gets a status per slope |
| 2026-12-25 | https://webcamromania.ro/partii/ and /partii-busteni-kalinderu/ | Free text from the administrators' notice about 12 December: Kalinderu 2, the beginners' slope and the sledging slope open, nothing about Kalinderu 1 | never, unless it gets a status per slope |
| 2026-12-25 | https://valea-prahovei.com/partia-kalinderu-busteni/ | Free text about 20 December: both main slopes and the beginners' area open. It sends readers to partiakalinderu.ro for today | never |
| 2026-12-25 | https://www.teleferic.ro/, for the cable car | Timed out after 12 seconds, then after 25. Predeal's run read its home page and timetable, which have no status per lift | if it publishes one |
| 2026-12-25 | www.skiresort.com | Totals only (0 of 2 lifts). Its robots.txt closes it to AI crawlers by name; we saw that only after asking for the page, once. Not used | never |
| 2026-12-25 | News sites, roxy-world.ro, outdooractive, snow-online | Seen only in search results: free text, webcams, or no status | never |
| 2026-12-25 | The town hall | Two searches didn't find a site of its with the slopes' status | see 2026-12-27 |
| 2026-12-27 | https://www.infoalpin.ro/starea-partiilor/busteni/, again by day | Still wrong: 0 of 4 slopes open and both lifts "Oprită", next to "3 din 3 pârtii deschise" from Unde Schiem, on the same page. `/api/partii` said 3 of 3, seconds old. So its own list isn't kept up here, day or night | When its list and that total agree, on a day with slopes open |
| 2026-12-27 | https://domeniulschiabilkalinderu.ro/ | Its home page redirects to partiakalinderu.ro, which gave the browser check again. We hadn't meant to ask that site. `/partie-busteni-kalinderu/` on the old address still answers, but it's a description with no status | never |
| 2026-12-27 | The town hall, https://orasul-busteni.ro/ (primaria-busteni.ro's robots.txt names it) | Its robots.txt request got the "One moment, please" check; the home page, asked in the same go, came through. The home page's text has nothing on slopes, lifts or Kalinderu. Its menu has a "Turism" page under "Cultură Locală", which we didn't open: a site that checks browsers is closed to us | When they give us access |
| 2026-12-27 | The tourist office (OMD Bușteni), https://visitbusteni.ro/ | Open to us. The announcements page is empty; the Fun Park page has usual hours, prices and "Stare: Activ", not today's status; nothing about slopes or lifts in its list of pages | if it starts publishing the slopes' status |
| 2026-12-27 | https://webcamromania.ro/partii/ and /partii-busteni-kalinderu/, again | Still free text: Kalinderu 2, the beginners' and the sledging slope open by the notice of 12 December, a few skiers seen on a webcam on the 26th, and "the notice says nothing about Kalinderu 1" | never, unless it gets a status per slope |
| 2026-12-27 | https://www.teleferic.ro/, for the cable car | The connection was cut, twice. It may be our container | if it publishes a status |
| 2026-12-27 | ski-si-snowboard.ro | A description from 2014 | never |

## A question for a person
Kalinderu has only three slopes in Unde Schiem's count. "3 of 3 open" would mean that each is open, and "0 of 3" that each is closed; 1 or 2 would
be unknown. InfoAlpin's feed gives that total with a time and no key. We didn't use it: the guide wants a status by name, the feed doesn't say
which three it counts, it has nothing about the lifts, and it still said 3 of 3 after midnight.
On 2026-12-27 at 11:00 it said 3 of 3 again, while webcamromania.ro had no word that Kalinderu 1 is open.

## Matched by hand
Nothing yet.

## Not matched
Nothing was matched, there's no source.

## For whoever gets a source
- Theirs, as the sites name them: Kalinderu 1, Kalinderu 2, a beginners' slope (Fun Park), a sledging slope at the top, Telescaunul Kalinderu.
- Ours: Kalinderu, Kalinderu - varianta, Kalinderu - Boncu, Kalinderu - S, Telescaun, and the cable car to Babele. Which of ours is Kalinderu 2
  isn't known, and we seem to have neither the beginners' slope nor the sledging slope. The numbers alone won't match them.
- Lengths don't settle it: Kalinderu 1 and 2 are 1,300 and 1,010 m on InfoAlpin, 1,390 and 1,300 m on webcamromania.ro.

## Hours
Not used, there's no connector. valea-prahovei.com saw 9:00 to 17:00 for the chairlift on 20 December 2026. Other sites give shorter weekdays and evening
skiing until 21:00, from earlier winters. On 2026-12-27 webcamromania.ro had both 9:00 to 16:00 and 9:00 to 17:00. Ask the operator.

## Message to the resort
Not sent. For whoever runs partiakalinderu.ro, probably InfoAlpin, whose own Bușteni page also needs its list put right:

> Bună ziua,
>
> Suntem echipa Pistio (pistioapp.com), o aplicație gratuită pentru schiori. Am vrea să le arătăm celor care schiază pe Kalinderu ce pârtii
> sunt deschise și dacă merge telescaunul, exact cum publicați dumneavoastră, cu link către partiakalinderu.ro.
>
> Serverul nostru ar citi pagina cu starea pârtiilor doar când sunt schiori acolo, de câteva ori pe oră. Acum, site-ul îi cere o verificare de
> browser, pe care nu vrem să o ocolim. Ne puteți permite accesul (ne prezentăm ca „Pistio-Server/1.0”) sau ne puteți da o adresă
> pe care să o citim? Ne-ar ajuta mult și ora ultimei actualizări.
>
> Vă mulțumim și vă dorim un sezon frumos!

Not sent either. For the operator, Caraiman Comserv (the tourist office's Fun Park page has the contact):

> Bună ziua,
>
> Suntem echipa Pistio (pistioapp.com), o aplicație gratuită pentru schiori. Am vrea să le arătăm celor care schiază pe Kalinderu ce pârtii
> sunt deschise și dacă merge telescaunul. Publicați undeva, pe un site, starea de azi a fiecărei pârtii și a telescaunului? Dacă da, ne
> puteți da adresa și acordul să o citim de câteva ori pe oră, cât timp sunt schiori acolo?
>
> Vă mulțumim și vă dorim un sezon frumos!

## Message to Unde Schiem
Sent for Sinaia on 2026-12-25 (draft in ska-249b71bbd0). If they answer, ask about Kalinderu too.
