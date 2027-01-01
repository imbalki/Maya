package app.maya;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative evidence from a page actually read in the browser during this request. */
final class PhonePriceEvidence {
    private static final Pattern PRICE = Pattern.compile("(?iu)(?:₹|\\brs\\.?|\\binr\\b|[$€£])\\s*\\d[\\d,]*(?:\\.\\d+)?");
    private static final Pattern BLOCK = Pattern.compile("(?iu)\\b(?:captcha|access denied|verify you are human|robot check)\\b");

    static boolean supports(String expected, String actual, String screen, String answer) {
        if (expected == null || actual == null || screen == null || answer == null || BLOCK.matcher(screen).find()) return false;
        try {
            String host = SearchWatch.site(expected);
            if (host.isEmpty() || !host.equals(SearchWatch.site(actual))) return false;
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
                while (seen.find()) {
                    String observed = amount(seen.group());
                    if (observed.equals(wanted) || tenGrams(answer.substring(prices.end()), wanted, observed)) {
                        found = true;
                        break;
                    }
                }
                if (!found) return false;
            }
            return any;
        } catch (Exception ignored) { return false; }
    }

    private static boolean tenGrams(String after, String wanted, String observed) {
        if (!Pattern.compile("(?iu)^\\s*(?:per\\s+)?10\\s*(?:g|gm|gram|grams)\\b").matcher(after).find()) return false;
        String[] a = wanted.split(":"), b = observed.split(":");
        return a.length == 2 && b.length == 2 && a[0].equals(b[0])
                && new BigDecimal(b[1]).multiply(BigDecimal.TEN).compareTo(new BigDecimal(a[1])) == 0;
    }
    private static String amount(String s) {
        String lower = s.toLowerCase(Locale.ROOT);
        String currency = lower.startsWith("₹") || lower.startsWith("rs") || lower.startsWith("inr") ? "inr"
                : lower.substring(0, 1);
        return currency + ":" + lower.substring(nextDigit(lower)).replaceAll("[^0-9.]", "");
    }
    private static int nextDigit(String s) { int i = 0; while (i < s.length() && !Character.isDigit(s.charAt(i))) i++; return i; }
    private PhonePriceEvidence() {}
}
