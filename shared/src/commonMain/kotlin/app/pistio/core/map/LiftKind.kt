package app.pistio.core.map

/**
 * The look of a lift, for its icon: what a skier sees, not how OSM files it. A gondola and a "mixed" lift
 * are both small cabins on one cable, a cable car is one big cabin on two cables, and every surface lift
 * (T-bar, platter, rope tow, magic carpet) is "the drag".
 */
enum class LiftKind {
    /** Small enclosed cabins on one cable (`gondola`, `mixed_lift`). */
    GONDOLA,
    /** Open chairs (`chair_lift`). */
    CHAIR,
    /** One big cabin shuttling on two cables (`cable_car`). */
    CABLE_CAR,
    /** Pulled along the snow (`drag_lift`, `t-bar`, `j-bar`, `platter`, `rope_tow`, `magic_carpet`). */
    DRAG,
    /** Anything else (a funicular, a lift whose type isn't mapped). */
    GENERIC;

    /** The icon's outline, see [LiftIcons]. */
    val iconPath: String get() = LiftIcons.path(this)

    /**
     * The kind's name on the wire and in asset names: "gondola", "chair", "cable_car", "drag", "generic". Sent to the
     * Live Activity and the watches, which pick the icon `lift.<key>` (iOS asset) or `ic_lift_<key>` (Android drawable).
     */
    val key: String get() = name.lowercase()

    companion object {
        /** The kind for a [key]; anything unknown (an older or newer sender) is the generic lift. */
        fun fromKey(key: String?): LiftKind = entries.firstOrNull { it.key == key } ?: GENERIC

        fun of(type: LiftType?): LiftKind = when (type) {
            LiftType.GONDOLA, LiftType.MIXED_LIFT -> GONDOLA
            LiftType.CHAIR_LIFT -> CHAIR
            LiftType.CABLE_CAR -> CABLE_CAR
            LiftType.DRAG_LIFT, LiftType.T_BAR, LiftType.J_BAR, LiftType.PLATTER,
            LiftType.ROPE_TOW, LiftType.MAGIC_CARPET -> DRAG
            LiftType.FUNICULAR, null -> GENERIC
        }

        /** The kind of an OSM `aerialway=*` value; null for what isn't a ride (station, pylon, goods). */
        fun ofOsm(aerialway: String?): LiftKind? = LiftType.fromOsm(aerialway)?.let { of(it) }
    }
}

val LiftType?.kind: LiftKind get() = LiftKind.of(this)

/** The way's lift kind; null for slopes and connectors. */
val MapWay.liftKind: LiftKind? get() = if (type == WayType.LIFT) LiftKind.of(liftType) else null

/**
 * The lift icons, drawn once for both apps: SVG path data in a 24×24 box, absolute M/L/H/V/Z only so the
 * iOS side can read it with a few lines of Swift. Fill with the nonzero rule: outlines run clockwise
 * (on screen, y down), window holes counter-clockwise, so overlapping parts merge and windows stay open.
 * Bold silhouettes that still read at 14 pt: one cable for gondola, chair and drag, two for the cable car.
 */
object LiftIcons {
    /** One sloping cable, ~1.7 units thick, rising to the right. */
    private const val CABLE = "M1 6.2 L23 2.2 L23 3.9 L1 7.9 Z"

    private const val GONDOLA =
        "$CABLE " +
            "M11.2 4.5 H12.8 V10.5 H11.2 Z " + // hanger
            "M8 10 H16 L17.5 11.5 V19.5 L16 21 H8 L6.5 19.5 V11.5 Z " + // cabin
            "M8.5 12.5 V16 H11.3 V12.5 Z " + // windows (holes)
            "M12.7 12.5 V16 H15.5 V12.5 Z"

    private const val CHAIR =
        "$CABLE " +
            "M15.2 4 H16.8 V9.5 H15.2 Z " + // hanger
            "M14.2 9 H17.8 V19.6 H14.2 Z " + // back
            "M4.6 16.4 H17.8 V19.6 H4.6 Z " + // seat
            "M6.4 11.8 H14.2 V13.8 H6.4 Z " + // armrest
            "M6.4 11.8 H8.3 V16.4 H6.4 Z " + // its front post
            "M6 19.6 H8 L6.1 23 H4.1 Z" // footrest

    private const val CABLE_CAR =
        "M1 4.6 L23 0.8 L23 2.4 L1 6.2 Z " + // upper cable
            "M1 7.8 L23 4 L23 5.6 L1 9.4 Z " + // lower cable
            "M8.5 2.4 H15.5 V8 H8.5 Z " + // carriage
            "M11.2 7.5 H12.8 V11.5 H11.2 Z " + // hanger
            "M4 11 H20 L21.5 12.5 V20.5 L20 22 H4 L2.5 20.5 V12.5 Z " + // big cabin
            "M4.5 13 V16.5 H8.5 V13 Z " + // windows (holes)
            "M10 13 V16.5 H14 V13 Z " +
            "M15.5 13 V16.5 H19.5 V13 Z"

    private const val DRAG =
        "$CABLE " +
            "M10.3 4.8 H13.7 V9.5 H10.3 Z " + // spring box
            "M11.2 9 H12.8 V17 H11.2 Z " + // pole
            "M5.5 16 H18.5 V18.4 H5.5 Z" // the T

    /** A rising arrow: a lift, type unknown. */
    private const val GENERIC =
        "M2.7 19.7 L14.7 7.7 L16.3 9.3 L4.3 21.3 Z " + // shaft
            "M11.5 3.5 L21 3 L20.5 12.5 Z" // head

    /** Two skis side by side, leaning, with their bindings: a ski rental on the map. */
    const val SKIS =
        "M8.6 4 L9.4 1.7 L10.6 0.4 L11.8 1.6 L11.6 3.9 L11 5.8 L5.1 23.8 L2.5 23 Z M5.4 9.7 L10.5 11.4 L9 16.2 L3.9 14.5 Z " +
            "M17.6 4 L18.4 1.7 L19.6 0.4 L20.8 1.6 L20.6 3.9 L20 5.8 L14.1 23.8 L11.5 23 Z M14.4 9.7 L19.5 11.4 L18 16.2 L12.9 14.5 Z"

    fun path(kind: LiftKind): String = when (kind) {
        LiftKind.GONDOLA -> GONDOLA
        LiftKind.CHAIR -> CHAIR
        LiftKind.CABLE_CAR -> CABLE_CAR
        LiftKind.DRAG -> DRAG
        LiftKind.GENERIC -> GENERIC
    }
}
