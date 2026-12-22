package app.pistio.core.account

import app.pistio.core.i18n.Speech

/**
 * "Delete account": the phone erases its data only after the server said the account is gone. Anything else
 * (no signal, a server error, a reply that isn't the server's) leaves everything on the phone as it was.
 */
object AccountDeletion {
    enum class Outcome { CONFIRMED, NO_ANSWER, SERVER_ERROR, SIGNED_OUT }

    /**
     * What DELETE /api/me came back with. [status]: the HTTP status, 0 when there was no answer, -1 for a reply we
     * couldn't read. [ok]: the reply said so ({ "ok": true }); a success without it, as from a Wi-Fi login page,
     * confirms nothing.
     */
    fun result(status: Int, ok: Boolean): Outcome = when {
        status in 200..299 && ok -> Outcome.CONFIRMED
        status == 401 -> Outcome.SIGNED_OUT
        status == 0 -> Outcome.NO_ANSWER
        else -> Outcome.SERVER_ERROR
    }

    /** Signing in again comes first when the session is gone; the rest can simply be tried again. */
    fun canRetry(r: Outcome): Boolean = r == Outcome.NO_ANSWER || r == Outcome.SERVER_ERROR

    /** Not "not deleted": when the answer got lost we can't know. */
    fun title(sp: Speech): String = sp.texts.deletionNotConfirmed

    fun message(r: Outcome, sp: Speech): String = when (r) {
        Outcome.CONFIRMED -> ""
        Outcome.NO_ANSWER -> sp.texts.couldntReachPistioNothingOn
        Outcome.SERVER_ERROR -> sp.texts.pistioHadAProblemNothing
        Outcome.SIGNED_OUT -> sp.texts.yourSignInExpiredNothing
    }

    fun retry(sp: Speech): String = sp.texts.tryAgain
    fun deleting(sp: Speech): String = sp.texts.deleting
}
