package app.pistio.core.account

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64

/** The signed-in user. Pistio only supports Sign in with Google; [id] is the Google account's `sub`. */
@Serializable
data class Account(
    val id: String,
    val email: String?,
    val name: String?,
    val pictureUrl: String?,
    /** Epoch seconds. */
    val signedInAt: Double,
) {
    /** Stable user id for contributions and groups (the store reviewer's account already carries the server id). */
    val userId: String get() = if (id.startsWith("review:")) id else "google:$id"

    val firstName: String get() = name?.substringBefore(' ')?.takeIf { it.isNotBlank() } ?: email?.substringBefore('@') ?: "Skier"
}

/**
 * Reads the claims of a Google ID token. This does **not** verify the signature: the apps use it only
 * to show who is signed in. The backend must verify the token (Google's public keys, `aud` = the
 * Pistio web client id, `iss` = accounts.google.com) before trusting it.
 */
object GoogleIdToken {
    private val json = Json { ignoreUnknownKeys = true }

    fun account(idToken: String, now: Double): Account? {
        val claims = claims(idToken) ?: return null
        fun s(k: String) = claims[k]?.jsonPrimitive?.contentOrNull
        val sub = s("sub") ?: return null
        return Account(sub, s("email"), s("name"), s("picture"), now)
    }

    /** Unverified token audience, to check the app is configured with the right client id. */
    fun audience(idToken: String): String? = claims(idToken)?.get("aud")?.jsonPrimitive?.contentOrNull

    private fun claims(idToken: String): JsonObject? {
        val parts = idToken.split('.')
        if (parts.size != 3) return null
        return runCatching {
            val payload = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL).decode(parts[1]).decodeToString()
            json.parseToJsonElement(payload) as JsonObject
        }.getOrNull()
    }
}
