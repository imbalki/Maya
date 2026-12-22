package app.maya;

import android.app.Application;
import android.content.Context;

/** The app's context, for code with no Context at hand (static helpers) that needs a string in the user's language. */
public class MayaApp extends Application {
    private static Context ctx;

    @Override
    public void onCreate() {
        super.onCreate();
        ctx = this;
        CrashNote.install(this); // phone test 19: a crash of Maya's own is named on the next start, its run marked failed
        // Maya starts (opened, or woken by the phone after a restart or an update): its accessibility service, if
        // Android dropped it and Maya may put it back
        MayaService.restoreAccess(this);
        StepLog.upgradeOnce(this); // AP-1, phone test 14: step pictures saved before this build's masking go, once
        // AP-6, phone test 24: vague Always rules go when Maya starts, not only when a rule is first checked
        app.maya.approvals.Approvals.cleanUpOnStart(this);
        app.maya.approvals.SafetyMode.load(this); // SM-1: "Fewer checks while testing" (on unless switched off)
        HomeShortcuts.routinesChanged(this); // routine buttons on the home screen: those of deleted routines greyed out
        // UX-x, phone test 8: the bubble keeps out of Maya's own screens; the Compose ones (first run, home, models,
        // settings) aren't Screens, so they are counted here (the bubble covered a Start button)
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityStarted(android.app.Activity a) {
                if (a instanceof androidx.activity.ComponentActivity) Screen.started(a);
                // phone test 13: the bubble keeps off Maya's own permission screens
                if (app.maya.ui.permission.PermissionPage.isOwnPermissionScreen(a.getClass().getSimpleName())) {
                    MayaService.ownPermissionScreen(1);
                }
            }

            @Override
            public void onActivityStopped(android.app.Activity a) {
                if (a instanceof androidx.activity.ComponentActivity) Screen.stopped(a);
                if (app.maya.ui.permission.PermissionPage.isOwnPermissionScreen(a.getClass().getSimpleName())) {
                    MayaService.ownPermissionScreen(-1);
                }
            }

            @Override
            public void onActivityDestroyed(android.app.Activity a) {
                if (a instanceof androidx.activity.ComponentActivity) Screen.destroyed(a);
            }

            @Override
            public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {
            }

            @Override
            public void onActivityResumed(android.app.Activity a) {
            }

            @Override
            public void onActivityPaused(android.app.Activity a) {
            }

            @Override
            public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {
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
