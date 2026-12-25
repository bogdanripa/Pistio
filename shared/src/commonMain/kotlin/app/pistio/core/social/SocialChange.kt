package app.pistio.core.social

import app.pistio.core.net.ServerApi
import app.pistio.core.net.ServerCall
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Something I did to my friends, groups, requests or blocks that the server hasn't heard yet. It shows on this phone at
 * once and waits in the [app.pistio.core.net.UploadQueue] for a signal. Until it's through, [on] puts it back on top of
 * whatever the server says, so a friend I removed doesn't return with the next sync.
 */
@Serializable
sealed class SocialChange {
    abstract fun call(): ServerCall
    open fun on(g: SocialGraph): SocialGraph = g
    open fun on(r: FriendRequests): FriendRequests = r
    open fun on(blocked: List<RequestPerson>): List<RequestPerson> = blocked

    @Serializable @SerialName("removeFriend")
    data class RemoveFriend(val id: String) : SocialChange() {
        override fun call() = ServerApi.removeFriend(id)
        override fun on(g: SocialGraph) = g.removeFriend(id)
    }

    @Serializable @SerialName("block")
    data class Block(val person: RequestPerson) : SocialChange() {
        override fun call() = ServerApi.block(person.id)
        override fun on(g: SocialGraph) = g.removeFriend(person.id)
        override fun on(blocked: List<RequestPerson>) = blocked.filter { it.id != person.id } + person
    }

    @Serializable @SerialName("unblock")
    data class Unblock(val id: String) : SocialChange() {
        override fun call() = ServerApi.unblock(id)
        override fun on(blocked: List<RequestPerson>) = blocked.filter { it.id != id }
    }

    @Serializable @SerialName("answer")
    data class Answer(val id: String, val accept: Boolean, val name: String) : SocialChange() {
        override fun call() = ServerApi.answerFriendRequest(id, accept)
        override fun on(r: FriendRequests) = r.withoutIncoming(id)
    }

    @Serializable @SerialName("seenAccepted")
    data class SeenAccepted(val id: String) : SocialChange() {
        override fun call() = ServerApi.seenAcceptedRequest(id)
        override fun on(r: FriendRequests) = r.withoutAccepted(id)
    }

    @Serializable @SerialName("cancelRequest")
    data class CancelRequest(val id: String) : SocialChange() {
        override fun call() = ServerApi.cancelFriendRequest(id)
        override fun on(r: FriendRequests) = r.withoutOutgoing(id)
    }

    @Serializable @SerialName("leaveGroup")
    data class LeaveGroup(val id: String) : SocialChange() {
        override fun call() = ServerApi.leaveGroup(id)
        override fun on(g: SocialGraph) = g.leaveGroup(id)
    }

    @Serializable @SerialName("renameGroup")
    data class RenameGroup(val id: String, val name: String) : SocialChange() {
        override fun call() = ServerApi.renameGroup(id, name)
        override fun on(g: SocialGraph) = g.changeGroup(id) { it.copy(name = name) }
    }

    @Serializable @SerialName("addMembers")
    data class AddMembers(val id: String, val members: List<GroupMember>) : SocialChange() {
        override fun call() = ServerApi.addGroupMembers(id, members.map { it.id })
        override fun on(g: SocialGraph) = g.changeGroup(id) { group ->
            val new = members.filter { it.id !in group.memberIds }
            group.copy(memberIds = group.memberIds + new.map { it.id }, members = group.members + new)
        }
    }

    @Serializable @SerialName("removeMember")
    data class RemoveMember(val id: String, val userId: String) : SocialChange() {
        override fun call() = ServerApi.removeGroupMember(id, userId)
        override fun on(g: SocialGraph) = g.changeGroup(id) { group ->
            group.copy(memberIds = group.memberIds - userId, members = group.members.filter { it.id != userId })
        }
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        /** What the upload queue calls these. */
        const val KIND = "social-change"
        private val json = Json { ignoreUnknownKeys = true }

        fun decode(s: String): SocialChange? = runCatching { json.decodeFromString(serializer(), s) }.getOrNull()

        private fun SocialGraph.changeGroup(id: String, change: (SkiGroup) -> SkiGroup) =
            copy(groups = groups.map { if (it.id == id) change(it) else it })
    }
}
