package app.pistio.android.data

import android.content.Context
import app.pistio.android.Diag
import app.pistio.core.Coordinate
import app.pistio.core.map.ResortInfo

/**
 * Where a new skier is, told to Pistio's team once: the town or ski area, never the exact spot (the page "How do you
 * ski?" says so). Owed once that page is answered on a new account; the first fix from then on pays it.
 * [user]: the account on this phone, null for guests.
 */
class FirstPlace(context: Context, private val server: PistioServer, private val user: () -> String?, private val areaAt: (Coordinate) -> ResortInfo?) {
    private val prefs = context.getSharedPreferences("first_place", Context.MODE_PRIVATE)
    private var owedBy: String? = prefs.getString("for", null)
    private var triedAt = 0L

    /** Call it before the name is confirmed: [hasName], an account that exists has its name already. */
    fun owe(hasName: Boolean) { if (!hasName) user()?.let(::keep) }

    suspend fun at(c: Coordinate) {
        val now = System.currentTimeMillis()
        if (owedBy == null || owedBy != user() || !server.hasSession || now - triedAt < 5 * 60_000) return
        triedAt = now
        val area = areaAt(c)?.id
        try { server.setFirstPlace(c, area) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return } // the next fix, five minutes on
        keep(null)
        Diag.log("onboarding", "first_place_sent", mapOf("at_area" to (area != null)))
    }

    private fun keep(who: String?) { owedBy = who; prefs.edit().putString("for", who).apply() }
}
