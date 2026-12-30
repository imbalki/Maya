package app.maya;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Shop and look-up searches: plain rules, no Android. A shopping or look-up request should get what the agent found
 * within about 3 minutes or 5 different sites. Two shops that have been read (a successful page read, or a screen
 * read on a site after it was opened) make Maya finish sooner: after about 30 s of further work she reminds the
 * agent to answer now and not ask whether to keep looking; the firm stop then runs as after the ordinary reminder.
 * Opening a shop is not a read. Time and site limits are never switched off by the number of shops. A request that
 * is only an app action, a long or complete search, or a user who already said to keep looking is left alone. A
 * look-up that also asks to send is still watched.
 */
final class SearchWatch {
    static final long LIMIT_MS = 3 * 60_000;
    static final int LIMIT_SITES = 5;
    /** The page reads (not on the phone) a watched look-up gets in a run; see linux/maya-opencode-notes.js. */
    static final int PAGE_READS = 5;
    /** The one reminder Maya gives in a request (exact wording). */
    static final String REMINDER = "You have been searching for a while. Stop here for now: give what you have found "
            + "in a short answer, say what you could not check, and ask whether to keep looking.";
    /** After two shops have been read, about this long of further work. */
    static final long TWO_SHOPS_MS = 30_000;
    /** The reminder when two shops have been read (exact wording). */
    static final String TWO_SHOPS_REMINDER = "You have two shops. Answer now with what you have; do not ask whether "
            + "to keep looking.";
    /** First shop page that has a price: say it at once, then a second shop. */
    static final String FIRST_LINE = "Say this shop's result in one line before your next step. Then a second shop, "
            + "or say which could not be read and why. Exchange: say only 'exchange available, up to X'; "
            + "never subtract an 'up to' amount.";
    /** Search snippets are not a shop page. */
    static final String SEARCH_TEXT = "Search text is only to find the shop page. Use phone_read_shop_page on the "
            + "shop's own page (sorted search pages first) before giving a price.";
    /** One line under a shopping answer whose price was not read on a shop page. */
    static final String UNCONFIRMED = "This price is from search results. I could not confirm it on the shop's page.";
    private static final Pattern PRICE = Pattern.compile(
            "(?iu)(?:₹|\\brs\\.?|\\binr\\b|[$€£])\\s?\\d[\\d,]*(?:\\.\\d+)?|\\b\\d{1,3}(?:,\\d{3})+\\b|\\b\\d{1,2}(?:,\\d{2}){2,}\\b");
    private static final Pattern CURRENCY = Pattern.compile("(?iu)(?:₹|\\brs\\.?|\\binr\\b|[$€£])\\s?\\d");

    private static final Pattern LOOK_UP = Pattern.compile("(?iu)\\b(search|look\\s*up|lookup|find|compare|price|prices|"
            + "pricing|cost|cheapest|deals?|shops?|stores?|where\\s+to\\s+buy|how\\s+much|best\\s+(?:price|deal|option|phone|laptop))\\b");
    /** Shop look-ups: a price, a shop, or buying words. Travel and other facts stay look-ups without this. */
    private static final Pattern SHOP = Pattern.compile("(?iu)\\b(price|prices|pricing|cost|cheapest|cheap|deals?|"
            + "shops?|stores?|where\\s+to\\s+buy|how\\s+much|buy|buying)\\b");
    /** Look-up verbs (not only "shop" or a travel noun) so a mixed find-and-send is still watched. */
    private static final Pattern FIND = Pattern.compile("(?iu)\\b(search|look\\s*up|lookup|find|compare|price|prices|"
            + "pricing|cost|cheapest|how\\s+much|where\\s+to\\s+buy)\\b");
    private static final Pattern APP_ACTION = Pattern.compile("(?iu)\\b(send|reply|open|tap|type|play|pause|resume|set|"
            + "turn\\s+(?:on|off)|delete|remove|install|uninstall|post|comment|follow|subscribe|pay|checkout|remind|"
            + "navigate|share|forward|call|message|book|order|add\\s+to\\s+cart)\\b");
    /** A travel look-up stays one when it says "book": nothing is chosen yet. */
    private static final Pattern TRAVEL = Pattern.compile("(?iu)\\b(trains?|flights?|bus|buses|hotels?|tickets?|seats?|"
            + "availability)\\b");
    /** In a travel request these words don't make it an app action: only a command that starts with "open" or "set" does. */
    private static final Pattern TRAVEL_WORDS = Pattern.compile("(?iu)\\b(book|open|set)\\b");
    private static final Pattern COMMAND = Pattern.compile("(?iu)^\\s*(?:(?:please|maya)[\\s,]+)*(?:open|set)\\b");
    private static final Pattern CHOSEN = Pattern.compile("(?iu)^\\s*(?:(?:please|maya|ok|okay|yes)[\\s,]+)*book\\s+"
            + "(?:this|that|it|the\\s+(?:first|second|third|last|cheapest)|number\\s*\\d)\\b");
    private static final String NOT_DONE = "(?:book(?:ing)?|order(?:ing)?|pay(?:ing)?|buy(?:ing)?|sign(?:ing)?[\\s-]*in|"
            + "log(?:ging)?[\\s-]*in)(?:\\s+(?:anything|it|them|one|yet))?";
    /** "Do not book or sign in", "without paying": what is not to be done is no action. */
    private static final Pattern NEGATED = Pattern.compile("(?iu)\\b(?:do\\s+not|don['’]?t|without|no\\s+need\\s+to|never)\\s+"
            + NOT_DONE + "(?:(?:\\s*,\\s*|\\s+)(?:(?:or|and|nor)\\s+)?" + NOT_DONE + ")*");
    private static final Pattern COMPARE = Pattern.compile("(?iu)\\bcompar(?:e|es|ing|ison)\\b");
    private static final Pattern BASKET = Pattern.compile("(?iu)\\b(basket|cart|trolley|bag)\\b");
    private static final Pattern LONG_SEARCH = Pattern.compile("(?iu)\\b(all|every|each|complete|completing|full|"
            + "thorough|thoroughly|exhaustive|exhaustively|deep|research|detailed|in\\s+detail|everything|comprehensive|"
            + "entire|take\\s+your\\s+time|long\\s+search)\\b");
    private static final Pattern KEEP_LOOKING = Pattern.compile("(?iu)(keep\\s+(?:on\\s+)?(?:looking|searching)|"
            + "don'?t\\s+stop|do\\s+not\\s+stop|continue\\s+(?:looking|searching|the\\s+search)|"
            + "go\\s+on\\s+(?:looking|searching)|carry\\s+on\\s+(?:looking|searching)|search\\s+more|look\\s+more|"
            + "look\\s+further|try\\s+more\\s+(?:shops|sites|stores)|check\\s+more\\s+(?:shops|sites|stores))");
    private static final Pattern MORE_SHOPS = Pattern.compile("(?iu)\\b(?:more|another|third|three|four|five|six|"
            + "seven|eight|nine|ten|[3-9]|[1-9]\\d+)\\s+(?:shops?|sites?|stores?)\\b");
    private static final Pattern EXCHANGE = Pattern.compile("(?iu)\\bexchang");
    private static final Pattern SCREENSHOT = Pattern.compile("(?iu)\\bscreenshots?\\b");
    private static final Pattern DELIVERY = Pattern.compile("(?iu)\\bdeliver(?:y|ies|ed|ing)?\\b");
    private static final Pattern SEARCH_HOST = Pattern.compile("(?i)^(?:www\\.|m\\.)?(?:google\\.[a-z.]+|bing\\.com|"
            + "duckduckgo\\.com|search\\.yahoo\\.com|yahoo\\.com|yandex\\.[a-z.]+|search\\.brave\\.com|brave\\.com|"
            + "ecosia\\.org|startpage\\.com|baidu\\.com|qwant\\.com)$");
    /** A short reply that only says what the agent will do next is not an answer. */
    private static final Pattern NEXT_STEP = Pattern.compile("(?iu)"
            + "(?:^\\s*(?:let me|let's|i'?ll|i will|i'?m going to|i am going to|i'?m checking|i am checking"
            + "|checking|looking|searching|trying)\\b)"
            + "|\\b(?:let me|let's|i'?ll|i will|i'?m going to|i am going to)\\b[^.!?\\n]{0,60}"
            + "\\b(?:check|checking|look|looking|search|searching|try|trying|open|opening|visit|visiting"
            + "|compare|comparing|find|finding|see|seeing)\\b");

    private final long start;
    private final boolean watch, wantsAll, compare, basket, skipEarly, shop;
    private long dueAt, handedAt, twoShopsAt;
    private boolean wrapped, halting, userStopped;
    private final Set<String> sites = new LinkedHashSet<>();
    private boolean searching, answered, keepLooking, delivered, pageRead, saidFirst;
    /** Page reads in flight: step id → the page's address (may be empty). */
    private final Map<String, String> reading = new LinkedHashMap<>();
    /** Shops or sites that brought a result (a successful page read, or a screen read after the site was opened). */
    private final Set<String> found = new LinkedHashSet<>();
    /** Last site opened on the phone, for a screen read that names no address. */
    private String lastOpened = "";
    /** Numbers read on shop pages in this job, for the exchange-subtraction guard. */
    private final Set<Long> readPrices = new LinkedHashSet<>();
    private final Set<Long> readBankOffers = new LinkedHashSet<>();
    private final Set<Long> readBankOfferPrices = new LinkedHashSet<>();
    private final Set<Long> readExchangeUpTo = new LinkedHashSet<>();
    private final Map<Long, String> priceLabels = new LinkedHashMap<>();
    private final Map<Long, String> exchangeLabels = new LinkedHashMap<>();
    /**
     * Reserved for a future app-owned user-approval card for a real exchange check. Never set by the AI or any tool
     * argument (empty in production today).
     */
    private final Set<Long> approvedRealExchange = new LinkedHashSet<>();
    /** Verified clean https product links returned by {@code read_shop_page} in this job. */
    private final Set<String> allowedLinks = new LinkedHashSet<>();
    /** Pending non-blocking tap choices for shops that needed the browser or failed in the browser (in order, by site). */
    private final Map<String, ShopPage.Choice> pendingChoices = new LinkedHashMap<>();

    SearchWatch(String request, long startMs) {
        this.start = startMs;
        String q = request == null ? "" : request.toLowerCase(Locale.ROOT).trim();
        this.keepLooking = saysKeepLooking(q);
        this.wantsAll = longSearch(q);
        this.compare = asksToCompare(q);
        this.basket = BASKET.matcher(q).find();
        this.skipEarly = MORE_SHOPS.matcher(q).find() || EXCHANGE.matcher(q).find()
                || SCREENSHOT.matcher(q).find() || DELIVERY.matcher(q).find();
        this.watch = !keepLooking && isLookUp(q) && !longSearch(q) && (!appAction(q) || mixedLookUp(q));
        this.shop = watch && SHOP.matcher(q).find() && !travel(q);
    }

    /** Look-up plus send/open/etc: the look-up part is watched. A command that is only open/set is not. */
    private static boolean mixedLookUp(String q) {
        if (q == null || COMMAND.matcher(q).find()) return false;
        return travel(q) || FIND.matcher(q).find();
    }

    /** The page reads a run for this request gets, or 0 for no limit. */
    static int pageReads(String request) {
        SearchWatch w = new SearchWatch(request, 0);
        return w.watch && !w.basket ? PAGE_READS : 0;
    }

    /** A shopping look-up: search-snippet prices need a shop page. */
    static boolean shoppingLookUp(String request) {
        return new SearchWatch(request, 0).shop;
    }

    boolean comparing() {
        return compare;
    }

    /** The request asks for everything, or to keep looking. */
    boolean wantsAll() {
        return wantsAll || keepLooking;
    }

    static boolean isLookUp(String q) {
        return q != null && (LOOK_UP.matcher(q).find() || travel(q));
    }

    private static boolean travel(String q) {
        return TRAVEL.matcher(q).find() && !CHOSEN.matcher(q).find();
    }

    static boolean appAction(String q) {
        if (q == null) return false;
        String s = NEGATED.matcher(q).replaceAll(" ");
        if (travel(s) && !COMMAND.matcher(s).find()) s = TRAVEL_WORDS.matcher(s).replaceAll(" ");
        return APP_ACTION.matcher(s).find();
    }

    static boolean longSearch(String q) {
        return q != null && LONG_SEARCH.matcher(q).find();
    }

    static boolean asksToCompare(String q) {
        return q != null && COMPARE.matcher(q).find();
    }

    static boolean saysKeepLooking(String q) {
        return q != null && KEEP_LOOKING.matcher(q).find();
    }

    /** "where to buy", "which should I buy", "price to buy": look-up words, not a request to press Buy. */
    private static final Pattern BUY_LOOK = Pattern.compile(
            "(?iu)\\b(?:where\\s+to\\s+buy|which(?:\\s+[\\p{L}']+){0,6}\\s+buy|price(?:s)?\\s+to\\s+buy|"
                    + "how\\s+much(?:\\s+\\p{L}+){0,3}\\s+to\\s+buy|should\\s+i\\s+buy)\\b");
    private static final Pattern BUY_ACT = Pattern.compile("(?iu)\\b(?:buy|buying|purchase|purchasing)\\b");

    /**
     * The owner's current words are clearly only a look-up: not an ask to buy, order, book, pay or add to a basket.
     * Unclear or empty is not a look-up (the owner is asked, as today).
     */
    static boolean lookUpOnly(String request) {
        if (request == null) return false;
        String q = request.toLowerCase(Locale.ROOT).trim();
        if (q.isEmpty() || appAction(q) || asksToBuy(q)) return false;
        return isLookUp(q);
    }

    /** "Buy the cheapest…", "ok, buy it": a buy/purchase left after look-up phrases are taken out. */
    static boolean asksToBuy(String q) {
        return q != null && BUY_ACT.matcher(BUY_LOOK.matcher(q).replaceAll(" ")).find();
    }

    /** Refused to the AI when a look-up tries a Buy / Pay / Order tap: nothing was pressed, the owner is not asked. */
    static final String LOOK_UP_PAY = "BLOCKED by Maya: this is a look-up, so Maya does not press buying buttons "
            + "(nothing was pressed). Use what was already read, or read the page another way. Do not retry the same "
            + "tap; answer from what you have.";

    /** Null when the owner should be asked as today; LOOK_UP_PAY when this request is only a look-up. */
    static String payRefusal(String request) {
        return lookUpOnly(request) ? LOOK_UP_PAY : null;
    }

    /** The owner's latest words plus notes typed while Maya works. */
    static String withNotes(String request, String notes) {
        String r = request == null ? "" : request.trim();
        String n = notes == null ? "" : notes.trim();
        if (n.isEmpty()) return r;
        if (r.isEmpty()) return n;
        return r + "\n" + n;
    }

    /** A look-up that goes on this long after the reminder was handed over, or after it was due, is ended. */
    static final long AFTER_HANDED_MS = 45_000, AFTER_DUE_MS = 60_000;
    /** The words of the one turn that follows, with no tools. */
    static final String ANSWER_NOW = "Time is up for this search. Use no more tools. Answer the user's request now "
            + "from what you have already found: the best 3 to 5 that fit, say what you could not check, and offer to "
            + "look further.";
    /** Shown in the chat when the answer turn cannot start after the halt (helper gone, stop threw, or the start failed). */
    static final String WRAP_UP = "Time was up for this search. What was found is in the steps above. "
            + "Say if you want Maya to look further.";

    static String answerPrompt(String notes) {
        return notes == null || notes.trim().isEmpty() ? ANSWER_NOW
                : ANSWER_NOW + "\n\n(The user added this while you were working; if it asks something, answer it:) "
                + notes.trim();
    }

    /** The reminder reached the agent. */
    void handed(long now) {
        if (handedAt == 0) handedAt = now;
    }

    /**
     * Should the run be ended now and answered from what it has? worked: how long it has worked since a moment, the
     * waits for a card left out. Only once, and never where the reminder isn't watched or the job fills a basket.
     */
    boolean wrapUpDue(long now, java.util.function.LongUnaryOperator worked) {
        if (!watch || basket || !searching || answered || keepLooking || userStopped || wrapped) return false;
        if (handedAt > 0) return worked.applyAsLong(handedAt) >= AFTER_HANDED_MS;
        if (dueAt == 0) {
            if (sites() >= LIMIT_SITES) dueAt = now;
            else if (now - start >= LIMIT_MS) dueAt = start + LIMIT_MS;
            else if (twoShopsDue(now)) dueAt = twoShopsAt + TWO_SHOPS_MS;
        }
        return dueAt > 0 && worked.applyAsLong(dueAt) >= AFTER_DUE_MS;
    }

    /** The run is being ended for the answer. */
    void halt() {
        wrapped = halting = true;
    }

    boolean halting() {
        return halting && !userStopped;
    }

    /** Halted, and neither an answer turn nor the finds-so-far line has closed it (the person's Stop never wraps). */
    boolean needsWrap() {
        return wrapped && !answered && !userStopped && !keepLooking;
    }

    /** The person's Stop: nothing starts after it. */
    void userStopped() {
        userStopped = true;
        clearPendingChoices();
    }

    /** The ended run is over: true, once, when the answer turn is to start. */
    boolean takeAnswerTurn() {
        boolean go = halting && !userStopped && !answered && !keepLooking;
        halting = false;
        return go;
    }

    /** A web search or a page was opened: this request is really searching (not only acting in apps). */
    void sawSearch() {
        if (watch) searching = true;
    }

    /** A page read (not on the phone) started. */
    void pageReading(String id) {
        pageReading(id, "");
    }

    /** A page read started; url is the page's address when the tool named one. */
    void pageReading(String id, String url) {
        sawSearch();
        if (watch) reading.put(id, url == null ? "" : url);
    }

    /** A step ended. All page reads that brought something count as one site; refused and failed ones as none. */
    void pageResult(String id, boolean failed) {
        if (!reading.containsKey(id)) return;
        String url = reading.remove(id);
        if (failed) return;
        pageRead = true;
        String h = site(url);
        if (!h.isEmpty()) found.add(h);
    }

    /** A site was opened on the phone. Search engines, mail links and deep links don't count as shops or sites. */
    void sawUrl(String url) {
        if (!watch) return;
        String h = site(url);
        if (!h.isEmpty()) {
            searching = true;
            sites.add(h);
            lastOpened = h;
        }
    }

    /** A screen was read on the phone: the last opened shop, if this names no address. Opening alone is not a read. */
    void screenRead() {
        screenRead("");
    }

    /** A screen was read on a site that was opened. Opening alone is not a read. */
    void screenRead(String url) {
        if (!watch) return;
        String h = site(url);
        if (h.isEmpty()) h = lastOpened;
        if (h.isEmpty() || !sites.contains(h)) return;
        searching = true;
        found.add(h);
    }

    /** The user wrote something while the search runs (a note): "keep looking" stops the reminder. */
    void userSaid(String text) {
        if (saysKeepLooking(text)) keepLooking = true;
    }

    /** Any reply used to count as the answer; kept for callers with no words. */
    void answered() {
        answered = true;
    }

    /** The agent replied: only a real answer ends the watch, not a short remark about checking next. */
    void answered(String text) {
        if (realAnswer(text)) answered = true;
    }

    /**
     * A reply is real enough to end the search watch when it is at least about 120 characters, or has a price or
     * number and is not only saying what the agent will do next.
     */
    static boolean realAnswer(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.isEmpty()) return false;
        if (t.length() >= 120) return true;
        boolean number = false;
        for (int i = 0; i < t.length(); i++) if (Character.isDigit(t.charAt(i))) { number = true; break; }
        if (!number) return false;
        return !NEXT_STEP.matcher(t).find();
    }

    boolean due(long now) {
        return watch && searching && !answered && !keepLooking && !delivered
                && (twoShopsDue(now) || now - start >= LIMIT_MS || sites() >= LIMIT_SITES);
    }

    /** Two shops that have been read: finish sooner, without asking whether to keep looking. */
    boolean twoShops() {
        return found.size() >= 2;
    }

    private boolean twoShopsDue(long now) {
        if (found.size() < 2 || skipEarly) return false;
        if (twoShopsAt == 0) twoShopsAt = now;
        return now - twoShopsAt >= TWO_SHOPS_MS;
    }

    /** The reminder's exact words when it is due, else null; stays due until {@link #reminderDelivered()}. */
    String reminder(long now) {
        if (!due(now)) return null;
        return found.size() >= 2 && !skipEarly ? TWO_SHOPS_REMINDER : REMINDER;
    }

    void reminderDelivered() {
        delivered = true;
    }

    int sites() {
        return sites.size() + (pageRead ? 1 : 0);
    }

    /** A shopping look-up (used for the plain wording of grouped web checks, and the unconfirmed-price line). */
    boolean shopping() {
        return shop;
    }

    /** A price as written in shops and answers (₹, Rs, a thousands comma). */
    static boolean hasPrice(String s) {
        return s != null && PRICE.matcher(s).find();
    }

    /** A price with a currency sign or word (₹, Rs, INR, $, €, £). */
    static boolean hasCurrencyPrice(String s) {
        return s != null && CURRENCY.matcher(s).find();
    }

    /** Records a {@code read_shop_page} result: its site, numbers, verified product links, or pending tap choice. */
    synchronized void recordShopPage(ShopPage.Result r) {
        if (r == null) return;
        sawSearch();
        if (!r.ok) {
            if (shop) {
                ShopPage.Choice c = ShopPage.Choice.of(r);
                if (c != null) {
                    String key = !c.site.isEmpty() ? c.site : c.url;
                    pendingChoices.put(key, c);
                }
            }
            return;
        }
        pageRead = true;
        String h = !r.site.isEmpty() ? r.site : site(r.url);
        if (!h.isEmpty()) {
            found.add(h);
            pendingChoices.remove(h);
        }
        readPrices.addAll(r.prices);
        readBankOffers.addAll(r.bankOffers);
        readBankOfferPrices.addAll(r.bankOfferPrices);
        readExchangeUpTo.addAll(r.exchangeUpTo);
        for (Map.Entry<Long, String> e : r.priceLabels.entrySet()) {
            if (!priceLabels.containsKey(e.getKey())) priceLabels.put(e.getKey(), e.getValue());
        }
        for (Map.Entry<Long, String> e : r.exchangeLabels.entrySet()) {
            if (!exchangeLabels.containsKey(e.getKey())) exchangeLabels.put(e.getKey(), e.getValue());
        }
        ShopPage.pruneSubtractedPrices(readPrices, readBankOffers, readExchangeUpTo, approvedRealExchange, priceLabels);
        allowedLinks.addAll(r.productLinks);
    }

    /** Carries read prices, offers, exchange caps, and verified product links into a follow-up turn of the same job. */
    synchronized void carryShopState(SearchWatch prev) {
        if (prev == null) return;
        synchronized (prev) {
            readPrices.addAll(prev.readPrices);
            readBankOffers.addAll(prev.readBankOffers);
            readBankOfferPrices.addAll(prev.readBankOfferPrices);
            readExchangeUpTo.addAll(prev.readExchangeUpTo);
            for (Map.Entry<Long, String> e : prev.priceLabels.entrySet()) {
                if (!priceLabels.containsKey(e.getKey())) priceLabels.put(e.getKey(), e.getValue());
            }
            for (Map.Entry<Long, String> e : prev.exchangeLabels.entrySet()) {
                if (!exchangeLabels.containsKey(e.getKey())) exchangeLabels.put(e.getKey(), e.getValue());
            }
            approvedRealExchange.addAll(prev.approvedRealExchange);
            ShopPage.pruneSubtractedPrices(readPrices, readBankOffers, readExchangeUpTo, approvedRealExchange, priceLabels);
            allowedLinks.addAll(prev.allowedLinks);
            found.addAll(prev.found);
        }
    }

    /** Takes the first pending non-blocking shop choice in order (when results have been shown); null when none. */
    synchronized ShopPage.Choice takePendingChoice() {
        if (pendingChoices.isEmpty()) return null;
        java.util.Iterator<Map.Entry<String, ShopPage.Choice>> it = pendingChoices.entrySet().iterator();
        ShopPage.Choice c = it.next().getValue();
        it.remove();
        return c;
    }

    /** Takes all pending non-blocking shop choices in order and clears the queue. */
    synchronized List<ShopPage.Choice> takePendingChoices() {
        if (pendingChoices.isEmpty()) return java.util.Collections.emptyList();
        List<ShopPage.Choice> out = new ArrayList<>(pendingChoices.values());
        pendingChoices.clear();
        return out;
    }

    /** Drops any pending shop choices (e.g. after Stop). */
    synchronized void clearPendingChoices() {
        pendingChoices.clear();
    }

    /** Records prices, bank offers, and exchange "up to" amounts from any other shop page/screen read in this job. */
    synchronized void recordShopText(String text) {
        if (!shop || text == null || text.trim().isEmpty()) return;
        ShopPage.collectFromText(text, readPrices, readBankOffers, readBankOfferPrices, readExchangeUpTo,
                priceLabels, exchangeLabels);
        ShopPage.pruneSubtractedPrices(readPrices, readBankOffers, readExchangeUpTo, approvedRealExchange, priceLabels);
    }

    /**
     * App-owned hook for a future user-approved real exchange value check. Never exposed to the AI or tool arguments.
     */
    synchronized void recordApprovedRealExchange(long amount) {
        if (amount > 0) approvedRealExchange.add(amount);
    }

    /**
     * Cleans a shopping answer: strips forbidden exchange subtractions and unverified links; leaves other questions
     * alone. Never turns a non-empty shopping reply into an empty string.
     */
    synchronized String cleanShopAnswer(String answer) {
        if (!shop || answer == null || answer.trim().isEmpty()) return answer;
        String scrubbed = ShopPage.scrubExchange(answer, readPrices, readBankOffers, readBankOfferPrices,
                readExchangeUpTo, approvedRealExchange);
        String verified = ShopPage.verifyLinks(scrubbed, allowedLinks);
        if (!ShopPage.hasRealText(verified)) {
            return ShopPage.fallbackAfterScrub(answer, readPrices, readBankOffers, readExchangeUpTo,
                    approvedRealExchange, priceLabels, exchangeLabels);
        }
        return verified;
    }

    /** Spoken form of a shopping answer: L1 only plus "The list is on the screen." when an L1 list is present. */
    synchronized String spokenShopAnswer(String cleanedAnswer) {
        if (!shop || cleanedAnswer == null || cleanedAnswer.isEmpty()) return cleanedAnswer;
        return ShopPage.spokenShopAnswer(cleanedAnswer);
    }

    /** Scrubs forbidden exchange-subtracted amounts from a shopping look-up answer; leaves other questions untouched. */
    synchronized String scrubExchange(String answer) {
        if (!shop || answer == null || answer.isEmpty()) return answer;
        return ShopPage.scrubExchange(answer, readPrices, readBankOffers, readBankOfferPrices,
                readExchangeUpTo, approvedRealExchange);
    }

    /** Live-text variant: holds back only an open trailing sentence containing a forbidden exchange-subtracted amount. */
    synchronized String scrubExchangeLive(String textSoFar) {
        if (!shop || textSoFar == null || textSoFar.isEmpty()) return textSoFar;
        return ShopPage.scrubExchangeLive(textSoFar, readPrices, readBankOffers, readBankOfferPrices,
                readExchangeUpTo, approvedRealExchange);
    }

    /**
     * The first shop page in this job that has a price: say that result now, then a second shop. Once.
     */
    synchronized String firstShopLine(String page) {
        if (!shop || saidFirst || found.isEmpty() || !hasPrice(page)) return null;
        saidFirst = true;
        return FIRST_LINE;
    }

    /**
     * The answer, with one line under it when this is a shopping look-up, the answer has a currency price, and no
     * shop page was read. The answer itself is unchanged.
     */
    String markUnconfirmed(String answer) {
        if (answer == null || !shop || !found.isEmpty() || !hasCurrencyPrice(answer)) return answer;
        if (answer.contains(UNCONFIRMED)) return answer;
        return answer + "\n" + UNCONFIRMED;
    }

    /** A URL's site name (host without www/m or its port), or "" for links that aren't a public web site. */
    static String site(String url) {
        if (url == null) return "";
        String u = url.trim().toLowerCase(Locale.ROOT);
        int scheme = u.indexOf("://");
        if (scheme >= 0) {
            String s = u.substring(0, scheme);
            if (!"http".equals(s) && !"https".equals(s)) return "";
            u = u.substring(scheme + 3);
        } else if (u.startsWith("mailto:") || u.startsWith("tel:") || u.startsWith("geo:") || u.startsWith("market:")
                || u.startsWith("sms:") || u.startsWith("whatsapp:")) {
            return "";
        }
        int at = u.indexOf('@');
        if (at >= 0) u = u.substring(at + 1);
        int end = u.length();
        for (char c : new char[]{'/', '?', '#'}) {
            int i = u.indexOf(c);
            if (i >= 0 && i < end) end = i;
        }
        String h = u.substring(0, end);
        int colon = h.indexOf(':');
        if (colon >= 0) h = h.substring(0, colon);
        while (h.startsWith(".")) h = h.substring(1);
        if (h.startsWith("www.")) h = h.substring(4);
        else if (h.startsWith("m.")) h = h.substring(2);
        if (h.isEmpty() || !h.contains(".") || h.contains(" ") || h.contains("..")) return "";
        if (h.matches("[0-9.]+")) return ""; // a bare IP address is not a shop or site name
        if (SEARCH_HOST.matcher(h).matches()) return "";
        return h;
    }
}
