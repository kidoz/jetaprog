package su.kidoz.jetaprog.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Observing an unused feature must not construct it. All callers share the first instance. */
internal class SessionFeature<T : Any>(
    create: () -> T,
) {
    private val instance = MutableStateFlow<T?>(null)
    val current = instance.asStateFlow()
    val value: T by lazy { create().also { instance.value = it } }

    fun activate(): T = value
}
