package app.maya;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative evidence from a page actually read in the browser during this request. */
final class PhonePriceEvidence {
    private static final Pattern PRICE = Pattern.compile("(?iu)(?:₹|\\brs\\.?|\\binr\\b|[$€£])\\s*\\d[\\d,]*(?:\\.\\d+)?");
    private static final Pattern BLOCK = Pattern.compile("(?iu)\\b(?:sign[ -]?in|log[ -]?in|captcha|access denied|blocked|verify you are human|robot check)\\b");

    static boolean supports(String expected, String actual, String screen, String answer) {
        if (expected == null || actual == null || screen == null || answer == null || BLOCK.matcher(screen).find()) return false;
        try {
            URI e = new URI(expected), a = new URI(actual);
            String eh = e.getHost(), ah = a.getHost();
            if (eh == null || ah == null || !eh.equalsIgnoreCase(ah)
                    || !("http".equalsIgnoreCase(e.getScheme()) || "https".equalsIgnoreCase(e.getScheme()))
                    || !("http".equalsIgnoreCase(a.getScheme()) || "https".equalsIgnoreCase(a.getScheme()))
                    || !path(e).equals(path(a)) || !java.util.Objects.equals(e.getRawQuery(), a.getRawQuery())) return false;
            String host = eh.toLowerCase(Locale.ROOT).replaceFirst("^(www|m)\\.", "");
            String brand = host.split("\\.")[0];
            if (brand.length() < 3 || !Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])" + Pattern.quote(brand)
                    + "(?![\\p{L}\\p{N}])").matcher(answer).find()) return false;
            // A bare grouped number may be another price; do not claim it was checked.
            if (Pattern.compile("\\b\\d{1,3}(?:,\\d{2,3})+\\b").matcher(PRICE.matcher(answer).replaceAll(" ")).find()) return false;
            Matcher prices = PRICE.matcher(answer);
            boolean any = false;
            while (prices.find()) {
                any = true;
                String wanted = amount(prices.group());
                Matcher seen = PRICE.matcher(screen);
                boolean found = false;
                while (seen.find()) if (amount(seen.group()).equals(wanted)) { found = true; break; }
                if (!found) return false;
            }
            return any;
        } catch (Exception ignored) { return false; }
    }

    private static String path(URI u) { return u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath(); }
    private static String amount(String s) {
        String lower = s.toLowerCase(Locale.ROOT);
        String currency = lower.startsWith("₹") || lower.startsWith("rs") || lower.startsWith("inr") ? "inr"
                : lower.substring(0, 1);
        return currency + ":" + lower.substring(nextDigit(lower)).replaceAll("[^0-9.]", "");
    }
    private static int nextDigit(String s) { int i = 0; while (i < s.length() && !Character.isDigit(s.charAt(i))) i++; return i; }
    private PhonePriceEvidence() {}
}
