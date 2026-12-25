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
        SafetyMode.load(this); // Maya: "Fewer checks while testing" (on unless the user turned it off)
        // Maya starts (opened, or woken by the phone after a restart or an update): its accessibility service, if
        // Android dropped it and Maya may put it back
        MayaService.restoreAccess(this);
        HomeShortcuts.routinesChanged(this); // routine buttons on the home screen: those of deleted routines greyed out
        // Carry on an interrupted early download (does nothing on a fresh install where nobody started it).
        EarlyDownload.resumeIfPending(this);
        // Refresh OpenCode's free model list and prices early off the main thread so waiting is rare.
        FreeModels.warmUp(this);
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
