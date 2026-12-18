package su.kidoz.jetaprog.settings.model

import kotlinx.serialization.Serializable

/** Idle delays are measured from the end of use. Zero keeps that feature loaded until project close. */
@Serializable
public data class PerformanceSettings(
    /** Allow automatic release of unused plugins, tools and symbol indexes. */
    val automaticUnloading: Boolean = true,
    /** Delay shared by demand-driven plugins and Python tools. */
    val pluginIdleSeconds: Int = 30,
    /** Delay after the NuGet dialog closes. */
    val nuGetIdleMinutes: Int = 2,
    /** Delay after Test Explorer is hidden and all runs finish. */
    val testExplorerIdleMinutes: Int = 2,
    /** Delay after Gradle operations and report collection finish. */
    val gradleIdleMinutes: Int = 5,
    /** Delay after the debugger is hidden and sessions terminate. */
    val debuggerIdleMinutes: Int = 5,
    /** Minimum time without a symbol lookup before pressure can release an index. */
    val indexIdleMinutes: Int = 1,
    /** Percentage of maximum JVM heap in use for two consecutive samples. */
    val indexHeapPercent: Int = 80,
) {
    /** Ignore out-of-range values in hand-edited files without discarding unrelated settings. */
    public fun normalized(): PerformanceSettings =
        copy(
            pluginIdleSeconds = pluginIdleSeconds.validOr(DEFAULT.pluginIdleSeconds, PLUGIN_SECONDS),
            nuGetIdleMinutes = nuGetIdleMinutes.validOr(DEFAULT.nuGetIdleMinutes, IDLE_MINUTES),
            testExplorerIdleMinutes = testExplorerIdleMinutes.validOr(DEFAULT.testExplorerIdleMinutes, IDLE_MINUTES),
            gradleIdleMinutes = gradleIdleMinutes.validOr(DEFAULT.gradleIdleMinutes, IDLE_MINUTES),
            debuggerIdleMinutes = debuggerIdleMinutes.validOr(DEFAULT.debuggerIdleMinutes, IDLE_MINUTES),
            indexIdleMinutes = indexIdleMinutes.validOr(DEFAULT.indexIdleMinutes, IDLE_MINUTES),
            indexHeapPercent = indexHeapPercent.validOr(DEFAULT.indexHeapPercent, HEAP_PERCENT),
        )

    private fun Int.validOr(
        fallback: Int,
        range: IntRange,
    ): Int = if (this in range) this else fallback

    public companion object {
        private val PLUGIN_SECONDS = 0..3600
        private val IDLE_MINUTES = 0..60

        /** Accepted percentage of maximum JVM heap in use. */
        public val HEAP_PERCENT: IntRange = 50..95

        internal fun range(field: SettingField): IntRange? =
            when (field) {
                SettingField.PLUGIN_IDLE -> PLUGIN_SECONDS
                SettingField.INDEX_HEAP -> HEAP_PERCENT
                SettingField.AUTOMATIC_UNLOADING -> null
                else -> IDLE_MINUTES
            }

        /** Built-in automatic unloading policy. */
        public val DEFAULT: PerformanceSettings = PerformanceSettings()

        /** Field labels shared by the settings panel, search and schema. */
        public val labels: Map<SettingField, String> =
            mapOf(
                SettingField.AUTOMATIC_UNLOADING to "Automatic unloading",
                SettingField.PLUGIN_IDLE to "Plugins and Python tools",
                SettingField.NUGET_IDLE to "NuGet",
                SettingField.TEST_EXPLORER_IDLE to "Test Explorer",
                SettingField.GRADLE_IDLE to "Gradle",
                SettingField.DEBUGGER_IDLE to "Debugger",
                SettingField.INDEX_IDLE to "Index idle time",
                SettingField.INDEX_HEAP to "Heap usage threshold",
            )
    }
}
