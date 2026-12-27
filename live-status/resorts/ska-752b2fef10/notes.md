# Azuga (ska-752b2fef10)

**State:** blocked, since 2026-12-25, looked at again on 2026-12-27. The sites that have a status per slope or lift put a browser check in front of robots, or are wrong today.
**Operator:** three of them, as webcamromania.ro's price list has it: Azuga Turism (Telegondola), SUSA, the town's service company
(Telescaun Sorica and the beginners' carpet), and Complex Cazacu (the drag lifts at Cazacu's foot). We found no site of SUSA's or
Complex Cazacu's own. The town's tourism site, info-turism-azuga.ro, is the only official one with a list of statuses.
**Source:** none yet.

What we know of 2026-12-25: the press has Sorica's chairlift part (600 m), Cazacu's drag lift part (400 m) and the beginners' areas
open since early December, last said for the weekend of 19-20 December. That's news, not a live status.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-25 | https://info-turism-azuga.ro/informatii-utile/stare-partii-azuga/ (the town's) | Two reasons against. 1: the page came once, then a request for its data and one for the news got the "One moment, please" check with status 200. We don't get around those. 2: no date on it, and it's likely an old text: it lists a "Teleski Sorica" and doesn't name the chairlift that serves Sorica now, and has everything but La Stana and Sorica sud open, while the press had only the lower parts open | When the town gives us access, and only if the page then gives a date |
| 2026-12-25 | https://www.infoalpin.ro/starea-partiilor/azuga/ (used for Sinaia) | Lets us read it, but contradicts itself: its own list has 0 of 8 slopes open and the gondola stopped, while the same page credits Unde Schiem with 2 of 6 open. Its `/api/partii` also said 2 of 6, minutes old. In the browser, after its live refresh, still 0 of 8: so the list isn't kept up for Azuga. It has no chairlift, carpet or drag lift either | When its own list and Unde Schiem's total agree, on a day with slopes open. Sinaia's connector does that check |
| 2026-12-25 | InfoAlpin's database (supabase.co), which its page asks | Needs the key in the page: not ours to use. Only seen in the browser | When they give us access |
| 2026-12-25 | https://undeschiem.ro/en/azuga (Unde Schiem) | Not asked: at Sinaia its robots.txt request got the browser check on 2026-12-24. A search result shows it has 6 slopes by name (La Stână, Sorica Sud, Cazacu, Cazacu Variantă, Sorica, Sorica Nocturnă) and 3 lifts | When they give us access. The best candidate |
| 2026-12-25 | https://azugaresort.ro/telegondola (the hotel at the foot of Sorica) | The "One moment, please" check. A search result shows only opening hours there | never |
| 2026-12-25 | webcamromania.ro, both Azuga webcams and /partii-azuga/ | Its webcams say "Pârtia este deschisă", the same words on both, with no slope named for the second and no time. It's a banner, not a status per slope. The list of 9 slopes has no statuses, and says they change daily | never, unless the list of slopes gets statuses |
| 2026-12-25 | azugaski.ro | Not the operator, by its own words. Its slope reports stop at 8 February 2024 | only if it has reports of this winter |
| 2026-12-25 | mountlift.com | Its newest Azuga post is from 26 February 2024 | never |
| 2026-12-25 | primariaazuga.ro, the town hall | No statuses on its home page. Its robots.txt closes it to AI crawlers by name, so we didn't go further | never |
| 2026-12-25 | roxy-world.ro | Webcams, prices and a slope list without statuses | never |
| 2026-12-25 | onthesnow.co.uk | "Closed for the season", report from 29 March | never |
| 2026-12-25 | skiresort.com, snow-forecast.com, easeweather.com | Totals at most, old or undated. The last two only seen as search results | never |
| 2026-12-27 | infoalpin.ro's Azuga page and `/api/partii`, again | Same contradiction at 09:01 UTC on a Sunday: its own list has 0 of 8 slopes open and the gondola stopped, its Unde Schiem line and the feed say 2 of 6. Plain HTML only this time | The same condition as above. A look at the two numbers is enough |
| 2026-12-27 | primariaazuga.ro, the town hall, again | Its robots.txt now answers 403, "Acces interzis", so we opened nothing. A search result shows a slopes page there, /orasul/activitate-turistica/partii-de-schi, with no status in what the search showed | When the town gives us access |
| 2026-12-27 | info-turism-azuga.ro, the tourist office, its other pages | Not opened, because of the check on 2026-12-25. A search limited to the site shows the status page and /agrement/. The status page's text there has no date either, and has Sorica, Cazacu Variantă and others open, Sorica Sud closed, the gondola "zilnic" | When the town gives us access |
| 2026-12-27 | undeschiem.ro | Not opened. A search result has all its slopes closed, with no date, while InfoAlpin's feed credits it with 2 of 6 open: the search's copy is old | When they give us access |
| 2026-12-27 | https://zapada.ro/statiune/azuga/ | Open to us, but "Starea de azi a pârtiilor de la Azuga nu e anunțată". Its last word is from 21 December, from ProTV, without a status per slope. Its slope list is OpenStreetMap's | only if it gets a status per slope |
| 2026-12-27 | https://www.money.ro/partii-deschise | A browser check, with status 403. A search result shows a list per resort from 9 December | never |
| 2026-12-27 | https://www.j2ski.com/ski_resorts/Romania/Azuga.html | A resort guide with a forecast, no statuses | never |
| 2026-12-27 | freeride.com | Only its robots.txt was asked for: it closes the site to ClaudeBot and anthropic-ai by name, so we opened no page. Everybody else may, so our server may too. A search result shows "Open now · Closes 7 March", which reads like season dates | only if a person sees a status per slope there and saves the page's HTML |
| 2026-12-27 | asociatiaturismprahova.ro, the county's tourism association | Only seen in search results: news posts, the newest about Azuga from 5 January 2026 | never |
| 2026-12-25 | Facebook pages of the ski area | Not opened: they need an account, and it's free text | never |

## Hours
Not used, there's no connector. webcamromania.ro gives the gondola as Saturday and Sunday, 9:00 to 16:00, from the town's notice of
3 December 2026, with nothing announced for Monday to Friday. The town's status page says "daily". Ask the operator before using either.

## Matched by hand
Nothing yet.

## Closed for good
Teleschi Sorica Sud ("Teleski Sorica sud" on the town's page) is on our list.

## Not matched
Nothing was matched, there's no source.

## For whoever gets a source
- Ours: Telegondola, Telescaun Sorica, a platter and a carpet without names; Sorica, Cazacu and two ways called Cazacu Varianta.
- Our Sorica is one way, but the operators open it in parts: the chairlift part at the bottom (some 700 m) and the rest from the gondola's
  top. "Sorica Sosire" or "Sorica Telescaun" open doesn't mean all of Sorica is. The same goes for Cazacu and its drag lift part.

## Message to the resort
Sent to the town's tourism centre by a person on 2026-12-25. No answer yet: don't send it again. It could go to SUSA and Azuga Turism too.

> Bună ziua,
>
> Suntem echipa Pistio (pistioapp.com), o aplicație pentru schiori. Am vrea să le arătăm celor care schiază la Azuga ce
> pârtii și instalații sunt deschise, exact cum le publicați dumneavoastră, cu link către site-ul info-turism-azuga.ro.
>
> Serverul nostru ar citi pagina „Stare pârtii” cel mult o dată la 15 minute, și doar când sunt schiori la Azuga. Acum, site-ul
> îi cere uneori o verificare de browser. Ne puteți permite accesul (ne prezentăm ca „Pistio-Server/1.0”)? Ne-ar ajuta mult și
> ca pagina să arate data ultimei actualizări și telescaunul Sorica.
>
> Vă mulțumim și vă dorim un sezon frumos!

## Message to Unde Schiem
The draft in Sinaia's notes (ska-249b71bbd0) was sent on 2026-12-25 and asks about Azuga too.
