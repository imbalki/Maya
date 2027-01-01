package app.maya;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Associates a background instruction with the named shop in the same clause. */
final class BackgroundIntent {
    private static final Pattern GLOBAL = Pattern.compile("(?i)\\b(?:don['’]?t|do not|never)\\s+open\\s+any\\s+apps?\\b|\\bwithout\\s+(?:opening\\s+)?any\\s+apps?\\b");
    private static final Pattern SHOPS = Pattern.compile("(?i)\\b(?:amazon|flipkart|myntra|ajio|meesho|walmart|ebay|target|best buy|aliexpress)\\b");
    private BackgroundIntent() {}

    static boolean applies(String request, String shop, Pattern background) {
        if (request == null || !background.matcher(request).find()) return false;
        if (GLOBAL.matcher(request).find()) return true;
        String target = shop == null ? "" : shop.toLowerCase(Locale.ROOT).trim();
        if (target.isEmpty() || target.equals("the browser") || target.equals("the shop")) return true;
        String text = request.toLowerCase(Locale.ROOT);
        String name = target.replaceFirst("^www\\.", "").replaceFirst("\\..*$", "");
        if (name.isEmpty()) return true;
        Pattern open = Pattern.compile("\\bopen\\s+(?:the\\s+)?" + Pattern.quote(name) + "\\b");
        Matcher explicit = open.matcher(text);
        while (explicit.find()) {
            String before = text.substring(Math.max(0, explicit.start() - 15), explicit.start());
            if (!before.matches("(?s).*(?:don't|don’t|do not|never|without)\\s*$")) return false;
        }
        Matcher bg = background.matcher(text);
        while (bg.find()) {
            int start = Math.max(text.lastIndexOf(';', bg.start()), Math.max(text.lastIndexOf('.', bg.start()), text.lastIndexOf('!', bg.start()))) + 1;
            int end = text.indexOf(';', bg.end());
            if (end < 0) end = text.length();
            String clause = text.substring(start, end);
            Matcher names = SHOPS.matcher(clause);
            String nearest = null;
            int distance = Integer.MAX_VALUE;
            while (names.find()) {
                int d = names.end() <= bg.start() - start ? bg.start() - start - names.end() : names.start() - (bg.end() - start);
                if (d < 0) d = 0;
                if (d < distance) { distance = d; nearest = names.group(); }
            }
            if (nearest == null) return true;
            if (nearest.equals(name)) return true;
        }
        return false;
    }
}
