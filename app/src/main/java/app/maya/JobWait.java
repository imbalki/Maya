package app.maya;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Spoken or typed words while a job runs: a change to this job goes to the agent now; a new job waits until this one
 * is done; if that is unclear, the agent asks. None of the words are dropped.
 */
final class JobWait {
    enum Kind { CHANGE, NEW, ASK }

    private static final Pattern CHANGE = Pattern.compile(
            "(?i)(?<!\\p{L})(stop|cancel|abort|instead|actually|never mind|nevermind|skip this|change this|not that|don't|dont)(?!\\p{L})");
    private static final Pattern NEW = Pattern.compile(
            "(?i)(?<!\\p{L})(after that|after this|afterwards|when you're done|when you are done|when done|a new job|another job|separately)(?!\\p{L})");

    private JobWait() {
    }

    static Kind kind(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return Kind.ASK;
        boolean change = CHANGE.matcher(t).find();
        boolean neu = NEW.matcher(t).find();
        if (change && neu) return Kind.ASK;
        if (change) return Kind.CHANGE;
        if (neu) return Kind.NEW;
        return Kind.ASK;
    }

    static boolean now(String text) {
        return kind(text) != Kind.NEW;
    }

    static String wrap(String text) {
        String t = text == null ? "" : text.trim();
        Kind k = kind(t);
        if (k == Kind.CHANGE) return "a change to this job: " + t;
        if (k == Kind.ASK) return "ask: is this a change to this job, or a new job to do after? " + t;
        return t;
    }

    /** Moves CHANGE and ASK items out, wrapped for the agent, leaving NEW jobs in notes in order. */
    static List<String> takeNow(List<String> notes) {
        List<String> now = new ArrayList<>();
        if (notes == null) return now;
        List<String> later = new ArrayList<>();
        for (String n : notes) {
            if (now(n)) now.add(wrap(n));
            else later.add(n);
        }
        notes.clear();
        notes.addAll(later);
        return now;
    }

    static String waitingLine(List<String> items) {
        if (items == null || items.isEmpty()) return "";
        StringBuilder b = new StringBuilder("Waiting:");
        int n = 0;
        for (String t : items) {
            String s = shortItem(t);
            if (s.isEmpty()) continue;
            n++;
            b.append(' ').append(n).append(". ").append(s);
        }
        return n == 0 ? "" : b.toString();
    }

    static String nextJob(List<String> items) {
        if (items == null || items.isEmpty()) return "";
        StringBuilder b = new StringBuilder("Do these next, in order:");
        int n = 0;
        for (String t : items) {
            String s = shortItem(t);
            if (s.isEmpty()) continue;
            n++;
            b.append('\n').append(n).append(". ").append(s);
        }
        return n == 0 ? "" : b.toString();
    }

    private static String shortItem(String t) {
        if (t == null) return "";
        String s = t.trim();
        int nl = s.indexOf('\n');
        if (nl >= 0) s = s.substring(0, nl).trim();
        return s;
    }
}
