package app.maya.ui.firstrun

import android.content.Context
import app.maya.LegacyBridge
import app.maya.ui.settings.FlagStore
import app.maya.ui.settings.PrefsFlagStore

/** UX-1/UX-7: whether the guided first run has been finished. Shown once; "Show me how" replays it. */
object FirstRunPrefs {
    const val KEY_DONE = "first_run_done"

    /** Pure rule: someone set up before the new tour existed (the older guide, or by hand) doesn't get it either. */
    fun isDone(store: FlagStore, setUpBefore: Boolean): Boolean = store.get(KEY_DONE, false) || setUpBefore

    @JvmStatic
    fun isDone(c: Context): Boolean = isDone(PrefsFlagStore(c), LegacyBridge.onboarded(c))

    /** Finished: the tour won't show by itself again, and the older code treats Maya as set up. */
    @JvmStatic
    fun markDone(c: Context) {
        PrefsFlagStore(c).put(KEY_DONE, true)
        LegacyBridge.setOnboarded(c)
    }
}
