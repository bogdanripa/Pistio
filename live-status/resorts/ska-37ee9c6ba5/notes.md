# SkiWelt Wilder Kaiser - Brixental (ska-37ee9c6ba5)

**State:** working, since 2026-12-31. 79 of 83 lifts and 152 of 229 slopes matched.
**Operator:** the mountain railway companies of Brixen, Ellmau-Going, Hopfgarten-Itter, Scheffau, Söll and Westendorf, together as the SkiWelt. The site's imprint names SkiWelt Wilder Kaiser - Brixental Marketing GmbH, Söll. The lift numbers and names are the ones on our map.
**Source:** official. The two lists behind https://www.skiwelt.at/de/liftstatus.html and https://www.skiwelt.at/de/pistenstatus.html: open JSON on www.skiwelt.at, one request each (133 and 124 KB), no key. robots.txt allows everything but `/preview.newsletter`.
The imprint says "Sämtliche Texte, Grafiken und Bilder sind urheberrechtlich geschützt; eine Verwendung ist nur mit ausdrücklicher Genehmigung [...] zulässig" (https://www.skiwelt.at/de/impressum.html). It says nothing about automated reading. We take only the statuses and link the page. There's no agreement.

**What its words mean** (the names are in the page's scripts):

| Lifts | Slopes | On the page | Ours |
| --- | --- | --- | --- |
| `opened` | 1 | Geöffnet | `open`, for a lift within today's hours |
| `closed` | 2 | Geschlossen | `closed` |
| `restricted` | 3 | Gesperrt | `closed` |
| `openedpartly` | 4 | Teilgeöffnet | `unknown` |
| `inpreparation` | 5 | In Vorbereitung | `unknown` |
| `underconstruction` | 6 | In Bau | `closed` |
| `technicaldisorder` | 7 | Störung | `hold` |

Only opened, closed and openedpartly were seen. The page draws everything but 1 with the closed icon.

- "Open" means that the lift runs today: at 8:20 lifts that start at 9:00 already had it. So `read()` uses each lift's own hours, which come with the list, by date and weekday (Monday is the first bit): `scheduled` before them, `closed` after them.
- Hexenwasser, Hexen6er and Hans im Glück have floodlit evenings, Wednesday to Saturday, given as one span until 21:30, though the evening starts at 18:30. Between 16:30 and 18:15 they are `unknown`. The Astbergbahn has its evening as a span of its own.
- Six small lifts have no hours for today (4, 9, 10, 17, 46, 82). They keep the board's word until 16:30, then `unknown`. Lift 17's period from 31 December has a wrong year on the site.
- Midday breaks (some conveyors, 12 to 13) are only in a remark and aren't read.
- Each list has its own `lastUpdate`, in local time without a zone. The lifts' one moved from 8:16 to 8:20 and 8:30, the slopes' one stayed at 8:16. We give the older one.
- Asked with `season=winter`, the slope list leaves out five slopes. The page asks without it, and so do we.

**Hours:** `hours` in `connector.json` holds each lift's widest winter span from the same list; `read()` has the exact ones. `until` is 29 March 2027, the last day most lifts give.

**Compared on 2026-12-31 around 8:30** with both pages in a browser: 83 of 83 lifts and 224 of 224 slopes had the same open or closed icon. The five slopes added after that are on the page too. It was before most lifts opened. The day, evening and February hours were tried with the saved answer and another time, not live.

**Itter**, which the skier named: lifts 30 Salvistabahn, 33 Tellerschlepplift Salvista and 31 Kasbichlbahn, and slopes 30 Talabfahrt Itter and 30a Piste Kleine Salve are matched. Slope 33 isn't on our map by name.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-31 | the two lists on skiwelt.at | work | - |
| 2026-12-31 | https://www.kitzbueheler-alpen.com/de/bri/aktuelles/geoeffnete-lifte.html (tourist office) | no lift by name in its HTML; not needed, the operator's own is better | only if skiwelt.at closes |
| 2026-12-31 | skimap.skiwelt.at, the drawn map | a panorama without coordinates, no help with matching | never |

The town halls' sites weren't looked at: the operator's own list covers its lifts and slopes.

## Matched by hand
The rest of the pairs whose names differ have the same number and the same name but for the type of lift ("8er Gondelbahn"), a word like "Abfahrt", or a name that OpenStreetMap has and our map leaves out (97b, 98, 102a and the like), with the same colour. Lengths: theirs, then ours.

| Theirs | Ours | How we know |
| --- | --- | --- |
| 58 Hexenteppich 1 | 58 Hexenteppich II | number, conveyor, 120 and 118 m (the I and II are the other way round) |
| 59 Hexenteppich 2 | 59 Hexenteppich I | number, conveyor, 63 and 57 m |
| 82 Vetterstätt Zauberteppich | 82 Sternfeld Übungslift | number, 120 and 119 m, below the Vetterstätt lift |
| 33 Tellerschlepplift Salvista | Tellerlift Salvista | name and type, 438 and 414 m |
| 74 Babylift Schwoich | 74 Übungslift Hochfeld | number, Schwoich, 125 and 119 m |
| 7 Geschwindigkeitsmessstrecke Brixen | Geschwindigkeits-Messstrecke Filzboden | name; their number 7 is the Filzboden slope it lies on |
| 18 Direttissima - Jochbahn | Skiroute 18 | number, ski route, starts at the top of the Jochbahn |
| 21a Rigi-Mittelstation Hopfgarten | 21a Hohe Salve - Rigi - Mittelstation | number and name, red |
| 21b Rigi-Mittelstation Hopfgarten | 21b Hohe Salve - Rigi - Mittelstation | number and name, red |
| 22 Hohe Salve - Rigi | 22 Rigiabfahrt, 22 Hohe Salve - Rigi | number and name, red, 1043 and 940 m |
| 25a Foischingabfahrt | 25 Foischingabfahrt a, 25a Foischingabfahrt | letter and name, blue, 2472 and 2182 m together |
| 26 Skiroute Klaus | 26 - Skiweg Klaus | number and name, 638 and 637 m |
| 27a Zauberteppich Högerfeld | Högerfeld | name, by its conveyor |
| 27b Zauberteppich Bodenschmied | 27b Bodenschmiedfeld | number and name, by its conveyor |
| 30a Piste Kleine Salve | 30a | number, blue, from the top of the Salvistabahn, 620 and 498 m |
| 31c Skiroute Hexen6er-Kasbichl | Skiroute 31 | ski route, number, from the Hexen6er to the Kasbichl lift, 320 and 396 m |
| 40 Familienabfahrt | 40 Hochsöll Foisching | number, blue, down to Söll, 3830 and 3590 m. Our Familienabfahrt is in Westendorf (110c) |
| 40a Talabfahrt Söll | 40a Hochsöll | number, red, from Hochsöll down to Söll |
| 42a Gipfel - Hangbrücke | 42a Lärchenhang | number, black, on the Hohe Salve |
| 43a Skiweg Keat Siller - Hochsöll | 43a Keat-Antlasseeabfahrt | number, blue, 3290 and 3230 m |
| 47 Hans im Glück Abfahrt | 47 Salvenmoos | number, blue, from the top of Hans im Glück |
| 51 Siller-Keat | 51 Silleralmabfahrt | number, red, by the Siller-Keat lift |
| 51a Siller-Keat | 51a Silleralmabfahrt | number, red, 2747 and 2810 m |
| 82 Zauberteppich Vetterstätt | 82 Sternfeld Abfahrten | number, blue, 130 and 135 m |
| 84 Vetterstättlift | 84 Vetterstätt Abfahrten | number, red, 1606 and 1562 m together; theirs is one, so are the two of ours |
| 100 Astbergbahn Talabfahrt Viehap | 100 "Viehalp" and 100 | number, red; the second has the same name on OpenStreetMap |
| 60 Abfahrt Hochlechen | 60 | red, called Abfahrt Hochlechen on OpenStreetMap |
| 61 Brandstadl Talabfahrt | 61 Brandstadl Talabfahrt Knollern | number and name, blue, 1890 and 1932 m |
| 62 Verbindung Tanzboden - Scheffau | 62 | number, from the Tanzboden lift towards Scheffau, 388 and 413 m |
| 60 Verbindung Tanzboden - Scheffau Mittelstation | Skiroute 60 | number, ski route, from the foot of the Tanzboden lift |
| 67 Eiberg II - Abfahrt | 68 Eiberg II - Abfahrten | name, red, by the Eiberg lift (renumbered) |
| 67a Verbindung Südhang Osthang | 68a Verbindung Südhang Osthang | name, blue, 756 and 672 m (renumbered) |
| 117b Höhninger Abfahrt | 117b and 117 Höhninger Abfahrt | name and place, 786 and 717 m |
| 118 Windaubergabfahrt II | 118, 118a Windaubergabfahrt II | number and name, red, by the Windauberg lift |
| 110c Familienabfahrt | Familienabfahrt | name, blue, in Westendorf between the two Alpenrosen lifts |
| 117a Neuhögen Steilhang | 117a Neuhögen Abfahrt | number and name, red, 152 and 156 m |
| 80f Jägerhütte Umfahrung | 80f Skiweg Hartkaiser Talabfahrt | number, blue, joins the 80d from the Jägerhütte, 608 and 675 m |
| 120 Ki-West Abfahrt Steilhang Haas Höhe | 120 Ki-West Abfahrt (black) | number, the only black part, 301 and 316 m |

## Closed for good
None on our list.

## Not matched
Lifts, not on our map: "39 Pfaringlift"; "36 Förderband Kelchsau"; "Mühlbichl (Übungsbereich im Dorf)"; "89c Ellmi´s Zauberteppich III".

Ours is one line for several of theirs, or theirs share a number, so which part is which isn't clear: "80a Harmstätt"; "80a Steilhang"; "80a Speicherteich Hartkaiser rot"; "99 Tanzbodenbahn"; "99a Tanzboden Abfahrt"; "99b Tanzbodenbahn"; "99 Abfahrt Funpark Kaiserpark"; "70 Mulden - Abfahrten"; "70 Mulden - Abfahrten"; "114 Talkaserabfahrt I"; "114 Talkaserabfahrt II"; "84 Vetterstättlift"; "80c Talabfahrt Fraunwalden".

Number and length don't agree with ours, or only one sign: "24b Schernthannabfahrt"; "25b Foischingabfahrt"; "31a Kraftalm - Kasbichl"; "31a Kraftalm - Kasbichl"; "80e Schmiedalm zur Rübezahlalm"; "97a Asten"; "62 nach Scheffau"; "60 Brandstadl Skiroute"; "126 Schneeberg"; "24,25 Skiweg Schernthann Wildbichl - Foisching"; "80 Talabfahrt bis Mittelstation"; "91a Ellmis 6er".

No slope of ours with that name (links, bypasses, fun and training slopes, practice areas): "7 Umfahrung"; "2 Rennstrecke Brixen"; "11 Umfahrung Marast"; "6a Umfahrung Otten"; "36 Förderband Kelchsau Piste"; "39 Pfaringlift Piste"; "33 Tellerschlepplift-Salvista Abfahrt"; "43 Trainingsstrecke Keat"; "Hexenwelle"; "Boardercross - Red Viper"; "Hans im Glück Skiparcours"; "58 Hexenteppich Abfahrt"; "Trainingsstrecke Stöckl"; "89c Ellmi´s Zauberteppich Abfahrt III"; "97e Freeride Strecke"; "Trainingsstrecke Ellmau"; "89a Ellmi's Zauberteppich Abfahrt I"; "89b Ellmi's Zauberteppich Abfahrt II"; "100c Umfahrung Steilhang"; "107 Maxilift"; "Verbindung Köglbahn-Almbahn"; "64a Verbindung Tanzboden - Osthang"; "Wellenbahn"; "Verbindung Dorf"; "78 Verbindung Ostlift - Übungslift Berg"; "72 Skiroute Hochalm"; "Kinderkaiserland"; "Skiweg Kummereralm"; "Überfahrt Südhang"; "Verbindung Parkplatz 4 - 4 EUB"; "99 Verbindung Brandstadl Tanzboden"; "74 Übungspiste Hochfeld-Schwoich"; "110 Umfahrung Alpe Seite"; "119d Fun Park - Big Playground ©"; "114 Trainingsstrecke Talkaser"; "Alte Mittelstation bis Kälberpoint"; "Bichling Abfahrt"; "119a Gampenkogel Abfahrt II Umfahrung"; "Skiweg Fleiding"; "Verbindung Neuhögen - Fleiding"; "Skiweg Mayerhof"; "Skiweg Chor - Talkaser"; "Verbindung Fleidingabfahrt zur 111er Abfahrt"; "Verbindung Samerfeld"; "Verbindung Übungswiese zur Alpenrosenbahn"; "Zufahrt Funpark"; "Mini Playground ©"; "119b Fun Park - Jump-Line"; "119c Fun Park - Jib-Line"; "110 d Verbindung Familienabfahrt - 110a Hollernabfahrt"; "110 Umfahrung Dorferwald"; "126 Skiweg Schneeberg Berg".

**Ours without a row:** lifts 85 Bärenlift, 109 Wagnerfeld and 9a Förderband Hochbrixen. Ours called "99", "80a", "61" (upper part), "30, 40", "21,22" and "31" are left out on purpose: they're several of theirs, or shared by slopes.
KitzSki's lifts (B, D and E numbers: Pengelstein, Fleckalm, Maierl, Gaisberg and so on) and slopes 16 to 43 on the Kirchberg and Kitzbühel side are on this map too. They're another company's, and this board doesn't list them. Kitzbühel's own connector is the place for them. Their slope numbers repeat the SkiWelt's: never match by number alone there.
