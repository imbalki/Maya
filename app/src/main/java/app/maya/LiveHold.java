package app.maya;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Live voice holds words back before sending: about 3.5 s without new words, and about 7 s when the sentence is
 * clearly unfinished. Plain Java rules with no Android.
 */
final class LiveHold {
    /** The longer wait when the last words clearly want more. */
    static final long UNFINISHED_MS = 7_000;

    /** Words that usually leave a sentence unfinished: articles, conjunctions, prepositions, possessives. */
    private static final Set<String> HANGING = new HashSet<>(Arrays.asList(
            "for", "to", "and", "the", "a", "an", "with", "from", "of", "in", "on", "at", "by", "or", "but",
            "my", "your", "our", "their", "his", "its", "than", "then",
            "as", "about", "into", "onto", "over", "under", "between", "without", "through", "during", "before",
            "after", "until", "while", "if", "because",
            // verb phrases that want an object
            "want", "wants", "wanted", "want to", "want you to", "i want to", "i want you to",
            "need", "needs", "needed", "need to", "needs to", "going to", "going", "have to", "has to", "had to",
            "used to", "able to", "trying to", "try to", "trying", "like to", "would like", "would like to",
            "plan to", "planning to", "looking for", "look for", "find", "scout for", "search for",
            "could you", "can you", "would you", "let's", "lets",
            // a few obvious Hindi and Tamil endings
            "ke liye", "aur", "ko", "se", "mein", "ka", "ki", "mera", "meri",
            "ku", "kku", "matrum", "en", "enoda",
            "और", "के लिए", "को", "से", "में", "का", "की", "मेरा", "मेरी",
            "மற்றும்", "க்கு", "கு", "என்", "எனது"));

    private static final Set<String> ON_IN_VERBS = new HashSet<>(Arrays.asList(
            "turn", "turns", "turned", "turning", "switch", "switches", "switched", "switching", "put", "puts", "putting"));
    private static final Set<String> PREPOSITIONS = new HashSet<>(Arrays.asList(
            "to", "for", "with", "from", "of", "in", "on", "at", "by", "about", "into", "onto", "over", "under",
            "between", "without", "through", "during", "before", "after", "until"));
    private static final Set<String> QUESTION_STARTS = new HashSet<>(Arrays.asList(
            "what", "whats", "who", "whos", "where"));

    private LiveHold() {
    }

    /** True when the words end like a sentence that is not finished yet. */
    static boolean clearlyUnfinished(String words) {
        String s = normalize(words);
        if (s.isEmpty()) return false;
        String[] w = s.split(" ");
        String last = w[w.length - 1];
        // "what is it for", "who is it from", "where are you from": a question ending in a preposition is whole
        if (QUESTION_STARTS.contains(w[0]) && PREPOSITIONS.contains(last)) return false;
        // "turn it on", "turn the light on", "switch it on", "put it in": the on/in finishes the verb phrase
        if (("on".equals(last) || "in".equals(last)) && hasVerbBefore(w, ON_IN_VERBS)) return false;
        for (int n = Math.min(4, w.length); n >= 1; n--) {
            StringBuilder tail = new StringBuilder();
            for (int i = w.length - n; i < w.length; i++) {
                if (tail.length() > 0) tail.append(' ');
                tail.append(w[i]);
            }
            if (HANGING.contains(tail.toString())) return true;
        }
        return false;
    }

    private static boolean hasVerbBefore(String[] w, Set<String> verbs) {
        for (int i = 0; i < w.length - 1; i++) if (verbs.contains(w[i])) return true;
        return false;
    }

    /** How long to wait after the last new word before sending. A longer Settings pause is kept. */
    static long pauseMs(String words, long settingMs) {
        long base = settingMs > 0 ? settingMs : LiveTurns.PAUSE_MS;
        return clearlyUnfinished(words) ? Math.max(LiveTurns.UNFINISHED_MS, base) : base;
    }

    static boolean due(String words, long sinceWordsMs, long settingMs) {
        return sinceWordsMs >= pauseMs(words, settingMs);
    }

    /**
     * A short, complete answer to a waiting question ("yes", "two", one of its choices) is sent without the hold.
     */
    static boolean shortAnswer(String words, List<String> options) {
        String s = normalize(words);
        if (s.isEmpty()) return false;
        if (options != null) {
            for (String o : options) {
                if (s.equals(normalize(o))) return true;
            }
        }
        return s.split(" ").length <= 3 && !clearlyUnfinished(s);
    }

    /** Joins words from two recogniser runs without doubling the same text. */
    static String join(String first, String next) {
        String a = first == null ? "" : first.trim();
        String b = next == null ? "" : next.trim();
        if (a.isEmpty()) return b;
        if (b.isEmpty() || b.equals(a)) return a;
        String al = a.toLowerCase(Locale.ROOT), bl = b.toLowerCase(Locale.ROOT);
        if (bl.startsWith(al + " ")) return b;
        if (al.startsWith(bl + " ")) return a;
        return a + " " + b;
    }

    private static String normalize(String text) {
        if (text == null) return "";
        String s = text.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{Punct}।]+$", "")
                .replaceAll("\\s+", " ")
                .trim();
        return s;
    }
}
