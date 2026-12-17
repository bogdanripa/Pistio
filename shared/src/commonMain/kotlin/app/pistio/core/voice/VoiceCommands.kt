package app.pistio.core.voice

import app.pistio.core.Coordinate
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.i18n.Speech
import app.pistio.core.social.Alias
import app.pistio.core.social.AliasBook
import app.pistio.core.social.AliasScope

enum class VoiceIntent {
    NAVIGATE, STOP_NAVIGATION, START_RECORDING, STOP_RECORDING, REPEAT, ETA, WHERE_AM_I, MUTE, UNMUTE,
    /** "Where is everyone?": start (or report) waiting for the group at the current position. */
    GROUP_STATUS,
    /** "Call this lift N1", "N1 is the Fortini chair", "N1 înseamnă telescaunul Fortini". */
    TEACH_ALIAS,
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
    /** NAVIGATE: the nickname that was understood, if any. */
    val alias: Alias? = null,
)

/**
 * Understands short spoken requests in English and Romanian: "let's go to slope 32", "take me to the
 * Fortini chair", "du-mă la pârtia 32", "stop navigation", "what's next", "how long".
 * Speech recognition itself is done by the phone or watch; this only interprets the text.
 */
object VoiceCommands {
    private val navigate = listOf(
        "let's go to", "lets go to", "let us go to", "take me to", "navigate to", "directions to", "route to",
        "how do i get to", "get me to", "head to", "go to", "bring me to", "find",
        "du-mă la", "du-ma la", "du mă la", "du ma la", "hai la", "hai spre", "mergem la", "mergem spre",
        "navighează la", "navigheaza la", "navighează spre", "navigheaza spre", "vreau să ajung la",
        "vreau sa ajung la", "vreau la", "spre", "let's take", "lets take", "take", "luăm", "luam",
    )
    private val pisteWords = setOf("slope", "piste", "run", "trail", "pârtia", "partia", "pârtie", "partie", "pârtiei")
    private val liftWords = setOf(
        "lift", "chair", "chairlift", "chair lift", "gondola", "cable car", "drag", "draglift", "t-bar", "button",
        "telescaun", "telescaunul", "telegondola", "telegondolă", "teleschi", "teleschiul", "telecabina", "telecabină",
    )
    private val filler = setOf("the", "a", "to", "number", "nr", "no", "please", "top", "bottom", "of", "la", "de", "numărul", "numarul", "sus", "jos")
    private val numbers = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
        "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14,
        "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19,
    )
    private val tens = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)

    fun parse(text: String, map: ResortMap?): VoiceCommand = parse(text, map, Speech.EN)

    fun parse(text: String, map: ResortMap?, speech: Speech): VoiceCommand {
        val t = text.lowercase().trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
        fun has(vararg phrases: String) = phrases.any { t.contains(it) }
        val s = speech

        when {
            has("start recording", "start tracking", "record my day", "pornește înregistrarea", "porneste inregistrarea", "începe înregistrarea") ->
                return VoiceCommand(VoiceIntent.START_RECORDING, s.t("Recording your ski day.", "Înregistrez ziua de schi."))
            has("stop recording", "finish my day", "finish recording", "end my day", "oprește înregistrarea", "opreste inregistrarea") ->
                return VoiceCommand(VoiceIntent.STOP_RECORDING, s.t("Ski day saved.", "Ziua de schi a fost salvată."))
            has("stop navigation", "stop navigating", "cancel route", "cancel navigation", "end route", "stop route",
                "oprește navigarea", "opreste navigarea", "anulează traseul", "anuleaza traseul") || t == "stop" || t == "cancel" ->
                return VoiceCommand(VoiceIntent.STOP_NAVIGATION, s.t("Navigation stopped.", "Navigarea s-a oprit."))
            has("unmute", "voice on", "speak again", "sound on", "pornește vocea") ->
                return VoiceCommand(VoiceIntent.UNMUTE, s.t("Voice guidance on.", "Ghidarea vocală e pornită."))
            has("mute", "be quiet", "silence", "quiet", "voice off", "taci", "liniște", "liniste") ->
                return VoiceCommand(VoiceIntent.MUTE, s.t("Voice guidance muted.", "Ghidarea vocală e oprită."))
            has("repeat", "say again", "what's next", "whats next", "what is next", "next instruction", "repetă", "repeta", "ce urmează", "ce urmeaza") ->
                return VoiceCommand(VoiceIntent.REPEAT, "")
            has("how long", "how far", "eta", "when do i arrive", "when will i get", "cât mai", "cat mai", "cât durează", "cat dureaza") ->
                return VoiceCommand(VoiceIntent.ETA, "")
            has("where is everyone", "where's everyone", "wheres everyone", "where are the others", "where are my friends",
                "where is the group", "where's the group", "is everyone coming", "is everyone ok", "is everyone okay",
                "wait for the group", "waiting for the group", "wait for everyone", "regroup",
                "unde sunt ceilalți", "unde sunt ceilalti", "unde e grupul", "unde sunt prietenii", "așteptăm grupul",
                "asteptam grupul", "vin toți", "vin toti") ->
                return VoiceCommand(VoiceIntent.GROUP_STATUS, "")
            has("where am i") || t == "unde sunt" || t.startsWith("unde sunt eu") ->
                return VoiceCommand(VoiceIntent.WHERE_AM_I, "")
        }
        teach(t, map, s)?.let { return it }

        // A nickname on its own ("N1", "the chair with the yellow bubble") is a destination too.
        if (map != null) {
            val alias = s.aliases?.match(normaliseNumbers(t), map.id)
            if (alias != null && AliasBook.normalise(normaliseNumbers(t)) == AliasBook.normalise(alias.phrase)) return resolve(t, map, s)
        }

        val trigger = navigate.firstOrNull { t.startsWith(it) || t.contains(" $it ") }
        val target = when {
            trigger != null -> t.substringAfter(trigger).trim()
            // "slope 32" / "Fortini chair" on its own is a destination too.
            t.split(' ').any { it in pisteWords || it in liftWords } -> t
            else -> null
        } ?: return VoiceCommand(VoiceIntent.UNKNOWN,
            s.t("Sorry, I didn't catch that. Try \"let's go to slope 32\".", "Nu am înțeles. Încercați „du-mă la pârtia 32”."))

        if (map == null) return VoiceCommand(VoiceIntent.NAVIGATE, s.t("Choose a ski area first.", "Alegeți mai întâi un domeniu schiabil."), query = target)
        return resolve(target, map, s)
    }

    fun resolve(target: String, map: ResortMap): VoiceCommand = resolve(target, map, Speech.EN)

    /** Finds the slope, lift or meeting point the skier means, nicknames first. */
    fun resolve(target: String, map: ResortMap, speech: Speech): VoiceCommand {
        val s = speech
        val toTop = Regex("\\b(top|sus|vârful|varful)\\b").containsMatchIn(target)
        val alias = s.aliases?.match(normaliseNumbers(target), map.id)
        val aliased = alias?.let { map.ways[it.wayId] }
        if (alias != null && aliased != null) {
            val dest = if (toTop) aliased.geometry.last() else aliased.geometry.first()
            val name = if (toTop) s.t("the top of ${alias.phrase}", "${alias.phrase}, sus") else alias.phrase
            val spoken = s.name(aliased)
            return VoiceCommand(VoiceIntent.NAVIGATE,
                if (toTop) s.t("Navigating to the top of $spoken.", "Navighez spre capătul de sus: $spoken.") else s.t("Navigating to $spoken.", "Navighez spre $spoken."),
                target, aliased, dest, name, alias = alias)
        }

        val words = normaliseNumbers(target).split(' ', ',').filter { it.isNotBlank() }
        val wantPiste = words.any { it in pisteWords }
        val wantLift = words.any { it in liftWords } || liftWords.any { it.contains(' ') && target.contains(it) }
        val terms = words.filter { it !in pisteWords && it !in liftWords && it !in filler && it != "car" }
        if (terms.isEmpty()) return VoiceCommand(VoiceIntent.NAVIGATE, s.t("Which slope or lift?", "Care pârtie sau instalație?"), query = target)

        val candidates = map.catalog.filter {
            when {
                wantPiste && !wantLift -> it.type == WayType.PISTE
                wantLift && !wantPiste -> it.type == WayType.LIFT
                else -> true
            }
        }
        val number = terms.firstOrNull { it.all(Char::isDigit) }
        val way: MapWay? = number?.let { n -> candidates.filter { it.ref.equals(n, ignoreCase = true) }.sortedBy { if (it.type == WayType.PISTE) 0 else 1 }.firstOrNull() }
            ?: candidates.firstOrNull { w -> w.name?.lowercase()?.let { name -> terms.joinToString(" ") == name.lowercase() } == true }
            ?: map.search(terms.joinToString(" ")).firstOrNull { it in candidates }
            ?: candidates.firstOrNull { w -> terms.all { term -> (w.name.orEmpty() + " " + w.ref.orEmpty()).lowercase().contains(term) } }

        if (way != null) {
            val dest = if (toTop) way.geometry.last() else way.geometry.first()
            val short = s.shortName(way)
            val name = if (toTop) s.t("the top of $short", "$short, sus") else short
            val spoken = s.name(way)
            return VoiceCommand(VoiceIntent.NAVIGATE,
                if (toTop) s.t("Navigating to the top of $spoken.", "Navighez spre capătul de sus: $spoken.") else s.t("Navigating to $spoken.", "Navighez spre $spoken."),
                target, way, dest, name)
        }
        val poi = map.pointsOfInterest.firstOrNull { p -> p.name?.lowercase()?.let { n -> terms.all { n.contains(it) } } == true }
        if (poi != null) {
            return VoiceCommand(VoiceIntent.NAVIGATE, s.t("Navigating to ${poi.displayName}.", "Navighez spre ${poi.displayName}."), target, null, poi.coordinate, poi.displayName)
        }
        val what = when {
            wantLift && !wantPiste -> s.t("lift", "instalația")
            wantPiste -> s.t("slope", "pârtia")
            else -> s.t("anything called", "nimic cu numele")
        }
        return VoiceCommand(VoiceIntent.NAVIGATE, s.t("I couldn't find $what ${terms.joinToString(" ")}.", "Nu am găsit $what ${terms.joinToString(" ")}."), target)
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
        if (way == null) return s.t(
            "I'm not sure which lift or slope you mean. Try \"$phrase is the Fortini chair\".",
            "Nu știu la ce instalație sau pârtie vă referiți. Încercați „$phrase este telescaunul Fortini”.",
        )
        val official = s.officialName(way)
        return s.t("Got it: $phrase is $official.", "Am reținut: $phrase este $official.") +
            if (scope == AliasScope.GROUP) s.t(" I'll share it with your group.", " Îl împart cu grupul.") else ""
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
