package app.maya;

import android.app.Activity;
import android.app.Application;
import android.content.Context;

/** The app's context, for code with no Context at hand (static helpers) that needs a string in the user's language. */
public class MayaApp extends Application {
    private static Context ctx;

    @Override
    public void onCreate() {
        super.onCreate();
        ctx = this;
        // Maya starts (opened, or woken by the phone after a restart or an update): its accessibility service, if
        // Android dropped it and Maya may put it back
        MayaService.restoreAccess(this);
        HomeShortcuts.routinesChanged(this); // routine buttons on the home screen: those of deleted routines greyed out
        // Carry on an interrupted early download (does nothing on a fresh install where nobody started it).
        EarlyDownload.resumeIfPending(this);
        // Refresh OpenCode's free model list and prices early off the main thread so waiting is rare.
        FreeModels.warmUp(this);
        // Which languages the on-device recogniser has: asked now, so a tap on a mic never waits for it
        OnDeviceSpeech.refresh(this);
        // Count every Maya screen in front (old Screen subclasses and the newer Maya activities alike) so the floating
        // bubble stays hidden over any of Maya's own full screens and comes back when another app is in front.
        registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            public void onActivityCreated(Activity a, android.os.Bundle b) {
            }

            public void onActivityStarted(Activity a) {
                Screen.activityStarted(a);
            }

            public void onActivityResumed(Activity a) {
                Screen.activityResumed(a);
            }

            public void onActivityPaused(Activity a) {
                Screen.activityPaused(a);
            }

            public void onActivityStopped(Activity a) {
                Screen.activityStopped(a);
            }

            public void onActivitySaveInstanceState(Activity a, android.os.Bundle b) {
            }

            public void onActivityDestroyed(Activity a) {
                Screen.activityDestroyed(a);
            }
        });
    }

    static Context context() {
        return ctx;
    }

    /** String resource id in the app's language, formatted with args if there are any. */
    static String str(int id, Object... args) {
        return args.length == 0 ? ctx.getString(id) : ctx.getString(id, args);
    }

    /** Plural resource id for the count n, formatted with args (usually n itself). */
    static String plural(int id, int n, Object... args) {
        return ctx.getResources().getQuantityString(id, n, args);
    }
}
