package app.pistio.core

import app.pistio.core.assistant.AssistantPlan
import app.pistio.core.assistant.AssistantPolicy
import app.pistio.core.assistant.AssistantRoute
import app.pistio.core.assistant.AssistantUsage
import app.pistio.core.voice.VoiceCommands
import kotlin.test.Test
import kotlin.test.assertEquals

class AssistantTest {
    private val map = SampleResort.map()
    private val known = VoiceCommands.parse("take me to slope 53", map)
    private val unknown = VoiceCommands.parse("is there an easier way down that avoids the moguls", map)

    @Test
    fun parsedCommandsNeverCostAnything() {
        assertEquals(AssistantRoute.LOCAL, AssistantPolicy.route(known, AssistantPlan.FREE, AssistantUsage("2026-12", cloudRequests = 999), true))
    }

    @Test
    fun fallbackRespectsPlanConnectionAndAllowance() {
        val u = AssistantUsage("2026-12")
        assertEquals(AssistantRoute.UNAVAILABLE, AssistantPolicy.route(unknown, AssistantPlan.LOCAL_ONLY, u, true))
        assertEquals(AssistantRoute.OFFLINE, AssistantPolicy.route(unknown, AssistantPlan.FREE, u, false))
        assertEquals(AssistantRoute.CLOUD, AssistantPolicy.route(unknown, AssistantPlan.FREE, u, true))
        assertEquals(AssistantRoute.LIMIT_REACHED, AssistantPolicy.route(unknown, AssistantPlan.FREE, u.copy(cloudRequests = 30), true))
        assertEquals(AssistantRoute.CLOUD, AssistantPolicy.route(unknown, AssistantPlan.LAUNCH, u.copy(cloudRequests = 10_000), true))
    }

    @Test
    fun usageCountsAndRollsOverMonthly() {
        var u = AssistantUsage("2026-12")
        u = AssistantPolicy.record(u, "2026-12", AssistantRoute.LOCAL)
        u = AssistantPolicy.record(u, "2026-12", AssistantRoute.UNAVAILABLE)
        u = AssistantPolicy.record(u, "2026-12", AssistantRoute.CLOUD, 4000, 60)
        assertEquals(AssistantUsage("2026-12", 1, 2, 1, 4000, 60), u)
        assertEquals(29, u.remaining(AssistantPlan.FREE))
        assertEquals(AssistantUsage("2027-01", localRequests = 1), AssistantPolicy.record(u, "2027-01", AssistantRoute.LOCAL))
    }
}
