package app.maya;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What live voice says for a waiting card: one short line with what matters and what to do, never the whole card.
 * Plain Java rules with no Android, about 15 words and 120 characters at most.
 */
final class LiveCard {
    static final int MAX_WORDS = 15;
    static final int MAX_CHARS = 120;
    static final int MAX_SHORT_OPTIONS = 3;
    static final int OPTION_MAX_WORDS = 2;
    static final int OPTION_MAX_CHARS = 14;

    private static final Pattern AMOUNT = Pattern.compile(
            "(?iu)(?:₹|rs\\.?|inr|\\$|€|£|usd|eur|gbp)\\s*\\d[\\d,]*(?:\\.\\d+)?"
                    + "|\\d[\\d,]*(?:\\.\\d+)?\\s*(?:rupees?|rs\\.?|inr|dollars?|usd|euros?|eur|pounds?|gbp|lakhs?|crores?)");

    private LiveCard() {
    }

    /**
     * The button name for an approval card: its own choices (This time / Always / numbers) when it has options, else
     * the default Approve. When the options have no This time button, the line says Tap your choice on the screen.
     */
    static String approvalButton(List<String> options, String defaultLabel) {
        if (options == null) return defaultLabel == null || defaultLabel.trim().isEmpty() ? "Approve" : defaultLabel;
        String once = VoiceAnswers.thisTimeOption(options);
        return once != null ? once : "your choice";
    }

    /** Approval line: the short say when it fits, else the card's first sentence, then Tap Approve on the screen. */
    static String approval(String text, String say, String button) {
        String name = text == null ? "" : text.trim();
        String label = button == null || button.trim().isEmpty() ? "Approve" : button.trim();
        String action = "Tap " + label + " on the screen.";
        String cleanSay = clean(say);
        if (fits(cleanSay, action)) return sentence(cleanSay) + " " + action;
        String core = shortFrom(text, budgetWords(action), budgetChars(action));
        return sentence(core) + " " + action;
    }

    /** Question line: the question in brief, short options only when there are at most three very short ones. */
    static String question(String question, List<String> options, String say, String actionText) {
        String action = actionText == null || actionText.trim().isEmpty()
                ? "Say your answer, or tap it." : actionText.trim();
        String cleanSay = clean(say);
        if (fits(cleanSay, action)) return sentence(cleanSay) + " " + action;
        String extra = shortOptions(options);
        if (extra != null) {
            String test = shorten(firstSentence(question), budgetWords(action) - words(extra),
                    budgetChars(action) - 1 - extra.length());
            if (test.isEmpty() || test.length() + 1 + extra.length() > MAX_CHARS - 1 - action.length()
                    || words(test) + words(extra) + words(action) > MAX_WORDS) extra = null;
        }
        if (extra == null) {
            String core = shortFrom(question, budgetWords(action), budgetChars(action));
            return sentence(core) + " " + action;
        }
        int bw = budgetWords(action) - words(extra);
        int bc = budgetChars(action) - 1 - extra.length();
        String core = shortFrom(question, bw, bc);
        String out = sentence(core) + " " + extra + " " + action;
        return out.length() <= MAX_CHARS && words(out) <= MAX_WORDS ? out : sentence(shortFrom(question, budgetWords(action),
                budgetChars(action))) + " " + action;
    }

    private static String shortFrom(String text, int maxWords, int maxChars) {
        return shorten(firstSentence(text), Math.max(1, maxWords), Math.max(1, maxChars));
    }

    private static String shortOptions(List<String> options) {
        if (options == null || options.isEmpty() || options.size() > MAX_SHORT_OPTIONS) return null;
        List<String> clean = new ArrayList<>();
        for (String o : options) {
            String s = clean(o);
            if (s.isEmpty() || words(s) > OPTION_MAX_WORDS || s.length() > OPTION_MAX_CHARS) return null;
            clean.add(s);
        }
        StringBuilder b = new StringBuilder("Options: ");
        for (int i = 0; i < clean.size(); i++) {
            if (i > 0) b.append(", ");
            b.append(clean.get(i));
        }
        b.append('.');
        return b.toString();
    }

    private static String firstSentence(String text) {
        String s = clean(text);
        if (s.isEmpty()) return "";
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n' || ((c == '.' || c == '!' || c == '?')
                    && (i + 1 == s.length() || Character.isWhitespace(s.charAt(i + 1))))) {
                return s.substring(0, i + 1).trim();
            }
        }
        return s;
    }

    private static String shorten(String text, int maxWords, int maxChars) {
        String s = clean(text);
        if (s.isEmpty()) return "";
        if (words(s) <= maxWords && s.length() <= maxChars) return s;
        String[] raw = s.split(" ");
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (String w : raw) {
            if (n >= maxWords) break;
            int add = (b.length() == 0 ? 0 : 1) + w.length();
            if (b.length() + add > maxChars) break;
            if (b.length() > 0) b.append(' ');
            b.append(w);
            n++;
        }
        String cut = b.toString().trim();
        // Keep an amount that is in the card when the words before it alone would cut it off.
        Matcher m = AMOUNT.matcher(s);
        if (m.find()) {
            String amount = m.group().trim();
            if (!cut.toLowerCase(Locale.ROOT).contains(amount.toLowerCase(Locale.ROOT)) && amount.length() <= maxChars) {
                String prefix = cut;
                while (!prefix.isEmpty() && words(prefix) > 0
                        && (prefix.length() + 1 + amount.length() > maxChars || words(prefix) + words(amount) > maxWords)) {
                    int sp = prefix.lastIndexOf(' ');
                    prefix = sp < 0 ? "" : prefix.substring(0, sp).trim();
                }
                cut = prefix.isEmpty() ? amount : prefix + " " + amount;
            }
        }
        return cut.trim();
    }

    private static String sentence(String core) {
        String s = clean(core);
        if (s.isEmpty()) return s;
        char last = s.charAt(s.length() - 1);
        if (last == ',' || last == ';' || last == ':') s = s.substring(0, s.length() - 1).trim();
        last = s.charAt(s.length() - 1);
        if (last != '.' && last != '!' && last != '?') s += ".";
        return s;
    }

    private static String clean(String text) {
        if (text == null) return "";
        return text.replace('\n', ' ').replace('\r', ' ').replaceAll("\\s+", " ").trim();
    }

    private static int words(String s) {
        String t = clean(s);
        return t.isEmpty() ? 0 : t.split(" ").length;
    }

    private static boolean fits(String core, String action) {
        if (core == null || core.isEmpty()) return false;
        String line = sentence(core) + " " + action;
        return line.length() <= MAX_CHARS && words(line) <= MAX_WORDS;
    }

    private static int budgetWords(String action) {
        return Math.max(1, MAX_WORDS - words(action));
    }

    private static int budgetChars(String action) {
        return Math.max(1, MAX_CHARS - action.length() - 1);
    }
}
