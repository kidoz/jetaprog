package su.kidoz.jetaprog.database

import java.util.concurrent.atomic.AtomicBoolean

/** A single conditional native mutation. The captured snapshot never leaves the process. */
public class NativeChange internal constructor(
    internal val profile: DatabaseConnectionProfile,
    internal val apply: (NativeDatabase) -> Boolean,
) {
    internal val consumed = AtomicBoolean()
}
