# Serre Chevalier (ska-94cb050e1e)

**State:** working from a third party (Skipass.com), since 2026-12-25. The resort's own live board is closed to robots.
**Operator:** the resort's official site is www.serre-chevalier.com (it has the lift passes, the valley's tourist office and the
live piste map). www.serrechevalier.com, without the hyphen, is somebody else's transfer and booking site.
**Source:** https://www.skipass.com/neige/serre-chevalier.html, Skipass.com, a third party: 82 slopes and 57 lifts by name, in the plain HTML.
- Why not the operator: its live map and bulletin come from serre-chevalier.digisnow.app, whose robots.txt says `User-agent: *`,
  `Disallow: /`. The statuses aren't in the HTML of the resort's own pages.
- Where its data comes from: the page says "Informations fournies par la station" (given by the resort) and "Source: DigiSnow".
- Age: "Dernière mise à jour le 25 décembre 2026 à 08:40", Paris time. The resort's Lumiplan bulletin said 8:40 too.
- How often it changes: the 08:40 page had everything planned or closed. At 9:09 the update was from 9:00, with 16 lifts and 12 slopes
  open and no word we didn't know. How it behaves in the evening wasn't seen.
- Words: `ouvert(e)` is open, `fermé(e)` closed, `ouverture prévue` (expected to open) is scheduled. Anything else is unknown.
- The resort's site says that outside 9:00-16:15 all slopes and lifts show as "prévision d'ouverture". So from 16:15 on, or when the
  update is from another day, `ouverture prévue` is unknown: it's about tomorrow.
- `closes` is from that same sentence.
- `hours`, since 2027-01-01: the lift company's own timetable, a picture ("Fiche 'Horaires d'ouverture au public' 2026-2027") on
  https://www.serrechevalier-pass.com/en/info, first and last ride up of every lift, in three parts: to 29 January, to 26 March, to 18 April.
  From 7 February to 5 March the lifts of "Serre Che Ski XXL" open at 8:30 (https://www.serrechevalier-pass.com/en/and-also), "subject
  to operating conditions". The area's own hours are ours: 9:00 to what most lifts do. Not in the timetable: Télécorde PRA LONG, Télécorde VILLENEUVE.
  Briançon's lifts stop on 4 April; the board has to say so. Next winter's table comes in autumn.
- Left out on purpose, as they aren't slopes: "Espaces raquettes" (snowshoes), "Espaces ludiques" (snowparks, boardercross), "Ski
  nordique", and "Liaisons" (Briançon to Chantemerle, Monêtier to Villeneuve): each is a way through several slopes and lifts.
- Terms (https://www.skipass.com/connect/?action=conditions): nothing found about robots, automated reading or copying.
  robots.txt closes only /admin/, /utils/ and /go/.

**Compared on 2026-12-25:** not with the operator's own board, because looking at it means asking Digisnow. The totals fit: 82 slopes on
envie-de-brianconnais.com too, and 58 or 59 lifts there and in its text. The colour of every matched slope is the same on both sides, but for 40 m of Chêne.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-25 | serre-chevalier.digisnow.app (live map, bulletin) | robots.txt closes it to every robot. Its small loading script was fetched together with robots.txt, and the resort's map page was opened once in the browser, which loaded the widget and its map. No statuses were read, and it isn't used | When Digisnow or the resort says yes |
| 2026-12-25 | www.serre-chevalier.com: home, piste map, weather | No statuses in the HTML | never |
| 2026-12-25 | bulletinv3.lumiplan.pro, `station=serre-chevalier` | Official and timed, but its list of lifts and trails is empty | if Skipass stops working |
| 2026-12-25 | status.live | Reads that same empty bulletin | never |
| 2026-12-25 | envie-de-brianconnais.com | Totals only, from the day before | never |
| 2026-12-25 | skiinfo / onthesnow, hauteurdeneige.com, snow-forecast.com | Seen only in search results: totals, two days old | never |
| 2026-12-25 | https://www.skipass.com/neige/serre-chevalier.html | Works, see Source | in use |

## Matched by hand
Every slope match has the same colour on both sides, but for a piece of Chêne. "Sector" is the heading on Skipass, and was compared with the place on OpenStreetMap.

| Theirs | Ours | How we know |
| --- | --- | --- |
| LA VERTE | La Verte and Verte | Same colour, and Verte's end is La Verte's start |
| CONDAMINE | Condamine and Condamines | Same colour, both end at the same place |
| TROIS CROIX | 3 Croix, 3 croix | Same name in digits, same colour, sector Ratier |
| REMPARTS | Remparts and Rempars | A typing mistake: same colour, same start |
| GRANDE GARGOUILLE | Grande Gargouille and Grandes Gargouilles | Same colour, same start |
| CLOT GAILLARD | Clos Gaillard | Same colour, sector Monêtier |
| ROUTE ARAVET | Aravet | Green, and it goes down the length of the Aravet gondola |
| NOIRE CIBOUIT, ROUGE CIBOUIT | Cibouït: the black ones, the red ones | Name and colour |
| TRAFLECHE | Traflèche, the red ones | Name and colour. The freeride "Trafleche" is another way |
| CHENE | all three Chêne | Name. The blue one is a 40 m piece some 50 m from the start of the green ones |
| Télécabine ARAVET, PONTILLAS, RATIER | TCD4 Aravet, TCD10 Pontillas, TCD10 Ratier | Name and type (TCD is a gondola) |
| Télésiège CASSE DU BOEUF, COTE CHEVALIER, BLETONET, OREE DU BOIS | Casse du Bœuf, TSD6 Côte Chevalier, TSD6 Blétonet, TSD4 Orée du Bois | Name and type (TSD is a chairlift) |
| Téléski AICHE, ALPAGE, BEZ, CHAZELAY, MICKEY, PRE CHABERT, BARRES, CLOT, MEA, CHAMPCELLA | TKF Aïche, TKE1Alpage, TK Bez, TKD Chazelay, TKE Mickey, TKD1 Pré Chabert, TKD1 Barres, TKD1 Clot, TKD1 Méa, TKD1 Champcella | Name and type (TK is a drag lift), and the sector |
| Télésiège EYCHAUDA | Eychauda, the chairlift (osm-way-22797790) | Type, sector Monêtier. `match.mjs` had added the drag lift |
| Téléski EYCHAUDA | Eychauda, the drag lift (osm-way-253972509) | Type, sector Villeneuve Fréjus |
| Télésiège PROREL | Prorel, the chairlift (osm-way-22797804) | Type. `match.mjs` had added a 23 m carpet of that name |
| Téléski ETOILE | Clot de l'Étoile | Type, name, sector Monêtier |
| Tapis MEA | the unnamed carpet osm-way-1473372783 | A carpet that starts beside the foot of the Méa drag lift |
| Téléski PRE RATIER 1, 2 | TKF Exercice Ratier 1, 2 | Name and number, drag lifts, at the top of the Ratier gondola |
| Téléski ECOLE | Chanteloube 2 | Drag lift, sector Monêtier, and our slope beside it is "École Chanteloube" |
| Téléski CHANTELOUBE | TKF Chanteloube 1 | Name, type, sector. The other Chanteloube is ECOLE |
| Télécorde PRA LONG | Pralong | Rope tow, name, sector Briançon Pra Long |

## Not matched
- Télécorde VILLENEUVE: maybe our "Télécorde de Fréjus", a rope tow in Villeneuve. Skipass lists it under Aravet, so it isn't sure.
- Ours, not on Skipass: TKD Crêtes, École de Fréjus, Serre Pelat, Freyssinnet, several beginners' carpets and slopes, Traversée
  Bayrou, Stade (slope), Cordeliers, Club, Dame des Neiges, Moulière, Ensa, Bois, Cabane du Berger, Parc abri, and our unnamed slopes.

## Message to the resort
Sent by a person on 2026-12-25. No answer yet: don't send it again.

> Bonjour,
>
> Nous sommes l'équipe de Pistio (pistioapp.com), une application pour les skieurs. Nous aimerions montrer à ceux qui skient à Serre
> Chevalier quelles pistes et remontées sont ouvertes, telles que vous les publiez, avec un lien vers votre site.
>
> Votre plan interactif vient de Digisnow, dont le site est fermé aux robots. Pourriez-vous nous autoriser à lire l'état des pistes et
> des remontées, ou nous indiquer une adresse prévue pour cela ? Notre serveur le lirait au plus une fois tous les quarts d'heure, et
> seulement quand des skieurs sont chez vous. Il se présente comme « Pistio-Server/1.0 ».
>
> Merci, et très bonne saison !
