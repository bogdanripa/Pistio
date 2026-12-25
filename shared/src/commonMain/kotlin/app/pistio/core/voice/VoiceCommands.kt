package app.pistio.core.voice

import app.pistio.core.routing.WayEnd
import app.pistio.core.routing.WayEnds

import app.pistio.core.Coordinate
import app.pistio.core.map.MapWay
import app.pistio.core.map.Place
import app.pistio.core.map.Places
import app.pistio.core.map.Fuzzy
import app.pistio.core.routing.Need
import app.pistio.core.map.ResortMap
import app.pistio.core.map.Village
import app.pistio.core.map.Villages
import app.pistio.core.map.WayType
import app.pistio.core.map.LiftType
import app.pistio.core.i18n.Speech
import app.pistio.core.social.Alias
import app.pistio.core.social.AliasBook
import app.pistio.core.routing.SlopeChoice
import app.pistio.core.social.AliasScope

enum class VoiceIntent {
    NAVIGATE, STOP_NAVIGATION, START_RECORDING, STOP_RECORDING, REPEAT, ETA, WHERE_AM_I, MUTE, UNMUTE,
    /** "Where is everyone?": start (or report) waiting for the group at the current position. */
    GROUP_STATUS,
    /** "Call this lift N1", "N1 is the Fortini chair", "N1 înseamnă telescaunul Fortini". */
    TEACH_ALIAS,
    /** "Where are the toilets?", "toilets without stairs", "unde e toaleta?". See [VoiceCommand.stepFree]. */
    FIND_TOILETS,
    /** "Where can we eat?", "unde mâncăm?". */
    FIND_FOOD,
    /** "Where's a bar?", "o bere?". */
    FIND_DRINK,
    /** "Avoid black slopes", "prefer red over black", "all slopes are fine". See [VoiceCommand.slopeChoices]. */
    SET_ROUTE_PREFS,
    /** "Which lift has the shortest queue?", "unde e coada mai mică?". */
    SHORTEST_QUEUE,
    /** "How busy is the Fortini chair?". [VoiceCommand.way] null: the lift I'm at, else the shortest queue. */
    LIFT_QUEUE,
    /** "Is Fortini open?", "when does the last lift close?". [VoiceCommand.way] null: the lifts in general. */
    IS_OPEN,
    /** "The easiest way down", "vreau ceva ușor până jos". */
    EASY_WAY_DOWN,
    /** "Where's Ana?". See [VoiceCommand.person]. */
    FIND_FRIEND,
    /** "Avoid the Fortini chair". [VoiceCommand.way] null: this one, the lift or slope I'm on. */
    AVOID_WAY,
    /** "Stop avoiding the Fortini chair". */
    USE_WAY,
    UNKNOWN,
}

/**
 * What the skier asked for. For [VoiceIntent.NAVIGATE], [destination] is where to route to (a lift's
 * bottom station, a slope's start, or a meeting point) and [reply] is what to say back.
 */
data class VoiceCommand(
    val intent: VoiceIntent,
    val reply: String,
    val query: String? = null,
    val way: MapWay? = null,
    val destination: Coordinate? = null,
    val destinationName: String? = null,
    /** TEACH_ALIAS: the nickname, and who it's for. [way] null means "this one", the lift or slope I'm on. */
    val aliasPhrase: String? = null,
    val aliasScope: AliasScope = AliasScope.PERSONAL,
    /** NAVIGATE: a slope or lift was named without saying which end: ask "Top or bottom?" (no [destination] yet). */
    val askEnd: Boolean = false,
    /** NAVIGATE: the nickname that was understood, if any. */
    val alias: Alias? = null,
    /** FIND_TOILETS: only toilets known to be at slope level (no stairs in ski boots). */
    val stepFree: Boolean = false,
    /** NAVIGATE: the seeded local name that was understood ("Spinale", "5 Laghi"). */
    val place: Place? = null,
    /** NAVIGATE: a village was named; which of its parts to ski to depends on where the skier is ([app.pistio.core.routing.Router.nearestPart]). */
    val village: Village? = null,
    /** "green" / "blue" / "red" / "black" → what the skier now wants for that colour. With SET_ROUTE_PREFS, or along with another request ("lunch, but no blacks"): then say [VoiceCommands.coloursReply] first. */
    val slopeChoices: Map<String, app.pistio.core.routing.SlopeChoice> = emptyMap(),
    /** FIND_FRIEND: the friend's name, or what was said when nobody here is called that. */
    val person: String? = null,
) {
    /** The [Need] behind a FIND_* intent. */
    val need: Need? get() = when (intent) {
        VoiceIntent.FIND_TOILETS -> Need.TOILETS
        VoiceIntent.FIND_FOOD -> Need.FOOD
        VoiceIntent.FIND_DRINK -> Need.DRINK
        else -> null
    }
}

/**
 * Understands short spoken requests in English and Romanian (the other languages through [SpokenRequests]): "let's go to slope 32", "take me to the
 * Fortini chair", "du-mă la pârtia 32", "stop navigation", "what's next", "how long".
 * Speech recognition itself is done by the phone or watch; this only interprets the text.
 */
object VoiceCommands {
    private val navigate = listOf(
        "let's go to", "lets go to", "let us go to", "take me to", "navigate to", "directions to", "route to",
        "how do i get to", "get me to", "guide me to", "head to", "go to", "bring me to", "find",
        "du-mă la", "du-ma la", "du mă la", "du ma la", "hai la", "hai spre", "mergem la", "mergem spre",
        "navighează la", "navigheaza la", "navighează spre", "navigheaza spre", "vreau să ajung la",
        "vreau sa ajung la", "vreau la", "spre", "let's take", "lets take", "take", "luăm", "luam",
        "ghidează-mă la", "ghideaza-ma la", "ghidează-mă spre", "ghideaza-ma spre", "guide me",
        // "Du-mă sus la telegondola Spinale", "du-mă în vârful …": the end words stay in the target.
        "du-mă", "du-ma", "du mă", "du ma", "ghidează-mă", "ghideaza-ma",
    )
    private val pisteWords = setOf("slope", "piste", "run", "trail", "pârtia", "partia", "pârtie", "partie", "pârtiei")
    private val liftWords = setOf(
        "lift", "chair", "chairlift", "chair lift", "gondola", "cable car", "drag", "draglift", "t-bar", "button",
        "telescaun", "telescaunul", "telegondola", "telegondolă", "teleschi", "teleschiul", "telecabina", "telecabină",
        "gondolas", "chairs", "chairlifts", "cabin", "cable", "cablecar", "telescaunului", "telegondolei", "telecabinei", "teleschiului",
        "seggiovia", "cabinovia", "funivia", "skilift",
    )

    /** The kind of lift named ("the Spinale gondola", "telescaunul Spinale"); a gondola and a chair can share a name. */
    private val liftKinds: List<Pair<Set<LiftType>, Set<String>>> = listOf(
        setOf(LiftType.GONDOLA, LiftType.CABLE_CAR, LiftType.MIXED_LIFT, LiftType.FUNICULAR) to setOf(
            "gondola", "gondolas", "cabin", "cable car", "cablecar", "telegondola", "telegondolă", "telegondolei",
            "telecabina", "telecabină", "telecabinei", "cabinovia", "funivia", "funicular"),
        setOf(LiftType.CHAIR_LIFT, LiftType.MIXED_LIFT) to setOf(
            "chair", "chairs", "chairlift", "chairlifts", "chair lift", "telescaun", "telescaunul", "telescaunului", "seggiovia"),
        setOf(LiftType.DRAG_LIFT, LiftType.T_BAR, LiftType.J_BAR, LiftType.PLATTER, LiftType.ROPE_TOW) to setOf(
            "drag", "draglift", "drag lift", "t-bar", "button", "teleschi", "teleschiul", "teleschiului", "skilift"),
    )

    /** The lift types the words name, or null when they name none (or contradict each other). */
    private fun spokenLiftTypes(words: List<String>, text: String): Set<LiftType>? {
        val hit = liftKinds.filter { (_, ws) -> ws.any { w -> if (' ' in w) text.contains(w) else w in words } }
        return if (hit.size == 1) hit.single().first else null
    }
    private val filler = setOf("the", "a", "to", "number", "nr", "no", "please", "top", "bottom", "of", "la", "de", "numărul", "numarul", "sus", "jos", "base", "foot", "summit", "upper", "lower", "baza", "bază", "vârful", "varful",
        "on", "in", "în", "pe", "at", "station", "stația", "statia", "stației", "statiei", "end", "capătul", "capatul", "ei", "lui", "up", "me", "us")
    private val numbers = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
        "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14,
        "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19,
        // Italian and Romanian, for "cinque laghi" / "cinci lacuri".
        "uno" to 1, "due" to 2, "tre" to 3, "quattro" to 4, "cinque" to 5, "sette" to 7, "otto" to 8, "dieci" to 10,
        "doi" to 2, "două" to 2, "trei" to 3, "patru" to 4, "cinci" to 5, "șase" to 6, "sase" to 6, "șapte" to 7, "sapte" to 7, "zece" to 10,
    )
    private val tens = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)

    fun parse(text: String, map: ResortMap?): VoiceCommand = parse(text, map, Speech.EN)

    fun parse(text: String, map: ResortMap?, speech: Speech): VoiceCommand = parse(text, map, speech, emptyList())

    /** [friends]: the names "where's Ana?" can be about. */
    fun parse(text: String, map: ResortMap?, speech: Speech, friends: List<String>): VoiceCommand {
        val t = SpokenRequests.english(text.lowercase().trim().trimEnd('.', '!', '?', ' ', '\u00A0').replace(Regex("\\s+"), " "), speech.lang)
        fun has(vararg phrases: String) = phrases.any { t.contains(it) }
        val s = speech

        when {
            // Questions about lifts come first: "how long is the queue" isn't about my route, nor "cât mai e deschis".
            else -> LiftQuestions.parse(t, map, s)?.let { return it }
        }
        when {
            has("start recording", "start tracking", "record my day", "pornește înregistrarea", "porneste inregistrarea", "începe înregistrarea") ->
                return VoiceCommand(VoiceIntent.START_RECORDING, s.texts.recordingYourSkiDay)
            has("stop recording", "finish my day", "finish recording", "end my day", "oprește înregistrarea", "opreste inregistrarea") ->
                return VoiceCommand(VoiceIntent.STOP_RECORDING, s.texts.skiDaySaved)
            has("stop navigation", "stop navigating", "cancel route", "cancel navigation", "end route", "stop route",
                "oprește navigarea", "opreste navigarea", "oprește navigația", "opreste navigatia", "anulează traseul", "anuleaza traseul") || t == "stop" || t == "cancel" ->
                return VoiceCommand(VoiceIntent.STOP_NAVIGATION, s.texts.navigationStopped)
            has("unmute", "voice on", "speak again", "sound on", "pornește vocea") ->
                return VoiceCommand(VoiceIntent.UNMUTE, s.texts.voiceGuidanceOn)
            has("mute", "be quiet", "silence", "quiet", "voice off", "taci", "liniște", "liniste") ->
                return VoiceCommand(VoiceIntent.MUTE, s.texts.voiceGuidanceMuted)
            has("repeat", "say again", "what's next", "whats next", "what is next", "next instruction", "repetă", "repeta", "ce urmează", "ce urmeaza") ->
                return VoiceCommand(VoiceIntent.REPEAT, "")
            has("how long", "how far", "when do i arrive", "when will i get", "cât mai", "cat mai", "cât durează", "cat dureaza") ->
                return VoiceCommand(VoiceIntent.ETA, "")
            Regex("\\beta\\b").containsMatchIn(t) -> return VoiceCommand(VoiceIntent.ETA, "")
            has("where is everyone", "where's everyone", "wheres everyone", "where are the others", "where are my friends",
                "where is the group", "where's the group", "is everyone coming", "is everyone ok", "is everyone okay",
                "wait for the group", "waiting for the group", "wait for everyone", "regroup",
                "unde sunt ceilalți", "unde sunt ceilalti", "unde sunt toți", "unde sunt toti", "unde e gașca", "unde e gasca",
                "unde e grupul", "unde sunt prietenii", "așteptăm grupul",
                "asteptam grupul", "vin toți", "vin toti") ->
                return VoiceCommand(VoiceIntent.GROUP_STATUS, "")
            has("where am i") || t == "unde sunt" || t.startsWith("unde sunt eu") ->
                return VoiceCommand(VoiceIntent.WHERE_AM_I, "")
        }
        withoutColours(t, map, s, friends)?.let { return it }
        whereIs(t, map, s, friends)?.let { return it }
        // "I'm not hungry, take me to slope 12": a slope or lift named after "take me to" is what they want.
        destination(t)?.takeIf { map != null && facility(it) == null }?.let { resolve(it, map!!, s) }
            ?.takeIf { it.way != null }?.let { return it }
        if (!namesAPlace(t, map) && !aboutSomeoneElse(t)) facility(t)?.let { return it }
        routePrefs(t, s)?.let { return it }
        goRound(t, map, s)?.let { return it }
        teach(t, map, s)?.let { return it }

        // A nickname or local name on its own ("N1", "Spinale", "5 lague") is a destination too.
        if (map != null) {
            val alias = s.aliases?.match(normaliseNumbers(t), map.id)
            if (alias != null && AliasBook.normalise(normaliseNumbers(t)) == AliasBook.normalise(alias.phrase)) return resolve(t, map, s)
            val bare = Places.fold(normaliseNumbers(t))
            val place = Places.match(normaliseNumbers(t), map.places)
            if (villageNamed(t, map) != null) return resolve(t, map, s)
            if (place != null && (listOf(place.name) + place.spoken).any { Fuzzy.close(bare, Places.fold(it)) || Places.fold(it) == bare }) return resolve(t, map, s)
        }

        val asked = destination(t)
        // "Slope 32" / "Fortini chair" on its own is a destination too.
        val target = asked ?: t.takeIf { t.split(' ').any { it in pisteWords || it in liftWords } }
            ?: return VoiceCommand(VoiceIntent.UNKNOWN, s.texts.sorryIDidntCatchThat)

        if (map == null) return VoiceCommand(VoiceIntent.NAVIGATE, s.texts.chooseASkiAreaFirst, query = target)
        val found = resolve(target, map, s)
        // A whole sentence with "lift" or "slope" somewhere in it isn't the name of one: "I couldn't find slope i want long easy".
        if (asked == null && found.way == null && found.destination == null && t.split(' ').size > MAX_NAME_WORDS)
            return VoiceCommand(VoiceIntent.UNKNOWN, s.texts.sorryIDidntCatchThat)
        return found
    }
    private const val MAX_NAME_WORDS = 4

    /** What comes after "take me to", "du-mă la"…; null without one. */
    private fun destination(t: String): String? =
        navigate.firstOrNull { t.startsWith(it) || t.contains(" $it ") }?.let { t.substringAfter(it).trim() }

    /** "This lift", "asta", "it": the one I'm on. */
    internal fun isThis(said: String): Boolean = said.split(' ').all { it in thisWords }

    /** The slope or lift [said] names, whichever end; null when none. */
    internal fun wayNamed(said: String, map: ResortMap?, s: Speech): MapWay? = map?.let { resolve(said, it, Speech(s.lang, s.aliases)).way }

    private val someoneElse = Regex("^can (?!we |i |you )")
    /** "Can Ana get to the same hut as me?" isn't me looking for a hut, nor is "I'm not hungry". */
    private fun aboutSomeoneElse(t: String): Boolean =
        someoneElse.containsMatchIn(t) || t.contains("not hungry") || t.contains("nu mi-e foame") || t.contains("nu mi e foame")

    private val noColours = Regex("[,;]?\\s*(?:\\b(?:and|but|și|si|dar)\\s+)?(?:\\b(?:avoid|avoiding|no|without|with no|skip|skipping)|(?<!\\p{L})(?:fără|fara|evită|evita|evitând|evitand))\\s+(?:any |the |all )?(?:(?:pârtii|partii|pârtiile|partiile)\\s+)?(\\p{L}+)(?:\\s+(?:slopes?|runs?|pistes?))?$")

    /** "Lunch, but no blacks": the colours first, then the rest of the sentence. Null when it's only one of the two. */
    private fun withoutColours(t: String, map: ResortMap?, s: Speech, friends: List<String>): VoiceCommand? {
        val m = noColours.find(t) ?: return null
        val rest = t.substring(0, m.range.first).trim()
        val colour = colourWords.firstOrNull { (_, r) -> r.matches(m.groupValues[1]) }?.first ?: return null
        if (rest.isEmpty()) return null
        val c = parse(rest, map, s, friends)
        if (c.need == null && (c.intent != VoiceIntent.NAVIGATE || (c.destination == null && !c.askEnd))) return null
        return c.copy(slopeChoices = mapOf(colour to SlopeChoice.AVOID))
    }

    /** What to say about the colours that came along with another request; "" when none did. */
    fun coloursReply(cmd: VoiceCommand, s: Speech): String = if (cmd.slopeChoices.isEmpty()) "" else prefsReply(cmd.slopeChoices, s) + " "

    private val whereQuestion = Regex("^(?:where is|where's|wheres|where are|unde e|unde este|unde-i|unde îi|unde ii)\\s+(.+)$")
    private val notAName = setOf("the", "a", "an", "my", "nearest", "closest", "cea", "cel", "cel mai", "o", "un")

    /** "Where's Ana?" / "Where's the Fortini chair?". Toilets, food and drinks have their own answer. */
    private fun whereIs(t: String, map: ResortMap?, s: Speech, friends: List<String>): VoiceCommand? {
        val who = whereQuestion.find(t)?.groupValues?.get(1)?.removeSuffix(" now")?.removeSuffix(" acum")?.trim() ?: return null
        val said = Places.fold(who)
        val friend = friends.firstOrNull { Places.fold(it) == said } ?: friends.firstOrNull { Places.fold(it).substringBefore(' ') == said }
        if (friend != null) return VoiceCommand(VoiceIntent.FIND_FRIEND, "", query = t, person = friend)
        if (facility(who) != null) return null
        if (map != null) resolve(who, map, s).takeIf { it.way != null || it.destination != null }?.let { return it }
        val words = who.split(' ')
        if (words.size > 2 || words[0] in notAName || words.any { w -> w in thisWords || w in pisteWords || w in liftWords || w.any(Char::isDigit) }) return null
        return VoiceCommand(VoiceIntent.FIND_FRIEND, "", query = t, person = words.joinToString(" ") { it.replaceFirstChar(Char::uppercase) })
    }

    private val again = listOf(
        Regex("^(?:stop avoiding|don't avoid|dont avoid|nu mai evita|nu mai ocoli|poți folosi|poti folosi)\\s+(.+)$"),
        Regex("^(?:use|take)\\s+(.+)\\s+again$"),
    )
    private val round = Regex("^(?:please )?(?:avoid|skip|stay away from|keep away from|go round|go around|don't use|dont use|don't take me (?:to|on|up|down)|dont take me (?:to|on|up|down)|don't take|dont take|" +
        "evită|evita|ocolește|ocoleste|sari peste|fără|fara|nu mă duce (?:pe|la|cu|în)|nu ma duce (?:pe|la|cu|in)|nu vreau (?:pe|la|cu|în|in))\\s+(.+?)(?: today| azi| astăzi| astazi)?$")

    /** "Avoid the Fortini chair", "nu vreau pe pârtia 12", "avoid this lift"; and the way back. */
    private fun goRound(t: String, map: ResortMap?, s: Speech): VoiceCommand? {
        fun about(said: String, intent: VoiceIntent): VoiceCommand? =
            if (isThis(said)) VoiceCommand(intent, "", query = t)
            else wayNamed(said, map, s)?.let { VoiceCommand(intent, "", query = t, way = it) }
        again.firstNotNullOfOrNull { it.find(t) }?.let { m -> about(m.groupValues[1], VoiceIntent.USE_WAY)?.let { return it } }
        return round.find(t)?.let { about(it.groupValues[1], VoiceIntent.AVOID_WAY) }
    }

    fun resolve(target: String, map: ResortMap): VoiceCommand = resolve(target, map, Speech.EN)

    /**
     * A slope or lift: straight there when the skier said which end ("top of red 77"), otherwise ask
     * "Top or bottom?" ([VoiceCommand.askEnd]); the answer comes back through [answerEnd].
     */
    private fun endOf(way: MapWay, end: WayEnd?, target: String, s: Speech, said: String, alias: Alias? = null): VoiceCommand {
        val spoken = s.name(way)
        if (end == null) return VoiceCommand(VoiceIntent.NAVIGATE, s.texts.topOrBottom, target, way,
            null, said, alias = alias, askEnd = true)
        val name = if (end == WayEnd.TOP) s.texts.theTopOf(said) else if (way.isLift) said else s.texts.theBottomOf(said)
        val reply = if (end == WayEnd.TOP) s.texts.navigatingToTheTopOf(spoken)
            else if (way.isLift) s.texts.navigatingTo(spoken)
            else s.texts.navigatingToTheBottomOf(spoken)
        return VoiceCommand(VoiceIntent.NAVIGATE, reply, target, way, WayEnds.coordinate(way, end), name, alias = alias)
    }

    /** The skier's answer to "Top or bottom?" about [way]; null when it isn't one (then it's a new command). */
    fun answerEnd(text: String, way: MapWay, s: Speech): VoiceCommand? {
        val end = WayEnds.parse(SpokenRequests.english(text.lowercase().trim(), s.lang)) ?: return null
        return endOf(way, end, text, s, s.nickname(way) ?: s.shortName(way))
    }

    /** The skier's answer to "Go there anyway?": true, false, or null when it isn't one (then it's a new command). */
    fun answerYesNo(text: String): Boolean? {
        val words = Places.fold(text).split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        val told = words.filter { it !in politeWords }
        return when {
            words.isEmpty() -> null
            told.isNotEmpty() && told.all { it in yesWords } -> true
            told.isNotEmpty() && told.all { it in noWords } -> false
            else -> null
        }
    }
    private val yesWords = setOf("yes", "yeah", "yep", "sure", "ok", "okay", "go", "da", "sigur", "hai", "mergem", "mergi", "bine",
        "si", "certo", "andiamo", "va", "bene", "tak", "jasne", "pewnie", "dobrze", "jedziemy", "oui", "ouais", "vas", "y", "d", "accord", "ja", "klar", "gerne", "los")
    private val noWords = setOf("no", "nope", "cancel", "don", "dont", "t", "nu", "renunta", "lasa",
        "annulla", "lascia", "nie", "anuluj", "non", "annule", "nein", "abbrechen")
    private val politeWords = setOf("please", "thanks", "there", "anyway", "te", "rog", "acolo", "totusi", "mersi",
        "grazie", "per", "favore", "comunque", "prosze", "mimo", "merci", "s", "il", "plait", "quand", "meme", "bitte", "danke", "trotzdem")

    /** "Samnaun", "the village of Samnaun": a village, unless a slope or lift has exactly that name. */
    private fun villageNamed(said: String, map: ResortMap): Village? {
        val name = Places.fold(said).split(' ').filter { it !in filler && it !in villageWords }.joinToString(" ")
        if (map.catalog.any { w -> w.name?.let { Places.fold(it) == name } == true }) return null
        return Villages.find(name, map)
    }
    private val villageWords = setOf("village", "town", "resort", "satul", "sat", "orasul", "oras", "statiunea", "statiune", "centru", "centrul")

    /** Finds the slope, lift or meeting point the skier means, nicknames first. */
    fun resolve(target: String, map: ResortMap, speech: Speech): VoiceCommand {
        val s = speech
        val end = WayEnds.parse(target)
        val toTop = end == WayEnd.TOP
        val alias = s.aliases?.match(normaliseNumbers(target), map.id)
        val aliased = alias?.let { map.ways[it.wayId] }
        if (alias != null && aliased != null) {
            return endOf(aliased, end, target, s, alias.phrase, alias = alias)
        }

        val words = normaliseNumbers(target).split(' ', ',').filter { it.isNotBlank() }
        val wantPiste = words.any { it in pisteWords }
        val wantLift = words.any { it in liftWords } || liftWords.any { it.contains(' ') && target.contains(it) }
        // "The Spinale gondola" is gondola 37, "the Spinale chair" chairlift 38: the kind said picks between them.
        val kinds = if (wantLift) spokenLiftTypes(words, target.lowercase()) else null
        fun kindOk(w: MapWay) = kinds == null || w.liftType in kinds

        // Local names ("Spinale", "the 32", "5 lague"), unless the words say otherwise ("slope 32", "Spinale chair").
        val place = Places.match(normaliseNumbers(target), map.places)?.takeIf { p ->
            val w = map.ways[p.wayId]
            w != null && (!wantPiste || w.type == WayType.PISTE) && (!wantLift || (w.type == WayType.LIFT && kindOk(w)))
        }
        if (place != null) {
            val way = map.ways.getValue(place.wayId)
            // "Spinale" is the top of its gondola; "the bottom of the Spinale gondola" is still the bottom.
            val top = if (end == null || !way.isLift) place.toTop || toTop else toTop
            val dest = when {
                top == place.toTop -> place.destination
                else -> WayEnds.coordinate(way, if (top) WayEnd.TOP else WayEnd.BOTTOM)
            }
            val spoken = s.name(way)
            val reply = when {
                place.isArea && top -> s.texts.navigatingToTheTopOfWithName(name = place.name, spoken = spoken)
                top -> s.texts.navigatingToTheTopOf(spoken)
                else -> s.texts.navigatingTo(spoken)
            }
            val called = if (top == place.toTop) place.name
                else WayEnds.name(way, if (top) WayEnd.TOP else WayEnd.BOTTOM, s)
            return VoiceCommand(VoiceIntent.NAVIGATE, reply, target, way, dest, called, place = place)
        }
        val terms = words.filter { it !in pisteWords && it !in liftWords && it !in filler && it != "car" }
        if (terms.isEmpty()) return VoiceCommand(VoiceIntent.NAVIGATE, s.texts.whichSlopeOrLift, query = target)

        villageNamed(target, map)?.let { v ->
            return VoiceCommand(VoiceIntent.NAVIGATE, s.texts.navigatingTo(v.name), target, null, v.parts.first().at, v.name, village = v)
        }

        val candidates = map.catalog.filter {
            when {
                wantPiste && !wantLift -> it.type == WayType.PISTE
                wantLift && !wantPiste -> it.type == WayType.LIFT
                else -> true
            }
        }.let { all -> all.filter(::kindOk).ifEmpty { all } }
        // A bare name shared by a lift and its slopes ("Spinale": gondola 37, chairlift 38, black 70, red 73) is the
        // area: the top of its main lift, the biggest cabin first, then the longest. A hut or peak only if no lift has it.
        if (!wantPiste && !wantLift && terms.none { it.all(Char::isDigit) }) {
            val named = candidates.filter { w -> w.name?.let { n -> val nw = Places.fold(n).split(' '); terms.all { Places.fold(it) in nw } } == true }
            val lifts = named.filter { it.isLift }
            if (lifts.isNotEmpty() && named.size > 1) {
                val main = lifts.maxWith(compareBy<MapWay>({ it.liftType?.isEnclosed == true }, { it.length }))
                return endOf(main, end ?: WayEnd.TOP, target, s, s.shortName(main))
            }
        }
        val number = terms.firstOrNull { it.all(Char::isDigit) }
        val way: MapWay? = number?.let { n -> candidates.filter { it.ref.equals(n, ignoreCase = true) }.sortedBy { if (it.type == WayType.PISTE) 0 else 1 }.firstOrNull() }
            ?: candidates.firstOrNull { w -> w.name?.lowercase()?.let { name -> terms.joinToString(" ") == name.lowercase() } == true }
            ?: map.search(terms.joinToString(" ")).firstOrNull { it in candidates }
            ?: candidates.firstOrNull { w -> terms.all { term -> (w.name.orEmpty() + " " + w.ref.orEmpty()).lowercase().contains(term) } }
            // Misheard names: "spinal express", "pradalgo".
            ?: terms.joinToString(" ").let { heard -> candidates.firstOrNull { w -> w.name?.let { Fuzzy.close(heard, it) } == true } }

        if (way != null) return endOf(way, end, target, s, s.shortName(way))
        val poi = map.pointsOfInterest.firstOrNull { p -> p.name?.lowercase()?.let { n -> terms.all { n.contains(it) } } == true }
        if (poi != null) {
            return VoiceCommand(VoiceIntent.NAVIGATE, s.texts.navigatingTo(s.poiName(poi, map)), target, null, poi.coordinate, s.poiName(poi, map))
        }
        val what = when {
            wantLift && !wantPiste -> s.texts.liftNounOther
            wantPiste -> s.texts.slope
            else -> s.texts.anythingCalled
        }
        return VoiceCommand(VoiceIntent.NAVIGATE, s.texts.iCouldntFind(what = what, terms = terms.joinToString(" ")), target)
    }

    private val toiletWords = listOf("toilet", "bathroom", "restroom", "rest room", "loo", "wc", "pee", "toaletă", "toaleta", "toalete", "baie", "bagno", "gabinetto")
    private val stepFreeWords = listOf("without stairs", "no stairs", "slope level", "step free", "step-free", "fără scări", "fara scari", "la nivelul pârtiei", "la nivelul partiei", "senza scale")
    private val foodWords = listOf("eat", "food", "lunch", "hungry", "restaurant", "hut", "rifugio", "baita", "mâncăm", "mancam", "mâncare", "mancare", "prânz", "pranz", "mi-e foame", "mie foame", "restaurant", "cabană", "cabana")
    private val drinkWords = listOf("bar", "drink", "beer", "coffee", "bombardino", "vin brulé", "vin brule", "aperitivo", "bere", "cafea", "să bem", "sa bem", "o bere")

    private val genericPlaceWords = setOf("rifugio", "baita", "malga", "ristorante", "restaurant", "pizzeria", "chalet", "hotel",
        "caffe", "cafe", "stube", "toilette", "toilets", "bar", "cabana", "pub")

    /** "Take me to Rifugio Graffer" names a hut: navigate there rather than to the nearest restaurant. */
    private fun namesAPlace(t: String, map: ResortMap?): Boolean {
        val hay = " ${Places.fold(t)} "
        return map?.pointsOfInterest?.any { p ->
            p.name?.let { n ->
                val name = Places.fold(n)
                hay.contains(" $name ") || name.split(' ').any { w -> w.length >= 4 && w !in genericPlaceWords && hay.contains(" $w ") }
            } == true
        } == true
    }

    private val colourWords = listOf(
        "green" to Regex("\\b(green|greens|verde|verzi|verzile)\\b"),
        "blue" to Regex("\\b(blue|blues|albastr\\w*)\\b"),
        "red" to Regex("\\b(red|reds|ro[sș]ii|ro[sș]ie|ro[sș]iile)\\b"),
        "black" to Regex("\\b(black|blacks|negr\\w*|neagr\\w*)\\b"),
    )

    /**
     * "Avoid black slopes", "no blacks", "I'd rather not do reds", "prefer red over black", "blacks are fine",
     * "all slopes are fine"; "fără pârtii negre", "mai bine fără roșii", "prefer roșii în loc de negre".
     * Not "take me to red 53": a slope's name or number makes it a destination.
     */
    private fun routePrefs(t: String, s: Speech): VoiceCommand? {
        val told = Regex("^(?:don't|dont|do not|never|nu)\\b").containsMatchIn(t)
        if (Regex("\\d").containsMatchIn(t) || !told && navigate.any { t.startsWith(it) || t.contains(" $it ") }) return null
        val padded = " $t "
        fun any(vararg w: String) = w.any { padded.contains(it) }
        val all = any(" all slopes", " any slope", " every slope", " all colours", " all colors", " all the slopes",
            " toate pârtiile", " toate partiile", " orice pârtie", " orice partie")
        val found = colourWords.mapNotNull { (k, r) -> r.find(t)?.let { k to it.range.first } }.sortedBy { it.second }.map { it.first }
        if (found.isEmpty() && !all) return null
        val choices: Map<String, SlopeChoice>
        val prefer = any(" prefer ", " over ", " rather than ", " instead of ", " decât ", " decat ", " în loc de ", " in loc de ")
        val rather = any(" rather not ", " prefer not ", " if possible", " if i can", " mai bine nu", " mai bine fără", " mai bine fara",
            " pe cât posibil", " pe cat posibil", " less ")
        val avoid = any(" avoid", " no ", " without ", " don't want", " dont want", " not ", " never ", " skip ", " don't take ", " dont take ", " nu mai vreau", " nu mă duce", " nu ma duce", " evit", " fără ", " fara ",
            " nu vreau", " deloc")
        val allow = any(" allow", " fine", " ok ", " okay", " happy with", " include", " accept", " can do", " permi", " e bine", " sunt bune",
            " merg pe ", " pot ")
        choices = when {
            all && (allow || !avoid) -> mapOf("green" to SlopeChoice.ALLOW, "blue" to SlopeChoice.ALLOW, "red" to SlopeChoice.ALLOW, "black" to SlopeChoice.ALLOW)
            prefer && !rather && found.size >= 2 -> mapOf(found[0] to SlopeChoice.ALLOW, found[1] to SlopeChoice.PREFER_AVOID)
            rather -> found.associateWith { SlopeChoice.PREFER_AVOID }
            avoid -> found.associateWith { SlopeChoice.AVOID }
            allow -> found.associateWith { SlopeChoice.ALLOW }
            else -> return null
        }
        return VoiceCommand(VoiceIntent.SET_ROUTE_PREFS, prefsReply(choices, s), slopeChoices = choices)
    }

    private fun prefsReply(c: Map<String, SlopeChoice>, s: Speech): String {
        fun name(k: String) = when (k) { "green" -> s.texts.green; "blue" -> s.texts.blue; "red" -> s.texts.red; else -> s.texts.black }
        fun list(choice: SlopeChoice) = c.filterValues { it == choice }.keys.map(::name).let { s.names(it) }
        if (c.size == 4 && c.values.all { it == SlopeChoice.ALLOW }) return s.texts.okEverySlopeColourIs
        return listOfNotNull(
            c.values.any { it == SlopeChoice.AVOID }.takeIf { it }?.let { s.texts.okIllKeepYouOff(list(SlopeChoice.AVOID)) },
            c.values.any { it == SlopeChoice.PREFER_AVOID }.takeIf { it }?.let { s.texts.illUseSlopesOnlyWhen(list(SlopeChoice.PREFER_AVOID)) },
            c.values.any { it == SlopeChoice.ALLOW }.takeIf { it }?.let { s.texts.slopesAreFine(list = list(SlopeChoice.ALLOW).replaceFirstChar { it.uppercase() }, list2 = list(SlopeChoice.ALLOW)) },
        ).joinToString(" ")
    }

    private fun facility(t: String): VoiceCommand? {
        val padded = " ${t.replace(Regex("[^\\p{L}0-9 -]"), " ")} "
        fun any(words: List<String>) = words.any { padded.contains(" $it ") || (it.length > 4 && padded.contains(" $it")) }
        return when {
            any(toiletWords) -> VoiceCommand(VoiceIntent.FIND_TOILETS, "", stepFree = stepFreeWords.any { t.contains(it) })
            any(drinkWords) -> VoiceCommand(VoiceIntent.FIND_DRINK, "")
            any(foodWords) -> VoiceCommand(VoiceIntent.FIND_FOOD, "")
            else -> null
        }
    }

    private val groupSuffixes = listOf(
        " for the group", " for everyone", " for all of us", " for us", " for my group",
        " pentru grup", " pentru toți", " pentru toti", " pentru noi", " pentru toată lumea", " pentru toata lumea",
    )
    private val thisWords = setOf(
        "this", "it", "that", "one", "here", "the", "lift", "slope", "chair", "chairlift", "run", "piste", "gondola", "drag",
        "asta", "aceasta", "acesta", "ăsta", "asta", "ăstuia", "acestui", "acestei", "aici", "instalația", "instalatia",
        "pârtia", "partia", "pârtiei", "partiei", "telescaunul", "telescaunului", "telescaun", "teleschiul", "teleschiului", "teleschi",
        "telegondola", "telegondolei", "pârtii", "partii", "instalații", "instalatii",
    )

    /**
     * "Call this lift N1 (for the group)", "name it the yellow bubble", "N1 is the Fortini chair",
     * "numește telescaunul ăsta N1", "spune-i acestei pârtii Lupu", "N1 înseamnă telescaunul Fortini".
     */
    private fun teach(t: String, map: ResortMap?, s: Speech): VoiceCommand? {
        var text = t.removePrefix("remember that ").removePrefix("remember ").removePrefix("reține că ").removePrefix("retine ca ")
        val scope = if (groupSuffixes.any { text.endsWith(it) }) AliasScope.GROUP else AliasScope.PERSONAL
        groupSuffixes.firstOrNull { text.endsWith(it) }?.let { text = text.removeSuffix(it) }

        // "this one is N1" form: point at where I am.
        val naming = Regex("^(?:let's |lets |we )?(?:call|name|nickname) (.+)$").find(text)?.groupValues?.get(1)
            ?: Regex("^(?:numește|numeste|denumește|denumeste|botează|boteaza|spune-i|spunei|să-i spunem|sa-i spunem|hai să-i spunem|hai sa-i spunem) (.+)$").find(text)?.groupValues?.get(1)
        if (naming != null) {
            val words = naming.split(' ')
            val phrase = words.dropWhile { it in thisWords }.joinToString(" ")
            if (phrase.isBlank()) return null
            return VoiceCommand(VoiceIntent.TEACH_ALIAS, "", query = t, aliasPhrase = AliasBook.tidy(phrase), aliasScope = scope)
        }
        // "N1 is the Fortini chair": only when the right side really is a lift or slope.
        val m = Regex("^(.{1,40}?) (?:is|means|is what we call|înseamnă|inseamna|este|e) (.+)$").find(text) ?: return null
        if (map == null) return null
        val phrase = m.groupValues[1].trim()
        if (phrase.split(' ').size > 6 || phrase.split(' ').first() in setOf("where", "what", "how", "who", "unde", "ce", "cât", "cat", "cine")) return null
        val right = m.groupValues[2]
        if (right.split(' ').all { it in thisWords }) {
            return VoiceCommand(VoiceIntent.TEACH_ALIAS, "", query = t, aliasPhrase = AliasBook.tidy(phrase), aliasScope = scope)
        }
        val found = resolve(right, map, Speech(s.lang, null)).way ?: return null
        return VoiceCommand(VoiceIntent.TEACH_ALIAS, "", query = t, way = found, aliasPhrase = AliasBook.tidy(phrase), aliasScope = scope)
    }

    /** The reply once the app has saved the nickname (or found nothing to attach it to). */
    fun taught(phrase: String, way: MapWay?, scope: AliasScope, speech: Speech): String {
        val s = speech
        if (way == null) return s.texts.imNotSureWhichLift(phrase)
        val official = s.officialName(way)
        return s.texts.gotItIs(phrase = phrase, official = official) +
            if (scope == AliasScope.GROUP) s.texts.illShareItWithYour else ""
    }

    /** "thirty two" → "32", "number twelve" → "12" (recognisers usually give digits already). */
    internal fun normaliseNumbers(s: String): String {
        val out = mutableListOf<String>()
        val words = s.replace('-', ' ').split(' ')
        var i = 0
        while (i < words.size) {
            val w = words[i]
            val ten = tens[w]
            when {
                ten != null -> {
                    val unit = words.getOrNull(i + 1)?.let { numbers[it] }?.takeIf { it in 1..9 }
                    out += (ten + (unit ?: 0)).toString()
                    if (unit != null) i++
                }
                numbers[w] != null -> out += numbers.getValue(w).toString()
                else -> out += words[i]
            }
            i++
        }
        // Keep "t-bar" intact for lift matching.
        return out.joinToString(" ").replace("t bar", "t-bar")
    }
}
