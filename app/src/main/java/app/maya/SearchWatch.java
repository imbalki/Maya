package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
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
    /** Fault 5: a question answered from the web gets at most 6 look-ups, then answer with what is known. */
    static final int MAX_WEB_LOOKUPS = 6;
    /** A shop gets at most 15 steps; the same failure twice or a sign-in/location wall stops trying that shop. */
    static final int MAX_SHOP_STEPS = 15;
    static final int MAX_SAME_SHOP_FAILS = 2;
    static final String WEB_LOOKUPS_DONE = "At most 6 look-ups for a web question. Answer now with what you know and "
            + "say what is not certain; do not search or open another page.";
    static final String REPEAT_SEARCH = "You already searched for almost the same thing. Don't repeat a search that "
            + "only changes a word or two; use what you already have or change the question.";
    static final String WALL_MESSAGE = "sign-in or location wall";
    /** The one reminder Maya gives in a request (exact wording). */
    static final String REMINDER = "You have been searching for a while. Stop here for now: give what you have found "
            + "in a short answer, say what you could not check, and ask whether to keep looking.";
    /** After two shops have been read, about this long of further work. */
    static final long TWO_SHOPS_MS = 30_000;
    /** The reminder when two shops have been read (exact wording). */
    static final String TWO_SHOPS_REMINDER = "You have two shops. Answer now with what you have; do not ask whether "
            + "to keep looking.";
    /** Returned when a shop look-up already read 2+ shops and tries to browse a shop already read in this run. */
    static final String ALREADY_READ_SHOP = "already read; call show_prices now with what you have";
    /** Returned when a shop look-up already read 2+ shops and tries to read a search-engine page. */
    static final String TWO_SHOPS_SEARCH_ENGINE = "you have two shops; call show_prices now";
    /** Early warning in a tool answer before search time runs out. */
    static final String TIME_NEARLY_UP = "Time is nearly up; call show_prices now with what you have.";
    static final long NEAR_LIMIT_AFTER_HANDED_MS = 20_000, NEAR_LIMIT_AFTER_DUE_MS = 35_000;
    /** Working silence (excluding waiting cards, pause, takeover) before the app decides the AI stopped answering. */
    static final long AI_SILENCE_MS = 90_000;
    static final long READY_PRICES_SILENCE_MS = 15_000;
    /** First shop page that has a price: say it at once, then a second shop. */
    static final String FIRST_LINE = "Read the page and take the current price of the exact asked version — not a "
            + "struck-out (was) price, add-on, or similar product; if the page shows another version, say so. "
            + "Say this shop's result in one line before your next step. Then a second shop, "
            + "or say which could not be read and why. Exchange: say only 'exchange available, up to X'; "
            + "never subtract an 'up to' amount. After a price look-up call show_prices once and write only "
            + "one or two short sentences, without repeating the list. Lead with the best bank offer, exchange up to, "
            + "delivery and any notable returns or warranty that the product pages showed.";
    /** Search snippets are not a shop page. */
    static final String SEARCH_TEXT = "Search text is only to find the shop page. Use phone_read_shop_page on the "
            + "shop's own page (sorted search pages first) before giving a price. Any price only seen in search "
            + "results must be called 'seen in search results, not checked', never 'cheapest'.";
    /** Given once at the first shop search or page read when a phone, tablet or laptop model lacks storage. */
    static final String STORAGE_ASK_HINT = "The user named a phone, tablet or laptop model without its storage size, "
            + "and storage changes the price. If the shop's real storage sizes are not known, take ONE quick look first "
            + "(search result or product page), then call ask with 2 to 4 real in-stock storage buttons plus Any - "
            + "never a made-up option. If the user skips or says any, carry on and say which size each price is for. "
            + "Do not ask about storage a second time.";
    /** Up to three short shopping question cards in one shopping job (before or after the one quick look). */
    static final int MAX_SHOP_ASKS = 3;
    /** The user said any/all or skipped the question: prices may show each variant. */
    private static final Pattern ANY_CHOICE = Pattern.compile("(?iu)(?:\\bany\\s+(?:size|sizes|storage|ram|ton|star|variant|variants|colou?rs?|model|models|capacity|fit)\\b"
            + "|\\ball\\s+(?:variants?|sizes?|storage|colou?rs?|models?|options?)\\b"
            + "|\\bshow\\s+all\\b|\\bboth\\b"
            + "|\\bdoesn'?t\\s+matter\\b|\\bno\\s+preference\\b|\\bwhatever\\b|\\banything\\b|\\bskip(?:\\s+this)?\\b)");
    private static final Pattern BARE_ANY_ANSWER = Pattern.compile("(?iu)^\\s*(?:any|all|show\\s+all|both)\\s*[.!]?\\s*$");
    /** One line under a shop or travel answer whose price was only seen in search results, not checked on a live page. */
    static final String UNCONFIRMED = "Seen in search results, not checked on the live page.";
    private static final Pattern CHEAPEST = Pattern.compile("(?iu)\\bcheapest\\b");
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
    private static final Pattern SEARCH_HOST = Pattern.compile("(?i)^(?:"
            + "(?:www\\.|m\\.|search\\.|shopping\\.)?google\\.[a-z.]+"
            + "|(?:www\\.|m\\.)?bing\\.com"
            + "|(?:[a-z0-9-]+\\.)?duckduckgo\\.com"
            + "|(?:(?:[a-z0-9-]+\\.)*search\\.|www\\.|m\\.)?yahoo\\.com"
            + "|(?:www\\.|m\\.)?yandex\\.[a-z.]+"
            + "|(?:www\\.|m\\.|search\\.)?brave\\.com"
            + "|(?:www\\.|m\\.)?ecosia\\.org"
            + "|(?:www\\.|m\\.)?startpage\\.com"
            + "|(?:www\\.|m\\.)?baidu\\.com"
            + "|(?:www\\.|m\\.)?qwant\\.com)$");
    /** Storage already named by the user (capacity, RAM/storage pair, or explicit any/base/all). */
    private static final Pattern STORAGE_SPEC = Pattern.compile("(?iu)"
            + "(?:\\b(?:32|64|128|256|512)\\s*gb\\b"
            + "|\\b[1-9](?:\\.\\d+)?\\s*tb\\b"
            + "|\\b(?:4|6|8|12|16|18|24|32|36|48|64)\\s*(?:gb)?\\s*[/+]\\s*(?:64|128|256|512|1024)\\s*(?:gb)?\\b"
            + "|\\b(?:64|128|256|512)\\s*(?:gb)?\\s*(?:storage|rom|ssd|variant|model|version)\\b"
            + "|\\b(?:any|base|entry|smallest|lowest|cheapest|all)\\s+(?:storage|size|sizes|capacity|variant|variants)\\b"
            + "|\\bany\\s+size\\b)");
    /** Bare usual storage token (64/128/256/512) standing alone, never part of a model token (e.g. V2 512x) or price. */
    private static final Pattern BARE_STORAGE_SIZE = Pattern.compile("(?iu)"
            + "(?<![\\p{L}\\d_\\-₹$€£./])(?:64|128|256|512)"
            + "(?!(?:\\.\\d|[\\p{L}\\d_\\-./]|\\s*(?:x|k|mb|kb|mah|hz|mp|px|w|mm|cm|inch|inches|nits?|fps|usd|eur|gbp|inr|rs|dollars?|rupees?|euros?|pounds?)\\b))");
    /** Accessories and non-storage products around a device name (e.g. "iPhone 16 case", "MacBook charger"). */
    private static final Pattern STORAGE_ACCESSORY = Pattern.compile("(?iu)\\b(?:"
            + "cases?|covers?|chargers?|cables?|adapters?|screen\\s*(?:guards?|protectors?)|tempered\\s*glass|"
            + "skins?|pouch(?:es)?|sleeves?|bags?|backpacks?|stands?|mounts?|docks?|hubs?|stylus(?:es)?|pencils?|"
            + "pens?|keyboards?|m(?:ouse|ice)|batter(?:y|ies)|replacements?|repairs?|lens(?:es)?|tripods?|straps?|"
            + "bands?|earbuds?|headphones?|buds|airpods?|watch(?:es)?|smartwatch(?:es)?|speakers?|power\\s*banks?|"
            + "gimbals?)\\b");
    /** Known phone, tablet and laptop model families whose price varies by storage. */
    private static final Pattern STORAGE_DEVICE_FAMILY = Pattern.compile("(?iu)\\b(?:"
            + "iphone(?:\\s+(?:\\d+[a-z]?|se|air|mini|pro|plus|max|e))?"
            + "|galaxy\\s+(?:s\\d+|a\\d+|m\\d+|f\\d+|z\\s*(?:fold|flip)|note\\s*\\d+|tab\\s*[a-z0-9]+|book\\s*[a-z0-9]+)"
            + "|s2[0-9](?:\\s*(?:ultra|plus|fe|edge))?"
            + "|pixel\\s*(?:\\d+[a-z]?|fold|tablet)"
            + "|oneplus\\s*(?:\\d+[a-z]?|nord\\b|open|pad\\b)"
            + "|nord\\s*(?:ce\\s*\\d*|\\d+)"
            + "|redmi\\s*(?:note\\s*\\d+|pad\\b|\\d+[a-z]?|[a-z]\\d+)"
            + "|poco\\s*[a-z]\\d+"
            + "|xiaomi\\s*(?:pad\\b|\\d+[a-z]?|[a-z]\\d+)"
            + "|realme\\s*(?:narzo\\s*\\d*|gt\\s*\\d*|p\\d+|c\\d+|\\d+)"
            + "|narzo\\s*\\d+"
            + "|nothing\\s+phone(?:\\s*\\(?\\d+[a-z]?\\)?)?"
            + "|cmf\\s+phone(?:\\s*\\d+)?"
            + "|iqoo\\s*(?:neo\\s*\\d*|z\\d+|\\d+)"
            + "|moto\\s*(?:g\\d+|e\\d+|edge\\s*\\d*|razr\\s*\\d*)"
            + "|motorola\\s*(?:edge\\s*\\d*|razr\\s*\\d*|g\\d+)"
            + "|vivo\\s*(?:v\\d+|x\\d+|t\\d+|y\\d+)"
            + "|oppo\\s*(?:reno\\s*\\d+|find\\s*[a-z]?\\d+|f\\d+|a\\d+|k\\d+)"
            + "|reno\\s*\\d+"
            + "|honor\\s*(?:magic\\s*\\d*|\\d+)"
            + "|xperia\\s*\\d+"
            + "|zenfone\\s*\\d+"
            + "|rog\\s+phone\\s*\\d*"
            + "|ipad(?:\\s+(?:pro|air|mini|\\d+))?"
            + "|lenovo\\s+tab\\s*[a-z0-9]+"
            + "|surface\\s+(?:pro|go|laptop)(?:\\s*\\d+)?"
            + "|macbook(?:\\s+(?:air|pro))?"
            + "|thinkpad(?:\\s+[a-z0-9]+)?"
            + "|ideapad(?:\\s+[a-z0-9]+)?"
            + "|thinkbook(?:\\s+[a-z0-9]+)?"
            + "|yoga\\s*(?:slim|pro|book|\\d+)"
            + "|legion\\s*(?:pro|slim|\\d+)"
            + "|dell\\s+(?:xps|inspiron|latitude|vostro|g\\d+)"
            + "|xps\\s*\\d+"
            + "|inspiron(?:\\s*\\d+)?"
            + "|latitude\\s*\\d+"
            + "|alienware(?:\\s*[a-z]\\d+)?"
            + "|hp\\s+(?:spectre|envy|pavilion|omen|victus|elitebook|probook|aero)"
            + "|spectre\\s*x?360"
            + "|zenbook(?:\\s*[a-z0-9]+)?"
            + "|vivobook(?:\\s*[a-z0-9]+)?"
            + "|rog\\s+(?:strix|zephyrus|flow)"
            + "|tuf\\s+(?:gaming|dash|a\\d+|f\\d+)"
            + "|acer\\s+(?:swift|aspire|predator|nitro)"
            + "|lg\\s+gram(?:\\s*\\d+)?"
            + "|framework\\s+laptop(?:\\s*\\d+)?"
            + ")\\b");
    private static final Pattern GENERIC_DEVICE_NOUN = Pattern.compile(
            "(?iu)\\b(?:phones?|smartphones?|tablets?|laptops?|notebooks?|ultrabooks?)\\b");
    private static final Pattern BUDGET_OR_NET = Pattern.compile("(?iu)"
            + "(?:(?:under|below|above|over|around|within|between|upto|up\\s+to)\\s+(?:₹|rs\\.?|inr|[$€£])?\\s*\\d[\\d,]*(?:\\s*k)?"
            + "|(?:₹|rs\\.?|inr|[$€£])\\s*\\d[\\d,]*(?:\\s*k)?"
            + "|\\b(?:5g|4g|3g|lte|wi-?fi)\\b)");
    private static final Pattern MODEL_TOKEN = Pattern.compile("(?iu)\\b(?:[a-z]+\\d+[a-z0-9]*|\\d+[a-z]+|[a-z]{2,}\\s+\\d{1,2})\\b");
    /** A short reply that only says what the agent will do next is not an answer. */
    private static final Pattern NEXT_STEP = Pattern.compile("(?iu)"
            + "(?:^\\s*(?:let me|let's|i'?ll|i will|i'?m going to|i am going to|i'?m checking|i am checking"
            + "|checking|looking|searching|trying)\\b)"
            + "|\\b(?:let me|let's|i'?ll|i will|i'?m going to|i am going to)\\b[^.!?\\n]{0,60}"
            + "\\b(?:check|checking|look|looking|search|searching|try|trying|open|opening|visit|visiting"
            + "|compare|comparing|find|finding|see|seeing)\\b");

    private final long start;
    private final boolean watch, wantsAll, compare, basket, skipEarly, shop, travel, shopLookUpKind, askStorage;
    private final String backgroundRequest;
    private long dueAt, handedAt, twoShopsAt;
    private boolean wrapped, halting, userStopped, nearLimitDelivered, aiSilent;
    private JSONArray proposedItems;
    private final Set<String> sites = new LinkedHashSet<>();
    private boolean searching, answered, keepLooking, delivered, pageRead, saidFirst, preSearchAsked, storagePrompted;
    /** User words from this job and chat answers, and whether an answer/any/skip happened (variant rule). */
    private final List<String> saidWords = new ArrayList<>();
    private boolean questionAnswered, skippedQuestion, saidAny, openNudged, labelNudged;
    private int askCount;
    /** Page reads in flight: step id → the page's address (may be empty). */
    private final Map<String, String> reading = new LinkedHashMap<>();
    /** Shops or sites that brought a result (a successful page read, or a screen read after the site was opened). */
    private final Set<String> found = new LinkedHashSet<>();
    /** Last site opened on the phone, for a screen read that names no address. */
    private String lastOpened = "";
    private boolean phoneOpenAttempted;
    private String phoneOpenedUrl = "", phoneReadUrl = "", phoneReadText = "";

    synchronized void phoneOpen(String url, boolean opened) {
        phoneOpenAttempted = true;
        phoneReadUrl = phoneReadText = "";
        phoneOpenedUrl = opened && !site(url).isEmpty() ? url : "";
    }

    synchronized void phonePageRead(String actualUrl, String pageText) {
        if (phoneOpenedUrl.isEmpty() || actualUrl == null || pageText == null) return;
        if (!site(phoneOpenedUrl).equals(site(actualUrl))) return;
        phoneReadUrl = actualUrl;
        int remaining = 100_000 - phoneReadText.length();
        if (remaining > 1) phoneReadText += "\n" + pageText.substring(0, Math.min(pageText.length(), remaining - 1));
    }

    /** True only once {@code read_shop_page} or {@code show_prices} has been used in this job. */
    private boolean usedShopTools;
    /** Shop pages read by {@code read_shop_page} in this job (kept per page, never mixed across shops). */
    private final List<ShopPage.Result> shopPages = new ArrayList<>();
    /** Full plain text per read shop address for this job (memory only), keyed by canonical https URL. */
    private final Map<String, ShopPage.Result> readPages = new LinkedHashMap<>();
    /** App-checked product pages from {@code show_prices} (never counted as AI page reads). */
    private final Map<String, ShopPage.Result> checkedPages = new LinkedHashMap<>();
    /** Shops whose direct HTTP fetch returned an empty or robot check page in this job (do not keep retrying). */
    private final Set<String> blockedDirectShops = new LinkedHashSet<>();
    /** Every shop site tried with {@code read_shop_page} in this job (read, failed, or blocked). */
    private final Set<String> triedShops = new LinkedHashSet<>();
    /** Canonical https shop URLs seen in this job's web search results (for search-only {@code show_prices} items). */
    private final Set<String> searchUrls = new LinkedHashSet<>();
    /** Shop-specific exchange amounts remembered per canonical product URL from web search blocks. */
    private final Map<String, Long> searchExchanges = new LinkedHashMap<>();
    /** Verified clean https links read in this job (for link verification on the AI's short text). */
    private final Set<String> allowedLinks = new LinkedHashSet<>();
    /** Failed shop reads in this job (by site), turned into persistent chat button rows under the results. */
    private final Map<String, ShopPage.ChoiceRow> failedShops = new LinkedHashMap<>();
    /**
     * Reserved for a future app-owned user-approval card for a real exchange check. Never set by the AI or any tool
     * argument (empty in production today).
     */
    private final Set<Long> approvedRealExchange = new LinkedHashSet<>();
    /** Cached per-page exchange guard (rebuilt only when a page or approved exchange is recorded). */
    private ShopPage.ExchangeGuard cachedGuard = ShopPage.ExchangeGuard.INACTIVE;
    /** App-built sorted L1/L2/L3 price list from {@code show_prices}, attached once under the reply. */
    private ShopPage.PriceList priceList;
    private final ShopPageMemory productPages;
    private final java.util.function.LongSupplier elapsed;
    private final boolean moreToDo;
    private long priceListReadyAt;
    private boolean postedReadyPrices, shopScreenAfterHandBack;
    private boolean priceListAttached;
    private boolean speakListOnLastReply;
    private String lastShortAnswer = "";
    // Fault 5 limits: web look-ups, repeated searches, and per-shop steps/failures.
    private int webLookUps;
    private final List<String> factsFound = new ArrayList<>();
    private final List<String> searchQueries = new ArrayList<>();
    private final Map<String, Integer> shopSteps = new LinkedHashMap<>();
    private final Map<String, Integer> shopFails = new LinkedHashMap<>();
    private final Map<String, String> parkedShops = new LinkedHashMap<>();

    SearchWatch(String request, long startMs) {
        this(request, startMs, false);
    }

    SearchWatch(String request, long startMs, boolean shopLookUp) {
        this(request, startMs, shopLookUp, null, () -> startMs);
    }

    SearchWatch(String request, long startMs, boolean shopLookUp, SearchWatch previous,
                java.util.function.LongSupplier elapsed) {
        this.start = startMs;
        this.elapsed = elapsed;
        this.productPages = previous == null ? new ShopPageMemory() : previous.productPages;
        productPages.ownerSaid(request, false);
        String q = request == null ? "" : request.toLowerCase(Locale.ROOT).trim();
        this.moreToDo = appAction(q);
        this.keepLooking = saysKeepLooking(q);
        this.wantsAll = longSearch(q);
        this.compare = asksToCompare(q);
        this.basket = BASKET.matcher(q).find();
        this.skipEarly = MORE_SHOPS.matcher(q).find() || EXCHANGE.matcher(q).find()
                || SCREENSHOT.matcher(q).find() || DELIVERY.matcher(q).find();
        this.shopLookUpKind = shopLookUp;
        this.watch = shopLookUp || (!keepLooking && isLookUp(q) && !longSearch(q) && (!appAction(q) || mixedLookUp(q)));
        this.travel = travel(q);
        this.backgroundRequest = q;
        this.shop = shopLookUp || (watch && SHOP.matcher(q).find() && !this.travel);
        this.askStorage = !shopLookUp && !this.wantsAll && !this.keepLooking && needsStorageAsk(q);
        if (!q.isEmpty()) saidWords.add(q);
        if (saysAnyChoice(q, false)) saidAny = true;
    }

    /** True when the text already names a storage size (including bare 64/128/256/512 tokens, or any/base/all storage). */
    static boolean hasStorageSpecified(String text) {
        return text != null && (STORAGE_SPEC.matcher(text).find() || BARE_STORAGE_SIZE.matcher(text).find());
    }

    /**
     * True when the user's words are a price look-up or shopping request naming a phone, tablet or laptop model
     * without storage (never for ordinary web questions, travel, accessories, broad category asks, or when storage
     * was already given).
     */
    static boolean needsStorageAsk(String request) {
        if (request == null) return false;
        String q = request.toLowerCase(Locale.ROOT).trim();
        if (q.isEmpty() || travel(q) || saysKeepLooking(q)) return false;
        if (!SHOP.matcher(q).find()) return false;
        if (hasStorageSpecified(q)) return false;
        if (STORAGE_ACCESSORY.matcher(q).find()) return false;
        if (STORAGE_DEVICE_FAMILY.matcher(q).find()) return true;
        if (GENERIC_DEVICE_NOUN.matcher(q).find()) {
            String stripped = BUDGET_OR_NET.matcher(q).replaceAll(" ");
            return MODEL_TOKEN.matcher(stripped).find();
        }
        return false;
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
    synchronized boolean wantsAll() {
        return wantsAll || keepLooking;
    }

    /** True when this job was started from a shop-choice button rather than a free-text message. */
    boolean shopLookUpKind() {
        return shopLookUpKind;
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
        return lookUpOnly(request, false);
    }

    static boolean lookUpOnly(String request, boolean shopLookUp) {
        if (request == null) return false;
        String q = request.toLowerCase(Locale.ROOT).trim();
        if (q.isEmpty() || appAction(q) || asksToBuy(q)) return false;
        return shopLookUp || isLookUp(q);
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
        return payRefusal(request, false);
    }

    /** Null when the owner should be asked as today; LOOK_UP_PAY when this request is only a look-up. */
    static String payRefusal(String request, boolean shopLookUp) {
        return lookUpOnly(request, shopLookUp) ? LOOK_UP_PAY : null;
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

    /** Only one retry when the previous helper was still exiting (BUSY); never loop forever. */
    static boolean canRetryAnswerTurn(int retriesUsed) {
        return retriesUsed < 1;
    }

    /** Re-arms the one answer turn after the previous helper was still exiting (BUSY). */
    synchronized void retryAnswerTurn() {
        if (!answered && !userStopped && !keepLooking) halting = true;
    }

    /** Keep useful lines from web results so the final fallback can show what was found in plain words. */
    synchronized void noteFactText(String tool, String text) {
        if (!watch || shop || text == null || text.trim().isEmpty()) return;
        String t = tool == null ? "" : tool.toLowerCase(Locale.ROOT);
        if (!(t.contains("search") || t.contains("fetch") || t.contains("browse") || t.contains("open_url"))) return;
        String plain = text.replaceAll("(?s)```.*?```", " ").replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")
                .replaceAll("(?m)^#{1,6}\\s*", "").replaceAll("[*_`>]", "");
        for (String raw : plain.split("\\R")) {
            String line = raw.replaceAll("\\s+", " ").trim();
            if (line.length() < 20 || line.length() > 180) continue;
            if (line.startsWith("http") || line.matches("(?i)^(?:searching|reading|opened|searched).*")) continue;
            if (factsFound.contains(line)) continue;
            factsFound.add(line);
            if (factsFound.size() >= 6) break;
        }
        while (factsFound.size() > 6) factsFound.remove(factsFound.size() - 1);
    }

    /** Never the bare "time is up" line: show the best facts found, plainly, and say what may be unsure. */
    synchronized String plainFallback() {
        if (factsFound.isEmpty()) {
            return "I couldn't finish checking this before time ran out, and I don't have a clear fact to give you yet. "
                    + "Say go on and I'll check once more, or tell me which part matters most.";
        }
        StringBuilder b = new StringBuilder("Here is what I found before time ran out (a few details may be unsure):");
        for (int i = 0; i < factsFound.size() && i < 5; i++) b.append("\n- ").append(factsFound.get(i));
        return b.toString();
    }

    /** The reminder reached the agent. */
    synchronized void handed(long now) {
        if (handedAt == 0) handedAt = now;
    }

    /**
     * Should the run be ended now and answered from what it has? worked: how long it has worked since a moment, the
     * waits for a card left out. Only once, and never where the reminder isn't watched or the job fills a basket.
     */
    synchronized boolean wrapUpDue(long now, java.util.function.LongUnaryOperator worked) {
        if (!watch || basket || !searching || answered || keepLooking || userStopped || wrapped) return false;
        if (!shop && webLookUps > MAX_WEB_LOOKUPS) return true;
        if (handedAt > 0) return worked.applyAsLong(handedAt) >= AFTER_HANDED_MS;
        if (dueAt == 0) {
            if (sites() >= LIMIT_SITES) dueAt = now;
            else if (now - start >= LIMIT_MS) dueAt = start + LIMIT_MS;
            else if (twoShopsDue(now)) dueAt = twoShopsAt + TWO_SHOPS_MS;
        }
        return dueAt > 0 && worked.applyAsLong(dueAt) >= AFTER_DUE_MS;
    }

    /** The run is being ended for the answer. */
    synchronized void halt() {
        wrapped = halting = true;
    }

    synchronized boolean halting() {
        return halting && !userStopped;
    }

    /** Halted, and neither an answer turn nor the finds-so-far line has closed it (the person's Stop never wraps). */
    synchronized boolean needsWrap() {
        return wrapped && !answered && !userStopped && !keepLooking;
    }

    /** The person's Stop: nothing starts after it. */
    synchronized void userStopped() {
        userStopped = true;
        clearFailedShops();
    }

    synchronized boolean isUserStopped() {
        return userStopped;
    }

    private static final Pattern USER_SHOP_ACTION = Pattern.compile(
            "(?iu)\\b(?:open|tap|click|scroll|type|order|ordering|pay|paying|checkout|add\\s+to\\s+(?:cart|bag|basket)|"
                    + "sign\\s*in|log\\s*in|subscribe|follow|comment|review|message|call|send)\\b");
    private static final Pattern NAMED_PAGE_HINT = Pattern.compile(
            "(?iu)(?:https?://|\\b(?:another|other|next|second|third|specific)\\s+page\\b|\\bpage\\s*[2-9]\\b|"
                    + "\\b[a-z0-9-]+\\.(?:com|in|co\\.in|org|net)/\\S+)");

    private boolean canStopWandering() {
        if (!shop || !watch || basket || keepLooking || wantsAll || userStopped) return false;
        if (found.size() < 2) return false;
        String req = userWords();
        String stripped = NEGATED.matcher(req).replaceAll(" ");
        if (!shopLookUpKind && (USER_SHOP_ACTION.matcher(stripped).find() || asksToBuy(stripped))) return false;
        return !NAMED_PAGE_HINT.matcher(req).find();
    }

    /**
     * In a shop look-up, once two shops have been read, opening or interacting in the browser with a shop that was
     * already read successfully in this run returns {@link #ALREADY_READ_SHOP} without opening anything.
     * Never blocks when the user asked to open/act in that shop, named another page, or said keep looking, or when
     * the shop could not be read.
     */
    synchronized String alreadyReadShopReply(String urlOrSite) {
        if (!canStopWandering()) return null;
        String h = site(urlOrSite);
        if (h.isEmpty() || !found.contains(h)) return null;
        return ALREADY_READ_SHOP;
    }

    /**
     * In a shop look-up, once two shops have been read well, a page read of a search engine is answered
     * {@link #TWO_SHOPS_SEARCH_ENGINE} without fetching (same exceptions as {@link #alreadyReadShopReply}).
     */
    synchronized String searchEngineReadReply(String url) {
        if (!isSearchEngineUrl(url)) return null;
        if (!canStopWandering()) return null;
        return TWO_SHOPS_SEARCH_ENGINE;
    }

    /** True when the early "time is nearly up, call show_prices now" warning is ready to hand to the AI. */
    synchronized boolean nearLimitDue(long now, java.util.function.LongUnaryOperator worked) {
        if (!watch || !shop || basket || !searching || answered || keepLooking || userStopped || wrapped
                || nearLimitDelivered || priceList != null) return false;
        if (handedAt > 0) return worked.applyAsLong(handedAt) >= NEAR_LIMIT_AFTER_HANDED_MS;
        long d = dueAt;
        if (d == 0) {
            if (sites() >= LIMIT_SITES) d = now;
            else if (now - start >= LIMIT_MS) d = start + LIMIT_MS;
            else if (twoShopsDue(now)) d = twoShopsAt + TWO_SHOPS_MS;
        }
        return d > 0 && worked.applyAsLong(d) >= NEAR_LIMIT_AFTER_DUE_MS;
    }

    /** One-shot warning in a tool answer early enough for the AI to call show_prices before time runs out. */
    synchronized String takeNearLimitNotice(long now, java.util.function.LongUnaryOperator worked) {
        if (!nearLimitDue(now, worked)) return null;
        nearLimitDelivered = true;
        return TIME_NEARLY_UP;
    }

    /** All shop sites tried with {@code read_shop_page} in this job (read, failed, or blocked). */
    synchronized Set<String> triedShopSites() {
        return new LinkedHashSet<>(triedShops);
    }

    synchronized boolean openedShopSite(String url) {
        String h = site(url);
        return shop && !h.isEmpty() && sites.contains(h);
    }

    /**
     * Refuses {@code open_url} on the phone screen ONLY for a shop site this job has already tried with
     * {@code read_shop_page} (read, failed, or blocked), unless the user's own words/notes or a tapped answer allow it.
     * Every other address (non-shop sites, maker sites, untried shops, ordinary web questions) stays allowed.
     */
    synchronized String openUrlScreenBlock(String url, String userOwnWords, boolean onHiddenDisplay,
                                           boolean runAllowed, boolean shopOnceAllowed) {
        if (userStopped || basket || onHiddenDisplay || runAllowed || shopOnceAllowed) return null;
        String h = site(url);
        if (h.isEmpty() || !triedShops.contains(h)) return null;
        String req = userOwnWords == null ? "" : userOwnWords.trim();
        if (!req.isEmpty() && ShopPage.userAsksPhoneScreen(req)) return null;
        return ShopPage.priceLookUpScreenRefusal(ShopPage.shopDisplayName(url, h));
    }

    /**
     * Refuses {@code open_app} on the phone screen ONLY for:
     * (a) an app matching a shop site already tried with {@code read_shop_page} in this job (by site stem), unless
     *     the user's own words/notes or a tapped answer allow it; or
     * (b) a browser app, ONLY when this job has read at least one shop page and nothing else than the shop look-up
     *     was asked, unless the user's own words/notes or a tapped answer allow it.
     */
    synchronized String openAppScreenBlock(String query, String pkg, String label, boolean isBrowser,
                                           String userOwnWords, boolean onHiddenDisplay,
                                           boolean runAllowed, String shopOnceSite) {
        if (userStopped || basket || onHiddenDisplay || runAllowed) return null;
        String req = userOwnWords == null ? "" : userOwnWords.trim();
        String matchedSite = ShopPage.matchedTriedShopSite(query, pkg, label, triedShops);
        if (matchedSite != null) {
            if (shopOnceSite != null && shopOnceSite.equals(matchedSite)) return null;
            if (!req.isEmpty() && ShopPage.userAsksPhoneScreen(req)) return null;
            // The web read gave no price for this shop: open its app by itself unless the owner asked to stay in background.
            if (!req.isEmpty() && !triedShopHadPrice(matchedSite)
                    && !ShopPage.backgroundOnly(backgroundRequest, ShopPage.shopDisplayName("", matchedSite))
                    && !ShopPage.backgroundOnly(req, ShopPage.shopDisplayName("", matchedSite))) return null;
            String who = label != null && !label.trim().isEmpty() ? label : ShopPage.shopDisplayName("", matchedSite);
            return ShopPage.priceLookUpScreenRefusal(who);
        }
        if (isBrowser && hasReadShopPages()) {
            if (!req.isEmpty() && (ShopPage.userAsksPhoneScreen(req) || appAction(req.toLowerCase(Locale.ROOT)))) return null;
            String who = label != null && !label.trim().isEmpty() ? label : "the browser";
            return ShopPage.priceLookUpScreenRefusal(who);
        }
        return null;
    }

    /** True when a page read for this shop already showed a price. */
    private boolean triedShopHadPrice(String shopSite) {
        if (shopSite == null || shopSite.isEmpty()) return false;
        for (ShopPage.Result p : shopPages) {
            if (p == null || !p.ok) continue;
            String ps = !p.site.isEmpty() ? p.site : site(p.url);
            String pf = site(p.finalUrl);
            if (!shopSite.equals(ps) && !shopSite.equals(pf)) continue;
            if (p.markedPrice > 0 || ShopPage.hasPageAmount(p.plainText)) return true;
        }
        return false;
    }

    /**
     * True when the AI has produced no events or tool calls for {@link #AI_SILENCE_MS} of working time
     * (excluding card waits) after reading or trying shop pages. Never triggers after user Stop.
     */
    synchronized boolean aiSilentDue(long now, long lastEventAt, java.util.function.LongUnaryOperator worked) {
        if (!(watch || usedShopTools) || !(shop || usedShopTools) || basket || answered || keepLooking || userStopped || wrapped) return false;
        if (lastEventAt <= 0 || (shopPages.isEmpty() && failedShops.isEmpty() && !searching)) return false;
        return worked.applyAsLong(lastEventAt) >= AI_SILENCE_MS;
    }

    synchronized boolean readyPricesSilent(boolean held, boolean writing, long lastEventAt,
                                           java.util.function.LongUnaryOperator worked) {
        // A request that also asks for something after the prices (send, save, open) is not ended early.
        return !held && !writing && !moreToDo && !userStopped && !wrapped && priceList != null && !priceListAttached
                && worked.applyAsLong(Math.max(lastEventAt, priceListReadyAt)) >= READY_PRICES_SILENCE_MS;
    }

    synchronized boolean waitingToAttachPrices() {
        return priceList != null && !priceListAttached;
    }

    synchronized long priceListReadyAt() { return priceListReadyAt; }

    synchronized String postReadyPrices() {
        if (userStopped) return null;
        String list = consumeUnattachedPriceList();
        postedReadyPrices = list != null;
        return list;
    }

    synchronized boolean postedReadyPrices() { return postedReadyPrices; }

    /**
     * Shared watchSearch decision for silence wrap-up: fires at 90 s of working silence for all non-on-phone runs
     * (including PC/LAN servers and runs where one shop succeeded and another timed out), never while held (card,
     * pause, takeover, writing) and never after user Stop.
     */
    static boolean shouldSilenceWrap(boolean held, boolean onPhone, SearchWatch w, long now, long lastEventAt,
                                     java.util.function.LongUnaryOperator worked) {
        return !held && !onPhone && w != null && w.aiSilentDue(now, lastEventAt, worked);
    }

    synchronized void markAiSilent() {
        aiSilent = true;
    }

    synchronized boolean isAiSilent() {
        return aiSilent;
    }

    /** True when at least one shop page was read successfully in this run. */
    synchronized boolean hasReadShopPages() {
        for (ShopPage.Result r : shopPages) if (r != null && r.ok) return true;
        return false;
    }

    /** True when the app can show prices, read page links, or honest failed-shop links directly without the AI. */
    synchronized boolean hasAppFallback() {
        return !userStopped && !answered && (shop || usedShopTools)
                && (priceList != null || hasReadShopPages() || !failedShops.isEmpty() || aiSilent);
    }

    /**
     * Builds the app-owned fallback price list directly from read shop pages (and any matching candidates from a
     * refused show_prices) without the AI, naming any shop that could not be read. Returns null if the user stopped.
     */
    synchronized String buildAppFallbackReply(String searchPageNote) {
        if (userStopped) return null;
        List<ShopPage.ChoiceRow> failed = new ArrayList<>(failedShops.values());
        if (priceList != null && !priceListAttached) {
            answered = true;
            String list = consumeUnattachedPriceList();
            if (failed.isEmpty()) return list;
            StringBuilder sb = new StringBuilder(list);
            List<ShopPage.ChoiceRow> extra = new ArrayList<>();
            for (ShopPage.ChoiceRow row : failed) {
                if (row != null && !found.contains(row.site)) extra.add(row);
            }
            ShopPage.appendUnreadableShops(sb, extra);
            return sb.toString();
        }
        String text = ShopPage.buildAppFallbackPrices(shopPages, checkedPages, String.join("\n", saidWords),
                proposedItems, searchPageNote, failed);
        answered = true;
        priceListAttached = true;
        return text;
    }

    /** Records items from a refused show_prices (only when not user-stopped) so app fallback can prefer verified matches. */
    synchronized void recordProposedItems(JSONArray items) {
        if (!userStopped && items != null && items.length() > 0) proposedItems = copyItems(items);
    }

    private static JSONArray copyItems(JSONArray items) {
        if (items == null || items.length() == 0) return null;
        try { return new JSONArray(items.toString()); } catch (Exception e) { return null; }
    }

    /** The ended run is over: true, once, when the answer turn is to start. */
    synchronized boolean takeAnswerTurn() {
        boolean go = halting && !userStopped && !answered && !keepLooking;
        halting = false;
        return go;
    }

    /**
     * Up to three short shopping question cards are allowed in one shopping job, before or after the one quick look.
     * Other jobs (travel, non-shopping look-ups) are not restricted by this shopping guard.
     */
    synchronized String claimPreSearchAsk(boolean handsOn) {
        if (!handsOn) storagePrompted = true;
        boolean shoppingAsk = shop || (watch && !travel);
        if (!shoppingAsk || handsOn) return null;
        if (askCount >= MAX_SHOP_ASKS) {
            return "You already asked three questions in this job. Ask no more; search now with what the user answered.";
        }
        askCount++;
        preSearchAsked = true;
        return null;
    }

    /**
     * Returns {@link #STORAGE_ASK_HINT} at most once, at the first shop search or page read of a job whose request
     * named a phone, tablet or laptop model without storage (and only if the AI has not already asked).
     */
    synchronized String takeStorageHint() {
        if (!askStorage || storagePrompted || preSearchAsked || answered || keepLooking
                || pageRead || !found.isEmpty() || !sites.isEmpty()) return null;
        storagePrompted = true;
        return STORAGE_ASK_HINT;
    }

    /** A web search or a page was opened: this request is really searching (not only acting in apps). */
    synchronized void sawSearch() {
        if (watch) searching = true;
    }

    // ------------------------------------------------------------------ fault 5: stop wandering and repeating

    private static String[] searchTokens(String s) {
        if (s == null) return new String[0];
        String c = s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        if (c.isEmpty()) return new String[0];
        return c.split("\\s+");
    }

    /** A search that only changes a word or two from an earlier one: nearly the same query. */
    static boolean similarSearch(String a, String b) {
        String[] x = searchTokens(a), y = searchTokens(b);
        if (x.length == 0 || y.length == 0) return false;
        if (x.length == y.length) {
            boolean same = true;
            for (int i = 0; i < x.length && same; i++) same = x[i].equals(y[i]);
            if (same) return true;
        }
        int shared = 0;
        for (String t : x) for (String u : y) if (t.equals(u)) { shared++; break; }
        if (shared == 0) return false;
        int[] prev = new int[y.length + 1], cur = new int[y.length + 1];
        for (int j = 0; j <= y.length; j++) prev[j] = j;
        for (int i = 1; i <= x.length; i++) {
            cur[0] = i;
            for (int j = 1; j <= y.length; j++) {
                int cost = x[i - 1].equals(y[j - 1]) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] swap = prev; prev = cur; cur = swap;
        }
        int dist = prev[y.length];
        int maxLen = Math.max(x.length, y.length);
        return dist <= 2 && (shared >= 2 || maxLen <= 2 && shared >= 1);
    }

    /** The search words in a search-engine address, else the address's own words. */
    static String searchQueryFromUrl(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.isEmpty()) return "";
        String low = u.toLowerCase(Locale.ROOT);
        if (!isSearchEngineUrl(u)) return "";
        int q = low.indexOf('?');
        if (q >= 0) {
            for (String pair : u.substring(q + 1).split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                String k = pair.substring(0, eq).toLowerCase(Locale.ROOT);
                if (!(k.equals("q") || k.equals("query") || k.equals("search_query") || k.equals("p") || k.equals("text"))) continue;
                try {
                    return java.net.URLDecoder.decode(pair.substring(eq + 1).replace("+", "%2B"), "UTF-8");
                } catch (Exception e) {
                    return pair.substring(eq + 1);
                }
            }
        }
        return "";
    }

    /** Refusal when this query nearly repeats one already searched in this job, else null. */
    synchronized String repeatSearchRefusal(String query) {
        if (query == null || query.trim().isEmpty()) return null;
        for (String old : searchQueries) if (similarSearch(old, query)) return REPEAT_SEARCH;
        return null;
    }

    synchronized void rememberSearch(String query) {
        if (query == null || query.trim().isEmpty()) return;
        searchQueries.add(query.trim());
    }

    /** One look-up of a web question. Null while allowed; the answer-now message after 6 look-ups. */
    synchronized String noteWebLookUp(String queryOrUrl) {
        if (!watch) return null;
        String q = queryOrUrl != null && !queryOrUrl.trim().isEmpty()
                ? queryOrUrl : "";
        String query = searchQueryFromUrl(q);
        if (!query.isEmpty()) {
            String rep = repeatSearchRefusal(query);
            if (rep != null) return rep;
            rememberSearch(query);
        }
        webLookUps++;
        searching = true;
        return webLookUps > MAX_WEB_LOOKUPS ? WEB_LOOKUPS_DONE : null;
    }

    synchronized int lookUpCount() {
        return webLookUps;
    }

    /** One tool step spent on a shop. Null while under 15; after that the shop is parked for good. */
    synchronized String shopStep(String siteOrUrl) {
        String s = site(siteOrUrl);
        if (s.isEmpty()) return null;
        String parked = parkedShops.get(s);
        if (parked != null) return stopShopLine(s, parked);
        int n = shopSteps.getOrDefault(s, 0);
        if (n >= MAX_SHOP_STEPS) {
            parkedShops.put(s, "it took more than 15 steps");
            return stopShopLine(s, "it took more than 15 steps");
        }
        shopSteps.put(s, n + 1);
        return null;
    }

    synchronized int stepsForShop(String siteOrUrl) {
        Integer n = shopSteps.get(site(siteOrUrl));
        return n == null ? 0 : n;
    }

    private static String stopShopLine(String site, String why) {
        return "Stop trying " + site + ": " + why + ". Tell the user in one line what happened and go to the next "
                + "shop; do not spend more steps on this shop.";
    }

    /** Sign-in, robot-check or location wall on a shop page, else null. */
    static String wallKind(ShopPage.Result r) {
        if (r == null) return null;
        String all = ((r.reason == null ? "" : r.reason) + " " + (r.plainText == null ? "" : r.plainText)
                + " " + (r.text == null ? "" : r.text)).toLowerCase(Locale.ROOT);
        if (all.matches("(?s).*\\b(?:sign[ -]?in|log[ -]?in|login|robot|captcha|verification)\\b.*")) {
            return "sign-in or robot check";
        }
        if (all.matches("(?s).*\\b(?:set|select|choose|enter|add|change)\\s+(?:your\\s+)?(?:delivery\\s+)?"
                + "(?:location|pincode|pin\\s*code|postal\\s+code)\\b.*")
                || all.matches("(?s).*\\b(?:delivery\\s+location|location\\s+wall|choose\\s+location)\\b.*")) {
            return "location wall";
        }
        return null;
    }

    /**
     * Records a shop page result. A sign-in/location wall, or the same failure twice on one shop, parks that shop
     * and returns the one-line stop message to give the agent; otherwise null.
     */
    synchronized String noteShopResult(ShopPage.Result r, String url) {
        if (r == null) return null;
        String s = site(!r.site.isEmpty() ? r.site : !r.finalUrl.isEmpty() ? r.finalUrl : !r.url.isEmpty() ? r.url : url);
        if (s.isEmpty()) s = site(url);
        if (s.isEmpty()) return null;
        if (r.ok) return null;
        String wall = wallKind(r);
        String why = wall != null ? wall : (r.reason == null || r.reason.trim().isEmpty() ? "it could not be read" : r.reason.trim());
        String sig = wall != null ? "wall:" + wall : why.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        String key = s + "|" + sig;
        int n = shopFails.merge(key, 1, Integer::sum);
        if (wall != null || n >= MAX_SAME_SHOP_FAILS) {
            parkedShops.put(s, why);
            return stopShopLine(s, why);
        }
        return null;
    }

    /** If this shop was parked (wall or same failure twice or 15 steps), the one-line stop message; else null. */
    synchronized String parkedShopReply(String urlOrSite) {
        String s = site(urlOrSite);
        if (s.isEmpty()) return null;
        String why = parkedShops.get(s);
        return why == null ? null : stopShopLine(s, why);
    }

    synchronized boolean shopParked(String urlOrSite) {
        return parkedShops.containsKey(site(urlOrSite));
    }

    /**
     * Before a phone or browser tool call: refuses further steps on a parked shop, stops a shop after 15 steps, and
     * for a web question caps look-ups at 6 and refuses a search that only changes a word or two.
     */
    synchronized String beforeTool(String tool, JSONObject in) {
        return beforeTool(tool, in, "");
    }

    /**
     * frontSite: the shop site open in front now (that shop's app or the browser on its page), or "". URL-less
     * calls in another app (WhatsApp, messages) are never counted as or blocked for a shop, and ask is never blocked.
     */
    synchronized String beforeTool(String tool, JSONObject in, String frontSite) {
        if (tool == null) return null;
        String t = tool.trim().toLowerCase(Locale.ROOT);
        if (t.startsWith("mcp__phone__")) t = t.substring("mcp__phone__".length());
        if (t.startsWith("phone_")) t = t.substring("phone_".length());
        if (t.equals("ask")) return null; // never block a question to the user
        boolean lookTool = t.equals("open_url") || t.equals("browser_open") || t.equals("browser_read")
                || t.equals("webfetch") || t.equals("web_fetch") || t.equals("websearch") || t.equals("web_search")
                || t.equals("read_shop_page");
        boolean step = lookTool || t.equals("browser_click") || t.equals("browser_type") || t.equals("browser_scroll")
                || t.equals("browser_back") || t.equals("tap") || t.equals("long_press") || t.equals("type_text")
                || t.equals("scroll") || t.equals("swipe") || t.equals("press") || t.equals("find")
                || t.equals("collect") || t.equals("open_app") || t.equals("read_screen") || t.equals("screenshot");
        if (!step) return null;
        String url = in == null ? "" : in.optString("url", in.optString("uri", ""));
        String query = in == null ? "" : in.optString("query", in.optString("q", in.optString("search", "")));
        if (shop || usedShopTools) {
            String s = site(url);
            if (s.isEmpty() && frontSite != null && !frontSite.trim().isEmpty()) s = site(frontSite.trim());
            if (s.isEmpty()) return null; // a URL-less call in another app is not this shop
            String parked = parkedShops.get(s);
            if (parked != null) return stopShopLine(s, parked);
            String stop = shopStep(s);
            if (stop != null) return stop;
            return null;
        }
        if (!watch) return null;
        if (lookTool) {
            String q = !query.trim().isEmpty() ? query : searchQueryFromUrl(url);
            if (!q.trim().isEmpty()) {
                String rep = repeatSearchRefusal(q);
                if (rep != null) return rep;
                rememberSearch(q);
            }
            searching = true;
            webLookUps++;
            if (webLookUps > MAX_WEB_LOOKUPS) return WEB_LOOKUPS_DONE;
        }
        return null;
    }

    /** A page read (not on the phone) started. */
    synchronized void pageReading(String id) {
        pageReading(id, "");
    }

    /** A page read started; url is the page's address when the tool named one. */
    synchronized void pageReading(String id, String url) {
        sawSearch();
        if (watch) reading.put(id, url == null ? "" : url);
    }

    /** A step ended. All page reads that brought something count as one site; refused and failed ones as none. */
    synchronized void pageResult(String id, boolean failed) {
        if (!reading.containsKey(id)) return;
        String url = reading.remove(id);
        if (failed) return;
        pageRead = true;
        String h = site(url);
        if (!h.isEmpty()) found.add(h);
    }

    /** A site was opened on the phone. Search engines, mail links and deep links don't count as shops or sites. */
    synchronized void sawUrl(String url) {
        if (!watch) return;
        String h = site(url);
        if (!h.isEmpty()) {
            searching = true;
            sites.add(h);
            lastOpened = h;
        }
    }

    /** A screen was read on the phone: the last opened shop, if this names no address. Opening alone is not a read. */
    synchronized void screenRead() {
        screenRead("");
    }

    /** A screen was read on a site that was opened. Opening alone is not a read. */
    synchronized void screenRead(String url) {
        if (!watch) return;
        String h = site(url);
        if (h.isEmpty()) h = lastOpened;
        if (h.isEmpty() || !sites.contains(h)) return;
        searching = true;
        found.add(h);
    }

    /** The user wrote something while the search runs (a note): "keep looking" stops the reminder. */
    synchronized void userSaid(String text) {
        productPages.ownerSaid(text, false);
        if (saysKeepLooking(text)) keepLooking = true;
        if (hasStorageSpecified(text)) storagePrompted = true;
        if (text != null && !text.trim().isEmpty()) saidWords.add(text.trim());
        if (saysAnyChoice(text, false)) saidAny = true;
    }

    private static boolean saysAnyChoice(String text, boolean answer) {
        if (text == null) return false;
        if (ANY_CHOICE.matcher(text).find()) return true;
        return answer && BARE_ANY_ANSWER.matcher(text).matches();
    }

    private static String unwrapAnswer(String text) {
        if (text == null) return "";
        String t = text.trim();
        if (t.startsWith("ANSWER:")) t = t.substring("ANSWER:".length()).trim();
        if (t.length() >= 2 && ((t.charAt(0) == '\u201c' && t.charAt(t.length() - 1) == '\u201d')
                || (t.charAt(0) == '"' && t.charAt(t.length() - 1) == '"'))) {
            t = t.substring(1, t.length() - 1).trim();
        }
        return t;
    }

    /** The user's real answer to a question card (not NO ANSWER and not a refusal). */
    synchronized void userAnswered(String text) {
        String clean = unwrapAnswer(text);
        if (clean.isEmpty()) return;
        userSaid(clean);
        if (saysAnyChoice(clean, true)) saidAny = true;
        questionAnswered = true;
    }

    /** The user skipped or did not answer the question. */
    synchronized void userSkipped() {
        skippedQuestion = true;
    }

    private String userWords() {
        return String.join(" ", saidWords);
    }

    /** Any reply used to count as the answer; kept for callers with no words. */
    synchronized void answered() {
        answered = true;
    }

    /** The agent replied: only a real answer ends the watch, not a short remark about checking next. */
    synchronized void answered(String text) {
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

    synchronized boolean due(long now) {
        return watch && searching && !answered && !keepLooking && !delivered
                && (twoShopsDue(now) || now - start >= LIMIT_MS || sites() >= LIMIT_SITES);
    }

    /** Two shops that have been read: finish sooner, without asking whether to keep looking. */
    synchronized boolean twoShops() {
        return found.size() >= 2;
    }

    private boolean twoShopsDue(long now) {
        if (found.size() < 2 || skipEarly) return false;
        if (twoShopsAt == 0) twoShopsAt = now;
        return now - twoShopsAt >= TWO_SHOPS_MS;
    }

    /** The reminder's exact words when it is due, else null; stays due until {@link #reminderDelivered()}. */
    synchronized String reminder(long now) {
        if (!due(now)) return null;
        return found.size() >= 2 && !skipEarly ? TWO_SHOPS_REMINDER : REMINDER;
    }

    synchronized void reminderDelivered() {
        delivered = true;
    }

    synchronized int sites() {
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

    /** Records a {@code read_shop_page} result: keeps full plain text per address in memory, or records a failed-shop row. */
    synchronized void recordShopPage(ShopPage.Result r) {
        if (r == null) return;
        usedShopTools = true;
        sawSearch();
        String rSite = !r.site.isEmpty() ? r.site : site(r.url);
        if (rSite.isEmpty()) rSite = site(r.finalUrl);
        if (!rSite.isEmpty()) triedShops.add(rSite);
        String finalSite = site(r.finalUrl);
        if (!finalSite.isEmpty()) triedShops.add(finalSite);
        if (!r.ok) {
            if (r.directBlocked && !rSite.isEmpty()) blockedDirectShops.add(rSite);
            ShopPage.ChoiceRow row = ShopPage.ChoiceRow.of(r, ShopPage.backgroundOnly(backgroundRequest, ShopPage.shopDisplayName(r.url, r.site)));
            if (row != null) {
                String key = !row.site.isEmpty() ? row.site : row.url;
                failedShops.put(key, row);
            }
            return;
        }
        if (!rSite.isEmpty()) blockedDirectShops.remove(rSite);
        pageRead = true;
        String h = rSite;
        String askedKey = ShopPage.canonicalShopUrl(r.url);
        String finalKey = ShopPage.canonicalShopUrl(r.finalUrl);
        if (!h.isEmpty() && ShopPage.hasPageAmount(r.plainText)) {
            found.add(h);
            failedShops.remove(h);
        }
        if (!finalKey.isEmpty()) shopPages.removeIf(old -> finalKey.equals(ShopPage.canonicalShopUrl(old.finalUrl)));
        shopPages.add(r);
        if (!askedKey.isEmpty() && (h.isEmpty() || ShopPage.sameShopSite(h, r.url))) {
            readPages.put(askedKey, r);
            allowedLinks.add(askedKey);
        }
        if (!finalKey.isEmpty()) {
            readPages.put(finalKey, r);
            allowedLinks.add(finalKey);
        }
        cachedGuard = ShopPage.buildExchangeGuard(shopPages, approvedRealExchange, searchExchanges);
    }

    ShopPageMemory.Read beginProductRead(String url, String fields) {
        return productPages.begin(url, fields, System.currentTimeMillis());
    }

    void endProductRead(ShopPageMemory.Read read) {
        productPages.end(read);
    }

    synchronized String productReadReply(ShopPageMemory.Read read, ShopPage.Result result) {
        if (userStopped) return "Stopped.";
        long now = System.currentTimeMillis();
        if (result == null) {
            if (read.cached == null) return "This product page is already being read.";
            if (productPages.fresh(read.cached.url, now) == read.cached) recordShopPage(read.cached.result);
            return read.cached.reply(now, productPages.pin(), true) + postalPinHint();
        }
        recordShopPage(result);
        ShopPageMemory.Entry entry = productPages.keep(result, read, now);
        if (entry != null) return entry.reply(now, productPages.pin(), false) + postalPinHint();
        if (!result.ok && read.cached != null) {
            return result.text + "\n\n" + read.cached.reply(now, productPages.pin(), true) + postalPinHint();
        }
        return result.text + postalPinHint();
    }

    String rememberedPostalPin() { return productPages.pin(); }

    String postalPinHint() {
        return hint(rememberedPostalPin());
    }

    /** The postal PIN is plain address data the owner gave in this chat: the AI needs it to fill a shop's delivery field. */
    private static String hint(String pin) {
        return pin.isEmpty() ? "" : "\nDelivery PIN code for this chat: " + pin + ". Use it for delivery checks and do not ask again.";
    }

    static String withPostalPinHint(SearchWatch watch, String ownerWords, String prompt) {
        ShopPageMemory memory = watch == null ? new ShopPageMemory() : watch.productPages;
        memory.ownerSaid(ownerWords, false);
        String pin = memory.pin();
        return pin.isEmpty() ? prompt : prompt + "\n" + hint(pin);
    }

    String postalPinQuestion(String question) {
        return productPages.pinQuestion(question) ? postalPinHint().trim() : "";
    }

    String postalPinAnswer(String question, String answer) {
        productPages.pinAnswer(question, unwrapAnswer(answer)); // kept; the whole answer still goes on, with anything else said in it
        return answer;
    }

    synchronized String postalPinAfterHandBack(String url, String webView, String screen) {
        String pin = productPages.ownerShopPin(url, webView, screen);
        if (pin.isEmpty()) return screen;
        ShopPage.Result visible = ShopPage.productAlreadyOnScreen(url, webView);
        if (visible != null && visible.ok) {
            recordShopPage(visible);
            productPages.keep(visible, null, System.currentTimeMillis());
        }
        return screen + postalPinHint();
    }

    synchronized void expectShopScreenAfterHandBack() { shopScreenAfterHandBack = true; }

    synchronized boolean takeShopScreenAfterHandBack() {
        boolean expected = shopScreenAfterHandBack;
        shopScreenAfterHandBack = false;
        return expected;
    }

    /**
     * One-line refusal when this shop already returned an empty or robot page on a direct read in this job,
     * so Maya does not keep retrying the same shop. Null if the shop is not blocked.
     */
    synchronized String blockedShopReply(String url) {
        String h = site(url);
        if (h.isEmpty() || !blockedDirectShops.contains(h)) return null;
        return "Could not be read (" + h + "): " + ShopPage.shopDisplayName(url, h)
                + " cannot be read now (it returned an empty or robot check page earlier in this job). "
                + "Do not keep trying this shop; use another shop or what you already have.";
    }

    /** Records canonical {@code https://} shop URLs and per-link exchange amounts seen in web search output for this job. */
    synchronized void recordSearchUrls(String text) {
        if (text == null || text.isEmpty()) return;
        searchUrls.addAll(ShopPage.extractShopUrls(text));
        ShopPage.extractSearchExchanges(text).forEach((u, amt) -> searchExchanges.merge(u, amt, (a, b) -> a.equals(b) ? a : -1L));
        searchExchanges.values().removeIf(v -> v <= 0);
        if (!shopPages.isEmpty() && !searchExchanges.isEmpty()) cachedGuard = ShopPage.buildExchangeGuard(shopPages, approvedRealExchange, searchExchanges);
    }

    /**
     * Handles {@code show_prices(items)} for this job: checks each read-page item against that page's stored plain
     * text, allows search-only results seen in this job's search results, and refuses unknown or wrong-price items.
     */
    String showPrices(JSONArray items) {
        return showPrices(items, null, null, null, null, ShopPage.SEARCH_PAGE_NOTE);
    }

    /**
     * Handles variant-aware {@code show_prices(items, choice, other_variants)} without network fetches (used by tests
     * or callers without a live product checker).
     */
    String showPrices(JSONArray items, String choice, JSONArray otherVariants) {
        return showPrices(items, choice, otherVariants, null, null, ShopPage.SEARCH_PAGE_NOTE);
    }

    /**
     * Handles {@code show_prices}: validates candidates (up to 5), resolves exact product links on search pages,
     * checks candidate product pages in parallel OUTSIDE the lock (8 s total budget, never counted as AI reads,
     * aborted on Stop), drops out-of-stock or wrong-variant rows, re-sorts, and keeps the best 3.
     */
    String showPrices(JSONArray items, String choice, JSONArray otherVariants,
                      ShopPage.ProductChecker checker, java.util.function.BooleanSupplier stopped,
                      String searchPageNote) {
        Map<String, ShopPageMemory.Read> claims = new LinkedHashMap<>();
        synchronized (this) {
            usedShopTools = true;
            if (userStopped || (stopped != null && stopped.getAsBoolean())) return "Stopped.";
            if (items != null && items.length() > 0) proposedItems = copyItems(items);
            long now = System.currentTimeMillis();
            for (int i = 0; items != null && i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String url = ShopPage.canonicalShopUrl(item.optString("url"));
                ShopPageMemory.Entry kept = productPages.fresh(url, now);
                if (kept != null && readPages.get(url) != kept.result) recordShopPage(kept.result);
            }
            if (choice != null) {
                ShopPage.VariantRule preRule = new ShopPage.VariantRule(choice, userWords(), questionAnswered,
                        saidAny || skippedQuestion, openNudged, labelNudged, otherVariants);
                String openNudge = ShopPage.openChoiceNudge(items, readPages, preRule, preRule.choice);
                if (openNudge != null) {
                    openNudged = true;
                    return openNudge;
                }
            }
            Set<String> toCheck = checker == null ? Collections.emptySet()
                    : ShopPage.candidateProductUrlsToCheck(items, readPages, checkedPages, blockedDirectShops);
            for (String url : toCheck) {
                ShopPageMemory.Read claim = productPages.begin(url, "", now);
                if (claim.fetch) claims.put(url, claim);
                else if (claim.cached != null && productPages.fresh(url, now) == claim.cached) checkedPages.put(url, claim.cached.result);
            }
        }
        Map<String, ShopPage.Result> fetched = Collections.emptyMap();
        if (!claims.isEmpty()) {
            java.util.function.BooleanSupplier isStopped = () -> isUserStopped() || (stopped != null && stopped.getAsBoolean());
            try {
                if (isStopped.getAsBoolean()) return "Stopped.";
                fetched = ShopPage.fetchProductPagesParallel(claims.keySet(), checker, isStopped, ShopPage.PRODUCT_CHECK_TIMEOUT_MS);
                if (isStopped.getAsBoolean()) return "Stopped.";
                long now = System.currentTimeMillis();
                for (Map.Entry<String, ShopPage.Result> entry : fetched.entrySet()) {
                    productPages.keep(entry.getValue(), claims.get(entry.getKey()), now);
                }
            } finally {
                for (ShopPageMemory.Read claim : claims.values()) productPages.end(claim);
            }
        }
        synchronized (this) {
            if (userStopped || (stopped != null && stopped.getAsBoolean())) return "Stopped.";
            if (!fetched.isEmpty()) checkedPages.putAll(fetched);
            ShopPage.VariantRule rule = choice == null ? null : new ShopPage.VariantRule(choice, userWords(), questionAnswered,
                    saidAny || skippedQuestion, openNudged, labelNudged, otherVariants);
            ShopPage.ShowPricesResult res = ShopPage.buildPriceList(items, readPages, searchUrls, approvedRealExchange,
                    rule, searchExchanges, checkedPages, searchPageNote);
            if (res.nudge == 1) openNudged = true;
            else if (res.nudge == 2) labelNudged = true;
            if (res.list != null) {
                priceList = res.list;
                priceListReadyAt = elapsed.getAsLong();
                priceListAttached = false;
                for (ShopPage.Offer o : res.list.items) allowedLinks.add(o.url);
            }
            return res.list == null ? res.message : res.message + postalPinHint();
        }
    }

    /** True when {@code read_shop_page} or {@code show_prices} has been used in this job. */
    synchronized boolean usedShopTools() {
        return usedShopTools;
    }

    /** Per-page exchange guard for this job (inactive unless {@code read_shop_page} or {@code show_prices} was used). */
    synchronized ShopPage.ExchangeGuard exchangeGuard() {
        return usedShopTools ? cachedGuard : ShopPage.ExchangeGuard.INACTIVE;
    }

    /** Takes all failed shops from this job (in order) to add persistent chat button rows under the results. */
    synchronized List<ShopPage.ChoiceRow> takeFailedShops() {
        if (failedShops.isEmpty()) return Collections.emptyList();
        List<ShopPage.ChoiceRow> out = new ArrayList<>(failedShops.values());
        failedShops.clear();
        return out;
    }

    /** Drops any failed-shop rows (e.g. after Stop). */
    synchronized void clearFailedShops() {
        failedShops.clear();
    }

    /**
     * App-owned hook for a future user-approved real exchange value check. Never exposed to the AI or tool arguments.
     */
    synchronized void recordApprovedRealExchange(long amount) {
        if (amount > 0) {
            approvedRealExchange.add(amount);
            cachedGuard = ShopPage.buildExchangeGuard(shopPages, approvedRealExchange, searchExchanges);
        }
    }

    /**
     * Cleans and formats a reply ONLY when {@code read_shop_page} or {@code show_prices} was used in this job:
     * drops sentences with forbidden exchange subtractions, verifies links, attaches the app-built price list under
     * the answer (once), or falls back to {@code <Shop>: ₹P. Exchange available, up to ₹X.} if nothing is left.
     * Answers in all other jobs are returned untouched.
     */
    synchronized String formatShopAnswer(String answer) {
        speakListOnLastReply = false;
        if (answer == null || answer.trim().isEmpty()) return answer;
        if (!usedShopTools) return markUnconfirmed(answer);
        String scrubbed = ShopPage.scrubExchange(answer, cachedGuard);
        String verified = ShopPage.verifyLinks(scrubbed, allowedLinks);
        boolean hasShort = ShopPage.hasRealText(verified);
        String shortText = hasShort ? (found.isEmpty() ? softenCheapest(verified) : verified) : "";
        lastShortAnswer = shortText;
        if (priceList != null && !priceListAttached) {
            priceListAttached = true;
            speakListOnLastReply = true;
            return hasShort ? shortText + "\n\n" + priceList.text : priceList.text;
        }
        if (!hasShort) {
            return ShopPage.fallbackLine(shopPages);
        }
        return markUnconfirmed(shortText);
    }

    /** If the AI called {@code show_prices} and ended without writing text, returns the built list once. */
    synchronized String consumeUnattachedPriceList() {
        if (priceList != null && !priceListAttached) {
            priceListAttached = true;
            speakListOnLastReply = true;
            lastShortAnswer = readyPriceExtras();
            return lastShortAnswer.isEmpty() ? priceList.text : lastShortAnswer + "\n\n" + priceList.text;
        }
        return null;
    }

    private String readyPriceExtras() {
        ShopPage.Offer first = priceList.l1(), bank = null, exchange = null;
        long now = System.currentTimeMillis();
        if (first == null || first.fromSearch || first.uncheckedSearchPage) return "";
        ShopPageMemory.Entry kept = productPages.fresh(first.url, now);
        if (kept == null) return "";
        for (ShopPage.Offer item : priceList.items) {
            if (item.fromSearch || item.uncheckedSearchPage || productPages.fresh(item.url, now) == null) continue;
            if (item.bankOfferPrice > 0 && (bank == null || item.bankOfferPrice < bank.bankOfferPrice)) bank = item;
            if (item.exchangeUpTo > 0 && (exchange == null || item.exchangeUpTo > exchange.exchangeUpTo)) exchange = item;
        }
        List<String> offers = new ArrayList<>();
        if (bank != null) offers.add(bank.shop + " lists " + bank.bankOfferText + " with a bank offer");
        if (exchange != null) offers.add(exchange.shop + " lists exchange up to " + exchange.exchangeText);
        List<String> terms = new ArrayList<>();
        for (ShopPageMemory.Field field : new ShopPageMemory.Field[]{
                ShopPageMemory.Field.DELIVERY, ShopPageMemory.Field.RETURNS, ShopPageMemory.Field.WARRANTY}) {
            String value = kept.fact(field, productPages.pin());
            if (!value.isEmpty() && !kept.earlier.contains(field)) terms.add(value.replaceAll("[.!?]+$", ""));
        }
        String firstLine = offers.isEmpty() ? "" : String.join(", and ", offers) + ".";
        String nextLine = terms.isEmpty() ? "" : first.shop + " lists " + String.join(", ", terms) + ".";
        return (firstLine + " " + nextLine).trim();
    }

    /**
     * At a clean run end: returns any unattached price list first; otherwise, if this was a price look-up (or used shop
     * tools) and the AI wrote no text, returns a visible fallback line so the user never gets silence.
     */
    synchronized String consumeSilentEndReply(boolean gotText, String outcome) {
        if (userStopped) return null;
        String list = consumeUnattachedPriceList();
        if (list != null) return list;
        if (!gotText && outcome == null && !answered && (usedShopTools || shop)) {
            return buildAppFallbackReply(ShopPage.SEARCH_PAGE_NOTE);
        }
        return null;
    }

    /** Spoken form: the AI's short answer, plus only L1's price and shop if the answer did not already say them. */
    synchronized String spokenShopAnswer(String savedAnswer) {
        if (!usedShopTools || savedAnswer == null || savedAnswer.isEmpty()) return savedAnswer;
        if (speakListOnLastReply && priceList != null) {
            String spoken = ShopPage.spokenAnswer(lastShortAnswer, priceList);
            if (!postedReadyPrices) return spoken;
            StringBuilder all = new StringBuilder(spoken);
            for (int i = 1; i < priceList.items.size(); i++) {
                ShopPage.Offer offer = priceList.items.get(i);
                all.append(' ').append(offer.shop).append(" lists ").append(offer.priceText);
                if (offer.fromSearch || offer.uncheckedSearchPage) all.append(", check before buying");
                all.append('.');
            }
            return all.toString();
        }
        return savedAnswer;
    }

    /** Scrubs forbidden exchange-subtracted sentences; leaves jobs without {@code read_shop_page}/{@code show_prices} untouched. */
    synchronized String scrubExchange(String answer) {
        if (!usedShopTools || answer == null || answer.isEmpty()) return answer;
        return ShopPage.scrubExchange(answer, cachedGuard);
    }

    /**
     * The first shop page in this job that has a price: say that result now, then a second shop. Once.
     */
    synchronized String firstShopLine(String page) {
        if (!shop || saidFirst || found.isEmpty() || !hasPrice(page)) return null;
        saidFirst = true;
        return FIRST_LINE;
    }

    /** Replaces "cheapest" with "lowest seen" when a price was only seen in search results and not checked live. */
    static String softenCheapest(String answer) {
        if (answer == null || answer.isEmpty()) return answer;
        java.util.regex.Matcher m = CHEAPEST.matcher(answer);
        if (!m.find()) return answer;
        m.reset();
        StringBuffer sb = new StringBuffer(answer.length() + 16);
        while (m.find()) {
            String w = m.group(0);
            String rep = !w.isEmpty() && Character.isUpperCase(w.charAt(0)) ? "Lowest seen" : "lowest seen";
            m.appendReplacement(sb, rep);
        }
        return m.appendTail(sb).toString();
    }

    /**
     * For shops, flights, trains and hotels: when a price was only seen in search results (no live page was read),
     * removes "cheapest" and appends {@link #UNCONFIRMED}. All other answers are untouched.
     */
    synchronized String markUnconfirmed(String answer) {
        boolean priced = hasCurrencyPrice(answer) || (travel && hasPrice(answer));
        if (answer == null || !(usedShopTools || ((shop || travel) && searching)) || !found.isEmpty() || !priced) return answer;
        if (phoneOpenAttempted && !usedShopTools) {
            if (PhonePriceEvidence.supports(phoneOpenedUrl, phoneReadUrl, phoneReadText, answer)) return answer;
        }
        String clean = softenCheapest(answer);
        if (clean.contains(UNCONFIRMED) || clean.toLowerCase(Locale.ROOT).contains(ShopPage.SEARCH_ONLY_NOTE)) return clean;
        return clean + "\n" + UNCONFIRMED;
    }

    /** True when the URL's parsed host is a search engine (e.g. Google, Bing, DuckDuckGo incl. html/lite, Yahoo). */
    static boolean isSearchEngineUrl(String url) {
        String h = parsedHost(url);
        return !h.isEmpty() && SEARCH_HOST.matcher(h).matches();
    }

    private static String parsedHost(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.isEmpty()) return "";
        for (int i = 0; i < u.length(); i++) {
            char c = u.charAt(i);
            if (c <= 0x1F || c == 0x7F || Character.isWhitespace(c)) return "";
        }
        String low = u.toLowerCase(Locale.ROOT);
        int scheme = low.indexOf("://");
        String toParse;
        if (scheme >= 0) {
            String s = low.substring(0, scheme);
            if (!"http".equals(s) && !"https".equals(s)) return "";
            toParse = u;
        } else {
            int colon = low.indexOf(':'), slash = low.indexOf('/');
            if (colon >= 0 && (slash < 0 || colon < slash)) {
                String before = low.substring(0, colon);
                if (!before.contains(".")) return ""; // mailto:, tel:, geo:, javascript:, etc.
            }
            toParse = "https://" + u;
        }
        java.net.URI uri;
        try {
            uri = new java.net.URI(ShopPage.escapeUriQueryPath(toParse));
        } catch (Exception e) {
            return "";
        }
        if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isEmpty()) return "";
        String h = uri.getHost();
        if (h == null || h.isEmpty()) return "";
        h = h.toLowerCase(Locale.ROOT);
        while (h.startsWith(".")) h = h.substring(1);
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        if (h.isEmpty() || !h.contains(".") || h.contains("..") || h.matches("[0-9.]+")) return "";
        return h;
    }

    /** A URL's site name (parsed URI host without www/m/dl or port), or "" for links that aren't a public web site. */
    static String site(String url) {
        String h = parsedHost(url);
        if (h.isEmpty()) return "";
        if (SEARCH_HOST.matcher(h).matches()) return "";
        if (h.startsWith("www.")) h = h.substring(4);
        else if (h.startsWith("m.")) h = h.substring(2);
        else if (h.startsWith("dl.")) h = h.substring(3);
        if (h.isEmpty() || !h.contains(".") || h.contains("..") || h.matches("[0-9.]+")) return "";
        if (SEARCH_HOST.matcher(h).matches()) return "";
        return h;
    }

    /** Fixed shop short-link host -> its one real shop site (explicit read_shop_page only, never auto-opened cards). */
    static String shortLinkTarget(String site) {
        if ("fkrt.in".equals(site)) return "flipkart.com";
        if ("amzn.to".equals(site) || "amzn.in".equals(site)) return "amazon.in";
        return "";
    }
}
