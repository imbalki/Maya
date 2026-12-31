package app.maya;

import android.app.Activity;
import android.os.Bundle;

/** Base for Maya's screens: applies the theme and rebuilds when the appearance settings change. */
abstract class Screen extends Activity {
    private String themeKey;

    @Override
    protected void onCreate(Bundle state) {
        Theme.apply(this);
        themeKey = Theme.key();
        super.onCreate(state);
        STACK.add(this);
    }

    /** Maya's screens that are there, in the order they were made (main thread). */
    private static final java.util.List<Screen> STACK = new java.util.ArrayList<>();

    /** The screen right under this one in its task, if it is one of Maya's and still there; else null. */
    Screen under() {
        for (int i = STACK.indexOf(this) - 1; i >= 0; i--) {
            Screen u = STACK.get(i);
            if (u.isFinishing() || u.isDestroyed()) continue;
            return u.getTaskId() == getTaskId() ? u : null;
        }
        return null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        MayaService.restoreAccess(this); // before the screen says the service is off: Maya may switch it back on itself
        Theme.load(this);
        if (!Theme.key().equals(themeKey)) recreate();
    }

    /** How many of Maya's screens the user sees right now (started ones; main thread). */
    private static int open;

    /** Activities counted as open (a WeakHashMap keeps no screen alive; all lifecycle calls are on the main thread). */
    private static final java.util.Map<Activity, Boolean> COUNTED = new java.util.WeakHashMap<>();

    /** One of Maya's own full screens is open: the bubble can keep out of its way (see Bubble.applyEnabled). */
    static boolean anyOpen() {
        return open > 0;
    }

    /** The Maya screen in front right now (most recently resumed), or null. Main thread. */
    private static Activity front;
    private static Runnable pendingBubble;
    private static boolean keptOverScreenOff;

    static Activity current() {
        return front;
    }

    /** Moves Maya's foreground task behind the previous app without finishing Maya's screens. Main thread. */
    static boolean moveToBack() {
        Activity a = front;
        if (a != null && !a.isFinishing() && !a.isDestroyed()) {
            return a.moveTaskToBack(true);
        }
        for (Activity c : COUNTED.keySet()) {
            if (c != null && !c.isFinishing() && !c.isDestroyed()) {
                return c.moveTaskToBack(true);
            }
        }
        return false;
    }

    static void activityResumed(Activity a) {
        if (a != null && COUNTED.containsKey(a)) {
            front = a;
            keptOverScreenOff = false;
            bubbleFollows(0);
        }
    }

    static void activityPaused(Activity a) {
        if (front == a) {
            front = null;
            bubbleFollows(300);
        }
    }

    /**
     * A Maya activity started (from MayaApp's activity lifecycle callbacks, so screens that don't extend Screen are
     * counted too). Only a screen that has the user's whole display counts: not Maya in half of a split screen or in
     * a small window, not a screen on an agent's hidden display, and not the no-display or translucent helpers.
     */
    static void activityStarted(Activity a) {
        if (a == null || !fullScreen(a) || COUNTED.containsKey(a)) return; // (it stayed counted while the screen was off)
        COUNTED.put(a, Boolean.TRUE);
        keptOverScreenOff = false;
        if (open++ == 0) bubbleFollows(0);
    }

    /** A Maya activity stopped. */
    static void activityStopped(Activity a) {
        if (a == null || !COUNTED.containsKey(a)) return;
        // the phone's screen went off with Maya in front: it is still the screen the user comes back to, and uncounted
        // the bubble would pop in over it at the unlock, before onStart counts it again
        android.os.PowerManager pm = a.getSystemService(android.os.PowerManager.class);
        if (!a.isFinishing() && !a.isChangingConfigurations() && pm != null && !pm.isInteractive()) {
            keptOverScreenOff = true;
            return;
        }
        uncount(a);
    }

    /** Screen unlocked: if Maya stayed counted across screen-off and did not resume, drop the stale count. */
    static void onUnlocked() {
        if (!keptOverScreenOff || front != null) return;
        bubbleFollows(300, true);
    }

    /** A Maya activity was destroyed (including one kept counted over a dark screen). */
    static void activityDestroyed(Activity a) {
        if (a != null) uncount(a);
    }

    private static void uncount(Activity a) {
        if (COUNTED.remove(a) == null) return;
        if (front == a) front = null;
        // a moment later: a screen that rebuilds itself (a new theme) is gone for an instant, and the bubble would blink.
        // Going from one of Maya's screens to the next needs no wait: the next one starts before this one stops.
        if (--open <= 0) {
            open = 0;
            keptOverScreenOff = false;
            bubbleFollows(300);
        }
    }

    private static boolean fullScreen(Activity a) {
        if (a instanceof AssistActivity || a instanceof ShortcutActivity || a instanceof LiveFixActivity
                || a instanceof PhoneToolActivity || a instanceof WakeActivity) return false;
        android.view.Display d = a.getDisplay();
        return !((d != null && d.getDisplayId() != android.view.Display.DEFAULT_DISPLAY) || a.isInMultiWindowMode());
    }

    @Override
    protected void onDestroy() {
        STACK.remove(this);
        super.onDestroy();
    }

    private static void bubbleFollows(long ms) {
        bubbleFollows(ms, false);
    }

    private static void bubbleFollows(long ms, boolean clearStale) {
        MayaService svc = MayaService.get();
        if (svc == null) return;
        if (pendingBubble != null) svc.mainHandler().removeCallbacks(pendingBubble);
        pendingBubble = () -> {
            pendingBubble = null;
            if (clearStale && WaitingScreens.shouldClearStaleCountOnUnlock(keptOverScreenOff, front != null)) {
                COUNTED.clear();
                open = 0;
                keptOverScreenOff = false;
            }
            if (MayaService.get() == svc) svc.applyBubbleSetting();
        };
        if (ms <= 0) svc.mainHandler().post(pendingBubble);
        else svc.mainHandler().postDelayed(pendingBubble, ms);
    }

    /** Re-apply the theme in place (after a change made on this screen). */
    protected void rethemed() {
        Theme.apply(this);
        themeKey = Theme.key();
    }
}
