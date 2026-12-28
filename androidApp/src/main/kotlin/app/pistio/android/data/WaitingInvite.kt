package app.pistio.android.data

import android.content.Context
import app.pistio.android.Diag
import app.pistio.core.social.Invites
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerStateListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * An invite opened before signing in, kept until the account is known, also if the app was closed in between. Someone who
 * came from the invite page (site/invite.html) didn't open it here: Google Play passes it on, and it's asked for once.
 */
class WaitingInvite(private val app: Context, private val scope: CoroutineScope) {
    private val prefs = app.getSharedPreferences("waiting_invite", Context.MODE_PRIVATE)
    private val _link = MutableStateFlow(prefs.getString("link", null))
    val link: StateFlow<String?> = _link

    init { if (!prefs.getBoolean("asked_play", false)) askPlay() }

    fun set(link: String?) {
        _link.value = link
        prefs.edit().putString("link", link).apply()
    }

    private fun askPlay() {
        val play = InstallReferrerClient.newBuilder(app).build()
        runCatching {
            play.startConnection(object : InstallReferrerStateListener {
                override fun onInstallReferrerSetupFinished(code: Int) {
                    scope.launch {
                        // Play is busy or updating itself: asked again the next time the app starts.
                        val referrer = if (code == InstallReferrerClient.InstallReferrerResponse.OK)
                            withContext(Dispatchers.IO) { runCatching { play.installReferrer.installReferrer.orEmpty() }.getOrNull() } else null
                        runCatching { play.endConnection() }
                        if (referrer != null || code == InstallReferrerClient.InstallReferrerResponse.FEATURE_NOT_SUPPORTED)
                            prefs.edit().putBoolean("asked_play", true).apply()
                        val invite = Invites.fromInstall(referrer ?: return@launch) ?: return@launch
                        Diag.log("ui", "invite_from_store", mapOf("source" to "play", "ok" to true))
                        // A link opened here since is newer.
                        if (_link.value == null) set(invite)
                    }
                }

                override fun onInstallReferrerServiceDisconnected() {}
            })
        }
    }
}
