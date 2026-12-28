package app.maya;

/**
 * Rules for asking the user to turn on Linux tools before a job that needs them (C5). Plain Java so they are tested
 * on the JVM: only a tap on "Turn on" turns them on, and once they are on after the AI asked, Maya sends the AI one
 * carry-on message of its own (never shown as if the user wrote it), after the present turn has ended cleanly.
 */
final class LinuxToolsAsk {
    private LinuxToolsAsk() {
    }

    /** What the AI gets in Maya's own carry-on message (shown in the chat as a note, not the user's words). */
    static final String PROMPT = "Linux tools are on now. Carry on with what the user asked.";

    /** Only a physical tap on the Turn on button turns them on: never speech, typing, a notification or an auto-pass. */
    static boolean turnsOn(CardAnswer.Answer a, String turnOnLabel) {
        return a != null && a.approved && a.origin == CardAnswer.Origin.TAP
                && turnOnLabel != null && turnOnLabel.equals(a.text);
    }

    /** Maya carries on only when the AI asked for Linux tools for a waiting job and the person has just turned them on. */
    static boolean shouldCarryOn(boolean asked, boolean wasOn, boolean on) {
        return asked && !wasOn && on;
    }

    /** Now when the turn is over, else when the running turn ends. */
    static boolean sendNow(boolean running) {
        return !running;
    }

    /** The turn ended cleanly: carry on then (not after Stop or a failure). */
    static boolean sendAfterRun(String outcome) {
        return outcome == null || outcome.isEmpty();
    }
}
