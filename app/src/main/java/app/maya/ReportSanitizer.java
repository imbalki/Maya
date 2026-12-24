package app.maya;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plain-Java sanitizer that every problem report passes through before being shown, copied, or emailed.
 * Removes API keys, tokens, auth headers, links with tokens/queries, email addresses, Indian and foreign
 * phone numbers, file paths with names, non-loopback IP addresses, names in error messages, and Hindi/Tamil text.
 *
 * <p>No Android imports: tested directly on the JVM with planted fake secrets.
 */
final class ReportSanitizer {
    private ReportSanitizer() {
    }

    private static final String KEY_MASK = "[key removed]";
    private static final String TOKEN_MASK = "[token removed]";
    private static final String EMAIL_MASK = "[email removed]";
    private static final String PHONE_MASK = "[phone removed]";
    private static final String LINK_MASK = "[link removed]";
    private static final String PATH_MASK = "[path removed]";
    private static final String NAME_MASK = "[name removed]";
    private static final String ADDR_MASK = "[address removed]";
    private static final String TEXT_MASK = "[text removed]";

    // Known provider key prefixes (OpenRouter, OpenAI, Anthropic, DeepSeek, Google, GitHub, Groq, xAI, Cerebras, etc.).
    private static final Pattern PROVIDER_KEYS = Pattern.compile(
            "\\b(?:"
                    + "sk-or-v1-[A-Za-z0-9_\\-]{8,}"
                    + "|sk-or-[A-Za-z0-9_\\-]{8,}"
                    + "|sk-ant-[A-Za-z0-9_\\-]{8,}"
                    + "|sk-proj-[A-Za-z0-9_\\-]{8,}"
                    + "|sk-svcacct-[A-Za-z0-9_\\-]{8,}"
                    + "|sk-[A-Za-z0-9_\\-]{10,}"
                    + "|AIza[0-9A-Za-z_\\-]{16,}"
                    + "|(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{16,}"
                    + "|github_pat_[A-Za-z0-9_]{16,}"
                    + "|gsk_[A-Za-z0-9]{12,}"
                    + "|xai-[A-Za-z0-9_\\-]{12,}"
                    + "|csk-[A-Za-z0-9_\\-]{12,}"
                    + "|kilo_[A-Za-z0-9_\\-]{10,}"
                    + "|ocg_[A-Za-z0-9_\\-]{10,}"
                    + "|sv_[A-Za-z0-9_\\-]{10,}"
                    + "|AKIA[0-9A-Z]{16}"
                    + ")\\b");

    private static final Pattern JWT = Pattern.compile(
            "\\beyJ[A-Za-z0-9_\\-]{6,}\\.[A-Za-z0-9_\\-]{6,}\\.[A-Za-z0-9_\\-]{6,}\\b");

    private static final Pattern AUTH_HEADER = Pattern.compile(
            "(?i)\\b(?:Bearer|Basic|Token)\\s+[A-Za-z0-9._~+/=\\-]{6,}");

    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)\\b(api[_\\-]?key|api[_\\-]?secret|access[_\\-]?token|refresh[_\\-]?token|id[_\\-]?token"
                    + "|auth[_\\-]?token|client[_\\-]?secret|session[_\\-]?token|subscription[_\\-]?key"
                    + "|api-subscription-key|x-api-key|authorization|password|passwd|secret|token|key)"
                    + "\\s*([:=])\\s*[\"']?([^\\s\"',;)}]{4,})[\"']?");

    // Links carrying query parameters, fragments, userinfo, or long token-like path segments.
    private static final Pattern URL_WITH_SECRET = Pattern.compile(
            "(?i)\\b(?:https?|ftp)://[^\\s\"'<>()]+");

    private static final Pattern EMAIL = Pattern.compile(
            "\\b[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}\\b");

    // Windows and Unix file paths that may contain usernames, contact names, or chat folder IDs.
    private static final Pattern FILE_PATHS = Pattern.compile(
            "(?i)(?:[A-Za-z]:\\\\[^\\s\"',;)]+|"
                    + "(?:/(?:storage/emulated/\\d+|sdcard|data/(?:user/\\d+|data)|home|Users|root|tmp|var|mnt|opt|media|shared)/[^\\s\"',;)]+)|"
                    + "(?<![A-Za-z0-9])/[A-Za-z0-9._-]+(?:/[A-Za-z0-9._-]+)+)");

    // Lines that carry foreground app/screen titles or chat fragments.
    private static final Pattern SENSITIVE_LINES = Pattern.compile(
            "(?im)^\\s*(?:\\(Maya saw [^\\n]*|(?:signed\\s+in\\s+as|account\\s+email|foreground|window\\s+title|screen\\s+text|chat\\s+message)\\s*:[^\\n]*)$");

    // Labeled personal fields in error messages.
    private static final Pattern LABELED_NAME = Pattern.compile(
            "(?i)\\b(contact|recipient|caller|sender|user|account|signed\\s+in\\s+as|logged\\s+in\\s+as|owner|name|chat\\s+with)"
                    + "\\s*[:=]\\s*[\"']?([^\\n\"',;)]{2,60})[\"']?");

    // Preposition + capitalized name(s) in error text (e.g. "Failed sending to Alice" or "Blocked for John Smith").
    private static final Pattern PREP_NAME = Pattern.compile(
            "\\b(to|from|for|with|calling|texting|messaging|emailing)\\s+([A-Z][a-z]{1,24}(?:\\s+[A-Z][a-z]{1,24}){0,2})\\b");

    // Non-loopback IPv4 addresses.
    private static final Pattern IPV4 = Pattern.compile(
            "\\b(?!127\\.0\\.0\\.1\\b)\\d{1,3}(?:\\.\\d{1,3}){3}\\b");

    // Phone-like runs: filtered in code by digit count (7..15) so versions like 2.9.1 or ports like 8765 survive.
    private static final Pattern PHONE_CANDIDATE = Pattern.compile(
            "(?<![A-Za-z0-9.])(?:\\(\\+\\d{1,5}\\)[\\s.\\-]?|(?:\\+|00)?(?:\\(\\d{1,5}\\)[\\s.\\-]?)?)\\d(?:[\\d\\s.\\-()]{5,20}\\d)(?![A-Za-z0-9.])");

    // Devanagari (Hindi) and Tamil script runs (unlikely in diagnostics, likely leaked chat/contact text).
    private static final Pattern DEVANAGARI = Pattern.compile(
            "[\\u0900-\\u097F]+(?:[\\s\\p{Punct}]+[\\u0900-\\u097F]+)*");
    private static final Pattern TAMIL = Pattern.compile(
            "[\\u0B80-\\u0BFF]+(?:[\\s\\p{Punct}]+[\\u0B80-\\u0BFF]+)*");

    // Long mixed alphanumeric tokens (32+ chars) that aren't plain version labels.
    private static final Pattern LONG_OPAQUE_TOKEN = Pattern.compile(
            "\\b(?=[A-Za-z0-9_\\-]{32,}\\b)(?=.*[A-Za-z])(?=.*\\d)[A-Za-z0-9_\\-]+\\b");

    // One allowlisted report row from CheckActivity.reportLine: known check, short result, optional known category,
    // optional bounded number or whole MB/GB. Its own number must not be taken for a phone number.
    private static final Pattern REPORT_ROW = Pattern.compile(
            "^(?:accessibility|notifications|battery|linux|helper|background|server|agent|network|space): "
                    + "(?:works|failed|not set up|unknown)"
                    + "(?: \\((?:missing|start|permission|version|kept|reach|space)\\))?"
                    + "(?: (?:0|[1-9][0-9]{0,14})(?: (?:MB|GB))?)?$");

    /** Cleans a full report or single field. Safe on null/empty input. Works line by line so known rows keep their numbers. */
    static String clean(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder out = new StringBuilder(raw.length());
        String[] lines = raw.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            boolean cr = line.endsWith("\r");
            String body = cr ? line.substring(0, line.length() - 1) : line;
            if (REPORT_ROW.matcher(body).matches()) {
                out.append(body);
            } else {
                out.append(cleanText(body));
            }
            if (cr) out.append('\r');
            if (i < lines.length - 1) out.append('\n');
        }
        return out.toString().replaceAll("\\n{3,}", "\n\n").trim();
    }

    private static String cleanText(String raw) {
        String s = raw;
        s = SENSITIVE_LINES.matcher(s).replaceAll("");
        s = redactUrls(s);
        s = EMAIL.matcher(s).replaceAll(EMAIL_MASK);
        s = JWT.matcher(s).replaceAll(TOKEN_MASK);
        s = AUTH_HEADER.matcher(s).replaceAll(TOKEN_MASK);
        s = PROVIDER_KEYS.matcher(s).replaceAll(KEY_MASK);
        s = SECRET_ASSIGNMENT.matcher(s).replaceAll("$1$2" + TOKEN_MASK);
        s = FILE_PATHS.matcher(s).replaceAll(PATH_MASK);
        s = LABELED_NAME.matcher(s).replaceAll("$1: " + NAME_MASK);
        s = PREP_NAME.matcher(s).replaceAll("$1 " + NAME_MASK);
        s = IPV4.matcher(s).replaceAll(ADDR_MASK);
        s = redactPhones(s);
        s = DEVANAGARI.matcher(s).replaceAll(TEXT_MASK);
        s = TAMIL.matcher(s).replaceAll(TEXT_MASK);
        s = LONG_OPAQUE_TOKEN.matcher(s).replaceAll(TOKEN_MASK);
        return s;
    }

    private static String redactUrls(String input) {
        Matcher m = URL_WITH_SECRET.matcher(input);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String url = m.group();
            boolean hasQueryOrFrag = url.contains("?") || url.contains("#") || url.contains("@");
            boolean hasTokenPath = url.toLowerCase(Locale.ROOT).matches(".*(?:/[a-z0-9_\\-]{24,}|token|key|secret|auth|code).*");
            if (hasQueryOrFrag || hasTokenPath) {
                m.appendReplacement(sb, Matcher.quoteReplacement(LINK_MASK));
            } else {
                // Even without a query string, drop deep paths that could contain usernames/chat IDs.
                int scheme = url.indexOf("://");
                int slash = url.indexOf('/', scheme + 3);
                if (slash > 0 && slash < url.length() - 1) {
                    m.appendReplacement(sb, Matcher.quoteReplacement(url.substring(0, slash) + "/[path removed]"));
                } else {
                    m.appendReplacement(sb, Matcher.quoteReplacement(url));
                }
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String redactPhones(String input) {
        Matcher m = PHONE_CANDIDATE.matcher(input);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String cand = m.group();
            if (isPhoneLike(cand)) {
                m.appendReplacement(sb, Matcher.quoteReplacement(PHONE_MASK));
            } else {
                m.appendReplacement(sb, Matcher.quoteReplacement(cand));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean isPhoneLike(String cand) {
        // Leave dotted versions (e.g. 27.2.12479018) and decimal numbers untouched unless prefixed with + or 00.
        boolean intl = cand.startsWith("+") || cand.startsWith("00");
        if (!intl && cand.contains(".")) {
            // Only treat dotted strings as phones if they look like 3-group dashed/dotted numbers (e.g. 555.123.4567).
            String[] parts = cand.split("\\.");
            if (parts.length != 3 || parts[0].length() != 3 || parts[1].length() != 3 || parts[2].length() != 4) {
                return false;
            }
        }
        int digits = 0;
        for (int i = 0; i < cand.length(); i++) {
            char ch = cand.charAt(i);
            if (ch >= '0' && ch <= '9') digits++;
        }
        if (digits < 7 || digits > 15) return false;
        // Plain 7-digit timestamps/version codes without +/spaces/hyphens stay; 8+ digit local numbers are phones.
        if (!intl && digits < 8 && cand.indexOf(' ') < 0 && cand.indexOf('-') < 0 && cand.indexOf('(') < 0) {
            return false;
        }
        return true;
    }
}
