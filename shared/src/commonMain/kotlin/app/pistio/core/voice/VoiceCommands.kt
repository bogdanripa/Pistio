package app.pistio.core.voice

import app.pistio.core.Coordinate
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType

enum class VoiceIntent {
    NAVIGATE, STOP_NAVIGATION, START_RECORDING, STOP_RECORDING, REPEAT, ETA, WHERE_AM_I, MUTE, UNMUTE,
    /** "Where is everyone?": start (or report) waiting for the group at the current position. */
    GROUP_STATUS,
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
        "vreau sa ajung la", "vreau la", "spre",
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

    fun parse(text: String, map: ResortMap?): VoiceCommand {
        val t = text.lowercase().trim().trimEnd('.', '!', '?').replace(Regex("\\s+"), " ")
        fun has(vararg phrases: String) = phrases.any { t.contains(it) }

        when {
            has("start recording", "start tracking", "record my day", "pornește înregistrarea", "porneste inregistrarea", "începe înregistrarea") ->
                return VoiceCommand(VoiceIntent.START_RECORDING, "Recording your ski day.")
            has("stop recording", "finish my day", "finish recording", "end my day", "oprește înregistrarea", "opreste inregistrarea") ->
                return VoiceCommand(VoiceIntent.STOP_RECORDING, "Ski day saved.")
            has("stop navigation", "stop navigating", "cancel route", "cancel navigation", "end route", "stop route",
                "oprește navigarea", "opreste navigarea", "anulează traseul", "anuleaza traseul") || t == "stop" || t == "cancel" ->
                return VoiceCommand(VoiceIntent.STOP_NAVIGATION, "Navigation stopped.")
            has("unmute", "voice on", "speak again", "sound on", "pornește vocea") ->
                return VoiceCommand(VoiceIntent.UNMUTE, "Voice guidance on.")
            has("mute", "be quiet", "silence", "quiet", "voice off", "taci", "liniște", "liniste") ->
                return VoiceCommand(VoiceIntent.MUTE, "Voice guidance muted.")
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

        val trigger = navigate.firstOrNull { t.startsWith(it) || t.contains(" $it ") }
        val target = when {
            trigger != null -> t.substringAfter(trigger).trim()
            // "slope 32" / "Fortini chair" on its own is a destination too.
            t.split(' ').any { it in pisteWords || it in liftWords } -> t
            else -> null
        } ?: return VoiceCommand(VoiceIntent.UNKNOWN, "Sorry, I didn't catch that. Try \"let's go to slope 32\".")

        if (map == null) return VoiceCommand(VoiceIntent.NAVIGATE, "Choose a ski area first.", query = target)
        return resolve(target, map)
    }

    /** Finds the slope, lift or meeting point the skier means. */
    fun resolve(target: String, map: ResortMap): VoiceCommand {
        val toTop = Regex("\\b(top|sus|vârful|varful)\\b").containsMatchIn(target)
        val words = normaliseNumbers(target).split(' ', ',').filter { it.isNotBlank() }
        val wantPiste = words.any { it in pisteWords }
        val wantLift = words.any { it in liftWords } || liftWords.any { it.contains(' ') && target.contains(it) }
        val terms = words.filter { it !in pisteWords && it !in liftWords && it !in filler && it != "car" }
        if (terms.isEmpty()) return VoiceCommand(VoiceIntent.NAVIGATE, "Which slope or lift?", query = target)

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
            val name = if (toTop) "the top of ${way.displayName}" else way.displayName
            return VoiceCommand(VoiceIntent.NAVIGATE, "Navigating to $name.", target, way, dest, name)
        }
        val poi = map.pointsOfInterest.firstOrNull { p -> p.name?.lowercase()?.let { n -> terms.all { n.contains(it) } } == true }
        if (poi != null) {
            return VoiceCommand(VoiceIntent.NAVIGATE, "Navigating to ${poi.displayName}.", target, null, poi.coordinate, poi.displayName)
        }
        val what = when {
            wantLift && !wantPiste -> "lift"
            wantPiste -> "slope"
            else -> "anything called"
        }
        return VoiceCommand(VoiceIntent.NAVIGATE, "I couldn't find $what ${terms.joinToString(" ")}.", target)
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
