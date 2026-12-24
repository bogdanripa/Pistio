package app.pistio.core.voice

import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortMap

/** Questions about queues, opening hours and the way down, in English and Romanian. The answers are in [VoiceAnswers]. */
internal object LiftQuestions {
    private val shortest = Regex(
        "\\b(?:shortest|smallest|shorter|smaller) (?:queue|line|wait)|\\bleast busy\\b|\\bquietest\\b|\\b(?:no|without a|without any) (?:queue|line)s?\\b|" +
            "coad[ăa] (?:mai |cea mai )?(?:mic[ăa]|scurt[ăa])|cea mai (?:mic[ăa]|scurt[ăa]) coad[ăa]|(?:f[ăa]r[ăa]|nu (?:e|este)) coad[ăa]")
    private val queueAt = listOf(
        Regex("^(?:how busy is|how long is the (?:queue|line|wait)(?: at| for)?|how long do (?:you|i|we) wait (?:at|for)|is there a (?:queue|line)(?: at| for)?|what's the (?:queue|line|wait)(?: like)?(?: at| for)?)(?:\\s+(.+))?$"),
        Regex("^(?:c[âa]t (?:e|este) coada|ce coad[ăa] (?:e|este)|(?:e|este) coad[ăa]|c[âa]t (?:se )?(?:st[ăa]|a[șs]tept|a[șs]teapt[ăa])(?: la coad[ăa])?)(?: la)?(?:\\s+(.+))?$"),
    )
    private const val OPEN_EN = "(?:open|closed|shut|running)"
    private const val OPEN_RO = "(?:deschis|deschisă|deschisa|închis|închisă|inchis|inchisa)"
    private val open = listOf(
        Regex("^(?:is|are) (.+?) (?:still )?$OPEN_EN(?: today| now| right now)?$"),
        Regex("^(?:what time|when) (?:does|do|is|are) (.+?) (?:close|closing|open|opening|stop|shut)(?: today)?$"),
        Regex("^(?:until when|how late) (?:is|are|does|do) (.+?) (?:open|run|running)(?: today)?$"),
        Regex("^(?:mai )?(?:e|este) $OPEN_RO (.+)$"),
        Regex("^(.+?) (?:mai )?(?:e|este) $OPEN_RO$"),
        Regex("^(?:c[âa]t mai|p[âa]n[ăa] c[âa]nd|p[âa]n[ăa] la c[âa]t) (?:e|este|merge|sunt|merg)(?: $OPEN_RO| deschise)? (.+)$"),
        Regex("^(?:c[âa]nd|la ce or[ăa]|la c[âa]t) se (?:[îi]nchide|deschide|[îi]nchid|deschid) (.+)$"),
        Regex("^(?:mai )?merge (.+)$"),
    )
    private val general = setOf("the", "last", "first", "lift", "lifts", "chair", "chairs", "they", "resort", "ski", "area", "slopes", "ultimul", "ultima", "prima", "primul",
        "instalație", "instalația", "instalatie", "instalatia", "instalațiile", "instalatiile", "telescaun", "telescaunul", "telescaunele", "gondola", "telegondola", "stațiunea", "statiunea", "pârtiile", "partiile", "azi", "today")
    private val easy = "(?:easy|easier|easiest|gentle|gentler|gentlest|least steep|u[șs]or|u[șs]oar[ăa]|lejer|lejer[ăa]|bl[âa]nd[ăa]?)"
    private val down = "(?:down|to the (?:bottom|base|valley|village)|jos|[îi]n vale|cobor\\p{L}*)"
    private val easyDown = Regex("(?<!\\p{L})$easy(?!\\p{L}).*(?<!\\p{L})$down(?!\\p{L})|(?<!\\p{L})$down(?!\\p{L}).*(?<!\\p{L})$easy(?!\\p{L})")
    private val justDown = Regex("^(?:please )?(?:(?:take|get|bring|guide) me (?:back )?down|how do i get (?:back )?down|(?:the )?way down|du-?\\s?m[ăa] jos|cum (?:ajung|m[ăa] duc) jos|cum cobor)(?: from here| de aici)?$")

    fun parse(t: String, map: ResortMap?, s: Speech): VoiceCommand? {
        if (shortest.containsMatchIn(t)) return VoiceCommand(VoiceIntent.SHORTEST_QUEUE, "", query = t)
        queueAt.firstNotNullOfOrNull { it.find(t) }?.let { m -> about(m.groupValues[1], VoiceIntent.LIFT_QUEUE, t, map, s)?.let { return it } }
        open.firstNotNullOfOrNull { r -> r.find(t)?.let { about(it.groupValues[1], VoiceIntent.IS_OPEN, t, map, s) } }?.let { return it }
        // A slope's number is a place to go: "take me down 32, it's easy".
        if (t.none(Char::isDigit) && (justDown.matches(t) || easyDown.containsMatchIn(t))) return VoiceCommand(VoiceIntent.EASY_WAY_DOWN, "", query = t)
        return null
    }

    private fun about(said: String, intent: VoiceIntent, t: String, map: ResortMap?, s: Speech): VoiceCommand? {
        val name = said.trim()
        if (name.isEmpty() || VoiceCommands.isThis(name) || name.split(' ').all { it in general }) return VoiceCommand(intent, "", query = t)
        return VoiceCommands.wayNamed(name, map, s)?.let { VoiceCommand(intent, "", query = t, way = it) }
    }
}
