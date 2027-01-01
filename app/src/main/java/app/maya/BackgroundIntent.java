package app.maya;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Associates a background instruction with a shop or a joined group of shops. */
final class BackgroundIntent {
    private static final Pattern GLOBAL = Pattern.compile("(?iu)\\b(?:don['’]?t|do not|never)\\s+open\\s+(?:any\\s+)?apps?\\b|\\bwithout\\s+(?:opening\\s+)?(?:any\\s+)?apps?\\b");
    private static final Pattern JOIN = Pattern.compile("(?iu)\\s*(?:(?:,\\s*)?(?:and|or|&)\\s*|,\\s*)");
    /** A sentence ends at ; ! ? a new line, or a full stop that is not inside an address such as shop.in. */
    private static final Pattern END = Pattern.compile("[;!?\\n]|\\.(?=\\s|$)");
    private BackgroundIntent() {}

    static boolean applies(String request, String shop, Pattern background) {
        if (request == null) return false;
        if (GLOBAL.matcher(request).find()) return true;
        if (!background.matcher(request).find()) return false;
        String target = shop == null ? "" : shop.toLowerCase(Locale.ROOT).trim();
        if (target.isEmpty() || target.equals("the browser") || target.equals("the shop")) return true;
        String text = request.toLowerCase(Locale.ROOT);
        String name = target.replaceFirst("^www\\.", "").replaceFirst("\\..*$", "");
        if (name.isEmpty()) return true;
        Matcher explicit = Pattern.compile("\\bopen\\s+(?:the\\s+)?" + Pattern.quote(name) + "\\b").matcher(text);
        while (explicit.find()) {
            String before = text.substring(Math.max(0, explicit.start() - 15), explicit.start());
            if (!before.matches("(?s).*(?:don't|don’t|do not|never|without)\\s*$")) return false;
        }
        Matcher bg = background.matcher(text);
        while (bg.find()) {
            int start = 0, end = text.length();
            Matcher stop = END.matcher(text);
            while (stop.find()) {
                if (stop.start() < bg.start()) start = stop.end();
                else if (stop.start() >= bg.end()) { end = stop.start(); break; }
            }
            String clause = text.substring(start, end);
            Matcher names = ShopNames.PATTERN.matcher(clause);
            List<String> words = new ArrayList<>();
            List<Integer> starts = new ArrayList<>(), ends = new ArrayList<>();
            int nearest = -1, distance = Integer.MAX_VALUE;
            while (names.find()) {
                int d = names.end() <= bg.start() - start ? bg.start() - start - names.end() : names.start() - (bg.end() - start);
                if (d < 0) d = 0;
                words.add(names.group()); starts.add(names.start()); ends.add(names.end());
                if (d < distance) { distance = d; nearest = words.size() - 1; }
            }
            if (nearest < 0) return true;
            int first = nearest, last = nearest;
            while (first > 0 && JOIN.matcher(clause.substring(ends.get(first - 1), starts.get(first))).matches()) first--;
            while (last + 1 < words.size() && JOIN.matcher(clause.substring(ends.get(last), starts.get(last + 1))).matches()) last++;
            for (int i = first; i <= last; i++) if (same(words.get(i), name)) return true;
        }
        return false;
    }

    /** "reliance" in the request means the shop shown as "reliance digital"; "tatacliq" the one shown as "tata cliq". */
    private static boolean same(String word, String name) {
        return word.replace(" ", "").equals(name.replace(" ", "")) || (" " + name + " ").contains(" " + word + " ");
    }
}
