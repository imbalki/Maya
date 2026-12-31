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
    public void showPricesVerifiesAgainstPageSortsLowestFirstAndDropsWrongExtras() throws Exception {
        ShopPage.Result r1 = readHtml("https://www.flipkart.example/nova-x10/p/itm1?pid=SKU1&gclid=track",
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
                        + "<div><s>₹1,49,999.00</s></div>"
                        + "<div>Bank offer: ₹5,000 instant discount on ExampleBank card</div>"
                        + "<div>Exchange Your Old Phone Save upto ₹28,000</div>"
                        + "<div>Sold by AlphaRetail</div>"
                        + "<div>In stock</div></body></html>");
        assertTrue(r1.ok && r2.ok);

        SearchWatch w = new SearchWatch("Find Nova X10 512 GB price", T0);
        w.recordShopPage(r1);
        w.recordShopPage(r2);
        w.recordSearchUrls("Search hit: https://www.croma.example/nova-x10/p/999 ₹1,35,000");

        // AI passes items out of order; read pages use shop derived from address, verified price/bank/exchange/seller.
        JSONArray items = new JSONArray()
                .put(new JSONObject()
                        .put("url", "https://www.flipkart.example/nova-x10/p/itm1?pid=SKU1&utm_medium=x")
                        .put("name", "Nova X10 5G (512 GB, Slate Gray)")
                        .put("shop", "FakeShop")
                        .put("price", "₹1,41,999")
                        .put("bank_price", "₹1,37,999")
                        .put("bank_note", "SampleBank card")
                        .put("exchange_up_to", "₹70,150")
                        .put("seller", "RetailCo India"))
                .put(new JSONObject()
                        .put("url", "https://www.croma.example/nova-x10/p/999")
                        .put("shop", "Croma")
                        .put("price", "₹1,35,000"))
                .put(new JSONObject()
                        .put("url", "https://www.amazon.example/dp/B0TEST1234")
                        .put("name", "Nova X10 5G (512 GB, Titanium Blue)")
                        .put("price", "₹1,24,999")
                        .put("bank_price", "₹1,19,999")
                        .put("bank_note", "ExampleBank card")
                        .put("exchange_up_to", "₹28,000")
                        .put("seller", "AlphaRetail"));

        String toolMsg = w.showPrices(items);
        assertTrue(toolMsg.contains("Price list ready (3)"));

        String saved = w.formatShopAnswer("Found Nova X10 512 GB at three shops.");
        String[] lines = saved.split("\n");
        assertEquals("Found Nova X10 512 GB at three shops.", lines[0]);
        // Order lowest first: L1 Amazon ₹1,24,999, L2 Croma ₹1,35,000 (search-only), L3 Flipkart ₹1,41,999.
        assertTrue("L1 is lowest price (Amazon) with product name, seller, and bank offer",
                lines[2].startsWith("L1  ₹1,24,999  [Amazon](https://www.amazon.example/dp/B0TEST1234)")
                        && lines[2].contains("Nova X10 5G (512 GB, Titanium Blue)")
                        && lines[2].contains("AlphaRetail")
                        && lines[2].contains("₹1,19,999 with bank offer (ExampleBank card)"));
        assertTrue("L2 is search-only Croma marked not confirmed",
                lines[3].equals("L2  ₹1,35,000  [Croma](https://www.croma.example/nova-x10/p/999), "
                        + ShopPage.SEARCH_ONLY_NOTE));
        assertTrue("L3 uses Flipkart shop derived from URL (ignores FakeShop) and clean link",
                lines[4].startsWith("L3  ₹1,41,999  [Flipkart](https://www.flipkart.example/nova-x10/p/itm1?pid=SKU1)")
                        && lines[4].contains("Nova X10 5G (512 GB, Slate Gray)")
                        && lines[4].contains("RetailCo India")
                        && lines[4].contains("₹1,37,999 with bank offer (SampleBank card)"));
        assertFalse("AI fake shop name ignored on read page", saved.contains("FakeShop"));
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
        w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", "https://www.amazon.example/dp/B0TEST1234")
                .put("name", "Nova X10")
                .put("price", "₹1,24,999")));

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
    public void oneResultOnlyWorksWithCleanLink() throws Exception {
        String rawUrl = "https://shop1.example/Nova-X10-512GB/dp/B0TEST1234?gclid=abc&utm_source=ad";
        String cleanUrl = "https://shop1.example/Nova-X10-512GB/dp/B0TEST1234";
        ShopPage.Result r = readHtml(rawUrl,
                "<html><body><h1>Nova X10 Pro 5G (512 GB, Slate Gray)</h1><div>₹1,24,999</div><div>In stock</div></body></html>");
        assertTrue(r.ok);
        assertEquals(cleanUrl, r.url);

        // One result only: fewer than 3 is fine.
        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        w.recordShopPage(r);
        String msg = w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", rawUrl)
                .put("name", "Nova X10 Pro 5G (512 GB, Slate Gray)")
                .put("price", "₹1,24,999")));
        assertTrue(msg.contains("Price list ready (1)"));
        String saved = w.formatShopAnswer("Only one matching variant was found.");
        assertTrue(saved.contains("L1  ₹1,24,999  [shop1.example](" + cleanUrl + "), Nova X10 Pro 5G (512 GB, Slate Gray)"));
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
        w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", "https://www.amazon.example/dp/B0TEST1234")
                .put("name", "Nova X10")
                .put("price", "₹1,24,999")
                .put("exchange_up_to", "₹28,000")));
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

        String answer = "Check [ShopTwo](https://shop2.example/Nova-X10/dp/B0TEST1234?utm_medium=x&fbclid=y) "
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
        assertFalse("Google tab is not Maya's opened shop page",
                ShopPage.isOwnOpenedPage(chrome, chrome, "https://www.google.com/search?q=nova", "amazon.example", ""));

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

    // ---------------------------------------------------------------- Variants as separate addresses, busy chat, polish

    @Test
    public void variantsByThPscSattrSmidStayTwoSeparateItemsInPriceList() throws Exception {
        String url1 = "https://www.bazaarone.example/dp/B0VQ9?th=1&psc=1&smid=S1&utm_source=x";
        String url2 = "https://www.bazaarone.example/dp/B0VQ9?th=2&psc=1&smid=S2&utm_source=y";
        String url3 = "https://www.shopkart.example/vertex/p/itm1?pid=P1&sattr=storage_512&fbclid=track";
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
                .put(new JSONObject().put("url", url1).put("name", "Vertex Q9 (256 GB, Silver)").put("price", "₹42,999"))
                .put(new JSONObject().put("url", url2).put("name", "Vertex Q9 (512 GB, Black)").put("price", "₹48,999"))
                .put(new JSONObject().put("url", url3).put("name", "Vertex Q9 (512 GB, Blue)").put("price", "₹46,499"));
        String msg = w.showPrices(items);
        assertTrue("all three variant URLs remain separate items", msg.contains("Price list ready (3)"));
        String saved = w.formatShopAnswer("Compared three variants.");
        assertTrue(saved.contains("L1  ₹42,999") && saved.contains("th=1&psc=1&smid=S1") && saved.contains("256 GB, Silver"));
        assertTrue(saved.contains("L2  ₹46,499") && saved.contains("sattr=storage_512") && saved.contains("512 GB, Blue"));
        assertTrue(saved.contains("L3  ₹48,999") && saved.contains("th=2&psc=1&smid=S2") && saved.contains("512 GB, Black"));
        assertFalse("tracking params stripped", saved.contains("utm_source") || saved.contains("fbclid=track"));
    }

    @Test
    public void searchOnlyShopLabelAlwaysDerivedFromUrlAddress() throws Exception {
        SearchWatch w = new SearchWatch("Find KitePad M8 price", T0);
        String url1 = "https://www.croma.example/kitepad-m8/p/101";
        String url2 = "https://www.vijay.example/kitepad-m8/p/202";
        w.recordSearchUrls("Results: " + url1 + " and " + url2);

        JSONArray items = new JSONArray()
                .put(new JSONObject().put("url", url1).put("shop", "[Spoofed] [Official]\nStore").put("price", "₹27,499"))
                .put(new JSONObject().put("url", url2).put("shop", " [ ] \n").put("price", "₹28,999"));
        String msg = w.showPrices(items);
        assertTrue(msg.contains("Price list ready (2)"));
        String saved = w.formatShopAnswer("Found two search results.");
        assertTrue("shop label always derived from URL host",
                saved.contains("L1  ₹27,499  [Croma](" + url1 + "), " + ShopPage.SEARCH_ONLY_NOTE));
        assertTrue("second shop label derived from URL host",
                saved.contains("L2  ₹28,999  [Vijay](" + url2 + "), " + ShopPage.SEARCH_ONLY_NOTE));
        assertFalse("spoofed shop field ignored", saved.contains("Spoofed"));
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

    @Test
    public void shopChoiceKindMarksJobAsShoppingLookUpSurvivesSendGateAndFoldsBubble() throws Exception {
        String sentence = "Check BazaarOne in the browser";
        // Plain sentence without shopLookUp kind is not matched by wording regex.
        assertFalse(SearchWatch.isLookUp(sentence));
        assertFalse(SearchWatch.shoppingLookUp(sentence));
        assertNull(SearchWatch.payRefusal(sentence));

        // Marked by kind: watched shopping look-up and pay-refusal active, unless owner later asks to buy.
        SearchWatch byKind = new SearchWatch(sentence, T0, true);
        assertTrue(byKind.shopping());
        assertTrue(byKind.shopLookUpKind());
        byKind.sawSearch();
        assertTrue(byKind.due(T0 + SearchWatch.LIMIT_MS));
        assertEquals(SearchWatch.LOOK_UP_PAY, SearchWatch.payRefusal(sentence, true));
        assertNull("later buy note still asks",
                SearchWatch.payRefusal(SearchWatch.withNotes(sentence, "ok, buy it"), true));

        // QueuedSend / SavedSend preserve shopLookUp and shopBrowserSite across SendGate & restart round-trip.
        FreeModels.SendGate.QueuedSend q = new FreeModels.SendGate.QueuedSend(
                "s-shop", FreeModels.SendGate.SenderKind.USER, sentence, null, null, null,
                false, false, false, false, false, null, null, false, false, null, true, "bazaarone.example");
        assertTrue(q.shown().shopLookUp);
        assertEquals("bazaarone.example", q.shown().shopBrowserSite);
        FreeModels.SavedSend saved = FreeModels.SavedSend.of(q, FreeModels.SendState.WAITING, "");
        List<FreeModels.SavedSend> decoded = FreeModels.decodeSavedSends(
                FreeModels.encodeSavedSends(java.util.Collections.singletonList(saved)));
        assertEquals(1, decoded.size());
        FreeModels.SendGate.QueuedSend replayed = decoded.get(0).toQueued();
        assertTrue("shopLookUp survives SendGate serialization", replayed.shopLookUp);
        assertEquals("shopBrowserSite survives SendGate serialization", "bazaarone.example", replayed.shopBrowserSite);

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("ChatHub passes shopLookUp kind and browser site across SendGate",
                hub.contains("replayingShopLookUp = item.shopLookUp;")
                        && hub.contains("replayingShopBrowserSite = item.shopBrowserSite;")
                        && hub.contains("ses.shopLookUpRun = finalShopLookUp;")
                        && hub.contains("boolean currentShopLookUp()"));
        assertTrue("Check in browser folds bubble, Try another shop keeps it open",
                ShopChoiceCard.foldsOnTap(true) && !ShopChoiceCard.foldsOnTap(false));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("Tools folds bubble before opening browser and passes shopLookUp kind to payRefusal",
                tools.contains("svc.collapseBubble();")
                        && tools.contains("SearchWatch.payRefusal(hub.currentRequest(), hub.currentShopLookUp())")
                        && tools.contains("isHomeLauncher(prevPkg)")
                        && tools.contains("GLOBAL_ACTION_HOME"));
    }

    @Test
    public void searchSnippetPriceWithoutShopToolsGetsUnconfirmedWarningWhileNonSearchStaysUntouched() {
        SearchWatch searched = new SearchWatch("Find Luma K7 price", T0);
        searched.sawSearch();
        String snippet = "Search snippets list Luma K7 at ₹24,999 on BazaarOne.";
        assertEquals(snippet + "\n" + SearchWatch.UNCONFIRMED, searched.formatShopAnswer(snippet));

        SearchWatch math = new SearchWatch("How much does a 15% tip cost on ₹1,000?", T0);
        String tip = "A 15% tip on ₹1,000 is ₹150.";
        assertEquals("non-search tip answer untouched", tip, math.formatShopAnswer(tip));

        SearchWatch news = new SearchWatch("Search for news about the $1 billion fine", T0);
        news.sawSearch();
        String newsAns = "The fine is $1 billion.";
        assertEquals("non-shopping search untouched", newsAns, news.formatShopAnswer(newsAns));
    }

    @Test
    public void plainShopFetchAndShowPricesNeverTriggerPhoneControlAndBackgroundModeSkipsBrowserFallback() throws Exception {
        assertFalse("read_shop_page does not trigger Using your phone",
                MayaService.usesPhoneScreen(ShopPage.TOOL, false));
        assertFalse("show_prices does not trigger Using your phone",
                MayaService.usesPhoneScreen(ShopPage.SHOW_PRICES_TOOL, false));
        assertTrue("opening the phone browser does trigger Using your phone",
                MayaService.usesPhoneScreen("open_url", false));
        assertFalse("background display never triggers Using your phone",
                MayaService.usesPhoneScreen("open_url", true));

        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertTrue("onToolActivity gates control.onActivity on usesPhoneScreen",
                svc.contains("if (usesPhoneScreen(tool, background))"));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("readShopPageInBrowser skips when Background mode is on and only activates control before opening Chrome",
                tools.contains("Background.onFor(svc, caller)")
                        && tools.contains("svc.onToolActivity(\"open_url\", false);"));
    }

    @Test
    public void searchWatchConcurrentMcpAndMainThreadAccessDoesNotThrowOrCorrupt() throws Exception {
        final SearchWatch w = new SearchWatch("Compare Luma K7 prices", T0);
        final ShopPage.Result p1 = readHtml("https://www.bazaarone.example/dp/B0K7",
                "<html><body><h1>Luma K7</h1><div>₹24,999</div></body></html>");
        final ShopPage.Result p2 = readHtml("https://www.shopkart.example/luma-k7/p/itm1",
                "<html><body><h1>Luma K7</h1><div>₹25,499</div></body></html>");
        final java.util.concurrent.atomic.AtomicReference<Throwable> err = new java.util.concurrent.atomic.AtomicReference<>();

        Thread mcp = new Thread(() -> {
            try {
                for (int i = 0; i < 200; i++) {
                    w.recordShopPage((i & 1) == 0 ? p1 : p2);
                    w.recordSearchUrls("https://www.megamart.example/luma-k7/p/" + i);
                    w.exchangeGuard();
                }
            } catch (Throwable t) {
                err.compareAndSet(null, t);
            }
        });
        Thread main = new Thread(() -> {
            try {
                for (int i = 0; i < 200; i++) {
                    String id = "step-" + i;
                    w.pageReading(id, "https://www.bazaarone.example/dp/B0K7");
                    w.pageResult(id, false);
                    w.sawUrl("https://www.megamart.example/luma-k7");
                    w.screenRead();
                    w.due(T0 + i * 1_000L);
                    w.reminder(T0 + SearchWatch.LIMIT_MS);
                    w.sites();
                    w.twoShops();
                }
            } catch (Throwable t) {
                err.compareAndSet(null, t);
            }
        });
        mcp.start();
        main.start();
        mcp.join(5_000);
        main.join(5_000);
        assertNull("no concurrent exception on SearchWatch", err.get());
        assertTrue(w.twoShops());
        assertTrue(w.sites() >= 1);

        String sessions = TestFiles.read("src/main/java/app/maya/Sessions.java");
        assertTrue("Session.search and shopBrowserOnceSite are volatile",
                sessions.contains("transient volatile SearchWatch search;")
                        && sessions.contains("transient volatile String shopBrowserOnceSite;"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("consumeShopBrowserAllow is synchronized",
                hub.contains("synchronized boolean consumeShopBrowserAllow("));
    }

    @Test
    public void threeLineExchangeOfferKeepsExchangeUpToNeverSubtractsAndDeduplicatesBankOffer() throws Exception {
        String url = "https://www.flipkart.example/nova-x10/p/itm3line";
        String pageText = "Nova X10 (512 GB, Slate Gray)\n"
                + "₹1,41,999\n"
                + "₹1,37,999\n"
                + "with Bank offer\n"
                + "Upto\n"
                + "₹70,150\n"
                + "Off on Exchange";
        ShopPage.Result r = ShopPage.read(url, PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(403, "", "", "HTTP 403"),
                (u, ms) -> ShopPage.PhoneReply.success(u, pageText));
        assertTrue("page read via browser fallback", r.ok);

        SearchWatch w = new SearchWatch("Find Nova X10 512 GB price", T0);
        w.recordShopPage(r);

        // Exchange amount is never subtracted (neither from ₹1,41,999 nor from ₹1,37,999) and never used as price.
        assertTrue("subtracts exchange from price refused", w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", url).put("price", "₹71,849"))).startsWith("Refused:"));
        assertTrue("subtracts exchange from bank price refused", w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", url).put("price", "₹67,849"))).startsWith("Refused:"));
        assertTrue("exchange-up-to figure as price refused", w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", url).put("price", "₹70,150"))).startsWith("Refused:"));
        assertTrue("ExchangeGuard active from 3-line exchange block", w.exchangeGuard().active());
        assertFalse("subtracted figure scrubbed from reply",
                w.formatShopAnswer("Nova X10 is ₹1,41,999. Effective price is ₹71,849.").contains("71,849"));

        // Valid show_prices keeps "Exchange available, up to ₹70,150" and prints "with bank offer" only once.
        String ok = w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", url)
                .put("price", "₹1,41,999")
                .put("bank_price", "₹1,37,999")
                .put("bank_note", "with Bank offer")
                .put("exchange_up_to", "₹70,150")));
        assertTrue("valid price accepted: " + ok, ok.contains("Price list ready (1)"));
        String rendered = w.formatShopAnswer("Flipkart has it in stock.");
        assertTrue("renders bank offer once without redundant parenthetical: " + rendered,
                rendered.contains("₹1,37,999 with bank offer")
                        && !rendered.contains("(with Bank offer)")
                        && !rendered.toLowerCase(java.util.Locale.ROOT).contains("with bank offer (with bank offer)"));
        assertTrue("keeps 3-line exchange up-to line: " + rendered,
                rendered.contains("\nExchange available, up to ₹70,150"));
        assertFalse("never includes subtracted exchange amounts: " + rendered,
                rendered.contains("71,849") || rendered.contains("67,849"));

        // A bank note carrying a card name after "with Bank offer:" keeps the card name without repeating the phrase.
        ShopPage.ShowPricesResult withCard = ShopPage.buildPriceList(
                new JSONArray().put(new JSONObject()
                        .put("url", url)
                        .put("price", "₹1,41,999")
                        .put("bank_price", "₹1,37,999")
                        .put("bank_note", "with Bank offer: SampleBank card")
                        .put("exchange_up_to", "₹70,150")),
                java.util.Collections.singletonMap(r.url, r),
                java.util.Collections.emptySet());
        assertNotNull(withCard.list);
        assertTrue("keeps card detail without repeating bank offer: " + withCard.list.text,
                withCard.list.text.contains("₹1,37,999 with bank offer (SampleBank card)"));
    }

    @Test
    public void searchSnippetExchangeShownForSameProductOnlyAndNeverSubtractedOrCarriedAcross() throws Exception {
        String amzUrl = "https://www.amazon.example/dp/B0NOVA256G";
        String flipUrl = "https://www.flipkart.example/nova-x10/p/itm1?pid=NV512";
        String searchListingUrl = "https://www.amazon.example/s?k=nova+x10";
        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        w.recordSearchUrls(
                "1. Nova X10 5G (512 GB) - Amazon\n"
                        + amzUrl + "\n"
                        + "Price ₹1,24,999. Exchange offer: Up to ₹28,000 off on old phone.\n\n"
                        + "2. Nova X10 Pro 5G (512 GB) - Flipkart\n"
                        + "https://www.flipkart.example/nova-x10-pro/p/itm9?pid=PR512\n"
                        + "Price ₹1,59,999. Exchange offer Up to ₹45,000 off.\n\n"
                        + "3. Nova X10 (256 GB) - Flipkart\n"
                        + "https://www.flipkart.example/nova-x10/p/itm1?pid=NV256\n"
                        + "Exchange offer Up to ₹18,000.\n\n"
                        + "4. Nova X10 search results\n"
                        + searchListingUrl + "\n"
                        + "Exchange offer Up to ₹35,000.");

        // Opened Amazon page omits exchange text; Flipkart 512 GB opened page also has no exchange text.
        w.recordShopPage(readHtml(amzUrl, "<html><body><h1>Nova X10 5G (512 GB)</h1><div>₹1,24,999</div></body></html>"));
        w.recordShopPage(readHtml(flipUrl, "<html><body><h1>Nova X10 5G (512 GB)</h1><div>₹1,29,999</div></body></html>"));

        // Subtracted search-snippet exchange (1,24,999 - 28,000 = 96,999) MUST be refused.
        String subRefusal = w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", amzUrl).put("name", "Nova X10 5G").put("variant", "512 GB").put("price", "₹96,999")));
        assertTrue("subtracted search exchange refused: " + subRefusal,
                subRefusal.startsWith("Refused:") && subRefusal.toLowerCase(java.util.Locale.ROOT).contains("exchange"));

        // Valid real prices: Amazon gets its own ₹28,000 (even when AI omits exchange_up_to); Flipkart gets none
        // (Pro snippet & 256 GB variant snippet & Amazon's amount must NOT carry to Flipkart 512 GB).
        String ok = w.showPrices(new JSONArray()
                .put(new JSONObject().put("url", amzUrl).put("name", "Nova X10 5G").put("variant", "512 GB").put("price", "₹1,24,999"))
                .put(new JSONObject().put("url", flipUrl).put("name", "Nova X10 5G").put("variant", "512 GB").put("price", "₹1,29,999")));
        assertTrue(ok.contains("Price list ready (2)"));
        String saved = w.formatShopAnswer("Prices checked.");
        assertTrue("shows Amazon search exchange: " + saved, saved.contains("Exchange available, up to ₹28,000 (Amazon)"));
        assertFalse("never carries Pro/256GB/Amazon exchange to Flipkart: " + saved, saved.contains("(Flipkart)"));
        assertFalse("never leaks 45,000 or 18,000 or 35,000: " + saved,
                saved.contains("45,000") || saved.contains("18,000") || saved.contains("35,000"));

        // Search-only result with unambiguous snippet exchange shows note too and still blocks subtraction.
        SearchWatch searchOnly = new SearchWatch("Find Nova X10 price", T0);
        searchOnly.recordSearchUrls(amzUrl + "\nNova X10 5G (512 GB) Price ₹1,24,999. Exchange offer Up to ₹28,000.");
        assertTrue(searchOnly.showPrices(new JSONArray().put(new JSONObject()
                .put("url", amzUrl).put("name", "Nova X10 5G").put("variant", "512 GB").put("price", "₹96,999")))
                .startsWith("Refused:"));
        assertTrue(searchOnly.showPrices(new JSONArray().put(new JSONObject()
                .put("url", amzUrl).put("name", "Nova X10 5G").put("variant", "512 GB").put("price", "₹1,24,999")))
                .contains("Price list ready (1)"));
        String searchSaved = searchOnly.formatShopAnswer("Seen online.");
        assertTrue("search-only shows exchange up to: " + searchSaved, searchSaved.contains("Exchange available, up to ₹28,000"));
    }
}
