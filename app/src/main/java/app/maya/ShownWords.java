package app.maya;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The words of the part of speech now being heard, so that none shown is lost when the recognizer drops them: its
 * next partial holds other words, or its result comes back empty or much shorter. They then stay, before the new
 * words, and {@link #lost} says so. A later text that has them again takes their place. Plain Java.
 */
final class ShownWords {
    /** Fewer words than this are rewritten too freely to judge. */
    private static final int JUDGED = 3;
    /** This many words gone is a loss even where most of a long part is still there. */
    private static final int GONE = 5;
    /** This much the same start, and the new text is the same part, its start not to be written twice. */
    private static final int SHARED = 3;
    private static final String[] NUMBERS = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight",
            "nine", "ten", "eleven", "twelve"};

    /** Words the recognizer dropped, kept as they were; "" for none. */
    private String held = "";
    /** How many words at the start of the recognizer's text are in {@link #held} already. */
    private int skip;
    /** The recognizer's last text of the open part. */
    private String last = "";
    private boolean lost;

    /** A partial: what to show for the open part. */
    String partial(String text) {
        if (blank(text)) return open();
        if (!held.isEmpty() && hasAgain(held, text)) {
            held = "";
            skip = 0;
        } else if (isLoss(last, text)) {
            lost = true;
            held = open();
            int shared = sharedStart(words(last), words(text));
            skip = shared >= SHARED ? shared : 0;
        }
        last = text.trim();
        return open();
    }

    /**
     * A part's result: its final text. A late result for words dropped earlier leaves the newer part open (see
     * {@link #open}).
     */
    String result(String text) {
        String out;
        if (blank(text)) {
            out = open();
            if (!out.isEmpty()) lost = true;
        } else if (!held.isEmpty() && hasAgain(held, text) && !holds(text, drop(last, skip))) {
            held = ""; // (the late result of the earlier words: the newer part goes on)
            skip = 0;
            return text.trim();
        } else {
            out = partial(text);
        }
        held = last = "";
        skip = 0;
        return out;
    }

    /**
     * The last text there will be (not a segment's): a late result comes with the newer words still open, in the
     * order spoken, and nothing stays open.
     */
    String finalResult(String text) {
        String newer = drop(last, skip); // (taken first: without what the dropped words already had of it)
        String out = result(text);
        if (!last.isEmpty()) { // (the late case: the newer part was left open)
            out = MicRules.join(out, newer);
            held = last = "";
            skip = 0;
        }
        return out;
    }

    /** What is shown of the part still open; "" when none. */
    String open() {
        return MicRules.join(held, drop(last, skip));
    }

    /** Words that were shown had vanished from the recognizer's text. */
    boolean lost() {
        return lost;
    }

    /**
     * Whether words of before are gone from after, not just corrected: most of them, or many, aren't found in order in
     * the same stretch of the new text. Case, punctuation and small numbers written as digits don't count.
     */
    static boolean isLoss(String before, String after) {
        List<String> a = words(before), b = words(after);
        if (a.size() < JUDGED) return false;
        // (only where they stood: a longer new part's "the" or "for" is not the old one's)
        if (b.size() > a.size() + 2) b = b.subList(0, a.size() + 2);
        int found = inOrder(a, b);
        return found * 2 < a.size() || a.size() - found >= GONE;
    }

    /** The dropped words are in the new text after all: stricter than "no loss", as they'd be let go of. */
    private static boolean hasAgain(String dropped, String text) {
        List<String> a = words(dropped), b = words(text);
        if (b.size() > a.size() + 2) b = b.subList(0, a.size() + 2);
        int found = inOrder(a, b);
        return a.size() - found < 3 && found * 2 >= a.size();
    }

    /** Whether at least half of the part's words are anywhere in the text, in order. */
    private static boolean holds(String text, String part) {
        List<String> a = words(part);
        return inOrder(a, words(text)) * 2 >= a.size();
    }

    /** How many of a's words are in b in the same order (longest common subsequence). */
    private static int inOrder(List<String> a, List<String> b) {
        int[] row = new int[b.size() + 1];
        for (String word : a) {
            int diagonal = 0;
            for (int j = 1; j <= b.size(); j++) {
                int above = row[j];
                row[j] = word.equals(b.get(j - 1)) ? diagonal + 1 : Math.max(above, row[j - 1]);
                diagonal = above;
            }
        }
        return row[b.size()];
    }

    /** How many of b's first words are a's start, over corrections of a word or two. */
    private static int sharedStart(List<String> a, List<String> b) {
        int i = 0, j = 0, shared = 0;
        search:
        while (i < a.size() && j < b.size()) {
            for (int gap = 0; gap <= 4; gap++) {
                for (int x = Math.max(0, gap - 2); x <= Math.min(2, gap); x++) {
                    int y = gap - x;
                    if (i + x < a.size() && j + y < b.size() && a.get(i + x).equals(b.get(j + y))) {
                        i += x + 1;
                        j += y + 1;
                        shared = j;
                        continue search;
                    }
                }
            }
            break;
        }
        return shared;
    }

    /** The words to compare: letters and digits only, lower case; punctuation alone is no word. */
    private static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String raw : text.trim().split("\\s+")) {
            String word = plain(raw);
            if (!word.isEmpty()) out.add(word);
        }
        return out;
    }

    private static String plain(String raw) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            int type = Character.getType(ch);
            if (Character.isLetterOrDigit(ch) || type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK) s.append(ch);
        }
        String word = s.toString().toLowerCase(Locale.ROOT);
        for (int n = 0; n < NUMBERS.length; n++) if (NUMBERS[n].equals(word)) return Integer.toString(n);
        return word;
    }

    /** The text without its first n words. */
    private static String drop(String text, int n) {
        if (n == 0) return text;
        StringBuilder out = new StringBuilder();
        int seen = 0;
        for (String raw : text.trim().split("\\s+")) {
            if (seen >= n) out.append(out.length() == 0 ? "" : " ").append(raw);
            else if (!plain(raw).isEmpty()) seen++;
        }
        return out.toString();
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
