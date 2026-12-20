package app.maya.ui.firstrun

import android.app.Activity
import android.content.Context
import app.maya.LegacyBridge

/**
 * UX-2: connecting Maya's brain from the first run. The screens only talk to this interface; the default one calls
 * the sign-in code that's already in the app. TODO(PR-1, AG-1): swap in the finished sign-ins (OpenRouter callback
 * that doesn't need the accessibility switch; OpenCode Go ready on first launch) without touching the screens.
 */
interface BrainSignIn {
    /** Already connected with this choice. */
    fun isConnected(c: Context, choice: BrainChoice): Boolean

    /** Ask for fresh states (results arrive later; the screen re-checks on resume). */
    fun refresh(c: Context)

    /** Starts the sign-in. */
    fun start(a: Activity, choice: BrainChoice): Start

    /** "I have a key": the screen for adding a service by key. */
    fun useKey(a: Activity)

    sealed interface Start {
        /** The browser or the sign-in screen opened; come back to Maya afterwards. */
        data object Opened : Start

        /** Signing in can't finish until Maya is turned on in Accessibility (see LegacyBridge.openRouterSignInUrl). */
        data object NeedsAccessibility : Start
    }
}

object DefaultBrainSignIn : BrainSignIn {
    override fun isConnected(c: Context, choice: BrainChoice) = when (choice) {
        BrainChoice.OPENROUTER -> LegacyBridge.openRouterConnected()
        BrainChoice.OPENCODE_GO -> LegacyBridge.openCodeGoConnected()
    }

    override fun refresh(c: Context) = LegacyBridge.refreshBrain(c)

    override fun start(a: Activity, choice: BrainChoice): BrainSignIn.Start = when (choice) {
        BrainChoice.OPENROUTER -> {
            val url = LegacyBridge.openRouterSignInUrl()
            if (url == null) {
                BrainSignIn.Start.NeedsAccessibility
            } else {
                LegacyBridge.openLink(a, url)
                BrainSignIn.Start.Opened
            }
        }
        BrainChoice.OPENCODE_GO -> {
            LegacyBridge.openOpenCodeGo(a)
            BrainSignIn.Start.Opened
        }
    }

    override fun useKey(a: Activity) = LegacyBridge.openAddKey(a)
}
