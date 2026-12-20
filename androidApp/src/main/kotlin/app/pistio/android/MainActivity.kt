package app.pistio.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
        override fun onLocationResult(result: LocationResult) = vm.tracker.ingest(result.locations)
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        startForegroundUpdates()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Pistio is a light app, also when the phone is in dark mode: dark status and nav bar icons.
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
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
        val wanted = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!vm.tracker.hasPermission) permissions.launch(wanted.toTypedArray())
        // Signing in (or out) while on screen: the map's GPS follows (signed out there's no map, so no GPS).
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                vm.account.account.map { it != null }.distinctUntilChanged().collect { signedIn ->
                    if (signedIn) startForegroundUpdates() else client.removeLocationUpdates(callback)
                }
            }
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        Diag.log("app", "foreground")
        startForegroundUpdates()
        vm.friends.foreground = true
        // Requests put off with "Later" are asked about again each time Pistio comes to the front.
        vm.social.putOff.value = emptySet()
        vm.container.friendNudge.refresh()
        // Friends server session (silently, for accounts signed in before it existed), then sync.
        val activity = this
        lifecycleScope.launch { vm.container.connectServer(activity) }
        lifecycleScope.launch { vm.container.update.check() }
    }

    override fun onStop() {
        Diag.log("app", "background")
        Diag.flushSoon()
        vm.friends.foreground = false
        vm.container.friendNudge.refresh()
        // The recording service keeps its own updates; this one only feeds the visible map.
        client.removeLocationUpdates(callback)
        super.onStop()
    }

    @SuppressLint("MissingPermission")
    private fun startForegroundUpdates() {
        // The sign-in screen has no map: no GPS until there's an account (battery).
        if (!vm.tracker.hasPermission || vm.account.account.value == null) return
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000).build()
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
    }

    /** .gpx / .skiz opened or shared from another app go straight to import. */
    private fun handleIntent(intent: Intent?) {
        // From the "skiing is better with friends" notification: to Friends, where the empty list has the buttons.
        if (intent?.getBooleanExtra(app.pistio.android.data.FriendNudgeManager.EXTRA_OPEN, false) == true) {
            intent.removeExtra(app.pistio.android.data.FriendNudgeManager.EXTRA_OPEN)
            vm.container.friendNudge.opened()
            vm.tab.value = Tab.FRIENDS
            return
        }
        // A message from a friend: their sheet, with the conversation.
        intent?.getStringExtra(app.pistio.android.data.PushRegistrar.EXTRA_FRIEND_ID)?.let { id ->
            intent.removeExtra(app.pistio.android.data.PushRegistrar.EXTRA_FRIEND_ID)
            vm.tab.value = Tab.SKI
            vm.openFriendSheet.value = id
            return
        }
        // A friend-request notification: Friends, where the prompt and the requests are.
        if (intent?.getBooleanExtra(app.pistio.android.data.PushRegistrar.EXTRA_FRIENDS, false) == true) {
            intent.removeExtra(app.pistio.android.data.PushRegistrar.EXTRA_FRIENDS)
            vm.tab.value = Tab.FRIENDS
            return
        }
        // From the ski-day reminder: "Start" / "Finish".
        if (intent?.getBooleanExtra(app.pistio.android.data.PresenceManager.EXTRA_WELCOME, false) == true) {
            intent.removeExtra(app.pistio.android.data.PresenceManager.EXTRA_WELCOME)
            vm.container.presence.cancelNotification()
            vm.tab.value = Tab.SKI
            return
        }
        if (intent?.getBooleanExtra(app.pistio.android.data.PresenceManager.EXTRA_START, false) == true) {
            intent.removeExtra(app.pistio.android.data.PresenceManager.EXTRA_START)
            vm.container.presence.cancelNotification()
            vm.tab.value = Tab.SKI
            if (vm.tracker.hasPermission && !vm.tracker.state.value.isRecording) vm.tracker.startRecording()
            return
        }
        if (intent?.getBooleanExtra(app.pistio.android.data.PresenceManager.EXTRA_FINISH, false) == true) {
            intent.removeExtra(app.pistio.android.data.PresenceManager.EXTRA_FINISH)
            vm.container.presence.cancelNotification()
            vm.tab.value = Tab.SKI
            if (vm.tracker.state.value.isRecording) vm.tracker.stopRecording()
            return
        }
        // Invite links: https://pistioapp.com/i/… (or the old pistio-coolify.bogdanripa.com host) or pistio://invite/…
        val link = intent?.data?.takeIf { intent.action == Intent.ACTION_VIEW && it.scheme in setOf("https", "pistio") }
        if (link != null) { vm.openInvite(link.toString()); return }
        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            vm.importer.importUris(uris)
            vm.tab.value = Tab.LOGBOOK
        }
    }
}
