package app.maya;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Decides when Maya asks for Android's {@code POST_NOTIFICATIONS} permission.
 *
 * <p>Never asks on cold launch over a blank/black screen before onboarding. Asks once, when the
 * first task or background work that benefits from a notification actually starts, with Maya's
 * screen already visible behind the system dialog. If the user refuses, notifications fail softly
 * while approval cards and running tasks stay visible inside Maya and the floating bubble.
 */
final class NotifyPrompt {
    static final int REQUEST_CODE = 2;

    enum Trigger {
        /** Cold launch of MainActivity (before any task or setup completes). Never asks. */
        COLD_LAUNCH,
        /** User sent their first task/message from chat. */
        FIRST_TASK,
        /** User set up background work such as a schedule or routine. */
        BACKGROUND_WORK
    }

    private NotifyPrompt() {
    }

    /** Pure decision rule (unit-tested on the JVM without Android). */
    static boolean shouldAsk(int sdkInt, boolean granted, boolean onboarded, boolean alreadyAsked, Trigger trigger) {
        if (sdkInt < 33 || granted || !onboarded || alreadyAsked || trigger == null) return false;
        return trigger == Trigger.FIRST_TASK || trigger == Trigger.BACKGROUND_WORK;
    }

    /** Requests {@code POST_NOTIFICATIONS} once when {@link #shouldAsk} allows it. */
    static void askIfNeeded(Activity activity, Trigger trigger) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        boolean granted = Build.VERSION.SDK_INT < 33
                || activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        if (!shouldAsk(Build.VERSION.SDK_INT, granted, Prefs.onboarded(activity),
                Prefs.notifyAsked(activity), trigger)) {
            return;
        }
        Prefs.setNotifyAsked(activity, true);
        activity.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQUEST_CODE);
    }
}
