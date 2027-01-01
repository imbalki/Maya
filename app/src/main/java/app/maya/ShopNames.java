package app.maya;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** Shop words shared with product-query filtering and shop-specific decisions. */
final class ShopNames {
    static final Set<String> WORDS = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "amazon", "flipkart", "myntra", "decathlon", "bigbasket", "croma", "jiomart", "meesho", "nykaa", "ajio",
            "tatacliq", "snapdeal", "reliance", "digital", "1mg", "tata", "blinkit", "zepto", "instamart", "swiggy",
            "vijay sales", "walmart", "ebay", "target", "best buy", "aliexpress")));
    static final Pattern PATTERN;
    static {
        StringBuilder b = new StringBuilder("(?iu)(?<![\\p{L}\\d])(?:");
        boolean first = true;
        for (String word : WORDS) { if (!first) b.append('|'); b.append(Pattern.quote(word)); first = false; }
        PATTERN = Pattern.compile(b.append(")(?![\\p{L}\\d])").toString());
    }
    private ShopNames() {}
}
