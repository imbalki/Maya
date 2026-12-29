package app.maya;

/**
 * When Maya's spoken reply stops because the owner left, and when it goes on. The stop is the owner's
 * act: never a fold or a pause by itself. Plain Java.
 */
final class LeaveSpeech {
    private LeaveSpeech() {
    }

    /** CLOSE_SYSTEM_DIALOGS extra {@code reason} values that mean Home or Recents, including gesture navigation. */
    static final String HOMEKEY = "homekey", RECENTAPPS = "recentapps", FS_GESTURE = "fs_gesture";

    enum Why {
        OWNER_HOME,
        OWNER_RECENTS,
        OWNER_BACK_OUT,
        OWNER_FOLD_BUBBLE,
        OWNER_CLOSE_BUBBLE,
        OWNER_SWITCH_APP,
        OWNER_TOUCH,
        MAYA_OPEN_APP,
        MAYA_FOLD_STEP,
        MAYA_HOME_BACK,
        FLOAT_TO_FULL,
        MAYA_SCREENS,
        SYSTEM_BOX,
        ROTATION,
        SCREEN_OFF,
        LIVE_VOICE
    }

    static boolean stops(Why why) {
        switch (why) {
            case OWNER_HOME:
            case OWNER_RECENTS:
            case OWNER_BACK_OUT:
            case OWNER_FOLD_BUBBLE:
            case OWNER_CLOSE_BUBBLE:
            case OWNER_SWITCH_APP:
            case OWNER_TOUCH:
                return true;
            default:
                return false;
        }
    }

    /** Live voice never stops for leaving. */
    static boolean hush(Why why, boolean liveVoice) {
        return !liveVoice && stops(why);
    }

    /**
     * A CLOSE_SYSTEM_DIALOGS reason is the owner pressing Home or Recents, unless Maya itself just pressed it.
     * Button nav sends homekey / recentapps. Gesture nav often still sends homekey; some launchers send recentapps
     * or fs_gesture for a swipe home.
     */
    static boolean ownerSystemLeave(String reason, boolean mayaPressed) {
        if (mayaPressed || reason == null) return false;
        return HOMEKEY.equals(reason) || RECENTAPPS.equals(reason) || FS_GESTURE.equals(reason);
    }

    /** Owner pressed Back and this Maya screen is the last one in the task: they left Maya. */
    static boolean ownerBackOut(boolean finishing, boolean taskRoot, boolean configChange) {
        return finishing && taskRoot && !configChange;
    }

    /** Android's permission question, installer, SystemUI, chooser or Play services: not the owner switching app. */
    static boolean systemBox(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(java.util.Locale.ROOT);
        return p.contains("permission") || p.contains("installer")
                || p.equals("com.android.systemui") || p.endsWith(".systemui")
                || p.equals("android") || p.contains("intentresolver")
                || p.equals("com.google.android.gms") || p.startsWith("com.google.android.gms.");
    }

    static final long ACTING_MS = 6_000;
    private static volatile long navUntil;
    private static volatile long openUntil;

    private static long now() {
        return android.os.SystemClock.elapsedRealtime();
    }

    /** Maya itself is about to press Home/Back/Recents as a step. */
    static void mayaNav() {
        navUntil = now() + ACTING_MS;
    }

    static boolean mayaNavNow() {
        return now() < navUntil;
    }

    /** Maya itself is about to open an app as a step. */
    static void mayaActing() {
        openUntil = now() + ACTING_MS;
    }

    static boolean mayaActingNow() {
        return now() < openUntil;
    }

    /** Maya's own leave (nav press or opening an app): the owner's Home still counts unless Maya pressed it. */
    static boolean mayaOwnLeave() {
        return mayaActingNow() || mayaNavNow();
    }

    /** The app she opened is in front: the acting window ends. A system dialog does not. */
    static void openedAppFront(boolean maya, String pkg) {
        if (!mayaActingNow()) return;
        if (maya || systemBox(pkg)) return;
        openUntil = 0;
    }

    static void resetForTest() {
        navUntil = 0;
        openUntil = 0;
    }
}
