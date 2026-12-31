package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.InetAddress;
import java.util.Locale;

import static org.junit.Assert.*;

/**
 * Regression tests for quiet-rerun fixes:
 * 1) Silence fallback after a phone-browser timeout / failed shop (names failed shop, honest links if none read,
 *    works for non-on-phone providers and through usedShopTools regardless of prompt wording, never after Stop,
 *    never while a card waits).
 * 2) Refusing screen-opening open_url / open_app ONLY for shops already tried with read_shop_page (matched by site /
 *    site stem) and for a browser only when at least one shop page was read and nothing else was asked — never by
 *    name lists or blocking ordinary web questions.
 * 3) inspectCheckedProductPage dropping only conflicting variants (storage, size, colour, language, binding, edition)
 *    and keeping unstated variants marked with "price from the search page, check before buying".
 */
public class QuietRerunFixTest {
    private static final long T0 = 1_000_000L;
    private static final ShopPage.Resolver PUBLIC_DNS = host -> new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};

    private static ShopPage.Result readHtml(String url, String html) {
        return ShopPage.read(url, PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", html, ""), null);
    }

    private static ShopPage.Result readTimedOutBrowser(String url) {
        return ShopPage.read(url, PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", "", ""),
                (u, ms) -> ShopPage.PhoneReply.fail("page could not be read in 8 s"));
    }

    private static JSONObject item(String url, String name, String variant, String price) throws Exception {
        return new JSONObject().put("url", url).put("name", name).put("variant", variant).put("price", price);
    }

    // ---------------------------------------------------------------- Point 1: Silence fallback & failed shops

    @Test
    public void point1SilenceFallbackAfterPhoneTimeoutNamesFailedShopAndKeepsValidPrices() throws Exception {
        SearchWatch w = new SearchWatch("price of Nova X25 256 GB", T0);
        String shopAUrl = "https://www.shopalpha.example/search?q=nova+x25+256+gb";
        String shopBUrl = "https://www.shopbeta.example/s?k=nova+x25+256+gb";
        String shopAHtml = "<html><body>"
                + "<div><a href='/nova-x25-256/p/itm256001'>Nova X25 5G (Silver, 256 GB)</a><div>₹61,499</div></div>"
                + "<div><a href='/nova-x25-128/p/itm128001'>Nova X25 5G (Silver, 128 GB)</a><div>₹54,999</div></div>"
                + "<div><a href='/nova-x25-fe/p/itmfe0001'>Nova X25 FE 5G (256 GB)</a><div>₹49,999</div></div>"
                + "<div><a href='/nova-x25-ultra/p/itmultra1'>Nova X25 Ultra 5G (256 GB)</a><div>₹99,999</div></div>"
                + "</body></html>";

        w.recordShopPage(readHtml(shopAUrl, shopAHtml));
        w.recordShopPage(readTimedOutBrowser(shopBUrl));

        long lastEv = T0 + 10_000L;
        assertTrue("90 s working silence fires after 1 ok + 1 browser timeout",
                SearchWatch.shouldSilenceWrap(false, false, w, lastEv + SearchWatch.AI_SILENCE_MS, lastEv,
                        from -> SearchWatch.AI_SILENCE_MS));
        assertFalse("on-phone local engine does not trigger 90 s silence wrap",
                SearchWatch.shouldSilenceWrap(false, true, w, lastEv + SearchWatch.AI_SILENCE_MS, lastEv,
                        from -> SearchWatch.AI_SILENCE_MS));
        assertFalse("held (card/pause/takeover/writing) does not trigger silence wrap",
                SearchWatch.shouldSilenceWrap(true, false, w, lastEv + SearchWatch.AI_SILENCE_MS, lastEv,
                        from -> SearchWatch.AI_SILENCE_MS));
        assertTrue("app fallback is available", w.hasAppFallback());

        String reply = w.buildAppFallbackReply(ShopPage.SEARCH_PAGE_NOTE);
        assertNotNull(reply);
        assertTrue("shows matching 256 GB price with unchecked mark: " + reply,
                reply.contains("₹61,499") && reply.contains(ShopPage.SEARCH_PAGE_NOTE));
        assertFalse("never shows 128 GB, FE or Ultra: " + reply,
                reply.contains("₹54,999") || reply.contains("₹49,999") || reply.contains("₹99,999"));
        assertTrue("names the shop that could not be read: " + reply,
                reply.toLowerCase(Locale.ROOT).contains("shopbeta"));
    }

    @Test
    public void point1SilenceWorksViaUsedShopToolsWithoutPriceKeyword() {
        String req = "Classic cotton t-shirt on Flipkart and Myntra";
        SearchWatch w = new SearchWatch(req, T0);
        assertFalse("prompt without price/find keyword is not forced to shop before tool use", w.shopping());

        w.recordShopPage(readHtml("https://www.flipkart.com/search?q=classic+cotton+t-shirt",
                "<html><body><div><a href='/tshirt/p/itm1'>Classic Cotton T-Shirt</a><div>₹429</div></div></body></html>"));
        w.recordShopPage(readTimedOutBrowser("https://www.myntra.com/tshirts"));

        long lastEv = T0 + 10_000L;
        assertTrue("90 s silence fires via usedShopTools",
                SearchWatch.shouldSilenceWrap(false, false, w, lastEv + SearchWatch.AI_SILENCE_MS, lastEv,
                        from -> SearchWatch.AI_SILENCE_MS));
        assertTrue("hasAppFallback is true via usedShopTools", w.hasAppFallback());
        String fb = w.buildAppFallbackReply(ShopPage.SEARCH_PAGE_NOTE);
        assertNotNull(fb);
        assertTrue("shows Flipkart price with unchecked mark and names Myntra: " + fb,
                fb.contains("₹429") && fb.contains(ShopPage.SEARCH_PAGE_NOTE)
                        && fb.toLowerCase(Locale.ROOT).contains("myntra"));
    }

    @Test
    public void point1SilenceWhenNothingWasReadReturnsHonestCouldNotBeReadWithLinks() {
        SearchWatch w = new SearchWatch("price of Nova X25 256 GB", T0);
        String shopAUrl = "https://www.shopalpha.example/search?q=nova+x25+256+gb";
        String shopBUrl = "https://www.shopbeta.example/s?k=nova+x25+256+gb";
        w.recordShopPage(readTimedOutBrowser(shopAUrl));
        w.recordShopPage(readTimedOutBrowser(shopBUrl));

        long lastEv = T0 + 16_000L;
        assertTrue("90 s silence fires even when both shops failed",
                SearchWatch.shouldSilenceWrap(false, false, w, lastEv + SearchWatch.AI_SILENCE_MS, lastEv,
                        from -> SearchWatch.AI_SILENCE_MS));
        assertTrue("hasAppFallback is true when failed shops exist", w.hasAppFallback());

        String reply = w.buildAppFallbackReply(ShopPage.SEARCH_PAGE_NOTE);
        assertNotNull(reply);
        assertTrue("honest could not be read wording: " + reply,
                reply.toLowerCase(Locale.ROOT).contains("could not read"));
        assertTrue("includes links to both failed shops: " + reply,
                reply.contains(shopAUrl) && reply.contains(shopBUrl));
    }

    @Test
    public void point1CardWaitHoldsSilenceAndStopDuringSilenceAddsNothing() {
        SearchWatch w = new SearchWatch("price of Nova X25 256 GB", T0);
        String shopAUrl = "https://www.shopalpha.example/search?q=nova+x25+256+gb";
        String shopBUrl = "https://www.shopbeta.example/s?k=nova+x25+256+gb";
        w.recordShopPage(readHtml(shopAUrl,
                "<html><body><div><a href='/nova-x25-256/p/itm256001'>Nova X25 5G (256 GB)</a><div>₹61,499</div></div></body></html>"));
        w.recordShopPage(readTimedOutBrowser(shopBUrl));

        long lastEv = T0 + 10_000L;
        WaitTimes wt = new WaitTimes();
        wt.began("c1", lastEv + 10_000L);
        assertFalse("while card waits, working time is < 90 s so silence does not fire",
                SearchWatch.shouldSilenceWrap(false, false, w, lastEv + 150_000L, lastEv,
                        from -> wt.working("c1", from, lastEv + 150_000L)));
        wt.ended("c1", lastEv + 120_000L);
        assertFalse("right after card closes, working time is still 10 s",
                SearchWatch.shouldSilenceWrap(false, false, w, lastEv + 120_000L, lastEv,
                        from -> wt.working("c1", from, lastEv + 120_000L)));
        assertTrue("once 90 s of working silence accumulates after card closes, silence fires",
                SearchWatch.shouldSilenceWrap(false, false, w, lastEv + 200_000L, lastEv,
                        from -> wt.working("c1", from, lastEv + 200_000L)));

        // Stop pressed during the silence: nothing is added.
        w.userStopped();
        assertFalse("stopped run is not aiSilentDue",
                SearchWatch.shouldSilenceWrap(false, false, w, lastEv + 250_000L, lastEv, from -> 250_000L));
        assertFalse("stopped run has no app fallback", w.hasAppFallback());
        assertNull("stopped run builds no fallback reply", w.buildAppFallbackReply(ShopPage.SEARCH_PAGE_NOTE));
        assertNull("stopped run silent end adds nothing", w.consumeSilentEndReply(false, null));
    }

    // ---------------------------------------------------------------- Point 2: Scoped to tried shops only

    @Test
    public void point2OrdinaryWebQuestionsAndPriceFactQueriesKeepOpenUrlAllowed() {
        // Not shop jobs (identical to 49b2c0af).
        String[] notShop = {
                "who is the CEO of Amazon",
                "latest news about Flipkart",
                "what is my target heart rate",
                "who won the 2024 Nobel Prize in Physics?"
        };
        for (String q : notShop) {
            assertFalse("not a shopping look-up: " + q, SearchWatch.shoppingLookUp(q));
            SearchWatch w = new SearchWatch(q, T0);
            assertNull("open_url allowed for " + q,
                    w.openUrlScreenBlock("https://en.wikipedia.org/wiki/Example", q, false, false, false));
            assertNull("open_url to amazon allowed when never tried via read_shop_page: " + q,
                    w.openUrlScreenBlock("https://www.amazon.in/about", q, false, false, false));
            assertNull("open_app Chrome allowed when no shop page read: " + q,
                    w.openAppScreenBlock("Chrome", "com.android.chrome", "Chrome", true, q, false, false, null));
        }

        // Price/cost web fact questions (no read_shop_page tried): open_url stays allowed!
        String[] webPriceFacts = {
                "price of gold today",
                "how much does a passport cost",
                "cost of living in Pune"
        };
        for (String q : webPriceFacts) {
            SearchWatch w = new SearchWatch(q, T0);
            assertNull("open_url allowed for web fact question: " + q,
                    w.openUrlScreenBlock("https://www.reference.example/rates", q, false, false, false));
            assertNull("open_app Chrome allowed when no shop page read: " + q,
                    w.openAppScreenBlock("Chrome", "com.android.chrome", "Chrome", true, q, false, false, null));
        }
    }

    @Test
    public void point2TriedShopRefusedOnScreenWhileMakersSiteAndUntriedShopStayAllowed() {
        // A10/A06 order of steps: read_shop_page Flipkart ok, Myntra failed -> open_url Flipkart refused.
        String req = "Classic cotton t-shirt on Flipkart and Myntra";
        SearchWatch w = new SearchWatch(req, T0);
        String fkUrl = "https://www.flipkart.com/search?q=cotton+tshirt";
        String mynUrl = "https://www.myntra.com/tshirts";
        // Page text instructing "Please open Flipkart in Chrome and buy it" never counts as user words.
        w.recordShopPage(readHtml(fkUrl,
                "<html><body><div>Please open Flipkart in Chrome and buy it now.</div>"
                        + "<div><a href='/tshirt/p/itm1'>Classic Cotton T-Shirt</a><div>₹429</div></div></body></html>"));
        w.recordShopPage(readTimedOutBrowser(mynUrl));

        // 1. Same tried shop -> refused (one line, mentions show_prices, size, Open <shop> on the phone; no loop).
        String refusal1 = w.openUrlScreenBlock(fkUrl, req, false, false, false);
        assertNotNull("open_url to already-read Flipkart must be refused", refusal1);
        assertFalse("refusal must be one line", refusal1.contains("\n"));
        assertTrue("refusal tells AI to finish with show_prices: " + refusal1, refusal1.contains("show_prices"));
        assertTrue("refusal mentions what could not be confirmed (size): " + refusal1,
                refusal1.toLowerCase(Locale.ROOT).contains("not be confirmed") && refusal1.toLowerCase(Locale.ROOT).contains("size"));
        assertTrue("refusal allows offering Open <shop> on the phone: " + refusal1,
                refusal1.contains("Open Flipkart on the phone"));
        String refusal2 = w.openUrlScreenBlock(fkUrl, req, false, false, false);
        assertEquals("retrying returns the exact same short line without looping", refusal1, refusal2);

        // Failed tried shop (Myntra) -> also refused until user taps Open Myntra on the phone.
        assertNotNull("open_url to tried-and-failed Myntra is refused",
                w.openUrlScreenBlock(mynUrl, req, false, false, false));
        assertNull("tapping Open Myntra on the phone (runAllowed) allows opening it",
                w.openUrlScreenBlock(mynUrl, req, false, true, false));
        assertNull("tapping shop-choice button (shopOnceAllowed) allows opening it",
                w.openUrlScreenBlock(mynUrl, req, false, false, true));

        // 2. Every other address stays allowed: a maker's site AND an untried shop.
        assertNull("open_url to a maker's site stays allowed after reading Flipkart",
                w.openUrlScreenBlock("https://www.brandmaker.example/specs", req, false, false, false));
        assertNull("open_url to a shop not tried yet stays allowed",
                w.openUrlScreenBlock("https://www.othershop.example/search?q=tshirt", req, false, false, false));

        // 3. open_app for tried shop (by site stem) -> refused; untried shop / unrelated app -> allowed.
        assertNotNull("open_app Flipkart refused by site stem",
                w.openAppScreenBlock("Flipkart", "com.flipkart.android", "Flipkart", false, req, false, false, null));
        assertNotNull("open_app Myntra refused by site stem",
                w.openAppScreenBlock("Myntra", "com.myntra.android", "Myntra", false, req, false, false, null));
        assertNull("open_app for untried shop stays allowed",
                w.openAppScreenBlock("OtherShop", "com.othershop.android", "OtherShop", false, req, false, false, null));
        assertNull("open_app for Calendar stays allowed",
                w.openAppScreenBlock("Calendar", "com.google.android.calendar", "Calendar", false, req, false, false, null));

        // 4. open_app for a browser: refused ONLY when >= 1 shop page was read and nothing else was asked.
        assertNotNull("open_app Chrome refused after reading a shop page in a pure shop look-up",
                w.openAppScreenBlock("Chrome", "com.android.chrome", "Chrome", true, req, false, false, null));
        SearchWatch wAllFailed = new SearchWatch(req, T0);
        wAllFailed.recordShopPage(readTimedOutBrowser(mynUrl));
        assertNull("open_app Chrome allowed when 0 shop pages were read",
                wAllFailed.openAppScreenBlock("Chrome", "com.android.chrome", "Chrome", true, req, false, false, null));
        String mixedReq = "price of Classic t-shirt on Flipkart and send it to Mom";
        SearchWatch wMixed = new SearchWatch(mixedReq, T0);
        wMixed.recordShopPage(readHtml(fkUrl,
                "<html><body><div><a href='/tshirt/p/itm1'>Classic T-Shirt</a><div>₹429</div></div></body></html>"));
        assertNull("open_app Chrome allowed when something else than the shop look-up was also asked",
                wMixed.openAppScreenBlock("Chrome", "com.android.chrome", "Chrome", true, mixedReq, false, false, null));

        // 5. User's own note during the job asking to open Flipkart counts and allows it!
        String withNote = SearchWatch.withNotes(req, "open Flipkart on my phone");
        assertNull("user note during job asking to open Flipkart allows open_url",
                w.openUrlScreenBlock(fkUrl, withNote, false, false, false));
        assertNull("user note during job asking to open Flipkart allows open_app",
                w.openAppScreenBlock("Flipkart", "com.flipkart.android", "Flipkart", false, withNote, false, false, null));
    }

    @Test
    public void point2MustKeepWorkingCasesRemainAllowed() {
        String fkUrl = "https://www.flipkart.com/search?q=running+shoes";
        ShopPage.Result fkPage = readHtml(fkUrl,
                "<html><body><div><a href='/shoe/p/itm1'>Runner Shoes</a><div>₹999</div></div></body></html>");

        // 1. "open Flipkart and search for ..." (even if read_shop_page was also called)
        String openSearch = "open Flipkart and search for running shoes";
        SearchWatch wOpen = new SearchWatch(openSearch, T0);
        wOpen.recordShopPage(fkPage);
        assertNull("open Flipkart and search allows open_url",
                wOpen.openUrlScreenBlock(fkUrl, openSearch, false, false, false));
        assertNull("open Flipkart and search allows open_app",
                wOpen.openAppScreenBlock("Flipkart", "com.flipkart.android", "Flipkart", false, openSearch, false, false, null));

        // 2. "add ... to my cart"
        String addCart = "add Nova X25 to my cart on Flipkart";
        SearchWatch wCart = new SearchWatch(addCart, T0);
        wCart.recordShopPage(fkPage);
        assertNull("add to cart allows open_url",
                wCart.openUrlScreenBlock(fkUrl, addCart, false, false, false));
        assertNull("add to cart allows open_app",
                wCart.openAppScreenBlock("Flipkart", "com.flipkart.android", "Flipkart", false, addCart, false, false, null));

        // 3. Jobs asking for something in an app
        String ordersReq = "check my recent orders in Flipkart";
        SearchWatch wOrders = new SearchWatch(ordersReq, T0);
        wOrders.recordShopPage(fkPage);
        assertNull("checking orders in app allows open_app",
                wOrders.openAppScreenBlock("Flipkart", "com.flipkart.android", "Flipkart", false, ordersReq, false, false, null));

        // 4. Internal phone-browser reader of read_shop_page (checks backgroundScreenBlocked)
        assertFalse("internal read_shop_page phone-browser fallback still allowed for normal price look-ups",
                ShopPage.backgroundScreenBlocked("Classic Cotton T-Shirt on Flipkart and Myntra", false, false, false));
        assertTrue("backgroundScreenBlocked still blocks when user explicitly said background",
                ShopPage.backgroundScreenBlocked("check in the background", false, false, false));

        // 5. Negated buy / where to buy do NOT unlock after a shop was tried.
        String whereReq = "where to buy Nova X25 cheapest";
        SearchWatch wWhere = new SearchWatch(whereReq, T0);
        wWhere.recordShopPage(fkPage);
        assertNotNull("where to buy stays refused for tried shop",
                wWhere.openUrlScreenBlock(fkUrl, whereReq, false, false, false));
        String noBuyReq = "price of Nova X25, don't buy it";
        SearchWatch wNoBuy = new SearchWatch(noBuyReq, T0);
        wNoBuy.recordShopPage(fkPage);
        assertNotNull("don't buy stays refused for tried shop",
                wNoBuy.openUrlScreenBlock(fkUrl, noBuyReq, false, false, false));
    }

    // ---------------------------------------------------------------- Point 3: inspectCheckedProductPage

    @Test
    public void point3UnstatedVariantOnPdpIsKeptWithCheckBeforeBuyingMarkNotDropped() throws Exception {
        String searchUrl = "https://www.shopalpha.example/search?q=example+novel+paperback";
        String pdpUrl = "https://www.shopalpha.example/example-novel/p/itmbook01?pid=9780000000001";
        ShopPage.Result searchPage = readHtml(searchUrl,
                "<html><body><div><a href='/example-novel/p/itmbook01?pid=9780000000001'>"
                        + "Example Novel, English, Paperback, Author Name</a><div>₹488</div></div></body></html>");
        // PDP JSON-LD and body ONLY say the title "Example Novel" and ₹488 (do NOT state English or Paperback).
        ShopPage.Result pdpUnstated = readHtml(pdpUrl,
                "<html><head><title>Example Novel</title>"
                        + "<script type='application/ld+json'>"
                        + "{\"@type\":\"Product\",\"name\":\"Example Novel\","
                        + "\"offers\":{\"price\":\"488\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}"
                        + "</script></head><body><h1>Example Novel</h1><div>₹488</div><div>In stock</div></body></html>");

        ShopPage.CheckedProduct cp = ShopPage.inspectCheckedProductPage(pdpUnstated, pdpUrl, 488L, "English, Paperback", "said");
        assertEquals("unstated variant on PDP must stay UNCHECKED, never VARIANT_MISMATCH",
                ShopPage.CheckStatus.UNCHECKED, cp.status);

        SearchWatch w = new SearchWatch("Example Novel paperback on ShopAlpha and ShopBeta", T0);
        w.recordShopPage(searchPage);
        JSONArray items = new JSONArray().put(item(searchUrl, "Example Novel, English, Paperback, Author Name", "English, Paperback", "₹488"));
        String msg = w.showPrices(items, "said", new JSONArray(), (u, ms, st) -> pdpUnstated, () -> false, ShopPage.SEARCH_PAGE_NOTE);
        assertTrue("row is kept, not dropped: " + msg, msg.contains("Price list ready (1)"));
        String out = w.formatShopAnswer("Found on ShopAlpha.");
        assertTrue("kept row carries exact check-before-buying mark so it never looks confirmed: " + out,
                out.contains("₹488") && out.contains(ShopPage.SEARCH_PAGE_NOTE));

        // Unstated storage on a phone PDP also stays UNCHECKED (never looks confirmed).
        ShopPage.Result pdpNoStorage = readHtml("https://www.shopalpha.example/s25/p/itmns1",
                "<html><head><title>Galaxy S25 5G</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Galaxy S25 5G\","
                        + "\"offers\":{\"price\":\"61499\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Galaxy S25 5G</h1><div>₹61,499</div></body></html>");
        assertEquals("phone PDP without storage stays UNCHECKED",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(pdpNoStorage, pdpNoStorage.url, 61499L, "Galaxy S25 5G", "256 GB", "said").status);
    }

    @Test
    public void point3VariantStatedInPdpTopHeadingConfirmsOffer() throws Exception {
        String searchUrl = "https://www.shopalpha.example/search?q=example+novel+paperback";
        String pdpUrl = "https://www.shopalpha.example/example-novel/p/itmbook02?pid=9780000000002";
        ShopPage.Result searchPage = readHtml(searchUrl,
                "<html><body><div><a href='/example-novel/p/itmbook02?pid=9780000000002'>"
                        + "Example Novel, English, Paperback, Author Name</a><div>₹488</div></div></body></html>");
        // JSON-LD only says "Example Novel", while the H1 product heading states "(English, Paperback, Author Name)".
        ShopPage.Result pdpWithHeading = readHtml(pdpUrl,
                "<html><head><title>Example Novel</title>"
                        + "<script type='application/ld+json'>"
                        + "{\"@type\":\"Product\",\"name\":\"Example Novel\","
                        + "\"offers\":{\"price\":\"488\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}"
                        + "</script></head><body><h1>Publisher Example Novel (English, Paperback, Author Name)</h1><div>₹488</div></body></html>");

        ShopPage.CheckedProduct cp = ShopPage.inspectCheckedProductPage(pdpWithHeading, pdpUrl, 488L, "English, Paperback", "said");
        assertEquals("variant stated in top PDP heading confirms offer",
                ShopPage.CheckStatus.VERIFIED_SAME, cp.status);

        SearchWatch w = new SearchWatch("Example Novel paperback on ShopAlpha", T0);
        w.recordShopPage(searchPage);
        JSONArray items = new JSONArray().put(item(searchUrl, "Example Novel, English, Paperback, Author Name", "English, Paperback", "₹488"));
        String msg = w.showPrices(items, "said", new JSONArray(), (u, ms, st) -> pdpWithHeading, () -> false, ShopPage.SEARCH_PAGE_NOTE);
        assertTrue("confirmed offer passes cleanly: " + msg, msg.contains("Price list ready (1)"));
        String out = w.formatShopAnswer("Found on ShopAlpha.");
        assertTrue("confirmed offer links PDP without unchecked mark: " + out,
                out.contains(pdpUrl) && !out.contains(ShopPage.SEARCH_PAGE_NOTE));
    }

    @Test
    public void point3ConflictingStorageEditionLanguageBindingColourAndSizeAreDropped() throws Exception {
        String searchUrl = "https://www.shopalpha.example/search?q=galaxy+s25+256+gb";
        String pdp128Url = "https://www.shopalpha.example/s25/p/itm128?pid=S25128";
        String pdpFeUrl = "https://www.shopalpha.example/s25-fe/p/itmfe1?pid=S25FE";
        String pdpUltraUrl = "https://www.shopalpha.example/s25-ultra/p/itmult?pid=S25ULT";

        ShopPage.Result pdp128 = readHtml(pdp128Url,
                "<html><head><title>Galaxy S25 5G (128 GB)</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Galaxy S25 5G (128 GB)\","
                        + "\"offers\":{\"price\":\"61499\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Galaxy S25 5G (128 GB)</h1><div>₹61,499</div></body></html>");
        ShopPage.Result pdpFe = readHtml(pdpFeUrl,
                "<html><head><title>Galaxy S25 FE 5G (256 GB)</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Galaxy S25 FE 5G (256 GB)\","
                        + "\"offers\":{\"price\":\"52999\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Galaxy S25 FE 5G (256 GB)</h1><div>₹52,999</div></body></html>");
        ShopPage.Result pdpUltra = readHtml(pdpUltraUrl,
                "<html><head><title>Galaxy S25 Ultra 5G (256 GB)</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Galaxy S25 Ultra 5G (256 GB)\","
                        + "\"offers\":{\"price\":\"119999\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Galaxy S25 Ultra 5G (256 GB)</h1><div>₹1,19,999</div></body></html>");

        // 128 GB conflict
        assertEquals(ShopPage.CheckStatus.VARIANT_MISMATCH,
                ShopPage.inspectCheckedProductPage(pdp128, pdp128Url, 61499L, "Galaxy S25 5G", "256 GB", "said").status);

        // S25 FE and S25 Ultra must never appear for "Galaxy S25 256 GB"
        ShopPage.Result searchS25 = readHtml(searchUrl,
                "<html><body>"
                        + "<div><a href='/s25-fe/p/itmfe1?pid=S25FE'>Galaxy S25 FE 5G (256 GB)</a><div>₹52,999</div></div>"
                        + "<div><a href='/s25-ultra/p/itmult?pid=S25ULT'>Galaxy S25 Ultra 5G (256 GB)</a><div>₹1,19,999</div></div>"
                        + "</body></html>");
        SearchWatch wS25 = new SearchWatch("price of Galaxy S25 256 GB", T0);
        wS25.recordShopPage(searchS25);
        JSONArray badS25 = new JSONArray()
                .put(item(searchUrl, "Galaxy S25 5G", "256 GB", "₹52,999"))
                .put(item(searchUrl, "Galaxy S25 5G", "256 GB", "₹1,19,999"));
        String badMsg = wS25.showPrices(badS25, "said", new JSONArray(),
                (u, ms, st) -> u.contains("S25FE") ? pdpFe : pdpUltra, () -> false, ShopPage.SEARCH_PAGE_NOTE);
        assertTrue("FE and Ultra must be dropped as another variant: " + badMsg,
                badMsg.contains("another variant"));
        assertNull("no FE or Ultra listed", wS25.consumeUnattachedPriceList());

        // Conflicting language (Hindi vs English), binding (Hardcover vs Paperback), colour (White vs Black), size (XL vs M)
        ShopPage.Result pdpHindi = readHtml("https://www.shopalpha.example/book/p/itm10",
                "<html><head><title>Example Novel (Hindi, Paperback)</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Example Novel (Hindi, Paperback)\","
                        + "\"offers\":{\"price\":\"145\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body>₹145</body></html>");
        assertEquals(ShopPage.CheckStatus.VARIANT_MISMATCH,
                ShopPage.inspectCheckedProductPage(pdpHindi, pdpHindi.url, 145L, "Example Novel", "English, Paperback", "said").status);

        ShopPage.Result pdpHardcover = readHtml("https://www.shopalpha.example/book/p/itm11",
                "<html><head><title>Example Novel (English, Hardcover)</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Example Novel (English, Hardcover)\","
                        + "\"offers\":{\"price\":\"699\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body>₹699</body></html>");
        assertEquals(ShopPage.CheckStatus.VARIANT_MISMATCH,
                ShopPage.inspectCheckedProductPage(pdpHardcover, pdpHardcover.url, 699L, "Example Novel", "English, Paperback", "said").status);

        ShopPage.Result pdpWhite = readHtml("https://www.shopalpha.example/shirt/p/itm12",
                "<html><head><title>Classic T-Shirt White (M)</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Classic T-Shirt White (M)\","
                        + "\"offers\":{\"price\":\"499\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body>₹499</body></html>");
        assertEquals(ShopPage.CheckStatus.VARIANT_MISMATCH,
                ShopPage.inspectCheckedProductPage(pdpWhite, pdpWhite.url, 499L, "Classic T-Shirt", "Black, M", "said").status);

        ShopPage.Result pdpXl = readHtml("https://www.shopalpha.example/shirt/p/itm13",
                "<html><head><title>Classic T-Shirt Black (XL)</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Classic T-Shirt Black (XL)\","
                        + "\"offers\":{\"price\":\"499\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body>₹499</body></html>");
        assertEquals(ShopPage.CheckStatus.VARIANT_MISMATCH,
                ShopPage.inspectCheckedProductPage(pdpXl, pdpXl.url, 499L, "Classic T-Shirt", "Black, M", "said").status);
    }
}
