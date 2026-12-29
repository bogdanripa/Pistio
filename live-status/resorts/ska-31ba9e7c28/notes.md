# Hochkönig (ska-31ba9e7c28)

**State:** working since 2026-12-29, from the resort's own status page.
**Operator:** Aberg - Hinterthal - Bergbahnen AG (Maria Alm) and Hochkönig Bergbahnen GmbH (Mühlbach). Both own part of Hochkönig Tourismus GmbH, which
runs www.hochkoenig.at (its imprint and privacy page say so). The lifts on it have the names, types and lengths of ours.
**Source:** https://www.hochkoenig.at/de/winter/skigebiet/lift-und-pistenstatus.html, official. 35 lifts and 52 slopes, one request (540 KB), no key.
- The lists are JSON inside the plain HTML: one of lifts and one of slopes for each of Maria Alm, Hinterreit, Dienten, Mühlbach and Hochkeil.
- `state`: the page's script draws `1` as "Geöffnet" (open) and everything else as "Geschlossen". Seen: 1 and 2. We take 2 as closed, any other number as `unknown`.
  There's no sign for wind or for "opens later".
- Age: under each list, "Zuletzt aktualisiert am" with date and time. The parts differ (08:30 and 08:19 today), we give the oldest.
- Left out: "Aufstiegsspur", four tracks for walking up. They're of the type `skiroute`, like "Skiweg Mühlbach", which we keep.
- Terms: robots.txt is open to everybody. The imprint has a copyright line and nothing on automated reading. We have no agreement.

**Hours:** the tables on the same page. The first runs until 31 January 2027; from 1 February many lifts open earlier (some at 08:00), so `until` is 31 January on purpose:
**the hours need an update then**. The season goes to 29 March, with part of the Aberg until 4 April. For Hinterreit the table says 08:30 and the list 09:00: we use 08:30.

**Compared on 2026-12-29 around 9:20:** all 87 rows with the page drawn in a browser: the same (two closed: 1 Ostabfahrt, 26 Nordabfahrt).
What the page does after closing time, or in a storm, wasn't seen. An old question-and-answer text in the page's data lists fewer lifts as "open daily": it isn't live, and not used.

**When "closed" becomes `unknown`:** some slopes carry a part that others need. While one of those is open, their "closed" is `unknown` (`NEEDED_BY` in the connector).
1 Schneebergabfahrt and 1 Karbachalmabfahrt are one line on our map (72921930), so it's only known when both say the same.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-29 | hochkoenig.at, "Lift- & Pistenstatus" | Works, see Source | in use |
| 2026-12-29 | skiamade.com, its list for Hochkönig | The same address as for other resorts answers with an overview (35 lifts), not the list by name. Looked no further | if the source goes away: its pages for Maria Alm, Dienten and Mühlbach |

## Matched by hand
How we know: the operator's piste map 2026/27 (a PDF on the same page), and the places and lengths of our ways on OpenStreetMap. Lifts that only differ by "-bahn" or
"- Hochkeil", with the same type, aren't listed. The others:

| Theirs | Ours | How we know |
| --- | --- | --- |
| Babylift Natrun (belt) | Babylift Natrun (rope tow) | Name, 100 m and 94 m |
| Babylift Zachhof | Zachhof Babylift | Name, drag lift at the same place on the map |
| 23 Karliftabfahrt oberer Teil | Karlift Nr.23 Oberer Teil | Number, 850 m and 838 m |
| Übungslift Hintermoos (slope) | 10b ÜL Hintermoos | Name, blue, along that lift |
| 14a Skiweg Bürglalm | 14a Skiweg Wastlhöhe | Number, and its course on the map from the top of Bürglalm; 4850 m, and about 4780 m with the last part to the village |
| 14b Skiweg Bürglalm-Zachhofalm | part of 14 Abfahrt Wastlhöhe (from 1207428662 to 1205416418) | Blue on the map, from under the top of Bürglalm across 13a to 13. The rest of our 14 has the 1300 m of theirs |
| 21 Gabühelabfahrt | 21 Gabühelabfahrt and 21 Gabühel | Number, red, one line on the map; 2150 m and 2130 m |
| Liebenauabfahrten | ÜL Liebenau | Both sides of Liebenaulift; 835 m and 846 m |
| 26a Skiweg Natrun | 26a Skiweg Natrun and 26a Nordabfahrt | Number, blue, one line on the map; 1800 m and about 2000 m |
| 9 Sonnbergabfahrt | also 9 Skibrücke Sonnberg - Aberg | Number, the end of the same line |
| 10 Familienabfahrt Aberg | also the 35 m without a number | Name, the gap in the same line |
| 1a Easy Route | 1a Familienabfahrt | Number, blue; 3477 m and 3470 m |
| 1 Karbachalmabfahrt | 144068780, 144068781, 1283858390 of 1 Schneebergabfahrt | Number, blue, the lower loops on the map between Karbachalm and Fellersbachalm |
| Skiweg Mühlbach | Skiweg ins Zentrum | The one ski route on the map from the foot of Karbachalm to the village |

## Closed for good
None on our list.

## Not matched
- Not on our map: the lifts Hinterreit I, Hinterreit II, Übungslift Hinterreit, Zauberteppich Zachhof Babylift, Roßwieslift - Hochkeil, Arthurhauslift - Hochkeil,
  Mahdlift - Hochkeil; the slopes Hinterreit I Rechte Abfahrt, Hinterreit II Linke Abfahrt, Hinterreit II Rechte Abfahrt, Übungswiese Arturhaus - Hochkeil,
  1 Hochkeilpiste - Hochkeil, 2 Rosswiesabfahrt - Hochkeil.
- Umfahrung Zachhofalm Steilhang: no length given, and we have no such name.
- Skiweg Wastlhöhe: theirs is 800 m; ours of that name is 4.2 km and is their 14a.
- Skiweg Zachhof-Babylift-Dorf: most likely our 194107975, but 14a uses it too.
- Skiweg Zachhof-Babylift-Zufahrt: theirs is 1200 m, our Skiweg Zachhof Babylift 495 m.

Ours, not on their list: Sonnleitenlift with slopes 32 and 33 (on the piste map and in the hours, but without a status), and Toni's Übungslift.

Short pieces that several slopes need are left out on purpose, also where they carry one slope's name: at the tops of Natrun, Gabühel, Zachhofalm, Bürglalm and Dachegg, at the
feet of Dachegg, Fellersbach (1 and 2), Bürglalm (14, 14a), Schwarzeckalm and Sonnbergbahn, the way to the foot of Wastlhöhelift, the last 230 m of 1a, the link from 25 to
Natrunbahn, and 32019053, which is 29 and 30 at once.
