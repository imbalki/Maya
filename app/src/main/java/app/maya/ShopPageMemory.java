package app.maya;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The product reads of one chat. Never serialized or shared between chats. */
final class ShopPageMemory {
    static final long FRESH_MS = 30 * 60_000L;
    private static final int MAX_VARIANTS = 8;
    private static final Pattern LABELED_PIN = Pattern.compile(
            "(?i)\\b(?:postal\\s+(?:pin|code)|pin\\s*code|delivery\\s+pin)\\s*(?:is\\s+|[:-]\\s*)?([1-9]\\d{5})\\b");
    private static final Pattern DELIVERY_PIN = Pattern.compile(
            "(?i)\\b(?:deliver(?:y|s)?\\s+to|ship(?:s|ping)?\\s+to|postal\\s+(?:pin|code)|pin\\s*code|pin)\\b[^\\d\\n]{0,48}([1-9]\\d{5})\\b");
    private static final Pattern BARE_PIN = Pattern.compile("[1-9]\\d{5}");
    private static final String POSTAL_LABEL = "(?:delivery\\s+(?:pin\\s*code|postal\\s+code|pin|location)|pincode|pin code|postal (?:pin|code)|location)";
    private static final Pattern PIN_QUESTION = Pattern.compile(
            "(?i)\\b(?:delivery (?:pin(?:\\s*code)?|postal code)|pin\\s*code|postal (?:pin|code)|zip code)\\b");
    private static final Pattern PIN_LABEL = Pattern.compile(
            "(?i)\"(?:" + POSTAL_LABEL + "\\s*[:\\-]?|deliver(?:y)?\\s+to)\\s+([1-9]\\d{5})\"");
    private static final Pattern PIN_FIELD = Pattern.compile(
            "(?i)\"([1-9]\\d{5})\"[^\\n]*?\\b(?:hint|desc)=\"" + POSTAL_LABEL + "\"[^\\n]*?\\{[^}]*\\bedit\\b");
    private static final Pattern PRIVATE_PAGE = Pattern.compile(
            "(?i)\\b(?:sign[ -]?in to (?:continue|verify)|log[ -]?in to (?:continue|verify)|login\\s*id|password|otp"
                    + "|one[ -]time (?:password|code)|verification code|payment (?:method|details|page)"
                    + "|card number|cvv|upi pin)\\b|\"(?:checkout|sign[ -]?in|log[ -]?in)\"[^\\n]*\\{heading\\}");
    private static final Pattern DATE_OR_TIMING = Pattern.compile(
            "(?i)\\b(?:today|tomorrow|mon(?:day)?|tue(?:sday)?|wed(?:nesday)?|thu(?:rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?"
                    + "|jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:tember)?"
                    + "|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?|\\d+\\s*(?:business\\s+)?(?:days?|hours?|weeks?)"
                    + "|\\d{1,2}[/.-]\\d{1,2}(?:[/.-]\\d{2,4})?|not available|unavailable|does not deliver|cannot (?:be delivered|deliver))\\b");
    private static final Pattern EXTRA = Pattern.compile("(?i)\\b(?:days?|weeks?|months?|years?|free|no|non[- ]?returnable|lifetime)\\b");
    private static final Pattern RATING_VALUE = Pattern.compile(
            "(?i)(?:\\b(?:rating|rated)\\s*[: ]\\s*[0-5](?:\\.\\d+)?\\b|\\b[0-5](?:\\.\\d+)?\\s*(?:out of\\s*5|/\\s*5|stars?\\b|★))");
    private static final Pattern RATING_COUNT = Pattern.compile("(?i)\\b(?:[\\d,]+\\s+(?:global\\s+)?ratings\\b|rating count\\s*[: ]\\s*[\\d,]+)");
    private static final Pattern ONLY_LABEL = Pattern.compile("(?i)^(?:sold by|seller|available offers?|offers?|bank offers?|(?:estimated )?delivery"
            + "|(?:free )?returns?|warranty|ratings?|rating count|(?:m\\.?r\\.?p\\.?|list price)|(?:colou?r|size|storage|variant))\\s*:?$");

    enum Field {
        PRICE("Price", ""), MRP("MRP", "\\b(?:m\\.?r\\.?p\\.?|list price|original price)\\b|\\(was"),
        OFFERS("Offers", "\\b(?:offers?|coupons?|promotions?|save|discount)\\b"),
        BANK("Bank offers", "\\b(?:bank|card|credit card|debit card|upi|cashback)\\b"),
        EXCHANGE("Exchange", "\\b(?:exchange|trade[ -]?in)\\b"),
        VARIANTS("Variants", "^(?:colou?r|size|storage|variant)\\s*:|\\b(?:colou?r|size|storage|variant)\\s+[\\w /-]+\\s+[—:]"),
        STOCK("Stock", "\\b(?:in stock|out of stock|sold out|currently unavailable|only \\d+ left|limited stock|availability)\\b"),
        SELLER("Seller", "\\b(?:sold by|seller|merchant|fulfilled by)\\b"),
        DELIVERY("Delivery", "\\b(?:deliver(?:y|s|ed)?|arriv(?:al|es|e)|shipping|ships|get it by|dispatch(?:es)?)\\b"),
        RETURNS("Returns", "\\b(?:returns?|returnable|non[- ]?returnable|replacement|exchange policy)\\b"),
        WARRANTY("Warranty", "\\bwarranty\\b"), EMI("EMI", "\\b(?:emi|no[- ]?cost emi|per month|/\\s*month|monthly)\\b"),
        RATING("Rating", ""), RATING_COUNT("Rating count", "");

        final String label;
        final Pattern pattern;

        Field(String label, String regex) {
            this.label = label;
            pattern = regex.isEmpty() ? null : Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
        }

        boolean matches(String line) { return pattern != null && pattern.matcher(line).find(); }
    }

    static Set<Field> requested(String fields) {
        Set<Field> out = EnumSet.noneOf(Field.class);
        if (fields == null) return out;
        for (String value : fields.toUpperCase(Locale.ROOT).split("[,\\s]+")) {
            for (Field f : Field.values()) if (f.name().equals(value)) out.add(f);
        }
        return out;
    }

    static final class Read {
        final String key, pin;
        final Set<Field> requested;
        final Entry cached;
        final boolean fetch, phoneOnly;

        Read(String key, String pin, Set<Field> requested, Entry cached, boolean fetch) {
            this(key, pin, requested, cached, fetch, false);
        }

        Read(String key, String pin, Set<Field> requested, Entry cached, boolean fetch, boolean phoneOnly) {
            this.key = key;
            this.pin = pin;
            this.requested = requested;
            this.cached = cached;
            this.fetch = fetch;
            this.phoneOnly = phoneOnly;
        }
    }

    static final class Entry {
        final ShopPage.Result result;
        final String url, pinAtRead, deliveryPin;
        final long readAt;
        final Map<Field, String> facts;
        final Set<Field> earlier, checkedMissing, rereadFor;
        final Map<String, String> deliveries;
        final boolean phoneRead;

        Entry(ShopPage.Result result, String url, String pinAtRead, String deliveryPin, long readAt,
              Map<Field, String> facts, Set<Field> earlier, Set<Field> checkedMissing) {
            this(result, url, pinAtRead, deliveryPin, readAt, facts, earlier, checkedMissing,
                    new LinkedHashMap<String, String>(), EnumSet.noneOf(Field.class));
        }

        Entry(ShopPage.Result result, String url, String pinAtRead, String deliveryPin, long readAt,
              Map<Field, String> facts, Set<Field> earlier, Set<Field> checkedMissing,
              Map<String, String> deliveries, Set<Field> rereadFor) {
            this.result = result;
            this.url = url;
            this.pinAtRead = pinAtRead;
            this.deliveryPin = deliveryPin;
            this.readAt = readAt;
            this.facts = facts;
            this.earlier = earlier;
            this.checkedMissing = checkedMissing;
            this.deliveries = deliveries == null ? new LinkedHashMap<String, String>() : deliveries;
            this.rereadFor = rereadFor == null ? EnumSet.noneOf(Field.class) : rereadFor;
            this.phoneRead = result != null && result.source != null && result.source.startsWith("phone");
        }

        String reply(long now, String currentPin, boolean cached) {
            StringBuilder body = new StringBuilder();
            if (!result.title.isEmpty()) body.append("Product: ").append(ShopPage.cleanLabel(result.title, 130)).append('\n');
            body.append("Link: ").append(url);
            List<String> missing = new ArrayList<>();
            for (Field f : Field.values()) {
                String value = fact(f, currentPin);
                if (value.isEmpty()) missing.add(f.label);
                else body.append('\n').append(f.label).append(earlier.contains(f) ? " (earlier read): " : ": ").append(value);
            }
            if (!missing.isEmpty()) body.append("\nNot on the page: ").append(String.join(", ", missing));
            if (!checkedMissing.isEmpty()) {
                List<String> checked = new ArrayList<>();
                for (Field field : checkedMissing) checked.add(field.label);
                body.append("\nRequested fields checked and absent: ").append(String.join(", ", checked));
            }
            String fence = Untrusted.code();
            String note = "";
            if (!cached && !rereadFor.isEmpty()) {
                List<String> labels = new ArrayList<>();
                for (Field f : rereadFor) labels.add(f.label);
                note = "\nRead this page again once because these were missing from the first read: "
                        + String.join(", ", labels) + ".";
            }
            return "Product page " + (cached ? "kept in this chat; read " + age(now) + " ago" : "read just now")
                    + " (" + java.time.Instant.ofEpochMilli(readAt) + "). Page information only:" + note
                    + "\n" + Untrusted.fenced(fence, Untrusted.defuse(body.toString()));
        }

        String fact(Field field, String currentPin) {
            String value = facts.getOrDefault(field, "");
            if (field != Field.DELIVERY || value.isEmpty()) return value;
            if (!pinAtRead.equals(currentPin)) return "";
            if (!deliveries.isEmpty()) {
                String found = null;
                boolean pinned = false;
                if (!currentPin.isEmpty() && deliveries.containsKey(currentPin)) {
                    found = deliveries.get(currentPin);
                    pinned = true;
                }
                if (found == null && deliveries.containsKey("")) found = deliveries.get("");
                if (found == null && currentPin.isEmpty() && deliveries.size() == 1) {
                    Map.Entry<String, String> only = deliveries.entrySet().iterator().next();
                    found = only.getValue();
                    pinned = !only.getKey().isEmpty();
                }
                if (found == null) return "";
                if (!pinned) return found + " (page did not verify a postal PIN)";
                return found + (currentPin.isEmpty() ? " (for the PIN shown by the shop)"
                        : " (for the chat's postal PIN)");
            }
            if (!deliveryPin.isEmpty() && !currentPin.isEmpty() && !deliveryPin.equals(currentPin)) return "";
            if (deliveryPin.isEmpty()) return value + " (page did not verify a postal PIN)";
            return value + (currentPin.isEmpty() ? " (for the PIN shown by the shop)" : " (for the chat's postal PIN)");
        }

        private String age(long now) {
            long seconds = Math.max(0, now - readAt) / 1000;
            return seconds < 60 ? seconds + " s" : (seconds / 60) + " min";
        }
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, String> aliases = new LinkedHashMap<>();
    private final Set<String> reading = new LinkedHashSet<>();
    private String pin = "";
    private boolean pinExpected;

    synchronized void ownerSaid(String words, boolean answer) {
        if (words == null) return;
        if (answer && words.startsWith("NO ANSWER")) return;
        Matcher match = LABELED_PIN.matcher(words);
        if (match.find() && !PRIVATE_PAGE.matcher(words).find()) {
            pin = match.group(1);
            pinExpected = false;
        } else if ((answer || pinExpected) && BARE_PIN.matcher(words.trim()).matches()) {
            pin = words.trim();
            pinExpected = false;
        }
    }

    synchronized String pin() { return pin; }

    synchronized boolean pinQuestion(String question) {
        if (!asksForPin(question)) return false;
        pinExpected = pin.isEmpty();
        return !pinExpected;
    }

    synchronized boolean pinAnswer(String question, String value) {
        if (!asksForPin(question) || value == null) return false;
        ownerSaid(value, true);
        return !pin.isEmpty() && value.contains(pin);
    }

    private static boolean asksForPin(String question) {
        return question != null && PIN_QUESTION.matcher(question).find() && !PRIVATE_PAGE.matcher(question).find();
    }

    synchronized String ownerShopPin(String url, String webView, String screen) {
        if (screen == null || PRIVATE_PAGE.matcher(screen).find()) return "";
        String seen = postalPinOnShopScreen(url, webView);
        if (!seen.isEmpty()) {
            pin = seen;
            pinExpected = false;
        }
        return seen;
    }

    static String postalPinOnShopScreen(String url, String webView) {
        if (!ShopPage.isKnownProductUrl(url) || ShopPage.isSignInUrl(url) || ShopPage.isActionUrl(url)
                || webView == null || PRIVATE_PAGE.matcher(webView).find()) return "";
        Set<String> values = new LinkedHashSet<>();
        for (Pattern pattern : new Pattern[]{PIN_FIELD, PIN_LABEL}) {
            Matcher matcher = pattern.matcher(webView);
            while (matcher.find()) values.add(matcher.group(1));
        }
        return values.size() == 1 ? values.iterator().next() : "";
    }

    synchronized Entry fresh(String url, long now) {
        Entry entry = entries.get(key(url));
        return entry != null && current(entry, now) ? entry : null;
    }

    synchronized Read begin(String url, String fields, long now) {
        String key = key(url);
        Entry existing = entries.get(key);
        Set<Field> requested = requested(fields);
        boolean refresh = false, phoneOnly = false;
        if (existing == null || !current(existing, now)) {
            refresh = key.isEmpty() || reading.add(key);
        } else {
            Set<Field> missing = EnumSet.noneOf(Field.class);
            for (Field f : requested) {
                if ((existing.fact(f, pin).isEmpty() || existing.earlier.contains(f))
                        && !existing.checkedMissing.contains(f)) missing.add(f);
            }
            if (!missing.isEmpty()) {
                if (!existing.phoneRead) {
                    // the plain web copy lacked the asked facts: read this product once in Chrome, then answer
                    if (key.isEmpty() || reading.add(key)) {
                        refresh = true;
                        phoneOnly = true;
                    }
                } else {
                    existing.checkedMissing.addAll(missing); // already read once in Chrome: no second read
                }
            }
        }
        return new Read(key, pin, requested, existing, refresh, phoneOnly);
    }

    synchronized void end(Read read) {
        if (read != null && read.fetch) reading.remove(read.key);
    }

    synchronized Entry keep(ShopPage.Result result, Read read, long now) {
        if (result == null || !result.ok || (read != null && !pin.equals(read.pin))) return null;
        String url = ShopPage.canonicalShopUrl(result.finalUrl);
        if (url.isEmpty() || ShopPage.isSearchListingUrl(url)
                || ShopPage.isSignInUrl(url) || ShopPage.isActionUrl(url)
                || !ShopPage.isKnownProductUrl(url) && ShopPage.pageVariants(result).isEmpty() && result.markedPrice <= 0) return null;
        String entryKey = key(url);
        Entry previous = entries.get(entryKey);
        Map<Field, String> facts = new EnumMap<>(Field.class);
        Map<String, String> deliveries = new LinkedHashMap<>();
        String pagePin = extract(result, facts, deliveries);
        Set<Field> earlier = EnumSet.noneOf(Field.class);
        Set<Field> checkedMissing = EnumSet.noneOf(Field.class);
        Set<Field> rereadFor = EnumSet.noneOf(Field.class);
        if (previous != null) {
            if (current(previous, now)) checkedMissing.addAll(previous.checkedMissing);
            if (read != null && current(previous, now)) {
                for (Field f : read.requested) {
                    if (previous.fact(f, pin).isEmpty() && !previous.checkedMissing.contains(f)) rereadFor.add(f);
                }
            }
            for (Map.Entry<Field, String> old : previous.facts.entrySet()) {
                Field f = old.getKey();
                if (facts.containsKey(f) || f == Field.DELIVERY) continue;
                facts.put(f, old.getValue());
                earlier.add(f);
            }
        }
        if (read != null) checkedMissing.addAll(read.requested);
        checkedMissing.removeIf(f -> facts.containsKey(f) && !earlier.contains(f));
        Entry entry = new Entry(result, url, pin, pagePin, now, facts, earlier, checkedMissing, deliveries, rereadFor);
        entries.put(entryKey, entry);
        String asked = ShopPage.canonicalShopUrl(result.url);
        if (!asked.isEmpty() && !asked.equals(url)) aliases.put(asked, entryKey);
        return entry;
    }

    private String key(String url) {
        String product = ShopPage.productPageKey(url);
        if (!product.isEmpty()) return product;
        String canonical = ShopPage.canonicalShopUrl(url);
        String alias = aliases.get(canonical);
        return alias != null ? alias : canonical;
    }

    private boolean current(Entry entry, long now) {
        return now >= entry.readAt && now - entry.readAt < FRESH_MS && entry.pinAtRead.equals(pin);
    }

    private static String extract(ShopPage.Result page, Map<Field, String> facts, Map<String, String> deliveries) {
        String content = ShopPage.productFactsText(page.plainText);
        Set<String> deliveryPins = new LinkedHashSet<>();
        String visiblePin = postalPinOnShopScreen(page.finalUrl, content);
        if (!visiblePin.isEmpty()) deliveryPins.add(visiblePin);
        List<String> variants = new ArrayList<>();
        Set<String> prices = new LinkedHashSet<>();
        Set<String> availability = new LinkedHashSet<>();
        for (ShopPage.PageVariant variant : ShopPage.pageVariants(page)) {
            if (!variant.price.isEmpty()) prices.add(variant.price);
            String stock = variant.availability.replaceAll("([a-z])([A-Z])", "$1 $2");
            if (!stock.isEmpty()) availability.add(stock);
            if (variants.size() < MAX_VARIANTS) variants.add(ShopPage.cleanLabel(variant.label, 64)
                    + (variant.price.isEmpty() ? "" : " " + variant.price) + (stock.isEmpty() ? "" : " (" + stock + ")"));
        }
        String price = ShopPage.productFactPrice(page, content);
        if (price.isEmpty() && "phone".equals(page.source)) price = ShopPage.phonePlainPrice(content);
        if (!price.isEmpty()) facts.put(Field.PRICE, price);
        else if (prices.size() == 1) facts.put(Field.PRICE, prices.iterator().next());
        String exchange = ShopPage.productFactExchange(content);
        if (!exchange.isEmpty()) facts.put(Field.EXCHANGE, "Exchange available, up to " + exchange);

        String[] lines = content.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.startsWith("JSON-LD:") || line.startsWith("Page title:")) continue;
            Matcher pinMatch = DELIVERY_PIN.matcher(line);
            while (pinMatch.find()) deliveryPins.add(pinMatch.group(1));
            if (ONLY_LABEL.matcher(line).matches() && i + 1 < lines.length
                    && !ONLY_LABEL.matcher(lines[i + 1].trim()).matches()) line += " " + lines[i + 1].trim();
            keepLine(facts, variants, line, deliveries);
        }
        if (!variants.isEmpty()) facts.put(Field.VARIANTS, String.join("; ", variants));
        if (availability.size() == 1) facts.putIfAbsent(Field.STOCK, availability.iterator().next());
        return deliveryPins.size() == 1 ? deliveryPins.iterator().next() : "";
    }

    private static void keepLine(Map<Field, String> facts, List<String> variants, String line,
                                 Map<String, String> deliveries) {
        // PINs in a shop's location text stay in Entry's delivery map, outside the tool response.
        Matcher pin = DELIVERY_PIN.matcher(line);
        Set<String> pinsHere = new LinkedHashSet<>();
        while (pin.find()) pinsHere.add(pin.group(1));
        String withoutPin = line;
        for (String p : pinsHere) withoutPin = withoutPin.replace(p, "");
        boolean offer = Field.BANK.matches(line) || Field.OFFERS.matches(line);
        String text = ShopPage.cleanLabel(withoutPin, offer ? 400 : 155);
        if (text.isEmpty() || ONLY_LABEL.matcher(text).matches()) return;
        boolean money = ShopPage.hasPageAmount(text);
        if (Field.MRP.matches(text) && money) facts.putIfAbsent(Field.MRP, text);
        if (Field.STOCK.matches(text)) facts.putIfAbsent(Field.STOCK, text);
        if (Field.SELLER.matches(text)) facts.putIfAbsent(Field.SELLER, text);
        if (Field.DELIVERY.matches(text) && DATE_OR_TIMING.matcher(text).find()) {
            String key = pinsHere.size() == 1 ? pinsHere.iterator().next() : "";
            addDelivery(facts, deliveries, key, text);
        }
        if (Field.RETURNS.matches(text) && EXTRA.matcher(text).find()) facts.putIfAbsent(Field.RETURNS, text);
        if (Field.WARRANTY.matches(text)) facts.putIfAbsent(Field.WARRANTY, text);
        if (Field.EMI.matches(text) && (money || text.matches("(?is).*\\d.*"))) addOffer(facts, Field.EMI, text);
        if (RATING_VALUE.matcher(text).find()) facts.putIfAbsent(Field.RATING, text);
        if (RATING_COUNT.matcher(text).find()) facts.putIfAbsent(Field.RATING_COUNT, text);
        if (Field.VARIANTS.matches(text) && variants.size() < MAX_VARIANTS && !variants.contains(text)) variants.add(text);
        if (Field.EXCHANGE.matches(text) && !money && !Field.RETURNS.matches(text)) facts.putIfAbsent(Field.EXCHANGE, text);
        if (Field.BANK.matches(text) && !Field.EXCHANGE.matches(text)) addOffer(facts, Field.BANK, text);
        else if (Field.OFFERS.matches(text) && !Field.EXCHANGE.matches(text)) addOffer(facts, Field.OFFERS, text);
    }

    private static void addOffer(Map<Field, String> facts, Field field, String text) {
        String existing = facts.get(field);
        if (existing == null) facts.put(field, text);
        else if (!existing.contains(text)) facts.put(field, existing + " / " + text);
    }

    private static void addDelivery(Map<Field, String> facts, Map<String, String> deliveries, String key, String text) {
        String k = key == null ? "" : key;
        String existing = deliveries.get(k);
        if (existing == null) deliveries.put(k, text);
        else if (!existing.contains(text)) deliveries.put(k, existing + " / " + text);
        String all = facts.get(Field.DELIVERY);
        if (all == null) facts.put(Field.DELIVERY, text);
        else if (!all.contains(text)) facts.put(Field.DELIVERY, all + " / " + text);
    }
}
