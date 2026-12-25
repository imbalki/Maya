package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reads a phone-shell command into simple commands and plain words. Anything it cannot fully
 * resolve is refused: the agent must write the command out plainly.
 */
final class PhoneCommand {
    private PhoneCommand() {
    }

    static final String REFUSAL =
            "BLOCKED: Maya cannot tell what this command does. Write the command out plainly, "
                    + "without variables, hidden words, or a script.";

    private static final Set<String> INTERPRETERS = set(
            "sh", "bash", "zsh", "ksh", "dash", "ash", "csh", "tcsh", "fish",
            "busybox", "toybox", "python", "python2", "python3", "perl", "ruby", "php",
            "node", "nodejs", "lua", "awk", "gawk", "nawk", "mawk",
            "xargs", "env", "nohup", "nice", "stdbuf", "setsid", "watch", "su", "sudo",
            "timeout", "script", "expect", "unshare", "nsenter", "chroot", "base64");

    private static final Set<String> HIDDEN_WORDS = set(
            "eval", "exec", "source", ".", "alias", "function");

    private static final Set<String> KNOWN_BIN = set(
            "ls", "cat", "echo", "getprop", "dumpsys", "logcat", "pm", "am", "cmd",
            "settings", "date", "pwd", "id", "uname", "df", "du", "ps", "true", "false",
            "printf", "head", "tail", "wc", "grep", "find", "cp", "mv", "mkdir", "touch",
            "chmod", "stat", "whoami", "hostname", "uptime", "free", "sync", "sleep",
            "input", "sendevent", "monkey", "uiautomator", "adb", "adb.exe");

    static final class Read {
        final boolean ok;
        final List<List<String>> commands;
        final String resolved;

        Read(boolean ok, List<List<String>> commands, String resolved) {
            this.ok = ok;
            this.commands = commands == null ? Collections.emptyList() : commands;
            this.resolved = resolved == null ? "" : resolved;
        }

        static Read fail() {
            return new Read(false, Collections.emptyList(), "");
        }
    }

    static String refusal(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) return "Give the command.";
        Read r = read(cmd);
        return r.ok ? null : REFUSAL;
    }

    static String resolvedLine(String cmd) {
        Read r = read(cmd);
        return r.ok ? r.resolved : "";
    }

    static Read read(String cmd) {
        if (cmd == null) return Read.fail();
        String s = cmd;
        if (s.indexOf('`') >= 0) return Read.fail();
        if (s.indexOf('$') >= 0) return Read.fail();
        if (s.contains("<<")) return Read.fail();
        if (hasBackslashNewline(s)) return Read.fail();
        List<String> parts;
        try {
            parts = splitCommands(s);
        } catch (IllegalArgumentException e) {
            return Read.fail();
        }
        List<List<String>> commands = new ArrayList<>();
        StringBuilder resolved = new StringBuilder();
        for (String part : parts) {
            List<String> words;
            try {
                words = tokenize(part);
            } catch (IllegalArgumentException e) {
                return Read.fail();
            }
            if (words.isEmpty()) continue;
            if (!commandOk(words)) return Read.fail();
            commands.add(words);
            if (resolved.length() > 0) resolved.append(' ');
            for (int i = 0; i < words.size(); i++) {
                if (i > 0) resolved.append(' ');
                resolved.append(words.get(i));
            }
        }
        if (commands.isEmpty()) return Read.fail();
        return new Read(true, commands, resolved.toString());
    }

    private static boolean hasBackslashNewline(String s) {
        for (int i = 0; i < s.length() - 1; i++) {
            if (s.charAt(i) != '\\') continue;
            char n = s.charAt(i + 1);
            if (n == '\n' || n == '\r') return true;
        }
        return false;
    }

    /**
     * Split on {@code ;}, {@code &&}, {@code ||}, {@code |} and new lines, keeping ordinary quotes.
     */
    static List<String> splitCommands(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        Character quote = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != null) {
                if (c == '\\' && quote == '"' && i + 1 < s.length()) {
                    cur.append(c).append(s.charAt(i + 1));
                    i++;
                    continue;
                }
                cur.append(c);
                if (c == quote) quote = null;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                cur.append(c);
                continue;
            }
            if (c == '\n' || c == '\r') {
                addPart(out, cur);
                continue;
            }
            if (c == ';') {
                addPart(out, cur);
                continue;
            }
            if (c == '&' && i + 1 < s.length() && s.charAt(i + 1) == '&') {
                addPart(out, cur);
                i++;
                continue;
            }
            if (c == '|' && i + 1 < s.length() && s.charAt(i + 1) == '|') {
                addPart(out, cur);
                i++;
                continue;
            }
            if (c == '|') {
                addPart(out, cur);
                continue;
            }
            if (c == '&') {
                throw new IllegalArgumentException("background");
            }
            cur.append(c);
        }
        if (quote != null) throw new IllegalArgumentException("quote");
        addPart(out, cur);
        return out;
    }

    private static void addPart(List<String> out, StringBuilder cur) {
        String t = cur.toString().trim();
        cur.setLength(0);
        if (!t.isEmpty()) out.add(t);
    }

    /**
     * Ordinary quotes. Adjacent quoted and plain pieces join ({@code in""put} is {@code input}).
     */
    static List<String> tokenize(String s) {
        List<String> words = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        Character quote = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != null) {
                if (c == '\\' && quote == '"' && i + 1 < s.length()) {
                    cur.append(s.charAt(i + 1));
                    i++;
                    continue;
                }
                if (c == quote) {
                    quote = null;
                    continue;
                }
                cur.append(c);
                continue;
            }
            if (c == '\\') {
                if (i + 1 >= s.length()) throw new IllegalArgumentException("slash");
                char n = s.charAt(i + 1);
                if (n == '\n' || n == '\r') throw new IllegalArgumentException("cont");
                cur.append(n);
                i++;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                continue;
            }
            if (c == '$' || c == '`') throw new IllegalArgumentException("expand");
            if (Character.isWhitespace(c)) {
                if (cur.length() > 0) {
                    words.add(cur.toString());
                    cur.setLength(0);
                }
                continue;
            }
            cur.append(c);
        }
        if (quote != null) throw new IllegalArgumentException("quote");
        if (cur.length() > 0) words.add(cur.toString());
        return words;
    }

    static boolean commandOk(List<String> words) {
        if (words == null || words.isEmpty()) return false;
        String raw = words.get(0);
        if (raw.isEmpty()) return false;
        if (looksLikeAssignment(raw)) return false;
        String cmd = basename(raw);
        if (cmd.isEmpty()) return false;
        if (hasWildcard(cmd)) return false;
        String low = cmd.toLowerCase(Locale.ROOT);
        if (HIDDEN_WORDS.contains(low)) return false;
        if (INTERPRETERS.contains(low)) return false;
        if (raw.indexOf('/') >= 0 || raw.indexOf('\\') >= 0) {
            if (low.endsWith(".sh") || low.endsWith(".bash") || low.endsWith(".py")
                    || low.endsWith(".js") || low.endsWith(".pl")) {
                return false;
            }
            if (!KNOWN_BIN.contains(low)) return false;
        }
        return true;
    }

    static String basename(String path) {
        if (path == null) return "";
        String p = path;
        int slash = Math.max(p.lastIndexOf('/'), p.lastIndexOf('\\'));
        return slash >= 0 ? p.substring(slash + 1) : p;
    }

    static boolean hasWildcard(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '*' || c == '?' || c == '[') return true;
        }
        return false;
    }

    private static boolean looksLikeAssignment(String s) {
        int eq = s.indexOf('=');
        if (eq <= 0) return false;
        for (int i = 0; i < eq; i++) {
            char c = s.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '_')) return false;
        }
        return true;
    }

    private static Set<String> set(String... w) {
        Set<String> s = new HashSet<>();
        for (String x : w) s.add(x);
        return s;
    }
}
