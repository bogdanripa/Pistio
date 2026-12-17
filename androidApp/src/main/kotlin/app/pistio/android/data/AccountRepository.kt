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
import app.pistio.core.account.GoogleIdToken
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Sign in with Google is the only way to sign in. Uses Credential Manager, so the user picks an
 * account from the system sheet; no password ever touches Pistio.
 */
class AccountRepository(private val context: Context) {
    private val prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val _account = MutableStateFlow(
        prefs.getString("account", null)?.let { runCatching { PistioJson.decodeAccount(it) }.getOrNull() },
    )
    val account: StateFlow<Account?> = _account.asStateFlow()

    /** Short-lived Google ID token for the backend (not stored; ask again when needed). */
    var idToken: String? = null
        private set

    val webClientId: String = BuildConfig.GOOGLE_WEB_CLIENT_ID
    val isConfigured: Boolean get() = webClientId.endsWith(".apps.googleusercontent.com")

    /** Shows Google's account picker. [activityContext] must be an Activity. */
    suspend fun signIn(activityContext: Context): Result<Account> {
        if (!isConfigured) return Result.failure(IllegalStateException("Google sign-in isn't configured in this build (see docs/google-sign-in.md)."))
        return try {
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(GetSignInWithGoogleOption.Builder(webClientId).build())
                .build()
            val credential = CredentialManager.create(activityContext).getCredential(activityContext, request).credential
            val googleTypes = setOf(GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL, GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_SIWG_CREDENTIAL)
            if (credential !is CustomCredential || credential.type !in googleTypes) {
                return Result.failure(IllegalStateException("Unexpected credential type"))
            }
            val google = GoogleIdTokenCredential.createFrom(credential.data)
            idToken = google.idToken
            val account = GoogleIdToken.account(google.idToken, Time.now())
                ?.let { it.copy(name = it.name ?: google.displayName, pictureUrl = it.pictureUrl ?: google.profilePictureUri?.toString()) }
                ?: return Result.failure(IllegalStateException("Couldn't read the Google account"))
            save(account)
            Result.success(account)
        } catch (e: GetCredentialCancellationException) {
            Result.failure(e)
        } catch (e: GetCredentialException) {
            Result.failure(IllegalStateException(e.message ?: "Google sign-in failed", e))
        }
    }

    /** Debug builds without a configured client id can still be tried out. */
    fun continueAsDeveloper() {
        if (BuildConfig.DEBUG && !isConfigured) save(Account("developer", null, "Developer", null, Time.now()))
    }

    suspend fun signOut() {
        runCatching { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) }
        idToken = null
        prefs.edit().remove("account").apply()
        _account.value = null
    }

    private fun save(account: Account) {
        prefs.edit().putString("account", PistioJson.encodeAccount(account)).apply()
        _account.value = account
    }
}
