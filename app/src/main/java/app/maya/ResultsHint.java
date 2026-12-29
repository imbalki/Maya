package app.maya;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Says what a browser screen already shows that answers a look-up, so it is answered from there instead of going
 * through more screens and sites. It goes by what fits: a free seat counts, a waiting list doesn't. Plain Java, tested
 * on the JVM.
 */
final class ResultsHint {
    static final String HINT = "Results are on this page. If this is a look-up, answer the user from them now: the best "
            + "3 to 5 that fit, or fewer when fewer fit, and say what you did not check. Open another site only if the "
            + "user asked to compare or named it, or nothing here fits.";
    static final String WAITING = "Most entries on this page are waiting list. If this is a look-up, before scrolling, "
            + "tap the page's own filter for free seats if it has one (such as \"Best Available\" or \"Available\").";
    static final String FIRM = "If this is a look-up: you already have results that fit. Stop using the phone and answer "
            + "the user now.";
    static final long AGAIN_MS = 3 * 60_000;

    private static final Pattern PRICE = Pattern.compile("(?iu)(?:₹|\\bRs\\.?|\\bINR\\b|[$€£])\\s?(\\d[\\d,]*(?:\\.\\d+)?)"
            + "|(\\d[\\d.,]*)\\s?€");
    /**
     * A free seat: the mark with a number above 0 ("AVL 82", "AVAILABLE-0042", "CURR_AVBL 5"). The plain word
     * "Available" with a number counts only when nothing, punctuation or "seats"/"berths" follows: a shop's
     * "Available 3 colours" or "available 24 hours" is no seat.
     */
    private static final Pattern FREE = Pattern.compile("(?ium)(?<![\\p{L}])(?<!not )(?:"
            + "(?:curr[_ -]?avbl|avbl|avl)[ \\t#:_-]{0,3}0*+[1-9]\\d*+"
            + "|available-0*+[1-9]\\d*+"
            + "|available[ \\t#:_]{0,3}0*+[1-9]\\d*+(?=[ \\t]*(?:$|\\p{P}(?!\\d)|(?:seats?|berths?)(?![\\p{L}]))))");
    private static final Pattern WAIT = Pattern.compile("(?iu)(?<![\\p{L}])(?:gn|rl|pq|tq)?wl(?![\\p{L}])[ \\t#:_-]{0,3}\\d");

    /** Per chat and site and kind: when the waiting list or price hint was given. */
    private final Map<String, Long> given = new HashMap<>();
    /** Per chat that was told of free seats: {when, browser screens since}. */
    private final Map<String, long[]> seats = new HashMap<>();

    /** The free seats the screen shows, the first three as written. */
    static Set<String> freeSeats(String screen) {
        Set<String> out = new LinkedHashSet<>();
        if (screen == null) return out;
        Matcher m = FREE.matcher(screen);
        while (out.size() < 3 && m.find()) out.add(m.group());
        return out;
    }

    static boolean waitingList(String screen) {
        if (screen == null || !freeSeats(screen).isEmpty()) return false;
        Matcher m = WAIT.matcher(screen);
        for (int n = 1; m.find(); n++) if (n == 3) return true;
        return false;
    }

    /** At least 3 different prices. */
    static boolean listsPrices(String screen) {
        if (screen == null) return false;
        Set<String> prices = new HashSet<>();
        Matcher m = PRICE.matcher(screen);
        while (m.find()) prices.add((m.group(1) != null ? m.group(1) : m.group(2)).replace(",", ""));
        return prices.size() >= 3;
    }

    /**
     * What to add to this screen of a browser, or null. chat: null when no run is known, so nothing lasts longer than
     * 3 minutes. compare: the user asked to compare, so going on is not told off.
     */
    synchronized String hint(String chat, String site, String screen, boolean compare, long now) {
        long[] told = seats.get(String.valueOf(chat));
        if (told != null && chat == null && now - told[0] >= AGAIN_MS) {
            seats.remove(String.valueOf(chat));
            told = null;
        }
        // from the second screen after the free seats were named: every one says to stop
        if (told != null) return ++told[1] >= 2 && !compare ? FIRM : null;
        Set<String> free = freeSeats(screen);
        if (!free.isEmpty()) {
            seats.put(String.valueOf(chat), new long[]{now, 0});
            return "Seats are free on this page: " + String.join(", ", free) + ". Check they are for the date and route "
                    + "asked. If this is a look-up, answer now with the trains, classes and fares you have seen; one more "
                    + "screen at most if you have fewer than 3; then offer to look further.";
        }
        boolean waiting = waitingList(screen);
        if (!waiting && !listsPrices(screen)) return null;
        String key = chat + "\n" + site + "\n" + waiting;
        Long at = given.get(key);
        if (at != null && now - at < AGAIN_MS) return null;
        given.put(key, now);
        return waiting ? WAITING : HINT;
    }

    synchronized void runStarted(String chat) {
        given.keySet().removeIf(k -> k.startsWith(chat + "\n"));
        seats.remove(String.valueOf(chat));
    }
}
