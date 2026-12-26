package app.pistio.android.data

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import app.pistio.android.BuildConfig
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.account.Account
import app.pistio.core.account.AccountDeletion
import app.pistio.core.account.GoogleIdToken
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Sign in with Google is the only way to sign in. Uses Credential Manager, so the user picks an
 * account from the system sheet; no password ever touches Pistio.
 */
const val PRIVACY_URL = "https://pistioapp.com/privacy.html"
const val TERMS_URL = "https://pistioapp.com/terms.html"

class AccountRepository(private val context: Context) {
    private val prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val _account = MutableStateFlow(
        prefs.getString("account", null)?.let { runCatching { PistioJson.decodeAccount(it) }.getOrNull() }
            // Guest profiles from earlier builds: sign-in is required now.
            ?.takeUnless { it.id.startsWith("guest-") || (it.id.startsWith("dev-") && !app.pistio.android.BuildConfig.DEBUG && !app.pistio.android.BuildConfig.TEST_HOOKS) },
    )
    val account: StateFlow<Account?> = _account.asStateFlow()

    /** Short-lived Google ID token for the backend (not stored; ask again when needed). */
    var idToken: String? = null
        private set

    /** The friends server, told about sign-out and account deletion. */
    var server: PistioServer? = null

    val webClientId: String = BuildConfig.GOOGLE_WEB_CLIENT_ID
    val isConfigured: Boolean get() = webClientId.endsWith(".apps.googleusercontent.com")

    /** Shows Google's account picker. [activityContext] must be an Activity. */
    suspend fun signIn(activityContext: Context): Result<Account> {
        if (!isConfigured) {
            app.pistio.android.Diag.log("auth", "google_failed", mapOf("why" to "not_configured"), "error")
            return Result.failure(IllegalStateException(texts.googleSignInIsntConfigured))
        }
        return try {
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(GetSignInWithGoogleOption.Builder(webClientId).build())
                .build()
            val credential = CredentialManager.create(activityContext).getCredential(activityContext, request).credential
            val googleTypes = setOf(GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL, GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_SIWG_CREDENTIAL)
            if (credential !is CustomCredential || credential.type !in googleTypes) {
                app.pistio.android.Diag.log("auth", "google_failed", mapOf("why" to "credential_type"), "error")
                return Result.failure(IllegalStateException("Unexpected credential type"))
            }
            val google = GoogleIdTokenCredential.createFrom(credential.data)
            idToken = google.idToken
            val account = GoogleIdToken.account(google.idToken, Time.now())
                ?.let { it.copy(name = it.name ?: google.displayName, pictureUrl = it.pictureUrl ?: google.profilePictureUri?.toString()) }
                ?: return Result.failure<Account>(IllegalStateException(texts.couldntReadTheGoogleAccount)).also {
                    app.pistio.android.Diag.log("auth", "google_failed", mapOf("why" to "no_token"), "error")
                }
            save(account)
            app.pistio.android.Diag.log("auth", "google_ok")
            Result.success(account)
        } catch (e: GetCredentialCancellationException) {
            app.pistio.android.Diag.log("auth", "google_cancelled")
            Result.failure(e)
        } catch (e: GetCredentialException) {
            app.pistio.android.Diag.error("auth", "google_failed", e)
            Result.failure(IllegalStateException(e.message ?: texts.googleSignInFailed, e))
        }
    }

    /**
     * A fresh Google ID token for the account already signed in, without the account picker (used
     * once, to open a friends-server session for people who signed in before the server existed).
     */
    suspend fun silentIdToken(activityContext: Context): String? {
        if (!isConfigured || account.value == null || isGuest || isReview) return null
        return runCatching {
            val option = GetGoogleIdOption.Builder()
                .setServerClientId(webClientId)
                .setFilterByAuthorizedAccounts(true)
                .setAutoSelectEnabled(true)
                .build()
            val credential = CredentialManager.create(activityContext)
                .getCredential(activityContext, GetCredentialRequest.Builder().addCredentialOption(option).build()).credential
            (credential as? CustomCredential)?.let { GoogleIdTokenCredential.createFrom(it.data).idToken }
        }.getOrNull()?.also { idToken = it }
    }

    /**
     * Store reviewer sign-in (Google Play reviewers can't use Google sign-in): trades the review
     * account's email and password for a server session, then signs in like Google does. The
     * password is never stored or logged. Failures carry a message to show under the fields.
     */
    suspend fun signInReview(email: String, password: String): Result<Account> {
        val srv = server ?: return Result.failure(IllegalStateException("No server"))
        return try {
            val (id, name) = reviewWithRetry(srv, email.trim(), password)
            val account = Account(id, email.trim(), name, null, Time.now())
            save(account)
            app.pistio.android.Diag.log("account", "review_signin_ok")
            Result.success(account)
        } catch (e: PistioServer.Error) {
            app.pistio.android.Diag.log("account", "review_signin_failed", mapOf("status" to e.status, "code" to e.code), "warn")
            Result.failure(IllegalStateException(when (e.status) {
                401 -> texts.wrongEmailOrPassword
                429 -> texts.tooManyAttemptsTryAgain
                404 -> texts.reviewerSignInIsntAvailable
                else -> texts.couldntSignInTryAgain
            }))
        } catch (e: Exception) {
            app.pistio.android.Diag.log("account", "review_signin_failed", mapOf("error" to (e::class.simpleName ?: "io")), "warn")
            Result.failure(IllegalStateException(texts.couldntSignInCheckYour))
        }
    }

    /**
     * The reviewer sign-in, tried up to three times when the server is restarting or slow to answer
     * (5xx, timeout, no connection), a few seconds apart with jitter. Wrong credentials, a rate limit
     * or "not configured" come back at once: trying again wouldn't change them.
     */
    private suspend fun reviewWithRetry(srv: PistioServer, email: String, password: String): Pair<String, String> {
        val backoff = app.pistio.core.net.Backoff(baseS = 2.0, maxS = 8.0)
        while (true) {
            try {
                return srv.signInReview(email, password)
            } catch (e: Exception) {
                val status = PistioServer.status(e)
                val retry = status != 429 && app.pistio.core.net.Backoff.isTransient(status) && backoff.failures < 2
                if (!retry) throw e
                backoff.failed(Time.now())
                app.pistio.android.Diag.log("account", "review_signin_retry", mapOf("status" to status, "attempt" to backoff.failures))
                kotlinx.coroutines.delay((backoff.waitS(Time.now()) * 1000).toLong())
            }
        }
    }

    /**
     * Emulator tests on the build Mac (`am start -e debug.pistio.test_slot a -e debug.pistio.test_key <key>`):
     * signs in as `google:pistio-test-<slot>` with a real server session. Debug builds only.
     */
    suspend fun signInTest(key: String, slot: String) {
        if (!app.pistio.android.BuildConfig.DEBUG) return
        val srv = server ?: return
        try {
            val (id, name) = srv.signInTest(key, slot)
            // Stored without "google:", like a Google sign-in (Account.userId adds it back).
            save(Account(id.removePrefix("google:"), null, name, null, Time.now()))
            app.pistio.android.Diag.log("account", "test_signin_ok")
        } catch (e: Exception) {
            app.pistio.android.Diag.log("account", "test_signin_failed", mapOf("status" to PistioServer.status(e)), "warn")
        }
    }

    /** Signed in with the store reviewer account (no Google session behind it). */
    val isReview: Boolean get() = account.value?.id?.startsWith("review:") == true

    /** Use Pistio without a Google account: a local guest profile that stays on this device. */
    /** Emulator testing only: a local profile, never in release builds. */
    fun signInDeveloper() {
        if (!app.pistio.android.BuildConfig.DEBUG && !app.pistio.android.BuildConfig.TEST_HOOKS) return
        save(Account("dev-" + java.util.UUID.randomUUID().toString().take(8), null, "Developer", null, Time.now()))
    }

    fun continueAsGuest() {
        save(Account("guest-" + java.util.UUID.randomUUID().toString().take(8), null, "Guest", null, Time.now()))
    }

    /** Kept for the screenshot test. */
    fun continueAsDeveloper() = continueAsGuest()

    /** Guests get demo friends to try regrouping; signed-in users never do. */
    val isGuest: Boolean get() = account.value?.id?.let(::isLocal) ?: false
    /** A profile on this phone only: the server doesn't know it. */
    fun isLocal(id: String): Boolean = id.startsWith("guest-") || id.startsWith("dev-")

    /** This phone's notifications: told about a sign-out, so the next sign-in registers them again. Returns the old token. */
    var forgetPush: () -> String? = { null }
    /** The account just left this phone, whichever way: what was only its (friends, chats) goes too. */
    var onSignedOut: () -> Unit = {}
    /** Someone is signing in; called before the app shows them. */
    var onSigningIn: (Account) -> Unit = {}
    /** Shown on the sign-in screen when something other than "Sign out" here led to it. */
    val signInNote = MutableStateFlow<String?>(null)

    suspend fun signOut() {
        app.pistio.android.Diag.log("account", "signed_out")
        runCatching { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) }
        idToken = null
        val push = forgetPush()
        server?.signOut(push)
        prefs.edit().remove("account").apply()
        _account.value = null
        signInNote.value = null
        onSignedOut()
        server?.sendSignOuts()
    }

    private val _signingOut = MutableStateFlow(false)
    /** Waiting for the server to sign out every phone. */
    val signingOut: StateFlow<Boolean> = _signingOut.asStateFlow()

    private val _signOutProblem = MutableStateFlow<Int?>(null)
    /** Why "On all my phones" failed (the HTTP status; everything stayed signed in); shown until dismissed. */
    val signOutProblem: StateFlow<Int?> = _signOutProblem.asStateFlow()

    fun dismissSignOutProblem() { _signOutProblem.value = null }

    /** Every phone of this account. Only once the server confirmed: otherwise a lost phone would still be signed in. */
    suspend fun signOutEverywhere() {
        val srv = server ?: return
        if (!_signingOut.compareAndSet(expect = false, update = true)) return
        try {
            _signOutProblem.value = null
            val status = srv.signOutEverywhere()
            app.pistio.android.Diag.log("account", "sign_out_everywhere", mapOf("status" to status), if (status == 200) "info" else "warn")
            if (status == 200) signOut() else _signOutProblem.value = status
        } finally {
            _signingOut.value = false
        }
    }

    private val _deleting = MutableStateFlow(false)
    /** Waiting for the server to confirm the account's deletion. */
    val deleting: StateFlow<Boolean> = _deleting.asStateFlow()

    private val _deletionProblem = MutableStateFlow<AccountDeletion.Outcome?>(null)
    /** Why the last deletion wasn't confirmed (nothing was erased); shown in Settings until dismissed. */
    val deletionProblem: StateFlow<AccountDeletion.Outcome?> = _deletionProblem.asStateFlow()

    fun dismissDeletionProblem() { _deletionProblem.value = null }

    /**
     * Deletes the account once the friends server confirmed it forgot it (friendships, groups, shared
     * location, backups). Without that nothing on the phone changes and [deletionProblem] says why.
     * [activityContext] and [name] are for opening a new session if this one isn't valid any more.
     */
    suspend fun deleteAccount(activityContext: Context, name: String?) {
        if (!_deleting.compareAndSet(expect = false, update = true)) return
        try {
            _deletionProblem.value = null
            // Local profiles (emulator only) have nothing on the server.
            val result = if (isGuest) AccountDeletion.Outcome.CONFIRMED else server?.deleteAccount {
                silentIdToken(activityContext)?.let { server?.signIn(it, name) } ?: false
            } ?: AccountDeletion.Outcome.SERVER_ERROR
            if (result == AccountDeletion.Outcome.CONFIRMED) erase() else _deletionProblem.value = result
        } finally {
            _deleting.value = false
        }
    }

    /**
     * Takes the account off this phone: signs out of Google, then wipes everything Pistio stored
     * (logbook, friends, crew, outbox, settings, map cache, scheduled work). Android kills the app
     * when the wipe completes, so it starts fresh. Only after the server confirmed the deletion;
     * see the privacy policy ([PRIVACY_URL]).
     */
    private suspend fun erase() {
        signOut()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        if (!am.clearApplicationUserData()) {
            // Fallback (should not happen): clear what we can ourselves.
            context.filesDir.deleteRecursively(); context.cacheDir.deleteRecursively()
            java.io.File(context.applicationInfo.dataDir, "shared_prefs").listFiles()?.forEach { it.delete() }
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    private fun save(account: Account) {
        signInNote.value = null
        onSigningIn(account)
        prefs.edit().putString("account", PistioJson.encodeAccount(account)).apply()
        _account.value = account
    }
}
