package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Pure decisions for the Maya brain and model screens (N7): filters, search, price and date wording. */
final class MayaModelLogic {
    private MayaModelLogic() {
    }

    /** The filter chips, in the approved design order. */
    enum Filter {
        RECOMMENDED("recommended"), FREE("free"), CHEAP("cheap"),
        SEES_PICTURES("pictures"), ALL("all");

        final String key;

        Filter(String key) {
            this.key = key;
        }

        static Filter fromKey(String value) {
            if (value != null) for (Filter f : values()) if (f.key.equals(value)) return f;
            return RECOMMENDED;
        }
    }

    /** A listed price counts as cheap up to this many US dollars per million tokens in and out. */
    static final double CHEAP_IN = 0.50;
    static final double CHEAP_OUT = 1.50;
    /** At most this many model cards are built at once; Show more adds the same number again. */
    static final int PAGE_SIZE = 40;
    /** Wait this long after the last typed letter before filtering and redrawing the list. */
    static final long SEARCH_DEBOUNCE_MS = 200L;

    /** One model as the screen shows it; every fact comes from the existing model lists. */
    static final class Model {
        final String id;
        final String name;
        final String provider;
        final boolean free;
        /** True when the list said whether it is free or what it costs; false leaves the price line out. */
        final boolean priceKnown;
        final boolean seesPictures;
        final boolean usesTools;
        final boolean keepsData;
        /** True when the service listed picture/tool capabilities for this model. */
        final boolean hasCaps;
        final boolean hasPrice;
        final double priceIn;
        final double priceOut;
        final long contextTokens;
        /** The list's own release field (an ISO date, year-month or epoch seconds), or "". */
        final String released;
        final boolean current;
        /** True when this model is in the service's saved short list (Recommended/Free at rest use only these). */
        final boolean listed;

        Model(String id, String name, String provider, boolean free, boolean priceKnown,
              boolean seesPictures, boolean usesTools, boolean keepsData, boolean hasCaps,
              boolean hasPrice, double priceIn, double priceOut, long contextTokens,
              String released, boolean current) {
            this(id, name, provider, free, priceKnown, seesPictures, usesTools, keepsData, hasCaps,
                    hasPrice, priceIn, priceOut, contextTokens, released, current, true);
        }

        Model(String id, String name, String provider, boolean free, boolean priceKnown,
              boolean seesPictures, boolean usesTools, boolean keepsData, boolean hasCaps,
              boolean hasPrice, double priceIn, double priceOut, long contextTokens,
              String released, boolean current, boolean listed) {
            this.id = id == null ? "" : id;
            this.name = name == null || name.trim().isEmpty() ? this.id : name;
            this.provider = provider == null ? "" : provider;
            this.free = free;
            this.priceKnown = priceKnown;
            this.seesPictures = seesPictures;
            this.usesTools = usesTools;
            this.keepsData = keepsData;
            this.hasCaps = hasCaps;
            this.hasPrice = hasPrice;
            this.priceIn = priceIn;
            this.priceOut = priceOut;
            this.contextTokens = Math.max(0L, contextTokens);
            this.released = released == null ? "" : released.trim();
            this.current = current;
            this.listed = listed;
        }
    }

    static boolean cheap(Model m) {
        if (m == null || !m.priceKnown) return false;
        if (m.free) return true;
        return m.hasPrice && m.priceIn <= CHEAP_IN && m.priceOut <= CHEAP_OUT;
    }

    /** Free or low-cost, sees pictures, uses tools and does not keep what is sent. */
    static boolean recommended(Model m) {
        if (m == null) return false;
        boolean safe = m.hasCaps && m.seesPictures && m.usesTools && !m.keepsData;
        return safe && ((m.priceKnown && m.free) || cheap(m));
    }

    static boolean matchesFilter(Model m, Filter filter) {
        if (m == null) return false;
        if (filter == null) filter = Filter.ALL;
        switch (filter) {
            case RECOMMENDED: return recommended(m);
            case FREE: return m.free;
            case CHEAP: return cheap(m);
            case SEES_PICTURES: return m.hasCaps && m.seesPictures;
            case ALL:
            default: return true;
        }
    }

    /** Case-insensitive search over name, id, provider and capability words; every typed word must match. */
    static boolean matchesQuery(Model m, String query) {
        if (m == null) return false;
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return true;
        String hay = (m.name + " " + m.id + " " + m.provider + " " + tagsText(m)).toLowerCase(Locale.ROOT);
        for (String word : q.split("\\s+")) {
            if (!word.isEmpty() && !hay.contains(word)) return false;
        }
        return true;
    }

    /**
     * Recommended and Free with an empty search keep the service's saved short list; All, Cheap, Sees pictures and
     * any search use every chat model the service lists.
     */
    static boolean allowedByShortList(Model m, Filter filter, String query) {
        if (m == null) return false;
        boolean blank = query == null || query.trim().isEmpty();
        if (!blank) return true;
        return !(filter == Filter.RECOMMENDED || filter == Filter.FREE) || m.listed;
    }

    /** The models to show, keeping the list's order. */
    static List<Model> filtered(List<Model> all, Filter filter, String query) {
        if (all == null || all.isEmpty()) return Collections.emptyList();
        boolean searching = query != null && !query.trim().isEmpty();
        Filter f = filter == null ? Filter.ALL : filter;
        List<Model> out = new ArrayList<>();
        for (Model m : all) {
            if (m == null || !matchesQuery(m, query)) continue;
            if (searching) {
                // Typing searches every chat model of the service whatever filter is on, except Free stays free only.
                if (f == Filter.FREE && !matchesFilter(m, Filter.FREE)) continue;
            } else if (!matchesFilter(m, f) || !allowedByShortList(m, f, query)) {
                continue;
            }
            out.add(m);
        }
        return out;
    }

    /**
     * What the screen shows: filtered matches, except that with an empty search box the model in use is
     * always the first card, in every filter, even when it does not match that filter.
     */
    static List<Model> visible(List<Model> all, Filter filter, String query) {
        List<Model> out = new ArrayList<>(filtered(all, filter, query));
        if (query != null && !query.trim().isEmpty()) return out;
        Model current = null;
        if (all != null) {
            for (Model m : all) {
                if (m != null && m.current) {
                    current = m;
                    break;
                }
            }
        }
        if (current == null) return out;
        boolean blank = query == null || query.trim().isEmpty();
        Filter f = filter == null ? Filter.ALL : filter;
        if (blank && (f == Filter.RECOMMENDED || f == Filter.FREE) && !current.listed) return out;
        for (int i = out.size() - 1; i >= 0; i--) {
            if (out.get(i).current) out.remove(i);
        }
        out.add(0, current);
        return out;
    }

    /** How many cards the first page shows. */
    static int initialShown(int total) {
        return Math.min(PAGE_SIZE, Math.max(0, total));
    }

    /** How many cards Show more shows next. */
    static int moreShown(int shown, int total) {
        int safeTotal = Math.max(0, total);
        return Math.min(safeTotal, Math.max(0, shown) + PAGE_SIZE);
    }

    static boolean hasMore(int shown, int total) {
        return shown < total;
    }

    /** Keep a saved count valid for a freshly loaded list. */
    static int clampShown(int shown, int total) {
        if (total <= 0) return 0;
        if (shown <= 0) return initialShown(total);
        return Math.min(shown, total);
    }

    /** Real listed price, plain words; empty when the list did not say; never an example number. */
    static String priceText(Model m) {
        if (m == null || !m.priceKnown) return "";
        if (m.free) return "Free";
        if (!m.hasPrice) return "Paid";
        return "$" + OpenRouterModels.priceAmount(m.priceIn) + " per million tokens read, $"
                + OpenRouterModels.priceAmount(m.priceOut) + " per million tokens written";
    }

    static String contextText(Model m) {
        return m == null || m.contextTokens <= 0 ? "" : "Context " + tokens(m.contextTokens);
    }

    static String releaseText(Model m) {
        if (m == null || m.released.isEmpty()) return "";
        String raw = m.released.trim();
        int year = 0, month = 0;
        java.util.regex.Matcher iso = java.util.regex.Pattern.compile("^(\\d{4})-(\\d{1,2})(?:-\\d{1,2})?").matcher(raw);
        if (iso.find()) {
            year = Integer.parseInt(iso.group(1));
            month = Integer.parseInt(iso.group(2));
        } else {
            try {
                double n = Double.parseDouble(raw);
                long millis = n > 1_000_000_000_000d ? (long) n : (long) (n * 1000d);
                java.util.Calendar cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"), Locale.US);
                cal.setTimeInMillis(millis);
                year = cal.get(java.util.Calendar.YEAR);
                month = cal.get(java.util.Calendar.MONTH) + 1;
            } catch (NumberFormatException ignored) {
                return "";
            }
        }
        if (month < 1 || month > 12 || year < 1900) return "";
        String[] names = {"Jan", "Feb", "Mar", "Apr", "May", "Jun",
                "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
        return "Released " + names[month - 1] + " " + year;
    }

    static String metaLine(Model m) {
        String context = contextText(m), released = releaseText(m);
        if (!context.isEmpty() && !released.isEmpty()) return context + " \u00b7 " + released;
        return context.isEmpty() ? released : context;
    }

    static String tagsText(Model m) {
        if (m == null || !m.hasCaps) return "";
        StringBuilder b = new StringBuilder();
        append(b, m.seesPictures ? "Sees pictures" : "Can't see pictures");
        append(b, m.usesTools ? "Uses tools" : "No tools");
        if (m.keepsData) append(b, "May keep your data");
        return b.toString();
    }

    private static void append(StringBuilder b, String part) {
        if (b.length() > 0) b.append(" \u00b7 ");
        b.append(part);
    }

    /** Anything not known to be free asks before new chats are set to use it. */
    static boolean requiresPaidConfirm(Model m) {
        return m != null && !(m.priceKnown && m.free);
    }

    /** 1048576 to "1M", 200000 to "200K", 8104 to "8.1K". */
    static String tokens(long n) {
        if (n >= 1_000_000) return trim(String.format(Locale.ROOT, "%.1f", n / 1_000_000.0)) + "M";
        if (n >= 10_000) return Math.round(n / 1000.0) + "K";
        if (n >= 1000) return trim(String.format(Locale.ROOT, "%.1f", n / 1000.0)) + "K";
        return String.valueOf(n);
    }

    private static String trim(String s) {
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }
}
