package app.maya;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The words of the part of speech now being heard, so that none shown is lost when the recognizer drops them: its
 * next partial holds other words, or its result comes back empty or much shorter. They then stay, before the new
 * words, and {@link #lost} says so. A later text that has them again takes their place. Plain Java.
 */
final class ShownWords {
    /** This much the same start, and the new text is the same part, its start not to be written twice. */
    private static final int SHARED = 3;
    private static final String[] NUMBERS = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight",
            "nine", "ten", "eleven", "twelve"};
    private static final Set<String> FILLER = new HashSet<>(Arrays.asList("a", "an", "the", "um", "uh", "er", "ah",
            "hmm", "mm", "oh", "like", "please", "just", "so", "well"));
    /** Small function words: dropping one does not hold a request. */
    private static final Set<String> SMALL = new HashSet<>(Arrays.asList("and", "for", "are", "is", "of", "in", "on",
            "at", "to", "go", "up", "was", "has", "but"));
    private static final Set<String> NUMBER_WORDS = new HashSet<>(Arrays.asList("thirteen", "fourteen", "fifteen",
            "sixteen", "seventeen", "eighteen", "nineteen", "twenty", "thirty", "forty", "fifty", "sixty", "seventy",
            "eighty", "ninety", "hundred", "thousand", "lakh", "crore", "million", "billion"));
    private static final Set<String> SCALE = new HashSet<>(Arrays.asList("hundred", "thousand", "lakh", "crore",
            "million", "billion"));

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
        if (!held.isEmpty() && !isLoss(held, text)) {
            held = "";
            skip = 0;
            lost = false;
        } else if (isLoss(last, text)) {
            lost = true;
            held = open();
            int shared = sharedStart(words(last), words(text));
            skip = keepSkip(shared, text);
            // one unspaced token shortened (no Latin word boundary): keep held, do not write the stub twice
            if (skip == 0 && words(last).size() == 1 && words(text).size() == 1 && shorterUnspaced(last, text)) {
                skip = 1;
            }
        } else if (!held.isEmpty()) {
            skip = keepSkip(sharedStart(words(held), words(text)), text);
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
        } else if (!held.isEmpty() && !isLoss(held, text) && !holds(text, drop(last, skip))) {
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
     * Whether words of before are gone from after, not just corrected: gone with nothing in their place, clearly
     * fewer than came, or most of the shown words gone. A replacement of about as many words, including three or four
     * in a longer sentence that still matches, is not a loss.
     */
    static boolean isLoss(String before, String after) {
        List<String> a = numberFold(alignTokens(before)), b = numberFold(alignTokens(after));
        if (a.isEmpty()) return false;
        if (b.isEmpty()) return true;
        boolean[] ma = new boolean[a.size()], mb = new boolean[b.size()];
        markLcs(a, b, ma, mb);
        List<String> shown = numberFold(words(before));
        if (shown.size() >= 3 && inOrder(shown, numberFold(words(after))) * 2 < shown.size()) return true;
        boolean byLetters = letterAligned(before);
        int i = 0, j = 0;
        while (i < a.size() || j < b.size()) {
            int i0 = i, j0 = j;
            while (i < a.size() && !ma[i]) i++;
            while (j < b.size() && !mb[j]) j++;
            int meaningfulGone = 0;
            for (int k = i0; k < i; k++) if (meaningful(a.get(k), byLetters)) meaningfulGone++;
            int gone = i - i0;
            int came = j - j0;
            if (came == 0 && meaningfulGone >= 1) return true;
            if (meaningfulGone >= 1 && gone - came >= 2) return true;
            if (i < a.size() && j < b.size()) {
                i++;
                j++;
            } else break;
        }
        return false;
    }

    /** Spoken number phrases and digits compare as one token. */
    private static List<String> numberFold(List<String> in) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < in.size(); ) {
            if (numberish(in.get(i))) {
                out.add("0");
                String last = in.get(i);
                i++;
                while (i < in.size()) {
                    if (numberish(in.get(i))) {
                        last = in.get(i);
                        i++;
                    } else if ("and".equals(in.get(i)) && SCALE.contains(last)
                            && i + 1 < in.size() && numberish(in.get(i + 1))) {
                        i++;
                    } else break;
                }
            } else {
                out.add(in.get(i++));
            }
        }
        return out;
    }

    private static void markLcs(List<String> a, List<String> b, boolean[] ma, boolean[] mb) {
        int n = a.size(), m = b.size();
        int[][] dp = new int[n + 1][m + 1];
        for (int x = 1; x <= n; x++) {
            for (int y = 1; y <= m; y++) {
                dp[x][y] = a.get(x - 1).equals(b.get(y - 1)) ? dp[x - 1][y - 1] + 1
                        : Math.max(dp[x - 1][y], dp[x][y - 1]);
            }
        }
        int x = n, y = m;
        while (x > 0 && y > 0) {
            if (a.get(x - 1).equals(b.get(y - 1))) {
                ma[x - 1] = mb[y - 1] = true;
                x--;
                y--;
            } else if (dp[x - 1][y] >= dp[x][y - 1]) x--;
            else y--;
        }
    }

    /** How much of the new text is already in the kept words, so it is not written twice. */
    private static int keepSkip(int shared, String text) {
        return shared >= SHARED || (shared > 0 && shared == words(text).size()) ? shared : 0;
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

    /** Words to align: fillers left out; an unspaced string (no Latin word breaks) is compared letter by letter. */
    private static List<String> alignTokens(String text) {
        List<String> chars = letters(text);
        if (chars.size() >= 2) {
            List<String> w = words(text);
            if (w.size() <= 1) return chars;
        }
        List<String> out = new ArrayList<>();
        for (String word : words(text)) if (!FILLER.contains(word)) out.add(word);
        return out;
    }

    private static boolean shorterUnspaced(String before, String after) {
        List<String> a = letters(before), b = letters(after);
        return !b.isEmpty() && b.size() < a.size() && inOrder(b, a) == b.size();
    }

    private static boolean letterAligned(String text) {
        List<String> chars = letters(text);
        return chars.size() >= 2 && words(text).size() <= 1;
    }

    private static boolean meaningful(String w) {
        return meaningful(w, false);
    }

    private static boolean meaningful(String w, boolean fromLetters) {
        if (w.isEmpty() || FILLER.contains(w) || SMALL.contains(w)) return false;
        if (!fromLetters) return true; // "vitamin C", "plan B": a letter in a sentence of words
        int cp = w.codePointAt(0);
        // only the letter-by-letter comparison of one unspaced word is exempt
        if (w.offsetByCodePoints(0, 1) == w.length() && Character.isLetter(cp)
                && Character.getType(cp) != Character.OTHER_LETTER) return false;
        return true;
    }

    private static boolean numberish(String w) {
        if (w.isEmpty()) return false;
        if (NUMBER_WORDS.contains(w)) return true;
        for (int i = 0; i < w.length(); ) {
            int cp = w.codePointAt(i);
            if (!Character.isDigit(cp)) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    private static List<String> letters(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        String t = text.trim();
        if (t.indexOf(' ') >= 0 || t.indexOf('\u3000') >= 0) return out;
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            if (Character.isLetterOrDigit(cp) || type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK) {
                out.add(new String(Character.toChars(cp)).toLowerCase(Locale.ROOT));
            }
        }
        return out;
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
            if (Character.isLetterOrDigit(ch) || ch == '\'' || ch == '\u2019' || type == Character.NON_SPACING_MARK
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
