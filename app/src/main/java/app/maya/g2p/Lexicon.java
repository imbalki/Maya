package app.maya.g2p;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** misaki's US English dictionary rules (en.py, class Lexicon), ported. */
final class Lexicon {
    static final class Context {
        final Boolean futureVowel;
        final boolean futureTo;

        Context(Boolean futureVowel, boolean futureTo) {
            this.futureVowel = futureVowel;
            this.futureTo = futureTo;
        }
    }

    private static final char PRIMARY = 'ˈ', SECONDARY = 'ˌ';
    static final String VOWELS = "AIOQWYaiuæɑɒɔəɛɜɪʊʌᵻ";
    private static final String US_TAUS = "AIOWYiuæɑəɛɪɹʊʌ";

    private final Table gold, silver;

    Lexicon(Table gold, Table silver) {
        this.gold = gold;
        this.silver = silver;
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase() + s.substring(1).toLowerCase();
    }

    /** misaki "grows" its dictionaries with the other capitalisation of each word; same thing at lookup. */
    private static String find(Table t, String word) {
        String v = t.get(word);
        if (v != null || word.length() < 2) return v;
        String low = word.toLowerCase(), cap = capitalize(word);
        if (word.equals(cap) && !low.equals(word)) return t.get(low);
        if (word.equals(low) && !cap.equals(word)) return t.get(cap);
        return null;
    }

    private static Map<String, String> variants(String v) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String part : v.substring(1).split("\\|")) {
            int eq = part.indexOf('=');
            String p = part.substring(eq + 1);
            m.put(part.substring(0, eq), p.equals("~") ? null : p);
        }
        return m;
    }

    private String goldDefault(String word, String key) {
        String v = find(gold, word);
        if (v == null || v.charAt(0) != '*') return v;
        Map<String, String> m = variants(v);
        return m.containsKey(key) ? m.get(key) : m.get("DEFAULT");
    }

    private static boolean has(String ps, char c) {
        return ps.indexOf(c) >= 0;
    }

    private static boolean anyVowel(String ps) {
        for (int i = 0; i < ps.length(); i++) if (VOWELS.indexOf(ps.charAt(i)) >= 0) return true;
        return false;
    }

    /** Move each stress mark to just before the next vowel. */
    private static String restress(String ps) {
        double[] at = new double[ps.length()];
        Integer[] order = new Integer[ps.length()];
        for (int i = 0; i < ps.length(); i++) {
            order[i] = i;
            at[i] = i;
            if (ps.charAt(i) == PRIMARY || ps.charAt(i) == SECONDARY) {
                for (int j = i; j < ps.length(); j++) {
                    if (VOWELS.indexOf(ps.charAt(j)) >= 0) {
                        at[i] = j - 0.5;
                        break;
                    }
                }
            }
        }
        java.util.Arrays.sort(order, (a, b) -> Double.compare(at[a], at[b]));
        StringBuilder out = new StringBuilder();
        for (int i : order) out.append(ps.charAt(i));
        return out.toString();
    }

    static String applyStress(String ps, Double stress) {
        if (ps == null || stress == null) return ps;
        double s = stress;
        boolean p = has(ps, PRIMARY), q = has(ps, SECONDARY);
        if (s < -1) return ps.replace("ˈ", "").replace("ˌ", "");
        if (s == -1 || ((s == 0 || s == -0.5) && p)) return ps.replace("ˌ", "").replace('ˈ', 'ˌ');
        if ((s == 0 || s == 0.5 || s == 1) && !p && !q) return anyVowel(ps) ? restress(SECONDARY + ps) : ps;
        if (s >= 1 && !p && q) return ps.replace('ˌ', 'ˈ');
        if (s > 1 && !p && !q) return anyVowel(ps) ? restress(PRIMARY + ps) : ps;
        return ps;
    }

    /** Spell a word letter by letter. */
    private String spelled(String word) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (!Character.isLetter(c)) continue;
            String p = goldDefault(String.valueOf(Character.toUpperCase(c)), "DEFAULT");
            if (p == null) return null;
            b.append(p);
        }
        String ps = applyStress(b.toString(), 0.0);
        int k = ps.lastIndexOf(SECONDARY);
        return k < 0 ? ps : ps.substring(0, k) + PRIMARY + ps.substring(k + 1);
    }

    private static boolean isSymbol(String w) {
        return w.equals("%") || w.equals("&") || w.equals("+") || w.equals("@");
    }

    private String special(String word, String tag, Double stress, Context ctx) {
        if (tag.equals("ADD") && (word.equals(".") || word.equals("/"))) {
            return lookup(word.equals(".") ? "dot" : "slash", null, -0.5, ctx);
        }
        if (isSymbol(word)) {
            String name = word.equals("%") ? "percent" : word.equals("&") ? "and" : word.equals("+") ? "plus" : "at";
            return lookup(name, null, null, ctx);
        }
        String inner = word.replaceAll("^\\.+|\\.+$", "");
        if (inner.indexOf('.') >= 0 && isAlpha(word.replace(".", ""))) {
            int longest = 0;
            for (String p : word.split("\\.")) longest = Math.max(longest, p.length());
            if (longest < 3) return spelled(word);
        }
        switch (word) {
            case "a": case "A":
                return tag.equals("DT") ? "ɐ" : "ˈA";
            case "am": case "Am": case "AM":
                if (tag.startsWith("NN")) return spelled(word);
                if (ctx.futureVowel == null || !word.equals("am") || stress != null && stress > 0) {
                    return goldDefault("am", "DEFAULT");
                }
                return "ɐm";
            case "an": case "An": case "AN":
                if (word.equals("AN") && tag.startsWith("NN")) return spelled(word);
                return "ɐn";
            default:
        }
        if (word.equals("I") && tag.equals("PRP")) return SECONDARY + "I";
        if ((word.equals("by") || word.equals("By") || word.equals("BY")) && "ADV".equals(parent(tag))) return "bˈI";
        if (word.equals("to") || word.equals("To") || word.equals("TO") && (tag.equals("TO") || tag.equals("IN"))) {
            if (ctx.futureVowel == null) return goldDefault("to", "DEFAULT");
            return ctx.futureVowel ? "tʊ" : "tə";
        }
        if (word.equals("in") || word.equals("In") || word.equals("IN") && !tag.equals("NNP")) {
            return (ctx.futureVowel == null || !tag.equals("IN") ? "ˈ" : "") + "ɪn";
        }
        if (word.equals("the") || word.equals("The") || word.equals("THE") && tag.equals("DT")) {
            return Boolean.TRUE.equals(ctx.futureVowel) ? "ði" : "ðə";
        }
        if (tag.equals("IN") && word.matches("(?i)vs\\.?")) return lookup("versus", null, null, ctx);
        if (word.equals("used") || word.equals("Used") || word.equals("USED")) {
            return goldDefault("used", (tag.equals("VBD") || tag.equals("JJ")) && ctx.futureTo ? "VBD" : "DEFAULT");
        }
        return null;
    }

    private static String parent(String tag) {
        if (tag == null) return null;
        if (tag.startsWith("VB")) return "VERB";
        if (tag.startsWith("NN")) return "NOUN";
        if (tag.startsWith("ADV") || tag.startsWith("RB")) return "ADV";
        if (tag.startsWith("ADJ") || tag.startsWith("JJ")) return "ADJ";
        return tag;
    }

    private static boolean isAlpha(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) if (!Character.isLetter(s.charAt(i))) return false;
        return true;
    }

    private static boolean lexiconChars(String w) {
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if (!(c == '\'' || c == '-' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z')) return false;
        }
        return true;
    }

    private boolean isKnown(String word) {
        if (find(gold, word) != null || isSymbol(word) || find(silver, word) != null) return true;
        if (!isAlpha(word) || !lexiconChars(word)) return false;
        if (word.length() == 1) return true;
        if (word.equals(word.toUpperCase()) && find(gold, word.toLowerCase()) != null) return true;
        return word.substring(1).equals(word.substring(1).toUpperCase());
    }

    private String lookup(String word, String tag, Double stress, Context ctx) {
        boolean proper = false;
        if (word.equals(word.toUpperCase()) && find(gold, word) == null) {
            word = word.toLowerCase();
            proper = "NNP".equals(tag);
        }
        String ps = find(gold, word);
        if (ps == null && !proper) ps = find(silver, word);
        if (ps != null && ps.charAt(0) == '*') {
            Map<String, String> m = variants(ps);
            if (ctx != null && ctx.futureVowel == null && m.containsKey("None")) tag = "None";
            else if (!m.containsKey(tag)) tag = parent(tag);
            ps = m.containsKey(tag) ? m.get(tag) : m.get("DEFAULT");
        }
        if (ps == null || proper && !has(ps, PRIMARY)) {
            String s = spelled(word);
            if (s != null) return s;
        }
        return applyStress(ps, stress);
    }

    private String plural(String stem) {
        if (stem == null || stem.isEmpty()) return null;
        char c = stem.charAt(stem.length() - 1);
        if ("ptkfθ".indexOf(c) >= 0) return stem + "s";
        if ("szʃʒʧʤ".indexOf(c) >= 0) return stem + "ᵻz";
        return stem + "z";
    }

    private static String cut(String s, int n) {
        return s.substring(0, s.length() - n);
    }

    private String stemS(String word, String tag, Double stress, Context ctx) {
        if (word.length() < 3 || !word.endsWith("s")) return null;
        String stem;
        if (!word.endsWith("ss") && isKnown(cut(word, 1))) stem = cut(word, 1);
        else if ((word.endsWith("'s") || word.length() > 4 && word.endsWith("es") && !word.endsWith("ies"))
                && isKnown(cut(word, 2))) stem = cut(word, 2);
        else if (word.length() > 4 && word.endsWith("ies") && isKnown(cut(word, 3) + "y")) stem = cut(word, 3) + "y";
        else return null;
        return plural(lookup(stem, tag, stress, ctx));
    }

    private String stemEd(String word, String tag, Double stress, Context ctx) {
        if (word.length() < 4 || !word.endsWith("d")) return null;
        String stem;
        if (!word.endsWith("dd") && isKnown(cut(word, 1))) stem = cut(word, 1);
        else if (word.length() > 4 && word.endsWith("ed") && !word.endsWith("eed") && isKnown(cut(word, 2))) {
            stem = cut(word, 2);
        } else return null;
        String s = lookup(stem, tag, stress, ctx);
        if (s == null || s.isEmpty()) return null;
        char c = s.charAt(s.length() - 1);
        if ("pkfθʃsʧ".indexOf(c) >= 0) return s + "t";
        if (c == 'd') return s + "ᵻd";
        if (c != 't') return s + "d";
        if (s.length() < 2) return s + "ɪd";
        if (US_TAUS.indexOf(s.charAt(s.length() - 2)) >= 0) return cut(s, 1) + "ɾᵻd";
        return s + "ᵻd";
    }

    private static final Pattern DOUBLED = Pattern.compile("([bcdgklmnprstvxz])\\1ing$|cking$");

    private String stemIng(String word, String tag, Double stress, Context ctx) {
        if (word.length() < 5 || !word.endsWith("ing")) return null;
        String stem;
        if (word.length() > 5 && isKnown(cut(word, 3))) stem = cut(word, 3);
        else if (isKnown(cut(word, 3) + "e")) stem = cut(word, 3) + "e";
        else {
            Matcher m = DOUBLED.matcher(word);
            if (word.length() > 5 && m.find() && isKnown(cut(word, 4))) stem = cut(word, 4);
            else return null;
        }
        String s = lookup(stem, tag, stress, ctx);
        if (s == null || s.isEmpty()) return null;
        if (s.length() > 1 && s.endsWith("t") && US_TAUS.indexOf(s.charAt(s.length() - 2)) >= 0) return cut(s, 1) + "ɾɪŋ";
        return s + "ɪŋ";
    }

    private String getWord(String word, String tag, Double stress, Context ctx) {
        String ps = special(word, tag, stress, ctx);
        if (ps != null) return ps;
        String low = word.toLowerCase();
        if (word.length() > 1 && isAlpha(word.replace("'", "")) && !word.equals(low)
                && (!tag.equals("NNP") || word.length() > 7) && find(gold, word) == null && find(silver, word) == null
                && (word.equals(word.toUpperCase()) || word.substring(1).equals(word.substring(1).toLowerCase()))
                && (find(gold, low) != null || find(silver, low) != null || stemS(low, tag, stress, ctx) != null
                || stemEd(low, tag, stress, ctx) != null || stemIng(low, tag, stress, ctx) != null)) {
            word = low;
        }
        if (isKnown(word)) return lookup(word, tag, stress, ctx);
        if (word.endsWith("s'") && isKnown(cut(word, 2) + "'s")) return lookup(cut(word, 2) + "'s", tag, stress, ctx);
        if (word.endsWith("'") && isKnown(cut(word, 1))) return lookup(cut(word, 1), tag, stress, ctx);
        ps = stemS(word, tag, stress, ctx);
        if (ps != null) return ps;
        ps = stemEd(word, tag, stress, ctx);
        if (ps != null) return ps;
        return stemIng(word, tag, stress == null ? 0.5 : stress, ctx);
    }

    /** Digits the text normaliser left behind (for example inside "AA1234"). */
    private String digits(String word, boolean head) {
        List<String> words = new ArrayList<>();
        if (head && word.length() == 4) words.add(Numbers.year(Integer.parseInt(word)));
        else if (!head && (word.charAt(0) == '0' || word.length() > 3)) words.add(Numbers.spell(word));
        else words.add(Numbers.cardinal(word));
        StringBuilder b = new StringBuilder();
        for (String w : words.get(0).split("[^a-z]+")) {
            if (w.equals("and") || w.isEmpty()) continue;
            String p = lookup(w, null, null, null);
            if (p != null) b.append(b.length() == 0 ? "" : " ").append(p);
        }
        return b.length() == 0 ? null : b.toString();
    }

    /** The phonemes of one word, or null if the dictionaries cannot say it. */
    String say(String word, String tag, boolean head, Context ctx) {
        word = java.text.Normalizer.normalize(word.replace('‘', '\'').replace('’', '\''),
                java.text.Normalizer.Form.NFKC);
        Double stress = word.equals(word.toLowerCase()) ? null : word.equals(word.toUpperCase()) ? 2.0 : 0.5;
        String ps = getWord(word, tag, stress, ctx);
        if (ps != null) return ps;
        return word.matches("[0-9]+") ? digits(word, head) : null;
    }
}
