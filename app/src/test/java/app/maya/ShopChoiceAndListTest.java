package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Plain-Java tests for Section A (app-built price list via {@code show_prices}, order, persistence, spoken L1),
 * Section C (persistent one-shot chat buttons without timers or queues), and Section D (browser return).
 */
public class ShopChoiceAndListTest {
    private static final long T0 = 10_000;
    private static final ShopPage.Resolver PUBLIC_DNS = host ->
            new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};

    private static ShopPage.Result readHtml(String url, String html) {
        return ShopPage.read(url, PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", html, ""), null);
    }

    // ---------------------------------------------------------------- Section A: show_prices & app-built price list

    @Test
    public void showPricesFillsFromReadShopPageSortsLowestFirstAndIgnoresAiOverrides() throws Exception {
        ShopPage.Result r1 = readHtml("https://www.flipkart.example/nova-x10/p/itm1?pid=SKU1&lid=track",
                "<html><head><title>Nova X10 (512 GB, Slate Gray)</title></head><body>"
                        + "<h1>Nova X10 5G (Slate Gray, 512 GB)</h1>"
                        + "<div>Price: ₹1,41,999</div>"
                        + "<div>Buy at ₹1,37,999 with SampleBank card</div>"
                        + "<div>Exchange offer Up to ₹70,150</div>"
                        + "<div>Seller: RetailCo India</div>"
                        + "<div>In stock</div></body></html>");
        ShopPage.Result r2 = readHtml("https://www.amazon.example/dp/B0TEST1234?utm_source=ad",
                "<html><head><title>Nova X10 (512 GB, Titanium Blue)</title></head><body>"
                        + "<h1>Nova X10 5G (Titanium Blue, 512 GB)</h1>"
                        + "<div>₹1,24,999.00</div>"
                        + "<div>M.R.P.: ₹1,49,999.00</div>"
                        + "<div>Bank offer: ₹5,000 instant discount on ExampleBank card</div>"
                        + "<div>Exchange Your Old Phone Save upto ₹28,000</div>"
                        + "<div>Sold by AlphaRetail</div>"
                        + "<div>In stock</div></body></html>");
        assertTrue(r1.ok && r2.ok);

        SearchWatch w = new SearchWatch("Find Nova X10 512 GB price", T0);
        w.recordShopPage(r1);
        w.recordShopPage(r2);
        w.recordSearchUrls("Search hit: https://www.croma.example/nova-x10/p/999 ₹1,35,000");

        // AI passes items out of order AND tries to fake Flipkart's price & shop name.
        JSONArray items = new JSONArray()
                .put(new JSONObject()
                        .put("url", "https://www.flipkart.example/nova-x10/p/itm1?pid=SKU1&utm_medium=x")
                        .put("shop", "FakeShop")
                        .put("price", "₹100"))
                .put(new JSONObject()
                        .put("url", "https://www.croma.example/nova-x10/p/999")
                        .put("shop", "Croma")
                        .put("price", "₹1,35,000"))
                .put(new JSONObject()
                        .put("url", "https://www.amazon.example/dp/B0TEST1234"));

        String toolMsg = w.showPrices(items);
        assertTrue(toolMsg.contains("Price list ready (3)"));

        String saved = w.formatShopAnswer("Found Nova X10 512 GB at three shops.");
        String[] lines = saved.split("\n");
        assertEquals("Found Nova X10 512 GB at three shops.", lines[0]);
        // Order lowest first: L1 Amazon ₹1,24,999, L2 Croma ₹1,35,000 (search-only), L3 Flipkart ₹1,41,999.
        assertTrue("L1 is lowest price (Amazon) with details and bank offer",
                lines[2].startsWith("L1  ₹1,24,999  [Amazon](https://www.amazon.example/dp/B0TEST1234)")
                        && lines[2].contains("Titanium Blue")
                        && lines[2].contains("AlphaRetail")
                        && lines[2].contains("₹1,19,999 with bank offer"));
        assertTrue("L2 is search-only Croma marked not confirmed",
                lines[3].equals("L2  ₹1,35,000  [Croma](https://www.croma.example/nova-x10/p/999), "
                        + ShopPage.SEARCH_ONLY_NOTE));
        assertTrue("L3 uses read Flipkart price/shop, ignoring AI fake price/shop",
                lines[4].startsWith("L3  ₹1,41,999  [Flipkart](https://www.flipkart.example/nova-x10/p/itm1?pid=SKU1)")
                        && lines[4].contains("Slate Gray")
                        && lines[4].contains("RetailCo India")
                        && lines[4].contains("₹1,37,999 with bank offer"));
        assertFalse("AI fake price/shop ignored", saved.contains("FakeShop") || saved.contains("₹100"));
        assertTrue("separate exchange line for Amazon", saved.contains("Exchange available, up to ₹28,000 (Amazon)"));
        assertTrue("separate exchange line for Flipkart", saved.contains("Exchange available, up to ₹70,150 (Flipkart)"));
        assertFalse("no subtracted exchange price in list", saved.contains("96,999") || saved.contains("71,849") || saved.contains("67,849"));

        // Spoken: AI short answer + L1 price & shop (since short answer didn't say them), never L2/L3/URLs.
        String spoken = w.spokenShopAnswer(saved);
        assertEquals("Found Nova X10 512 GB at three shops. Lowest price: ₹1,24,999 at Amazon.", spoken);
        assertFalse(spoken.contains("1,35,000") || spoken.contains("1,41,999") || spoken.contains("https://"));
    }

    @Test
    public void spokenAnswerDoesNotRepeatL1WhenShortAnswerAlreadySaidPriceAndShop() throws Exception {
        ShopPage.Result r = readHtml("https://www.amazon.example/dp/B0TEST1234",
                "<html><body><h1>Nova X10</h1><div>₹1,24,999</div><div>In stock</div></body></html>");
        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        w.recordShopPage(r);
        w.showPrices(new JSONArray().put(new JSONObject().put("url", "https://www.amazon.example/dp/B0TEST1234")));

        String saved = w.formatShopAnswer("Amazon has the lowest price at ₹1,24,999.");
        assertEquals("Amazon has the lowest price at ₹1,24,999.", w.spokenShopAnswer(saved));
    }

    @Test
    public void inventedAddressIsRefused() throws Exception {
        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        JSONArray items = new JSONArray().put(new JSONObject()
                .put("url", "https://madeup.example/nova-x10")
                .put("shop", "MadeUp")
                .put("price", "₹99,999"));
        String reply = w.showPrices(items);
        assertTrue("invented address refused with short reason",
                reply.startsWith("Refused:") && reply.contains("madeup.example/nova-x10"));
        assertNull("no unattached list stored on refusal", w.consumeUnattachedPriceList());
    }

    @Test
    public void oneResultOnlyAndSearchPageProductLinksWork() throws Exception {
        String searchHtml = "<html><body>"
                + "<div class=\"card\">"
                + "<a href=\"/Nova-X10-512GB/dp/B0TEST1234/ref=sr_1_1?dib=abc&amp;utm_source=ad#reviews\">"
                + "Nova X10 Pro 5G (512 GB, Slate Gray)</a>"
                + "<div>₹1,24,999</div><div>In stock</div>"
                + "</div>"
                + "<div class=\"card\">"
                + "<a href=\"/sspa/click?url=%2FNova-X10-Blue%2Fdp%2FB0SPON5678%2Fref%3Dsr_1_2%3Ftag%3Dtrack\">"
                + "Nova X10 Pro 5G (512 GB, Titanium Blue)</a>"
                + "<div>₹1,29,999</div><div>In stock</div>"
                + "</div>"
                + "<a href=\"https://other-ad.example/deal/123\">External ad</a>"
                + "<a href=\"http://shop1.example/Nova-X10/dp/B0HTTP\">Insecure HTTP</a>"
                + "<a href=\"/cart\">Cart</a>"
                + "</body></html>";

        ShopPage.Result r = readHtml("https://shop1.example/s?k=nova+x10&s=price-asc-rank", searchHtml);
        assertTrue(r.ok);
        String clean1 = "https://shop1.example/Nova-X10-512GB/dp/B0TEST1234";
        String clean2 = "https://shop1.example/Nova-X10-Blue/dp/B0SPON5678";
        assertTrue(r.productLinks.contains(clean1));
        assertTrue(r.productLinks.contains(clean2));
        assertEquals("external, http-only, cart, and search URLs excluded", 2, r.productLinks.size());

        // One result only: fewer than 3 is fine.
        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        w.recordShopPage(r);
        String msg = w.showPrices(new JSONArray().put(new JSONObject().put("url", clean1)));
        assertTrue(msg.contains("Price list ready (1)"));
        String saved = w.formatShopAnswer("Only one matching variant was found.");
        assertTrue(saved.contains("L1  ₹1,24,999  [shop1.example](" + clean1 + "), Slate Gray"));
        assertFalse("no L2 line when only one result", saved.contains("L2  "));
    }

    @Test
    public void nothingReadableLeavesUnconfirmedNoteAndFailedShopRows() {
        ShopPage.Result fail1 = ShopPage.read("https://www.amazon.example/s?k=nova", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.skipped("skipped because you asked to work in the background"));
        ShopPage.Result fail2 = ShopPage.read("https://www.flipkart.example/dp/X10", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.success(u, "Click the button below to continue shopping"));
        assertFalse(fail1.ok);
        assertFalse(fail2.ok);

        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        w.recordShopPage(fail1);
        w.recordShopPage(fail2);

        String ans = w.formatShopAnswer("Neither shop could be read; search snippets mention ₹1,25,000.");
        assertTrue("unconfirmed note added when nothing was readable", ans.endsWith(SearchWatch.UNCONFIRMED));

        List<ShopPage.ChoiceRow> rows = w.takeFailedShops();
        assertEquals("one row for each failed shop", 2, rows.size());
        assertEquals("Check Amazon in the browser", rows.get(0).checkLabel());
        assertEquals("Check Flipkart in the browser", rows.get(1).checkLabel());
        assertEquals("Try another shop", ShopPage.ChoiceRow.TRY_ANOTHER);
        assertEquals("Open the page", ShopPage.ChoiceRow.OPEN_PAGE);
    }

    @Test
    public void listAndChoiceRowSurviveRestartAndButtonUsedOnce() throws Exception {
        // 1. Price list is saved directly inside the chat message's text (with Markdown links) so it survives restart.
        ShopPage.Result r = readHtml("https://www.amazon.example/dp/B0TEST1234",
                "<html><body><h1>Nova X10</h1><div>₹1,24,999</div><div>Exchange offer Up to ₹28,000</div></body></html>");
        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        w.recordShopPage(r);
        w.showPrices(new JSONArray().put(new JSONObject().put("url", "https://www.amazon.example/dp/B0TEST1234")));
        String savedText = w.formatShopAnswer("Amazon has it in stock.");

        JSONObject savedMsgJson = new JSONObject().put("k", Bubble.Kind.MAYA.name()).put("t", savedText);
        JSONObject reloadedMsgJson = new JSONObject(savedMsgJson.toString());
        Sessions.Msg reloadedMsg = new Sessions.Msg(
                Bubble.Kind.valueOf(reloadedMsgJson.getString("k")), reloadedMsgJson.getString("t"));
        assertEquals("list with links is intact after restart", savedText, reloadedMsg.text);
        assertTrue(reloadedMsg.text.contains("L1  ₹1,24,999  [Amazon](https://www.amazon.example/dp/B0TEST1234)"));
        assertTrue(reloadedMsg.text.contains("Exchange available, up to ₹28,000"));

        // 2. ChoiceRow buttons can only be pressed once, and used state survives restart JSON round-trip.
        ShopPage.Result fail = ShopPage.read("https://www.amazon.example/s?k=nova", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.skipped("skipped because you are using the phone"));
        ShopPage.ChoiceRow row = ShopPage.ChoiceRow.of(fail);
        assertNotNull(row);
        assertEquals("Check Amazon in the browser", row.checkLabel());
        assertTrue("first press of Check in browser succeeds", row.claimCheck());
        assertFalse("second press of Check in browser refused", row.claimCheck());
        assertTrue("first press of Try another shop succeeds", row.claimOther());
        assertFalse("second press of Try another shop refused", row.claimOther());

        ShopPage.ChoiceRow afterRestart = ShopPage.ChoiceRow.fromJson(new JSONObject(row.toJson().toString()));
        assertNotNull(afterRestart);
        assertEquals("Amazon", afterRestart.shop);
        assertEquals("amazon.example", afterRestart.site);
        assertEquals("https://www.amazon.example/s?k=nova", afterRestart.url);
        assertFalse("Check button stays used after restart", afterRestart.claimCheck());
        assertFalse("Try another button stays used after restart", afterRestart.claimOther());
    }

    @Test
    public void safetyBlockedAddressNeverCreatesChoiceRowAndLaterSuccessClearsFailedShop() {
        ShopPage.Result priv = ShopPage.read("https://shop1.example/go", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(302, "http://192.168.1.1/admin", "", ""), null);
        assertEquals(ShopPage.FailureKind.SAFETY_BLOCKED, priv.failureKind);
        assertNull("private redirect never offers chat buttons", ShopPage.ChoiceRow.of(priv));

        ShopPage.Result fail1 = ShopPage.read("https://www.amazon.example/s?k=nova", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.skipped("skipped"));
        ShopPage.Result fail2 = ShopPage.read("https://www.shop2.example/dp/X10", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.success(u, "Verify you are human"));
        ShopPage.Result ok1 = readHtml("https://www.amazon.example/dp/B0OK",
                "<html><body><h1>Nova X10</h1><div>₹1,24,999</div></body></html>");

        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        w.recordShopPage(fail1);
        w.recordShopPage(fail2);
        w.recordShopPage(ok1);
        List<ShopPage.ChoiceRow> rem = w.takeFailedShops();
        assertEquals("only still-failed shop gets a row", 1, rem.size());
        assertEquals("shop2.example", rem.get(0).site);
    }

    @Test
    public void timersQueuesAndWhenDoneAreRemovedAndChatButtonsSendAsUserMessage() throws Exception {
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertFalse("Do it when I'm done quiet timer removed from MayaService", svc.contains("shopWhenDone"));
        assertFalse("offerShopChoice modal card removed from MayaService", svc.contains("offerShopChoice"));
        assertFalse("cancelsWhenDone removed from MayaService", svc.contains("cancelsWhenDone"));

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertFalse("FollowUpQueue removed from ChatHub", hub.contains("shopFollowUp"));
        assertFalse("cancelShopWhenDone removed from ChatHub", hub.contains("cancelShopWhenDone"));
        assertTrue("button sends sentence via sendFromUser just like typing",
                hub.contains("String sendShopChoice(") && hub.contains("err = sendFromUser(ses, sentence, null, null, null);"));
        assertTrue("one-shop browser allow granted on Check tap and cleared on run end / Stop",
                hub.contains("ses.shopBrowserOnceSite = row.site;")
                        && hub.contains("consumeShopBrowserAllow(")
                        && hub.contains("if (!handed) ses.shopBrowserOnceSite = null;"));

        String shopPage = TestFiles.read("src/main/java/app/maya/ShopPage.java");
        assertFalse("FollowUpQueue removed from ShopPage", shopPage.contains("class FollowUpQueue"));
        assertFalse("Do it when I'm done removed from ShopPage", shopPage.contains("Do it when I'm done"));

        String sessions = TestFiles.read("src/main/java/app/maya/Sessions.java");
        assertTrue("Sessions persists shopChoice row",
                sessions.contains("ShopPage.ChoiceRow shopChoice;")
                        && sessions.contains("m.shopChoice.toJson()")
                        && sessions.contains("ShopPage.ChoiceRow.fromJson("));
    }

    @Test
    public void linkVerificationKeepsReadLinksAndStripsMadeUpLinks() {
        String shop1Clean = "https://shop1.example/nova-x10/p/itm123?pid=SKU1";
        String shop2Clean = "https://shop2.example/Nova-X10/dp/B0TEST1234";
        Set<String> allowed = new LinkedHashSet<>(Arrays.asList(shop1Clean, shop2Clean));

        String answer = "Check [ShopTwo](https://shop2.example/Nova-X10/dp/B0TEST1234/ref=sr_1_1?utm_medium=x) "
                + "or [FakeShop](https://madeup.example/nova-x10) — [Open](https://madeup.example/buy)";
        String checked = ShopPage.verifyLinks(answer, allowed);
        assertTrue("read link kept and cleaned", checked.contains("[ShopTwo](" + shop2Clean + ")"));
        assertFalse("made-up URL removed", checked.contains("madeup.example"));
        assertTrue("label kept without link", checked.contains("FakeShop"));
        assertFalse("generic [Open] dropped", checked.contains("[Open]"));
    }

    // ---------------------------------------------------------------- Section D: Browser return

    @Test
    public void browserReturnGoesBackOnceToPrevAppOrMayaScreenAndRespectsOwnerTouch() throws Exception {
        String chrome = "com.android.chrome";
        String maya = "app.maya";
        String notes = "com.example.notes";

        assertTrue(ShopPage.isOwnOpenedPage(chrome, chrome, "https://amazon.example/dp/B01", "amazon.example", ""));
        assertTrue(ShopPage.isOwnOpenedPage(chrome, chrome, "https://shop2.example/item", "amazon.example", "shop2.example"));
        assertFalse(ShopPage.isOwnOpenedPage(notes, chrome, "", "amazon.example", ""));
        assertFalse(ShopPage.isOwnOpenedPage(chrome, chrome, "https://news.example/article", "amazon.example", ""));

        assertEquals(ShopPage.ReturnAction.BACK_ONCE,
                ShopPage.decideBrowserReturn(false, true, false, notes, chrome, maya));
        assertEquals(ShopPage.ReturnAction.BRING_PREV_APP,
                ShopPage.decideBrowserReturn(false, true, true, notes, chrome, maya));
        assertEquals(ShopPage.ReturnAction.BRING_MAYA,
                ShopPage.decideBrowserReturn(false, true, true, maya, chrome, maya));
        assertEquals(ShopPage.ReturnAction.BRING_MAYA,
                ShopPage.decideBrowserReturn(false, true, true, chrome, chrome, maya));
        assertEquals(ShopPage.ReturnAction.BRING_MAYA,
                ShopPage.decideBrowserReturn(false, true, true, null, chrome, maya));

        // User touched phone meanwhile or left our page -> leave everything alone.
        assertEquals(ShopPage.ReturnAction.NONE,
                ShopPage.decideBrowserReturn(true, true, false, notes, chrome, maya));
        assertEquals(ShopPage.ReturnAction.NONE,
                ShopPage.decideBrowserReturn(true, true, true, notes, chrome, maya));
        assertEquals(ShopPage.ReturnAction.NONE,
                ShopPage.decideBrowserReturn(false, false, false, notes, chrome, maya));
        assertEquals(ShopPage.ReturnAction.NONE,
                ShopPage.decideBrowserReturn(false, false, true, notes, chrome, maya));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("Tools captures prevPkg and prevClass, checks owner touch, and uses decideBrowserReturn",
                tools.contains("String prevClass = svc.foregroundClass();")
                        && tools.contains("ap.lastTouch() > touchBefore")
                        && tools.contains("HandBack.takeovers() != takeoversBefore")
                        && tools.contains("ShopPage.isOwnOpenedPage(")
                        && tools.contains("ShopPage.decideBrowserReturn(")
                        && tools.contains("bringAppBackAfterShopBrowser("));
    }

    // ---------------------------------------------------------------- Review fixes: unclear price, search exchange, variants, busy chat, polish

    @Test
    public void unclearPriceIsRefusedWithReasonAndOfferedWithOpenThePage() throws Exception {
        String url = "https://www.bazaarone.example/dp/B0AMBIG";
        String html = "<html><head><title>KitePad M8 (128 GB)</title>"
                + "<script type=\"application/ld+json\">"
                + "{\"@type\":\"Product\",\"name\":\"KitePad M8 (128 GB)\","
                + "\"offers\":{\"price\":\"19999\",\"priceCurrency\":\"INR\"}}"
                + "</script></head><body>"
                + "<h1>KitePad M8 (128 GB)</h1>"
                + "<div>Seller: RetailOne — ₹27,499 — In stock</div>"
                + "<div>Seller: RetailTwo — ₹31,999 — In stock</div>"
                + "</body></html>";

        ShopPage.Result r = readHtml(url, html);
        assertTrue(r.ok);
        SearchWatch w = new SearchWatch("Find KitePad M8 price", T0);
        w.recordShopPage(r);
        // Even if the URL also appeared in web search results, a read page with unclear price must be refused.
        w.recordSearchUrls("Hit: " + url + " ₹27,499");

        String reply = w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", url).put("shop", "BazaarOne").put("price", "₹27,499")));
        assertTrue("refused with exact unclear-price reason",
                reply.startsWith("Refused:") && reply.contains(ShopPage.UNCLEAR_PRICE_REASON));
        assertNull("no wrong price list built", w.consumeUnattachedPriceList());

        List<ShopPage.ChoiceRow> rows = w.takeFailedShops();
        assertEquals("page offered via ChoiceRow with Open the page", 1, rows.size());
        assertEquals(url, rows.get(0).url);
        assertEquals(ShopPage.UNCLEAR_PRICE_REASON, rows.get(0).reason);
        assertEquals("Open the page", ShopPage.ChoiceRow.OPEN_PAGE);
    }

    @Test
    public void searchPageCardGetsOnlyItsOwnExchangeLine() throws Exception {
        String searchHtml = "<html><body>"
                + "<div class=\"card\">"
                + "<a href=\"/Vertex-Q9-Green/dp/B0CARD1?th=1&amp;psc=1&amp;utm_source=ad\">Vertex Q9 5G (Green, 256 GB)</a>"
                + "<div><s>₹54,999</s> ₹42,999 22% off</div>"
                + "<div>Exchange offer Up to ₹18,000</div>"
                + "<div>In stock</div>"
                + "</div>"
                + "<div class=\"card\">"
                + "<a href=\"/Vertex-Q9-Black/dp/B0CARD2?th=2&amp;psc=1&amp;utm_source=ad\">Vertex Q9 5G (Black, 256 GB)</a>"
                + "<div>Free delivery above ₹499</div>"
                + "<div>₹44,499</div>"
                + "<div>In stock</div>"
                + "</div>"
                + "</body></html>";

        ShopPage.Result r = readHtml("https://www.bazaarone.example/s?k=vertex+q9", searchHtml);
        assertTrue(r.ok);
        String card1 = "https://www.bazaarone.example/Vertex-Q9-Green/dp/B0CARD1?th=1&psc=1";
        String card2 = "https://www.bazaarone.example/Vertex-Q9-Black/dp/B0CARD2?th=2&psc=1";
        assertNotNull(r.offers.get(card1));
        assertNotNull(r.offers.get(card2));
        assertEquals(42999L, r.offers.get(card1).price);
        assertEquals(18000L, r.offers.get(card1).exchangeUpTo);
        assertEquals(44499L, r.offers.get(card2).price);
        assertEquals("card without exchange line must NOT inherit another card's exchange cap",
                0L, r.offers.get(card2).exchangeUpTo);

        // Showing ONLY card2 must NOT emit an exchange line.
        SearchWatch w = new SearchWatch("Find Vertex Q9 Black price", T0);
        w.recordShopPage(r);
        String msg = w.showPrices(new JSONArray().put(new JSONObject().put("url", card2)));
        assertTrue(msg.contains("Price list ready (1)"));
        String saved = w.formatShopAnswer("Found Vertex Q9 Black.");
        assertTrue(saved.contains("L1  ₹44,499"));
        assertFalse("no inherited exchange line on card2", saved.contains("Exchange available"));
    }

    @Test
    public void variantsByThPscSattrSmidStayTwoSeparateItemsInPriceList() throws Exception {
        String url1 = "https://www.bazaarone.example/dp/B0VQ9?th=1&psc=1&smid=S1&utm_source=x";
        String url2 = "https://www.bazaarone.example/dp/B0VQ9?th=2&psc=1&smid=S2&utm_source=y";
        String url3 = "https://www.shopkart.example/vertex/p/itm1?pid=P1&sattr=storage_512&lid=track";
        ShopPage.Result r1 = readHtml(url1,
                "<html><body><h1>Vertex Q9 (256 GB, Silver)</h1><div>₹42,999</div><div>In stock</div></body></html>");
        ShopPage.Result r2 = readHtml(url2,
                "<html><body><h1>Vertex Q9 (512 GB, Black)</h1><div>₹48,999</div><div>In stock</div></body></html>");
        ShopPage.Result r3 = readHtml(url3,
                "<html><body><h1>Vertex Q9 (512 GB, Blue)</h1><div>₹46,499</div><div>In stock</div></body></html>");

        SearchWatch w = new SearchWatch("Compare Vertex Q9 variants", T0);
        w.recordShopPage(r1);
        w.recordShopPage(r2);
        w.recordShopPage(r3);

        JSONArray items = new JSONArray()
                .put(new JSONObject().put("url", url1))
                .put(new JSONObject().put("url", url2))
                .put(new JSONObject().put("url", url3));
        String msg = w.showPrices(items);
        assertTrue("all three variant URLs remain separate items", msg.contains("Price list ready (3)"));
        String saved = w.formatShopAnswer("Compared three variants.");
        assertTrue(saved.contains("L1  ₹42,999") && saved.contains("th=1&psc=1&smid=S1"));
        assertTrue(saved.contains("L2  ₹46,499") && saved.contains("sattr=storage_512"));
        assertTrue(saved.contains("L3  ₹48,999") && saved.contains("th=2&psc=1&smid=S2"));
        assertFalse("tracking params stripped", saved.contains("utm_source") || saved.contains("lid=track"));
    }

    @Test
    public void searchOnlyShopNameWithBracketsAndNewlinesIsSanitized() throws Exception {
        SearchWatch w = new SearchWatch("Find KitePad M8 price", T0);
        String url1 = "https://www.croma.example/kitepad-m8/p/101";
        String url2 = "https://www.vijay.example/kitepad-m8/p/202";
        w.recordSearchUrls("Results: " + url1 + " and " + url2);

        JSONArray items = new JSONArray()
                .put(new JSONObject().put("url", url1).put("shop", "[Croma] [Official]\nStore").put("price", "₹27,499"))
                .put(new JSONObject().put("url", url2).put("shop", " [ ] \n").put("price", "₹28,999"));
        String msg = w.showPrices(items);
        assertTrue(msg.contains("Price list ready (2)"));
        String saved = w.formatShopAnswer("Found two search results.");
        assertTrue("brackets and newlines cleaned inside Markdown link",
                saved.contains("L1  ₹27,499  [Croma Official Store](" + url1 + "), " + ShopPage.SEARCH_ONLY_NOTE));
        assertTrue("empty-after-cleaning shop falls back to site display name",
                saved.contains("L2  ₹28,999  [Vijay](" + url2 + "), " + ShopPage.SEARCH_ONLY_NOTE));
        assertFalse("no broken double brackets", saved.contains("[[") || saved.contains("]]"));
    }

    @Test
    public void busyChatRefusesShopChoiceWithoutConsumingButtonAndOpenLinkAvoidsLiveDns() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        int methodAt = hub.indexOf("String sendShopChoice(");
        assertTrue("sendShopChoice exists", methodAt > 0);
        int methodEnd = hub.indexOf("\n    }", methodAt);
        String body = hub.substring(methodAt, methodEnd);
        int busyAt = body.indexOf("if (busy(ses)) return app.getString(R.string.maya_chat_busy_change);");
        int claimAt = body.indexOf("row.claimCheck()");
        int sendAt = body.indexOf("sendFromUser(");
        assertTrue("busy check returns existing busy message before claiming button or sending",
                busyAt > 0 && busyAt < claimAt && claimAt < sendAt);

        // ChoiceRow remains usable if not claimed (mirrors busy rejection before claimCheck/claimOther).
        ShopPage.ChoiceRow row = new ShopPage.ChoiceRow("Amazon", "amazon.example",
                "https://www.amazon.example/dp/B0TEST", "", false, false);
        assertFalse("button not consumed when busy refused before claim", row.usedCheck || row.usedOther);
        assertTrue("once chat is idle, Check button still works", row.claimCheck());
        assertTrue("once chat is idle, Try another button still works", row.claimOther());

        String card = TestFiles.read("src/main/java/app/maya/ShopChoiceCard.java");
        assertTrue("ShopChoiceCard shows busy toast and only marks button used on err == null",
                card.contains("if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();")
                        && card.contains("else paintUsed(b, true);"));
        assertTrue("ShopChoiceCard.openLink checks scheme/host without live DNS and toasts on failure",
                card.contains("ShopPage.checkUrlHost(url)")
                        && !card.contains("ShopPage.checkUrl(url, null)")
                        && card.contains("Toast.makeText(c, err, Toast.LENGTH_SHORT).show()")
                        && card.contains("R.string.chat_no_app_for_action"));
    }
}
