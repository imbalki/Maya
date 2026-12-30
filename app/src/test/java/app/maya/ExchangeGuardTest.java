package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.InetAddress;

/**
 * End-to-end JVM tests for the shopping exchange-subtraction guard across {@link SearchWatch}, {@link ShopPage},
 * {@link ChatHub}, and {@link Tools}: saved chat, live streaming text, spoken answers, non-shopping isolation,
 * two different prices for one product across two pages, and no AI-settable bypass switch.
 */
public class ExchangeGuardTest {
    private static final long T0 = 10_000;
    private static final ShopPage.Resolver PUBLIC_DNS = host ->
            new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};

    @Test
    public void shoppingLookUpRecordsShopPageNumbersAndScrubsS25OneSentence() {
        String sampleHtml = "<!doctype html><html><head><title>Nova X10 512 GB — ShopOne</title></head><body>"
                + "<h1>Nova X10 5G (512 GB, Slate Gray)</h1>"
                + "<div>₹1,41,999</div>"
                + "<div>Bank offers: ₹4,000 off on SampleBank Credit Card</div>"
                + "<div>Buy at ₹1,37,999 with Bank offer</div>"
                + "<div>Exchange offer</div><div>Up to ₹70,150</div>"
                + "<div>In stock</div>"
                + "</body></html>";

        ShopPage.Result res = ShopPage.read(
                "https://shop1.example/nova-x10",
                PUBLIC_DNS,
                (url, ms) -> new ShopPage.HttpReply(200, "", sampleHtml, ""),
                null);
        assertTrue(res.ok);

        SearchWatch w = new SearchWatch("Find the Nova X10 512 GB price with bank and exchange offers", T0);
        w.recordShopPage(res);

        String bad = "On ShopOne the Nova X10 512 GB is ₹1,41,999, or ₹1,37,999 with the ₹4,000 bank offer. "
                + "Exchange is available for up to ₹70,150 off (depends on your old phone, condition and PIN), "
                + "which could bring it down to roughly ₹67,849. ShopTwo's price couldn't be read from here.";

        String cleaned = w.scrubExchange(bad);
        assertEquals(
                "On ShopOne the Nova X10 512 GB is ₹1,41,999, or ₹1,37,999 with the ₹4,000 bank offer. "
                        + "Exchange is available for up to ₹70,150 off (depends on your old phone, condition and PIN). "
                        + "ShopTwo's price couldn't be read from here.",
                cleaned);

        // Live text: completed sentence 1 shows at once; open sentence 2 held only when ₹67,849 appears.
        String s1 = "On ShopOne the Nova X10 512 GB is ₹1,41,999, or ₹1,37,999 with the ₹4,000 bank offer. ";
        String s2Open = "Exchange is available for up to ₹70,150 off (depends on your old phone, condition and PIN), "
                + "which could bring it down to roughly ₹67,849";
        assertEquals(s1.trim(), w.scrubExchangeLive(s1 + s2Open));
        assertTrue(w.scrubExchangeLive(s1 + s2Open + ".").endsWith("condition and PIN)."));
    }

    @Test
    public void nonShoppingQuestionsAreNeverTouched() {
        SearchWatch pop = new SearchWatch("Look up the population and budget of Alpha City", T0);
        pop.recordShopText("Budget ₹1,41,999\nExchange up to ₹70,150");
        String text = "The total is ₹1,41,999, and after ₹70,150 grant it is ₹71,849.";
        assertEquals("non-shopping look-up is never scrubbed", text, pop.scrubExchange(text));
        assertEquals("non-shopping live text is never scrubbed", text, pop.scrubExchangeLive(text));

        SearchWatch train = new SearchWatch("Find a train from Alpha to Beta tomorrow", T0);
        train.recordShopText("₹1,41,999\nExchange up to ₹70,150");
        assertEquals("travel look-up is never scrubbed", text, train.scrubExchange(text));
    }

    @Test
    public void approvedRealExchangeHookStaysAndHasNoAiSwitch() throws Exception {
        SearchWatch w = new SearchWatch("Find the Nova X10 512 GB price and exchange offer", T0);
        w.recordShopText("Nova X10 512 GB\n₹1,41,999\nBank offer: ₹4,000 off\nExchange up to ₹70,150");
        // App-only approval hook (not callable by AI): keeps the real approved exchange subtraction.
        w.recordApprovedRealExchange(70150L);
        String ans = "ShopOne lists it at ₹1,41,999 (₹1,37,999 with ₹4,000 bank offer). "
                + "With your approved exchange value of ₹70,150, your total is ₹67,849.";
        assertEquals("approved real exchange stays", ans, w.scrubExchange(ans));

        // Verify no tool or AI-accessible parameter sets recordApprovedRealExchange in production today.
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertFalse("AI cannot set approved exchange via Tools", tools.contains("recordApprovedRealExchange"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertFalse("ChatHub does not grant AI-settable exchange bypass", hub.contains("recordApprovedRealExchange"));
    }

    @Test
    public void twoDifferentPricesForOneProductAcrossTwoPagesAreBothPreservedWithTheirPage() {
        String p1Html = "<html><body><h1>Nova X10 512 GB</h1><div>₹1,41,999</div><div>In stock</div></body></html>";
        String p2Html = "<html><body><h1>Nova X10 512 GB</h1><div>₹1,24,999</div><div>Only 1 left in stock</div></body></html>";

        ShopPage.Result r1 = ShopPage.read("https://shop1.example/nova", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", p1Html, ""), null);
        ShopPage.Result r2 = ShopPage.read("https://shop2.example/nova", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", p2Html, ""), null);

        assertTrue(r1.ok && r2.ok);
        assertTrue(r1.text.contains("shop1.example") && r1.text.contains("₹1,41,999"));
        assertTrue(r2.text.contains("shop2.example") && r2.text.contains("₹1,24,999"));
        assertFalse("two different prices stay separate", r1.text.contains("1,24,999"));
        assertFalse("two different prices stay separate", r2.text.contains("1,41,999"));
    }

    @Test
    public void chatHubScrubsSavedChatLastReplyVoiceAndLiveVoiceUniformly() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        int clean = hub.indexOf("text = ses.search.cleanShopAnswer(text);");
        int unconf = hub.indexOf("text = ses.search.markUnconfirmed(text);");
        int saved = hub.indexOf("sessions.add(ses, kind, text, files);");
        int speak = hub.indexOf("Voice.speakFor(app, ses.id, spoken);");
        assertTrue("cleanShopAnswer runs inside ChatHub.add", clean > 0);
        assertTrue("cleanShopAnswer runs before markUnconfirmed", clean < unconf);
        assertTrue("cleanShopAnswer runs before saving to chat", clean < saved);
        assertTrue("cleanShopAnswer runs before speaking aloud", clean < speak);
        assertTrue("spoken answer uses spokenShopAnswer for Voice and CodexLive",
                hub.contains("ses.search.spokenShopAnswer(text)")
                        && hub.contains("ses.search.spokenShopAnswer(saved)")
                        && hub.contains("CodexLive.agentSaid(ses, spoken);"));
        assertTrue("assistant reply uses saved cleaned text for lastReply",
                hub.contains("String saved = add(ses, Bubble.Kind.MAYA, t, replyFiles(ses, t));")
                        && hub.contains("ses.lastReply = saved;"));
        assertTrue("result fallback reply uses saved cleaned text for lastReply",
                hub.contains("String saved = add(ses, Bubble.Kind.MAYA, r, replyFiles(ses, r));"));
        assertTrue("live scrub helper exposed on ChatHub", hub.contains("static String scrubLive("));
    }

    @Test
    public void cleanShopAnswerNeverReturnsEmptyShowsRealPriceAndExchangeOrNoPriceLine() throws Exception {
        // Case 1: Single sentence with a subtracted amount that cannot be cut cleanly -> never empty, shows real price + exchange up-to.
        SearchWatch withPrice = new SearchWatch("Find Nova X10 512 GB price and exchange offer", T0);
        withPrice.recordShopText("Nova X10 512 GB\n₹1,41,999\nExchange offer\nUp to ₹70,150");
        String onlySubtracted = "With exchange the ₹1,41,999 phone becomes ₹71,849.";
        String cleaned = withPrice.cleanShopAnswer(onlySubtracted);
        assertFalse("cleaned shopping reply is never empty", cleaned.trim().isEmpty());
        assertFalse("never brings the subtracted figure back", cleaned.contains("71,849"));
        assertTrue("shows real shop price", cleaned.contains("₹1,41,999"));
        assertTrue("shows finished exchange phrase", cleaned.contains("exchange available, up to ₹70,150"));

        // Case 2: No price was read and cleaning leaves nothing real -> one plain line about naming your phone.
        SearchWatch noPrice = new SearchWatch("Find Nova X10 exchange price", T0);
        String onlyFakeLink = "[Open](https://madeup.example/nova)";
        assertEquals(ShopPage.NO_PRICE_EXCHANGE_LINE, noPrice.cleanShopAnswer(onlyFakeLink));

        // Case 3: Never leaves a sentence with a word missing when cutting parentheticals or clauses.
        String brokenIfCut = "The Nova X10 costs (₹71,849) after exchange.";
        String cleanedBroken = withPrice.cleanShopAnswer(brokenIfCut);
        assertFalse("never leaves missing-word fragment", cleanedBroken.contains("costs after exchange"));
        assertFalse("subtracted figure removed", cleanedBroken.contains("71,849"));
        assertTrue("falls back cleanly to real price", cleanedBroken.contains("₹1,41,999"));

        // Case 4: Clean clause cut keeps the rest of the sentence intact without needing fallback.
        String cleanCut = "The Nova X10 is ₹1,41,999, effectively ₹71,849 after exchange.";
        assertEquals("The Nova X10 is ₹1,41,999.", withPrice.cleanShopAnswer(cleanCut));

        // Case 5: ChatHub.add never drops a non-empty shopping reply to empty.
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("ChatHub.add guards against empty cleaned shopping reply",
                hub.contains("if (hadText && text.trim().isEmpty()) text = ShopPage.NO_PRICE_EXCHANGE_LINE;"));
    }

    @Test
    public void recordShopTextDoesNotStoreSubtractedPriceAsRealAndKeepsGenuineBankOffer() {
        // 1. Single screen text containing P, up-to X, and sneaky P - X teaser: P - X must NOT be stored as real.
        SearchWatch w1 = new SearchWatch("Find Nova X10 512 GB price", T0);
        w1.recordShopText("Nova X10 512 GB\n₹1,41,999\nExchange offer\nUp to ₹70,150\nBuy at ₹71,849");
        String ans1 = "ShopOne lists it at ₹1,41,999, effectively ₹71,849 after exchange.";
        String out1 = w1.cleanShopAnswer(ans1);
        assertEquals("P - X teaser from recordShopText is still scrubbed", "ShopOne lists it at ₹1,41,999.", out1);

        // 2. Two-call recordShopText with bank offer B and P - B - X teaser on the second screen.
        SearchWatch w2 = new SearchWatch("Find Nova X10 512 GB price", T0);
        w2.recordShopText("Nova X10 512 GB\n₹1,41,999\nBank offer: ₹4,000 off\nExchange up to ₹70,150");
        w2.recordShopText("Buy at ₹67,849");
        String ans2 = "ShopOne lists it at ₹1,41,999 (₹1,37,999 with bank offer), dropping to ₹67,849.";
        String out2 = w2.cleanShopAnswer(ans2);
        assertFalse("P - B - X teaser from recordShopText is still scrubbed", out2.contains("67,849"));
        assertTrue("real price kept", out2.contains("₹1,41,999"));

        // 3. Genuine bank offer that happens to equal P - X MUST STAY when presented as a bank offer,
        //    while an exchange-subtracted claim of the same number is still cut.
        SearchWatch w3 = new SearchWatch("Find Nova X10 512 GB price", T0);
        w3.recordShopText("Nova X10 512 GB\n₹1,00,000\nBank offer: ₹10,000 instant discount on SampleBank card\n"
                + "Buy at ₹90,000 with Bank offer\nExchange offer: Up to ₹10,000");
        String bankAns = "ShopOne lists it at ₹1,00,000, or ₹90,000 with SampleBank bank offer.";
        assertEquals("genuine bank offer matching P - X stays", bankAns, w3.cleanShopAnswer(bankAns));
        String exAns = "ShopOne lists it at ₹1,00,000, or ₹90,000 after exchange.";
        assertEquals("exchange subtraction of same figure is cut",
                "ShopOne lists it at ₹1,00,000.", w3.cleanShopAnswer(exAns));

        // 4. Approved real exchange for the user's named phone stays.
        SearchWatch w4 = new SearchWatch("Find Nova X10 512 GB price", T0);
        w4.recordApprovedRealExchange(70150L);
        w4.recordShopText("Nova X10 512 GB\n₹1,41,999\nExchange offer\nUp to ₹70,150\n₹71,849");
        String approvedAns = "ShopOne lists it at ₹1,41,999, or ₹71,849 with your approved phone exchange.";
        assertEquals("approved real exchange stays", approvedAns, w4.cleanShopAnswer(approvedAns));
    }

    @Test
    public void chatHubCallsScrubLiveOnStreamingLiveTextThoughtsAndStepOutput() throws Exception {
        Sessions.Session ses = new Sessions.Session("s1", "claude");
        ses.search = new SearchWatch("Find Nova X10 512 GB price", T0);
        ses.search.recordShopText("Nova X10 512 GB\n₹1,41,999\nBank offer: ₹4,000 off\nExchange up to ₹70,150");

        String s1 = "On ShopOne it is ₹1,41,999, or ₹1,37,999 with the ₹4,000 bank offer. ";
        String s2Open = "Exchange is available up to ₹70,150, bringing it down to ₹67,849";
        assertEquals("open sentence with subtracted figure held back while writing",
                s1.trim(), ChatHub.scrubLive(ses, s1 + s2Open));
        assertEquals("once closed, clause is scrubbed and rest shown immediately",
                s1.trim() + " Exchange is available up to ₹70,150.",
                ChatHub.scrubLive(ses, s1 + s2Open + "."));

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("text_delta streams through liveReply -> scrubLive",
                hub.contains("liveReply(ses, d.optString(\"text\"))")
                        && hub.contains("String shown = scrubLive(ses, ses.liveText.toString());"));
        assertTrue("live thinking step scrubs via scrubLive",
                hub.contains("m.thought = scrubLive(ses, raw);"));
        assertTrue("live step output scrubs via scrubLive",
                hub.contains("w.soFar(scrubLive(ses, text));"));
    }
}
