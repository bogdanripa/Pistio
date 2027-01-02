package app.pistio.android

import app.pistio.android.data.FirstPlace
import app.pistio.android.data.AppLanguage
import app.pistio.core.conditions.ConditionsAsk
import app.pistio.core.group.FriendFix
import app.pistio.core.i18n.Lang
import app.pistio.core.account.DisplayName
import app.pistio.core.social.LiveSharing
import app.pistio.android.data.StayReporter
import app.pistio.core.presence.Stays
import app.pistio.core.presence.stayArea
import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.LiveStatus
import android.app.Application
import app.pistio.android.data.AccountRepository
import app.pistio.android.data.AppUpdate
import app.pistio.android.data.Channels
import app.pistio.android.data.ContributionRepository
import app.pistio.android.data.ConditionsRepository
import app.pistio.android.data.EventsRepository
import app.pistio.android.data.NotificationSettingsRepository
import app.pistio.android.data.SkiAreas
import app.pistio.android.data.DemoFriendsService
import app.pistio.android.data.DemoSwitch
import app.pistio.android.data.Friend
import app.pistio.android.data.Ability
import app.pistio.android.data.ImportRepository
import app.pistio.android.data.LiveBoards
import app.pistio.android.data.LocationTracker
import app.pistio.android.data.LogbookRepository
import app.pistio.android.data.PresenceManager
import app.pistio.android.data.FriendNudgeManager
import app.pistio.android.data.PushRegistrar
import app.pistio.android.data.QuickMessageRepository
import app.pistio.core.social.Sighting
import app.pistio.core.social.SkiMode
import app.pistio.android.data.NearbyAnnouncer
import app.pistio.android.data.ProblemRepository
import app.pistio.android.data.AutoResort
import app.pistio.android.data.ResortRepository
import app.pistio.android.data.Settings
import app.pistio.android.data.SocialRepository
import app.pistio.android.data.PistioServer
import app.pistio.android.data.ServerFriendsService
import app.pistio.android.data.MeetUpController
import app.pistio.android.data.RideShareController
import app.pistio.android.data.DebugShare
import app.pistio.core.social.RideShares
import app.pistio.core.social.SharePerson
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.social.AliasScope
import app.pistio.core.voice.VoiceCommands
import kotlinx.coroutines.launch
import app.pistio.core.net.Backoff
import app.pistio.android.group.RegroupController
import app.pistio.android.voice.HeadsetButton
import app.pistio.android.voice.VoiceInput
import app.pistio.android.voice.VoiceOutput
import app.pistio.android.watch.WatchBridge
import app.pistio.core.PistioCore
import app.pistio.core.Time
import app.pistio.core.social.SocialPoll
import app.pistio.core.community.applying
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.LiftHours
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.routing.PaceBook
import app.pistio.core.routing.PaceReference
import app.pistio.core.routing.PaceSync
import app.pistio.core.telemetry.Telemetry
import kotlinx.coroutines.flow.asStateFlow
import app.pistio.core.telemetry.withServerQueues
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
import app.pistio.core.community.ProblemReport
import app.pistio.core.activity.LiftQueue
import app.pistio.core.activity.LiveQueueWatcher
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import app.pistio.android.data.Connectivity
import app.pistio.android.data.TilePrefetch
import app.pistio.android.data.NewSlopesStore
import app.pistio.android.data.UploadStore
import app.pistio.android.data.DayBackupStore
import app.pistio.core.net.UploadQueue
import app.pistio.core.routing.RouteProgress
import app.pistio.core.social.HeadingTo

class AppContainer(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = Settings(app).also { AppLanguage.lang = Lang.fromTag(it.current.languageTag()) }
    val tracker = LocationTracker(app, scope)
    val logbook = LogbookRepository(app.filesDir, scope)
    val resorts = ResortRepository(app, scope)
    val contributions = ContributionRepository(app.filesDir, scope)
    val importer = ImportRepository(app, logbook, scope)
    val account = AccountRepository(app)
    /** The friends server: invites, friendships and live locations. */
    val server: PistioServer = PistioServer(app).also { account.server = it }.also { srv ->
        // The server forgot this phone's session (expired, or revoked by an account change elsewhere).
        // Polls have stopped already (no token). The store reviewer has no Google account behind the
        // session, so they see the sign-in screen again; so does a phone signed out from another one, once
        // no day is being recorded. Everyone else gets one quiet attempt to open a new session with the
        // Google token at hand (the next launch tries again with a silent one).
        var retried = false
        srv.onSessionLost = { elsewhere ->
            if (elsewhere) srv.signedOutElsewhere = true
            scope.launch {
                Diag.log("auth", "session_lost", mapOf("review" to account.isReview, "elsewhere" to elsewhere), "warn")
                when {
                    account.isReview -> account.signOut()
                    elsewhere -> connectServer(null)
                    !retried -> { retried = true; connectServer(null) }
                }
            }
        }
    }
    val friends: ServerFriendsService = ServerFriendsService(
        server, scope, DemoFriendsService { account.isGuest }, isGuest = { account.isGuest },
        sharing = { settings.current.shareLiveLocation }, recording = { tracker.state.value.isRecording },
        currentWay = { navigator.currentWay()?.displayName },
        battery = { (app.getSystemService(android.content.Context.BATTERY_SERVICE) as? android.os.BatteryManager)
            ?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } },
        charging = { (app.getSystemService(android.content.Context.BATTERY_SERVICE) as? android.os.BatteryManager)?.isCharging },
        areaAt = { c -> autoResort.areaAt(c) },
        prefs = app.getSharedPreferences("livePosition", android.content.Context.MODE_PRIVATE),
        dayStart = { tracker.state.value.takeIf { it.isRecording && !it.demo }?.startedAt },
        pausedAt = { tracker.state.value.takeIf { it.isRecording && it.isPaused && !it.demo }?.lastPoint },
        // Before my day starts: where I am now, so friends already skiing here show up (no extra fixes asked).
        here = {
            if (tracker.state.value.isRecording) null
            else runCatching { autoResort.hereInArea(presence.memory.last?.let { it.coordinate to it.time }) }.getOrNull()
        },
        heading = { headingTo() },
    )
    /** Uploads that wait for a connection (lift waits measured today): hourly, at Finish day, or at once when live. */
    val uploads = UploadStore(app, server, scope)
    /** What I did that the server should know: shown at once, sent when there's a signal. */
    val actions = UploadStore.actions(app, server, scope).also {
        it.before = { u -> if (u.kind == UploadQueue.KIND_HOW_IS_IT) friends.locateForReport() }
        it.onResult = ::actionWent
    }
    val newSlopes = NewSlopesStore(app, settings, uploads)
    /** Ski days backed up once a day, and brought back after sign-in. */
    val backup = DayBackupStore(app, server, logbook, scope,
        user = { account.account.value?.userId?.takeUnless { account.isGuest || account.isReview } },
        recording = { tracker.state.value.isRecording })
    /** The ski area's relief map, saved for offline on Wi-Fi (once per area). */
    val tiles = TilePrefetch(app)
    val presence = PresenceManager(app)
    val autoResort = AutoResort(resorts, scope, app.filesDir, { SkiAreas.catalog(app) }, { tracker.state.value.isRecording })
        .also { auto -> resorts.inUse = { tracker.state.value.isRecording || !auto.away.value && !auto.browsing.value } }
    val problems = ProblemRepository(app.filesDir, server, scope)
    val firstPlace = FirstPlace(app, server, user = { account.account.value?.userId?.takeUnless { account.isGuest } }, areaAt = { autoResort.areaAt(it) })
    /** Remembers across launches which waits it already shared, so a relaunch mid-day doesn't send them again. */
    private val queuePrefs = app.getSharedPreferences("queues", android.content.Context.MODE_PRIVATE)
    private val queueWatcher = LiveQueueWatcher().apply { restore(queuePrefs.getString("sent", null)) }
    /** The last lift queue measured today, for the live panel. */
    val lastQueue = MutableStateFlow<LiftQueue?>(null)
    /** Every lift queue measured today, for a tapped lift's "your rides today" ([app.pistio.core.routing.LiftWaitInfo]). */
    val todayQueues = MutableStateFlow<List<LiftQueue>>(emptyList())

    /** Resort map with verified community corrections applied, plus its router. */
    val mapState: StateFlow<Pair<ResortMap, Router>?> =
        combine(resorts.current, contributions.all.map { list -> list.filterNot { it.kind.isTemporary } }.distinctUntilChanged()) { base, all ->
            base?.let {
                val m = it.applying(all.filter { c -> c.resortId == it.id }, Time.now())
                m to Router(m).also { r -> r.speech = AppLanguage.speech }
            }
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)

    /** Which app a report to the team comes from. */
    val client = "android ${BuildConfigShim.VERSION}"
    private var drawnAt = 0.0

    private suspend fun syncReports() {
        resorts.current.value?.let { contributions.syncReports(it, { userId }, server, friends.foreground) }
    }

    /** What I just said about a slope or lift, without waiting for the next round. */
    fun sendReports() { scope.launch { syncReports() } }

    /** Google account id once signed in (the only sign-in method). */
    val userId: String get() = account.account.value?.userId ?: "device:${settings.deviceId}"

    /** Routing conditions with fresh community reports for the current resort. */
    fun conditions(): RoutingConditions =
        mapState.value?.first.let { m -> app.pistio.core.PistioCore.conditions(Time.now(), m, contributions.forResort(m?.id), boards.of(m?.id)) }
            .let { c -> liveWaits.value?.takeIf { it.first == mapState.value?.first?.id && Time.now() - it.third < 6 * 3600 }?.let { c.withServerQueues(it.second, Time.now()) } ?: c }

    /** Live lift waits from everyone at this ski area (area id, lift id → seconds, fetched at). */
    val liveWaits = MutableStateFlow<Triple<String, String, Double>?>(null)
    /** Kept on the phone too, so routing keeps the usual waits and ride times with no signal on the mountain. */
    private val waitsPrefs = app.getSharedPreferences("liveWaits", android.content.Context.MODE_PRIVATE)

    /** Where I'm navigating to, for friends who tap my icon: the destination and when I should be there. */
    fun headingTo(): HeadingTo? {
        val a = navigator.active.value ?: return null
        val map = mapState.value?.first ?: return null
        if (a.awaitingStart || a.previewArea != null || a.state == RouteProgress.State.ARRIVED) return null
        val at = map.nodes.getOrNull(a.route.destinationNode) ?: return null
        return HeadingTo(a.title, at.latitude, at.longitude,
            etaAt = a.remainingSeconds.takeIf { it > 0 }?.let { Time.now() + it })
    }

    private val pacePrefs = app.getSharedPreferences("pace", android.content.Context.MODE_PRIVATE)
    private val _pace = MutableStateFlow(PaceBook.decode(pacePrefs.getString("book", null)))
    /** Your own pace, learned from your recorded days (Settings shows it, with a reset). */
    val pace: StateFlow<PaceBook> = _pace.asStateFlow()

    fun setPace(b: PaceBook) {
        _pace.value = b
        pacePrefs.edit().putString("book", b.encode()).apply()
    }

    fun resetPace() {
        // Keep the list of days already seen, so a reset doesn't relearn them all at once.
        setPace(PaceBook(learnedDays = _pace.value.learnedDays))
        Diag.log("pace", "reset")
    }

    private val _paceReference = MutableStateFlow(PaceReference.decode(pacePrefs.getString("reference", null)))
    /** The median skier your pace is shown against: the server's weekly one, kept on the phone for offline. */
    val paceReference: StateFlow<PaceReference> = _paceReference.asStateFlow()
    private val paceSync = kotlinx.coroutines.sync.Mutex()

    /** Sends my pace (when shared) and brings the median skier back: once a day, or when my pace or the switch changed. */
    suspend fun syncPace() {
        if (!server.hasSession || !Connectivity.isOnline || !paceSync.tryLock()) return
        try {
            val body = PaceSync.body(pace.value, settings.current.profile, settings.current.sharePace)
            val sent = userId + body
            if (!PaceSync.due(sent, pacePrefs.getString("syncBody", null), pacePrefs.getLong("syncAtS", 0).toDouble(), Time.now())) return
            val reply = server.postPace(body) ?: return
            val ref = PaceReference.parse(reply) ?: return
            pacePrefs.edit().putString("syncBody", sent).putLong("syncAtS", Time.now().toLong()).putString("reference", reply).apply()
            _paceReference.value = ref
            Diag.log("pace", "reference", mapOf("skiers" to ref.skiers))
        } finally { paceSync.unlock() }
    }

    /** Learns your pace from a recorded day at the current map's ski area. */
    private suspend fun learnPace(day: SkiDay) {
        val map = mapState.value?.first ?: return
        if (day.resortId != null && day.resortId != map.id) return
        val before = _pace.value
        val after = withContext(Dispatchers.Default) { runCatching { before.learn(day, map, settings.current.profile) }.getOrNull() } ?: return
        if (after != before) {
            setPace(after)
            Diag.log("pace", "learned", mapOf("day" to day.id, "slopes" to after.slopes.mapValues { "%.2f x%d".format(it.value.factor, it.value.runs) }.toString(),
                "walk" to after.walk.factor, "liftWaits" to after.liftWaits.mapValues { it.value.size }.toString()))
        }
    }

    val social = SocialRepository(app.filesDir, server, scope, actions)
    /** One-tap messages with friends ("You OK?", "Wait for me"): sent through [uploads], received by push. */
    val messages: QuickMessageRepository = QuickMessageRepository(app.filesDir, uploads, server, { userId }, { social.linkedIds() }, { social.activeGroupIds().toSet() })
        .also { m -> social.onSocialReply = { m.merge(it) }; m.onRead = { push.messagesRead(it) } }
        .also { social.onRequests = { waiting, asked -> push.requestsAnswered(waiting, asked) } }
    /** The chat on screen ([app.pistio.core.social.ChatKey]; its messages need no notification). */
    @Volatile var visibleChat: String? = null
    /** A newer build on this install's channel (asked when the app comes to the front). */
    val update = AppUpdate(app, server)
    /** Friend-request pushes (FCM), when the build has a Firebase project. */
    val push: PushRegistrar = PushRegistrar(app, server, scope, { speech() }, { tracker.state.value.isRecording },
        { account.isReview }, { userId }, onFriendPush = { scope.launch { runCatching { connectServer(null) } } }, onMeetUp = { group -> scope.launch { rideShares.poll(); if (group) runCatching { connectServer(null) } } },
        onMessage = { messages.received(it) }, visibleChat = { visibleChat }, unread = { messages.unread()[it] ?: 0 },
        lastPlace = { tracker.state.value.lastPoint?.let { it.coordinate to it.time } ?: runCatching { presence.memory.last?.let { it.coordinate to it.time } }.getOrNull() },
        stayingAt = { Stays.shows(stays.memory, it) }, signedIn = { account.account.value != null })
    /** The ski area I'm staying at, for the 7 AM weather briefing. */
    val stays: StayReporter by lazy {
        StayReporter(app, server, scope, { userId },
            wanted = { !account.isGuest && !account.isReview && notificationSettings.current.value.briefing },
            monitored = { presence.monitoring },
            area = { c, current -> presence.policy(c).stayArea(c, current) },
            map = { r -> mapState.value?.first?.takeIf { it.id == r.id } ?: resorts.cached(r.id, r.name) },
            token = { push.token })
    }
    /** Weather, reports and webcams per ski area (asked when a panel or page opens, never polled). */
    val weather = ConditionsRepository(app, server)
    /** What the resorts say is open. */
    val boards = LiveBoards(app, server)
    /** The Events tab: what's on, what I saved, and the country I live in. */
    val events = EventsRepository(app, server, actions, scope, lastPoint = { tracker.state.value.lastPoint }, keepMap = resorts::keep)
    /** More > Notifications. */
    val notificationSettings = NotificationSettingsRepository(app, server, actions)

    /** The day just finished on the screen, for the Logbook to open; null once it has. */
    val finishedDay = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private var finishedByHand = false

    /** "Finish" on the live day: saved, then shown. (The watch, voice and automatic finishes only save.) */
    fun finishByHand() {
        val s = tracker.state.value
        finishedByHand = s.pointCount >= 20 && !s.demo
        tracker.stopRecording()
    }

    /** "Skiing is better with friends": the card, the after-day prompt and the weekly-at-most notification. */
    val friendNudge = FriendNudgeManager(app, scope,
        friendCount = { social.graph.value.friends.size }, recording = { tracker.state.value.isRecording },
        demo = { account.isGuest || account.isReview }, speech = { speech() })

    /** Just signed in, and the server hasn't said yet whether the account has a name: the name step waits (5 s at most). */
    val checkingName = MutableStateFlow(false)

    /**
     * Makes sure this phone has a friends-server session (trading a Google ID token for one), then
     * syncs friends. Without [activity] it only uses a token from a sign-in that just happened.
     */
    suspend fun connectServer(activity: android.app.Activity?) {
        val a = account.account.value ?: return server.sendSignOuts()
        if (account.isGuest) return
        if (server.signedOutElsewhere && !server.hasSession) {
            // Never mid-day: the recording and the map go on without the server, and this is asked again after.
            if (tracker.state.value.isRecording) return
            val sp = speech()
            account.signOut()
            account.signInNote.value = app.pistio.core.account.SignOut.signInAgain(elsewhere = true, sp)
            return
        }
        if (!server.hasSession) {
            val token = account.idToken ?: activity?.let { account.silentIdToken(it) } ?: return
            val ok = server.signIn(token, settings.current.displayName.takeIf { it != "Me" } ?: a.firstName)
            Diag.log("auth", "server_session", mapOf("ok" to ok), if (ok) "info" else "warn")
            if (!ok) return
            // Just signed in: this account's ski days come back (not waited for).
            scope.launch { backup.sync("sign_in") }
            scope.launch { syncPace() }
            // The open area's conditions were asked for before there was a session: ask now.
            resorts.info.value?.let { info ->
                scope.launch { weather.load(ConditionsAsk.of(info, resorts.current.value?.takeIf { it.id == info.id })) }
            }
        }
        // An account that has a name already keeps it, and isn't asked for it again.
        server.takeKnownName()?.takeIf { !settings.current.nameConfirmed && DisplayName.problem(it) == null }?.let { known ->
            settings.update { it.copy(displayName = known, nameConfirmed = true) }
            Diag.log("onboarding", "name_from_server")
        }
        checkingName.value = false
        server.sendSignOuts()
        problems.flush()
        social.sync(settings.current.displayName.takeIf { it != "Me" })
        push.register()
        syncFriendDaysSetting()
        stays.refresh()
        events.syncAccount()
    }

    /** "How is it?": taken as said at once. False: only from where I'm skiing now. */
    fun reportHowItIs(kind: app.pistio.core.conditions.ReportKind): Boolean {
        actions.add(app.pistio.core.net.ServerApi.reportCondition(kind, friends.reportFrom() ?: return false))
        return true
    }

    private fun actionWent(u: app.pistio.core.net.Upload, status: Int) {
        val refused = UploadQueue.outcome(status) == app.pistio.core.net.UploadOutcome.DROPPED
        when (u.kind) {
            app.pistio.core.social.SocialChange.KIND -> social.went(u.body, status, speech().lang)
            // What skiers say, mine with it.
            UploadQueue.KIND_HOW_IS_IT -> if (status in 200..299) resorts.info.value?.let { info ->
                scope.launch { weather.load(ConditionsAsk.of(info, resorts.current.value?.takeIf { it.id == info.id }), force = true) }
            }
            // The others have it now: who's coming is in the next answer.
            UploadQueue.KIND_MEET_UP -> if (refused) meetUps.refused(u.body) else if (status in 200..299) { meetUps.sent(u.body); scope.launch { rideShares.poll() } }
            UploadQueue.KIND_SWITCH -> if (refused) scope.launch { notificationSettings.refresh() }
        }
        if (refused) Diag.log("sync", "action_refused", mapOf("kind" to u.kind, "status" to status), "warn")
    }

    private val friendDayPrefs = app.getSharedPreferences("friend-days", android.content.Context.MODE_PRIVATE)

    /** "When friends start skiing" changed since the server last heard: tell it (one call, only after a change). */
    suspend fun syncFriendDaysSetting() {
        val prefs = friendDayPrefs
        val want = settings.current.notifyFriendDays
        if (!server.hasSession || (prefs.contains("synced") && prefs.getBoolean("synced", true) == want)) return
        runCatching { server.setNotificationPref("friendDays", want) }.onSuccess { prefs.edit().putBoolean("synced", want).apply() }
    }

    /** After the language setting, or the phone's language, changed. */
    fun languageChanged() {
        AppLanguage.lang = Lang.fromTag(settings.current.languageTag())
        mapState.value?.second?.speech = AppLanguage.speech
    }

    /** How Pistio talks to this skier: their language and their (and their groups') nicknames. */
    fun speech(): Speech = PistioCore.speech(settings.current.languageTag(), social.aliases.value, userId, social.activeGroupIds())

    val voiceOutput = VoiceOutput(app, scope)
    val nearby = NearbyAnnouncer(app) { voiceOutput.speak(it) }

    /** The group I'm skiing with (group mode); empty in friends mode (then every friend counts). */
    fun crewIds(): Set<String> = social.skiGroup()?.memberIds?.toSet().orEmpty()

    /** The box of the ski area I'm in now; null away from the slopes or while exploring another area. */
    fun myAreaBox(): app.pistio.core.BoundingBox? =
        runCatching { autoResort.hereInArea(presence.memory.last?.let { it.coordinate to it.time }) }.getOrNull()
            ?.let { resorts.info.value?.box }

    /**
     * Friends already skiing here today, before my own day has started (shared FriendsSkiing rules), from the
     * live-locations poll the app already runs. Empty while recording, for guests and the store reviewer.
     */
    fun friendsSkiing(live: List<Friend>, loadedAt: Double?, recording: Boolean): List<Friend> {
        // Screenshots: `adb shell setprop debug.pistio.friendsskiing 1` for two made-up friends on the open map.
        val c = mapState.value?.first?.boundingBox?.center
        if (DemoSwitch.friendsSkiing() && !recording && c != null) {
            return listOf(Triple("demo-sergiu", "Sergiu", 0.004), Triple("demo-daniel", "Daniel", -0.006)).map { (id, name, d) ->
                Friend(id, name, Ability.INTERMEDIATE, app.pistio.core.Coordinate(c.latitude + d, c.longitude + d), Time.now() - 90,
                    app.pistio.core.activity.ActivityKind.SKIING, null, skiing = true)
            }
        }
        val seen = live.map { app.pistio.core.social.FriendsSkiing.Seen(it.id, it.name, it.skiing, it.sharingPaused, it.updatedAt) }
        val who = app.pistio.core.social.FriendsSkiing.who(seen, loadedAt, Time.now(), recording, account.isGuest || account.isReview)
        // Only while I'm at that ski area myself (not at home, not exploring another one).
        val ids = app.pistio.core.social.FriendsSkiing.atMyArea(who, live.associate { it.id to it.position }, myAreaBox())
        return ids.mapNotNull { s -> live.firstOrNull { it.id == s.id } }
    }
    private val voiceInput = VoiceInput(app)
    val navigator: Navigator = Navigator(tracker, settings, voiceOutput, voiceInput, mapState, ::conditions, ::speech)
        .also { n ->
            n.recentDays = { logbook.days.value.sortedByDescending { it.start }.map { it.stats } }
            n.paceBook = { pace.value }
            n.friendFixes = { friends.friends.value.map { FriendFix(it.id, it.name, it.position, it.ability.profile, it.updatedAt, it.battery, it.sharingPaused) } }
        }
    /** A route between two places on the map, planned from afar (issue 227). */
    val previews = Previews(scope, mapState, ::conditions, navigator::profile)
    val regroup = RegroupController(scope, tracker, friends, mapState, ::conditions, navigator, ::speech)
    /** Share a ride / follow a friend's: polled right after friends' locations. */
    val rideShares = RideShareController(app, server, scope, navigator, mapState, ::speech,
        isGuest = { account.isGuest }, recording = { tracker.state.value.isRecording })
    /** Meet-ups everyone gets, mine and friends'. */
    val meetUps = MeetUpController(app, actions, navigator, mapState, tracker, ::speech, isDemo = { friends.isDemo },
        me = { SharePerson(userId, settings.current.displayName) }, messages = messages)
        .also { rideShares.onMeetUps = it::took }
    val watch = WatchBridge(app, scope, navigator, tracker.state, account.account,
        mapState.map { it?.first?.name }.stateIn(scope, SharingStarted.Eagerly, null), regroup.summary, ::speech,
        following = rideShares.view.map { v -> v.following?.let { f ->
            if (f.ended) RideShares.endedLine(f, speech()) else RideShares.followingLine(f, speech())
        } }.stateIn(scope, SharingStarted.Eagerly, null),
        liftKind = { r -> LiveStatus.liftKind(r.state, r.pause, mapState.value?.first, r.lastPoint?.coordinate) })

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

    /** No account on this phone: friends, groups, chats and shared rides go. Ski days, maps and settings stay. */
    private fun forgetPeople() {
        actions.clear()
        social.clear()
        messages.clear()
        newSlopes.forget()
        friends.clear()
        rideShares.clear()
        meetUps.clear()
        nearby.clear()
        events.clear()
        // The next account hears about "When friends start skiing" again.
        friendDayPrefs.edit().remove("synced").apply()
    }

    /** Pull to refresh on Friends: makes sure there's a server session, then syncs friends. */
    suspend fun refreshFriends(activity: android.app.Activity?) = connectServer(activity)

    /** "Daniel accepted your invite": the inviter hears about it without opening Friends. */
    private fun announceNewFriends(fresh: List<app.pistio.core.social.Friend>) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val sp = speech()
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(Channels.offIcon(Channels.NEW_FRIENDS,
                sp.texts.aNewFriends, android.app.NotificationManager.IMPORTANCE_DEFAULT))
        }
        val names = fresh.map { it.name.substringBefore(' ') }
        val text = if (names.size == 1) sp.texts.acceptedYourInviteYouCan(names[0])
            else sp.texts.acceptedYourInvites(names.joinToString(", "))
        val open = android.app.PendingIntent.getActivity(context, 21,
            android.content.Intent(context, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        nm.notify(("new-friend-" + fresh.joinToString { it.id }).hashCode(),
            androidx.core.app.NotificationCompat.Builder(context, Channels.NEW_FRIENDS)
                .setSmallIcon(R.drawable.ic_stat_ski)
                .setContentTitle(sp.texts.aNewFriendOnPistio).setContentText(text)
                .setContentIntent(open).setAutoCancel(true)
                .setCategory(androidx.core.app.NotificationCompat.CATEGORY_SOCIAL)
                // Quiet while skiing: it lands silently, no sound, no voice.
                .setSilent(tracker.state.value.isRecording)
                .build())
    }

    init {
        // A map correction goes to the team, who check it before the map changes for everyone.
        contributions.onSubmit = { c ->
            ProblemReport.correction(c, client, mapState.value?.first?.takeIf { it.id == c.resortId })?.let(problems::submit)
        }
        scope.launch { mapState.collect { navigator.mapChanged() } }
        // A route being previewed follows the map, what's closed, the connection and the skier's settings.
        scope.launch(Dispatchers.Main) {
            combine(mapState, contributions.all, boards.byArea, settings.state.map { it.routePrefs }.distinctUntilChanged(), Connectivity.online) { _, _, _, _, _ -> }
                .collect { previews.preview.refresh() }
        }
        social.onNewFriends = ::announceNewFriends
        scope.launch { tracker.state.map { it.lastPoint?.time }.distinctUntilChanged().collect { events.moved(); meetUps.moved() } }
        friends.hasAudience = { LiveSharing.hasAudience(social.graph.value, userId, Time.now()) }
        account.forgetPush = { push.forget() }
        account.onSignedOut = {
            forgetPeople()
            // Friends' names and messages in the notification shade; a running recording's own notification stays.
            runCatching { context.getSystemService(android.app.NotificationManager::class.java).cancelAll() }
        }
        account.onSigningIn = {
            settings.nameFor(it.id)
            if (!settings.current.nameConfirmed && !account.isLocal(it.id)) {
                checkingName.value = true
                scope.launch { kotlinx.coroutines.delay(5000); checkingName.value = false }
            }
        }
        // Signed out with a version that left them here.
        account.account.value?.let { settings.nameIsOf(it.id) } ?: forgetPeople()
        friends.checkFriends = { connectServer(null) }
        friends.afterPoll = { rideShares.poll() }
        friends.everyRound = { syncReports() }
        // Friends mode or group mode: what the map shows of who the server sent.
        friends.shows = { f -> SkiMode.shows(f.id, f.isFriend, social.skiGroup()) }
        scope.launch { combine(social.mode, social.graph) { m, g -> m to g }.collect { friends.refilter() } }
        // The debug fake share (debug builds only) shows up as soon as a map is open.
        if (DebugShare.on(app)) scope.launch { mapState.collect { rideShares.refreshLocal() } }
        // While the app is open, pick up friends who just accepted an invite: every 20 s for half an hour after
        // I send one, else every 5 min (SocialPoll; coming back to the app syncs as well).
        scope.launch {
            var last = Time.now()
            while (true) {
                kotlinx.coroutines.delay((SocialPoll.QUICK_S * 1000).toLong())
                val now = Time.now()
                if (friends.foreground && now - last >= SocialPoll.intervalS(social.graph.value, now) - 1) {
                    last = now
                    runCatching { connectServer(null) }
                }
            }
        }
        voiceInput.languageTag = { settings.current.languageTag() }
        voiceOutput.languageTag = settings.current.languageTag()
        scope.launch {
            settings.state.collect {
                voiceOutput.languageTag = it.languageTag()
                languageChanged()
            }
        }
        navigator.onTeach = { cmd ->
            // A group nickname goes to the group I'm skiing with (the most recent active one).
            val group = social.skiGroup() ?: social.graph.value.activeGroups(Time.now()).maxByOrNull { it.createdAt }
            val scope = if (cmd.aliasScope == AliasScope.GROUP && group == null) AliasScope.PERSONAL else cmd.aliasScope
            teach(cmd.aliasPhrase.orEmpty(), cmd.way, scope, group?.id)
        }
        // The automatic ski day: while recording, the usual presence check every 10 minutes (leaving the area stops
        // a day that started by itself); starting or stopping changes what the phone is asked for.
        tracker.listeners += { p -> if (tracker.state.value.isRecording) presence.onRecordingFix(p) }
        // Here and not with the screens: a day that started by itself has none, and friends should see it too.
        tracker.listeners += { p ->
            if (settings.current.shareLiveLocation) friends.publish(p, tracker.state.value.activity)
            if (tracker.state.value.isRecording) social.skied()
        }
        scope.launch {
            tracker.state.map { it.isRecording }.distinctUntilChanged().collect { rec -> runCatching { presence.recordingChanged(rec) } }
        }
        // Where you ski is where you are.
        scope.launch {
            tracker.state.collect { s -> s.lastPoint?.let { autoResort.onLocation(it.coordinate) } }
        }
        scope.launch {
            tracker.state.map { s -> s.lastPoint.takeUnless { s.demo } }.distinctUntilChanged().collect { p -> p?.let { firstPlace.at(it.coordinate) } }
        }
        // Staying at a ski area (the 7 AM weather briefing): from the same fixes, and when its switch changes.
        // Dispatchers.Main, not the scope's Main.immediate: these first run after onCreate has set the container,
        // which the stay's checks read (PresenceManager.monitoring); run here, in the middle of building it, they crashed.
        scope.launch(Dispatchers.Main) {
            tracker.state.collect { s -> if (!s.demo) s.lastPoint?.let { stays.passing(it.coordinate, it.time) } }
        }
        scope.launch(Dispatchers.Main) {
            notificationSettings.current.map { it.briefing }.distinctUntilChanged().collect { stays.refresh() }
        }
        // Arrived (the app opened an area because you're there): who of my friends is already skiing here.
        scope.launch {
            autoResort.welcome.collect { name ->
                if (name == null) return@collect
                val info = resorts.info.value ?: return@collect
                val at = tracker.state.value.lastPoint?.coordinate ?: return@collect
                runCatching { presence.announceFriendsHere(info, at) }
            }
        }
        // "George is nearby" whenever friends' positions or mine change.
        scope.launch {
            combine(friends.friends, tracker.state) { f, s -> f to s }.collect { (f, s) ->
                val me = s.lastPoint?.coordinate
                val box = mapState.value?.first?.boundingBox
                val active = s.isRecording || (me != null && box != null && box.contains(me))
                val known = social.linkedIds()
                val sightings = f.filter { it.id in known && !it.sharingPaused }
                    .map { Sighting(it.id, it.name, it.position, it.updatedAt, it.currentWay) }
                nearby.check(me, sightings, active, s.activity == ActivityKind.SKIING, speech())
            }
        }
        tracker.onDayFinished = { day, track ->
            val byHand = finishedByHand
            finishedByHand = false
            presence.cancelNotification()
            // The day is over: whatever waited for a connection goes now (or as soon as there is one).
            uploads.finishDay()
            Diag.flushSoon()
            val map = mapState.value?.first
            scope.launch {
                if (map != null && !tracker.state.value.demo) contributions.drawAdded(day.points, map)
                val full = withContext(Dispatchers.Default) { PistioCore.withLiftQueues(day, map) }
                // The recorder's copy goes only once the Logbook has the day on disk.
                val filed = logbook.add(listOf(full))
                if (filed) withContext(Dispatchers.IO) { track.delete() }
                Diag.log("recording", "day_finished", mapOf("filed" to filed, "points" to day.points.size, "runs" to day.stats.runs,
                    "segments" to day.segments.groupingBy { it.kind.name }.eachCount().toString(), "queues" to full.liftQueues.size,
                    "skiing" to day.stats.skiingTime, "lift" to day.stats.liftTime, "top" to day.stats.topSpeed))
                if (!tracker.state.value.demo) learnPace(full)
                if (map != null && !tracker.state.value.demo) newSlopes.learn(full, map)
                // Finished on the screen: the Logbook opens that day (and asks about friends once it's closed).
                // A day continued after a restart is filed under the first part's id.
                val saved = if (filed && byHand) logbook.days.value.firstOrNull { it.start <= full.start + 1 && it.end >= full.end - 1 } else null
                if (saved != null) finishedDay.value = saved.id else friendNudge.dayFinished()
                backup.syncIfDue("finish")
            }
        }
        // Not chatty while skiing: a pending friend nudge is cancelled when a day starts and worked out again
        // after it ends; a new friend (or the account changing) stops or moves it too.
        scope.launch {
            combine(tracker.state.map { it.isRecording }.distinctUntilChanged(), social.graph.map { it.friends.size }.distinctUntilChanged(),
                account.account.map { it?.id }.distinctUntilChanged()) { _, _, _ -> }.collect { friendNudge.refresh() }
        }
        Diag.init(app, server, settings.deviceId, scope)
        Diag.area = { mapState.value?.first?.id }
        tracker.currentMap = { mapState.value?.first }
        // Posted, not run now: resuming starts the day's clock, whose first check (GpsSaver) reads the app's container, and that
        // isn't set until this constructor returns. On Main.immediate it ran inline and crashed the start (builds 61, 62).
        scope.launch(Dispatchers.Main) { tracker.resumeRestored() }
        // Days that were finished but never reached the Logbook (the process died, or the disk was full): filed now.
        scope.launch {
            for ((file, points) in withContext(Dispatchers.IO) { tracker.unfiledDays() }) {
                val filed = logbook.add(listOf(withContext(Dispatchers.Default) { SkiDay.create(null, TrackSource.RECORDED, null, points) }))
                if (filed) withContext(Dispatchers.IO) { file.delete() }
                Diag.log("logbook", "unfiled_day", mapOf("filed" to filed, "points" to points.size), "warn")
            }
        }
        // A ski area opened: save its relief map for offline once, on Wi-Fi (now, or when Wi-Fi comes back).
        scope.launch {
            combine(mapState.map { it?.first }.distinctUntilChanged { a, b -> a?.id == b?.id }, Connectivity.online) { m, _ -> m }.collect { m ->
                val box = m?.boundingBox ?: return@collect
                tiles.maybeSave(m.id, box)
            }
        }
        // Ski area loaded (or changed).
        scope.launch {
            mapState.map { it?.first }.distinctUntilChanged { a, b -> a?.id == b?.id }.collect { m ->
                if (m != null) {
                    val hours = LiftHours.today(m, Time.now(), boards.of(m.id))
                    Diag.log("area", "loaded", mapOf("id" to m.id, "name" to m.name, "ways" to m.ways.size,
                        "nodes" to m.nodes.size, "pois" to m.pointsOfInterest.size, "hours" to hours.resort.source.key, "liftsWithHours" to hours.ownCount))
                    // Once it's drawn.
                    launch { kotlinx.coroutines.delay(5_000); if (Diag.foreground) Diag.later("app", "load") { mapOf("when" to "map_open", "ways" to m.ways.size, "screen" to Usage.screen) + Load.sample() } }
                }
            }
        }
        // Your pace from days recorded before this version: learned once per day, in the background.
        scope.launch {
            mapState.map { it?.first?.id }.distinctUntilChanged().collect { id ->
                if (id == null) return@collect
                for (d in logbook.days.value.filter { it.resortId == id && pace.value.needsLearning(it.id) }.sortedBy { it.start }.takeLast(10)) {
                    logbook.day(d.id)?.let { learnPace(it) }
                }
            }
        }
        // What the resort says is open, asked as soon as its ski area opens (or signal comes back), not on the next round below:
        // until the answer comes, today's closed slopes look open.
        scope.launch {
            combine(mapState.map { it?.first?.id }.distinctUntilChanged(), Connectivity.online) { id, online -> id.takeIf { online } }
                .distinctUntilChanged().collect { id -> if (id != null) launch { refreshBoard(id, friends.foreground) } }
        }
        // Live lift waits at this ski area, every 2 minutes while the app runs. An empty answer is not an
        // error (nobody measured a queue lately). When the server is down or restarting, it backs off and
        // says so once per streak (debug: that's the server's problem, not this phone's); a real error
        // (4xx) is a warning, also once per streak.
        scope.launch {
            val backoff = Backoff(baseS = 120.0, maxS = 900.0)
            waitsPrefs.getString("area", null)?.let { a ->
                liveWaits.value = Triple(a, waitsPrefs.getString("body", "").orEmpty(), waitsPrefs.getLong("atS", 0).toDouble())
            }
            while (true) {
                val id = mapState.value?.first?.id
                // Battery: every 2 min while looking or navigating, every 10 min in the pocket, never offline.
                val busy = friends.foreground || navigator.active.value != null
                if (id != null) refreshBoard(id, busy)
                val recent = liveWaits.value?.let { Time.now() - it.third < 600 } ?: false
                if (id != null && server.hasSession && Connectivity.isOnline && (busy || !recent) && backoff.ready(Time.now())) {
                    val (status, body) = server.liveQueues(id) ?: (401 to "")
                    if (status in 200..299) {
                        backoff.succeeded()
                        val waits = Telemetry.parseLiveWaits(body)
                        liveWaits.value = Triple(id, body, Time.now())
                        waitsPrefs.edit().putString("area", id).putString("body", body).putLong("atS", Time.now().toLong()).apply()
                        Diag.log("queues", "live_fetched", mapOf("lifts" to waits.size, "waits" to waits.entries.joinToString { "${it.key}:${it.value.toInt()}" }))
                    } else if (status != 401 && backoff.failed(Time.now())) {
                        val transient = Backoff.isTransient(status)
                        Diag.log("queues", "live_unavailable", mapOf("status" to status), if (transient) "debug" else "warn")
                    }
                }
                kotlinx.coroutines.delay(maxOf(120_000L, (backoff.waitS(Time.now()) * 1000).toLong()))
            }
        }
        scope.launch { tracker.state.map { it.startedAt }.distinctUntilChanged().collect { lastQueue.value = null; todayQueues.value = emptyList() } }
        // Lift queues, measured while recording and shared once each, as soon as the ride after them has ended.
        scope.launch {
            tracker.state.map { it.liveStats }.distinctUntilChanged().collect {
                val map = mapState.value?.first ?: return@collect
                // A demo morning is made up: nothing from it is measured or shared.
                if (!tracker.state.value.isRecording || tracker.state.value.demo) return@collect
                val points = tracker.recordedPoints()
                // A slope I said is missing, skied now: drawn once a minute at most.
                if (Time.now() - drawnAt >= 60) { drawnAt = Time.now(); contributions.drawAdded(points, map) }
                val fresh = withContext(Dispatchers.Default) { queueWatcher.update(points, map) }
                if (fresh.isNotEmpty()) queuePrefs.edit().putString("sent", queueWatcher.saved()).apply()
                for (q in fresh) {
                    contributions.submit(Contribution.queueTime(q, map.id, userId, tracker.state.value.lastPoint?.horizontalAccuracy))
                    lastQueue.value = q
                    todayQueues.value = todayQueues.value + q
                    Diag.log("queues", "measured", mapOf("lift" to q.liftId, "wait" to q.wait))
                }
                // Everyone's live waits come from these: sent right away when "Help improve tracks" is on.
                // Queued on the phone first: with no signal they go up when it's back (or at Finish day).
                if (fresh.isNotEmpty() && settings.current.contributeTraces) {
                    uploads.add(UploadQueue.KIND_QUEUES, Telemetry.queuesBody(map.id, fresh), urgent = true)
                    Diag.log("queues", "queued", mapOf("n" to fresh.size, "online" to Connectivity.isOnline))
                }
            }
        }
        // Listening needs the app on screen (no microphone foreground service in this release); with the
        // screen off, a headset press repeats the next instruction instead.
        navigator.attachHeadset(HeadsetButton(app) {
            if ((app as? PistioApplication)?.isVisible == true) navigator.promptAndListen() else navigator.handleVoice("repeat")
        })
    }

    /** What the resort says is open at [id]. That I'm there goes only with sharing on: the area's name, never where in it. */
    private suspend fun refreshBoard(id: String, looking: Boolean) =
        boards.refresh(id, here = settings.current.shareLiveLocation && !tracker.state.value.demo &&
            runCatching { autoResort.hereInArea(presence.memory.last?.let { it.coordinate to it.time }) }.getOrNull()?.second == id, looking = looking, keep = true)
}
