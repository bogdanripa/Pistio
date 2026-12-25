# Poiana Brașov (ska-e057dafbfd)

**State:** not yet, since 2026-12-25. No connector.
**Operator:** Ana Teleferic: anateleferic.ro leads to its site discoverpoiana.ro, which names it and has pages for the lifts, slopes
and webcams. The town hall of Brașov (Primăria) announces openings, and skibv.ro sells the ski passes.
**Source:** none yet. The operator's board turns robots away. The one open copy of it, zapada.ro, disagreed with the town hall on the
day we looked, so we don't use it for now.

## zapada.ro, the best candidate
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
- What would settle it: Sulinar shown open there while the town hall says so, and one more change of a slope that matches the news.
- If used: Lupului Superior is only the upper part of Lupului, so find which of our ways that is first.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-25 | discoverpoiana.ro, the operator | Home page and /ro/instalatii came (the second only links to the lift lists of Brașov and Poiana), then /ro/partii gave the "One moment, please... your request is being verified" check with status 200. We stopped there; its lift list wasn't asked for | When the operator says yes |
| 2026-12-25 | zapada.ro | See above | 2026-12-26, or when Sulinar shows as open there |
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
Nothing yet.

## Not matched
Nothing yet, as there is no board. Our map has two Sulinar, two Lupului and many slopes without a name here.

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
