package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.InetAddress;

/**
 * Plain-Java tests for Section B (simple per-page exchange guard, whole-sentence drop, non-shop isolation,
 * incremental live sentence filter, and fallback behavior).
 */
public class ExchangeGuardTest {
    private static final long T0 = 10_000;
    private static final ShopPage.Resolver PUBLIC_DNS = host ->
            new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};

    private static ShopPage.Result readHtml(String url, String html) {
        return ShopPage.read(url, PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", html, ""), null);
    }

    @Test
    public void priceOfShopAEqualToPMinusXOfShopBStaysAndShopBXNeverCombinesWithShopAP() {
        // Shop A real price is ₹70,000 (equals Shop B's P - X = 1,40,000 - 70,000) and Shop A also has ₹1,00,000.
        ShopPage.Result shopA = readHtml("https://shopa.example/nova",
                "<html><body><h1>Nova X10</h1><div>₹70,000</div><div>₹1,00,000</div><div>In stock</div></body></html>");
        // Shop B has ₹1,40,000 and exchange up to ₹70,000 (P - X = 70,000), plus ₹1,50,000 (P - X = 80,000).
        ShopPage.Result shopB = readHtml("https://shopb.example/nova",
                "<html><body><h1>Nova X10</h1><div>₹1,40,000</div><div>₹1,50,000</div>"
                        + "<div>Exchange offer Up to ₹70,000</div><div>In stock</div></body></html>");
        assertTrue(shopA.ok && shopB.ok);

        SearchWatch w = new SearchWatch("Compare Nova X10 prices", T0);
        w.recordShopPage(shopA);
        w.recordShopPage(shopB);

        // 1. Price of Shop A (₹70,000) equals P_B - X_B (1,40,000 - 70,000) -> MUST STAY!
        String shopAPrice = "Shop A sells it for ₹70,000. Shop B sells it for ₹1,40,000.";
        assertEquals("price of shop A equal to P minus X of shop B stays",
                shopAPrice, w.formatShopAnswer(shopAPrice));

        // 2. Shop A's P (₹1,00,000) minus Shop B's X (₹70,000) = ₹30,000 -> NEVER forbidden!
        String crossShop = "An accessory costs ₹30,000. Shop B sells the phone for ₹1,40,000.";
        assertEquals("one shop's X is never combined with another shop's P",
                crossShop, w.formatShopAnswer(crossShop));

        // 3. Shop B's own P - X (₹1,50,000 - ₹70,000 = ₹80,000, not a real price anywhere) IS dropped as a whole sentence.
        String bad = "Shop B sells it for ₹1,50,000. With exchange it drops to ₹80,000. Shop A has it for ₹70,000.";
        assertEquals("Shop B sells it for ₹1,50,000. Shop A has it for ₹70,000.", w.formatShopAnswer(bad));
    }

    @Test
    public void genuineBankPriceEqualToPMinusXStays() {
        ShopPage.Result shop = readHtml("https://shop1.example/nova",
                "<html><body><h1>Nova X10</h1>"
                        + "<div>₹1,00,000</div>"
                        + "<div>Bank offer: ₹10,000 instant discount on SampleBank card</div>"
                        + "<div>Buy at ₹90,000 with SampleBank card</div>"
                        + "<div>Exchange offer: Up to ₹10,000</div>"
                        + "<div>In stock</div></body></html>");
        assertTrue(shop.ok);

        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        w.recordShopPage(shop);

        String bankAns = "ShopOne lists it at ₹1,00,000, or ₹90,000 with SampleBank card.";
        assertEquals("genuine bank price equal to P - X stays", bankAns, w.formatShopAnswer(bankAns));

        // P - B - X (1,00,000 - 10,000 - 10,000 = 80,000) is still forbidden and drops the whole sentence.
        String subBoth = "ShopOne lists it at ₹1,00,000. With card and exchange it is ₹80,000.";
        assertEquals("ShopOne lists it at ₹1,00,000.", w.formatShopAnswer(subBoth));
    }

    @Test
    public void nonShopAnswersAreNeverTouchedWhateverWordsTheQuestionHas() {
        // 1. "how much water should I drink"
        SearchWatch water = new SearchWatch("how much water should I drink", T0);
        String waterAns = "Most adults need about 2 to 3 litres of water a day, or ₹0 from the tap.";
        assertEquals(waterAns, water.formatShopAnswer(waterAns));
        assertEquals(waterAns, water.markUnconfirmed(waterAns));
        assertFalse(water.exchangeGuard().active());

        // 2. A tip calculation (even with shopping-like words like "cost" or "how much")
        SearchWatch tip = new SearchWatch("How much does a 15% tip cost on ₹1,000?", T0);
        String tipAns = "A 15% tip on ₹1,000 is ₹150, so the total is ₹1,150.";
        assertEquals(tipAns, tip.formatShopAnswer(tipAns));
        assertEquals(tipAns, tip.markUnconfirmed(tipAns));

        // 3. An answer that is only a link (even on a question naming "price")
        SearchWatch linkOnly = new SearchWatch("Where can I see the passport price list?", T0);
        String linkAns = "https://portal.example/passport-fees";
        assertEquals(linkAns, linkOnly.formatShopAnswer(linkAns));
        assertEquals(linkAns, linkOnly.markUnconfirmed(linkAns));
    }

    @Test
    public void wholeSentenceOrListLineDroppedAndFallbackUsesListOrShopLine() throws Exception {
        ShopPage.Result shop = readHtml("https://www.amazon.example/dp/B01",
                "<html><body><h1>Nova X10 512 GB</h1>"
                        + "<div>₹1,41,999</div>"
                        + "<div>Exchange offer Up to ₹70,150</div>"
                        + "<div>In stock</div></body></html>");
        assertTrue(shop.ok);

        // 1. List line containing forbidden figure is dropped as a whole line; never cut inside a sentence.
        SearchWatch w1 = new SearchWatch("Find Nova X10 price", T0);
        w1.recordShopPage(shop);
        String multiline = "Amazon has it at ₹1,41,999.\n- With exchange: ₹71,849\nExchange is available, up to ₹70,150.";
        assertEquals("Amazon has it at ₹1,41,999.\nExchange is available, up to ₹70,150.",
                w1.formatShopAnswer(multiline));

        // 2. Nothing left and NO price list -> "<Shop>: ₹P. Exchange available, up to ₹X."
        SearchWatch w2 = new SearchWatch("Find Nova X10 price", T0);
        w2.recordShopPage(shop);
        String onlyBad = "With exchange the phone drops to ₹71,849.";
        assertEquals("Amazon: ₹1,41,999. Exchange available, up to ₹70,150.",
                w2.formatShopAnswer(onlyBad));

        // 3. Nothing left and show_prices list exists -> the list under it IS the answer.
        SearchWatch w3 = new SearchWatch("Find Nova X10 price", T0);
        w3.recordShopPage(shop);
        JSONArray items = new JSONArray().put(new JSONObject()
                .put("url", "https://www.amazon.example/dp/B01")
                .put("name", "Nova X10 512 GB")
                .put("price", "₹1,41,999")
                .put("exchange_up_to", "₹70,150"));
        w3.showPrices(items);
        String withList = w3.formatShopAnswer(onlyBad);
        assertTrue("list itself is the answer when nothing is left", withList.startsWith("L1  ₹1,41,999  [Amazon]("));
        assertFalse("subtracted figure absent", withList.contains("71,849"));
        assertTrue("separate exchange line present", withList.contains("Exchange available, up to ₹70,150"));
    }

    @Test
    public void approvedRealExchangeStaysAndHasNoAiSwitch() throws Exception {
        ShopPage.Result shop = readHtml("https://shop1.example/nova",
                "<html><body><h1>Nova X10</h1><div>₹1,41,999</div>"
                        + "<div>Bank offers: ₹4,000 off on SampleBank Credit Card</div>"
                        + "<div>Exchange offer Up to ₹70,150</div></body></html>");
        assertTrue(shop.ok);

        SearchWatch w = new SearchWatch("Find Nova X10 exchange price", T0);
        w.recordShopPage(shop);
        w.recordApprovedRealExchange(70150L);

        String ans = "ShopOne lists it at ₹1,41,999. With your approved phone value of ₹70,150 it is ₹67,849.";
        assertEquals("approved real exchange stays", ans, w.formatShopAnswer(ans));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertFalse("AI cannot set approved exchange via Tools", tools.contains("recordApprovedRealExchange"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertFalse("ChatHub does not grant AI-settable exchange bypass", hub.contains("recordApprovedRealExchange"));
    }

    @Test
    public void liveFilterShowsOnlyFinishedSentencesOnceWithXAndPassesThroughWithoutX() throws Exception {
        // Without X: passes through immediately without holding open text.
        ShopPage.LiveFilter pass = new ShopPage.LiveFilter();
        assertEquals("Half a sentence", pass.append("Half a sentence", ShopPage.ExchangeGuard.INACTIVE));
        assertEquals(0, pass.checkedSentences());

        // With X: holds unfinished sentence, checks each finished sentence exactly once.
        ShopPage.Result shop = readHtml("https://shop1.example/nova",
                "<html><body><h1>Nova X10</h1><div>₹1,41,999</div><div>Exchange offer Up to ₹70,150</div></body></html>");
        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        w.recordShopPage(shop);
        ShopPage.ExchangeGuard guard = w.exchangeGuard();
        assertTrue(guard.active());

        ShopPage.LiveFilter live = new ShopPage.LiveFilter();
        assertEquals("", live.append("ShopOne has it at ₹1,41,999", guard));
        assertEquals("ShopOne has it at ₹1,41,999. ", live.append(". ", guard));
        assertEquals(1, live.checkedSentences());
        assertEquals("ShopOne has it at ₹1,41,999. ", live.append("After exchange it is ₹71,849. ", guard));
        assertEquals(2, live.checkedSentences());
        live.append("In stock.", guard);
        assertEquals("ShopOne has it at ₹1,41,999. In stock.", live.finish(guard));
        assertEquals("each sentence checked exactly once", 3, live.checkedSentences());

        // Source checks: ChatHub uses formatShopAnswer, spokenShopAnswer, and incremental LiveFilter.
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        int fmt = hub.indexOf("text = sw.formatShopAnswer(text);");
        int saved = hub.indexOf("sessions.add(ses, kind, text, files);");
        int speak = hub.indexOf("Voice.speakFor(app, ses.id, spoken);", fmt);
        assertTrue("formatShopAnswer runs before saving and speaking", fmt > 0 && fmt < saved && fmt < speak);
        assertTrue("liveReply uses incremental LiveFilter",
                hub.contains("ses.liveFilter = new ShopPage.LiveFilter()")
                        && hub.contains("ses.liveFilter.append(delta, guard)"));
    }

    @Test
    public void guardBlocksSubtractedSearchExchangePerProductWithoutCarryingAcrossShops() throws Exception {
        String shop1Url = "https://shop1.example/dp/B0X10MATCH";
        String shop2Url = "https://shop2.example/nova-x10";
        SearchWatch w = new SearchWatch("Find Nova X10 price", T0);
        w.recordSearchUrls(shop1Url + "\nNova X10 (512 GB) — ₹1,24,999. Exchange offer Up to ₹28,000.");
        w.recordShopPage(readHtml(shop1Url, "<html><body><h1>Nova X10 (512 GB)</h1><div>₹1,24,999</div></body></html>"));
        w.recordShopPage(readHtml(shop2Url, "<html><body><h1>Nova X10 (512 GB)</h1><div>₹1,30,000</div></body></html>"));
        w.showPrices(new JSONArray()
                .put(new JSONObject().put("url", shop1Url).put("name", "Nova X10").put("variant", "512 GB").put("price", "₹1,24,999"))
                .put(new JSONObject().put("url", shop2Url).put("name", "Nova X10").put("variant", "512 GB").put("price", "₹1,30,000")));

        ShopPage.ExchangeGuard guard = w.exchangeGuard();
        assertTrue(guard.active());
        assertTrue("blocks shop1 price - shop1 search exchange (124999 - 28000 = 96999)", guard.hasForbidden("₹96,999"));
        assertFalse("does NOT carry shop1 exchange onto shop2 (130000 - 28000 = 102000)", guard.hasForbidden("₹1,02,000"));
    }
}
