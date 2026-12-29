# Schladming Dachstein (ska-1fd29b0215)

**State:** working since 2026-12-29, from the tourist office's page for each mountain.
**Operator:** several companies: Planai-Hochwurzen-Bahnen (Planai, Hochwurzen, Dachstein Gletscher, by their sites), Hauser Kaibling, Reiteralm Bergbahnen (Reiteralm and Fageralm), and those
of Rittisberg in Ramsau and Galsterberg. The tourist office, Tourismusverband Schladming-Dachstein, publishes the lifts and slopes of all of them, and planai.at has the same page for its own mountains.
**Source:** https://www.schladming-dachstein.at/de/info-und-service/betriebszeiten-bergbahnen-winter, official. One page per mountain has its lifts and slopes together, in plain HTML: 8 requests,
and one more for the edge of Filzmoos. 72 lifts and 134 slopes.
- Words, from the page's legend and the marks' classes: `open` ("geöffnet") is open, `closed` ("geschlossen") closed, `maintenance` ("Wartung") closed; we only saw that one in the legend. There's no
  mark for wind or "opens later".
- Ids: mountain, kind, number with name, and for slopes the colour, as some names are there in two colours. The page has no ids of its own.
- Left out, as they aren't slopes or lifts: the extras (parks, walks, sledge runs, timed tracks), rows that start with "Skitour", "Nachtskifahren Hochwurzen", the lift row "Skischaukel Schladming"
  (it has no heights or hours), and the glacier's "slopes", which are cross-country tracks and ski tours.
- Age: the page gives no time for its statuses, so `updatedAt` is left out. They do follow the day: the glacier's lift was 0 of 1 in the overview's copy of 00:02 and open at 9:01 on 2026-12-29.
- **Don't use the `.md` version** of these pages: it has no status per lift, and the overview's was from midnight.
- Terms: robots.txt is open to everybody. The imprint (https://www.schladming-dachstein.at/de/footer/impressum) says: "Die Informationen sind nur für die persönliche Verwendung bestimmt. Jede weitere
  Nutzung, insbesondere die Speicherung in Datenbanken [...] ohne Zustimmung der jeweiligen Organisation, ist untersagt." Nothing on automated reading was found. We have no agreement.
  **Non-commercial use only**

**Filzmoos:** our map reaches over to Papageno, Grossberg, Bögrain and Rettenegg. They come from filzmoos.ski's feed, with the ids and ways of ska-f9f0996b40, whose notes say more.

**Hours:** those on the page for each lift. Reiteralm and Fageralm: https://www.reiteralm.at/de/info-und-service/betriebszeiten (Silver Jet from 7:45, as on weekends; 8:15 on other days). Gipfelbahn
Hochwurzen has its last evening closing, 21:30: it also runs 19:00 to 21:30 on most evenings (https://www.planai.at/de/info-service/oeffnungs-betriebszeiten). Lifts without hours on the page
(Hopsi and carpets, Übungslift at Hauser Kaibling) have the usual 8:30 to 16:00. Seasons end on 4 April (Planai, Hochwurzen, Hauser Kaibling, Galsterberg), 11 April (Reiteralm) and 29 March (Fageralm).
`until` is 28 March 2027, Filzmoos' last day, the first of them. `closes` is left out, as the mountains differ.

**Slopes others need:** `NEEDED_BY` in `connector.js`, from which ways touch which on OpenStreetMap. When such a slope is closed and one that needs a stretch of it is open, its "closed" is `unknown`.
On 2026-12-29 this changed nothing.

**Compared on 2026-12-29, 9:02 to 9:09:** all rows of the eight pages in a browser have the same marks as in the HTML we read. Ski amadé's lists of Planai, Hochwurzen, Hauser Kaibling, Reiteralm,
Galsterberg and Ramsau have the same statuses for every lift and slope we could pair by name (for "3D Skiweg Prenner-FIS" we couldn't read theirs). What the page does after closing time wasn't seen.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-29 | schladming-dachstein.at, a page per mountain | Works, see Source | in use |
| 2026-12-29 | skiamade.com, facilities per mountain (`schladming-dachstein/<mountain>/anlagen`) | Works, same statuses, no time. Lifts and slopes are separate requests, so eight mountains need 16, more than our 10. Its page for the whole region has only totals | if the first one goes away, for the biggest mountains |
| 2026-12-29 | planai.at, "Bergbericht" | Works, the same page for Planai | if the first one goes away |
| 2026-12-29 | winter.intermaps.com/schladming_dachstein, the panorama the pages link to | Not opened: not needed | not needed |

## Matched by hand
Same name and number, only with a letter, the mountain or the lift's type added ("G Fastenberg 6er", "Silver Jet, 8er Seilbahn", "Skiroute 43"), same type or colour: not listed. The others:

| Theirs | Ours | How we know |
| --- | --- | --- |
| 8er-Gondelbahn Hauser Kaibling | Hauser Kaiblingbahn | Gondola, name, from the valley (728 m) to the middle |
| Tauern-Seilbahn | Schladminger Tauern Seilbahn | Name, and the only cable car there |
| Übungslift (Hauser Kaibling), Übungslift Reiteralm | Übungslift, one way each | Our two of that name are one on each mountain |
| Planai West | Planai West I and II | Theirs goes from 750 to 1390 m, both our sections |
| Dachstein Gletscherbahn | Dachstein Südwandbahn | The only cable car there, from the foot of the south face to the glacier |
| 10er Gondelbahn Rittisberg | Rittisbergbahn | Mixed lift with gondolas, the only one there; name |
| Sepp'n Jet, Gasselhöhebahn II | Sepp'n Jet Reiteralm II, Gasselhöhe II | Name, chairlifts |
| Übungswiese (carpet) | Kinderland-Lift | The only carpet we have at Reiteralm; it serves our "Kinderland-Piste - Übungswiese" |
| 1a WM Startstrecke | 3a Startstrecke WM-Abfahrt | Name, red, joins 1 WM Herrenstrecke |
| 9a Burgstallalm Ostabfahrt | 9a Burgstallalmabfahrt | Number, red, joins 9 |
| 6 Jagerabfahrt | 6 Über die freien Wiesen | Number, black, and 6a "Skiweg zur Jagerabfahrt" leads into it |
| 24a Rauner Skiweg | 14 Skiweg Rauner | Name, blue |
| 7 Haseckpiste | 12 Haseckpiste | Name, blue, ends at the Haseck lifts |
| 9 Kinderland | 11 Kinderland-Piste - Übungswiese | Name, blue |
| 6 Schober Abfahrt | 6 Schoberbahn (Almanger) | Number, blue, top to foot of the Schoberbahn |
| 2 Hahn'l Steilhang, 3a Gasselhöhe Steilhang, 4 Finale Grande Steilhang | 2 Hahnl Piste - Black Rose, 3a Black Power, 4 Black Queen | Number, name, black |
| 4 Finale Grande über Schnepfen | 2b Schnepfn-Abfahrt | Name, red, joins the Finale Grande |
| 2a Pichl Talabfahrt, its Mitte, and the Skiweg zum Preunegg Jet from it | 2a Reiteralm Talabfahrt (Pichl), (Mitte), and the Skiweg from it | Number, name, colour |
| Zauberlift, Bergkristall.-Lift, Drachenlift 1 and 2, Kalilift, Schneemandl-Lift (slopes) | slopes without a name | Each is blue and goes from the top to the foot of the lift of that name |
| Rittislift (4) | no name, 266819686 | Red, top to foot of the Rittislift |
| 1a Leichte Umfahrung Mauthang | 1 Galsterbergweg and the way to it (407293467) | Blue, and leaves and rejoins the Talabfahrt around the Mauthang |
| 1b Talabfahrt Mauthang | 1 Talabfahrt (Mauthang) | Name, red |
| 10 Vorderkarabfahrt | 10 Trainingspiste | Number, red, ends at the foot of the Vorderkar lift |
| 4 Tellerlift (theirs red) | 4 Tellerlift (ours blue) | Number, name, along the lift |
| Übungslift (Fageralm) and Fageralm's slopes | as in ska-6d993fe595 | See there |
| Filzmoos | as in ska-f9f0996b40 | See there |

## Closed for good
None on our list.

## Not matched
- Not on our map, as far as we can tell: Blöckis Zauberteppich, Weidas Zauberteppich, Lockis Zauberteppich, Hopsi Express, 6B Wollis Waldweg, 2C Wollis Piste, 2D Blöckis Piste, 33 Waldfriedenhang,
  8 Übungspiste (Fageralm), Skiroute Ramsau.
- Skischaukel Hauser Kaibling - Planai: a link, not one slope.
- 2B Skiweg Ennsling: ours with 2B is "Prenner-Talabfahrt" and red too, but the names say another place.
- 3D Skiweg Prenner-FIS: nothing with that name or number.
- 12 Almweg: red; our "Skiweg Almboden" is blue and has no number.
- 8 Übungsgelände, 8 Übungsgelände - Bereich Haseck Abfahrt: our "8 Verbindungspisten" are how one gets from Gasselhöhe to the Pichl side, so a closed practice area must not close them.
- Rittisbahn (3), Rittisberg Märchenabfahrt, Rittisberg Nordabfahrt (2): our ways there have no names, 3 and 2 share the upper one, and there are two black ones.
- 1 Talabfahrt in red (Galsterberg): all of ours is blue and goes with their blue one.
- Skiweg Bottinghaus-Talabfahrt, Skiweg Berg Tellerlift - Vorderkar, Skiweg Vorderkar - Berg Tellerlift: several short ways without a name.
- Chilly Joe, Funny Fox, Luna Loop: we have "Tiere im Fagerwald", "Wikingerland" and "Indianerland" there; nothing says which is which.

Short pieces by lift stations that several slopes need are left out on purpose, also where they carry one slope's name: 1a by the Silver Jet (48041405), 1 by the Gasselhöhe lift (450683811), 6 by the
Senderbahn (1591321116), 7a (1006302005) and 8a (1584467984) by the Märchenwiesebahn, 38 to Planai West (386960939), 41 by the Obertalbahn (92335799).
