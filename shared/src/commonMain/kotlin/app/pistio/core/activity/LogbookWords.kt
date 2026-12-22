package app.pistio.core.activity

import app.pistio.core.i18n.Speech

/** The Logbook's words, once for both apps. */
object LogbookWords {
    fun title(sp: Speech) = sp.t("Logbook", "Jurnal")

    /** "1 day on snow", "12 days on snow"; Romanian says "20 de zile" from twenty up. */
    fun daysOnSnow(n: Int, sp: Speech) = sp.t(if (n == 1) "1 day on snow" else "$n days on snow", "${days(n, sp)} pe zăpadă")
    fun days(n: Int, sp: Speech) = sp.t(if (n == 1) "1 day" else "$n days", if (n == 1) "1 zi" else "${count(n)} zile")
    fun runs(n: Int, sp: Speech) = sp.t(if (n == 1) "1 run" else "$n runs", if (n == 1) "1 coborâre" else "${count(n)} coborâri")
    private fun count(n: Int) = if (n != 0 && (n % 100 == 0 || n % 100 >= 20)) "$n de" else "$n"

    fun vertical(sp: Speech) = sp.t("Vertical", "Diferență")
    fun runsLabel(sp: Speech) = sp.t("Runs", "Coborâri")
    fun topSpeed(sp: Speech) = sp.t("Top speed", "Viteză max")

    /** "2025/26 · 4 days · 12.3 km vertical". */
    fun season(label: String, days: Int, vertical: Double, sp: Speech) =
        "$label · ${days(days, sp)} · " + down(vertical, sp)

    /** Under a day's name: "14 runs · 32.1 km · 6.2 km vertical · 12 min in queues". */
    fun day(d: DaySummary, sp: Speech): String = listOfNotNull(runs(d.stats.runs, sp), DayInsights.distance(d.stats.downhillDistance, sp),
        down(d.stats.verticalDescent, sp),
        if (d.queueTime >= 60) DayInsights.duration(d.queueTime).let { sp.t("$it in queues", "$it la coadă") } else null).joinToString(" · ")

    private fun down(m: Double, sp: Speech) = DayInsights.distance(m, sp).let { sp.t("$it vertical", "$it diferență") }

    // Nothing here yet.
    fun emptyTitle(sp: Speech) = sp.t("Your first day goes here", "Aici vine prima ta zi")
    /** [here]: at a ski area, so START is one tap away. */
    fun emptyText(here: Boolean, sp: Speech) = if (here)
        sp.t("Press START and ski. Your runs, lifts and top speed land here by themselves.",
            "Apasă START și dă-i drumul. Coborârile, lifturile și viteza maximă ajung singure aici.")
        else sp.t("At the slopes, press START and ski. Until then, pick where you're going next.",
            "Pe pârtie, apasă START și dă-i drumul. Până atunci, alege unde mergi data viitoare.")
    fun goToStart(sp: Speech) = sp.t("Go to START", "Hai la START")
    fun explore(sp: Speech) = sp.t("Explore resorts", "Explorează stațiuni")
    fun importPast(sp: Speech) = sp.t("Import past days", "Importă zile vechi")

    // The menu.
    fun more(sp: Speech) = sp.t("More", "Mai mult")
    fun importTracks(sp: Speech) = sp.t("Import tracks", "Importă trasee")
    fun exportAll(sp: Speech) = sp.t("Export all as GPX", "Exportă tot ca GPX")
    fun recalculate(sp: Speech) = sp.t("Recalculate statistics", "Recalculează statisticile")
    fun exported(n: Int, sp: Speech) = sp.t("Exported ${days(n, sp)} as GPX", "Am exportat ${days(n, sp)} ca GPX")
    fun shareExport(sp: Speech) = sp.t("Share export", "Trimite exportul")

    // Importing.
    fun importTitle(sp: Speech) = sp.t("Import history", "Importă istoricul")
    fun chooseFiles(sp: Speech) = sp.t("Choose files", "Alege fișiere")
    fun chooseFolder(sp: Speech) = sp.t("Choose a folder", "Alege un folder")
    fun importHelp(sp: Speech) = sp.t("Works with Ski Tracks .skiz files and .gpx files with times, hundreds at once. Dates and tracks stay as they " +
        "were, and importing the same file twice is safe. From Ski Tracks: export your backup, unzip it, then choose the folder.",
        "Merge cu fișiere Ski Tracks .skiz și .gpx cu ore, sute odată. Datele și traseele rămân cum erau, iar același fișier importat de două " +
        "ori nu strică nimic. Din Ski Tracks: exportă backupul, dezarhivează-l, apoi alege folderul.")
    fun importing(done: Int, total: Int, sp: Speech) = sp.t("Importing $done of $total…", "Import $done din $total…")
    fun imported(days: Int, duplicates: Int, failed: Int, sp: Speech) =
        sp.t("${days(days, sp)} imported · $duplicates already here · $failed failed", "${days(days, sp)} importate · $duplicates deja aici · $failed cu probleme")
    fun already(sp: Speech) = sp.t("Already imported", "Deja importat")
    fun unreadable(sp: Speech) = sp.t("Could not read file", "Nu pot citi fișierul")
    fun retryFailed(sp: Speech) = sp.t("Retry failed files", "Reîncearcă fișierele cu probleme")
    fun done(sp: Speech) = sp.t("Done", "Gata")

    /** The one thing on top of a day: its longest run. Real numbers only. */
    fun bestRun(sp: Speech) = sp.t("Longest run of the day", "Cea mai lungă coborâre")
    fun bestRunHint(sp: Speech) = sp.t("Shows it on the map", "O arată pe hartă")

    /** The nine numbers of a day, three to a row: label and what it is. */
    fun stat(s: DayStat, sp: Speech): String = when (s) {
        DayStat.DOWNHILL -> sp.t("Downhill", "Schiat")
        DayStat.VERTICAL -> vertical(sp)
        DayStat.TOP_SPEED -> topSpeed(sp)
        DayStat.RUNS -> runsLabel(sp)
        DayStat.LIFTS -> sp.t("Lifts", "Lifturi")
        DayStat.TYPICAL_SPEED -> sp.t("Typical speed", "Viteză tipică")
        DayStat.SKIING -> sp.t("Skiing", "Pe schiuri")
        DayStat.BREAKS -> sp.t("Breaks", "Pauze")
        DayStat.MAX_ALTITUDE -> sp.t("Max altitude", "Altitudine max")
    }
}

enum class DayStat { DOWNHILL, VERTICAL, TOP_SPEED, RUNS, LIFTS, TYPICAL_SPEED, SKIING, BREAKS, MAX_ALTITUDE }
