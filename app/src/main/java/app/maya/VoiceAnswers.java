package app.maya;

/** S0 compile stub; piece S3 fills in spoken yes/no/once words and the approval rules for both live voices. */
final class VoiceAnswers {
    private VoiceAnswers() {
    }

    /** Fail safe: the empty base lets no spoken yes approve a card, including sends and calls. */
    static boolean spokenYesAllowed(MayaCards.Action action) {
        return false;
    }
}
