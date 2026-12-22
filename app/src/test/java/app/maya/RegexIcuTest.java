package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Phone test 19: the planner's JSON-fence regex had a bare "}". The JVM's regex takes it as a plain character, so
 * every unit test passed, but Android's ICU regex rejects it and every task crashed on the phone. This test finds
 * every regex written as a literal in app/maya (Pattern.compile, String.matches/replaceAll/replaceFirst/split in
 * Java; Regex(...), "...".toRegex() and Pattern.compile in Kotlin), compiles it, and applies ICU's stricter rule: a
 * "{" or "}" that isn't escaped, inside a character class, or part of a quantifier ({n}, {n,}, {n,m}) is an error.
 */
public class RegexIcuTest {

    /** What ICU rejects that the JVM accepts, or null when the pattern is fine on both. */
    static String icuProblem(String p) {
        int depth = 0; // inside a character class (nested ones count)
        boolean quantifiable = false; // something before that a quantifier can follow
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '\\') {
                if (i + 1 >= p.length()) return "a trailing backslash";
                char n = p.charAt(i + 1);
                if (n == 'Q') { // \Q...\E quotes everything
                    int e = p.indexOf("\\E", i + 2);
                    i = e < 0 ? p.length() : e + 1;
                    quantifiable = true;
                    continue;
                }
                if ((n == 'p' || n == 'P' || n == 'x' || n == 'N') && i + 2 < p.length() && p.charAt(i + 2) == '{') {
                    int e = p.indexOf('}', i + 3);
                    if (e < 0) return "an unclosed \\" + n + "{";
                    i = e;
                } else {
                    i++;
                }
                quantifiable = true;
                continue;
            }
            if (depth > 0) {
                if (c == '[') depth++;
                else if (c == ']') {
                    depth--;
                    if (depth == 0) quantifiable = true;
                }
                continue;
            }
            switch (c) {
                case '[':
                    depth = 1;
                    // a ']' right after '[' or '[^' is the class's first character
                    if (i + 1 < p.length() && p.charAt(i + 1) == '^') i++;
                    if (i + 1 < p.length() && p.charAt(i + 1) == ']') i++;
                    break;
                case '{': {
                    int e = p.indexOf('}', i);
                    String body = e < 0 ? null : p.substring(i + 1, e);
                    if (body == null || !body.matches("\\d+(,\\d*)?")) return "a bare { at " + i + " (escape it: \\\\{)";
                    if (!quantifiable) return "a quantifier {" + body + "} with nothing before it, at " + i;
                    i = e;
                    if (i + 1 < p.length() && (p.charAt(i + 1) == '?' || p.charAt(i + 1) == '+')) i++;
                    quantifiable = false;
                    break;
                }
                case '}':
                    return "a bare } at " + i + " (escape it: \\\\})";
                case '(':
                case '|':
                    quantifiable = false;
                    break;
                case '*':
                case '+':
                case '?':
                    // (after "(" it's a group flag such as (?:, (?i), (?<name>: the group's start, not a quantifier)
                    if (i + 1 < p.length() && (p.charAt(i + 1) == '?' || p.charAt(i + 1) == '+')) i++;
                    quantifiable = false;
                    break;
                default:
                    quantifiable = true;
            }
        }
        return depth > 0 ? "an unclosed [" : null;
    }

    /** One regex literal found in the code. */
    static final class Found {
        final String file, pattern;
        final int line;

        Found(String file, int line, String pattern) {
            this.file = file;
            this.line = line;
            this.pattern = pattern;
        }

        @Override
        public String toString() {
            return file + ":" + line + " \"" + pattern + "\"";
        }
    }

    /** A string literal in the source: where it starts and ends (exclusive), and its value (null: has a template). */
    private static final class Lit {
        final int start, end;
        final String value;

        Lit(int start, int end, String value) {
            this.start = start;
            this.end = end;
            this.value = value;
        }
    }

    /** Every string literal in Java or Kotlin source, comments and char literals skipped. */
    static List<Lit> literals(String s, boolean kotlin) {
        List<Lit> out = new ArrayList<>();
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                int e = s.indexOf('\n', i);
                i = e < 0 ? n : e;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int e = s.indexOf("*/", i + 2);
                i = e < 0 ? n : e + 2;
            } else if (c == '\'') { // a char literal: '"', '\'', '\u0022'
                int j = i + 1;
                if (j < n && s.charAt(j) == '\\') j += 2;
                else j++;
                while (j < n && s.charAt(j) != '\'' && j - i < 10) j++;
                i = j + 1;
            } else if (kotlin && s.startsWith("\"\"\"", i)) {
                int e = s.indexOf("\"\"\"", i + 3);
                if (e < 0) break;
                while (e + 3 < n && s.charAt(e + 3) == '"') e++; // (a raw string ending in quotes)
                String raw = s.substring(i + 3, e).replace("${'$'}", "$");
                out.add(new Lit(i, e + 3, template(raw) ? null : raw));
                i = e + 3;
            } else if (c == '"') {
                StringBuilder v = new StringBuilder();
                boolean tpl = false;
                int j = i + 1;
                while (j < n && s.charAt(j) != '"') {
                    char d = s.charAt(j);
                    if (d == '\\' && j + 1 < n) {
                        char e = s.charAt(j + 1);
                        switch (e) {
                            case 'n': v.append('\n'); break;
                            case 't': v.append('\t'); break;
                            case 'r': v.append('\r'); break;
                            case 'b': v.append('\b'); break;
                            case 'f': v.append('\f'); break;
                            case '0': v.append('\0'); break;
                            case 'u':
                                if (j + 5 < n) {
                                    try {
                                        v.append((char) Integer.parseInt(s.substring(j + 2, j + 6), 16));
                                        j += 4;
                                    } catch (NumberFormatException ex) {
                                        v.append('u');
                                    }
                                }
                                break;
                            default: v.append(e); // \\ \" \' \$
                        }
                        j += 2;
                        continue;
                    }
                    if (kotlin && d == '$' && j + 1 < n && (s.charAt(j + 1) == '{' || Character.isJavaIdentifierStart(s.charAt(j + 1)))) {
                        tpl = true;
                    }
                    if (d == '\n') break; // (not a literal after all)
                    v.append(d);
                    j++;
                }
                out.add(new Lit(i, j + 1, tpl ? null : v.toString()));
                i = j + 1;
            } else {
                i++;
            }
        }
        return out;
    }

    private static boolean template(String raw) {
        for (int i = 0; i + 1 < raw.length(); i++) {
            if (raw.charAt(i) == '$' && (raw.charAt(i + 1) == '{' || Character.isJavaIdentifierStart(raw.charAt(i + 1)))) {
                return true;
            }
        }
        return false;
    }

    private static final String[] JAVA_CALLS = {"Pattern.compile(", "Pattern.matches(", ".matches(", ".replaceAll(",
            ".replaceFirst(", ".split("};
    private static final String[] KOTLIN_CALLS = {"Pattern.compile(", "Regex(", ".matches(", ".toPattern("};

    /** The regexes written as one literal in this file's code (a literal joined with "+" to more is left out). */
    static List<Found> regexes(String name, String src, boolean kotlin) {
        List<Found> out = new ArrayList<>();
        for (Lit l : literals(src, kotlin)) {
            if (l.value == null) continue;
            int b = l.start - 1;
            while (b >= 0 && Character.isWhitespace(src.charAt(b))) b--;
            int a = l.end;
            while (a < src.length() && Character.isWhitespace(src.charAt(a))) a++;
            char after = a < src.length() ? src.charAt(a) : ' ';
            String before = src.substring(Math.max(0, b - 20), b + 1);
            boolean regex = false;
            if ((after == ')' || after == ',') && b >= 0 && src.charAt(b) == '(') {
                for (String call : kotlin ? KOTLIN_CALLS : JAVA_CALLS) {
                    if (!before.endsWith(call)) continue;
                    int at = b + 1 - call.length() - 1; // the character before the call
                    if (call.startsWith(".") || at < 0 || !Character.isJavaIdentifierPart(src.charAt(at))) regex = true;
                }
                if (regex && before.endsWith("Pattern.compile(")) { // Pattern.compile(x, Pattern.LITERAL): no regex
                    int close = src.indexOf(')', a);
                    if (close > 0 && src.substring(a, close).contains("LITERAL")) regex = false;
                }
            }
            if (kotlin && b >= 0 && src.charAt(b) != '+' && src.startsWith(".toRegex(", a)) regex = true;
            if (!regex) continue;
            int line = 1;
            for (int k = 0; k < l.start; k++) if (src.charAt(k) == '\n') line++;
            out.add(new Found(name, line, l.value));
        }
        return out;
    }

    private static File sources() {
        for (String c : new String[]{"src/main/java/app/maya", "app/src/main/java/app/maya"}) {
            File f = new File(c);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    private static void walk(File dir, List<File> out) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) walk(f, out);
            else if (f.getName().endsWith(".java") || f.getName().endsWith(".kt")) out.add(f);
        }
    }

    @Test
    public void pt19_everyRegexLiteral_compilesUnderIcuRules() throws Exception {
        File root = sources();
        assertNotNull("app/maya sources not found", root);
        List<File> files = new ArrayList<>();
        walk(root, files);
        List<Found> all = new ArrayList<>();
        for (File f : files) {
            String src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            all.addAll(regexes(root.toPath().relativize(f.toPath()).toString(), src, f.getName().endsWith(".kt")));
        }
        assertTrue("found too few regexes to be a real check: " + all.size(), all.size() > 30);
        StringBuilder bad = new StringBuilder();
        for (Found r : all) {
            try {
                Pattern.compile(r.pattern);
            } catch (Exception e) {
                bad.append(r).append(": doesn't compile: ").append(e.getMessage().split("\n")[0]).append('\n');
                continue;
            }
            String p = icuProblem(r.pattern);
            if (p != null) bad.append(r).append(": ").append(p).append('\n');
        }
        assertEquals("regexes Android's ICU would reject:\n" + bad, "", bad.toString());
    }

    @Test
    public void pt19_strictCheck_catchesBareBraces() {
        assertNotNull(icuProblem("```(?:json)?\\s*(\\{.*})\\s*```")); // the planner's crash
        assertNotNull(icuProblem("a{b"));
        assertNotNull(icuProblem("{2}"));
        assertNotNull(icuProblem("x{2,3"));
        assertNull(icuProblem("```(?:json)?\\s*(\\{.*\\})\\s*```"));
        assertNull(icuProblem("\\d{2,4}"));
        assertNull(icuProblem("a{3}?b{2,}"));
        assertNull(icuProblem("[{}]+"));
        assertNull(icuProblem("[^]{}]"));
        assertNull(icuProblem("\\p{L}+\\x{41}"));
        assertNull(icuProblem("\\Q{}\\E"));
        assertNull(icuProblem("(?i)(?<name>\\w+)"));
    }

    @Test
    public void pt19_finder_readsLiterals() {
        List<Found> j = regexes("A.java", "class A { Pattern P = Pattern.compile(\"\\\\d{2}\"); // Pattern.compile(\"}\")\n"
                + " boolean b = s.matches(\"a+\"); String t = s.replace(\"}\", \"\"); Pattern q = Pattern.compile(\"a\" + x); }", false);
        assertEquals(2, j.size());
        assertEquals("\\d{2}", j.get(0).pattern);
        assertEquals("a+", j.get(1).pattern);
        List<Found> k = regexes("B.kt", "val r = Regex(\"\"\"\\{.*}\"\"\")\nval s = \"x+\".toRegex()\nval t = \"$a}\".toRegex()\n"
                + "val u = s.split(\"}\")", true);
        assertEquals(2, k.size());
        assertEquals("\\{.*}", k.get(0).pattern);
        assertFalse(icuProblem(k.get(0).pattern) == null);
        assertEquals("x+", k.get(1).pattern);
    }
}
