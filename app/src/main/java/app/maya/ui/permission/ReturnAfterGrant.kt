package app.maya.ui.permission

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * UX-4, phone test 7: after the user turns on Maya's accessibility service in the phone's settings, Maya comes back
 * by itself. The tester had to press Back twice: the guide's own watch (a screen started from the background) didn't
 * bring it back on realme UI 2. The service itself is allowed to start a screen, so when it connects and a permission
 * screen is waiting for it, it brings that screen to the front.
 */
object ReturnAfterGrant {
    /** How long a permission screen waits for the switch: after that the user has moved on. */
    const val WAIT_MS = 10 * 60_000L

    private data class Pending(val kind: PermissionKind, val screen: Intent, val at: Long)

    @Volatile
    private var pending: Pending? = null

    /**
     * Pure: bring the waiting screen back? Only for the switch it waits for, and only while it is fresh (set at
     * [setAt], now [now]).
     */
    @JvmStatic
    fun shouldReturn(waitingFor: PermissionKind?, setAt: Long, now: Long, turnedOn: PermissionKind): Boolean =
        waitingFor == turnedOn && now >= setAt && now - setAt <= WAIT_MS

    /** A screen sends the user to the settings for [kind]: [screen] is what comes back once it's on. */
    @JvmStatic
    fun expect(kind: PermissionKind, screen: Intent) {
        pending = Pending(kind, Intent(screen), System.currentTimeMillis())
    }

    /** The user came back some other way (Back, Not now): nothing waits any more. */
    @JvmStatic
    fun clear() {
        pending = null
    }

    /**
     * [kind] was just turned on (the accessibility service connected): the screen that waited for it comes to the
     * front, once. A moment later, so Android's settings finish their own step (its "Allow" dialog) first.
     */
    @JvmStatic
    fun turnedOn(c: Context, kind: PermissionKind) {
        val p = pending ?: return
        if (!shouldReturn(p.kind, p.at, System.currentTimeMillis(), kind)) return
        pending = null
        val app = c.applicationContext
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                c.startActivity(
                    Intent(p.screen).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    ),
                )
            } catch (_: Exception) {
                try { // (a context that can't start it: the app's)
                    app.startActivity(Intent(p.screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                } catch (_: Exception) {
                    // the user presses Back instead, as before
                }
            }
        }, 700)
    }

    /** For the Java screens (Setup, Check, the old guide): the accessibility switch, back to [screen]. */
    @JvmStatic
    fun expectAccessibility(screen: Intent) = expect(PermissionKind.ACCESSIBILITY, screen)

    @JvmStatic
    fun accessibilityOn(c: Context) = turnedOn(c, PermissionKind.ACCESSIBILITY)
}
