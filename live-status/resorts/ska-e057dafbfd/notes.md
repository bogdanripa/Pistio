# Poiana Brașov (ska-e057dafbfd)

**State:** working, since 2026-12-27.
**Operator:** Ana Teleferic: anateleferic.ro leads to its site discoverpoiana.ro, which names it and has pages for the lifts, slopes
and webcams. The town hall of Brașov (Primăria) announces openings, and skibv.ro sells the ski passes.
**Source:** the town hall's own page, official: 6 slopes in two zones and 11 lifts, by name, in plain HTML. See the next part.

## www.brasovcity.ro, in use
https://www.brasovcity.ro/vino-la-ski/starea-partiilor-si-a-instalatiilor, "Starea pârtiilor și a instalațiilor". A person found it, and
saved it from a browser on 2026-12-27 at 11:01. The connector and its fixture were written from that copy.
- **You are Claude, so don't fetch this site by any means**: browser, curl, a search tool, `try.mjs`, a script. robots.txt (read on 2026-12-27)
  has `Disallow: /` for a list of AI robots by name, with ClaudeBot, Claude-User and anthropic-ai among them, and closes nothing to
  everybody else. Our server ("Pistio-Server/1.0") may read it. **To repair the connector, ask a person for a new saved copy** (Cmd+S, HTML only).
- Words: "Deschisă" is open, "Închisă" closed; lifts "Funcționează" open, "Nu funcționează" closed. "Deschisă cu restricții" (Drumul Roșu that
  day) is open too: the page has it groomed and in good condition, with warnings for thin snow and stones. Anything else is unknown.
- Each of the three lists has its own date, without a time. At 11:01 the slopes had the 27th, the lifts still the 26th. So an "open" from the
  day before is believed. Until 2026-12-29 only from 10:00, but the lists come out after the lifts start: skiers there at 9:15 that day saw nothing in the app
  while the page had statuses. On 2027-01-01 at 14:16 all three
  lists were still from 2026-12-30, with slopes and lifts open, and the app showed nothing again. So a slope's "open" counts for 3 days now
  (`SLOPE_DAYS`), and `listDay` tells skiers which day the list is from. Older than that it's unknown.
  "Closed" always counts. `updatedAt` is left out, since a day isn't a time.
- The lifts' date lags behind: on 2026-12-28 at 10:21 the slopes' list was current with five open, and the lifts' still older than the 27th. So it seems to
  move only when a lift changes. A lift's "open" is therefore believed for up to 7 days, on a day with an open slope in a current list. A lift that stops
  without the town hall changing its list would still show as open. **If that's seen, shorten `LIFT_DAYS`.**
- Lupului has two lines, one per zone, as on the page. Our map has it in two as well (server/lupului.js), at the point where a way
  leaves it for the bottom of the Ruia chairlift: the news (Agerpres and bizbrasov, 2026-12-24) says the upper slopes come out there.
  Nobody states the zones' limit, so we took the first way off to Ruia. All of Lupului below it goes with the lower zone.
- Sulinar and Drumul Roșu are in both zones too, and we found nothing about where theirs meet. While the zones agree they're one line.
  When they differ there are two, and all our ways of the slope go with the closed one, so no route leads down a closed part. The
  open one is then only a line in the list ("Sulinar, zona superioară", for example), without a place on the map.
- `hours` and `closes` are left out: the news gives 9:00 to 16:00 Sunday to Thursday and to 16:30 on Friday and Saturday, with other hours on
  holidays, and nothing per lift. So an "open" isn't corrected after closing time.
- The footer's copyright line asks for consent to reproduce pictures and articles. Nothing about automated reading.

**Compared on 2026-12-27:** all 21 statuses with the saved page, and those in view with a person's screenshot from 10:55. The same.

## starepartii.brasovcity.ro
The town hall's own page, "Starea zilnică a pârtiilor" (daily state of the slopes). Its certificate is the municipality's.
- On 2026-12-25 around 17:35 it closed the connection without a word, right after the secure handshake: for robots.txt, for the page with
  our server's name, and in the browser. So we haven't seen the page or its robots.txt. We don't know if it's down, or refuses
  addresses like this container's.
- A search engine's summary said its table was from March 2026. We couldn't check that. It may not be kept up this winter.
- On 2026-12-27 at 10:55 the same: robots.txt got an empty answer. Asked once, then left alone.
- What would help: a person opens it in an ordinary browser, and says whether it opens, which date it shows, and whether it lists slopes
  and lifts by name. If it's current, see whether our server gets an answer. If only our server is refused, ask the town hall.

## zapada.ro, open to us but wrong
https://zapada.ro/statiune/poiana-brasov/, a third party: 7 slopes by name in the plain HTML (`id="partii"`), no lift statuses.
- It reads the operator's slope page every hour and links to it ("Sursa: discoverpoiana.ro"). It gives the time it looked ("verificat
  25.12, ora 11:17"), and says that the operator's page doesn't tell when that was updated. So the time isn't the statuses' age.
- Words: `indicator da` / "deschisă" is open, `indicator nu` / "închisă" closed.
- robots.txt closes only /admin, /cont/, /cazare/ and /insigna/. Its about page says nothing against automated reading.
- On 2026-12-25, at 10:17 and again at 11:17: Lupului Superior, Drumul Roșu, Bradul and Stadion open; Sulinar, Kanzel and
  Subteleferic closed.
- Why it's out for now: on 24 December the town hall announced that Sulinar opened that day (Agerpres, Monitorul Expres and Radio
  Târgu Mureș all carried it), with the way down over the last part of Subteleferic. Unde Schiem's total on 25 December was 5 of 9
  open, one more than here. We found nothing saying Sulinar closed again. We couldn't see the operator's own page, so we don't know
  whether it's outdated, zapada.ro misreads it, or Sulinar really was closed that morning.
- Second look, the same day at 17:17 by its clock: the same seven statuses, Sulinar still closed. Observator's report of that day (11:30)
  says that people ski the whole length of Drumul Roșu and Sulinar down to the resort. So its Sulinar was wrong that day, most likely
  because the operator's page wasn't updated.
- Third look, 2026-12-27 (checked by them at 10:17 that day): the same seven statuses again, Sulinar still closed. The day before, Știri
  din Brașov (09:43) listed Sulinar, Bradul, Stadion, Drumul Roșu and Lupului down to the Ruia chairlift as open. We found no report for
  the 27th itself, and none that says Sulinar closed again.
- A search engine's summary of the operator's own slope page also said Sulinar was closed. So most likely zapada.ro copies it rightly and
  the operator doesn't keep that page up. If so, reading the operator's page wouldn't help either: check that first if they let us in.
- What would settle it: Sulinar shown open there while the news says so, and one more change of a slope that matches the news.
- If used: Lupului Superior is only the upper part of Lupului, so find which of our ways that is first.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-25 | discoverpoiana.ro, the operator | Home page and /ro/instalatii came (the second only links to the lift lists of Brașov and Poiana), then /ro/partii gave the "One moment, please... your request is being verified" check with status 200. We stopped there; its lift list wasn't asked for | When the operator says yes |
| 2026-12-25 | zapada.ro, twice | See above: Sulinar closed there while it was open | See the next row |
| 2026-12-27 | zapada.ro, third look | Unchanged since the 25th, Sulinar still closed | One look from 2027-01-03, or when the operator says its slope page is kept up |
| 2026-12-25 | starepartii.brasovcity.ro, the town hall | See above: the connection is closed without an answer | See the next row |
| 2026-12-27 | starepartii.brasovcity.ro again | robots.txt: connection closed without an answer, as before | Only when a person has seen that it opens and is current |
| 2026-12-27 | pobv.ro, a site about the resort; we don't know whose. A search engine's summary gave it a slope status dated 26 December | The "One moment, please" check, already for robots.txt. Nothing else asked for | When they give us access |
| 2026-12-27 | www.brasovcity.ro, the town hall's status page | See above | in use |
| 2026-12-25 | skibv.ro, the ski pass shop | The same check | When they say yes |
| 2026-12-25 | poianabrasov.com | Its certificate has expired; not opened | never |
| 2026-12-25 | undeschiem.ro (Unde Schiem) | The resort's page and robots.txt gave the check, though the home page and terms came | When they give us access |
| 2026-12-25 | InfoAlpin | Slope by slope only for Azuga, Bușteni, Predeal and Sinaia. For Poiana Brașov only a total, from Unde Schiem | When it has a /starea-partiilor/ page for it |
| 2026-12-25 | schipoianabrasov.ro | A table of all lifts and slopes "from the town hall's website", but last updated 21.07.2026, all closed | When its date is of this winter |
| 2026-12-25 | webcamromania.ro | Opening hours by lift, copied from the operator the day before. Not live statuses | never |
| 2026-12-25 | mountlift.com | The check | never |
| 2026-12-25 | bergfex.com | 403, "Just a moment" | never |
| 2026-12-25 | skiresort.info, onthesnow.co.uk | Only totals (4 of 10 and 4 of 11 lifts), from 24 and 23 December | never |
| 2026-12-25 | News sites | Say which slopes and lifts run, in free text, some days | never: news isn't a live source |

## Matched by hand
| Theirs | Ours | How we know |
| --- | --- | --- |
| Telecabina Capra Neagră | Capra Neagră (osm-way-43797777) | Same name, cable car on both |
| Telecabina Kanzel | Kanzel (osm-way-39125781) | Same name, cable car on both |
| Telegondola | Postăvarul Expres (osm-way-151628773) | Our only gondola, and its bottom station is called "Telegondola" on our map |
| Telescaun Ruia | Ruia (osm-way-151628760) | Same name, chairlift. Not the drag lift Ruia (osm-way-238475461) |
| Teleschi Bradul | Bradul (osm-way-1280027867) | Same name, drag lift on both |
| Teleschi Stadion | Stadion (osm-way-151628796) | Same name, drag lift on both |
| Teleschi Ruia | Ruia (osm-way-238475461) | Same name, drag lift on both |
| Telescaun Lupului | Lupului (I) (osm-way-208567770) | Same name, chairlift on both |
| Bradul | Bradul 6, three ways | Same name, easy, beside the Bradul drag lift |
| Lupului, zona superioară | the first 930 m of the long difficult Lupului (osm-way-700000208664632, our own id) | See above |
| Lupului, zona inferioară | the rest of it (osm-way-208664632, 1.9 km) and the two easy ways (osm-way-361418354, osm-way-702431747) | See above; the easy ones lie wholly at the bottom |

Sulinar, Drumul Roșu and Subteleferic are
all our ways of that name. Subteleferic is listed only in the lower zone, but our ways start at the top: taken as the whole slope.

## Not matched
Covor Rulant, Teleschi Kanzel and Teleschi Subteleferic: our map has no such lifts. Ours that the page doesn't cover: the slopes without a name.

## Message to the resort
Sent to Ana Teleferic by a person on 2026-12-25. No answer yet: don't send it again.

> Bună ziua,
>
> Suntem Pistio, o aplicație pentru schiori. Am dori să le arătăm celor aflați în Poiana Brașov ce pârtii și instalații sunt deschise
> acum, cu numele dumneavoastră ca sursă și cu link către discoverpoiana.ro. Pagina dumneavoastră cere o verificare pe care serverul
> nostru nu o poate trece, și nu vrem să o ocolim. Ne puteți permite accesul la starea pârtiilor și a instalațiilor, printr-un fișier
> sau o adresă pe care să o citim la câteva minute?
>
> Vă mulțumim!
