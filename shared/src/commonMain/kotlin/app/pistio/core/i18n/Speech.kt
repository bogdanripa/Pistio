package app.pistio.core.i18n

import app.pistio.core.map.LiftType
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.map.capitalizeFirst
import app.pistio.core.social.AliasBook
import kotlin.math.max
import kotlin.math.roundToInt

/** Languages Pistio speaks. Follows the phone's language unless the skier picks one. */
enum class Lang(val tag: String) {
    EN("en"), RO("ro");

    companion object {
        /** "ro", "ro-RO", "ro_RO" → RO; anything else → EN. */
        fun fromTag(tag: String?): Lang = if (tag?.lowercase()?.startsWith("ro") == true) RO else EN
    }
}

/**
 * How Pistio talks to one skier: their language, and the names they and their group use for lifts
 * and slopes ("N1", "the chair with the yellow bubble"). Passed to guidance, regroup and voice
 * replies so every sentence uses the same words.
 */
class Speech(val lang: Lang, val aliases: AliasBook?) {
    val isRomanian: Boolean get() = lang == Lang.RO

    /** Picks the sentence for this language. */
    fun t(en: String, ro: String): String = if (lang == Lang.RO) ro else en

    /** The nickname this skier (or their group) uses for a lift or slope, if any. */
    fun nickname(way: MapWay): String? = aliases?.preferred(way.id)?.phrase

    /** Spoken name with the nickname in front: "N1, the Fortini chairlift" / "N1, telescaunul Fortini". */
    fun name(way: MapWay): String {
        val official = officialName(way)
        val nick = nickname(way) ?: return official
        return if (nick.equals(official, ignoreCase = true)) official else "$nick, $official"
    }

    /** "the Fortini chairlift", "red 53, Lupului" / "telescaunul Fortini", "pârtia roșie 53, Lupului". */
    fun officialName(way: MapWay): String = if (lang == Lang.RO) roName(way) else enName(way)

    /** Compact label for a screen or watch: "Red 53 Lupului" / "Roșie 53 Lupului". */
    fun shortName(way: MapWay): String {
        if (lang == Lang.EN) return way.displayName
        val label = listOfNotNull(way.ref, way.name).joinToString(" ")
        return when (way.type) {
            WayType.PISTE -> {
                val colour = way.signedDifficulty?.let { roColour(it) }
                when {
                    label.isEmpty() -> "Pârtie ${colour ?: "nemarcată"}"
                    colour == null -> "Pârtia $label"
                    else -> "${colour.capitalizeFirst()} $label"
                }
            }
            WayType.LIFT -> {
                val noun = roLiftKind(way.liftType).capitalizeFirst()
                if (label.isEmpty()) noun else "$noun $label"
            }
            WayType.CONNECTOR -> way.name ?: "Potecă"
        }
    }

    /** What it is, in lower case: "red slope", "chairlift" / "pârtie roșie", "telescaun". */
    fun kindLabel(way: MapWay): String {
        if (lang == Lang.EN) return way.kindLabel
        return when (way.type) {
            WayType.PISTE -> way.signedDifficulty?.let { "pârtie ${roColour(it)}" } ?: "pârtie (dificultate necunoscută)"
            WayType.LIFT -> roLiftKind(way.liftType)
            WayType.CONNECTOR -> "potecă"
        }
    }

    /**
     * A place's name for a label. Without a name, what it is ("mountain restaurant" / "restaurant"). [map] puts
     * the lift stations Pistio names itself ("Chairlift 5 Vigo (bottom)") in the skier's language.
     */
    fun poiName(poi: PointOfInterest, map: ResortMap?): String {
        if (lang == Lang.EN) return poi.displayName
        val lift = if (poi.id.startsWith(PointOfInterest.LIFT_BOTTOM)) map?.ways?.get(poi.id.removePrefix(PointOfInterest.LIFT_BOTTOM)) else null
        if (lift != null) return "${shortName(lift)} (jos)"
        return poi.name ?: when (poi.kind) {
            PointOfInterest.Kind.RESTAURANT -> "restaurant"
            PointOfInterest.Kind.BAR -> "bar"
            PointOfInterest.Kind.TOILETS -> "toalete"
            PointOfInterest.Kind.LIFT_STATION -> "stație"
            PointOfInterest.Kind.MEETING_POINT -> "punct de întâlnire"
            PointOfInterest.Kind.JUNCTION -> "intersecție"
            PointOfInterest.Kind.OTHER -> "loc"
        }
    }

    /** "1 minute", "20 minutes" / "1 minut", "20 de minute". */
    fun minutes(seconds: Double?): String {
        val m = max(1, ((seconds ?: 0.0) / 60).roundToInt())
        return if (lang == Lang.RO) roCount(m, "minut", "minute") else if (m == 1) "1 minute" else "$m minutes"
    }

    /** "Ana, Mihai and Ioana" / "Ana, Mihai și Ioana". */
    fun names(list: List<String>): String = when (list.size) {
        0 -> ""
        1 -> list[0]
        else -> list.dropLast(1).joinToString(", ") + t(" and ", " și ") + list.last()
    }

    /** "150 metres", "1.5 kilometres" / "150 de metri", "1,5 kilometri". */
    fun distance(m: Double): String = when {
        m >= 950 -> {
            val km = ((m / 100).roundToInt() / 10.0).toString().removeSuffix(".0")
            if (lang == Lang.RO) "${km.replace('.', ',')} ${if (km == "1") "kilometru" else "kilometri"}" else "$km kilometres"
        }
        else -> {
            val r = if (m >= 100) (m / 50).roundToInt() * 50 else max(10, (m / 10).roundToInt() * 10)
            if (lang == Lang.RO) roCount(r, "metru", "metri") else "$r metres"
        }
    }

    private fun enName(way: MapWay): String = when (way.type) {
        WayType.LIFT -> {
            val kind = way.liftType?.displayName ?: "lift"
            when {
                way.name != null -> "the ${way.name} $kind"
                way.ref != null -> "$kind ${way.ref}"
                else -> "the $kind"
            }
        }
        WayType.PISTE -> {
            val colour = way.signedDifficulty?.colorName
            when {
                way.ref != null -> listOfNotNull("${colour ?: "slope"} ${way.ref}", way.name).joinToString(", ")
                way.name != null -> "the ${colour?.let { "$it " } ?: ""}${way.name} slope"
                else -> "the ${colour ?: "unmarked"} slope"
            }
        }
        WayType.CONNECTOR -> way.name ?: "the path"
    }

    private fun roName(way: MapWay): String = when (way.type) {
        WayType.LIFT -> {
            val noun = roLiftNoun(way.liftType)
            val label = listOfNotNull(way.ref, way.name).joinToString(" ")
            if (label.isEmpty()) noun else "$noun $label"
        }
        WayType.PISTE -> {
            val colour = way.signedDifficulty?.let { roColour(it) }
            val head = if (colour != null) "pârtia $colour" else "pârtia"
            when {
                way.ref != null -> listOfNotNull("$head ${way.ref}", way.name).joinToString(", ")
                way.name != null -> "$head ${way.name}"
                colour == null -> "pârtia nemarcată"
                else -> head
            }
        }
        WayType.CONNECTOR -> way.name ?: "poteca"
    }

    companion object {
        val EN = Speech(Lang.EN, null)
        val RO = Speech(Lang.RO, null)

        fun of(lang: Lang): Speech = if (lang == Lang.RO) RO else EN

        /** Feminine colour, agreeing with "pârtia". */
        fun roColour(d: PisteDifficulty): String = when (d) {
            PisteDifficulty.NOVICE -> "verde"
            PisteDifficulty.EASY -> "albastră"
            PisteDifficulty.INTERMEDIATE -> "roșie"
            PisteDifficulty.ADVANCED -> "neagră"
            PisteDifficulty.EXPERT -> "dublu neagră"
            PisteDifficulty.FREERIDE -> "de freeride"
        }

        /** Lift noun with the definite article, as said on a Romanian mountain. */
        fun roLiftNoun(t: LiftType?): String = when (t) {
            LiftType.CHAIR_LIFT -> "telescaunul"
            LiftType.GONDOLA -> "telegondola"
            LiftType.CABLE_CAR -> "telecabina"
            LiftType.MIXED_LIFT -> "telemixul"
            LiftType.DRAG_LIFT, LiftType.T_BAR, LiftType.J_BAR, LiftType.PLATTER, LiftType.ROPE_TOW -> "teleschiul"
            LiftType.MAGIC_CARPET -> "banda rulantă"
            LiftType.FUNICULAR -> "funicularul"
            null -> "instalația"
        }

        /** Lift noun without the article, for labels: "Telescaun Fortini". */
        fun roLiftKind(t: LiftType?): String = when (t) {
            LiftType.CHAIR_LIFT -> "telescaun"
            LiftType.GONDOLA -> "telegondolă"
            LiftType.CABLE_CAR -> "telecabină"
            LiftType.MIXED_LIFT -> "telemix"
            LiftType.DRAG_LIFT, LiftType.T_BAR, LiftType.J_BAR, LiftType.PLATTER, LiftType.ROPE_TOW -> "teleschi"
            LiftType.MAGIC_CARPET -> "bandă rulantă"
            LiftType.FUNICULAR -> "funicular"
            null -> "instalație"
        }

        /** Romanian counts take "de" from 20 on: "5 minute", "20 de minute", "101 minute". */
        fun roCount(n: Int, one: String, many: String): String = when {
            n == 1 -> "1 $one"
            n < 20 || n % 100 in 1..19 -> "$n $many"
            else -> "$n de $many"
        }
    }
}
