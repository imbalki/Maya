package app.maya;

/** S0 compile stub; piece E11 fills in the LiteRT link to OpenCode and compares it with llama.cpp. */
final class LiteRtEngine {
    private LiteRtEngine() {
    }

    /** The empty engine is never selected silently. */
    static boolean available(android.content.Context context) {
        return false;
    }
}
