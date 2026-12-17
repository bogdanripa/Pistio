package app.pistio.core.assistant

import app.pistio.core.voice.VoiceCommand
import app.pistio.core.voice.VoiceIntent
import kotlinx.serialization.Serializable

/**
 * Where a spoken request gets understood. Today everything is [LOCAL]: speech recognition is the
 * phone's own (on-device where possible) and [app.pistio.core.voice.VoiceCommands] is a rule-based
 * parser, so voice costs Pistio nothing. A cloud LLM is planned only as a *fallback* for requests
 * the parser can't handle ("is there an easier way down that avoids the moguls?"); see
 * docs/voice-costs.md. This decides, per request, whether that fallback may be used.
 */
enum class AssistantRoute {
    /** Understood on the phone. Free. */
    LOCAL,
    /** Send to the Pistio backend's LLM endpoint (metered against the plan). */
    CLOUD,
    /** Would need the LLM, but this month's allowance is used up: offer the upgrade, keep local commands working. */
    LIMIT_REACHED,
    /** Would need the LLM but there's no connection (common on a mountain): answer locally. */
    OFFLINE,
    /** Cloud assistant not available (no backend yet, or switched off remotely). */
    UNAVAILABLE,
}

/**
 * What a plan allows. The backend is the authority (it counts and refuses); the app uses this to
 * avoid pointless calls and to show "12 of 30 smart requests left".
 * [monthlyCloudRequests] null = unlimited (the launch period, while Pistio covers the cost).
 */
@Serializable
data class AssistantPlan(
    val id: String,
    val monthlyCloudRequests: Int?,
    val cloudEnabled: Boolean,
) {
    companion object {
        /** Today: no backend, nothing leaves the phone. */
        val LOCAL_ONLY = AssistantPlan("local", 0, cloudEnabled = false)
        /** Launch: Pistio pays, everything metered so pricing can be set from real usage. */
        val LAUNCH = AssistantPlan("launch", null, cloudEnabled = true)
        /** Planned: a free allowance, then Pistio Plus. Numbers to be set from launch data. */
        val FREE = AssistantPlan("free", 30, cloudEnabled = true)
        val PLUS = AssistantPlan("plus", null, cloudEnabled = true)
    }
}

/** Per-user usage for the current month, kept on the device (the backend keeps its own count). */
@Serializable
data class AssistantUsage(
    /** "2026-12" */
    val month: String,
    val localRequests: Int = 0,
    /** Requests the parser couldn't handle: exactly the ones an LLM would have been asked. */
    val wouldNeedCloud: Int = 0,
    val cloudRequests: Int = 0,
    val cloudInputTokens: Long = 0,
    val cloudOutputTokens: Long = 0,
) {
    fun remaining(plan: AssistantPlan): Int? = plan.monthlyCloudRequests?.let { (it - cloudRequests).coerceAtLeast(0) }
}

object AssistantPolicy {
    fun route(command: VoiceCommand, plan: AssistantPlan, usage: AssistantUsage, online: Boolean): AssistantRoute = when {
        command.intent != VoiceIntent.UNKNOWN -> AssistantRoute.LOCAL
        !plan.cloudEnabled -> AssistantRoute.UNAVAILABLE
        !online -> AssistantRoute.OFFLINE
        usage.remaining(plan) == 0 -> AssistantRoute.LIMIT_REACHED
        else -> AssistantRoute.CLOUD
    }

    /** Records one request; starts a new count when the month changes. */
    fun record(usage: AssistantUsage, month: String, route: AssistantRoute, inputTokens: Long = 0, outputTokens: Long = 0): AssistantUsage {
        val u = if (usage.month == month) usage else AssistantUsage(month)
        return when (route) {
            AssistantRoute.LOCAL -> u.copy(localRequests = u.localRequests + 1)
            AssistantRoute.CLOUD -> u.copy(
                wouldNeedCloud = u.wouldNeedCloud + 1, cloudRequests = u.cloudRequests + 1,
                cloudInputTokens = u.cloudInputTokens + inputTokens, cloudOutputTokens = u.cloudOutputTokens + outputTokens,
            )
            else -> u.copy(wouldNeedCloud = u.wouldNeedCloud + 1)
        }
    }
}
