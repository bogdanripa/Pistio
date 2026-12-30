# Les Trois Vallées (ska-68b126bc31)

**State:** working since 2026-12-30, from the alliance's own page. All the valleys are in it: Courchevel with La Tania, Méribel (both lift
companies, Brides-les-Bains' gondola included), Les Menuires with Saint-Martin-de-Belleville, Val Thorens with Orelle.
**Operator:** several lift companies. The Association Les 3 Vallées, which speaks for the seven resorts and sells the shared pass, runs www.les3vallees.com.
**Source:** https://www.les3vallees.com/en/live/lifts-and-trails-opening, official. 158 lifts and 387 slopes, all in the plain HTML of one page (1.5 MB).
- Words: "Opened" open, "Closed" closed, "Closed (off season)" closed, "Forecast" scheduled (planned for today, not open yet). Anything else is unknown.
- It gives no time of its last change, so `updatedAt` is left out. The alliance writes that the page is "updated in real time".
- Each row has today's hours. `read()` makes a lift's "Opened" closed after its closing time and scheduled before its opening time. Slopes keep the
  page's word: skiers are still on them after the last lift. How the page looks in the evening hasn't been seen yet.
- `hours` in `connector.json` are those printed on 2026-12-30, the area's from the usual slope hours. They end on 2027-01-31 because the
  hours may get longer in February: copy them again then. The links between the valleys run from 2026-12-05 to 2027-04-18 (same page).
- The sledding, pedestrian and "fun zone" lists are left out. The fun zones that are slopes are on the slopes' list too.
- It has no numbers for its rows: our ids are valley, name and (for slopes) colour. If a slope changes its name or colour, its match is lost.
- Terms (https://www.les3vallees.com/en/guide/legal-information-conditions-of-use): "only the use of this website or its components for strictly
  personal, private and non-commercial use is authorised", other use needs written permission. Nothing there about robots, and robots.txt is open. **Non-commercial use only**

Checked on 2026-12-30 around 13:15 local time: the page as the browser draws it has the same status as the HTML on all 601 rows. Méribel's own page
(https://www.meribel.net/informations-pratiques/ouverture-plan-pistes-3-vallees/) says the same for all 127 of its lifts and slopes that both list.
The other valleys were not compared with a second source.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-30 | www.les3vallees.com | Works, see above | |
| 2026-12-30 | www.meribel.net | Plain HTML, same statuses, Méribel only. A spare for that valley | if the alliance's page breaks |
| 2026-12-30 | courchevel.com, "Pistes et remontées" | The board is a widget that didn't load in our browser; no statuses in the HTML | if the alliance's page breaks |
| 2026-12-30 | www.valthorens.com | Not opened: robots.txt closes it to Claude's robots (ClaudeBot, anthropic-ai), other robots may read it | never by us |

## Matched by hand
Ours were compared way by way with the coordinates on OpenStreetMap, because our map puts slopes of one name in different valleys together. A match
needs the same name in the same valley, and the same colour unless this list says otherwise. Not listed: names that differ only by a number or
code in front of ours ("VT14", "C 40", "t 26", "107"), by "Bd" for "Boulevard", "Fred" for "Fréderic", or by "TKD", "Funitel" and "Télécabine".

| Theirs | Ours | How we know |
| --- | --- | --- |
| Télécorde du Lac Bleu | rope tow without a name (1597568212) | the only rope tow beside the top of the slope Lac Bleu; same type |
| Rhodos (Méribel lift) | Rhodos 1, Rhodos 2 | the two sections of the one gondola; name, type |
| Plateau (Val Thorens) | Plateau 1, Plateau 2 | two drag lifts side by side; name, type |
| PREYERAND, REBERTY, 3 Vallées (lifts) | the gondola, the chairlift, the funitel and the chairlift | two lifts share each name: the page's icon gives the type |
| Tapis des Marmottons | Marmottons | carpet in Orelle; name, type |
| Amoureux, Coqs (Courchevel), Murette, M | Boulevard des Amoureux, Coq, Murettes, Piste M | name, colour, valley |
| Petite Bosse | Petites Bosses | green, next to the Petite Bosse lift |
| Vizelle-Combe | Chemin Vizelle-Combe (de la) Saulire | red, from the top of Vizelle |
| Stade Emile Allais | Stade de Slalom Emile Allais | name, place |
| Freeride Lab, Plan du Lac, Pralinette, Tovets, Allée, Accès UCPA | the same names, another colour on our map | the only ones of that name, in the right valley |
| Bumpy Run, Speedy Run | the same names, blue on our map | names found nowhere else, both by Tougnète |
| Couloir Tournier Vertical Xperience | Couloir Tournier | name, black, below the Saulire |
| Snowpark - Boardercross | Boardercross (1435092771) | name, blue, Mottaret |
| Yéti Park | Little Himalaya (Yeti Park) | our name has both; green |
| Bouvreuil, Lac de la Chambre, Chardonneret, Crêtes, Bruyères, Plans, Pralong, Dalles | the ways of the same colour | one name in two colours, told apart by the colour |
| Alpage, David Douillet, Léo Lacroix, Paturages: Haut and Bas | the upper and the lower ways | name, and heights along the line |
| Cumin Haut, Cumin Bas | Boulevard Cumin above and below 45.3024 N | Haut is on Val Thorens' list, Bas on Les Menuires' |
| Bettex, Gros Tougne, Preyerand, Violette, Fond (Haut and Bas), Fred Covili and its "partie basse", Chamois 1-2, Mauduit 1-3 | the whole slope | we can't tell where the parts meet, so `read()` joins them: unknown while they differ |
| BD Guri | Boulevard Gury | name, blue, valley |
| Cherferie | 126 Cherferie | red, numbered between Pramint 124 and Verdet 127 of the same valley |
| Liberty Ride Masse | Liberty Ride | black, at the top of La Masse |
| accès Chasse | Chasse (720878193) | red, the top stretch on Les Menuires' side; the rest is Val Thorens' Chasse |
| Arolle, Lauzes, Marielle Goitschel, Niverolle, Traversée des 2 Lacs | Arolles, Boulevard Lauzes, Goitschel, Niverolles, Traversée Deux Lacs | name, colour, valley |
| Traversée Montaulever VT | the part of Traversée de Montaulever in Val Thorens | name, place |

## Closed for good
None on our list.

## Not matched
- Carpets for beginners that have no name on our map, several side by side: Balou, Golf 1850 n°1, Golf 1850 n°2, Grizzly, Mine, Mon Tania, Némo, Olaf,
  Sheriff, Tapis du Praz, Loupiot, Ourson, ROC, and the carpets PREYERAND and REBERTY.
- Beginners' areas and play zones that aren't on our map by name: Jardin d'enfants Tania, Kodiak Area, Moriond, Moriond - Natural Canyon,
  Moriond - Western Ski Park, Village des Enfants, Zen Ferme, Zen Mickey, Zen Practice, Zen Pralong, Zen Praz, Zen Tania G2, Ourson, Sapins,
  Funny Run - Bump'N'Jump, Slalom World Champion, La Montagnette Funslope Bas, La Montagnette Funslope Haut, Pixel Area Boarder,
  Pixel Area Boarder Hoops, Pixel Area Snowpark, Espace Débutant, Expérience spatiale, Piste de l'espace, VT Park.
- Snowpark at Mottaret: Snowpark - Half Pipe, Snowpark - Parcours bleu, Snowpark - Parcours noir, Snowpark - Parcours rouge, Snowpark - Turn & Run.
- Slalom stadiums: Slalom Park, Stade Croisette, Stade Moriond, Stade Tania, Stade Village, Stade Corbey, Stade de slalom (Les Menuires),
  Stade Chloé Trespeuch. Stade des Combes may be our "67 Combes", but only the name says so.
- Green or blue slopes whose name we only have in another colour or as a lift: Chardonneret Rouge, Bruyères, Pelvoux, Plans, Preyerand, Reberty, Roc 1,
  St Martin (blue and green).
- No such name on our map: BD du Mollard, Accès balcons, Combe de Peclet.
