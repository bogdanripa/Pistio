package app.pistio.core.social

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import kotlinx.serialization.Serializable

/** Where a friend was last seen (from live location sharing). */
data class Sighting(
    val id: String,
    val name: String,
    val position: Coordinate,
    /** Epoch seconds of their fix. */
    val updatedAt: Double,
    /** The slope or lift they're on, already named for this skier ("Red 53"). */
    val place: String? = null,
)

/** Per-friend memory for [NearbyFriends]: when they were last close, and when we last said so. */
@Serializable
data class NearbyMemory(
    val lastNear: Map<String, Double> = emptyMap(),
    val lastAnnounced: Map<String, Double> = emptyMap(),
)

data class NearbyAlert(val friendId: String, val name: String, val title: String, val text: String, val spoken: String)

/**
 * "George is nearby" — only when George was away for a while. Being on the same chairlift all morning
 * says nothing; bumping into a friend you haven't seen since lunch (or this trip) is the moment.
 */
class NearbyFriends(private val config: Config = Config()) {
    constructor() : this(Config())

    data class Config(
        /** Within this many metres counts as "nearby". */
        val near: Double = 250.0,
        /** Leaving this far resets "near" (hysteresis, so GPS jitter at 250 m doesn't re-trigger). */
        val far: Double = 600.0,
        /** They must have been out of range this long. */
        val awayFor: Double = 45 * 60.0,
        /** And not announced for this long. */
        val quietFor: Double = 2 * 3600.0,
        /** Their position must be this fresh. */
        val maxAge: Double = 5 * 60.0,
    )

    /**
     * [active]: the skier is out skiing (recording, or at a ski area). Nothing fires otherwise, so friends
     * sitting in the same car to the resort don't get announced.
     */
    fun check(me: Coordinate?, friends: List<Sighting>, memory: NearbyMemory, now: Double, active: Boolean, speech: Speech): Pair<List<NearbyAlert>, NearbyMemory> {
        if (me == null) return emptyList<NearbyAlert>() to memory
        val near = memory.lastNear.toMutableMap()
        val announced = memory.lastAnnounced.toMutableMap()
        val alerts = mutableListOf<NearbyAlert>()
        for (f in friends) {
            if (now - f.updatedAt > config.maxAge) continue
            val d = me.distanceTo(f.position)
            if (d > config.far) continue
            if (d > config.near) {
                // In the grey zone: still "with us" if we were near a moment ago.
                if (near[f.id] != null) near[f.id] = now
                continue
            }
            val wasAway = near[f.id]?.let { now - it >= config.awayFor } ?: true
            val quiet = announced[f.id]?.let { now - it >= config.quietFor } ?: true
            if (active && wasAway && quiet) {
                val where = f.place
                alerts += NearbyAlert(f.id, f.name,
                    title = speech.t("${f.name} is nearby", "${f.name} e prin apropiere"),
                    text = where?.let { speech.t("${f.name} is ${metres(d)} away, on $it.", "${f.name} e la ${metres(d)}, pe $it.") }
                        ?: speech.t("${f.name} is ${metres(d)} away.", "${f.name} e la ${metres(d)}."),
                    spoken = where?.let { speech.t("${f.name} is nearby, on $it.", "${f.name} e prin apropiere, pe $it.") }
                        ?: speech.t("${f.name} is nearby.", "${f.name} e prin apropiere."))
                announced[f.id] = now
            }
            near[f.id] = now
        }
        return alerts to NearbyMemory(near, announced)
    }

    private fun metres(d: Double): String = "${((d / 10).toInt() * 10).coerceAtLeast(10)} m"
}

/**
 * The few people I'm actually skiing with, out of everyone I'm friends with: the most recent active
 * trip group. With no trip, the crew is empty and the apps show all friends.
 */
object Crew {
    fun of(graph: SocialGraph, now: Double): SkiGroup? = graph.activeGroups(now).maxByOrNull { it.createdAt }

    fun memberIds(graph: SocialGraph, now: Double): Set<String> = of(graph, now)?.memberIds?.toSet().orEmpty()

    /**
     * Friends at the same ski area as me who aren't in a trip with me yet: "Ana and George are at
     * Campiglio too. Ski together?" Null when there is nobody to suggest or a trip already covers them.
     */
    fun suggestion(graph: SocialGraph, hereIds: List<String>, resortName: String, now: Double, speech: Speech): TripSuggestion? {
        val inTrip = memberIds(graph, now)
        val names = graph.friends.associate { it.id to it.name }
        val candidates = hereIds.filter { it in names && it !in inTrip }.distinct()
        if (candidates.isEmpty()) return null
        val list = candidates.map { names.getValue(it) }
        val who = when (list.size) {
            1 -> list[0]
            2 -> speech.t("${list[0]} and ${list[1]}", "${list[0]} și ${list[1]}")
            else -> speech.t("${list[0]}, ${list[1]} and ${list.size - 2} more", "${list[0]}, ${list[1]} și încă ${list.size - 2}")
        }
        val one = list.size == 1
        return TripSuggestion(candidates,
            title = speech.t(if (one) "$who is at $resortName too" else "$who are at $resortName too",
                "$who ${if (one) "e" else "sunt"} și la $resortName"),
            text = speech.t("Ski together as a crew: see each other on the map and regroup.",
                "Schiați împreună ca gașcă: vă vedeți pe hartă și vă regrupați ușor."),
            groupName = speech.t("$resortName crew", "Gașca de la $resortName"))
    }
}

data class TripSuggestion(val friendIds: List<String>, val title: String, val text: String, val groupName: String)

/** A new trip group with these friends, ending after [days] days. */
fun SocialGraph.startTrip(name: String, meId: String, friendIds: List<String>, now: Double, days: Int = 7): SocialGraph {
    val g = newGroup(name, meId, now, now + days * 24 * 3600.0)
    val created = g.groups.last()
    return g.copy(groups = g.groups.dropLast(1) + created.copy(memberIds = (created.memberIds + friendIds).distinct()))
}
