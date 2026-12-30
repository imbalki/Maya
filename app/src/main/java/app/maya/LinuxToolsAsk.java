package app.maya;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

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

    /** Read-only, wait, or meta tools that do not represent a completed side-effect action. */
    private static final Set<String> NON_ACTION_TOOLS = new HashSet<>(Arrays.asList(
            "read_screen", "screenshot", "list_apps", "contacts_search", "wait", "wait_for", "find",
            "collect", "device_status", "location", "notifications", "media", "calendar_events",
            "call_log", "sms_list", "clipboard_read", "browser_read", "browser_tabs", "browser_screenshot",
            "request_linux_tools", "notify", "ask", "point_out",
            "read", "grep", "glob", "websearch", "webfetch", "web_search", "web_fetch", "fetch",
            "show_prices", "read_shop_page", "todowrite", "toolsearch"
    ));

    /** Minimal chat message view for building the carry-on prompt on the JVM without Android dependencies. */
    static final class Entry {
        final boolean user;
        final boolean maya;
        final boolean carryOn;
        final boolean doneStep;
        final String tool;
        final String text;

        Entry(boolean user, boolean maya, boolean carryOn, String text) {
            this(user, maya, carryOn, false, "", text);
        }

        Entry(boolean user, boolean maya, boolean carryOn, boolean doneStep, String tool, String text) {
            this.user = user;
            this.maya = maya;
            this.carryOn = carryOn;
            this.doneStep = doneStep;
            this.tool = tool == null ? "" : tool;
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
     * Builds the carry-on prompt sent to the AI when Linux tools are turned on later. Includes only unfinished user
     * requests, the promised step, and any already-done steps marked "already done, do not repeat" so a text, call,
     * mail, note or order already done is never done or asked again.
     */
    static String carryOnPrompt(List<String> pendingRequests, String promisedStep) {
        return carryOnPrompt(pendingRequests, promisedStep, null);
    }

    static String carryOnPrompt(List<String> pendingRequests, String promisedStep, List<String> doneSteps) {
        List<String> reqs = new ArrayList<>();
        if (pendingRequests != null) {
            for (String r : pendingRequests) {
                String c = clip(r, 300);
                if (!c.isEmpty() && !reqs.contains(c)) reqs.add(c);
                if (reqs.size() >= 6) break;
            }
        }
        String promised = clip(promisedStep, 500);
        List<String> done = new ArrayList<>();
        if (doneSteps != null) {
            for (String d : doneSteps) {
                String c = clip(d, 200);
                if (!c.isEmpty() && !done.contains(c)) done.add(c);
                if (done.size() >= 8) break;
            }
        }
        if (reqs.isEmpty() && promised.isEmpty() && done.isEmpty()) return PROMPT;
        StringBuilder b = new StringBuilder(PROMPT);
        b.append(" Carry on only with what is unfinished (not only the newest message).");
        b.append(" Do not repeat or ask again for any text, call, mail, note, order, or other step already done.");
        if (!reqs.isEmpty()) {
            b.append("\nPending request:");
            for (String r : reqs) b.append("\n- ").append(r);
        }
        if (!promised.isEmpty()) {
            b.append("\nPromised step:\n").append(promised);
        }
        if (!done.isEmpty()) {
            b.append("\nAlready done, do not repeat:");
            for (String d : done) b.append("\n- ").append(d);
        }
        return b.toString();
    }

    /**
     * Extracts only unfinished work from chat history starting at the turn where {@code request_linux_tools} was
     * called ({@code askedAtIndex}): the user request that needed the tools, the promised step, any trailing
     * unanswered user message, and any already-completed steps (texts, calls, mail, notes, orders) marked
     * "already done, do not repeat". Later turns that already completed are never pulled into pending requests or
     * promised steps.
     */
    static String buildCarryOnPrompt(List<Entry> messages, int askedAtIndex, String explicitPromised) {
        if (messages == null || messages.isEmpty()) {
            return carryOnPrompt(null, explicitPromised, null);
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
        List<String> doneSteps = new ArrayList<>();
        StringBuilder askedMaya = new StringBuilder();
        String exp = clip(explicitPromised, 300);

        // 1. The turn that requested Linux tools: its user request(s), its done steps, and its own Maya reply.
        int i = start;
        while (i < n) {
            Entry e = messages.get(i);
            if (e == null) { i++; continue; }
            if (e.user && !e.carryOn) {
                String t = clip(e.text, 300);
                if (!t.isEmpty()) reqs.add(t);
                i++;
            } else {
                break;
            }
        }
        while (i < n) {
            Entry e = messages.get(i);
            if (e == null) { i++; continue; }
            if (e.user && !e.carryOn) break; // next turn begins here
            String t = clip(e.text, 300);
            if (!t.isEmpty()) {
                if (e.doneStep && isActionStep(e.tool, t)) {
                    doneSteps.add(t);
                } else if (e.maya) {
                    if (askedMaya.length() > 0 && !askedMaya.toString().contains(t)) askedMaya.append("\n");
                    if (!askedMaya.toString().contains(t)) askedMaya.append(t);
                }
            }
            i++;
        }

        // 2. Any later messages before Linux tools were turned on:
        //    - If a later turn already has a Maya reply or completed action, it is finished: never pull it into
        //      Pending request or Promised step (only record its completed action steps as already done).
        //    - If a trailing user message has no reply and no completed action yet, it is still unfinished.
        while (i < n) {
            List<String> turnReqs = new ArrayList<>();
            boolean handled = false;
            while (i < n) {
                Entry e = messages.get(i);
                if (e == null) { i++; continue; }
                if (e.user && !e.carryOn) {
                    String t = clip(e.text, 300);
                    if (!t.isEmpty()) turnReqs.add(t);
                    i++;
                } else {
                    break;
                }
            }
            while (i < n) {
                Entry e = messages.get(i);
                if (e == null) { i++; continue; }
                if (e.user && !e.carryOn) break;
                String t = clip(e.text, 300);
                if (e.maya && !t.isEmpty()) {
                    handled = true;
                } else if (e.doneStep && !t.isEmpty() && isActionStep(e.tool, t)) {
                    handled = true;
                    doneSteps.add(t);
                }
                i++;
            }
            if (!handled) {
                reqs.addAll(turnReqs);
            }
        }

        String promised = !exp.isEmpty() ? exp : askedMaya.toString();
        return carryOnPrompt(reqs, promised, doneSteps);
    }

    private static boolean isActionStep(String tool, String text) {
        if (text == null || text.isEmpty()) return false;
        String lowTool = tool == null ? "" : tool.trim().toLowerCase(Locale.ROOT);
        String lowText = text.toLowerCase(Locale.ROOT);
        if (!lowTool.isEmpty()) {
            if (NON_ACTION_TOOLS.contains(lowTool)) return false;
            if ("confirm".equals(lowTool)) {
                return text.startsWith("✓") || lowText.contains("approved");
            }
            return true;
        }
        return !lowText.startsWith("asking")
                && !lowText.startsWith("denied")
                && !lowText.startsWith("change requested")
                && !lowText.startsWith("answering now")
                && !lowText.startsWith("interrupted")
                && !lowText.startsWith("continuing")
                && !lowText.startsWith("note passed")
                && !lowText.startsWith("reading screen")
                && !lowText.startsWith("taking screenshot")
                && !lowText.startsWith("waiting");
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        String t = s.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (t.length() <= max) return t;
        return t.substring(0, max - 1).trim() + "…";
    }
}
