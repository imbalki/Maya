package app.maya;

/** S0 compile stub; piece S2 fills in exact, full contact-name lookup and just-in-time contacts permission. */
final class ContactNames {
    private ContactNames() {
    }

    /** Null means the name is not verified: callers must ask without offering Always. No partial-name matching. */
    static String exactName(android.content.Context context, String displayedName) {
        return null;
    }
}
