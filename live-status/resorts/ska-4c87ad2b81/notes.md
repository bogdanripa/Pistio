# Livigno (ska-4c87ad2b81)

**State:** working in part, since 2026-12-25: 10 lifts of Carosello 3000 and Sitas. Not Mottolino's 8 lifts, not the village lifts, no slopes.
**Operator:** three companies. Carosello 3000 (lifts 11-16), Sitas (19, 25, 27, 28), Mottolino (1-8). Each lists its own lifts on its
own site, with the numbers of the shared piste map. The village lifts (9, 10, 17a-18, 20-24, 29a-30) are only on the shared board, www.skipasslivigno.com.
**Source:** official, both without a key:
- https://www.carosello3000.com/it/inverno/my3000-live/impianti-aperti-livigno: a table in the plain HTML, "in tempo reale". Lifts 15 and 16
  went from `In apertura` at 8:59 UTC to `Aperto` at 9:00 UTC, so it's kept up during the day.
- https://gestione.sitas.ski/api/open/lifts: the JSON behind the lift count on www.sitas.ski, asked for without a key. It didn't change while we watched (9:00-9:03 UTC).
- Words: Carosello's "stato attuale" `Aperto` is open, `Chiuso` closed, `In apertura` (opening) scheduled. The map's styles also have an "InChiusura"
  (closing), never seen in the table: that and anything else is unknown. "Stato stagionale" is the season and isn't read. Sitas: `state` true is open, false closed.
- Neither gives a time. Carosello's Last-Modified is the time of the request, so it isn't used.
- `hours` and `closes` are left out: the shared board says 9:00-17:00 for the Carosello gondolas, but others only until 16:20-16:40, and we found
  nothing on the operators' own pages to check it with. What the two boards say in the evening wasn't seen.
- No terms about automated reading were found. Carosello's robots.txt closes only system folders, www.sitas.ski's nothing, gestione.sitas.ski has none.

**Compared on 2026-12-25:** Carosello's six lifts with its page in the browser at 9:03 UTC, all the same. Sitas's four with the table on
www.sitas.ski/ski-area/impianti/ in the browser at 9:00 UTC, all the same.

## Tried
| Date | What | Result | Try again |
| --- | --- | --- | --- |
| 2026-12-25 | www.mottolino.com, `/inverno/mottolino-sci/impianti/` and `/piste/` | The best board here: 8 lifts and 22 slopes, one by one, in plain HTML. A few first looks with curl as "Pistio-Server/1.0" were answered, but our server's own request, with its full name and address, got 403 twice. That's a no; we didn't look for a way past it | When Mottolino says yes |
| 2026-12-25 | Sitas's slopes, `gestione.sitas.ski/api/pista/pagina/render` | 13 slopes with their status, but the request needs a key that's in the page's script. Without it: 401 | When Sitas opens it, as it did for its lifts |
| 2026-12-25 | www.skipasslivigno.com, lifts and slopes | Official, all 32 lifts, no status per slope. Not up to date: from 8:57 to 9:03 UTC it had all of Carosello's lifts and Mottolino's 4 and 8 as "temporarily closed", while their own boards had 11, 12, 4 and 8 open. So its word on the village lifts can't be trusted either | if it's seen to follow the operators' boards |
| 2026-12-25 | www.livigno.eu/en/lifts | Same statuses as the shared board, 6 gondolas only | never |
| 2026-12-27 | webview.livigno.eu/en/ski-lifts and www.livigno.eu/en/lifts, the tourist office | Hours and season dates of the same 6 lifts; "Open" next to last summer's dates. No slopes | never |
| 2026-12-25 | Carosello's piste map, `index.php?option=com_skilift&view=cartinapiste` | Lifts and slopes as drawn shapes with open or closed, no names or numbers. It had Sitas's 19, 27, 28 and its closed slopes (La Croce, Larici, Cunabella) as open, against Sitas's own word. Carosello's own slopes may be right there | if somebody can say which shape is which slope |
| 2026-12-25 | maps.livignoskiarea.ski | Certificate for another name, nothing loaded | never |
| 2026-12-25 | www.bergfex.com | 403 | never |
| 2026-12-25 | onthesnow, snowtrex, skiresort.com, snow-forecast | Seen only in search results: totals, days or weeks old | never |

## Matched by hand
| Theirs | Ours | How we know |
| --- | --- | --- |
| 11 CAROSELLO 3000 I | Carosello 3000 I (11) | Same number and name, gondola on both |
| 12 CAROSELLO 3000 II | Carosello 3000 II (12) | Same number and name, gondola on both |
| 13 BABY | Baby Lac Salin (13) | Same number, chairlift on both, and Carosello's piste map writes "13 Baby Lac Salin" |
| 15 BLESACCIA I | Blesaccia I (15) | Same number and name, chairlift on both |
| 25 LIVIGNO CENTRO-TAGLIEDE | Livigno-Tagliede (25) | Same number, and Tagliede is the top of both. Gondola on the shared board too |

## Not matched
None of the ten. Ours that no source covers: Mottolino's lifts (1-8), the village lifts, the magic carpets and all slopes.

## Message to the resort
Both sent by a person on 2026-12-25. No answer yet: don't send them again.

To Mottolino:

> Buongiorno,
>
> siamo il team di Pistio (pistioapp.com), un'app per sciatori. Vorremmo mostrare a chi scia a Livigno quali impianti e piste di Mottolino
> sono aperti, così come li pubblicate voi, con un link al vostro sito.
>
> Il vostro sito risponde "403" al nostro server. Potreste permetterci di leggere le pagine "Impianti" e "Piste", o indicarci un indirizzo
> adatto? Il nostro server le leggerebbe al massimo una volta ogni quarto d'ora, e solo quando ci sono sciatori da voi. Si presenta come
> "Pistio-Server/1.0".
>
> Grazie e buona stagione!

To Sitas:

> Buongiorno,
>
> siamo il team di Pistio (pistioapp.com), un'app per sciatori. Mostriamo già lo stato dei vostri impianti, con un link al vostro sito.
> Vorremmo mostrare anche quali piste sono aperte: c'è un indirizzo pubblico, come quello degli impianti, che possiamo leggere?
>
> Grazie e buona stagione!
