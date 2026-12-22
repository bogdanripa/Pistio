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

    /** The server has it: it said so, or the token doesn't work there any more. */
    fun done(status: Int): Boolean = status in 200..299 || status == 401

    fun title(sp: Speech): String = sp.t("Sign out?", "Te deconectezi?")
    fun message(sp: Speech): String = sp.t("Your ski days stay on this phone. Lost a phone? Sign out on all of them.",
        "Zilele tale de schi rămân pe acest telefon. Ai pierdut un telefon? Deconectează-te de pe toate.")
    fun here(sp: Speech): String = sp.t("On this phone", "De pe acest telefon")
    fun everywhere(sp: Speech): String = sp.t("On all my phones", "De pe toate telefoanele")

    fun failedTitle(sp: Speech): String = sp.t("You're still signed in", "Ești încă conectat")
    /** Signing out everywhere needs the server's yes; [status] as in [AccountDeletion.result]. */
    fun failedMessage(status: Int, sp: Speech): String = when (status) {
        0 -> sp.t("Couldn't reach Pistio, so no phone was signed out. Try again when you have signal.",
            "Nu am putut ajunge la Pistio, deci niciun telefon nu a fost deconectat. Încearcă din nou când ai semnal.")
        401 -> sp.t("Your sign-in expired, so your other phones weren't signed out. Sign out on this phone, sign in again, then try once more.",
            "Conectarea a expirat, deci celelalte telefoane nu au fost deconectate. Deconectează-te de pe acest telefon, conectează-te din nou și mai încearcă o dată.")
        else -> sp.t("Pistio had a problem, so no phone was signed out. Try again in a few minutes.",
            "Pistio a avut o problemă, deci niciun telefon nu a fost deconectat. Încearcă din nou peste câteva minute.")
    }

    /** On the sign-in screen, when it wasn't this phone's own "Sign out" that led there. */
    fun signInAgain(elsewhere: Boolean, sp: Speech): String =
        if (elsewhere) sp.t("You signed out on all your phones. Sign in again to use Pistio here.",
            "Te-ai deconectat de pe toate telefoanele. Conectează-te din nou ca să folosești Pistio aici.")
        else sp.t("Your sign-in expired. Sign in again; your ski days are still on this phone.",
            "Conectarea a expirat. Conectează-te din nou; zilele tale de schi sunt încă pe telefon.")
}
