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
import app.pistio.core.community.closedToday
import app.pistio.core.live.LiveBoard
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import app.pistio.core.guidance.VoiceGuide
import app.pistio.core.importing.TrackImporter
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.MeetUpPlan
import app.pistio.core.routing.MeetUpPlanner
import app.pistio.core.routing.Participant
import app.pistio.core.routing.Route
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.voice.VoiceCommand
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.social.Alias
import app.pistio.core.social.AliasBook
import app.pistio.core.social.AliasScope

/**
 * Entry points with the defaults filled in. Objective-C/Swift export has no default arguments,
 * so the iOS app calls these instead of repeating the constants; the Android app may use them too.
 */
object PistioCore {
    val emptyStats: SkiDayStats = SkiDayStats()

    val difficulties: List<PisteDifficulty> = PisteDifficulty.entries

    /** Stats and current activity of a recording in progress. */
    data class LiveAnalysis(
        val stats: SkiDayStats,
        /** What the skier is doing now ([state]), or STOPPED while that isn't known yet. */
        val activity: ActivityKind,
        /** Skiing / lift / stopped stretches so far: today's track on the map. */
        val segments: List<app.pistio.core.activity.ActivitySegment> = emptyList(),
        val runs: List<app.pistio.core.activity.RunSummary> = emptyList(),
        /** The live state (see LiveActivityDetector); null until there's enough data ("Starting…"). */
        val state: ActivityKind? = null,
        /** Today's runs and lift rides, oldest first: the drawer's "Today" list (see DayTimeline). */
        val timeline: List<app.pistio.core.activity.TimelineItem> = emptyList(),
        /** [state] and whether its change is decisive: what the apps offer their [liveStateHold]. */
        val verdict: app.pistio.core.activity.LiveActivityDetector.Verdict = app.pistio.core.activity.LiveActivityDetector.Verdict(state),
    )

    fun analyse(points: List<TrackPoint>): LiveAnalysis = analyseLive(points, null, null, points.lastOrNull()?.time ?: 0.0)

    /**
     * [analyse] plus the live state at [now] (epoch s): the last ~30 s decide (a climb is a lift at once), [map]
     * adds lift lines, [previous] carries the state over stretches with too few fixes (a fresh relaunch), and no
     * fixes for a while (the phone reports one every few metres) means standing still.
     */
    fun analyseLive(points: List<TrackPoint>, map: ResortMap?, previous: ActivityKind?, now: Double): LiveAnalysis {
        val segmenter = ActivitySegmenter()
        val segments = segmenter.segment(points)
        val verdict = app.pistio.core.activity.LiveActivityDetector.verdict(points, segments, map, previous, now)
        val state = verdict.state
        val runs = StatsCalculator.runs(points, segments, segmenter)
        return LiveAnalysis(
            StatsCalculator.compute(points, segments, segmenter),
            state ?: ActivityKind.STOPPED,
            segments,
            runs,
            state,
            app.pistio.core.activity.DayTimeline.build(points, segments, runs, map),
            verdict,
        )
    }

    /**
     * Just the live state at [now], cheap: for the apps' clock tick while no fixes come in (standing still sends
     * none), so "Skiing" or "On a lift" never sticks after the skier stops.
     */
    fun liveState(points: List<TrackPoint>, map: ResortMap?, previous: ActivityKind?, now: Double): ActivityKind? =
        app.pistio.core.activity.LiveActivityDetector.classify(points, emptyList(), map, previous, now)

    /** [liveState] with whether its change is decisive, for a [liveStateHold]. */
    fun liveVerdict(points: List<TrackPoint>, map: ResortMap?, previous: ActivityKind?, now: Double): app.pistio.core.activity.LiveActivityDetector.Verdict =
        app.pistio.core.activity.LiveActivityDetector.verdict(points, emptyList(), map, previous, now)

    /**
     * The live state as shown: a new state holds for about 50 s first, except boarding a lift and getting off at
     * its top (see LiveStateHold). One per recording; the detector's `previous` is its [LiveStateHold.raw].
     */
    fun liveStateHold(): app.pistio.core.activity.LiveStateHold = app.pistio.core.activity.LiveStateHold()

    fun recordedDay(points: List<TrackPoint>): SkiDay =
        SkiDay.create(name = null, source = TrackSource.RECORDED, originalFileName = null, points = points)

    /** A finished day with its lift queues measured on [map] (unchanged without a map, or away from it). */
    fun withLiftQueues(day: SkiDay, map: ResortMap?): SkiDay = map?.let { day.withLiftQueues(it) } ?: day

    fun liveQueueWatcher(): app.pistio.core.activity.LiveQueueWatcher = app.pistio.core.activity.LiveQueueWatcher()

    /** "Typical queue now" for a lift, from recent measured waits and reports; null when nobody said anything lately. */
    fun queueEstimate(contributions: List<Contribution>, liftId: String, now: Double): app.pistio.core.community.QueueEstimate? =
        app.pistio.core.community.QueueTimes.estimate(contributions, liftId, now)

    /** One-tap live reports, in the order of the report grid. */
    val liveReportKinds: List<ContributionKind> = ContributionKind.liveReports

    /** Active live reports near [at] (anywhere in the resort when null), nearest first. */
    fun liveReportsNearby(contributions: List<Contribution>, resortId: String?, at: app.pistio.core.Coordinate?, now: Double): List<Contribution> =
        app.pistio.core.community.LiveReports.nearby(contributions, resortId, at, now)

    /** My own GPS puts me at [map]'s resort, so I may report and vote there. */
    fun liveReportOnSite(map: ResortMap?, at: app.pistio.core.Coordinate?, fixTime: Double, now: Double): Boolean =
        app.pistio.core.community.LiveReports.onSite(map, at, fixTime, now)

    /** The lift or slope a one-tap report at [at] is about, if the skier is on one. */
    fun liveReportPin(map: ResortMap, at: app.pistio.core.Coordinate): app.pistio.core.map.MapWay? =
        app.pistio.core.community.LiveReports.pin(map, at)

    /** What else a report at [at] could be about than [chosen]. */
    fun liveReportOthers(map: ResortMap, at: app.pistio.core.Coordinate, chosen: app.pistio.core.map.MapWay?): List<app.pistio.core.map.MapWay> =
        app.pistio.core.community.LiveReports.others(map, at, chosen)

    fun trackImporter(): TrackImporter = TrackImporter()

    /** Builds the routing graph from an Overpass JSON response, with what screens need of it worked out: never on the main thread. */
    @Throws(Exception::class)
    fun buildMap(id: String, name: String, overpassJson: String, skiAreas: app.pistio.core.map.SkiAreaCatalog): ResortMap =
        OsmImporter.build(id, name, overpassJson, skiAreas = skiAreas).prepared()

    /** The resort map with verified community corrections applied. */
    fun applyCorrections(map: ResortMap, contributions: List<Contribution>, now: Double): ResortMap =
        map.applying(contributions, now)

    /** The slopes and lifts drawn as closed today ([app.pistio.core.community.closedToday]). */
    fun closedToday(map: ResortMap, contributions: List<Contribution>, now: Double, board: LiveBoard?): Set<String> = map.closedToday(contributions, now, board)

    /** Screenshots only: some slopes and lifts to draw as closed today. */
    fun demoClosed(map: ResortMap): Set<String> =
        map.ways.values.filter { it.isNamed && it.type != WayType.CONNECTOR }.groupBy { it.isLift to it.name }.values
            .sortedBy { it.first().id }.filterIndexed { i, _ -> i % 4 == 0 }.flatten().mapTo(mutableSetOf()) { it.id }

    /** Screenshots only: a server answer in which the resort of [map] says what's open, with one of each status. */
    fun demoBoard(map: ResortMap, now: Double): String {
        val named = map.ways.values.filter { it.isNamed && it.type != WayType.CONNECTOR && !it.closedForGood }
            .groupBy { it.isLift to Speech.EN.shortName(it) }.values.sortedBy { it.first().id }
        val said = listOf("open", "open", "closed", "open", "hold", "scheduled", "open", "unknown")
        val items = named.mapIndexed { i, pieces ->
            // By its name, so that a slope added to the map doesn't change what the others say in the pictures.
            val s = said[Speech.EN.shortName(pieces.first()).sumOf { it.code } % said.size]
            buildJsonObject {
                put("id", "demo-$i"); put("name", Speech.EN.shortName(pieces.first())); put("kind", if (pieces.first().isLift) "lift" else "slope"); put("status", s)
                put("ways", JsonArray(pieces.map { JsonPrimitive(it.id) }))
                if (s == "closed" || s == "hold") put("closedUntil", now + 3 * 3600)
            }
        }
        return buildJsonObject {
            put("area", map.id); put("now", now); put("read", true)
            put("status", buildJsonObject { put("updatedAt", now - 12 * 60); put("checkedAt", now - 5 * 60); put("items", JsonArray(items)) })
        }.toString()
    }

    /** Routing conditions for now on [map], with its lifts' hours, what the resort says ([board]) and fresh community reports folded in. */
    fun conditions(now: Double, map: ResortMap?, contributions: List<Contribution>, board: LiveBoard?): RoutingConditions =
        RoutingConditions(now = now, liftHours = map?.let { app.pistio.core.routing.LiftHours.today(it, now, board) },
            board = board?.takeIf { it.area == map?.id }).applying(contributions)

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

    fun voiceGuide(route: Route, map: ResortMap, destinationName: String, speech: Speech): VoiceGuide =
        VoiceGuide.create(route, map, destinationName, speech)

    fun parseVoice(text: String, map: ResortMap?): VoiceCommand = VoiceCommands.parse(text, map)

    fun parseVoice(text: String, map: ResortMap?, speech: Speech): VoiceCommand = VoiceCommands.parse(text, map, speech)

    /** [friends]: the names "where's Ana?" can be about. */
    fun parseVoice(text: String, map: ResortMap?, speech: Speech, friends: List<String>): VoiceCommand = VoiceCommands.parse(text, map, speech, friends)

    /**
     * How to talk to this skier: [langTag] is a setting ("en", "ro") or the phone's language
     * ("ro-RO"); nicknames are theirs plus those of the groups they're in.
     */
    fun speech(langTag: String?, aliases: List<Alias>, me: String, groupIds: List<String>): Speech =
        Speech(Lang.fromTag(langTag), AliasBook(aliases, me, groupIds))

    fun alias(resortId: String, wayId: String, phrase: String, scope: AliasScope, groupId: String?, ownerId: String, ownerName: String?, now: Double): Alias =
        Alias(kotlin.uuid.Uuid.random().toString(), resortId, wayId, AliasBook.tidy(phrase), scope,
            if (scope == AliasScope.GROUP) groupId else null, ownerId, ownerName, now)

    /** Adds a nickname, replacing the same phrase for the same owner/group in this resort. */
    fun addAlias(list: List<Alias>, alias: Alias): List<Alias> =
        list.filterNot {
            it.resortId == alias.resortId && it.scope == alias.scope && it.ownerId == alias.ownerId && it.groupId == alias.groupId &&
                AliasBook.normalise(it.phrase) == AliasBook.normalise(alias.phrase)
        } + alias

    fun regroup(router: app.pistio.core.routing.Router, meetingPoint: app.pistio.core.Coordinate, meetingName: String, startedAt: Double, speech: Speech) =
        app.pistio.core.group.Regroup(router, meetingPoint, meetingName, startedAt, speech)

    fun account(idToken: String, now: Double) = app.pistio.core.account.GoogleIdToken.account(idToken, now)
}
