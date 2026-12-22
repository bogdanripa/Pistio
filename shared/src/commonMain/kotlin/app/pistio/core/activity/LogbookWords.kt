package app.pistio.core.activity

import app.pistio.core.i18n.Speech

/** The Logbook's words, once for both apps. */
object LogbookWords {
    fun title(sp: Speech) = sp.texts.logbook

    /** "1 day on snow", "12 days on snow"; Romanian says "20 de zile" from twenty up. */
    fun daysOnSnow(n: Int, sp: Speech) = sp.texts.daysOnSnow(n)
    fun days(n: Int, sp: Speech) = sp.texts.days(n)
    fun runs(n: Int, sp: Speech) = sp.texts.runsCount(n)

    fun vertical(sp: Speech) = sp.texts.vertical
    fun runsLabel(sp: Speech) = sp.texts.runs
    fun topSpeed(sp: Speech) = sp.texts.topSpeed

    /** "2025/26 · 4 days · 12.3 km vertical". */
    fun season(label: String, days: Int, vertical: Double, sp: Speech) =
        "$label · ${days(days, sp)} · " + down(vertical, sp)

    /** Under a day's name: "14 runs · 32.1 km · 6.2 km vertical · 12 min in queues". */
    fun day(d: DaySummary, sp: Speech): String = listOfNotNull(runs(d.stats.runs, sp), DayInsights.distance(d.stats.downhillDistance, sp),
        down(d.stats.verticalDescent, sp),
        if (d.queueTime >= 60) DayInsights.duration(d.queueTime).let { sp.texts.inQueues(it) } else null).joinToString(" · ")

    private fun down(m: Double, sp: Speech) = DayInsights.distance(m, sp).let { sp.texts.verticalWithN(it) }

    // Nothing here yet.
    fun emptyTitle(sp: Speech) = sp.texts.yourFirstDayGoesHere
    /** [here]: at a ski area, so START is one tap away. */
    fun emptyText(here: Boolean, sp: Speech) = if (here)
        sp.texts.pressStartAndSkiYour
        else sp.texts.atTheSlopesPressStart
    fun goToStart(sp: Speech) = sp.texts.goToStart
    fun explore(sp: Speech) = sp.texts.exploreResorts
    fun importPast(sp: Speech) = sp.texts.importPastDays

    // The menu.
    fun more(sp: Speech) = sp.texts.moreTab
    fun importTracks(sp: Speech) = sp.texts.importTracks
    fun exportAll(sp: Speech) = sp.texts.exportAllAsGpx
    fun recalculate(sp: Speech) = sp.texts.recalculateStatistics
    fun exported(n: Int, sp: Speech) = sp.texts.exportedAsGpx(days(n, sp))
    fun shareExport(sp: Speech) = sp.texts.shareExport

    // Importing.
    fun importTitle(sp: Speech) = sp.texts.importHistory
    fun chooseFiles(sp: Speech) = sp.texts.chooseFiles
    fun chooseFolder(sp: Speech) = sp.texts.chooseAFolder
    fun importHelp(sp: Speech) = sp.texts.worksWithSkiTracksSkiz
    fun importing(done: Int, total: Int, sp: Speech) = sp.texts.importingOf(done = done, total = total)
    fun imported(days: Int, duplicates: Int, failed: Int, sp: Speech) =
        sp.texts.importedAlreadyHereFailed(days = days(days, sp), duplicates = duplicates, failed = failed)
    fun already(sp: Speech) = sp.texts.alreadyImported
    fun unreadable(sp: Speech) = sp.texts.couldNotReadFile
    fun retryFailed(sp: Speech) = sp.texts.retryFailedFiles
    fun done(sp: Speech) = sp.texts.done

    /** The one thing on top of a day: its longest run. Real numbers only. */
    fun bestRun(sp: Speech) = sp.texts.longestRunOfTheDay
    fun bestRunHint(sp: Speech) = sp.texts.showsItOnTheMap

    /** The nine numbers of a day, three to a row: label and what it is. */
    fun stat(s: DayStat, sp: Speech): String = when (s) {
        DayStat.DOWNHILL -> sp.texts.downhill
        DayStat.VERTICAL -> vertical(sp)
        DayStat.TOP_SPEED -> topSpeed(sp)
        DayStat.RUNS -> runsLabel(sp)
        DayStat.LIFTS -> sp.texts.lifts
        DayStat.TYPICAL_SPEED -> sp.texts.typicalSpeed
        DayStat.SKIING -> sp.texts.timeOnSkis
        DayStat.BREAKS -> sp.texts.breaks
        DayStat.MAX_ALTITUDE -> sp.texts.maxAltitude
    }
}

enum class DayStat { DOWNHILL, VERTICAL, TOP_SPEED, RUNS, LIFTS, TYPICAL_SPEED, SKIING, BREAKS, MAX_ALTITUDE }
