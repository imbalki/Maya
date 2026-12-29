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

    /** Android's permission question or an installer: speech goes on. */
    static boolean systemBox(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(java.util.Locale.ROOT);
        return p.contains("permission") || p.contains("installer");
    }

    private static volatile long mayaUntil;

    /** Maya itself is about to press Home/Back/Recents or open an app as a step. */
    static void mayaActing() {
        mayaUntil = System.currentTimeMillis() + 1500;
    }

    static boolean mayaActingNow() {
        return System.currentTimeMillis() < mayaUntil;
    }
}
