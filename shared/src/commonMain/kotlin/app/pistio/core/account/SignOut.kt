package app.pistio.core.account

import app.pistio.core.i18n.Speech
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * A sign-out the server hasn't confirmed yet. Signing out works without signal; the server hears about it at the
 * next chance, so the old [token] and this phone's notifications ([push]) stop working there too.
 */
@Serializable
data class PendingSignOut(val token: String, val push: String? = null)

/** Signing out of this phone, or of every phone (a lost one). */
object SignOut {
    /** The server's 401 for a phone that was signed out from another one; any other 401 may be renewed quietly. */
    const val SIGNED_OUT = "signed_out"

    /** Sign-outs kept for later; the oldest go first when there are too many. */
    private const val MAX_PENDING = 10
    private val json = Json { ignoreUnknownKeys = true }
    private val list = ListSerializer(PendingSignOut.serializer())

    fun decode(s: String?): List<PendingSignOut> = s?.let { runCatching { json.decodeFromString(list, it) }.getOrNull() }.orEmpty()
    fun encode(pending: List<PendingSignOut>): String = json.encodeToString(list, pending)
    fun add(pending: List<PendingSignOut>, token: String, push: String?): List<PendingSignOut> =
        (pending.filter { it.token != token } + PendingSignOut(token, push)).takeLast(MAX_PENDING)
    fun remove(pending: List<PendingSignOut>, token: String): List<PendingSignOut> = pending.filter { it.token != token }

    /** Someone signed in here again and gets notifications on this phone: an older sign-out must not stop them. */
    fun keepPush(pending: List<PendingSignOut>): List<PendingSignOut> = pending.map { it.copy(push = null) }

    /**
     * Does the name on this phone still fit whoever just signed in ([id])? Only when it's the same account as before
     * ([owner]): anyone else starts with their own name. Local test profiles have a new id every time.
     */
    fun keepsName(owner: String?, id: String): Boolean = owner == id || id.startsWith("dev-") || id.startsWith("guest-")

    /** The server has it: it said so, or the token doesn't work there any more. */
    fun done(status: Int): Boolean = status in 200..299 || status == 401

    fun title(sp: Speech): String = sp.texts.signOut
    fun message(sp: Speech): String = sp.texts.yourSkiDaysStayOn
    fun here(sp: Speech): String = sp.texts.onThisPhone
    fun everywhere(sp: Speech): String = sp.texts.onAllMyPhones

    fun failedTitle(sp: Speech): String = sp.texts.youreStillSignedIn
    /** Signing out everywhere needs the server's yes; [status] as in [AccountDeletion.result]. */
    fun failedMessage(status: Int, sp: Speech): String = when (status) {
        0 -> sp.texts.couldntReachPistioSoNo
        401 -> sp.texts.yourSignInExpiredSo
        else -> sp.texts.pistioHadAProblemSo
    }

    /** On the sign-in screen, when it wasn't this phone's own "Sign out" that led there. */
    fun signInAgain(elsewhere: Boolean, sp: Speech): String =
        if (elsewhere) sp.texts.youSignedOutOnAll
        else sp.texts.yourSignInExpiredSign
}
