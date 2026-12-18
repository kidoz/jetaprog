package su.kidoz.jetaprog.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.common.Disposable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** A project owns the saved state. Only an open or busy tool needs a live view model. */
internal class FeatureLifecycleManager<M : Disposable, Saved : Any>(
    private val scope: CoroutineScope,
    private val create: (Saved?) -> M,
    private val save: (M) -> Saved?,
    private val changes: (M) -> Flow<*>,
    private val busy: (M) -> Boolean,
    private val visible: (M) -> Boolean = { false },
    idleDelay: Duration = 2.minutes,
) : Disposable {
    private val instance = MutableStateFlow<M?>(null)
    val current = instance.asStateFlow()
    private var saved: Saved? = null
    private var panelVisible = false
    private var observer: Job? = null
    private var timer: Job? = null
    private var closed = false
    private var operations = 0
    private var idleDelay = idleDelay

    /** Restart only a changed timer. Zero keeps a loaded feature until project shutdown. */
    @Synchronized
    fun setIdleDelay(delay: Duration) {
        if (closed || idleDelay == delay) return
        idleDelay = delay
        cancelTimer()
        instance.value?.let(::refresh)
    }

    /** Hold the tool from before an operation starts until its final cleanup, even across suspension. */
    suspend fun <T> withFeature(block: suspend (M) -> T): T {
        val model =
            synchronized(this) {
                val active = activate() ?: throw kotlinx.coroutines.CancellationException("Project closed")
                operations++
                cancelTimer()
                active
            }
        try {
            return block(model)
        } finally {
            synchronized(this) {
                operations--
                refresh(model)
            }
        }
    }

    /** Passive state for UI and status requests while the feature is unloaded. */
    @Synchronized
    fun snapshot(): Saved? = saved

    /** Tool windows report visibility through composition. Dialogs carry visibility in their own state. */
    @Synchronized
    fun activate(showPanel: Boolean = false): M? {
        if (closed) return null
        cancelTimer()
        if (showPanel) panelVisible = true
        val model =
            instance.value ?: create(saved).also { created ->
                saved = null
                instance.value = created
                observer =
                    scope.launch(Dispatchers.Main) {
                        changes(created).collect { refresh(created) }
                    }
            }
        refresh(model)
        return model
    }

    @Synchronized
    fun hidePanel() {
        panelVisible = false
        instance.value?.let(::refresh)
    }

    @Synchronized
    fun description(name: String): String? {
        val state = instance.value ?: return null
        return when {
            operations > 0 || busy(state) -> "$name (running)"
            panelVisible || visible(state) -> "$name (open)"
            idleDelay == Duration.ZERO -> "$name (idle, kept loaded)"
            else -> "$name (idle, unloads after ${idleDelay.inWholeMinutes} min)"
        }
    }

    @Synchronized
    private fun refresh(model: M) {
        if (instance.value !== model) return
        if (inUse(model)) {
            cancelTimer()
        } else if (timer == null && idleDelay > Duration.ZERO) {
            timer =
                scope.launch(Dispatchers.Main) {
                    delay(idleDelay)
                    synchronized(this@FeatureLifecycleManager) {
                        // A reopen can cancel a timer that has already resumed and is waiting for the lock.
                        if (!isActive || instance.value !== model) return@launch
                        timer = null
                        if (!inUse(model)) {
                            saved = save(model)
                            release()
                        }
                    }
                }
        }
    }

    private fun inUse(model: M): Boolean = panelVisible || operations > 0 || visible(model) || busy(model)

    private fun cancelTimer() {
        timer?.cancel()
        timer = null
    }

    private fun release() {
        cancelTimer()
        observer?.cancel()
        observer = null
        instance.value?.dispose()
        instance.value = null
    }

    @Synchronized
    override fun dispose() {
        closed = true
        saved = null
        release()
    }
}
