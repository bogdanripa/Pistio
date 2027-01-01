package app.pistio.android

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import app.pistio.android.ui.PistioRoot
import app.pistio.android.ui.PistioTheme
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private val client by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            if (locationMode == 1) result.locations.forEach { vm.tracker.ingestCoarse(it) } else vm.tracker.ingest(result.locations)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        vm.container.languageChanged() // the phone's language may have changed since the app started
        // Debug-only test hooks: the next N area loads fail as "busy", and a shorter quiet retry.
        if (BuildConfig.DEBUG) intent?.let { i ->
            i.getIntExtra("debug.pistio.area_busy", -1).takeIf { it >= 0 }?.let { app.pistio.android.data.ResortRepository.forceBusyLoads = it }
            i.getLongExtra("debug.pistio.area_busy_retry_ms", -1L).takeIf { it > 0 }?.let { app.pistio.android.data.ResortRepository.busyRetryMs = it }
            // The build Mac's server test account (server/testaccounts.js); the key comes from ~/.pistio on the Mac.
            val slot = i.getStringExtra("debug.pistio.test_slot")
            val key = i.getStringExtra("debug.pistio.test_key")
            if (slot != null && key != null && vm.account.account.value?.id != "pistio-test-$slot") {
                lifecycleScope.launch { vm.account.signInTest(key, slot) }
            }
        }
        // Opened again (not a rotation) while exploring another area: home, or my own resort if I'm at one.
        if (savedInstanceState == null) vm.container.autoResort.takeIf { it.browsing.value }?.let { auto ->
            auto.endExplore("relaunch")
        }
        // Light or dark, as the phone is; a night-sky header at the top turns its icons white (LightStatusBarIcons).
        val clear = android.graphics.Color.TRANSPARENT
        val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val bars = if (night) androidx.activity.SystemBarStyle.dark(clear) else androidx.activity.SystemBarStyle.light(clear, clear)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            PistioTheme {
                // In-app splash with "powered by La Monitori", once per launch (not on rotation).
                var splash by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(savedInstanceState == null) }
                androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay((app.pistio.android.data.DemoSwitch.splashSeconds() * 1000).toLong()); splash = false }
                androidx.compose.foundation.layout.Box {
                    PistioRoot(vm)
                    androidx.compose.animation.AnimatedVisibility(splash, enter = androidx.compose.animation.EnterTransition.None,
                        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(350))) { app.pistio.android.ui.SplashScreen() }
                }
            }
        }
        // Signing in (or out) while on screen: the map's GPS follows (signed out there's no map, so no GPS).
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                vm.account.account.map { it != null }.distinctUntilChanged().collect { signedIn ->
                    if (signedIn) startForegroundUpdates() else stopForegroundUpdates()
                }
            }
        }
        // GPS only at a ski area (or during a day): arriving or leaving switches the map's location updates.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                kotlinx.coroutines.flow.combine(vm.mapState, vm.container.autoResort.away, vm.tracker.state.map { it.isRecording }) { m, away, rec ->
                    rec || (m != null && !away)
                }.distinctUntilChanged().collect { startForegroundUpdates() }
            }
        }
        handleIntent(intent)
        Lag.watch(this)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        Lag.touch(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        Diag.later("app", "foreground") { Load.sample(onScreen = false) } // since it left the screen
        Usage.sessionStarted()
        startForegroundUpdates()
        vm.friends.foreground = true
        // Requests put off with "Later" are asked about again each time Pistio comes to the front.
        vm.social.putOff.value = emptySet()
        vm.container.friendNudge.refresh()
        vm.container.scope.launch(kotlinx.coroutines.Dispatchers.Default) { vm.container.push.logShade() }
        // Friends server session (silently, for accounts signed in before it existed), then sync.
        val activity = this
        lifecycleScope.launch { vm.container.connectServer(activity) }
        lifecycleScope.launch { vm.container.update.check() }
        vm.container.scope.launch { app.pistio.android.data.SkiAreas.refresh(activity.applicationContext) }
        vm.container.scope.launch { vm.container.backup.syncIfDue("open") }
        // Not on a run: the list is for before and after skiing.
        if (!vm.tracker.state.value.isRecording) lifecycleScope.launch { vm.container.events.relocate(); vm.container.events.load() }
        vm.container.scope.launch { vm.container.syncPace() }
        // At a ski area: its conditions, once (kept 20 minutes, never polled).
        lifecycleScope.launch {
            val info = vm.resorts.info.value ?: return@launch
            if (vm.container.autoResort.away.value || vm.container.autoResort.browsing.value) return@launch
            vm.container.weather.load(vm.conditionsQuery(info))
        }
    }

    /** Location allowed when we last looked: null before the first look. */
    private var locationAllowed: Boolean? = null

    override fun onResume() {
        super.onResume()
        // Back from the system's question or from Settings: the map's location follows the answer.
        val now = vm.tracker.hasPermission
        if (locationAllowed != null && locationAllowed != now) {
            Diag.log("permission", "location_changed", mapOf("granted" to now))
            vm.container.presence.refresh("permission")
            startForegroundUpdates()
        }
        locationAllowed = now
    }

    override fun onStop() {
        Diag.later("app", "background") { mapOf("screen" to Usage.screen) + Load.sample(onScreen = true) }
        Usage.sessionEnded()
        Diag.flushOnLeaving()
        vm.tracker.leftScreen()
        vm.friends.foreground = false
        vm.container.friendNudge.refresh()
        // The recording service keeps its own updates; this one only feeds the visible map.
        stopForegroundUpdates()
        super.onStop()
    }

    /** 0: none, 1: away (passive plus one low-power fix), 2: at a ski area (GPS every 2 s). */
    private var locationMode = 0

    private fun stopForegroundUpdates() {
        client.removeLocationUpdates(callback)
        app.pistio.android.data.LocationUse.updating("screen", false)
        locationMode = 0
    }

    /**
     * The map's own location, only while Pistio is on screen. At a ski area (or during a day): GPS every 2 s for the
     * blue dot. Away from the slopes: no GPS at all; one network-grade fix (or the last known one) for the
     * "You're not at a ski area" card, Explore and friends, then only fixes other apps already asked for (passive).
     * Arriving at an area switches GPS on, leaving switches it off.
     */
    @SuppressLint("MissingPermission")
    private fun startForegroundUpdates() {
        // The sign-in screen has no map: no GPS until there's an account (battery).
        if (!vm.tracker.hasPermission || vm.account.account.value == null) { stopForegroundUpdates(); return }
        val rec = vm.tracker.state.value.isRecording
        val atArea = rec || (vm.mapState.value != null && !vm.container.autoResort.away.value)
        val want = if (atArea) 2 else 1
        if (want == locationMode) return
        client.removeLocationUpdates(callback)
        locationMode = want
        app.pistio.android.data.LocationUse.updating("screen", true)
        Diag.log("location", "foreground_mode", mapOf("gps" to atArea))
        if (atArea) {
            client.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000).build(), callback, Looper.getMainLooper())
            return
        }
        client.requestLocationUpdates(LocationRequest.Builder(Priority.PRIORITY_PASSIVE, 60_000)
            .setMinUpdateIntervalMillis(30_000).build(), callback, Looper.getMainLooper())
        client.getCurrentLocation(com.google.android.gms.location.CurrentLocationRequest.Builder()
            .setPriority(app.pistio.android.data.DemoSwitch.coarse()).setMaxUpdateAgeMillis(if (app.pistio.android.data.DemoSwitch.emulatorGps()) 0 else 10 * 60_000)
            .setDurationMillis(30_000).build(), null)
            .addOnSuccessListener { loc -> if (loc != null && locationMode == 1) vm.tracker.ingestCoarse(loc) }
            .addOnFailureListener { e -> Diag.log("location", "coarse_fix_failed", mapOf("error" to e.javaClass.simpleName), "error") }
    }

    private fun linkOpened(kind: String) = Diag.log("ui", "link_opened", mapOf("kind" to kind, "signed_in" to (vm.account.account.value != null)))

    /** .gpx / .skiz opened or shared from another app go straight to import. */
    private fun handleIntent(intent: Intent?) {
        // From the "skiing is better with friends" notification: to Friends, where the empty list has the buttons.
        if (intent?.getBooleanExtra(app.pistio.android.data.FriendNudgeManager.EXTRA_OPEN, false) == true) {
            intent.removeExtra(app.pistio.android.data.FriendNudgeManager.EXTRA_OPEN)
            Diag.log("ui", "notification_opened", mapOf("type" to "friend_nudge"))
            vm.container.friendNudge.opened()
            vm.tab.value = Tab.FRIENDS
            return
        }
        // A message from a friend: their sheet, with the conversation.
        intent?.getStringExtra(app.pistio.android.data.PushRegistrar.EXTRA_FRIEND_ID)?.let { id ->
            intent.removeExtra(app.pistio.android.data.PushRegistrar.EXTRA_FRIEND_ID)
            Diag.log("ui", "notification_opened", mapOf("type" to "friend_message"))
            vm.tab.value = Tab.SKI
            vm.openFriendSheet.value = id
            return
        }
        // A message in a group: its chat.
        intent?.getStringExtra(app.pistio.android.data.PushRegistrar.EXTRA_GROUP_ID)?.let { id ->
            intent.removeExtra(app.pistio.android.data.PushRegistrar.EXTRA_GROUP_ID)
            Diag.log("ui", "notification_opened", mapOf("type" to "group_message"))
            vm.groupChat.value = id
            vm.tab.value = Tab.FRIENDS
            return
        }
        // An event, or several new ones: its page, or the list.
        intent?.getStringExtra(app.pistio.android.data.PushRegistrar.EXTRA_EVENT)?.let { slug ->
            intent.removeExtra(app.pistio.android.data.PushRegistrar.EXTRA_EVENT)
            Diag.log("ui", "notification_opened", mapOf("type" to "event"))
            vm.showEvent(slug)
            return
        }
        // A friend-request notification: Friends, where the prompt and the requests are.
        // "Meeting point: Rifugio Graffer": the Ski screen, where its card is.
        if (intent?.getBooleanExtra(app.pistio.android.data.PushRegistrar.EXTRA_MEET_UP, false) == true) {
            intent.removeExtra(app.pistio.android.data.PushRegistrar.EXTRA_MEET_UP)
            Diag.log("ui", "notification_opened", mapOf("type" to "meet_up"))
            vm.tab.value = Tab.SKI
            vm.container.scope.launch { vm.container.rideShares.poll() }
            return
        }
        if (intent?.getBooleanExtra(app.pistio.android.data.PushRegistrar.EXTRA_FRIENDS, false) == true) {
            intent.removeExtra(app.pistio.android.data.PushRegistrar.EXTRA_FRIENDS)
            Diag.log("ui", "notification_opened", mapOf("type" to "friend_request"))
            vm.tab.value = Tab.FRIENDS
            return
        }
        // From the ski-day reminder: "Start" / "Finish".
        if (intent?.getBooleanExtra(app.pistio.android.data.PresenceManager.EXTRA_WELCOME, false) == true) {
            app.pistio.android.data.PresenceManager.interaction(intent,
                if (intent.hasExtra(app.pistio.android.data.PresenceManager.EXTRA_SHOW_FRIEND)) "friends" else "welcome", "open")
            intent.removeExtra(app.pistio.android.data.PresenceManager.EXTRA_WELCOME)
            Diag.log("ui", "notification_opened", mapOf("type" to if (intent.hasExtra(app.pistio.android.data.PresenceManager.EXTRA_SHOW_FRIEND)) "friends_here" else "welcome"))
            vm.container.presence.cancelNotification()
            vm.tab.value = Tab.SKI
            // "Bogdan is also skiing here": the map on him once his position is in.
            intent.getStringExtra(app.pistio.android.data.PresenceManager.EXTRA_SHOW_FRIEND)?.let { id ->
                intent.removeExtra(app.pistio.android.data.PresenceManager.EXTRA_SHOW_FRIEND)
                vm.showFriendSoon(id)
            }
            return
        }
        // Fresh snow or a season opening: that resort's page.
        if (intent?.getBooleanExtra(app.pistio.android.data.FreshSnow.EXTRA_RESORT, false) == true) {
            intent.removeExtra(app.pistio.android.data.FreshSnow.EXTRA_RESORT)
            if (intent.getBooleanExtra(app.pistio.android.data.PushRegistrar.EXTRA_BRIEFING, false)) {
                intent.removeExtra(app.pistio.android.data.PushRegistrar.EXTRA_BRIEFING)
                Diag.log("ui", "notification_opened", mapOf("type" to "briefing"))
            } else Diag.log("ui", "notification_opened", mapOf("type" to "resort"))
            vm.tab.value = Tab.SKI
            vm.openResortAt(intent.getDoubleExtra(app.pistio.android.data.FreshSnow.EXTRA_LAT, Double.NaN),
                intent.getDoubleExtra(app.pistio.android.data.FreshSnow.EXTRA_LON, Double.NaN),
                intent.getStringExtra(app.pistio.android.data.FreshSnow.EXTRA_AREA))
            return
        }
        // "Started your ski day at Sinaia" / "Saved your ski day": the Ski tab.
        if (intent?.getBooleanExtra(app.pistio.android.data.PresenceManager.EXTRA_AUTO, false) == true) {
            intent.removeExtra(app.pistio.android.data.PresenceManager.EXTRA_AUTO)
            Diag.log("ui", "notification_opened", mapOf("type" to "auto"))
            vm.tab.value = Tab.SKI
            return
        }
        if (intent?.getBooleanExtra(app.pistio.android.data.PresenceManager.EXTRA_START, false) == true) {
            Diag.log("ui", "notification_opened", mapOf("type" to "start"))
            app.pistio.android.data.PresenceManager.interaction(intent, "start", "start")
            intent.removeExtra(app.pistio.android.data.PresenceManager.EXTRA_START)
            vm.container.presence.cancelNotification()
            vm.tab.value = Tab.SKI
            if (vm.tracker.hasPermission && !vm.tracker.state.value.isRecording) vm.tracker.startRecording()
            return
        }
        if (intent?.getBooleanExtra(app.pistio.android.data.PresenceManager.EXTRA_FINISH, false) == true) {
            intent.removeExtra(app.pistio.android.data.PresenceManager.EXTRA_FINISH)
            Diag.log("ui", "notification_opened", mapOf("type" to "finish"))
            vm.container.presence.cancelNotification()
            vm.tab.value = Tab.SKI
            if (vm.tracker.state.value.isRecording) vm.tracker.stopRecording()
            return
        }
        // Invite links: https://pistioapp.com/i/… (or the old pistio-coolify.bogdanripa.com host) or pistio://invite/…
        val link = intent?.data?.takeIf { intent.action == Intent.ACTION_VIEW && it.scheme in setOf("https", "pistio") }
        if (link != null) {
            // pistioapp.com/events/… or pistio://events/…: that event. It waits for the sign-in, like an invite.
            app.pistio.core.events.EventLinks.slug(link.toString())?.let { linkOpened("event"); vm.showEvent(it); return }
            if (vm.openResort(link.toString())) { linkOpened("resort"); return }
            linkOpened(if (vm.openInvite(link.toString())) "invite" else "other"); return
        }
        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            linkOpened("file")
            vm.importer.importUris(uris)
            vm.tab.value = Tab.LOGBOOK
        }
    }
}
