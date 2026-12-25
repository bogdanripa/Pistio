package app.pistio.core.voice

import app.pistio.core.i18n.Lang

/**
 * Italian, Polish, French and German requests, reworded in English so [VoiceCommands] and [LiftQuestions] understand
 * them: "portami alla pista rossa 32" → "take me to slope 32", "wo ist Ana" → "where is ana". Names stay as they were
 * said. Only what people ask Pistio is known here, it isn't a translator. English and Romanian are understood as they are.
 */
internal object SpokenRequests {
    /** [t]: lower case, single spaces, no full stop at the end. */
    fun english(t: String, lang: Lang): String {
        val v = when (lang) {
            Lang.IT -> italian
            Lang.PL -> polish
            Lang.FR -> french
            Lang.DE -> german
            Lang.EN, Lang.RO -> return t
        }
        var s = t.replace('’', '\'').replace('\u00A0', ' ')
        for ((from, to) in v.phrases) s = from.replace(s, to)
        // "The red slope 53" is slope 53; "avoid the red ones" is about a colour.
        val aPlace = "take me to" in s || s.any(Char::isDigit)
        for ((colour, words) in v.colours) {
            s = whole("${v.slope} $words|$words ${v.slope}").replace(s, if (aPlace) "slope" else "$colour slopes")
            if (!aPlace) s = whole("(?:${v.the})?$words").replace(s) { if (s.substring(it.range.last + 1).startsWith(" slopes")) it.value else colour }
        }
        for ((from, to) in v.words) s = from.replace(s, to)
        return s.replace(spaces, " ").trim()
    }

    private val spaces = Regex("\\s+")

    /** [phrases]: whole requests, tried in this order. [words]: what is named in them. [slope]: "slope", in every form. */
    private class Vocabulary(
        val the: String, val slope: String, val colours: List<Pair<String, String>>,
        val phrases: List<Pair<Regex, String>>, val words: List<Pair<Regex, String>>,
    )

    /** Whole words only (`\b` doesn't know accented letters on every phone); [words] may end with the space or "l'" before the next one. */
    private fun whole(words: String) = Regex("(?<![\\p{L}\\d])(?:$words)(?:(?<=[\\s'])|(?![\\p{L}\\d]))")
    private infix fun String.means(english: String) = whole(this) to english
    /** The whole request, from its first word to its last. */
    private infix fun String.asks(english: String) = Regex("^(?:$this)$") to english

    private val italian = run {
        val the = "(?:l'|(?:la|il|lo|le|i|gli) )?"
        val to = "(?:(?:all'|sull'|dell'|nell')|(?:alla|allo|al|ai|alle|agli|a|verso|sulla|sul|sulle|per|in|con|della|del|di) )?$the"
        val open = "(?:apert[oaie]|chius[oaie]|in funzione)"
        Vocabulary(
            the, "pist[ae]",
            listOf("green" to "verd[ei]", "blue" to "blu", "red" to "ross[ae]", "black" to "ner[ae]"),
            listOf(
                "dove sono (?:tutti|gli altri|i miei amici|gli amici|quelli del gruppo)|dov'è (?:il gruppo|la crew)|aspettiamo il gruppo|aspetta il gruppo|arrivano tutti" means "where is everyone",
                "dove sono|dove mi trovo|dove siamo" asks "where am i",
                "(?:avvia|inizia|comincia)(?: a registrare| la registrazione| la giornata)|registra la giornata" means "start recording",
                "(?:ferma|stop|termina|chiudi|smetti di)(?: registrare| la registrazione| la giornata)" means "stop recording",
                "(?:ferma|interrompi|annulla|termina|stop)(?: la)? (?:navigazione|percorso|il percorso)|annulla" means "stop navigation",
                "(?:riattiva|attiva)(?: la)? voce|parla di nuovo" means "voice on",
                "silenzio|zitto|zitta|stai zitto|(?:disattiva|spegni)(?: la)? voce" means "mute",
                "ripeti|cosa viene dopo|e adesso|e poi|qual è il prossimo passo|prossimo passo" means "repeat",
                "quanto manca|quanto ci vuole|quando arrivo|quando arriviamo|quanto dista|tra quanto arrivo" means "how long",
                "coda più (?:corta|breve|piccola)|meno coda|senza coda|non c'è coda|dove si aspetta (?:di )?meno" means "shortest queue",
                "(?:quanta coda c'è|quanto è lunga la coda|c'è (?:molta |tanta )?coda|quanto si aspetta|quanto si sta in coda)(?: ora| adesso)?(?: $to(.+))?" asks "how long is the queue at $1",
                "(?:a che ora|quando) (chiud|apr)(?:e|ono) (.+)" asks "when does $2 $1",
                "fino a (?:quando|che ora) (?:è|sono|resta|restano|va|vanno)(?: $open)? (.+)" asks "how late is $1 open",
                "(?:è|sono)(?: ancora)? $open (.+)" asks "is $1 open",
                "(.+) (?:è|sono)(?: ancora)? $open" asks "is $1 open",
                "(?:portami|riportami|accompagnami) (?:giù|a valle)|come (?:scendo|torno giù)(?: da qui)?" asks "take me down",
                "(?=.*(?:facil|semplic|tranquill|meno ripid)).*(?:scend|discesa|giù|a valle|in fondo|in paese).*" asks "easiest way down",
                "tutte le piste vanno bene|vanno bene tutte(?: le piste)?|tutti i colori vanno bene" means "all slopes are fine",
                "preferisco (?:non|evitare)|meglio (?:non|evitare|senza)|se possibile (?:non|niente|senza)" means "rather not",
                "(?:preferisco|meglio) (.+?) (?:alle|che|invece delle|al posto delle) (.+)" means "prefer $1 over $2",
                "vanno bene|va bene" means "fine",
                "non evitare(?: più)?|smetti di evitare" means "stop avoiding",
                "(?:evita|evitare|salta|non portarmi|non voglio(?: andare| fare)?|non prendere) $to" means "avoid ",
                "(?:niente|nessuna)" means "no", "senza" means "without",
                "non ho fame" means "i'm not hungry",
                "(?:chiama|chiamiamo|chiamalo|chiamala)" means "call",
                "per (?:il gruppo|tutti|noi)" means "for the group",
                "(?:dov'è|dove si trova|dove sta|dove sono)(?: ora| adesso)?" means "where is",
                "(?:portami|andiamo|vai|guidami|naviga|accompagnami|indicazioni|voglio andare|vorrei andare|come arrivo|come si arriva|prendiamo|prendi|trova|trovami) $to" means "take me to ",
                "è" means "is",
            ),
            listOf(
                "(?:$the)?(?:stazione a monte|cima|in cima)(?: della| del| dello| dell'| alla| al| allo| di| a)?" means "top of",
                "(?:$the)?(?:stazione a valle|fondo|in fondo|partenza|base)(?: della| del| dello| alla| al| allo| di| a)?" means "bottom of",
                "quest[oaie]" means "this", "qui" means "here",
                "(?:$the)?pist[ae]" means "slope", "(?:$the)?seggiovi[ae]" means "chair", "(?:$the)?(?:cabinovi[ae]|telecabin[ae]|gondola)" means "gondola",
                "(?:$the)?funivi[ae]" means "cable car", "(?:$the)?(?:skilift|sciovi[ae]|ancora)" means "drag", "(?:$the)?impiant[oi]" means "lift",
                "bagn[oi]|toilette|servizi" means "toilet", "(?:senza|without) scale" means "without stairs",
                "mangiare|mangiamo|mangia|pranzare|pranziamo|ristorante" means "eat", "pranzo" means "lunch", "fame" means "hungry",
                "bere|beviamo|birra|caffè" means "drink", "ultim[oa]" means "last", "prim[oa]" means "first",
                "chiud" means "close", "apr" means "open", "oggi" means "today", "e|ma" means "but", "vicin[oa]" means "nearest",
            ),
        )
    }

    private val polish = run {
        val to = "(?:(?:na|do|w|we|przy|przed|przez|z|ze) )?"
        val open = "(?:otwart\\p{L}*|zamknięt\\p{L}*|czynn\\p{L}*)"
        Vocabulary(
            "", "tras\\p{L}*",
            listOf("green" to "zielon\\p{L}*", "blue" to "niebiesk\\p{L}*", "red" to "czerwon\\p{L}*", "black" to "czarn\\p{L}*"),
            listOf(
                "gdzie (?:są|jest) (?:wszyscy|reszta|inni|moi znajomi|znajomi|ekipa|grupa)|czekamy na grupę|czekaj na grupę" means "where is everyone",
                "gdzie (?:ja )?jestem|gdzie jesteśmy" asks "where am i",
                "(?:zacznij|rozpocznij|włącz) nagrywa\\p{L}*|nagrywaj(?: dzień| mój dzień)?" means "start recording",
                "(?:zakończ|zatrzymaj|przestań|wyłącz|skończ) (?:nagrywa\\p{L}*|dzień)" means "stop recording",
                "(?:zakończ|zatrzymaj|przerwij|wyłącz|anuluj) (?:nawigacj\\p{L}*|trasę)|anuluj" means "stop navigation",
                "włącz głos|mów dalej" means "voice on",
                "cicho|cisza|wyłącz głos|bądź cicho" means "mute",
                "powtórz|co dalej|co teraz|następny krok" means "repeat",
                "ile jeszcze|jak daleko|jak długo jeszcze|kiedy (?:dojadę|będę|dojedziemy|będziemy)(?: na miejscu)?" means "how long",
                "najkrótsz\\p{L}* kolejk\\p{L}*|najmniejsz\\p{L}* kolejk\\p{L}*|bez kolejki|nie ma kolejki|gdzie najkrócej" means "shortest queue",
                "(?:jak[ai] (?:długa )?(?:jest )?kolejka|jak długa jest kolejka|czy jest kolejka|jest kolejka|ile się czeka|ile czekania)(?: teraz)?(?: $to(.+))?" asks "how long is the queue at $1",
                "(?:o której|kiedy) (?:się )?(zamyka|otwier)\\p{L}*(?: się)? (.+)" asks "when does $2 $1",
                "(?:o której|kiedy) (?:jest )?(zam)(?:knięcie|ykają) (.+)" asks "when does $2 zamyka",
                "(?:do kiedy|do której|jak długo) (?:jest |są |działa |działają |jeździ |jeżdżą )?(?:$open )?(.+)" asks "how late is $1 open",
                "(?:czy )?(?:jest |są )?(?:jeszcze )?$open (?:jest |są )?(.+)" asks "is $1 open",
                "(?:czy )?(?:działa|działają|jeździ|jeżdżą) (.+)" asks "is $1 open",
                "(?:czy )?(.+?) (?:jest |są )?(?:jeszcze )?(?:$open|działa|jeździ)" asks "is $1 open",
                "(?:prowadź|zaprowadź|sprowadź)(?: mnie)? (?:na dół|w dół)|jak (?:zjechać|zjadę)(?: na dół| w dół)?(?: stąd)?" asks "take me down",
                "(?=.*(?:łatw|łagodn|spokojn|lekk)).*(?:na dół|w dół|zjazd|zjecha|do doliny|do wioski).*" asks "easiest way down",
                "wszystkie trasy (?:są )?(?:ok|dobre|mogą być)|każda trasa (?:jest )?(?:ok|dobra)|mogą być wszystkie(?: trasy)?" means "all slopes are fine",
                "raczej (?:nie|bez)|wolę (?:nie|bez)|lepiej (?:nie|bez)|w miarę możliwości bez" means "rather not",
                "wolę (.+?) (?:niż|od|zamiast) (.+)" means "prefer $1 over $2",
                "(?:są|jest) ok|mogą być|może być" means "fine",
                "(?:nie omijaj|przestań omijać)(?: już)?" means "stop avoiding",
                "(?:omijaj|omiń|unikaj|nie chcę|nie prowadź(?: mnie)?) $to" means "avoid ",
                "żadnych" means "no", "bez" means "without",
                "nie jestem głodn\\p{L}|nie chce mi się jeść" means "i'm not hungry",
                "(?:nazwij|nazwijmy|nazywaj)" means "call",
                "dla (?:grupy|wszystkich|nas)" means "for the group",
                "gdzie (?:jest|są|znajduje się|znajdę)(?: teraz)?" means "where is",
                "gdzie" means "where is",
                "(?:prowadź|zaprowadź|zabierz|nawiguj|kieruj|jedziemy|jedźmy|jedź|chodźmy|idziemy|chcę jechać|chcę dojechać|jak dojechać|jak dojadę|znajdź|weźmy)(?: mnie| nas)? $to" means "take me to ",
                Regex("^(?!.*take me)(.{1,40}?) (?:to|oznacza|to jest) (?=(?:tras|krzes|kanap|gondol|kolej|orczyk|wyciąg|ten |ta ))") to "$1 is ",
            ),
            listOf(
                "(?:górn\\p{L}* stacj\\p{L}*|na sam\\p{L} gór\\p{L}|na gór\\p{L}|gór[aęy]|szczyt\\p{L}*)" means "top",
                "(?:doln\\p{L}* stacj\\p{L}*|na sam dół|na dół|na dole|dół|dołu)" means "bottom",
                "ten|ta|tę|tą|tego|tej|tym" means "this", "tu|tutaj" means "here",
                "tras\\p{L}*|nartostrad\\p{L}*" means "slope", "(?:kolej\\p{L}* |wyciąg\\p{L}* )?krzes(?:eł|ł)\\p{L}*|kanap\\p{L}*" means "chair",
                "(?:kolej\\p{L}* )?gondol\\p{L}*" means "gondola", "kolej\\p{L}* linow\\p{L}*" means "cable car",
                "(?:wyciąg\\p{L}* )?(?:orczyk\\p{L}*|talerzyk\\p{L}*)" means "drag", "wyciąg\\p{L}*|kolejk\\p{L}* linow\\p{L}*" means "lift",
                "toalet\\p{L}*|łazienk\\p{L}*|wc|ubikacj\\p{L}*" means "toilet", "(?:bez|without) schodów" means "without stairs",
                "zjeść|zjemy|jeść|jedzenie|jedzenia|restauracj\\p{L}*|schronisk\\p{L}*" means "eat", "obiad\\p{L}*|lunch\\p{L}*" means "lunch", "głodn\\p{L}*" means "hungry",
                "napić się|piwo|piwa|kaw[aęy]|bar\\p{L}*" means "drink", "ostatni\\p{L}*" means "last", "pierwsz\\p{L}*" means "first",
                "zamyka" means "close", "otwier" means "open", "dziś|dzisiaj" means "today", "ale" means "but", "najbliższ\\p{L}*" means "nearest",
            ),
        )
    }

    private val french = run {
        val the = "(?:l'|(?:la|le|les) )?"
        val to = "(?:(?:à l'|de l'|jusqu'à l')|(?:à la|jusqu'à la|jusqu'au|jusqu'à|à|au|aux|vers|sur|dans|par|pour|en|du|de la|des|de|une|un) )?$the"
        val open = "(?:ouvert(?:e|s|es)?|fermé(?:e|s|es)?|en service)"
        Vocabulary(
            the, "pistes?",
            listOf("green" to "vertes?", "blue" to "bleues?", "red" to "rouges?", "black" to "noires?"),
            listOf(
                "où (?:est|sont) (?:tout le monde|les autres|mes amis|les amis|le groupe|la bande)|ils sont où|on attend le groupe|attends le groupe" means "where is everyone",
                "où (?:suis-je|je suis|est-ce que je suis|on est|sommes-nous)|je suis où|on est où" asks "where am i",
                "(?:démarre|commence|lance)(?: à enregistrer| l'enregistrement| la journée| ma journée)|enregistre ma journée" means "start recording",
                "(?:arrête|stoppe|termine|finis)(?: d'enregistrer| l'enregistrement| la journée| ma journée)" means "stop recording",
                "(?:arrête|stoppe|annule|termine)(?: la| le| l')? ?(?:navigation|guidage|itinéraire)|annule" means "stop navigation",
                "(?:remets|active|réactive)(?: la| le)? (?:voix|son)" means "voice on",
                "silence|tais-toi|chut|coupe(?: la| le)? (?:voix|son)" means "mute",
                "répète|redis|et après|et maintenant|c'est quoi la suite|prochaine étape" means "repeat",
                "(?:dans )?combien de temps(?: encore)?(?= *$)|encore combien(?: de temps)?|c'est encore loin|quand (?:est-ce que )?(?:j'arrive|on arrive)|on arrive quand" means "how long",
                "file (?:d'attente )?la (?:plus courte|moins longue)|plus courte file|(?:le )?moins (?:de file|d'attente|de monde|de queue)|(?:sans|pas de) (?:file|queue|attente)" means "shortest queue",
                "(?:il y a (?:combien|beaucoup) (?:de file|d'attente|de queue|de monde)|combien (?:de file|d'attente|de queue|de temps d'attente)|combien de temps on attend|il y a (?:de la file|une file|la queue|de l'attente)|(?:elle est longue|quelle est) la file)(?: en ce moment| maintenant)?(?: $to(.+))?" asks "how long is the queue at $1",
                "(?:à quelle heure|quand)(?: est-ce que)? (ferm|ouvr)(?:e|ent) (.+)" asks "when does $2 $1",
                "(?:à quelle heure|quand)(?: est-ce que)? (.+?) (ferm|ouvr)(?:e|ent)(?:-(?:t-)?(?:il|elle|ils|elles))?" asks "when does $1 $2",
                "(.+?) (ferm|ouvr)(?:e|ent) (?:à quelle heure|quand)" asks "when does $1 $2",
                "jusqu'à (?:quand|quelle heure)(?: est-ce que)? (.+?) (?:est|sont|tourne|tournent|reste|restent)(?: $open)?" asks "how late is $1 open",
                "(?:est-ce que )?(.+?) (?:est|sont|est-elle|est-il)(?: encore| toujours)? $open" asks "is $1 open",
                "(?:est-ce que )?(.+?) (?:tourne|tournent|marche)(?: encore| toujours)?" asks "is $1 open",
                "(?:emmène|ramène|guide)-moi (?:en bas|jusqu'en bas)|comment (?:je descends|descendre|redescendre)(?: d'ici)?" asks "take me down",
                "(?=.*(?:facile|simple|tranquille|douce?(?![\\p{L}])|moins raide)).*(?:descen|en bas|jusqu'en bas|à la vallée|au village).*" asks "easiest way down",
                "toutes les pistes (?:me )?(?:vont|conviennent)(?: bien)?|toutes les couleurs (?:me )?vont" means "all slopes are fine",
                "(?:je préfère|plutôt|de préférence) (?:pas|éviter|sans)|si possible (?:pas|sans)" means "rather not",
                "(?:je préfère|plutôt) (.+?) (?:aux|que|à la place des|au lieu des|plutôt que) (.+)" means "prefer $1 over $2",
                "ça va|me vont|me va|vont bien" means "fine",
                "n'évite plus|arrête d'éviter" means "stop avoiding",
                "(?:évite|éviter|saute|ne m'emmène pas|m'emmène pas|je ne veux pas(?: aller| prendre)?|je veux pas(?: aller| prendre)?) $to" means "avoid ",
                "(?:pas|plus|aucune) (?:de |d')?(?=$the?(?:pistes? )?(?:noire|rouge|bleue|verte))" means "no ", "sans" means "without",
                "(?:je n'ai|j'ai) pas faim" means "i'm not hungry",
                "(?:appelle|appelons|nomme)(?:-(?:le|la|les))?" means "call",
                "pour (?:le groupe|tout le monde|nous)" means "for the group",
                "(?:où est|où sont|où se trouve|où se trouvent|c'est où)(?: maintenant)?" means "where is",
                "où" means "where is",
                "(?:emmène-moi|emmène moi|amène-moi|conduis-moi|guide-moi|mène-moi|on va|allons|va|je veux aller|je voudrais aller|comment aller|comment on va|direction|itinéraire vers|trouve-moi|trouve|prenons|on prend) $to" means "take me to ",
                Regex(",? c'est(?= )") to " is", "est" means "is",
            ),
            listOf(
                "(?:$the)?(?:gare amont|sommet|haut|en haut)(?: de la| de l'| du| de)?" means "top of",
                "(?:$the)?(?:gare aval|bas|en bas|départ|pied)(?: de la| de l'| du| de)?" means "bottom of",
                "ce|cet|cette|celle-ci|celui-ci|ça" means "this", "ici" means "here",
                "(?:$the)?pistes?" means "slope", "(?:$the)?(?:télésièges?|telesieges?|sièges?)" means "chair", "(?:$the)?(?:télécabines?|telecabines?|cabines?|œufs)" means "gondola",
                "(?:$the)?(?:téléphériques?|telepheriques?)" means "cable car", "(?:$the)?(?:téléskis?|teleskis?|tire-fesses)" means "drag",
                "(?:$the)?(?:remontées?(?: mécaniques?)?)" means "lift",
                "toilettes?|wc" means "toilet", "(?:sans|without) (?:marches|escaliers?)" means "without stairs",
                "manger|mange|déjeuner|resto" means "eat", "faim" means "hungry",
                "boire|boit|bière|café|vin chaud" means "drink", "dernière?s?" means "last", "premi(?:er|ère)s?" means "first",
                "ferm" means "close", "ouvr" means "open", "aujourd'hui" means "today", "et|mais" means "but", "plus proches?" means "nearest",
            ),
        )
    }

    private val german = run {
        val the = "(?:(?:die|der|den|dem|das|des) )?"
        val to = "(?:(?:zur|zum|zu|nach|auf|in|ins|im|an|am|ans|bei|beim|richtung|mit|über|vor) )?$the"
        val open = "(?:offen|geöffnet|zu|geschlossen|gesperrt|in betrieb)"
        Vocabulary(
            the, "pisten?",
            listOf("green" to "grünen?", "blue" to "blauen?", "red" to "roten?", "black" to "schwarzen?"),
            listOf(
                "wo (?:sind|ist) (?:alle|die anderen|meine freunde|die freunde|die gruppe|die crew)|(?:auf die gruppe warten|warte auf die gruppe)" means "where is everyone",
                "wo (?:bin ich|sind wir)" asks "where am i",
                "(?:starte|start)(?: die)? (?:aufzeichnung|aufnahme)|(?:aufzeichnung|aufnahme) starten|zeichne meinen tag auf|starte (?:den|meinen) (?:tag|skitag)" means "start recording",
                "(?:stopp|stoppe|beende)(?: die)? (?:aufzeichnung|aufnahme)|(?:aufzeichnung|aufnahme) (?:beenden|stoppen)|beende (?:den|meinen) (?:tag|skitag)" means "stop recording",
                "(?:stopp|stoppe|beende)(?: die)? (?:navigation|route)|(?:navigation|route) (?:beenden|stoppen|abbrechen)|abbrechen" means "stop navigation",
                "(?:stimme|ton|ansagen) (?:an|ein|einschalten)|sprich wieder" means "voice on",
                "ruhe|sei still|sei leise|(?:stimme|ton|ansagen) (?:aus|ausschalten)" means "mute",
                "wiederhole|wiederholen|nochmal|noch mal|was kommt (?:jetzt|als nächstes|dann)|wie geht es weiter|wie geht's weiter|nächster schritt" means "repeat",
                "wie lange noch|wie lange dauert(?: es| das)?(?: noch)?|wie weit(?: ist es)?(?: noch)?|wann (?:bin ich|sind wir) (?:da|dort)|wann komme ich an" means "how long",
                "kürzeste\\p{L}* (?:schlange|wartezeit)|am wenigsten los|(?:keine|ohne) (?:schlange|wartezeit)|wo (?:muss ich|wartet man) am kürzesten(?: warten)?" means "shortest queue",
                "(?:wie lang(?:e)? ist (?:die schlange|die wartezeit)|wie lange (?:wartet man|warte ich|steht man an)|wie viel ist los|ist (?:viel los|eine schlange)|gibt es eine schlange)(?: gerade| jetzt)?(?: $to(.+))?" asks "how long is the queue at $1",
                "(?:wann|um wie viel uhr) (schließ|öffne|mach)\\p{L}* (.+?)(?: (?:auf|zu))?" asks "when does $2 $1",
                "(?:bis wann|wie lange) (?:ist|sind|läuft|laufen|fährt|fahren|hat|haben) (.+?)(?: noch)?(?: $open)?" asks "how late is $1 open",
                "(?:ist|sind|hat|haben) (.+?)(?: noch| schon| gerade)? $open" asks "is $1 open",
                "(?:läuft|fährt|laufen|fahren) (.+?)(?: noch| gerade| heute)?" asks "is $1 open",
                "(?:bring|führ|führe) mich (?:runter|nach unten|ins tal)|wie komme ich (?:hier )?(?:runter|nach unten|ins tal)(?: von hier)?" asks "take me down",
                "(?=.*(?:leicht|einfach|sanft|flach|gemütlich)).*(?:runter|hinunter|ins tal|nach unten|abfahrt|ins dorf).*" asks "easiest way down",
                "alle pisten (?:sind |gehen )?(?:ok|okay|gut|in ordnung)?|alle farben (?:sind |gehen )?(?:ok|okay)" means "all slopes are fine",
                "(?:lieber|möglichst|wenn möglich) (?:nicht|keine)" means "rather not",
                "lieber (.+?) (?:als|statt) (.+)" means "prefer $1 over $2",
                "(?:sind|ist) (?:ok|okay|in ordnung)|gehen klar" means "fine",
                "(.+) (?:nicht mehr meiden|wieder nutzen|wieder nehmen)" asks "stop avoiding $1",
                "meide(?:n)? (.+) nicht mehr" asks "stop avoiding $1",
                "(.+) (?:meiden|vermeiden|auslassen)" asks "avoid $1",
                "(?:meide|vermeide|umfahre|bring mich nicht|ich will nicht) $to" means "avoid ",
                "keine[nr]?" means "no", "ohne" means "without",
                "(?:ich habe )?(?:keinen|no) hunger" means "i'm not hungry",
                "(?:nenn|nenne|nennen wir)" means "call",
                "für (?:die gruppe|alle|uns)" means "for the group",
                "(?:wo ist|wo sind|wo finde ich|wo gibt es|wo gibt's)(?: gerade| jetzt)?" means "where is",
                "wo" means "where is",
                "(?:bring mich|führ mich|führe mich|navigiere(?: mich)?|fahren wir|wir fahren|fahr|lass uns|los|gehen wir|auf geht's|ich will|ich möchte|wie komme ich|finde|nehmen wir|nimm) $to" means "take me to ",
                "ist|heißt" means "is",
            ),
            listOf(
                "bergstation|gipfel|nach (?:ganz )?oben|ganz oben|oben|spitze" means "top",
                "talstation|nach (?:ganz )?unten|ganz unten|unten|einstieg" means "bottom",
                "diese[rnms]?" means "this", "hier" means "here",
                "(?:$the)?(?:pisten?|abfahrt)" means "slope", "(?:$the)?(?:sessellifts?|sesselbahn|sessel)" means "chair", "(?:$the)?(?:gondelbahn|gondel|kabinenbahn|umlaufbahn)" means "gondola",
                "(?:$the)?(?:seilbahn|pendelbahn|luftseilbahn)" means "cable car", "(?:$the)?(?:schlepplifts?|schlepper|tellerlift|ankerlift|bügellift)" means "drag",
                "(?:$the)?(?:lifte?n?|liften|bahn|bahnen)" means "lift",
                "toiletten?|klo|wc" means "toilet", "(?:ohne|without) (?:treppen?|stufen)" means "without stairs",
                "essen|hütten?" means "eat", "mittagessen|mittag" means "lunch", "hunger|hungrig" means "hungry",
                "trinken|bier|kaffee|glühwein" means "drink", "letzte[rnms]?" means "last", "erste[rnms]?" means "first",
                "schließ|mach" means "close", "öffne" means "open", "heute" means "today", "und|aber" means "but", "nächste[rnms]?" means "nearest",
            ),
        )
    }
}
