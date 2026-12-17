package app.pistio.android

import app.pistio.core.activity.ActivityKind
import android.app.Application
import app.pistio.android.data.AccountRepository
import app.pistio.android.data.ContributionRepository
import app.pistio.android.data.DemoFriendsService
import app.pistio.android.data.ImportRepository
import app.pistio.android.data.LiveLocationService
import app.pistio.android.data.LocationTracker
import app.pistio.android.data.LogbookRepository
import app.pistio.android.data.PresenceManager
import app.pistio.core.social.Sighting
import app.pistio.core.social.Crew
import app.pistio.android.data.NearbyAnnouncer
import app.pistio.android.data.ProblemRepository
import app.pistio.android.data.AutoResort
import app.pistio.android.data.ResortRepository
import app.pistio.android.data.Settings
import app.pistio.android.data.SocialRepository
import app.pistio.android.data.PistioServer
import app.pistio.android.data.ServerFriendsService
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.social.AliasScope
import app.pistio.core.voice.VoiceCommands
import kotlinx.coroutines.launch
import app.pistio.android.group.RegroupController
import app.pistio.android.voice.HeadsetButton
import app.pistio.android.voice.VoiceInput
import app.pistio.android.voice.VoiceOutput
import app.pistio.android.watch.WatchBridge
import app.pistio.core.PistioCore
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.community.applying
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import app.pistio.core.community.Contribution
import app.pistio.core.activity.LiftQueue
import app.pistio.core.activity.LiveQueueWatcher
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import org.osmdroid.config.Configuration

/** Holds the app-wide singletons (a tiny manual DI container). */
class PistioApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // OSM tile servers require an identifying user agent.
        Configuration.getInstance().userAgentValue = "Pistio-Android/${BuildConfigShim.VERSION}"
        Configuration.getInstance().osmdroidBasePath = cacheDir.resolve("osmdroid")
        Configuration.getInstance().osmdroidTileCache = cacheDir.resolve("osmdroid/tiles")
        container = AppContainer(this)
        runCatching { container.presence.refresh() }
    }
}

class AppContainer(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = Settings(app)
    val tracker = LocationTracker(app, scope)
    val logbook = LogbookRepository(app.filesDir, scope)
    val resorts = ResortRepository(app, scope)
    val contributions = ContributionRepository(app.filesDir, scope)
    val importer = ImportRepository(app, logbook, scope)
    val account = AccountRepository(app)
    /** The friends server: invites, friendships and live locations. */
    val server = PistioServer(app).also { account.server = it }
    val friends = ServerFriendsService(
        server, scope, DemoFriendsService { account.isGuest }, isGuest = { account.isGuest },
        sharing = { settings.current.shareLiveLocation }, recording = { tracker.state.value.isRecording },
        currentWay = { navigator.currentWay()?.displayName },
        battery = { (app.getSystemService(android.content.Context.BATTERY_SERVICE) as? android.os.BatteryManager)
            ?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } },
        currentArea = { mapState.value?.first?.id },
    )
    val presence = PresenceManager(app)
    val autoResort = AutoResort(resorts, scope, app.filesDir)
    val problems = ProblemRepository(app.filesDir, scope)
    private val queueWatcher = LiveQueueWatcher()
    /** The last lift queue measured today, for the live panel. */
    val lastQueue = MutableStateFlow<LiftQueue?>(null)

    /** Resort map with verified community corrections applied, plus its router. */
    val mapState: StateFlow<Pair<ResortMap, Router>?> =
        combine(resorts.current, contributions.all) { base, all ->
            base?.let {
                val m = it.applying(all.filter { c -> c.resortId == it.id }, Time.now())
                m to Router(m)
            }
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)

    /** Google account id once signed in (the only sign-in method). */
    val userId: String get() = account.account.value?.userId ?: "device:${settings.deviceId}"

    /** Routing conditions with fresh community reports for the current resort. */
    fun conditions(): RoutingConditions =
        RoutingConditions(Time.now(), liftsCloseAt = settings.current.liftsCloseToday())
            .applying(contributions.forResort(mapState.value?.first?.id))

    val social = SocialRepository(app.filesDir, server, scope)

    /**
     * Makes sure this phone has a friends-server session (trading a Google ID token for one), then
     * syncs friends. Without [activity] it only uses a token from a sign-in that just happened.
     */
    suspend fun connectServer(activity: android.app.Activity?) {
        val a = account.account.value ?: return
        if (account.isGuest) return
        if (!server.hasSession) {
            val token = account.idToken ?: activity?.let { account.silentIdToken(it) } ?: return
            if (!server.signIn(token, settings.current.displayName.takeIf { it != "Me" } ?: a.firstName)) return
        }
        social.sync(settings.current.displayName.takeIf { it != "Me" })
    }

    /** How Pistio talks to this skier: their language and their (and their groups') nicknames. */
    fun speech(): Speech = PistioCore.speech(settings.current.languageTag(), social.aliases.value, userId, social.activeGroupIds())

    val voiceOutput = VoiceOutput(app)
    val nearby = NearbyAnnouncer(app) { voiceOutput.speak(it) }

    /** Friends I'm on a trip with; empty when there's no trip (then everyone counts). */
    fun crewIds(): Set<String> = Crew.memberIds(social.graph.value, Time.now())
    private val voiceInput = VoiceInput(app)
    val navigator = Navigator(tracker, settings, voiceOutput, voiceInput, mapState, ::conditions, ::speech)
        .also { n -> n.recentDays = { logbook.days.value.sortedByDescending { it.start }.map { it.stats } } }
    val regroup = RegroupController(scope, tracker, friends, mapState, ::conditions, navigator, ::speech)
    val watch = WatchBridge(app, scope, navigator, tracker.state, account.account,
        mapState.map { it?.first?.name }.stateIn(scope, SharingStarted.Eagerly, null), regroup.summary, ::speech)

    /** Saves a nickname for [way] (or the lift/slope I'm on) and says what was understood. */
    fun teach(phrase: String, way: MapWay?, scope: AliasScope, groupId: String?): String {
        val s = speech()
        val target = way ?: navigator.currentWay()
        val map = mapState.value?.first
        if (target != null && map != null) {
            social.addAlias(map.id, target.id, phrase, scope, groupId, userId, settings.current.displayName)
        }
        return VoiceCommands.taught(phrase, target, scope, s)
    }

    private val context: android.content.Context = app

    /** Pull to refresh on Friends: makes sure there's a server session, then syncs friends. */
    suspend fun refreshFriends(activity: android.app.Activity?) = connectServer(activity)

    /** "Daniel accepted your invite": the inviter hears about it without opening Friends. */
    private fun announceNewFriends(fresh: List<app.pistio.core.social.Friend>) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val sp = speech()
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(android.app.NotificationChannel("new-friends",
                sp.t("New friends", "Prieteni noi"), android.app.NotificationManager.IMPORTANCE_DEFAULT))
        }
        val names = fresh.map { it.name.substringBefore(' ') }
        val text = if (names.size == 1) sp.t("${names[0]} accepted your invite. You can see each other on the map.",
                "${names[0]} ți-a acceptat invitația. Vă vedeți acum pe hartă.")
            else sp.t("${names.joinToString(", ")} accepted your invites.", "${names.joinToString(", ")} ți-au acceptat invitațiile.")
        val open = android.app.PendingIntent.getActivity(context, 21,
            android.content.Intent(context, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        nm.notify(("new-friend-" + fresh.joinToString { it.id }).hashCode(),
            androidx.core.app.NotificationCompat.Builder(context, "new-friends")
                .setSmallIcon(R.drawable.ic_stat_ski)
                .setContentTitle(sp.t("New friend on Pistio", "Prieten nou pe Pistio")).setContentText(text)
                .setContentIntent(open).setAutoCancel(true)
                .setCategory(androidx.core.app.NotificationCompat.CATEGORY_SOCIAL)
                // Quiet while skiing: it lands silently, no sound, no voice.
                .setSilent(tracker.state.value.isRecording)
                .build())
    }

    init {
        social.onNewFriends = ::announceNewFriends
        // While the app is open, pick up friends who just accepted an invite.
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(20_000)
                if (friends.foreground) runCatching { connectServer(null) }
            }
        }
        voiceInput.languageTag = { settings.current.languageTag() }
        voiceOutput.languageTag = settings.current.languageTag()
        scope.launch { settings.state.collect { voiceOutput.languageTag = it.languageTag() } }
        navigator.onTeach = { cmd ->
            // A group nickname goes to the group I'm skiing with (the most recent active one).
            val group = social.graph.value.activeGroups(Time.now()).maxByOrNull { it.createdAt }
            val scope = if (cmd.aliasScope == AliasScope.GROUP && group == null) AliasScope.PERSONAL else cmd.aliasScope
            teach(cmd.aliasPhrase.orEmpty(), cmd.way, scope, group?.id)
        }
        // Where you ski is where you are.
        scope.launch {
            tracker.state.collect { s -> s.lastPoint?.let { autoResort.onLocation(it.coordinate) } }
        }
        // "George is nearby" whenever friends' positions or mine change.
        scope.launch {
            combine(friends.friends, tracker.state) { f, s -> f to s }.collect { (f, s) ->
                val me = s.lastPoint?.coordinate
                val box = mapState.value?.first?.boundingBox
                val active = s.isRecording || (me != null && box != null && box.contains(me))
                val known = social.graph.value.friends.map { it.id }.toSet()
                val sightings = f.filter { it.id in known && !it.sharingPaused }
                    .map { Sighting(it.id, it.name, it.position, it.updatedAt, it.currentWay) }
                nearby.check(me, sightings, active, s.activity == ActivityKind.SKIING, speech())
            }
        }
        tracker.onDayFinished = { day ->
            presence.cancelNotification()
            val map = mapState.value?.first
            scope.launch {
                logbook.add(listOf(withContext(Dispatchers.Default) { PistioCore.withLiftQueues(day, map) }))
            }
        }
        scope.launch { tracker.state.map { it.startedAt }.distinctUntilChanged().collect { lastQueue.value = null } }
        // Lift queues, measured while recording and shared as soon as the ride after them is recognised.
        scope.launch {
            tracker.state.map { it.liveStats }.distinctUntilChanged().collect {
                val map = mapState.value?.first ?: return@collect
                // A demo morning is made up: nothing from it is measured or shared.
                if (!tracker.state.value.isRecording || tracker.state.value.demo) return@collect
                val points = tracker.recordedPoints()
                val fresh = withContext(Dispatchers.Default) { queueWatcher.update(points, map) }
                for (q in fresh) {
                    contributions.submit(Contribution.queueTime(q, map.id, userId, tracker.state.value.lastPoint?.horizontalAccuracy))
                    lastQueue.value = q
                }
            }
        }
        navigator.attachHeadset(HeadsetButton(app) { navigator.promptAndListen() })
        // Voice usage per month: how many requests the on-device parser handled, and how many
        // would have needed the (future, paid) cloud assistant. See docs/voice-costs.md.
        val usagePrefs = app.getSharedPreferences("assistant", android.content.Context.MODE_PRIVATE)
        navigator.onVoiceParsed = { cmd ->
            val old = usagePrefs.getString("usage", null)?.let { runCatching { PistioJson.decodeUsage(it) }.getOrNull() }
            val month = java.time.YearMonth.now().toString()
            usagePrefs.edit().putString("usage", PistioJson.encodeUsage(PistioCore.recordVoiceUsage(old, cmd, month))).apply()
        }
    }
}

internal object BuildConfigShim { const val VERSION = "0.1.0" }
