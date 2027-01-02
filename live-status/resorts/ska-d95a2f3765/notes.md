# Les Portes du Soleil (ska-d95a2f3765)

**State:** working, since 2027-01-02. Les Gets and one lift of Morzine come from a third party (Skipass.com).
**Operator:** many lift companies, in France and Switzerland. Their alliance, Association Internationale des Portes du Soleil, publishes all of them on
portesdusoleil.com (its footer says it joins the 12 resorts). The Région Dents du Midi is the tourist office of the Swiss valley.
**Source:** ten requests, all the server allows:
- https://www.portesdusoleil.com/en-hiver/pistes-et-remontees-mecaniques/ and a page below it for Avoriaz, Morzine, Châtel, La Chapelle d'Abondance, Torgon,
  Abondance and Saint-Jean-d'Aulps: official, slopes with colours, lifts with the day's hours, statuses in the plain HTML.
- https://www.regiondentsdumidi.ch/en/lifts-26805/: official, for Champéry, Les Crosets, Champoussin and Morgins.
- https://www.skipass.com/neige/les-gets.html for Les Gets, and /neige/morzine.html for the Charniaz Express only. "Informations fournies par la station",
  "Source: DigiSnow", with date and time of the update. `thirdParty` is shown for the whole area, so it says "for Les Gets only".

How fresh: the alliance's pages come from a cache that says it may keep them for a day, but it's emptied every quarter of an hour. Seen on 2027-01-02: copies made just after 17:00 UTC,
850 seconds old at 17:14, new again at 17:15:30. So they're at most some 15 minutes old. The pages themselves give no time.
- Words of the alliance: class `open` Ouverte, `closed` Fermée, `prepare` "En préparation" = scheduled. After closing "en préparation" is about the next day (Skipass calls
  the same rows "ouverture prévue"), so from 16:00 on it's unknown. Any other class is unknown.
- After their last ride some lifts stay "Ouverte" (on 2027-01-02 at 18:00: Ardent, Super-Morzine, Proclou, Prodains, Pierre Longue). Outside the hours in the row a
  lift's "open" is unknown. Prodains does run in the evening, for residents and walkers.
- Words of the Swiss page: open, closed, "Out of service" = closed. It changes in the evening too (night skiing in Morgins).
- Skipass: ouverte, fermée, "ouverture prévue" = scheduled, until 16:00. A page not updated for 12 hours is unknown.
- No `updatedAt`: only Skipass gives a time. No `hours` in connector.json: the alliance's rows have them, the Swiss page has none.
- Slopes listed in parts ("inferieure", "superieure", "partie basse") are one line on our map: unknown while the parts differ.
- Terms. portesdusoleil.com: robots.txt leaves these pages open; its legal page says nothing about robots. regiondentsdumidi.ch: "You may view, download and print the content
  for private, non-commercial use", other use needs permission (https://www.regiondentsdumidi.ch/en/legal-notice-privacy-policy-24343/). Skipass.com: as in ska-94cb050e1e.
  **Non-commercial use only**

**Compared on 2027-01-02**, about 18:00, after closing, in heavy snow: the alliance's Avoriaz page in a browser shows the same open rows; of the 340 rows that the alliance and Skipass
both had, 335 had the same status, and the other 5 are the lifts left "open" above. Avoriaz's own site said 4 of 35 lifts open, as did the alliance and Skipass.
Not yet seen: a normal skiing day.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2027-01-02 | *.digisnow.app (the boards on the resorts' own sites) | robots.txt: `User-agent: *`, `Disallow: /`. Not opened | if Digisnow says yes |
| 2027-01-02 | winter.intermaps.com/portes_du_soleil | robots.txt closes everything below the map's first page, which has no statuses | never |
| 2027-01-02 | www.lesgets.com/live/ | Has all of Les Gets, but its legal page names "toute opération de scraping, collecte automatisée" as a violation (https://www.lesgets.com/mentions-legales/). Read a few times before we saw that; not used, don't open it again | if they say yes |
| 2027-01-02 | The alliance's page for Les Gets | Only three links between resorts, no slopes or lifts | next winter |
| 2027-01-02 | The alliance's pages for Champéry, Morgins, Val-d'Illiez | Behind the Swiss page: links "open" that were closed, and no night skiing | never |
| 2027-01-02 | avoriaz.com, skipass-avoriaz.com, morzine-avoriaz.com (tourist offices, lift company) | Timetables and totals, no statuses by name in the HTML. Morzine's "Ouvert / Fermé" are only hours | never |
| 2027-01-02 | skipass.com/neige/avoriaz.html, chatel.html | Good, with a time. The fallback if the alliance's pages go wrong | if needed |
| 2027-01-02 | skipass.com/neige/montriond.html | Five days old | never |
| 2027-01-02 | abondance-tourisme.com | Its certificate is invalid | not needed |

The town halls' sites weren't opened: every resort has a source.

## Matched by hand
The map holds same-named slopes of different valleys as one entry, so matching was done way by way: the valley (nearest lift), then name and colour. Lifts: name and type, in the
resort's own area; "Tc, Td, Ts, Tk, Tlc, Tph" are only their types.

| Theirs | Ours | How we know |
| --- | --- | --- |
| Td4 mossettes (Avoriaz), Mossettes (Swiss) | Mossettes, one way each | The French one starts at Les Lindarets, the Swiss one at Les Crosets |
| Ts les têtes (Morzine), Ts des tetes (Saint-Jean) | Têtes, one way each | Nyon-Chamossière and La Grande Terche |
| Tk du lac, in Châtel, Abondance and Saint-Jean | Lac, one way each | The place |
| Tk chapelle (Avoriaz), Chapelle (Swiss) | Chapelle, one way each | The place |
| Tk stade (Les Gets), Tsd stade (Avoriaz), Tk du stade (Linga) | Stade, one way each | Place and type |
| Tsf pointe | La Pointe, Pointe Chery Express | The new lift has taken the old one's line on Mont Chéry; the timetable has one Pointe |
| Tapis super-châtel | Tapis de Super Yeti | The only carpet at the top of Super-Châtel |
| Tapis de pré la joux | Pré la Joux, the carpet (osm-way-677468931) | A carpet on OpenStreetMap, at the foot of the chairlift of that name |
| Tapis plan de croix | the unnamed carpet osm-way-593806449 | The only carpet in Torgon |
| Tlc super, Morgins, Culet, Tapis Planachaux | Super-Morzine, Morgins-Foilleuse, Culet 2, Babylift Planachaux | Type, place, and the only one there |
| Tk de covagny, Tapis des lutins | Petit Covagny, Les Luttins | Type and place in Abondance |
| 1 glisse | Proclou 1re Glisse | Green, Super-Morzine |
| Seraussaix, Alpage de seraussaix | Serraussaix, L'Alpage | Colour, at the Séraussaix lift |
| Marmotte, Pschott, Frontaliere, Crozats snowcross | Snowcross Marmottes, Pschott, La Frontalière, Crosats | Name and colour |
| Fornet, Bleue surf, Champ ski plateau | Bleue du Fornet, Surf, Champ de ski Plateau 1 and 2 | Colour and sector |
| Stade tete aux boeufs, Ombrieux | Stade Tête au Boeuf, Ombriuex "le lard" | Name and colour |
| Parchets, Combe a floret, La belette | also the road pieces "D 228 …" | OpenStreetMap's piste name is the same |
| Le tétras (Chamossière) | Tetras | Blue, between Charniaz and Chamossière |
| Chavanette (yellow) | Chavanette (Le Mur Suisse) | The ski route from the Chavanette pass; yellow is the Swiss sign for a route |
| Portes du Soleil (red), Tovassière - Morgins | 20 Col des Portes du Soleil, Tovassière | Colour; the alliance calls the first "Col des portes du soleil", and has 6.6 km for the second, as we do |
| Dronnaire, Vautna (black), Didier Défago (black) | Dronaires, Vautna Noire, Didier Défago Black | Colour and place |

## Closed for good
None on our list.

## Not matched
Most of these have no name on our map. About two thirds of our slopes' length is matched; most of the rest is unnamed.

- Avoriaz: Sapinette, Tornafou, La ferme, Bleue snowpark.
- Morzine: Zone débutants, Les poireaux, L'aigle rouge, Belvédère, Variante à barbier.
- Châtel: DÉbutant, Poussin, Tapis super, Chanterelle, Chermeu, Piste green, le boude, Maxime, Chermillon bleu, La variante, Le stade du linga, Le stade de la forgne, Contrebandiers, Les covagnys, Tapis, Les rennes, Tk de covagnys [lift].
- La Chapelle d'Abondance: Blanchot haut, Boardercross braitaz, Blanchot bas, Stade slalom, Bamby, Dahu, Biche haut, Huski 1, Huski 2, Renard, Stade slalom, Chable, Loup, Cerf intermédiaire.
- Torgon: Espace débutant, Stade de slalom, Fil neige mini moilles [lift].
- Abondance: Brion, Offaz, La chaux, La variante, Les follys, Tk a corde du brion [lift].
- Saint-Jean-d'Aulps: Grand-souvroz, Le lac, Esserailloux, La terche.
- Les Gets: FOUGERE, VIEUX CHENE.
- Swiss side: Tapis Foilleuse [lift], Cuboré (blue), Abricotine (blue), Le Hameau (blue), La Chapelle (blue), Vautna (red), Marcheuson (black), Pertuis (blue), Géant (blue), Piste tapis Foilleuse (blue), Gueilly (blue), Sépaya (blue), Bochasses (blue), Traverse Bochasses (blue), Foilleuse (blue), Planaille (blue), La Truche (blue), Bochasses par restaurant (blue), Plan-Joyeux (red), La Chaux (red), Champeys (red), L'Hermine (red), Foilleuse - Les Bochasses (red), Bochasses (red), Millenium (red), Les Chapelles (red), Aiguille des Champeys (black), Hermine (black).
- Abricotine (blue) and Vautna (red) are also in Avoriaz's list, and matched there. "Zone débutants" is matched for Le Pleney, not for Nyon.
- Bleue snowpark runs beside our "Snowpark Arare", which Avoriaz lists apart.

Ours without a source: Praz de Lys - Sommand, which our map's box touches but isn't part of the Portes du Soleil (Haut Fleury, Praz l'Évèque, Col de Sommand, Véran, Pierre Rouge, Roy, Brésy
and the drag lifts there), and the small lifts Corne 1, Gourtet, Loy, Pêche.
