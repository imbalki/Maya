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

    /** One of Maya's own screens is open: the bubble can keep out of its way (see Bubble.applyEnabled). */
    static boolean anyOpen() {
        return open > 0;
    }

    /** The screens counted now (Maya's Compose screens too, see MayaApp: UX-x, phone test 8). */
    private static final java.util.Set<Activity> COUNTED = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    @Override
    protected void onStart() {
        super.onStart();
        started(this);
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopped(this);
    }

    @Override
    protected void onDestroy() {
        STACK.remove(this);
        destroyed(this);
        super.onDestroy();
    }

    /** One of Maya's screens started (main thread). Also for its Compose screens, which aren't Screens: see MayaApp. */
    static void started(Activity a) {
        if (COUNTED.contains(a)) return; // (it stayed counted while the phone's screen was off: see stopped)
        // only a screen that has the user's whole display: not Maya in half of a split screen or in a small window,
        // where the bubble belongs to the app beside it, and not a screen an agent opened on its hidden display
        android.view.Display d = a.getDisplay();
        if ((d != null && d.getDisplayId() != android.view.Display.DEFAULT_DISPLAY) || a.isInMultiWindowMode()) return;
        COUNTED.add(a);
        if (open++ == 0) bubbleFollows(0);
    }

    static void stopped(Activity a) {
        // the phone's screen went off with Maya in front: it is still the screen the user comes back to, and uncounted
        // the bubble would pop in over it at the unlock, before onStart counts it again
        android.os.PowerManager pm = a.getSystemService(android.os.PowerManager.class);
        if (COUNTED.contains(a) && !a.isFinishing() && !a.isChangingConfigurations() && pm != null && !pm.isInteractive()) return;
        uncount(a);
    }

    static void destroyed(Activity a) {
        uncount(a); // (one that was kept counted over a dark screen)
    }

    private static void uncount(Activity a) {
        if (!COUNTED.remove(a)) return;
        // a moment later: a screen that rebuilds itself (a new theme) is gone for an instant, and the bubble would blink.
        // Going from one of Maya's screens to the next needs no wait: the next one starts before this one stops.
        if (--open <= 0) {
            open = 0;
            bubbleFollows(300);
        }
    }

    private static void bubbleFollows(long ms) {
        MayaService svc = MayaService.get();
        if (svc != null) svc.mainHandler().postDelayed(() -> {
            if (MayaService.get() == svc) svc.applyBubbleSetting();
        }, ms);
    }

    /** Re-apply the theme in place (after a change made on this screen). */
    protected void rethemed() {
        Theme.apply(this);
        themeKey = Theme.key();
    }
}
