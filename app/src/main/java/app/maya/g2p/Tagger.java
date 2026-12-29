package app.maya.g2p;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Splits text into words the way spaCy does for ordinary sentences, and guesses parts of speech with rules. */
final class Tagger {
    static final class Token {
        String text, tag, space = "";

        Token(String text, String space) {
            this.text = text;
            this.space = space;
        }
    }

    private static Set<String> set(String s) {
        return new HashSet<>(Arrays.asList(s.split(" ")));
    }

    private static final Set<String> DT = set("a an the this that these those some any each every no another");
    private static final Set<String> PRP = set("i you he she it we they me him us them");
    private static final Set<String> POSS = set("my your his her its our their");
    private static final Set<String> MD = set("can could will would shall should may might must ca wo 'll 'd");
    private static final Set<String> IN = set("in on at of for with from by about into over after before under "
            + "because if while during until since than as through near without between");
    private static final Set<String> BE = set("is am are was were be been being 's 're 'm");
    private static final Set<String> HAVE = set("have has had having 've");
    private static final Set<String> DO = set("do does did");
    private static final Set<String> PAST_WORDS = set("yesterday ago last earlier");

    private static final Pattern CONTRACTION = Pattern.compile("(?i)^(.+?)(n't|'s|'re|'ve|'ll|'d|'m)$");

    static List<Token> tokenize(String text) {
        List<Token> out = new ArrayList<>();
        String[] chunks = text.trim().split("\\s+");
        for (int c = 0; c < chunks.length; c++) {
            String w = chunks[c];
            if (w.isEmpty()) continue;
            List<String> head = new ArrayList<>(), tail = new ArrayList<>();
            while (w.length() > 1 && "([{\"“‘$#'…".indexOf(w.charAt(0)) >= 0) {
                head.add(w.substring(0, 1));
                w = w.substring(1);
            }
            while (w.length() > 1) {
                if (w.endsWith("...")) {
                    tail.add(0, "...");
                    w = w.substring(0, w.length() - 3);
                    continue;
                }
                char last = w.charAt(w.length() - 1);
                if (".,!?;:)]}\"'”’…%".indexOf(last) < 0) break;
                if (last == '.' && w.matches("(?:[A-Za-z]\\.){2,}")) break; // p.m.
                tail.add(0, w.substring(w.length() - 1));
                w = w.substring(0, w.length() - 1);
            }
            List<String> parts = new ArrayList<>(head);
            if (!w.isEmpty()) {
                // spaCy splits letter-letter hyphens into their own tokens
                for (String p : w.split("(?<=\\p{L})(?=-\\p{L})|(?<=\\p{L}-)(?=\\p{L})")) {
                    Matcher m = CONTRACTION.matcher(p);
                    if (m.matches()) {
                        parts.add(m.group(1));
                        parts.add(m.group(2));
                    } else if (p.equalsIgnoreCase("cannot")) {
                        parts.add(p.substring(0, 3));
                        parts.add(p.substring(3));
                    } else {
                        parts.add(p);
                    }
                }
            }
            parts.addAll(tail);
            for (int i = 0; i < parts.size(); i++) {
                out.add(new Token(parts.get(i), i == parts.size() - 1 && c < chunks.length - 1 ? " " : ""));
            }
        }
        tag(out);
        return out;
    }

    private static String punctTag(Token t, boolean spaceBefore) {
        String s = t.text;
        if (s.equals(".") || s.equals("!") || s.equals("?")) return ".";
        if (s.equals(",")) return ",";
        if (s.equals("-") && !spaceBefore && t.space.isEmpty()) return "HYPH";
        if (s.equals(":") || s.equals(";") || s.equals("-") || s.equals("--") || s.equals("...") || s.equals("…")) return ":";
        if (s.equals("(") || s.equals("[") || s.equals("{")) return "-LRB-";
        if (s.equals(")") || s.equals("]") || s.equals("}")) return "-RRB-";
        if (s.equals("“") || (s.equals("\"") && spaceBefore)) return "``";
        if (s.equals("”") || s.equals("\"")) return "''";
        if (s.equals("$")) return "$";
        if (s.equals("#")) return "#";
        return null;
    }

    private static void tag(List<Token> t) {
        boolean sentenceStart = true;
        boolean past = false;
        for (Token k : t) if (PAST_WORDS.contains(k.text.toLowerCase())) past = true;
        for (int i = 0; i < t.size(); i++) {
            Token k = t.get(i);
            String w = k.text.toLowerCase();
            String punct = punctTag(k, i == 0 || !t.get(i - 1).space.isEmpty());
            if (punct != null) {
                k.tag = punct;
                if (punct.equals(".")) sentenceStart = true;
                continue;
            }
            String prev = i > 0 ? t.get(i - 1).text.toLowerCase() : "";
            String prevTag = i > 0 ? t.get(i - 1).tag : "";
            String before = i > 1 ? t.get(i - 2).text.toLowerCase() : "";
            // the word before, looking past "not", "just" and the like
            String aux = set("not n't just already also never ever now then please").contains(prev) ? before : prev;
            if (w.equals("to")) k.tag = "TO";
            else if (w.equals("close") && (BE.contains(prev) || prev.equals("very") || prev.equals("so"))) k.tag = "JJ";
            else if (w.equals("wind") && i + 1 < t.size() && t.get(i + 1).text.equalsIgnoreCase("up")) k.tag = "VB";
            else if (w.equals("i") || PRP.contains(w)) k.tag = "PRP";
            else if (POSS.contains(w)) k.tag = "PRP$";
            else if (w.equals("that") && (prevTag.startsWith("VB") || prevTag.startsWith("NN")) && !BE.contains(prev) && i + 1 < t.size()
                    && (PRP.contains(t.get(i + 1).text.toLowerCase()) || DT.contains(t.get(i + 1).text.toLowerCase())
                    || POSS.contains(t.get(i + 1).text.toLowerCase()))) k.tag = "IN";
            else if (DT.contains(w)) k.tag = "DT";
            else if (MD.contains(w)) k.tag = "MD";
            else if (IN.contains(w)) k.tag = "IN";
            else if (!sentenceStart && k.text.length() > 1 && k.text.equals(k.text.toUpperCase())
                    && (w.equals("am") || w.equals("pm"))) k.tag = "NNP";
            else if ((w.equals("live") || w.equals("lives")) && !prevTag.equals("DT") && !prevTag.equals("PRP$")) {
                k.tag = w.endsWith("s") ? "VBZ" : "VBP";
            } else if (prevTag.equals("PRP") && (MD.contains(before) || DO.contains(before))) k.tag = "VB";
            else if (BE.contains(w) || HAVE.contains(w) || DO.contains(w)) k.tag = "VBP";
            else if (w.matches("[0-9]+")) k.tag = "CD";
            else if (!sentenceStart && !k.text.isEmpty() && Character.isUpperCase(k.text.charAt(0))) k.tag = "NNP";
            else if (w.length() > 3 && w.endsWith("ly")) k.tag = "RB";
            else if (w.equals("not") || w.equals("n't") || w.equals("just") || w.equals("please")) k.tag = "RB";
            else if (w.equals("read") && (past || prev.equals("he") || prev.equals("she"))) k.tag = "VBD";
            else if (HAVE.contains(aux) || BE.contains(aux) && (w.endsWith("ed") || w.equals("read"))) k.tag = "VBN";
            else if (MD.contains(aux) || aux.equals("to") || DO.contains(aux) || prev.equals("please")
                    || prev.equals("n't") && DO.contains(before)) k.tag = "VB";
            else if (aux.equals("i") || aux.equals("you") || aux.equals("we") || aux.equals("they")) {
                k.tag = past || w.endsWith("ed") ? "VBD" : "VBP";
            } else if (aux.equals("he") || aux.equals("she") || aux.equals("it")) {
                k.tag = w.endsWith("s") ? "VBZ" : "VBD";
            } else if (w.endsWith("ed")) k.tag = "VBD";
            else if (sentenceStart && i + 1 < t.size() && startsObject(t.get(i + 1).text)) k.tag = "VB"; // "Record a..."
            else k.tag = "NN";
            sentenceStart = false;
        }
    }

    private static boolean startsObject(String next) {
        String n = next.toLowerCase();
        return n.equals("a") || n.equals("an") || n.equals("the") || n.equals("me") || n.equals("my")
                || n.equals("this") || n.equals("that") || n.equals("your") || n.equals("it");
    }
}
