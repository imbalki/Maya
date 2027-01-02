package app.maya;

/**
 * Nothing acts on the phone's own screen or reads it while the person has control. A call that was already under way when
 * they took it stops at its next look or touch, also when they have handed back meanwhile: what it knew of the screen,
 * and any OK it got for it, is from before. Tools.call0 opens and closes this around each such call (one thread each).
 */
final class HandBack {
    /** Not an Exception, so that no step's own error handling takes it for a failed step and goes on. */
    static final class Taken extends Error {
        Taken() {
            super("the user took control", null, false, false);
        }
    }

    /** {the takeovers there had been when the call began, 1 once it has acted}; none: not a call on the real screen. */
    private static final ThreadLocal<long[]> CALL = new ThreadLocal<>();
    /** The same of this thread's call that just ended. */
    private static final ThreadLocal<long[]> DONE = new ThreadLocal<>();
    private static final ThreadLocal<Runnable> ON_ACTION = new ThreadLocal<>();
    /** How often the person took control, and whether they have it now. */
    private static volatile long takeovers;
    private static volatile boolean taken;

    private HandBack() {
    }

    static void set(boolean on) {
        if (on && !taken) takeovers++;
        taken = on;
    }

    static boolean taken() {
        return taken;
    }

    static long takeovers() {
        return takeovers;
    }

    static void begin() {
        CALL.set(new long[]{takeovers, 0});
        if (taken) throw new Taken();
    }

    static void onAction(Runnable onAction) {
        ON_ACTION.set(onAction);
    }

    static void end() {
        long[] c = CALL.get();
        if (c != null) DONE.set(c);
        CALL.remove();
        ON_ACTION.remove();
    }

    /** The call that just ended goes on for its last look (the fresh screen in its answer): not after a takeover. */
    static void again() {
        long[] c = DONE.get();
        if (c == null) return; // (not a call on the real screen)
        CALL.set(c);
        look();
    }

    /** A new call: nothing of the one before. */
    static void forget() {
        DONE.remove();
    }

    /** This call may have changed something already. */
    static boolean acted() {
        long[] c = CALL.get();
        return c != null && c[1] != 0;
    }

    /** Before a look at the screen, and after it: a look the person's use fell into isn't passed on. */
    static void look() {
        long[] c = CALL.get();
        if (c != null && (taken || takeovers != c[0])) throw new Taken();
    }

    /** Right before anything is done on the phone. */
    static void act() {
        look();
        long[] c = CALL.get();
        if (c != null) c[1] = 1;
        Runnable onAction = ON_ACTION.get();
        if (onAction != null) onAction.run();
    }

    static final String KEEP = "The user used the phone themselves and may have changed things. Keep what they changed, do not undo "
            + "it, and carry on from this screen.";

    /** What a phone call that waited answers, above the fresh screen. */
    static String line(String tool, boolean acted) {
        return "HANDED BACK: " + KEEP + ("read_screen".equals(tool) ? "" : acted
                ? " \"" + tool + "\" was cut short: some of it may already be done, so check on this screen before you do any of it again."
                : " \"" + tool + "\" was not done: do it only if it still fits this screen.")
                + " This is not an approval of anything: what needed the user's OK still needs it.";
    }

    /** The same for a call that gave up waiting. */
    static String waiting(String tool, boolean acted) {
        return "PAUSED: the user has taken control of the phone. " + (acted
                ? "\"" + tool + "\" was cut short: some of it may already be done. " : "Nothing was done. ")
                + "Don't use other phone tools; call read_screen to keep waiting until they hand it back.";
    }
}
