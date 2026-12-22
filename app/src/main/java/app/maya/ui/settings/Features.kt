package app.maya.ui.settings

import android.content.Context

/** A small on/off store, so the rules below can be unit-tested without Android (tests use a map). */
interface FlagStore {
    fun get(key: String, default: Boolean): Boolean
    fun put(key: String, value: Boolean)
}

/** The app's own store for the new screens' flags (a preferences file of their own, apart from the older code's). */
class PrefsFlagStore(c: Context) : FlagStore {
    private val sp = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    override fun get(key: String, default: Boolean) = sp.getBoolean(key, default)
    override fun put(key: String, value: Boolean) {
        sp.edit().putBoolean(key, value).apply()
    }

    companion object {
        const val FILE = "maya_ux"
    }
}

/**
 * UX-6: the extra features. Each is off on a fresh install and is switched on in Settings, or when Maya offers it
 * because a task needs it. [title] and [subtitle] are the words shown in Settings (mockup Settings, "Extra features").
 */
enum class ExtraFeature(val key: String, val title: String, val subtitle: String, val defaultOn: Boolean = false) {
    BACKGROUND("feature_background", "Work in the background", "Do tasks while you use your phone"),
    MEMORY("feature_memory", "Memory", "Find things you saw before"),
    MINI_APPS("feature_mini_apps", "Mini apps and widgets", "Small tools Maya builds"),
    LOCAL_MODELS("feature_local_models", "Models on this phone", "Works offline, more private"),
    MORE_AGENTS("feature_more_agents", "More AI agents", "For coding and power users"),
    // phone test 12 (user request): see who's calling; answer, decline or text back from Maya's notification
    ANSWER_CALLS("feature_answer_calls", "Answer calls for me", "See who's calling, answer or text back"),
}

/** Reads and switches the extra features (UX-6). */
class Features(private val store: FlagStore) {
    fun isOn(f: ExtraFeature): Boolean = store.get(f.key, f.defaultOn)
    fun set(f: ExtraFeature, on: Boolean) = store.put(f.key, on)

    /** Maya offers a feature when a task needs it and it's still off (the offer itself is shown by the task). */
    fun shouldOffer(f: ExtraFeature): Boolean = !isOn(f)

    companion object {
        fun of(c: Context) = Features(PrefsFlagStore(c))
    }
}

/** Small rules of the Settings screen, kept here (pure) so they are unit-tested. */
object SettingsRules {
    /** The line under Maya's brain. */
    fun brainStatus(openRouter: Boolean, openCodeGo: Boolean): String = when {
        openRouter && openCodeGo -> "OpenRouter and OpenCode Go · connected"
        openRouter -> "OpenRouter · connected"
        openCodeGo -> "OpenCode Go · connected"
        else -> "Not connected yet"
    }

    /** Features with a setup screen today (the others are only a switch for now). */
    fun hasSetUp(f: ExtraFeature): Boolean =
        f == ExtraFeature.BACKGROUND || f == ExtraFeature.LOCAL_MODELS || f == ExtraFeature.MORE_AGENTS ||
            f == ExtraFeature.ANSWER_CALLS || f == ExtraFeature.MINI_APPS
}

/**
 * UX-6 phone-test fix: what a tap on an extra feature's row does. Tapping its name opens its page (where it has
 * one) and never flips its switch; only the switch turns it on or off. Pure, so it is unit-tested.
 */
class FeatureRowTaps(
    private val toggle: (ExtraFeature, Boolean) -> Unit,
    private val open: (ExtraFeature) -> Unit,
) {
    /** The row's own tap action, or null when the feature has no page yet (then the row isn't tappable). */
    fun rowAction(f: ExtraFeature): (() -> Unit)? = if (SettingsRules.hasSetUp(f)) ({ open(f) }) else null

    fun onSwitch(f: ExtraFeature, on: Boolean) = toggle(f, on)
}
