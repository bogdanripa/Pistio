package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.ActivitySegmenter
import app.pistio.core.activity.DaySummary
import app.pistio.core.activity.Logbook
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.SkiDayStats
import app.pistio.core.activity.StatsCalculator
import app.pistio.core.activity.TrackSource
import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionBook
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.applying
import app.pistio.core.guidance.VoiceGuide
import app.pistio.core.importing.TrackImporter
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.MeetUpPlan
import app.pistio.core.routing.MeetUpPlanner
import app.pistio.core.routing.Participant
import app.pistio.core.routing.Route
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.voice.VoiceCommand
import app.pistio.core.voice.VoiceCommands

/**
 * Entry points with the defaults filled in. Objective-C/Swift export has no default arguments,
 * so the iOS app calls these instead of repeating the constants; the Android app may use them too.
 */
object PistioCore {
    val emptyStats: SkiDayStats = SkiDayStats()

    val difficulties: List<PisteDifficulty> = PisteDifficulty.entries

    /** Stats and current activity of a recording in progress. */
    data class LiveAnalysis(val stats: SkiDayStats, val activity: ActivityKind)

    fun analyse(points: List<TrackPoint>): LiveAnalysis {
        val segmenter = ActivitySegmenter()
        val segments = segmenter.segment(points)
        return LiveAnalysis(
            StatsCalculator.compute(points, segments, segmenter),
            segments.lastOrNull()?.kind ?: ActivityKind.STOPPED,
        )
    }

    fun recordedDay(points: List<TrackPoint>): SkiDay =
        SkiDay.create(name = null, source = TrackSource.RECORDED, originalFileName = null, points = points)

    fun trackImporter(): TrackImporter = TrackImporter()

    /** Builds the routing graph from an Overpass JSON response. */
    @Throws(Exception::class)
    fun buildMap(id: String, name: String, overpassJson: String): ResortMap =
        OsmImporter.build(id, name, overpassJson)

    /** The resort map with verified community corrections applied. */
    fun applyCorrections(map: ResortMap, contributions: List<Contribution>, now: Double): ResortMap =
        map.applying(contributions, now)

    /** Routing conditions for now, with lift closing time and fresh community reports folded in. */
    fun conditions(now: Double, liftsCloseAt: Double?, contributions: List<Contribution>): RoutingConditions =
        RoutingConditions(now = now, liftsCloseAt = liftsCloseAt).applying(contributions)

    fun recommend(planner: MeetUpPlanner, group: List<Participant>): List<MeetUpPlan> = planner.recommend(group)

    fun seasons(days: List<DaySummary>): List<Logbook.Season> = Logbook.seasons(days)

    fun season(day: DaySummary): String = day.season()

    fun contributionBook(initial: List<Contribution>): ContributionBook = ContributionBook(initial)

    /**
     * Looks a kind up by its Kotlin name ("NAME", "LONG_QUEUE"). `ContributionKind.NAME` clashes
     * with the enum's own `name` property in Objective-C, so Swift uses this instead.
     */
    fun contributionKind(name: String): ContributionKind = ContributionKind.valueOf(name)

    fun voiceGuide(route: Route, map: ResortMap, destinationName: String): VoiceGuide =
        VoiceGuide.create(route, map, destinationName)

    fun parseVoice(text: String, map: ResortMap?): VoiceCommand = VoiceCommands.parse(text, map)

    /** Counts a voice request against this month's usage (no cloud assistant yet: plan is LOCAL_ONLY). */
    fun recordVoiceUsage(usage: app.pistio.core.assistant.AssistantUsage?, command: VoiceCommand, month: String): app.pistio.core.assistant.AssistantUsage {
        val u = usage ?: app.pistio.core.assistant.AssistantUsage(month)
        val route = app.pistio.core.assistant.AssistantPolicy.route(command, app.pistio.core.assistant.AssistantPlan.LOCAL_ONLY, u, online = true)
        return app.pistio.core.assistant.AssistantPolicy.record(u, month, route)
    }

    fun account(idToken: String, now: Double) = app.pistio.core.account.GoogleIdToken.account(idToken, now)
}
