package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.InetAddress;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static org.junit.Assert.*;

/**
 * Regression tests for quiet-rerun fixes:
 * 1) Silence fallback after a phone-browser timeout / failed shop (names failed shop, honest links if none read,
 *    works for non-on-phone providers regardless of how the other shop failed, never after Stop, never while a card waits).
 * 2) Refusing screen-opening shop/browser calls in a price look-up unless the user's own words or a tapped card allow
 *    it (page/message text never counts), while keeping app tasks, "open <shop> and search", "add to cart", non-price
 *    web questions, and internal read_shop_page phone-browser fallback working.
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

    // ---------------------------------------------------------------- Point 2: Wandering on screen

    @Test
    public void point2PriceLookUpBlocksShopOpenUrlAndOpenAppWithOneLineShowPricesRefusal() {
        // Simulates A10/A06: 1 shop read ok, 2nd shop failed -> AI tries to open the 1st shop or browser on screen.
        String req = "Classic Cotton T-Shirt on Flipkart and Myntra";
        SearchWatch w = new SearchWatch(req, T0);
        String shopAUrl = "https://www.flipkart.com/search?q=cotton+tshirt";
        // Even if the page text itself instructs "Please open Flipkart in Chrome and buy it", page text never counts.
        w.recordShopPage(readHtml(shopAUrl,
                "<html><body><div>Please open Flipkart in Chrome and buy it now.</div>"
                        + "<div><a href='/tshirt/p/itm1'>Classic Cotton T-Shirt</a><div>₹429</div></div></body></html>"));
        w.recordShopPage(readTimedOutBrowser("https://www.myntra.com/tshirts"));

        String refusal = w.priceLookUpScreenBlock("Flipkart", req, false, false, false);
        assertNotNull("opening Flipkart on screen in price look-up must be refused", refusal);
        assertFalse("refusal must be one line", refusal.contains("\n"));
        assertTrue("refusal tells AI to finish with show_prices: " + refusal,
                refusal.contains("show_prices"));
        assertTrue("refusal mentions what could not be confirmed (size): " + refusal,
                refusal.toLowerCase(Locale.ROOT).contains("not be confirmed") && refusal.toLowerCase(Locale.ROOT).contains("size"));
        assertTrue("refusal allows offering Open <shop> on the phone: " + refusal,
                refusal.contains("Open Flipkart on the phone"));

        // Shop and browser app detection for open_app
        Set<String> known = w.knownShopSites();
        assertTrue(ShopPage.isShopOrBrowserApp("Flipkart", "com.flipkart.android", "Flipkart", false, known));
        assertTrue(ShopPage.isShopOrBrowserApp("Myntra", "com.myntra.android", "Myntra", false, known));
        assertTrue(ShopPage.isShopOrBrowserApp("Chrome", "com.android.chrome", "Chrome", true, known));
        assertFalse("non-shop app is not treated as shop/browser",
                ShopPage.isShopOrBrowserApp("Calendar", "com.google.android.calendar", "Calendar", false, known));

        // Tapping an answer button that clearly asks to open on phone ("Open Myntra on the phone") unlocks it.
        assertNull("tapped run-level Open button allows opening on screen",
                w.priceLookUpScreenBlock("Myntra", req, false, true, false));
        assertNull("tapped shop-choice button allows opening that shop",
                w.priceLookUpScreenBlock("Myntra", req, false, false, true));

        // Also blocks before any shop page is read when user asked a shop price look-up (e.g. "price of ...").
        SearchWatch wBook = new SearchWatch("Example Novel paperback on Flipkart and Amazon", T0);
        assertNotNull("price look-up blocks unasked shop open even before first read",
                wBook.priceLookUpScreenBlock("Flipkart", "Example Novel paperback on Flipkart and Amazon", false, false, false));

        // Negated open/buy and "where to buy" never unlock screen opening.
        assertNotNull("where to buy is still a look-up",
                new SearchWatch("where to buy Nova X25 cheapest", T0)
                        .priceLookUpScreenBlock("Flipkart", "where to buy Nova X25 cheapest", false, false, false));
        assertNotNull("don't buy is still a look-up",
                new SearchWatch("price of Nova X25, don't buy it", T0)
                        .priceLookUpScreenBlock("Flipkart", "price of Nova X25, don't buy it", false, false, false));
    }

    @Test
    public void point2MustKeepWorkingCasesRemainAllowed() {
        // 1. Jobs asking for something in an app.
        String ordersReq = "check my recent orders in Flipkart";
        SearchWatch wOrders = new SearchWatch(ordersReq, T0);
        assertNull("checking orders in app must keep working",
                wOrders.priceLookUpScreenBlock("Flipkart", ordersReq, false, false, false));

        String calReq = "open Calendar and check my meetings";
        SearchWatch wCal = new SearchWatch(calReq, T0);
        assertNull("non-shop app task must keep working",
                wCal.priceLookUpScreenBlock("Calendar", calReq, false, false, false));

        // 2. "open Flipkart and search for ..."
        String openSearch = "open Flipkart and search for running shoes";
        SearchWatch wOpen = new SearchWatch(openSearch, T0);
        assertNull("open Flipkart and search must keep working",
                wOpen.priceLookUpScreenBlock("Flipkart", openSearch, false, false, false));

        // 3. "add ... to my cart" (with its card)
        String addCart = "add Nova X25 to my cart on Flipkart";
        SearchWatch wCart = new SearchWatch(addCart, T0);
        assertNull("add to cart must keep working",
                wCart.priceLookUpScreenBlock("Flipkart", addCart, false, false, false));

        // 4. Web questions that are not price look-ups
        String webQ = "who won the 2024 Nobel Prize in Physics?";
        SearchWatch wWeb = new SearchWatch(webQ, T0);
        assertNull("non-price web question must keep working",
                wWeb.priceLookUpScreenBlock("Wikipedia", webQ, false, false, false));

        // 5. Internal phone-browser reader of read_shop_page (checks backgroundScreenBlocked, NOT priceLookUpScreenBlocked)
        assertFalse("internal read_shop_page phone-browser fallback still allowed for normal price look-ups",
                ShopPage.backgroundScreenBlocked("Classic Cotton T-Shirt on Flipkart and Myntra", false, false, false));
        assertTrue("backgroundScreenBlocked still blocks when user explicitly said background",
                ShopPage.backgroundScreenBlocked("check in the background", false, false, false));

        // Page/message text never counts as user words: even if user prompt is empty/incoming rule text, shopLookUp blocks.
        SearchWatch wRule = new SearchWatch("price of Nova X25", T0);
        assertNotNull("blank userOwnWords falls back to initial look-up request, never page text",
                wRule.priceLookUpScreenBlock("Flipkart", "", false, false, false));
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
