package app.pistio.core

import app.pistio.core.activity.ProblemNotices
import app.pistio.core.activity.RecordingProblem
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecordingProblemTest {
    @Test
    fun eachProblemIsToldOnceADay() {
        var saved: String? = null
        val n = ProblemNotices(null) { saved = it }
        assertFalse(n.wasTold(RecordingProblem.BATTERY_SAVER, "2026-12-29"))
        n.told(RecordingProblem.BATTERY_SAVER, "2026-12-29")
        assertTrue(n.wasTold(RecordingProblem.BATTERY_SAVER, "2026-12-29"))
        assertFalse(n.wasTold(RecordingProblem.LOCATION_OFF, "2026-12-29"), "another problem")
        n.told(RecordingProblem.LOCATION_OFF, "2026-12-29")

        val again = ProblemNotices(saved) { saved = it }
        assertTrue(again.wasTold(RecordingProblem.BATTERY_SAVER, "2026-12-29"), "the app was started again")
        assertTrue(again.wasTold(RecordingProblem.LOCATION_OFF, "2026-12-29"))
        assertFalse(again.wasTold(RecordingProblem.BATTERY_SAVER, "2026-12-30"), "the next day")
        again.told(RecordingProblem.LOCATION_ROUGH, "2026-12-30")
        assertFalse(again.wasTold(RecordingProblem.BATTERY_SAVER, "2026-12-30"))
    }
}
