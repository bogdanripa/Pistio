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
enum class Lang(
    val tag: String,
    /** The language's own name, for the list in Settings. */
    val label: String,
    /** With a country, for the phone's voices and speech recognition. */
    val locale: String,
) {
    EN("en", "English", "en-US"),
    DE("de", "Deutsch", "de-DE"),
    FR("fr", "Français", "fr-FR"),
    IT("it", "Italiano", "it-IT"),
    PL("pl", "Polski", "pl-PL"),
    RO("ro", "Română", "ro-RO");

    /** Every text, in this language (`shared/strings/<language>.json`). */
    val texts: Texts get() = when (this) {
        EN -> TextsEn
        DE -> TextsDe
        FR -> TextsFr
        IT -> TextsIt
        PL -> TextsPl
        RO -> TextsRo
    }

    companion object {
        /** "ro", "ro-RO", "ro_RO" → RO; a language we don't have → EN. */
        fun fromTag(tag: String?): Lang = tag?.lowercase()?.split('-', '_')?.first().let { t -> entries.firstOrNull { it.tag == t } ?: EN }
    }
}

/**
 * How Pistio talks to one skier: their language, and the names they and their group use for lifts
 * and slopes ("N1", "the chair with the yellow bubble"). Passed to guidance, regroup and voice
 * replies so every sentence uses the same words.
 */
class Speech(val lang: Lang, val aliases: AliasBook?) {
    /** Every text, in this language (`shared/strings/<language>.json`). */
    val texts: Texts get() = lang.texts

    /** The nickname this skier (or their group) uses for a lift or slope, if any. */
    fun nickname(way: MapWay): String? = aliases?.preferred(way.id)?.phrase

    /** Spoken name with the nickname in front: "N1, the Fortini chairlift" / "N1, telescaunul Fortini". */
    fun name(way: MapWay): String {
        val official = officialName(way)
        val nick = nickname(way) ?: return official
        return if (nick.equals(official, ignoreCase = true)) official else "$nick, $official"
    }

    /** "the Fortini chairlift", "red 53, Lupului" / "telescaunul Fortini", "pârtia roșie 53, Lupului". */
    fun officialName(way: MapWay): String = when (way.type) {
        WayType.LIFT -> {
            val lift = liftNoun(way.liftType)
            val ref = way.refBesideName; val name = way.name
            when {
                ref != null && name != null -> texts.liftWithRefAndName(name = name, lift = lift, ref = ref)
                name != null -> texts.liftWithName(name = name, lift = lift)
                ref != null -> texts.liftWithRef(lift = lift, ref = ref)
                else -> texts.liftUnnamed(lift)
            }
        }
        WayType.PISTE -> {
            val colour = way.signedDifficulty?.let { colour(it) }
            val ref = way.refBesideName; val name = way.name
            when {
                ref != null -> listOfNotNull(if (colour != null) texts.slopeWithColourAndRef(colour = colour, ref = ref) else texts.slopeWithRef(ref), name).joinToString(", ")
                name != null -> if (colour != null) texts.slopeWithColourAndName(colour = colour, name = name) else texts.slopeWithName(name)
                else -> if (colour != null) texts.slopeWithColour(colour) else texts.slopeUnmarked
            }
        }
        WayType.CONNECTOR -> way.name ?: texts.pathSpoken
    }

    /** "red" / "roșie", agreeing with the word for slope. */
    fun colour(d: PisteDifficulty): String = when (d) {
        PisteDifficulty.NOVICE -> texts.colourGreen
        PisteDifficulty.EASY -> texts.colourBlue
        PisteDifficulty.INTERMEDIATE -> texts.colourRed
        PisteDifficulty.ADVANCED -> texts.colourBlack
        PisteDifficulty.EXPERT -> texts.colourDoubleBlack
        PisteDifficulty.FREERIDE -> texts.colourFreeride
    }

    /** The lift as said in a sentence: "chairlift" / "telescaunul" (Romanian adds the article). */
    fun liftNoun(t: LiftType?): String = when (t) {
        LiftType.CHAIR_LIFT -> texts.liftNounChairlift
        LiftType.GONDOLA -> texts.liftNounGondola
        LiftType.CABLE_CAR -> texts.liftNounCableCar
        LiftType.MIXED_LIFT -> texts.liftNounMixed
        LiftType.DRAG_LIFT, LiftType.T_BAR, LiftType.J_BAR, LiftType.PLATTER -> texts.liftNounDrag
        LiftType.ROPE_TOW -> texts.liftNounRopeTow
        LiftType.MAGIC_CARPET -> texts.liftNounMagicCarpet
        LiftType.FUNICULAR -> texts.liftNounFunicular
        null -> texts.liftNounOther
    }

    /** The lift as a label: "chairlift" / "telescaun". */
    fun liftKind(t: LiftType?): String = when (t) {
        LiftType.CHAIR_LIFT -> texts.liftKindChairlift
        LiftType.GONDOLA -> texts.liftKindGondola
        LiftType.CABLE_CAR -> texts.liftKindCableCar
        LiftType.MIXED_LIFT -> texts.liftKindMixed
        LiftType.DRAG_LIFT, LiftType.T_BAR, LiftType.J_BAR, LiftType.PLATTER -> texts.liftKindDrag
        LiftType.ROPE_TOW -> texts.liftKindRopeTow
        LiftType.MAGIC_CARPET -> texts.liftKindMagicCarpet
        LiftType.FUNICULAR -> texts.liftKindFunicular
        null -> texts.liftKindOther
    }

    /** Compact label for a screen or watch: "Red 53 Lupului" / "Roșie 53 Lupului". */
    fun shortName(way: MapWay): String {
        val label = listOfNotNull(way.refBesideName, way.name).joinToString(" ")
        return when (way.type) {
            WayType.PISTE -> {
                val colour = way.signedDifficulty?.let { colour(it) }
                when {
                    label.isEmpty() -> if (colour != null) texts.slopeKind(colour).capitalizeFirst() else texts.slopeShortUnmarked
                    colour == null -> texts.slopeShort(label)
                    else -> "${colour.capitalizeFirst()} $label"
                }
            }
            WayType.LIFT -> listOf(liftKind(way.liftType).capitalizeFirst(), label).filter { it.isNotEmpty() }.joinToString(" ")
            WayType.CONNECTOR -> way.name ?: texts.pathShort
        }
    }

    /** What it is, in lower case: "red slope", "chairlift" / "pârtie roșie", "telescaun". */
    fun kindLabel(way: MapWay): String = when (way.type) {
        WayType.PISTE -> way.signedDifficulty?.let { texts.slopeKind(colour(it)) } ?: texts.slopeKindUnknown
        WayType.LIFT -> liftKind(way.liftType)
        WayType.CONNECTOR -> texts.pathKind
    }

    /**
     * A place's name for a label. Without a name, what it is ("mountain restaurant" / "restaurant"). [map] puts
     * the lift stations Pistio names itself ("Chairlift 5 Vigo (bottom)") in the skier's language.
     */
    fun poiName(poi: PointOfInterest, map: ResortMap?): String {
        val lift = if (poi.id.startsWith(PointOfInterest.LIFT_BOTTOM)) map?.ways?.get(poi.id.removePrefix(PointOfInterest.LIFT_BOTTOM)) else null
        if (lift != null) return texts.liftBottom(shortName(lift))
        return poi.name ?: when (poi.kind) {
            PointOfInterest.Kind.RESTAURANT -> texts.poiRestaurant
            PointOfInterest.Kind.BAR -> texts.poiBar
            PointOfInterest.Kind.TOILETS -> texts.poiToilets
            PointOfInterest.Kind.LIFT_STATION -> texts.poiLiftStation
            PointOfInterest.Kind.MEETING_POINT -> texts.poiMeetingPoint
            PointOfInterest.Kind.JUNCTION -> texts.poiJunction
            PointOfInterest.Kind.RENTAL -> texts.poiRental
            PointOfInterest.Kind.OTHER -> texts.poiOther
        }
    }

    /** "1 minute", "20 minutes" / "1 minut", "20 de minute". */
    fun minutes(seconds: Double?): String {
        return texts.minutes(max(1, ((seconds ?: 0.0) / 60).roundToInt()))
    }

    /** "Ana, Mihai and Ioana" / "Ana, Mihai și Ioana". */
    fun names(list: List<String>): String = when (list.size) {
        0 -> ""
        1 -> list[0]
        else -> list.dropLast(1).joinToString(", ") + texts.listAnd + list.last()
    }

    /** On screen, from 1,000 m: "2.5 km" / "2,5 km". */
    fun km(m: Double): String = "${((m / 100).roundToInt() / 10.0).toString().replace(".", texts.decimalSeparator)} km"

    /** "150 metres", "1.5 kilometres" / "150 de metri", "1,5 kilometri". */
    fun distance(m: Double): String = when {
        m >= 950 -> {
            val km = ((m / 100).roundToInt() / 10.0).toString().removeSuffix(".0")
            if (km == "1") texts.oneKilometre else texts.kilometres(km.replace(".", texts.decimalSeparator))
        }
        else -> {
            val r = if (m >= 100) (m / 50).roundToInt() * 50 else max(10, (m / 10).roundToInt() * 10)
            texts.metres(r)
        }
    }

    companion object {
        val EN = Speech(Lang.EN, null)
        val RO = Speech(Lang.RO, null)
        private val plain = Lang.entries.associateWith { Speech(it, null) }

        fun of(lang: Lang): Speech = plain.getValue(lang)
    }
}
