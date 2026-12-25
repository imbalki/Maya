package app.maya;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * Decides when Maya asks for Android's {@code POST_NOTIFICATIONS} permission.
 *
 * <p>Never asks on cold launch over a blank/black screen before onboarding. Asks at most once
 * overall, either right after a direct user action on Maya's own screen (setup download, saving or
 * switching on a schedule/routine, or right before dispatching the first chat task/routine so the
 * agent cannot start tapping while the dialog is up) or on the next visit to Home after a headless
 * task started from the bubble, live voice, or a shortcut once setup is done.
 */
final class NotifyPrompt {
    static final int REQUEST_CODE = 2;

    enum Trigger {
        /** Cold launch of MainActivity (before any task or setup completes). Never asks. */
        COLD_LAUNCH,
        /** User tapped Install on OnboardingActivity or SignInActivity. Allowed before onboarded. */
        SETUP_DOWNLOAD,
        /** User sent their first task/message from ChatActivity (asked BEFORE dispatching). */
        FIRST_TASK,
        /** User saved, resumed, enabled, or started a schedule/routine on Maya's own screen. */
        BACKGROUND_WORK,
        /** User returned to Home after a headless task (bubble, voice, shortcut) started. */
        DEFERRED_HOME
    }

    private NotifyPrompt() {
    }

    /** Pure decision rule (5-arg convenience; treats {@code pendingAfterHeadless} as false). */
    static boolean shouldAsk(int sdkInt, boolean granted, boolean onboarded, boolean alreadyAsked, Trigger trigger) {
        return shouldAsk(sdkInt, granted, onboarded, alreadyAsked, false, trigger);
    }

    /** Pure decision rule (unit-tested on the JVM without Android). */
    static boolean shouldAsk(int sdkInt, boolean granted, boolean onboarded, boolean alreadyAsked,
                             boolean pendingAfterHeadless, Trigger trigger) {
        if (sdkInt < 33 || granted || alreadyAsked || trigger == null) return false;
        switch (trigger) {
            case COLD_LAUNCH:
                return false;
            case SETUP_DOWNLOAD:
                return true;
            case FIRST_TASK:
            case BACKGROUND_WORK:
                return onboarded;
            case DEFERRED_HOME:
                return onboarded && pendingAfterHeadless;
            default:
                return false;
        }
    }

    /** Pure rule for whether a headless task should defer the prompt until Home opens. */
    static boolean shouldMarkPending(int sdkInt, boolean granted, boolean alreadyAsked) {
        return sdkInt >= 33 && !granted && !alreadyAsked;
    }

    /** Checks whether {@link #askIfNeeded} would open the system dialog right now, without side effects. */
    static boolean wouldAsk(Activity activity, Trigger trigger) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
        return shouldAsk(Build.VERSION.SDK_INT, isGranted(activity), Prefs.onboarded(activity),
                Prefs.notifyAsked(activity), Prefs.notifyPending(activity), trigger);
    }

    /** Requests {@code POST_NOTIFICATIONS} once when {@link #shouldAsk} allows it. Returns true if asked. */
    static boolean askIfNeeded(Activity activity, Trigger trigger) {
        if (!wouldAsk(activity, trigger)) return false;
        Prefs.setNotifyAsked(activity, true);
        Prefs.setNotifyPending(activity, false);
        activity.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQUEST_CODE);
        return true;
    }

    /**
     * Notes that a task started without a screen to ask from (bubble, live voice, shortcut).
     * Never opens a dialog over another app; Home will ask once after setup is done.
     */
    static void markPending(Context context) {
        if (context == null) return;
        if (shouldMarkPending(Build.VERSION.SDK_INT, isGranted(context), Prefs.notifyAsked(context))) {
            Prefs.setNotifyPending(context, true);
        }
    }

    /**
     * In-memory, never-saved guard for one user action (first chat Send, routine Run, schedule Run now)
     * waiting on Android's one-time {@code POST_NOTIFICATIONS} permission dialog.
     */
    static final class Pending<T> {
        private boolean waiting;
        private T item;

        boolean isWaiting() {
            return waiting;
        }

        /** Begins waiting if not already waiting. Returns false if a tap is already in flight. */
        boolean begin(T item) {
            if (waiting) return false;
            this.waiting = true;
            this.item = item;
            return true;
        }

        /** Clears waiting state (ask failed, returned to front without a result, or screen destroyed). */
        void clear() {
            waiting = false;
            item = null;
        }

        /**
         * Handles {@code onRequestPermissionsResult} (allowed, refused or empty). Clears the flag
         * and returns the pending item once when the code matches and the screen is alive; returns
         * null otherwise (dropping the item if the code matched while closing).
         */
        T consumeResult(int requestCode, boolean screenAlive) {
            if (requestCode != REQUEST_CODE || !waiting) return null;
            T current = item;
            clear();
            return screenAlive ? current : null;
        }
    }

    private static boolean isGranted(Context context) {
        return Build.VERSION.SDK_INT < 33
                || context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }
}
