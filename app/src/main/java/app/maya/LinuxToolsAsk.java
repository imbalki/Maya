package app.maya;

import java.util.ArrayList;
import java.util.List;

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

    /** Minimal chat message view for building the carry-on prompt on the JVM without Android dependencies. */
    static final class Entry {
        final boolean user;
        final boolean maya;
        final boolean carryOn;
        final String text;

        Entry(boolean user, boolean maya, boolean carryOn, String text) {
            this.user = user;
            this.maya = maya;
            this.carryOn = carryOn;
            this.text = text == null ? "" : text;
        }
    }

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

    /**
     * Builds the carry-on prompt sent to the AI when Linux tools are turned on later. Includes every pending user
     * request since the waiting turn AND what Maya promised to do, so nothing promised is dropped when another
     * message arrived in between.
     */
    static String carryOnPrompt(List<String> pendingRequests, String promisedStep) {
        List<String> reqs = new ArrayList<>();
        if (pendingRequests != null) {
            for (String r : pendingRequests) {
                String c = clip(r, 300);
                if (!c.isEmpty() && !reqs.contains(c)) reqs.add(c);
                if (reqs.size() >= 6) break;
            }
        }
        String promised = clip(promisedStep, 500);
        if (reqs.isEmpty() && promised.isEmpty()) return PROMPT;
        StringBuilder b = new StringBuilder(PROMPT);
        b.append(" Finish every pending part of the request and every step you promised, not only the newest message.");
        if (!reqs.isEmpty()) {
            b.append("\nPending request:");
            for (String r : reqs) b.append("\n- ").append(r);
        }
        if (!promised.isEmpty()) {
            b.append("\nPromised step:\n").append(promised);
        }
        return b.toString();
    }

    /**
     * Extracts pending user requests and Maya's promised reply from chat history starting at the turn where
     * {@code request_linux_tools} was called ({@code askedAtIndex}). {@code explicitPromised} (from the tool call)
     * is combined with Maya's reply from that turn when present.
     */
    static String buildCarryOnPrompt(List<Entry> messages, int askedAtIndex, String explicitPromised) {
        if (messages == null || messages.isEmpty()) {
            return carryOnPrompt(null, explicitPromised);
        }
        int n = messages.size();
        int anchor = Math.max(0, Math.min(askedAtIndex, n));
        // Walk back to the user message that started the turn where Linux tools were requested (and any consecutive
        // user messages right before it that were never answered yet).
        int start = anchor;
        for (int i = anchor - 1; i >= 0; i--) {
            Entry e = messages.get(i);
            if (e != null && e.user && !e.carryOn) {
                start = i;
                while (start > 0) {
                    Entry prev = messages.get(start - 1);
                    if (prev != null && prev.user && !prev.carryOn) start--;
                    else break;
                }
                break;
            }
        }
        List<String> reqs = new ArrayList<>();
        StringBuilder promised = new StringBuilder();
        String exp = clip(explicitPromised, 300);
        if (!exp.isEmpty()) promised.append(exp);
        for (int i = start; i < n; i++) {
            Entry e = messages.get(i);
            if (e == null) continue;
            String t = clip(e.text, 300);
            if (t.isEmpty()) continue;
            if (e.user && !e.carryOn) {
                reqs.add(t);
            } else if (e.maya) {
                if (promised.length() > 0 && !promised.toString().contains(t)) promised.append("\n");
                if (!promised.toString().contains(t)) promised.append(t);
            }
        }
        return carryOnPrompt(reqs, promised.toString());
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        String t = s.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (t.length() <= max) return t;
        return t.substring(0, max - 1).trim() + "…";
    }
}
