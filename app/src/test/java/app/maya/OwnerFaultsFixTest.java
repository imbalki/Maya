package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Regression tests for the six phone-test faults:
 * 1. Direct open_chat tool for WhatsApp / WhatsApp Business (text & picture, never sends).
 * 2. Chat-shown screenshots reusable without re-taking + question-card own answers count for keepAsked.
 * 3. App-side enforcement of background / "just tell me" / do-not-open-apps requests.
 * 4. Broad product requests: at most one pre-search kind question card.
 * 5. Search-result-only prices for flights, trains, hotels and shops labelled "seen in search results, not checked", never "cheapest".
 * 6. Faster steady-screen settle for plain taps inside do_steps in the same non-browser app without weakening guards.
 */
public class OwnerFaultsFixTest {

    // ---------------------------------------------------------------- Fault 1: open_chat

    @Test
    public void fault1OpenChatResolvesAppsNumbersAndIntents() {
        assertEquals(OpenChat.WHATSAPP, OpenChat.resolvePackage("whatsapp"));
        assertEquals(OpenChat.WHATSAPP, OpenChat.resolvePackage("WhatsApp"));
        assertEquals(OpenChat.WHATSAPP, OpenChat.resolvePackage("com.whatsapp"));
        assertEquals(OpenChat.WHATSAPP, OpenChat.resolvePackage(""));
        assertEquals(OpenChat.WHATSAPP_BUSINESS, OpenChat.resolvePackage("whatsapp_business"));
        assertEquals(OpenChat.WHATSAPP_BUSINESS, OpenChat.resolvePackage("WhatsApp Business"));
        assertEquals(OpenChat.WHATSAPP_BUSINESS, OpenChat.resolvePackage("com.whatsapp.w4b"));
        assertNull(OpenChat.resolvePackage("telegram"));

        assertEquals("IN", OpenChat.pickRegion("in", "us", "gb"));
        assertEquals("US", OpenChat.pickRegion(null, "us", "gb"));
        assertEquals("GB", OpenChat.pickRegion("", "", "gb"));
        assertNull(OpenChat.pickRegion(null, "", "123"));

        assertEquals("15550101234", OpenChat.waDigits("+15550101234"));
        assertNull("number without country prefix is rejected", OpenChat.waDigits("5550101234"));
        assertEquals("15550101234@s.whatsapp.net", OpenChat.waJid("+15550101234"));
        assertEquals("https://wa.me/15550101234", OpenChat.waMeUrl("+15550101234", ""));
        assertEquals("https://wa.me/15550101234?text=On%20my%20way%21", OpenChat.waMeUrl("+15550101234", "On my way!"));

        OpenChat.Plan textPlan = OpenChat.buildPlan("whatsapp", "+15550101234", "See you soon", null);
        assertNotNull(textPlan);
        assertFalse(textPlan.withPicture);
        assertEquals(OpenChat.WHATSAPP, textPlan.pkg);
        assertEquals("https://wa.me/15550101234?text=See%20you%20soon", textPlan.waUrl);
        assertNull(textPlan.jid);

        OpenChat.Plan picPlan = OpenChat.buildPlan("whatsapp_business", "+15550101234", "Look here",
                "/root/.maya/sessions/c1/files/Maya_shown_1_1.jpg");
        assertNotNull(picPlan);
        assertTrue(picPlan.withPicture);
        assertEquals(OpenChat.WHATSAPP_BUSINESS, picPlan.pkg);
        assertEquals("15550101234@s.whatsapp.net", picPlan.jid);
        assertNull(picPlan.waUrl);
        assertEquals("Look here", picPlan.text);
    }

    @Test
    public void fault1OpenChatVerifiesChatOpenedAndNeverSends() {
        OpenChat.Check okText = OpenChat.verifyOpened(OpenChat.WHATSAPP, OpenChat.WHATSAPP,
                "Nora Example\nVideo call\nVoice call\nMessage\nVoice message", false, true);
        assertTrue(okText.ok);
        assertTrue(okText.message.contains("Nothing has been sent"));

        OpenChat.Check okPic = OpenChat.verifyOpened(OpenChat.WHATSAPP, OpenChat.WHATSAPP,
                "Add a caption\nSend", true, false);
        assertTrue(okPic.ok);
        assertTrue(okPic.message.contains("Nothing has been sent"));

        OpenChat.Check picker = OpenChat.verifyOpened(OpenChat.WHATSAPP, OpenChat.WHATSAPP,
                "Send to...\nFrequently contacted\nRecent chats\nNora Example", true, false);
        assertFalse("recipient picker is not a ready picture send screen", picker.ok);

        OpenChat.Check prefilledText = OpenChat.verifyOpened(OpenChat.WHATSAPP, OpenChat.WHATSAPP,
                "Nora Example\nEmoji\nOn my way\nSend", false, true);
        assertTrue("pre-filled text chat with emoji and send is open", prefilledText.ok);

        OpenChat.Check wrongApp = OpenChat.verifyOpened("com.example.other", OpenChat.WHATSAPP,
                "Message\nSend", false, false);
        assertFalse(wrongApp.ok);

        OpenChat.Check notOnWa = OpenChat.verifyOpened(OpenChat.WHATSAPP, OpenChat.WHATSAPP,
                "The phone number shared via url is invalid.\nOK", false, false);
        assertFalse(notOnWa.ok);

        OpenChat.Check homeList = OpenChat.verifyOpened(OpenChat.WHATSAPP, OpenChat.WHATSAPP,
                "WhatsApp\nChats\nUpdates\nCalls\nNew chat", false, false);
        assertFalse(homeList.ok);

        // FreshScreen attaches screen for open_chat on success, skips on "Not opened".
        assertTrue(FreshScreen.wanted(OpenChat.NAME, okText.message, false, true));
        assertFalse(FreshScreen.wanted(OpenChat.NAME, "Not opened: WhatsApp is not installed.", false, true));
    }

    @Test
    public void fault1OpenChatUsesContactLookupAndIsWiredEverywhere() throws Exception {
        ContactNames.Read book = ContactNames.Read.of(Arrays.asList(
                new ContactNames.Person("Nora Example", Collections.singletonList("+15550101234")),
                new ContactNames.Person("Nora Sample", Collections.singletonList("+15550105678"))));
        DirectRules.Found one = DirectRules.find("Nora Example", book, "reply to Nora Example", ContactNames.PLUS_ONLY, null);
        assertNull(one.why);
        assertEquals(1, one.targets.size());
        DirectRules.Found several = DirectRules.find("Nora", book, "reply to Nora", ContactNames.PLUS_ONLY, null);
        assertNull(several.why);
        assertEquals(2, several.targets.size());
        DirectRules.Found none = DirectRules.find("Zed Nobody", book, "reply to Zed Nobody", ContactNames.PLUS_ONLY, null);
        assertNotNull(none.why);

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("case OpenChat.NAME:"));
        assertTrue(tools.contains("\"jid\""));
        assertTrue(tools.contains("FilesProvider.shareFile("));
        assertTrue(tools.contains("FLAG_GRANT_READ_URI_PERMISSION"));
        assertTrue(tools.contains("setPackage(plan.pkg)"));
        assertTrue(tools.contains("OpenChat.verifyOpened("));

        String direct = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        assertTrue(direct.contains("resolveForChat("));
        assertTrue(direct.contains("OpenChat.pickRegion("));
        assertFalse("never log contacts", direct.contains("Log."));

        assertTrue(TestFiles.read("src/main/java/app/maya/ToolSwitch.java").contains("DirectPhone.OPEN_CHAT"));
        assertTrue(TestFiles.read("src/main/java/app/maya/Lite.java").contains("DirectPhone.OPEN_CHAT"));
        assertTrue(TestFiles.read("mcp-bridge/tools.json").contains("\"name\": \"open_chat\""));
        assertTrue(TestFiles.read("linux/maya-run").contains("phone_open_chat"));
        assertTrue(TestFiles.read("linux/maya-run").contains("\"open_chat\""));
        assertTrue(TestFiles.read("linux/system-prompt.md").contains("open_chat"));
        assertTrue(TestFiles.read("linux/system-prompt.md").contains("read the last messages of that chat first"));
        assertTrue(TestFiles.read("linux/lite-prompt.md").contains("phone_open_chat"));
        assertTrue(McpServer.INSTRUCTIONS.contains("open_chat"));
    }

    // ---------------------------------------------------------------- Fault 2: shown chat pictures & card answers

    @Test
    public void fault2ShownChatPicturesHaveReusablePathExceptPrivateScreens() throws Exception {
        assertTrue(Tools.shownPictureAllowed(Tools.KeepHow.AUTO));
        assertTrue(Tools.shownPictureAllowed(Tools.KeepHow.ASK));
        assertFalse("private/OTP/bank/password screens never expose reusable shown path",
                Tools.shownPictureAllowed(Tools.KeepHow.NEVER));

        String chat = "chatA1";
        String name = Tools.shownFileName(1700000000000L, 1);
        String path = Tools.keepChatPath(chat, name);
        assertNotNull(path);
        assertTrue(Tools.keepBelongsToChat(chat, path));
        assertFalse("another chat cannot reuse this chat's shown picture", Tools.keepBelongsToChat("chatB2", path));

        File dir = Files.createTempDirectory("maya-shown").toFile();
        File pic = new File(dir, name);
        Files.write(pic.toPath(), new byte[]{9, 8, 7});
        assertEquals(pic.getCanonicalFile(), GalleryAttach.keptPicture(dir, chat, null, path).getCanonicalFile());

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String show = tools.substring(tools.indexOf("private String showInChat("), tools.indexOf("private static volatile SendRules.Store"));
        assertTrue(show.contains("shownPictureAllowed"));
        assertTrue(show.contains("keepToChat("));
        assertTrue(tools.contains("Path to send or share it later"));
    }

    @Test
    public void fault2OwnerCardAnswerCountsForAskedForPictureNotPageText() throws Exception {
        assertFalse(Tools.keepAsked("Find prices for a kettle", ""));
        assertTrue("owner's own answer on a question card counts",
                Tools.keepAsked("Find prices for a kettle", "Send these screenshots to Nora"));
        assertTrue(Tools.keepAsked("Find prices for a kettle", "send that picture to Nora"));

        // DirectRules.Memory records owner's typed/spoken card answers and clears on new user message mark.
        DirectRules.Memory mem = new DirectRules.Memory();
        mem.said("c1", "m1", "Send these screenshots to Nora");
        assertTrue(Tools.keepAsked("Find kettle prices", mem.words("c1", "m1", "")));
        assertFalse("new user message mark resets earlier card answers",
                Tools.keepAsked("Find kettle prices", mem.words("c1", "m2", "")));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String note = tools.substring(tools.indexOf("private String keepNote("), tools.indexOf("static int keepWarn("));
        assertTrue("keepNote checks both currentRequest and card answers", note.contains("DirectPhone.cardWords("));
        String inBrowser = tools.substring(tools.indexOf("private String askInBrowser("), tools.indexOf("private String fdroidUpdates("));
        assertTrue("askInBrowser also records owner's own card words", inBrowser.contains("DirectPhone.heard("));
    }

    // ---------------------------------------------------------------- Fault 3: background / just tell me / no apps

    @Test
    public void fault3BackgroundRequestsBlockPhoneScreenUnlessOwnerTapsClearOpenAnswer() throws Exception {
        assertTrue(ShopPage.backgroundOnly("Check kettle prices in the background"));
        assertTrue(ShopPage.backgroundOnly("check in background"));
        assertTrue(ShopPage.backgroundOnly("Just tell me the price of a toaster"));
        assertTrue(ShopPage.backgroundOnly("Find prices, do not open apps"));
        assertTrue(ShopPage.backgroundOnly("Check flights, don't open any app"));
        assertTrue(ShopPage.backgroundOnly("Check Amazon, do not open anything"));
        assertTrue(ShopPage.backgroundOnly("Compare SSDs without apps"));
        assertFalse(ShopPage.backgroundOnly("Find prices for a kettle"));
        assertFalse("wallpaper background is not a background-only instruction",
                ShopPage.backgroundOnly("Change my phone background to blue"));
        assertFalse(ShopPage.backgroundOnly("Remove background from this photo"));

        assertTrue(ShopPage.backgroundScreenBlocked("check in the background", false, false, false));
        assertTrue(ShopPage.backgroundScreenBlocked("just tell me the price", false, false, false));
        assertTrue(ShopPage.backgroundScreenBlocked("do not open apps", false, false, false));
        assertFalse("hidden virtual display is allowed", ShopPage.backgroundScreenBlocked("check in the background", true, false, false));
        assertFalse("tapped run permission allows", ShopPage.backgroundScreenBlocked("check in the background", false, true, false));
        assertFalse("tapped shop-choice allows", ShopPage.backgroundScreenBlocked("check in the background", false, false, true));

        // Only a TAPPED clear answer unlocks screen opening; typed/unclear/negated never do.
        assertTrue(AskRules.allowsPhoneScreen("Open ShopOne on the phone", true));
        assertTrue(AskRules.allowsPhoneScreen("Check ShopOne in the browser", true));
        assertTrue(AskRules.allowsPhoneScreen("Open on the phone", true));
        assertTrue(AskRules.allowsPhoneScreen("Open the app", true));
        assertTrue(AskRules.allowsPhoneScreen("Use the phone instead", true));
        assertFalse("typed/untapped never unlocks", AskRules.allowsPhoneScreen("Open ShopOne on the phone", false));
        assertFalse("unclear Yes never unlocks", AskRules.allowsPhoneScreen("Yes", true));
        assertFalse("unclear Continue never unlocks", AskRules.allowsPhoneScreen("Continue", true));
        assertFalse("negated never unlocks", AskRules.allowsPhoneScreen("Don't open ShopOne on the phone", true));
        assertFalse("stay in background never unlocks", AskRules.allowsPhoneScreen("No, stay in background", true));

        // Timeout fallback must never auto-open the phone screen.
        assertFalse(AskRules.mayGoOn("ShopOne blocked direct read.",
                Arrays.asList("Open ShopOne on the phone", "Skip"), "Open ShopOne on the phone", false));

        // Per-run allow isolation.
        ShopPage.clearPhoneScreenAllowsForTests();
        ShopPage.allowPhoneScreenForRun("r:job1");
        assertTrue(ShopPage.phoneScreenAllowedForRun("r:job1"));
        assertFalse(ShopPage.phoneScreenAllowedForRun("r:job2"));
        ShopPage.clearPhoneScreenAllowsForTests();

        // Background-only failed shop row offers "Open <shop> on the phone" (and survives JSON round-trip).
        ShopPage.Result bgSkip = ShopPage.Result.fail("https://www.shopone.example/dp/X1", "shopone.example",
                "HTTP 503; skipped because you asked to work in the background or without apps",
                ShopPage.FailureKind.NEEDS_BROWSER);
        SearchWatch bgWatch = new SearchWatch("Check kettle prices in the background", 10_000L);
        bgWatch.recordShopPage(bgSkip);
        List<ShopPage.ChoiceRow> bgRows = bgWatch.takeFailedShops();
        assertEquals(1, bgRows.size());
        ShopPage.ChoiceRow bgRow = bgRows.get(0);
        assertEquals("Open Shopone on the phone", bgRow.checkLabel());
        ShopPage.ChoiceRow roundTrip = ShopPage.ChoiceRow.fromJson(new JSONObject(bgRow.toJson().toString()));
        assertEquals("Open Shopone on the phone", roundTrip.checkLabel());

        // App-side enforcement in screen-opening tools.
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String openApp = tools.substring(tools.indexOf("private String openApp("), tools.indexOf("private long installedVersion("));
        assertTrue(openApp.contains("backgroundScreenBlockMessage("));
        String openUrl = tools.substring(tools.indexOf("private String openUrlChecked("), tools.indexOf("private String runOnComputer("));
        assertTrue(openUrl.contains("backgroundScreenBlockMessage("));
        String openChat = tools.substring(tools.indexOf("private String openChat("), tools.indexOf("private boolean appInstalled("));
        assertTrue(openChat.contains("backgroundScreenBlockMessage("));
        String inBrowser = tools.substring(tools.indexOf("private String askInBrowser("), tools.indexOf("private String fdroidUpdates("));
        assertTrue(inBrowser.contains("backgroundScreenBlockMessage("));
        String toScreen = tools.substring(tools.indexOf("private String toScreen("), tools.indexOf("private String lastFor;"));
        assertTrue(toScreen.contains("backgroundScreenBlockMessage("));
        String phoneTools = TestFiles.read("src/main/java/app/maya/PhoneTools.java");
        assertTrue(phoneTools.contains("Tools.backgroundScreenBlockMessage("));
    }

    // ---------------------------------------------------------------- Fault 4: broad product one question card

    @Test
    public void fault4AtMostThreeShoppingQuestionsAndNoSecondStorageAsk() throws Exception {
        SearchWatch shop = new SearchWatch("Find prices for a 2 TB SSD", 10_000L);
        assertNull("first shopping question is allowed", shop.claimPreSearchAsk(false));
        assertNull("second shopping question is allowed", shop.claimPreSearchAsk(false));
        assertNull("third shopping question is allowed", shop.claimPreSearchAsk(false));
        String fourth = shop.claimPreSearchAsk(false);
        assertNotNull("fourth question is refused", fourth);
        assertTrue(fourth.toLowerCase().contains("already asked three")
                || fourth.toLowerCase().contains("ask no more"));
        assertNull("hands-on highlight questions are never blocked", shop.claimPreSearchAsk(true));
        shop.sawSearch();
        assertNotNull("fourth question stays refused after search", shop.claimPreSearchAsk(false));

        SearchWatch broadFind = new SearchWatch("Find me a 2 TB SSD", 10_000L);
        assertNull("first broad product question is allowed", broadFind.claimPreSearchAsk(false));
        assertNull("second broad product question is allowed", broadFind.claimPreSearchAsk(false));
        assertNull("third broad product question is allowed", broadFind.claimPreSearchAsk(false));
        assertNotNull("fourth broad product ask is refused", broadFind.claimPreSearchAsk(false));

        SearchWatch travel = new SearchWatch("Find flights from Delhi to Mumbai", 10_000L);
        assertNull("travel is not restricted by shopping ask guard", travel.claimPreSearchAsk(false));
        assertNull("travel stays unrestricted", travel.claimPreSearchAsk(false));

        for (String path : new String[]{"linux/system-prompt.md", "linux/lite-prompt.md"}) {
            String p = TestFiles.read(path);
            assertTrue(path, p.contains("Shopping questions: think what kind of product"));
            assertTrue(path, p.contains("ONE quick look first"));
            assertTrue(path, p.contains("real options"));
            assertTrue(path, p.contains("Any") && p.contains("Show all"));
            assertTrue(path, p.contains("medicine"));
            assertTrue(path, p.contains("a book: nothing"));
        }
    }

    // ---------------------------------------------------------------- Fault 5: search-only prices & live diff

    @Test
    public void fault5SearchOnlyPricesNeverCalledCheapestAcrossTravelAndShops() throws Exception {
        assertEquals("seen in search results, not checked", ShopPage.SEARCH_ONLY_NOTE);
        assertTrue(SearchWatch.UNCONFIRMED.toLowerCase().contains("seen in search results, not checked"));

        // Flight search-result-only price: marked unconfirmed and "cheapest" softened.
        SearchWatch flight = new SearchWatch("Find the cheapest flight from Delhi to Mumbai tomorrow", 10_000L);
        flight.sawSearch();
        String flightOut = flight.formatShopAnswer("The cheapest flight is ₹7,154 on AirlineX.");
        assertFalse("search-only flight never called cheapest: " + flightOut,
                flightOut.toLowerCase().contains("cheapest"));
        assertTrue("search-only flight marked unconfirmed: " + flightOut,
                flightOut.contains(SearchWatch.UNCONFIRMED));

        // Hotel search-result-only price without currency sign (with comma) also marked.
        SearchWatch hotel = new SearchWatch("Find hotels in Jaipur under 5000", 10_000L);
        hotel.sawSearch();
        String hotelOut = hotel.formatShopAnswer("Cheapest hotel option is 4,200 per night.");
        assertFalse(hotelOut.toLowerCase().contains("cheapest"));
        assertTrue(hotelOut.contains(SearchWatch.UNCONFIRMED));

        // Already-labelled capitalized search-only answer does not append duplicate UNCONFIRMED line.
        SearchWatch labelled = new SearchWatch("Find hotels in Jaipur", 10_000L);
        labelled.sawSearch();
        String alreadyLabelled = "Seen in search results, not checked: ₹4,200 per night.";
        assertEquals(alreadyLabelled, labelled.formatShopAnswer(alreadyLabelled));

        // Confirmed flight page keeps wording untouched.
        SearchWatch confirmedFlight = new SearchWatch("Find flights from Delhi to Mumbai", 10_000L);
        confirmedFlight.pageReading("p1", "https://www.airlinex.example/flights");
        confirmedFlight.pageResult("p1", false);
        String liveAns = "The cheapest flight is ₹8,405 (₹8,250 with code).";
        assertEquals(liveAns, confirmedFlight.formatShopAnswer(liveAns));

        // show_prices with search-only URL uses SEARCH_ONLY_NOTE and spokenAnswer does not claim "Lowest price:".
        String url = "https://www.shopone.example/ssd-2tb";
        Set<String> searchUrls = new LinkedHashSet<>(Collections.singletonList(url));
        Map<String, ShopPage.Result> emptyRead = new LinkedHashMap<>();
        JSONArray items = new JSONArray().put(new JSONObject()
                .put("url", url).put("name", "2 TB SSD").put("price", "₹11,999"));
        ShopPage.ShowPricesResult res = ShopPage.buildPriceList(items, emptyRead, searchUrls);
        assertNotNull(res.list);
        assertTrue(res.list.text.contains("seen in search results, not checked"));
        String spoken = ShopPage.spokenAnswer("Cheapest seen is ₹11,999 at Shopone.", res.list);
        assertFalse("spoken search-only never says cheapest: " + spoken, spoken.toLowerCase().contains("cheapest"));
        assertTrue("spoken search-only says not checked: " + spoken, spoken.toLowerCase().contains("not checked"));

        for (String path : new String[]{"linux/system-prompt.md", "linux/lite-prompt.md", "linux/browser-prompt.md"}) {
            String p = TestFiles.read(path);
            assertTrue(path, p.contains("seen in search results, not checked"));
            assertTrue(path, p.contains("live price differs"));
        }
    }

    // ---------------------------------------------------------------- Fault 6: fast steady taps in do_steps

    private static String calcScreen(String display) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 24; i++) b.append("0,0,10,10 c key").append(i).append("|null|null\n");
        return b.append("0,0,100,50 ").append(display).append("|null|null").toString();
    }

    private static long settleTime(Settle s, java.util.function.LongFunction<String> screen, Settle.Verdict want) {
        long step = s.pollMs();
        for (long t = 0; t < 20_000; t += step) {
            String now = screen.apply(t);
            Settle.Verdict v = s.look(t, now, now != null && now.contains("spinner"), now != null && now.contains("web"));
            if (v == Settle.Verdict.WAIT) continue;
            assertEquals(want, v);
            return t;
        }
        throw new AssertionError("never settled");
    }

    @Test
    public void fault6FastPlainTapsInDoStepsSettleQuicklyWithoutWeakeningSafety() throws Exception {
        assertTrue(Settle.fastTapStep("tap", null, "tap", false, false));
        assertTrue(Settle.fastTapStep("tap", "tap", null, false, false));
        assertFalse("browser taps stay normal", Settle.fastTapStep("tap", "tap", "tap", false, true));
        assertFalse("until taps stay normal", Settle.fastTapStep("tap", "tap", "tap", true, false));
        assertFalse("long_press stays normal", Settle.fastTapStep("long_press", "tap", "tap", false, false));
        assertFalse("single isolated tap stays normal", Settle.fastTapStep("tap", "open_app", "type", false, false));

        String before = calcScreen("1");
        String after = calcScreen("17");
        long normalMs = settleTime(new Settle(before, false, 1200), t -> after, Settle.Verdict.READY);
        long fastMs = settleTime(new Settle(before, false, 1200, true), t -> after, Settle.Verdict.READY);
        assertTrue("normal settle waits >= SMALL_MS: " + normalMs, normalMs >= Settle.SMALL_MS);
        assertTrue("fast plain tap settles much faster: " + fastMs, fastMs <= 180);

        // Unchanged screen still reports !moved() quickly so NOTHING CHANGED stops do_steps.
        Settle same = new Settle(before, false, 1200, true);
        long sameMs = settleTime(same, t -> before, Settle.Verdict.READY);
        assertFalse(same.moved());
        assertTrue("unchanged detected at FAST_APPEAR_MS: " + sameMs,
                sameMs >= Settle.FAST_APPEAR_MS && sameMs <= Settle.FAST_APPEAR_MS + Settle.FAST_POLL_MS);

        // Spinner still waits until loading finishes.
        long busyMs = settleTime(new Settle(before, false, 1200, true),
                t -> t < 500 ? "spinner" : after, Settle.Verdict.READY);
        assertTrue("spinner still waited: " + busyMs, busyMs >= 500);

        // Safety checks in Tools.java remain intact.
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String settle = tools.substring(tools.indexOf("private void settle(String before, boolean open, long appear, boolean page)"),
                tools.indexOf("private static final ThreadLocal<String> NEXT"));
        assertTrue("card or wait disables fast settle", settle.contains("!WAITED.get() && !CARD_SHOWN.get()"));
    }

    @Test
    public void modernAppLookRulePresentInSystemAndLitePrompts() throws Exception {
        String sys = TestFiles.read("linux/system-prompt.md");
        assertTrue(sys.contains("modern phone app"));
        assertTrue(sys.contains("grey bevelled buttons"));
        assertTrue(sys.contains("sound only after a tap"));
        String lite = TestFiles.read("linux/lite-prompt.md");
        assertTrue(lite.contains("modern phone-app look"));
        assertTrue(lite.contains("sound only after a tap"));
    }
}
