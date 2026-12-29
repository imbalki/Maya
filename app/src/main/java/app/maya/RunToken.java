package app.maya;

/**
 * Whether a helper's run token is still the chat's latest. An event posted with an older token belongs to a run
 * that has already been replaced (a new ask, the answer turn after a halt) and must not end or mark the newer one.
 * Plain Java.
 */
final class RunToken {
    private RunToken() {
    }

    /** True when this process has a latest run for the chat and {@code shown} is a different token. */
    static boolean stale(String latest, String shown) {
        return shown != null && latest != null && !shown.equals(latest);
    }
}
