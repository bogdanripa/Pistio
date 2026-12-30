# Les Deux Alpes (ska-0476a1aa89)

**State:** working from the lift company's own page, since 2026-12-30.
**Operator:** SATA Les 2 Alpes, the lift company. Its legal notice (https://www.skipass-2alpes.com/fr/page/mentions-legales) names it as the
publisher of www.skipass-2alpes.com, and the tourist office (www.les2alpes.com) sends people there for their ski pass.
**Source:** https://www.skipass-2alpes.com/fr/ouvertures, official: every lift and slope by name, with its status, today's hours and the last ride.
- We read the data in the page's own scripts (`__next_f`, `dataAten`). It has the company's numbers (`prl_id`), the codes and the hours.
- Its robots.txt is open to everybody but for some search addresses, which we don't use.
- The company's data comes from ATEN, the same firm whose board the tourist office embeds. That board's own address is closed to robots
  (see Tried) and we never ask it: we read only what the lift company puts on its own page.
- Terms: "Toute reproduction, utilisation, imitation, représentation partielle ou intégrale du site […] des bases de données utilisées par
  le site […] est interdite sans l'accord express de la SATA." Permission is asked for; automated reading isn't mentioned. We have no agreement. We take
  only the statuses, and name and link the source.
- Age: "Dernière mise à jour le 30/12/2026 à 13:05", Paris time. The `date` beside it says +00:00 but is Paris time too, so we read the words.
  It went from 13:05 to 13:12 within ten minutes. It may be when the page's data was last collected, not when somebody last changed a status.
- Codes, from the page's own script: `O` "Ouvert" is open, `P` "En attente d'ouverture" is scheduled, `F` "Fermé" is closed. `H` and `HP` are
  left out of the drawn list, and the script would draw them as closed: closed. On 2026-12-30 those were three lifts that aren't on this winter's piste map
  (Alpette, Dôme Sud, Muretouse), and slopes such as L'Y, Selle, Lavanche and Chalmette. Anything else is unknown.
- Hours: each row has today's, and they change during the season and by day (Vallée Blanche's lift until 21:00 on a Wednesday, for the
  night skiing). So `read()` uses them: closed after the last ride or descent, scheduled before the first. `hours` and `closes` are left out of
  `connector.json` because fixed ones would be wrong later in the season.
- When the update is from another day, open and scheduled become unknown. How the page behaves at night and early in the morning wasn't seen.
- Left out on purpose: the sectors "Ludique" (snowparks, sledging, boardercross, parallel slalom) and "Piéton / Ski de rando", the snowpark 3400, and
  the ice cave, which is on the list of lifts.
- One slope has an empty name (108329, blue, sector Jandri 2600). It's left out. It's probably Rachas: that slope is on the piste map and nowhere
  on the board, and the list is alphabetical with the empty one between Les whoops and Sagnes. If its name comes back, match it to osm-way-30483359.

**Compared on 2026-12-30, 13:12:** the page in the browser, all eight sectors, with what `read()` gives: all 124 rows drawn for these slopes and lifts
have the same status, none differs. The other 13 are the hidden ones (`H`). Skipass.com (12:51) also has Diable and La Roux as still to open, and Côte
Borel and Super Venosc as closed. The evening and the next morning were only tried with this same answer and another time.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-30 | https://www.skipass-2alpes.com/fr/ouvertures | Works, see Source | in use |
| 2026-12-30 | www.les2alpes.com, the tourist office: live pages, ski area, sectors | No statuses in the HTML. The slopes page embeds live.aten-altitude.com. Its robots.txt closes /fr/, /en/ and /it/, not /hiver/ | never |
| 2026-12-30 | live.aten-altitude.com | robots.txt: `User-agent: *`, `Disallow: /`. Only robots.txt was read | When it opens to robots |
| 2026-12-30 | www.mairie2alpes.fr, the town hall | Looked at the home page and its menu: a link to the tourist office, and pages on the Venosc gondola and the Mont-de-Lans chairlift as transport. No list of slopes and lifts seen | never |
| 2026-12-30 | https://www.skipass.com/neige/les-deux-alpes.html | A third party, not needed. Every slope and lift by name with colours, timed, credits ANMSM. The spare one if the lift company's page stops | if the source stops |

## Matched by hand
The piste map is the resort's own for winter 2027, on the tourist office's page "Secteurs et pistes". Places are from OpenStreetMap.

| Theirs | Ours | How we know |
| --- | --- | --- |
| TSF, TSD, TC, TMX, TK, Tapis + a name (Alpette, Petite Aiguille, Venosc, Mont de Lans, Super Venosc, Vallée Blanche, Belle Etoile, Séa, Thuit-Crêtes, Crêtes, diable, Super Diable, Fée, Pierre Grosse, Sautet, Bellecombe, Envers, Toura, Lauze, Dôme Nord, Dôme Sud, Muretouse, Signal, Champamé, Gentianes, Lutins, Orée des Pistes) | The lift with that name | Name and type: TSF and TSD are chairlifts, TC a gondola, TMX a mixed lift, TK a drag lift, Tapis a carpet |
| TSF La Côte | Côte, the chairlift | Name and type |
| TSD Village | Village 1800 | Type, and the piste map has it as "Village 1800" |
| Tapis Bosquets, Tapis Coolidge, Tapis de la Voûte | Bosquet, Coolidge, Voûte | Name and type |
| Tapis Vikings, TK Vikings | Petit Viking (carpet), Grand Viking (platter) | Type, and the piste map shows both with those names |
| Tapis Express 2600, Tapis du Grand Plan, Tapis de 3200 | Express, Grand Plan, 3200 | Name and type, at the stations 2600 and 3200 |
| Jandri Tronçon 1, Jandri Tronçon 2 | Jandri I, Jandri II | Number, and the places: village to 2600, 2600 to 3200 |
| TK Puy Salié 1, TK Puy Salié 2 | 48 Puy Salié 1, 47 Puy Salié 2 | Name, number and type |
| Accès Vallée Blanche | the green one of the two | Name and colour. The blue one lies elsewhere |
| Petites Crêtes | the green ones | Name and colour. The blue one of that name isn't on the piste map |
| Fée | the red ones | Name and colour. The blue piece below them leads to the lift from other slopes too, so it's left out |
| Côte, Côte Rouge | Côte (blue), Côte Rouge (red) | Name and colour, and where they lie on the piste map |
| Courbe | Courve | A typing mistake: red, and it ends where Belle Étoile does, as on the piste map |
| Aiguilles Rouges | Aiguile rouge | A typing mistake: red, from the top of Toura |
| Les whoops du Jandri, Les whoops de Bellecombe | Woops du Jandri, Whoops de Bellecombe | Name and colour, and the piste map |
| La Sure, La Selle, Le Fioc, La balade du Jandri | Sure, Selle, Fioc, Balade du Jandri | Name without the article, and colour |
| Espace apprentissage Coolidges | Coolidge 1, Coolidge 2 | Name, green, from the top of the Coolidge carpet to its foot |
| Espace apprentissage Vikings | Viking 1, Viking 2 | Name, green, from the top of Grand Viking to the foot of Petit Viking |
| Espace apprentissage 3200 | the unnamed osm-way-48447081 | Green, and it runs down beside the 3200 carpet |
| Espace apprentissage Crêtes | the unnamed osm-way-1381076262, -263, -264 | Green, and they run down beside the Voûte carpet and the Séa lift, the beginners' area of that sector on the piste map |

## Closed for good
None on our list.

## Not matched
- Lifts: Ascenceur Incliné, Funiculaire Dôme Express: our map has no inclined lift and no funicular as a lift.
- Accès 1800, Accès 2 Alpes, Accès Lutins, Accès Sagnes, Lutins: no way of ours with that name.
- Accès Bosquets, Espace apprentissage Bosquets: our green "Bosquet" could be either.
- Orée des pistes: beside that lift we have a green "Zone débutant", while theirs is blue.
- Gentianes: beside that lift we have only an unnamed piece of 70 m.
- Espace apprentissage 2600: no green slope of ours by those carpets.
- Mursiolle, Mantel, Thuit 1: hidden on the board, and not on the piste map. Our Lac Mantel, Roche Mantel and Thuit go to the ones that are.
- Espace Slalom Dôme Nord, Espace Slalom Lauze, Espace Slalom Muretouse, Espace Slalom Premium: race training areas, not on our map as such.
- Ours, without a row of theirs: Rachas (see Source), Clot des Fonds, Diable 1, Chalet de la Fée, Côte Brune, the ESF carpet, Cross Park, Accès
  Tourra 2600 (15 m), and our many unnamed slopes. Girose and La Grave belong to the next resort, La Grave.
