package app.maya.run

/**
 * LM-5, UX-8, phone test 10: a model on this phone that takes over 2 minutes for one step is told about once per run,
 * with what the user can do about it.
 */
object SlowModel {
    const val AFTER_MS = 120_000L

    const val NOTICE = "This model is slow on this phone. Stop, or try an online model in Settings > Maya's brain."

    /** Tell now? Only for a model on this phone, while its run goes, once, after [AFTER_MS] with no step. */
    @JvmStatic
    fun shouldTell(onPhoneModel: Boolean, running: Boolean, stopped: Boolean, quietMs: Long, told: Boolean): Boolean =
        onPhoneModel && running && !stopped && !told && quietMs >= AFTER_MS
}
