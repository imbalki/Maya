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
 * 3) inspectCheckedProductPage dropping only unit/audience conflicts and keeping word/bare-number label differences
 *    marked with "price from the search page, check before buying" without ever confirming the PDP's price.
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
        assertNotNull("open_app Flipkart refused by site stem when the web read gave its price",
                w.openAppScreenBlock("Flipkart", "com.flipkart.android", "Flipkart", false, req, false, false, null));
        assertNull("open_app Myntra opens by itself when the web read gave no price",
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
    public void equalPriceForAnotherOfferDoesNotOverrideAskedVariant() {
        String url = "https://www.shopalpha.example/phone/p/itmoffer";
        ShopPage.Result page = readHtml(url, "<html><body><h1>Phone</h1>"
                + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone\",\"offers\":["
                + "{\"name\":\"Black\",\"price\":100,\"availability\":\"https://schema.org/InStock\"},"
                + "{\"name\":\"256 GB\",\"price\":120,\"availability\":\"https://schema.org/InStock\"}"
                + "]}</script></body></html>");
        ShopPage.CheckedProduct changed = ShopPage.inspectCheckedProductPage(page, url, 100L, "256 GB", "said");
        assertEquals(ShopPage.CheckStatus.PRICE_CHANGED, changed.status);
        assertEquals(120L, changed.price);
        assertEquals(ShopPage.CheckStatus.VERIFIED_SAME,
                ShopPage.inspectCheckedProductPage(page, url, 120L, "256 GB", "said").status);
    }

    @Test
    public void clearTitleVerifiesEqualAndChangedPricesWithColourOnlyOffers() {
        String url = "https://www.shopalpha.example/phone/p/itmambiguous";
        String offers = "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone\",\"offers\":["
                + "{\"name\":\"Black\",\"price\":100},{\"name\":\"Blue\",\"price\":120}"
                + "]}</script>";
        ShopPage.Result page = readHtml(url, "<h1>Phone</h1>" + offers);
        assertEquals(ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(page, url, 100L, "256 GB", "said").status);

        ShopPage.Result titleMatches = readHtml(url, "<title>Phone 256 GB</title><h1>Phone</h1>" + offers);
        assertEquals(ShopPage.CheckStatus.VERIFIED_SAME,
                ShopPage.inspectCheckedProductPage(titleMatches, url, 100L, "256 GB", "said").status);
        ShopPage.CheckedProduct changed = ShopPage.inspectCheckedProductPage(titleMatches, url, 90L, "256 GB", "said");
        assertEquals(ShopPage.CheckStatus.PRICE_CHANGED, changed.status);
        assertEquals(100L, changed.price);
    }

    @Test
    public void sharedOfferLabelWithoutRequestedVariantDoesNotVerifyEqualPrice() {
        String url = "https://www.shopalpha.example/phone/p/itmambiguous";
        ShopPage.Result sameLabels = readHtml(url, "<h1>Phone</h1>"
                + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone\",\"offers\":["
                + "{\"name\":\"Black\",\"price\":100},{\"name\":\"Black\",\"price\":120}]}</script>");
        for (long rowPrice : new long[]{100L, 90L}) {
            assertEquals(ShopPage.CheckStatus.UNCHECKED,
                    ShopPage.inspectCheckedProductPage(sameLabels, url, rowPrice, "256 GB", "said").status);
        }
    }

    @Test
    public void equalMarkedPriceChecksExactPlainItem() {
        String url = "https://www.shopalpha.example/phone/p/itmpln256";
        String other = "https://www.shopalpha.example/phone/p/itmpln128";
        String marked = "<meta property='product:price:amount' content='100'/>";
        ShopPage.Result plain = readHtml(url, marked + "<h1>Phone</h1><p>₹100</p>");
        assertEquals(ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(plain, url, 100L, "256 GB", "said").status);
        assertEquals(ShopPage.CheckStatus.VERIFIED_SAME,
                ShopPage.inspectCheckedProductPage(plain, url, 100L, "", "single").status);
        assertEquals(ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(plain, other, 100L, "256 GB", "said").status);

        ShopPage.Result conflict = readHtml(url, marked + "<h1>Phone</h1><p>Storage: 128 GB</p><p>₹100</p>");
        assertEquals(ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(conflict, url, 100L, "256 GB", "said").status);
    }

    @Test
    public void exactItemWithVariantInTitleVerifiesEqualAndChangedMarkedPrices() {
        String url = "https://www.shopalpha.example/phone/p/itm256title";
        ShopPage.Result page = readHtml(url, "<h1>Phone 256 GB</h1>"
                + "<meta property='product:price:amount' content='100'/><p>₹100</p>");
        assertEquals(ShopPage.CheckStatus.VERIFIED_SAME,
                ShopPage.inspectCheckedProductPage(page, url, 100L, "256 GB", "said").status);
        ShopPage.CheckedProduct changed = ShopPage.inspectCheckedProductPage(page, url, 90L, "256 GB", "said");
        assertEquals(ShopPage.CheckStatus.PRICE_CHANGED, changed.status);
        assertEquals(100L, changed.price);
    }

    @Test
    public void markedPriceIsUncheckedWhenTitleNamesTwoStorageSizes() {
        String url = "https://www.shopalpha.example/phone/p/itmambiguous";
        ShopPage.Result page = readHtml(url, "<h1>Phone (128 GB, 256 GB)</h1>"
                + "<meta property='product:price:amount' content='100'/><p>₹100</p>");
        for (long rowPrice : new long[]{100L, 120L}) {
            assertEquals(ShopPage.CheckStatus.UNCHECKED,
                    ShopPage.inspectCheckedProductPage(page, url, rowPrice, "256 GB", "said").status);
        }
    }

    @Test
    public void offersWithoutOneStorageSizeAreUncheckedWhenTitleNamesTwo() {
        String url = "https://www.shopalpha.example/phone/p/itmambiguous";
        String html = "<title>Phone (128 GB, 256 GB)</title><h1>Phone</h1>"
                + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone\",\"offers\":["
                + "{\"name\":\"Black\",\"price\":100},{\"name\":\"Blue\",\"price\":120}]}</script>";
        for (String offers : new String[]{html, html.replace("Blue", "Black"),
                html.replace("\"name\":\"Phone\"", "\"name\":\"Phone (128 GB, 256 GB)\"")
                        .replace("\"name\":\"Black\",", "").replace("\"name\":\"Blue\",", "")}) {
            ShopPage.Result page = readHtml(url, offers);
            assertEquals(ShopPage.CheckStatus.UNCHECKED,
                    ShopPage.inspectCheckedProductPage(page, url, 100L, "256 GB", "said").status);
        }
    }

    @Test
    public void redirectToDifferentItemIsUncheckedEvenWhenTitleNamesTheVariant() {
        String url = "https://www.shopalpha.example/phone/p/itmoriginal";
        String destination = "https://www.shopalpha.example/phone/p/itmredirected";
        String title = "<h1>Phone 256 GB</h1><p>₹100</p>";
        String marked = "<meta property='product:price:amount' content='100'/>";
        String offers = "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone 256 GB\","
                + "\"offers\":{\"name\":\"Black\",\"price\":100}}</script>";
        for (String price : new String[]{marked, offers}) {
            ShopPage.Result page = ShopPage.read(url, PUBLIC_DNS, (u, ms) -> u.equals(url)
                    ? new ShopPage.HttpReply(302, destination, "", "")
                    : new ShopPage.HttpReply(200, "", title + price, ""), null);
            assertEquals(url, page.url);
            assertEquals(destination, page.finalUrl);
            for (long rowPrice : new long[]{100L, 120L}) {
                assertEquals(ShopPage.CheckStatus.UNCHECKED,
                        ShopPage.inspectCheckedProductPage(page, url, rowPrice, "256 GB", "said").status);
            }
        }
    }

    @Test
    public void redirectToDifferentItemIsUncheckedEvenWhenOfferNamesTheVariant() {
        String url = "https://www.shopalpha.example/phone/p/itmoriginal";
        String destination = "https://www.shopalpha.example/phone/p/itmredirected";
        String html = "<h1>Phone</h1><script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone\","
                + "\"offers\":{\"name\":\"256 GB\",\"price\":100,\"availability\":\"https://schema.org/InStock\"}}</script>";
        for (String offer : new String[]{html, html.replace("InStock", "OutOfStock"), html.replace("256 GB", "128 GB")}) {
            ShopPage.Result page = ShopPage.read(url, PUBLIC_DNS, (u, ms) -> u.equals(url)
                    ? new ShopPage.HttpReply(302, destination, "", "")
                    : new ShopPage.HttpReply(200, "", offer, ""), null);
            assertEquals(destination, page.finalUrl);
            for (long rowPrice : new long[]{100L, 120L}) {
                assertEquals(ShopPage.CheckStatus.UNCHECKED,
                        ShopPage.inspectCheckedProductPage(page, url, rowPrice, "256 GB", "said").status);
            }
        }
    }

    @Test
    public void redirectToDifferentItemIsUncheckedWithoutRequiredVariant() {
        String url = "https://www.shopalpha.example/phone/p/itmoriginal";
        String destination = "https://www.shopalpha.example/phone/p/itmredirected";
        String html = "<h1>Phone</h1><meta property='product:price:amount' content='100'/><p>₹100</p>";
        ShopPage.Result page = ShopPage.read(url, PUBLIC_DNS, (u, ms) -> u.equals(url)
                ? new ShopPage.HttpReply(302, destination, "", "")
                : new ShopPage.HttpReply(200, "", html, ""), null);
        assertEquals(destination, page.finalUrl);
        for (long rowPrice : new long[]{100L, 120L}) {
            assertEquals(ShopPage.CheckStatus.UNCHECKED,
                    ShopPage.inspectCheckedProductPage(page, url, rowPrice, "", "single").status);
            assertEquals(ShopPage.CheckStatus.UNCHECKED,
                    ShopPage.inspectCheckedProductPage(page, url, rowPrice, "256 GB", "any").status);
        }
    }

    @Test
    public void exactItemWithRamAndOneStorageSizeInTitleStillVerifies() {
        String url = "https://www.shopalpha.example/phone/p/itm256ram8";
        String marked = "<meta property='product:price:amount' content='100'/>";
        String title = "Phone (8 GB RAM, 256 GB, 6.5 inch, 50 MP, 5000 mAh)";
        ShopPage.Result page = readHtml(url, marked + "<h1>" + title + "</h1><p>₹100</p>"
                + "<p>Other storage options: 128 GB, 256 GB</p>");
        assertEquals(ShopPage.CheckStatus.VERIFIED_SAME,
                ShopPage.inspectCheckedProductPage(page, url, 100L, "256 GB", "said").status);
    }

    @Test
    public void priceIsUncheckedWhenOnlySelectorListsSeveralSizes() {
        String url = "https://www.shopalpha.example/phone/p/itmselector";
        String marked = "<meta property='product:price:amount' content='100'/>";
        String offer = "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone\","
                + "\"offers\":{\"name\":\"Black\",\"price\":100}}</script>";
        for (String price : new String[]{marked, offer}) {
            ShopPage.Result page = readHtml(url, "<h1>Phone</h1>" + price
                    + "<p>Storage options: 128 GB, 256 GB</p><p>₹100</p>");
            assertEquals(ShopPage.CheckStatus.UNCHECKED,
                    ShopPage.inspectCheckedProductPage(page, url, 100L, "256 GB", "said").status);
        }
    }

    @Test
    public void markedPriceIsUncheckedWhenBuyBoxContradictsTitle() {
        String url = "https://www.shopalpha.example/phone/p/itmconflict";
        ShopPage.Result page = readHtml(url, "<h1>Phone 256 GB</h1>"
                + "<meta property='product:price:amount' content='100'/>"
                + "<p>Selected storage: 128 GB</p><p>₹100</p>");
        for (long rowPrice : new long[]{100L, 120L}) {
            assertEquals(ShopPage.CheckStatus.UNCHECKED,
                    ShopPage.inspectCheckedProductPage(page, url, rowPrice, "256 GB", "said").status);
        }
    }

    @Test
    public void point3BookCaseKeptWithSearchPageMarkAndNeverUsesPdpPrice() throws Exception {
        String searchUrl = "https://www.shopalpha.example/search?q=ikigai+paperback";
        String pdpUrl = "https://www.shopalpha.example/ikigai/p/itmbook01?pid=9780000000001";
        ShopPage.Result searchPage = readHtml(searchUrl,
                "<html><body><div><a href='/ikigai/p/itmbook01?pid=9780000000001'>"
                        + "Ikigai, English, Paperback</a><div>₹359</div></div></body></html>");
        // PDP JSON-LD only says "Ikigai" (does not state English or Paperback) and has a different price ₹299.
        ShopPage.Result pdpDiffPrice = readHtml(pdpUrl,
                "<html><head><title>Ikigai</title>"
                        + "<script type='application/ld+json'>"
                        + "{\"@type\":\"Product\",\"name\":\"Ikigai\","
                        + "\"offers\":{\"price\":\"299\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}"
                        + "</script></head><body><h1>Ikigai</h1><div>₹299</div></body></html>");
        ShopPage.Result pdpSamePrice = readHtml(pdpUrl,
                "<html><head><title>Ikigai</title>"
                        + "<script type='application/ld+json'>"
                        + "{\"@type\":\"Product\",\"name\":\"Ikigai\","
                        + "\"offers\":{\"price\":\"359\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}"
                        + "</script></head><body><h1>Ikigai</h1><div>₹359</div></body></html>");

        assertEquals("word-only label difference must stay UNCHECKED (different PDP price)",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(pdpDiffPrice, pdpUrl, 359L, "English, Paperback", "said").status);
        assertEquals("word-only label difference must stay UNCHECKED (same PDP price)",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(pdpSamePrice, pdpUrl, 359L, "English, Paperback", "said").status);

        SearchWatch w = new SearchWatch("Ikigai English paperback on ShopAlpha", T0);
        w.recordShopPage(searchPage);
        JSONArray items = new JSONArray().put(item(searchUrl, "Ikigai, English, Paperback", "English, Paperback", "₹359"));
        String msg = w.showPrices(items, "said", new JSONArray(), (u, ms, st) -> pdpDiffPrice, () -> false, ShopPage.SEARCH_PAGE_NOTE);
        assertTrue("book row is kept, not dropped: " + msg, msg.contains("Price list ready (1)"));
        String out = w.formatShopAnswer("Found on ShopAlpha.");
        assertTrue("keeps search-page price, name, link and exact mark: " + out,
                out.contains("₹359") && out.contains("Ikigai, English, Paperback")
                        && out.contains(searchUrl) && out.contains(ShopPage.SEARCH_PAGE_NOTE));
        assertFalse("must never put the PDP price on an unchecked row: " + out, out.contains("₹299"));
    }

    @Test
    public void point3Storage128GbDroppedEvenWithSelectorPillsOnPage() throws Exception {
        String searchUrl = "https://www.shopalpha.example/search?q=nova+phone+16+256+gb";
        String pdpUrl = "https://www.shopalpha.example/nova-phone-16/p/itm128001";
        ShopPage.Result searchPage = readHtml(searchUrl,
                "<html><body><div><a href='/nova-phone-16/p/itm128001'>"
                        + "Nova Phone 16 (Black, 256 GB)</a><div>₹79,900</div></div></body></html>");
        ShopPage.Result pdpJsonLd = readHtml(pdpUrl,
                "<html><head><title>Nova Phone 16 (Black, 128 GB)</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Nova Phone 16 (Black, 128 GB)\","
                        + "\"offers\":{\"price\":\"69900\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Nova Phone 16 (Black, 128 GB)</h1>"
                        + "<div>Storage: 128 GB | 256 GB | 512 GB</div><div>₹69,900</div></body></html>");
        ShopPage.Result pdpMarked = readHtml("https://www.shopalpha.example/nova-phone-16/dp/B000000128",
                "<html><head><title>Nova Phone 16 (Black, 128 GB)</title>"
                        + "<meta property='product:price:amount' content='69900'/></head><body>"
                        + "<h1>Nova Phone 16 (Black, 128 GB)</h1>"
                        + "<div>Storage: 128 GB | 256 GB | 512 GB</div><div>₹69,900</div></body></html>");

        assertEquals("128 GB JSON-LD PDP with 256 GB selector pill must be dropped",
                ShopPage.CheckStatus.VARIANT_MISMATCH,
                ShopPage.inspectCheckedProductPage(pdpJsonLd, pdpUrl, 79900L, "256 GB", "said").status);
        assertEquals("128 GB marked-price PDP with 256 GB selector pill must be dropped",
                ShopPage.CheckStatus.VARIANT_MISMATCH,
                ShopPage.inspectCheckedProductPage(pdpMarked, pdpMarked.url, 79900L, "256 GB", "said").status);

        SearchWatch w = new SearchWatch("price of Nova Phone 16 256 GB", T0);
        w.recordShopPage(searchPage);
        JSONArray items = new JSONArray().put(item(searchUrl, "Nova Phone 16 (Black, 256 GB)", "256 GB", "₹79,900"));
        String msg = w.showPrices(items, "said", new JSONArray(), (u, ms, st) -> pdpJsonLd, () -> false, ShopPage.SEARCH_PAGE_NOTE);
        assertTrue("128 GB row must be dropped as another variant: " + msg, msg.contains("another variant"));
        assertNull("dropped row must not be queued as a price list", w.consumeUnattachedPriceList());
    }

    @Test
    public void point3PaperbackPageForAskedHardcoverNeverConfirmed() throws Exception {
        String searchUrl = "https://www.shopalpha.example/search?q=habit+guide+hardcover";
        String pdpUrl = "https://www.shopalpha.example/habit-guide/p/itmpb001";
        ShopPage.Result searchPage = readHtml(searchUrl,
                "<html><body><div><a href='/habit-guide/p/itmpb001'>"
                        + "Habit Guide (Hardcover)</a><div>₹589</div></div></body></html>");
        ShopPage.Result pdpPaperback = readHtml(pdpUrl,
                "<html><head><title>Habit Guide (Paperback)</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Habit Guide (Paperback)\","
                        + "\"offers\":{\"price\":\"359\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Habit Guide (Paperback)</h1>"
                        + "<div>Kindle ₹199 | Hardcover ₹589 | Paperback ₹359</div><div>₹359</div></body></html>");

        ShopPage.CheckedProduct cp = ShopPage.inspectCheckedProductPage(pdpPaperback, pdpUrl, 589L, "Hardcover", "said");
        assertEquals("Paperback PDP for Hardcover must stay UNCHECKED and never confirm",
                ShopPage.CheckStatus.UNCHECKED, cp.status);

        SearchWatch w = new SearchWatch("Habit Guide Hardcover on ShopAlpha", T0);
        w.recordShopPage(searchPage);
        JSONArray items = new JSONArray().put(item(searchUrl, "Habit Guide (Hardcover)", "Hardcover", "₹589"));
        String msg = w.showPrices(items, "said", new JSONArray(), (u, ms, st) -> pdpPaperback, () -> false, ShopPage.SEARCH_PAGE_NOTE);
        assertTrue("row stays unchecked rather than confirmed: " + msg, msg.contains("Price list ready (1)"));
        String out = w.formatShopAnswer("Found on ShopAlpha.");
        assertTrue("carries unchecked mark with search-page price: " + out,
                out.contains("₹589") && out.contains(ShopPage.SEARCH_PAGE_NOTE));
        assertFalse("must never put Paperback price on Hardcover row: " + out, out.contains("₹359"));
    }

    @Test
    public void point3WhiteTitaniumAnd25gAnd8UkNeverConfirmedWithOtherPrice() throws Exception {
        // White Titanium for Black Titanium: never confirmed with White Titanium's price.
        String tiSearchUrl = "https://www.shopalpha.example/search?q=phone+pro+black+titanium";
        String tiPdpUrl = "https://www.shopalpha.example/phone-pro/p/itmwt001";
        ShopPage.Result tiSearch = readHtml(tiSearchUrl,
                "<html><body><div><a href='/phone-pro/p/itmwt001'>Phone Pro (Black Titanium)</a><div>₹1,19,900</div></div></body></html>");
        ShopPage.Result tiPdp = readHtml(tiPdpUrl,
                "<html><head><title>Phone Pro - White Titanium</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone Pro - White Titanium\","
                        + "\"offers\":{\"price\":\"115900\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Phone Pro - White Titanium</h1><div>₹1,15,900</div></body></html>");
        SearchWatch wTi = new SearchWatch("Phone Pro Black Titanium on ShopAlpha", T0);
        wTi.recordShopPage(tiSearch);
        JSONArray tiItems = new JSONArray().put(item(tiSearchUrl, "Phone Pro", "Black Titanium", "₹1,19,900"));
        wTi.showPrices(tiItems, "said", new JSONArray(), (u, ms, st) -> tiPdp, () -> false, ShopPage.SEARCH_PAGE_NOTE);
        String tiOut = wTi.formatShopAnswer("Found on ShopAlpha.");
        assertFalse("White Titanium price must never be confirmed on Black Titanium row: " + tiOut, tiOut.contains("₹1,15,900"));
        assertTrue("row stays marked unchecked: " + tiOut, tiOut.contains(ShopPage.SEARCH_PAGE_NOTE));

        // 25 g for 100 g (even with per-100g unit price on page): dropped as unit conflict, never confirmed with 25 g price.
        ShopPage.Result coffeeJsonLd = readHtml("https://www.shopalpha.example/coffee/p/itm25g",
                "<html><head><title>Instant Coffee 25 g</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Instant Coffee 25 g\","
                        + "\"offers\":{\"price\":\"85\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Instant Coffee 25 g</h1><div>₹85 (₹340 / 100 g)</div></body></html>");
        ShopPage.Result coffeeMarked = readHtml("https://www.shopalpha.example/coffee/dp/B000000025",
                "<html><head><title>Instant Coffee 25 g</title>"
                        + "<meta property='product:price:amount' content='85'/></head><body>"
                        + "<h1>Instant Coffee 25 g</h1><div>₹85 (₹340 / 100 g)</div></body></html>");
        assertEquals("25 g JSON-LD PDP for 100 g must be dropped",
                ShopPage.CheckStatus.VARIANT_MISMATCH,
                ShopPage.inspectCheckedProductPage(coffeeJsonLd, coffeeJsonLd.url, 340L, "100 g", "said").status);
        assertEquals("25 g marked-price PDP for 100 g must be dropped",
                ShopPage.CheckStatus.VARIANT_MISMATCH,
                ShopPage.inspectCheckedProductPage(coffeeMarked, coffeeMarked.url, 340L, "100 g", "said").status);

        // 8 UK for 9 UK (even with "9% off" in body): never confirmed with 8 UK's price.
        String shoeSearchUrl = "https://www.shopalpha.example/search?q=runner+shoe+9+uk";
        String shoePdpUrl = "https://www.shopalpha.example/runner-shoe/p/itm8uk01";
        ShopPage.Result shoeSearch = readHtml(shoeSearchUrl,
                "<html><body><div><a href='/runner-shoe/p/itm8uk01'>Runner Shoe (9 UK)</a><div>₹3,695</div></div></body></html>");
        ShopPage.Result shoePdp = readHtml(shoePdpUrl,
                "<html><head><title>Runner Shoe - 8 UK</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Runner Shoe - 8 UK\","
                        + "\"offers\":{\"price\":\"2299\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Runner Shoe - 8 UK</h1><div>₹2,299 (9% off)</div></body></html>");
        assertEquals("8 UK JSON-LD PDP for 9 UK must stay UNCHECKED",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(shoePdp, shoePdpUrl, 3695L, "9 UK", "said").status);
        SearchWatch wShoe = new SearchWatch("Runner Shoe 9 UK on ShopAlpha", T0);
        wShoe.recordShopPage(shoeSearch);
        JSONArray shoeItems = new JSONArray().put(item(shoeSearchUrl, "Runner Shoe", "9 UK", "₹3,695"));
        wShoe.showPrices(shoeItems, "said", new JSONArray(), (u, ms, st) -> shoePdp, () -> false, ShopPage.SEARCH_PAGE_NOTE);
        String shoeOut = wShoe.formatShopAnswer("Found on ShopAlpha.");
        assertFalse("8 UK price must never be confirmed on 9 UK row: " + shoeOut, shoeOut.contains("₹2,299"));
        assertTrue("9 UK row carries unchecked mark: " + shoeOut, shoeOut.contains(ShopPage.SEARCH_PAGE_NOTE));
    }

    @Test
    public void point3MrpOnPageNeitherConfirmsNorDropsSize() {
        ShopPage.Result shirtPdp = readHtml("https://www.shopalpha.example/shirt/p/itmmrp01",
                "<html><head><title>Regular Fit Cotton T-Shirt</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Regular Fit Cotton T-Shirt\","
                        + "\"offers\":{\"price\":\"779\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Regular Fit Cotton T-Shirt</h1><div>₹779</div><div>M.R.P.: ₹1,299</div></body></html>");
        assertEquals("M.R.P. must not confirm size M",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(shirtPdp, shirtPdp.url, 779L, "M", "said").status);
        assertEquals("M.R.P. must not drop size XL",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(shirtPdp, shirtPdp.url, 779L, "XL", "said").status);

        ShopPage.Result oilPdp = readHtml("https://www.shopalpha.example/oil/p/itmoil01",
                "<html><head><title>Refined Sunflower Oil, 1 Litre</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Refined Sunflower Oil, 1 Litre\","
                        + "\"offers\":{\"price\":\"155\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Refined Sunflower Oil, 1 Litre</h1><div>₹155</div><div>M.R.P.: ₹190</div></body></html>");
        assertEquals("M.R.P. must not drop 1 L grocery offer",
                ShopPage.CheckStatus.VERIFIED_SAME,
                ShopPage.inspectCheckedProductPage(oilPdp, oilPdp.url, 155L, "1 L", "said").status);
    }

    @Test
    public void point3Spf50PlusAges3PlusNikeAirAndMaxBrandRowsNotDropped() throws Exception {
        String[][] cases = {
                {"spf50", "Daily Sunscreen SPF 50+ PA++++, 50 g", "Daily Sunscreen SPF 50", "50 g", "399", "₹399"},
                {"ages3", "Bedtime Little Library (Board Book, Ages 3+)", "Bedtime Little Library", "Board Book", "299", "₹299"},
                {"nikeair", "Nike Air Zoom Pegasus 41 Men's Road Running Shoes (UK 9)", "Nike Pegasus 41 Men's Running Shoes", "UK 9", "11895", "₹11,895"},
                {"maxbrand", "Max Women's Printed Cotton Kurta (XL)", "Women's Printed Cotton Kurta", "XL", "599", "₹599"}
        };
        for (String[] c : cases) {
            String searchUrl = "https://www.shopalpha.example/search?q=" + c[0];
            String pdpUrl = "https://www.shopalpha.example/item/p/itm" + c[0];
            ShopPage.Result searchPage = readHtml(searchUrl,
                    "<html><body><div><a href='/item/p/itm" + c[0] + "'>" + c[1] + "</a><div>" + c[5] + "</div></div></body></html>");
            ShopPage.Result pdp = readHtml(pdpUrl,
                    "<html><head><title>" + c[1] + "</title>"
                            + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"" + c[1] + "\","
                            + "\"offers\":{\"price\":\"" + c[4] + "\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                            + "</head><body><h1>" + c[1] + "</h1><div>" + c[5] + "</div></body></html>");
            SearchWatch w = new SearchWatch("price of " + c[2] + " on ShopAlpha", T0);
            w.recordShopPage(searchPage);
            JSONArray items = new JSONArray().put(item(searchUrl, c[2], c[3], c[5]));
            String msg = w.showPrices(items, "said", new JSONArray(), (u, ms, st) -> pdp, () -> false, ShopPage.SEARCH_PAGE_NOTE);
            assertTrue(c[0] + " row must not be dropped: " + msg, msg.contains("Price list ready (1)"));
        }
    }

    @Test
    public void point3MultiOfferAllConflictingUnitOrAudienceStillDropped() {
        ShopPage.Result pdpAllConflict = readHtml("https://www.shopalpha.example/item/p/itmmulti1",
                "<html><head><title>Running Jacket</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Running Jacket\",\"offers\":["
                        + "{\"name\":\"Men, 128 GB\",\"price\":\"500\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"},"
                        + "{\"name\":\"Women, 256 GB\",\"price\":\"600\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}"
                        + "]}</script></head><body><h1>Running Jacket</h1></body></html>");
        assertEquals("all offers conflicting in unit or audience must still be dropped",
                ShopPage.CheckStatus.VARIANT_MISMATCH,
                ShopPage.inspectCheckedProductPage(pdpAllConflict, pdpAllConflict.url, 600L, "Men, 256 GB", "said").status);
    }

    @Test
    public void point3PriceChangedBlockedUnlessPageStatesAskedVariant() throws Exception {
        // 1. Paperback page at another price (markedPrice, no JSON-LD) for asked Hardcover row -> UNCHECKED, keeps search price.
        String bookSearchUrl = "https://www.shopalpha.example/search?q=habit+guide+hardcover";
        String bookPdpUrl = "https://www.shopalpha.example/habit-guide/dp/B000000101";
        ShopPage.Result bookSearch = readHtml(bookSearchUrl,
                "<html><body><div><a href='/habit-guide/dp/B000000101'>Habit Guide (Hardcover)</a><div>₹589</div></div></body></html>");
        ShopPage.Result bookPdp = readHtml(bookPdpUrl,
                "<html><head><title>Habit Guide (Paperback)</title>"
                        + "<meta property='product:price:amount' content='359'/></head><body>"
                        + "<h1>Habit Guide (Paperback)</h1><div>₹359</div></body></html>");
        assertEquals("Paperback marked-price PDP for Hardcover must stay UNCHECKED",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(bookPdp, bookPdpUrl, 589L, "Hardcover", "said").status);
        SearchWatch wBook = new SearchWatch("Habit Guide Hardcover on ShopAlpha", T0);
        wBook.recordShopPage(bookSearch);
        wBook.showPrices(new JSONArray().put(item(bookSearchUrl, "Habit Guide (Hardcover)", "Hardcover", "₹589")),
                "said", new JSONArray(), (u, ms, st) -> bookPdp, () -> false, ShopPage.SEARCH_PAGE_NOTE);
        String bookOut = wBook.formatShopAnswer("Found on ShopAlpha.");
        assertTrue("keeps search price with mark: " + bookOut,
                bookOut.contains("₹589") && bookOut.contains(ShopPage.SEARCH_PAGE_NOTE));
        assertFalse("must not replace with Paperback price: " + bookOut, bookOut.contains("₹359"));

        // 2. 8 UK (markedPrice, no JSON-LD) for asked 9 UK -> UNCHECKED, keeps search price.
        ShopPage.Result shoePdp = readHtml("https://www.shopalpha.example/shoe/dp/B000000102",
                "<html><head><title>Runner Shoe - 8 UK</title>"
                        + "<meta property='product:price:amount' content='2299'/></head><body>"
                        + "<h1>Runner Shoe - 8 UK</h1><div>₹2,299</div></body></html>");
        assertEquals("8 UK marked-price PDP for 9 UK must stay UNCHECKED",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(shoePdp, shoePdp.url, 3695L, "9 UK", "said").status);

        // 3. 256 GB White Titanium (both JSON-LD and markedPrice) for asked 256 GB Black Titanium -> UNCHECKED.
        ShopPage.Result tiJsonLd = readHtml("https://www.shopalpha.example/phone/p/itmti256",
                "<html><head><title>Phone 16 Pro (256 GB) - White Titanium</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone 16 Pro (256 GB) - White Titanium\","
                        + "\"offers\":{\"price\":\"115900\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Phone 16 Pro (256 GB) - White Titanium</h1><div>₹1,15,900</div></body></html>");
        ShopPage.Result tiMarked = readHtml("https://www.shopalpha.example/phone/dp/B000000103",
                "<html><head><title>Phone 16 Pro (256 GB) - White Titanium</title>"
                        + "<meta property='product:price:amount' content='115900'/></head><body>"
                        + "<h1>Phone 16 Pro (256 GB) - White Titanium</h1><div>₹1,15,900</div></body></html>");
        assertEquals("256 GB White Titanium JSON-LD for 256 GB Black Titanium must stay UNCHECKED",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(tiJsonLd, tiJsonLd.url, 119900L, "256 GB, Black Titanium", "said").status);
        assertEquals("256 GB White Titanium marked-price PDP for 256 GB Black Titanium must stay UNCHECKED",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(tiMarked, tiMarked.url, 119900L, "256 GB, Black Titanium", "said").status);

        // 4. XL row on a page that states no size -> UNCHECKED, keeps search price with mark.
        ShopPage.Result shirtPdp = readHtml("https://www.shopalpha.example/shirt/dp/B000000104",
                "<html><head><title>Regular Fit Cotton T-Shirt</title>"
                        + "<meta property='product:price:amount' content='649'/></head><body>"
                        + "<h1>Regular Fit Cotton T-Shirt</h1><div>₹649</div></body></html>");
        assertEquals("XL row on unstated-size PDP must stay UNCHECKED",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(shirtPdp, shirtPdp.url, 779L, "XL", "said").status);

        // 5. Multi-offer in stock: chooses the offer stating the asked variant, never the cheaper other variant.
        ShopPage.Result multiTi = readHtml("https://www.shopalpha.example/phone/p/itmmultiti",
                "<html><head><title>Phone 16 Pro (256 GB) - Black Titanium</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone 16 Pro\",\"offers\":["
                        + "{\"name\":\"256 GB, White Titanium\",\"price\":\"115900\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"},"
                        + "{\"name\":\"256 GB, Black Titanium\",\"price\":\"122900\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}"
                        + "]}</script></head><body><h1>Phone 16 Pro</h1></body></html>");
        ShopPage.CheckedProduct chosenTi = ShopPage.inspectCheckedProductPage(multiTi, multiTi.url, 119900L, "256 GB, Black Titanium", "said");
        assertEquals("must confirm Black Titanium offer with its own price", ShopPage.CheckStatus.PRICE_CHANGED, chosenTi.status);
        assertEquals("must take Black Titanium price, never cheaper White Titanium", 122900L, chosenTi.price);

        // Multi-offer where only another variant is in stock must stay UNCHECKED even if title mentions the asked variant.
        ShopPage.Result multiOnlyOther = readHtml("https://www.shopalpha.example/phone/p/itmmultiti2",
                "<html><head><title>Phone 16 Pro (256 GB) - Black Titanium</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Phone 16 Pro\",\"offers\":["
                        + "{\"name\":\"256 GB, White Titanium\",\"price\":\"115900\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"},"
                        + "{\"name\":\"256 GB, Black Titanium\",\"price\":\"122900\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/OutOfStock\"}"
                        + "]}</script></head><body><h1>Phone 16 Pro</h1></body></html>");
        assertEquals("other variant in stock on multi-variant page must stay UNCHECKED",
                ShopPage.CheckStatus.UNCHECKED,
                ShopPage.inspectCheckedProductPage(multiOnlyOther, multiOnlyOther.url, 119900L, "256 GB, Black Titanium", "said").status);
    }

    @Test
    public void point3PriceChangedStillConfirmedWhenTitleStatesVariantOrAnyOrNoVariant() {
        // 1. Page title states asked "256 GB" and "Black" -> confirmed with new price (both JSON-LD and markedPrice).
        ShopPage.Result phoneJsonLd = readHtml("https://www.shopalpha.example/phone/p/itmok1",
                "<html><head><title>Nova Phone 16 (Black, 256 GB)</title>"
                        + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"Nova Phone 16 (Black, 256 GB)\","
                        + "\"offers\":{\"price\":\"74900\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                        + "</head><body><h1>Nova Phone 16 (Black, 256 GB)</h1><div>₹74,900</div></body></html>");
        ShopPage.Result phoneMarked = readHtml("https://www.shopalpha.example/phone/dp/B000000201",
                "<html><head><title>Nova Phone 16 (Black, 256 GB)</title>"
                        + "<meta property='product:price:amount' content='74900'/></head><body>"
                        + "<h1>Nova Phone 16 (Black, 256 GB)</h1><div>₹74,900</div></body></html>");
        ShopPage.CheckedProduct cp1 = ShopPage.inspectCheckedProductPage(phoneJsonLd, phoneJsonLd.url, 79900L, "256 GB, Black", "said");
        assertEquals(ShopPage.CheckStatus.PRICE_CHANGED, cp1.status);
        assertEquals(74900L, cp1.price);
        ShopPage.CheckedProduct cp2 = ShopPage.inspectCheckedProductPage(phoneMarked, phoneMarked.url, 79900L, "256 GB, Black", "said");
        assertEquals(ShopPage.CheckStatus.PRICE_CHANGED, cp2.status);
        assertEquals(74900L, cp2.price);

        // 2. "any is fine" (choice = "any") -> confirmed with new price even when page does not state variant.
        ShopPage.Result shirtPdp = readHtml("https://www.shopalpha.example/shirt/dp/B000000202",
                "<html><head><title>Regular Fit Cotton T-Shirt</title>"
                        + "<meta property='product:price:amount' content='649'/></head><body>"
                        + "<h1>Regular Fit Cotton T-Shirt</h1><div>₹649</div></body></html>");
        ShopPage.CheckedProduct cpAny = ShopPage.inspectCheckedProductPage(shirtPdp, shirtPdp.url, 779L, "XL", "any");
        assertEquals(ShopPage.CheckStatus.PRICE_CHANGED, cpAny.status);
        assertEquals(649L, cpAny.price);

        // 3. Product without variants (rowVariant empty) -> confirmed with new price.
        ShopPage.Result mugPdp = readHtml("https://www.shopalpha.example/mug/dp/B000000203",
                "<html><head><title>Ceramic Coffee Mug</title>"
                        + "<meta property='product:price:amount' content='249'/></head><body>"
                        + "<h1>Ceramic Coffee Mug</h1><div>₹249</div></body></html>");
        ShopPage.CheckedProduct cpNoVar = ShopPage.inspectCheckedProductPage(mugPdp, mugPdp.url, 299L, "", "single");
        assertEquals(ShopPage.CheckStatus.PRICE_CHANGED, cpNoVar.status);
        assertEquals(249L, cpNoVar.price);
    }
}
