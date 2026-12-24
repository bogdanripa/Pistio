package app.pistio.android

import app.pistio.android.data.Connectivity
import app.pistio.core.Time
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.PreviewState
import app.pistio.core.routing.RoutePreview
import app.pistio.core.routing.RoutePreviewPhone
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The phone's side of [RoutePreview]: today's map and closures, a background thread, the log. Guidance isn't in it. */
class Previews(
    private val scope: CoroutineScope,
    private val mapState: StateFlow<Pair<ResortMap, Router>?>,
    private val today: () -> RoutingConditions,
    private val skier: () -> SkierProfile,
    private val says: () -> Speech,
) : RoutePreviewPhone {
    private val _state = MutableStateFlow<PreviewState?>(null)
    val state: StateFlow<PreviewState?> = _state
    val preview = RoutePreview(this)

    override val now get() = Time.now()
    override val map get() = mapState.value?.first
    override val router get() = mapState.value?.second
    override val profile get() = skier()
    override val conditions get() = today()
    override val online get() = Connectivity.isOnline
    override val speech get() = says()

    override fun work(job: () -> Any?, answer: (Any?) -> Unit) {
        scope.launch { answer(withContext(Dispatchers.Default) { job() }) }
    }

    override fun log(event: String, data: Map<String, Any?>, level: String) = Diag.log(RoutePreview.LOG, event, data, level)

    override fun changed() { _state.value = preview.state }
}
