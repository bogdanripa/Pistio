package app.pistio.core.social

import kotlinx.serialization.Serializable

/**
 * Who I see while skiing: everyone among my friends at the same ski area ("Friends nearby"), or only
 * one group ("group mode"), friends or not. One group at a time. The choice stays across days (a
 * crew that skis a whole week), but after [IDLE_RESET_S] without skiing the app is back to friends
 * mode; the group can be picked again any time.
 *
 * It only filters what this phone shows. Others still see me by their own choice: friends in friends
 * mode see me even while I'm in group mode. "Need help" reaches me in every mode.
 */
@Serializable
data class SkiModeState(
    /** The group I'm skiing with, or null for friends mode. */
    val groupId: String? = null,
    /** When I last picked the group or skied with it on (epoch s). */
    val lastActiveAt: Double = 0.0,
)

object SkiMode {
    /** Three days without skiing: back to friends mode. */
    const val IDLE_RESET_S = 3 * 24 * 3600.0

    /** The group I'm in group mode with right now, if any (it must still exist and not be idle too long). */
    fun group(graph: SocialGraph, state: SkiModeState, now: Double): SkiGroup? {
        val id = state.groupId ?: return null
        if (now - state.lastActiveAt >= IDLE_RESET_S) return null
        return graph.activeGroups(now).firstOrNull { it.id == id }
    }

    fun choose(groupId: String?, now: Double): SkiModeState = SkiModeState(groupId, now)

    /** I'm skiing (recording): group mode stays on. */
    fun skied(state: SkiModeState, now: Double): SkiModeState =
        if (state.groupId != null && now - state.lastActiveAt < IDLE_RESET_S) state.copy(lastActiveAt = now) else state

    /** What a stored state really is now: reset to friends mode when the group is gone or idle. */
    fun current(graph: SocialGraph, state: SkiModeState, now: Double): SkiModeState =
        if (state.groupId != null && group(graph, state, now) == null) SkiModeState() else state

    /**
     * Whether to show someone the server sent (friends and group-mates at my ski area). In group mode,
     * only the group; otherwise only friends (group-mates who aren't friends show up in group mode only).
     */
    fun shows(id: String, isFriend: Boolean, group: SkiGroup?): Boolean =
        if (group != null) id in group.memberIds else isFriend
}
