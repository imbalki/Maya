package app.maya;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Says, once per site, that the screen already lists results, so a look-up is answered from them instead of going
 * through more sites. Plain Java, tested on the JVM.
 */
final class ResultsHint {
    static final String HINT = "Results are on this page. If this is a look-up, answer the user from them now: the best "
            + "3 to 5 that fit, or fewer when fewer fit, and say what you did not check. Open another site only if the "
            + "user asked to compare or named it, or nothing here fits.";
    static final long AGAIN_MS = 3 * 60_000;

    private static final Pattern PRICE = Pattern.compile("(?iu)(?:₹|\\bRs\\.?|\\bINR\\b|[$€£])\\s?(\\d[\\d,]*(?:\\.\\d+)?)"
            + "|(\\d[\\d.,]*)\\s?€");
    private static final Pattern SEATS = Pattern.compile("(?iu)(?<![\\p{L}])(?:avl|available|(?:gn|rl|pq|tq)?wl|rac)(?![\\p{L}])");

    /** Per chat and site: when the hint was given. */
    private final Map<String, Long> given = new HashMap<>();

    /** At least 3 different prices, or 3 seat or availability marks. */
    static boolean listsResults(String screen) {
        if (screen == null) return false;
        Set<String> prices = new HashSet<>();
        Matcher m = PRICE.matcher(screen);
        while (m.find()) prices.add((m.group(1) != null ? m.group(1) : m.group(2)).replace(",", ""));
        if (prices.size() >= 3) return true;
        int marks = 0;
        Matcher s = SEATS.matcher(screen);
        while (s.find()) if (++marks >= 3) return true;
        return false;
    }

    /** The hint for this screen of a browser, or null: nothing listed, or this site had it a moment ago. */
    synchronized String hint(String chat, String site, String screen, long now) {
        if (!listsResults(screen)) return null;
        String key = chat + "\n" + site;
        Long at = given.get(key);
        if (at != null && now - at < AGAIN_MS) return null;
        given.put(key, now);
        return HINT;
    }

    synchronized void runStarted(String chat) {
        given.keySet().removeIf(k -> k.startsWith(chat + "\n"));
    }
}
