package app.maya;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Values the user gave for this job (their own words, or a found value they confirmed on a question card).
 * A link or amount that the user never gave is never used quietly: Maya asks one short question first, showing
 * where a found value came from and its date.
 */
final class References {
    private References() {
    }

    private static final Pattern LINK = Pattern.compile("(?i)https?://[^\\s<>\"')]+|www\\.[^\\s<>\"')]+");
    private static final Pattern AMOUNT = Pattern.compile(
            "(?i)(?:₹|rs\\.?|inr|\\$|usd)\\s*[0-9][0-9,]*(?:\\.[0-9]+)?"
                    + "|[0-9][0-9,]*(?:\\.[0-9]+)?\\s*(?:rupees|dollars|inr|usd|rs)\\b");

    static List<String> links(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        Matcher m = LINK.matcher(s);
        while (m.find()) {
            String u = m.group();
            while (u.endsWith(".") || u.endsWith(",") || u.endsWith(";") || u.endsWith(":") || u.endsWith("!")) {
                u = u.substring(0, u.length() - 1);
            }
            if (!u.isEmpty() && !out.contains(u)) out.add(u);
        }
        return out;
    }

    static List<String> amounts(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        Matcher m = AMOUNT.matcher(s);
        while (m.find()) {
            String a = m.group().trim();
            if (!a.isEmpty() && !out.contains(a)) out.add(a);
        }
        return out;
    }

    private static String digits(String s) {
        return s == null ? "" : s.replaceAll("[^0-9]", "");
    }

    private static String withoutScheme(String link) {
        String l = link.toLowerCase(Locale.ROOT);
        if (l.startsWith("https://")) l = l.substring(8);
        else if (l.startsWith("http://")) l = l.substring(7);
        return l;
    }

    /**
     * First link or amount in usedText that is not in the user's given words; null when every one was given.
     * Returns a short kind and value ("link https://...", "amount Rs 500").
     */
    static String firstNotGiven(String givenText, String usedText) {
        String g = givenText == null ? "" : givenText.toLowerCase(Locale.ROOT);
        for (String link : links(usedText)) {
            String l = link.toLowerCase(Locale.ROOT);
            if (!g.contains(l) && !g.contains(withoutScheme(l))) return "link " + link;
        }
        String gDigits = digits(g);
        for (String amount : amounts(usedText)) {
            String d = digits(amount);
            if (d.length() >= 2 && !gDigits.contains(d)) return "amount " + amount;
        }
        return null;
    }

    /** What the model is told when a mail tries to use a value the user didn't give. */
    static final String ASK_FIRST = "Don't put it in quietly. Call ask with one short question: if you found a "
            + "likely one, show it with where it came from and its date and let the user say yes; or ask the user "
            + "for it. Then carry on. Nothing opened and no draft was made.";

    // ------------------------------------------------------------------ confirmed answers

    private static final class Entry {
        final List<String> words = new ArrayList<>();
        long at;
    }

    private static final Map<String, Entry> CONFIRMED = new HashMap<>();
    private static final long KEEP_MS = 30 * 60_000L;

    private static String key(String chat, String run) {
        return String.valueOf(chat) + "\u0000" + String.valueOf(run);
    }

    private static void cleanup(long now) {
        CONFIRMED.entrySet().removeIf(e -> now - e.getValue().at > KEEP_MS || now < e.getValue().at - 60_000L);
    }

    private static void add(String chat, String run, String words) {
        if (words == null || words.trim().isEmpty()) return;
        String k = key(chat, run);
        Entry e = CONFIRMED.get(k);
        if (e == null) {
            e = new Entry();
            CONFIRMED.put(k, e);
        }
        e.at = System.currentTimeMillis();
        e.words.add(words.trim());
    }

    private static String inner(String answer) {
        int open = answer.indexOf('\u201c'), close = answer.lastIndexOf('\u201d');
        if (open >= 0 && close > open) return answer.substring(open + 1, close).trim();
        int c = answer.indexOf(':');
        return c >= 0 ? answer.substring(c + 1).trim() : answer.trim();
    }

    /** Records what the user said on a question card, so a value confirmed with yes (or typed) counts as given. */
    static synchronized void noteAnswer(String chat, String run, String question, String answer) {
        cleanup(System.currentTimeMillis());
        if (answer == null || !answer.startsWith("ANSWER")) return;
        String txt = inner(answer).toLowerCase(Locale.ROOT);
        if (txt.isEmpty() || txt.startsWith("no answer") || txt.contains("do not guess")) return;
        boolean neg = VoiceAnswers.refuses(txt) || VoiceAnswers.parse(txt) == VoiceAnswers.Heard.NO;
        if (neg) {
            if (!links(txt).isEmpty() || !amounts(txt).isEmpty()) add(chat, run, txt);
            return;
        }
        boolean yes = VoiceAnswers.parse(txt) == VoiceAnswers.Heard.YES
                || txt.matches(".*\\b(?:yes|yeah|yep|use|ok|okay|correct|send|sure|go ahead|that one|this one)\\b.*");
        if (yes) {
            add(chat, run, (question == null ? "" : question) + "\n" + txt);
        } else {
            add(chat, run, txt);
        }
    }

    /** The user's own words plus any found values they confirmed on a question card. */
    static synchronized String given(String chat, String run, String ownWords) {
        cleanup(System.currentTimeMillis());
        StringBuilder b = new StringBuilder(ownWords == null ? "" : ownWords);
        Entry e = CONFIRMED.get(key(chat, run));
        if (e != null) {
            for (String w : e.words) b.append('\n').append(w);
        }
        return b.toString();
    }

    static synchronized void clear(String chat, String run) {
        CONFIRMED.remove(key(chat, run));
    }
}
