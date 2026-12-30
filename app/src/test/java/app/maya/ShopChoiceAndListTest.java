package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * JVM tests for the owner's two corrections:
 * Point 5 (non-blocking choices instead of a dead end) and Point 7 (L1/L2/L3 verified product links & spoken L1-only).
 */
public class ShopChoiceAndListTest {
    private static final long T0 = 10_000;
    private static final ShopPage.Resolver PUBLIC_DNS = host ->
            new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};

    @Test
    public void skippedBrowserProducesNeedsBrowserChoiceWithThreeExactOptions() {
        ShopPage.Result r = ShopPage.read(
                "https://www.amazon.example/s?k=nova+x10",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.skipped("skipped because you asked to work in the background"));

        assertFalse(r.ok);
        assertEquals(ShopPage.FailureKind.NEEDS_BROWSER, r.failureKind);
        ShopPage.Choice c = ShopPage.Choice.of(r);
        assertNotNull(c);
        assertEquals(ShopPage.Choice.Kind.NEEDS_BROWSER, c.kind);
        assertEquals("Amazon needs the browser to show its price.", c.question);
        assertEquals(Arrays.asList("Open it now", "Do it when I'm done", "Skip Amazon"), c.options);
        assertEquals(ShopPage.Choice.Action.OPEN_NOW, c.actionFor("Open it now"));
        assertEquals(ShopPage.Choice.Action.WHEN_DONE, c.actionFor("Do it when I'm done"));
        assertEquals(ShopPage.Choice.Action.SKIP, c.actionFor("Skip Amazon"));
    }

    @Test
    public void browserFailureProducesOpenPageAndTryAnotherShopChoices() {
        ShopPage.Result checkFail = ShopPage.read(
                "https://www.amazon.example/dp/B0TEST1234",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.success(u, "Click the button below to continue shopping\nContinue shopping"));

        assertFalse(checkFail.ok);
        assertEquals(ShopPage.FailureKind.BROWSER_FAILED, checkFail.failureKind);
        ShopPage.Choice c = ShopPage.Choice.of(checkFail);
        assertNotNull(c);
        assertEquals(ShopPage.Choice.Kind.BROWSER_FAILED, c.kind);
        assertEquals("Amazon could not be read (robot check).", c.question);
        assertEquals(Arrays.asList("Open the page", "Try another shop"), c.options);
        assertEquals(ShopPage.Choice.Action.OPEN_PAGE, c.actionFor("Open the page"));
        assertEquals(ShopPage.Choice.Action.TRY_ANOTHER, c.actionFor("Try another shop"));

        ShopPage.Result signInFail = ShopPage.read(
                "https://www.shop1.example/ap/signin?next=/item",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", "", ""),
                null);
        assertFalse(signInFail.ok);
        assertEquals(ShopPage.FailureKind.BROWSER_FAILED, signInFail.failureKind);
        ShopPage.Choice c2 = ShopPage.Choice.of(signInFail);
        assertNotNull(c2);
        assertTrue(c2.question.contains("sign-in required"));
        assertEquals(Arrays.asList("Open the page", "Try another shop"), c2.options);
    }

    @Test
    public void safetyBlockedPrivateAddressNeverProducesBrowserChoice() {
        ShopPage.Result priv = ShopPage.read(
                "https://shop1.example/go",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(302, "http://192.168.1.1/admin", "", ""),
                null);
        assertFalse(priv.ok);
        assertEquals(ShopPage.FailureKind.SAFETY_BLOCKED, priv.failureKind);
        assertNull("private redirect must never offer Open it now / Open the page", ShopPage.Choice.of(priv));
    }

    @Test
    public void productLinksAreCleanedOfTrackingPartsSameSiteHttpsOnlyAndPlacedNextToLines() {
        String searchHtml = "<html><body>"
                + "<div class=\"card\">"
                + "<a href=\"/Nova-X10-512GB/dp/B0TEST1234/ref=sr_1_1?dib=abc&amp;qid=999&amp;utm_source=ad#reviews\">"
                + "Nova X10 Pro 5G (512 GB, Slate Gray)</a>"
                + "<div>₹1,24,999</div><div>In stock</div>"
                + "</div>"
                + "<div class=\"card\">"
                + "<a href=\"/sspa/click?url=%2FNova-X10-Blue%2Fdp%2FB0SPON5678%2Fref%3Dsr_1_2%3Ftag%3Dtrack\">"
                + "Nova X10 Pro 5G (512 GB, Titanium Blue)</a>"
                + "<div>₹1,29,999</div><div>In stock</div>"
                + "</div>"
                + "<a href=\"https://other-ad.example/deal/123\">External ad link</a>"
                + "<a href=\"http://shop1.example/Nova-X10/dp/B0HTTP\">Insecure HTTP link</a>"
                + "<a href=\"/cart\">Cart</a>"
                + "</body></html>";

        ShopPage.Result r = ShopPage.read(
                "https://shop1.example/s?k=nova+x10&s=price-asc-rank",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", searchHtml, ""),
                null);

        assertTrue(r.ok);
        String clean1 = "https://shop1.example/Nova-X10-512GB/dp/B0TEST1234";
        String clean2 = "https://shop1.example/Nova-X10-Blue/dp/B0SPON5678";
        assertTrue("direct product link cleaned of /ref=, tracking params, and fragment", r.productLinks.contains(clean1));
        assertTrue("same-site sponsored product link unwrapped and cleaned", r.productLinks.contains(clean2));
        assertEquals("external, http-only, cart, and search URLs excluded", 2, r.productLinks.size());
        assertTrue("link placed right next to its product line", r.text.contains("Nova X10 Pro 5G (512 GB, Slate Gray) (" + clean1 + ")"));
        assertTrue("second link placed right next to its product line", r.text.contains("Nova X10 Pro 5G (512 GB, Titanium Blue) (" + clean2 + ")"));
        assertFalse("tracking params never returned to AI", r.text.contains("utm_source") || r.text.contains("dib=abc"));
    }

    @Test
    public void linkVerificationKeepsReturnedProductLinksAndStripsMadeUpLinksWithoutDroppingLine() {
        String shop1Clean = "https://shop1.example/nova-x10/p/itm123?pid=SKU1";
        String shop2Clean = "https://shop2.example/Nova-X10/dp/B0TEST1234";
        Set<String> allowed = new LinkedHashSet<>(Arrays.asList(shop1Clean, shop2Clean));

        String answer = "L1: ₹1,24,999 — [ShopTwo](https://shop2.example/Nova-X10/dp/B0TEST1234/ref=sr_1_1?utm_medium=x) (Titanium Gray, ₹1,19,999 with bank offer)\n"
                + "L2: ₹1,41,999 — [ShopOne](https://shop1.example/nova-x10/p/itm123?pid=SKU1&lid=track&otracker=1) (Slate Blue, ₹1,37,999 with bank offer)\n"
                + "L3: ₹1,45,000 — [FakeShop](https://madeup.example/nova-x10) — [Open](https://madeup.example/buy)";

        String checked = ShopPage.verifyLinks(answer, allowed);
        assertTrue("L1 link kept and cleaned of tracking", checked.contains("[ShopTwo](" + shop2Clean + ")"));
        assertTrue("L2 link kept and cleaned of tracking while keeping pid", checked.contains("[ShopOne](" + shop1Clean + ")"));
        assertFalse("made-up URL removed", checked.contains("madeup.example"));
        assertTrue("L3 line text kept without a link", checked.contains("L3: ₹1,45,000 — FakeShop"));
        assertFalse("generic [Open] label for unverified URL dropped cleanly", checked.contains("[Open]"));

        // Bare made-up URL is also stripped while keeping the rest of the line.
        String bare = "L1: ₹1,24,999 at ShopTwo — https://hallucinated.example/item";
        assertEquals("L1: ₹1,24,999 at ShopTwo", ShopPage.verifyLinks(bare, allowed));
    }

    @Test
    public void spokenAnswerSaysL1OnlyAndThatListIsOnScreen() {
        String full = "Found 2 matching offers for Nova X10 512 GB:\n"
                + "L1: ₹1,24,999 — [ShopTwo](https://shop2.example/dp/B0TEST1234) (Titanium Gray, ₹1,19,999 with bank offer)\n"
                + "L2: ₹1,41,999 — [ShopOne](https://shop1.example/p/itm123) (Slate Blue, ₹1,37,999 with bank offer)";

        String spoken = ShopPage.spokenShopAnswer(full);
        assertTrue("spoken includes L1 price and shop", spoken.contains("₹1,24,999") && spoken.contains("ShopTwo"));
        assertTrue("spoken says list is on the screen", spoken.endsWith("The list is on the screen."));
        assertFalse("spoken omits L2", spoken.contains("1,41,999") || spoken.contains("ShopOne"));
        assertFalse("spoken never reads raw URLs", spoken.contains("https://"));

        // Non-L1 reply stays untouched.
        String plain = "Which storage size do you want: 256 GB or 512 GB?";
        assertEquals(plain, ShopPage.spokenShopAnswer(plain));
    }

    @Test
    public void searchWatchCarriesVerifiedLinksAndPendingChoiceAcrossFollowUpTurn() {
        String html1 = "<html><body><a href=\"/nova/p/itm1?pid=A1&amp;lid=trk\">Nova X10 512 GB</a><div>₹1,41,999</div></body></html>";
        ShopPage.Result r1 = ShopPage.read("https://shop1.example/s?k=nova", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", html1, ""), null);
        ShopPage.Result r2Skipped = ShopPage.read("https://amazon.example/s?k=nova", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.skipped("skipped because you are using the phone"));

        SearchWatch turn1 = new SearchWatch("Find the Nova X10 512 GB price", T0);
        turn1.recordShopPage(r1);
        turn1.recordShopPage(r2Skipped);

        ShopPage.Choice choice = turn1.takePendingChoice();
        assertNotNull("pending choice recorded for skipped browser shop", choice);
        assertEquals("Amazon needs the browser to show its price.", choice.question);
        assertNull("pending choice taken once", turn1.takePendingChoice());

        // Turn 2 (after owner taps Open it now) carries Turn 1's links and reads Amazon.
        SearchWatch turn2 = new SearchWatch("Find the Nova X10 512 GB price", T0 + 10_000);
        turn2.carryShopState(turn1);
        ShopPage.Result r2Ok = ShopPage.read("https://amazon.example/dp/B0TEST1234", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.success("https://amazon.example/dp/B0TEST1234?ref=x",
                        "Nova X10 512 GB\n₹1,24,999\nIn stock"));
        assertTrue(r2Ok.ok);
        turn2.recordShopPage(r2Ok);

        String combined = "L1: ₹1,24,999 — [Amazon](https://amazon.example/dp/B0TEST1234)\n"
                + "L2: ₹1,41,999 — [ShopOne](https://shop1.example/nova/p/itm1?pid=A1)\n"
                + "L3: ₹1,10,000 — [Ghost](https://ghost.example/fake)";
        String cleaned = turn2.cleanShopAnswer(combined);
        assertTrue("Amazon link verified", cleaned.contains("https://amazon.example/dp/B0TEST1234"));
        assertTrue("carried ShopOne link verified", cleaned.contains("https://shop1.example/nova/p/itm1?pid=A1"));
        assertFalse("made-up link stripped", cleaned.contains("ghost.example"));

        String spoken = turn2.spokenShopAnswer(cleaned);
        assertTrue(spoken.contains("₹1,24,999") && spoken.contains("Amazon") && spoken.endsWith("The list is on the screen."));
        assertFalse(spoken.contains("1,41,999"));
    }

    @Test
    public void nonBlockingShopChoicesAndQuietWaitAreWiredInServiceHubAndTools() throws Exception {
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertTrue("non-blocking shop choice uses existing askQuestion card",
                svc.contains("void offerShopChoice(") && svc.contains("bubble.askQuestion("));
        assertTrue("Do it when I'm done uses existing HandBackQuiet + AutoPause.lastTouch",
                svc.contains("new HandBackQuiet()") && svc.contains("autoPause.lastTouch()")
                        && svc.contains("quiet.due(now, lastTouch, busy)"));
        assertTrue("Open the page checks URL safety and opens ACTION_VIEW without pressing anything",
                svc.contains("ShopPage.checkUrl(url, null)") && svc.contains("Intent.ACTION_VIEW"));

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("pending shop choices offered after results at run end",
                hub.contains("ses.search.takePendingChoices()") && hub.contains("svc.offerShopChoices(ses, choices)"));
        assertTrue("Open it now grants browser allow for one shop and one job only",
                hub.contains("consumeShopBrowserAllow(") && hub.contains("ses.shopBrowserOnceSite = null;"));
        assertTrue("follow-up turn carries earlier shop links and numbers",
                hub.contains("ses.search.carryShopState(ses.carrySearch)"));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("Tools consumes one-shop browser allow and marks skipped vs failed",
                tools.contains("hub.consumeShopBrowserAllow(") && tools.contains("ShopPage.PhoneReply.skipped("));
    }

    @Test
    public void queuedShopFollowUpRunsOnceWhenJobEndsAndStopDropsIt() throws Exception {
        ShopPage.Result rSkipped = ShopPage.read(
                "https://www.amazon.example/s?k=nova+x10",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.skipped("skipped because you are using the phone"));
        ShopPage.Choice openChoice = ShopPage.Choice.of(rSkipped);
        assertNotNull(openChoice);

        ShopPage.FollowUpQueue q = new ShopPage.FollowUpQueue();
        assertTrue("tap while job runs is queued", q.queue(ShopPage.Choice.Action.OPEN_NOW, openChoice));
        assertFalse("same choice cannot be queued a second time", q.queue(ShopPage.Choice.Action.OPEN_NOW, openChoice));
        assertFalse("queue has pending follow-up", q.isEmpty());

        ShopPage.FollowUp taken = q.take();
        assertNotNull("runs once when job ends", taken);
        assertEquals(ShopPage.Choice.Action.OPEN_NOW, taken.action);
        assertEquals("amazon.example", taken.choice.site);
        assertNull("never runs twice", q.take());

        // Try another shop queued while running, then dropped by Stop.
        ShopPage.Result rFailed = ShopPage.read(
                "https://shop2.example/dp/X10",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.success(u, "Verify you are human"));
        ShopPage.Choice tryChoice = ShopPage.Choice.of(rFailed);
        assertNotNull(tryChoice);
        long verBefore = q.version();
        assertTrue(q.queue(ShopPage.Choice.Action.TRY_ANOTHER, tryChoice));
        q.clear(); // Stop drops it
        assertTrue("clear bumps version so posted runnables are cancelled", q.version() > verBefore);
        assertNull("Stop drops pending follow-up", q.take());

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("ChatHub queues Open it now / Try another shop via shopFollowUp",
                hub.contains("ses.shopFollowUp.queue(action, choice)")
                        && hub.contains("ses.shopFollowUp.take()"));
        assertTrue("ChatHub Stop clears shopFollowUp",
                hub.contains("ses.shopFollowUp.clear();") && hub.contains("s.shopFollowUp.clear();"));
    }

    @Test
    public void stopInIdleChatAndNewUnrelatedRequestCancelDoItWhenDone() throws Exception {
        // Pure rule for new requests cancelling "Do it when I'm done".
        assertTrue("new request in same chat cancels when-done",
                MayaService.cancelsWhenDone("chat1", "Amazon", "chat1", "Set an alarm for 7 am"));
        assertTrue("unrelated request in another chat cancels when-done",
                MayaService.cancelsWhenDone("chat1", "Amazon", "chat2", "What is the weather tomorrow?"));
        assertFalse("no scheduled chat -> false",
                MayaService.cancelsWhenDone(null, "Amazon", "chat1", "Hello"));
        assertFalse("empty request -> false",
                MayaService.cancelsWhenDone("chat1", "Amazon", "chat1", "   "));

        // Source checks: Stop cancels when-done even in an idle chat (before `if (!ses.running) return;`).
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        int stopMethod = hub.indexOf("void stop(Sessions.Session ses) {");
        int cancelInStop = hub.indexOf("svcStop.cancelShopWhenDone(ses.id);", stopMethod);
        int idleReturn = hub.indexOf("if (!ses.running) return;", stopMethod);
        assertTrue("stop(ses) cancels when-done before idle early-return",
                stopMethod > 0 && cancelInStop > stopMethod && cancelInStop < idleReturn);

        int stopAllMethod = hub.indexOf("void stopAll() {");
        int cancelInStopAll = hub.indexOf("svc.cancelShopWhenDone();", stopAllMethod);
        int skipIdleInStopAll = hub.indexOf("if (!s.running) continue;", stopAllMethod);
        assertTrue("stopAll() cancels when-done even when all chats are idle",
                stopAllMethod > 0 && cancelInStopAll > stopAllMethod && cancelInStopAll < skipIdleInStopAll);

        assertTrue("new user request cancels when-done",
                hub.contains("svcNow.cancelShopWhenDoneForRequest(ses.id, text);"));

        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertTrue("MayaService cancels when-done in stopPaused and onDestroy",
                svc.contains("void cancelShopWhenDone(final String chatId)")
                        && svc.contains("void cancelShopWhenDoneForRequest("));
    }

    @Test
    public void secondFailedShopAlsoGetsItsChoicesInOrder() throws Exception {
        ShopPage.Result fail1 = ShopPage.read(
                "https://www.amazon.example/s?k=nova+x10",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.skipped("skipped because you asked to work in the background"));
        ShopPage.Result fail2 = ShopPage.read(
                "https://www.shop2.example/dp/X10",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.success(u, "Click the button below to continue shopping"));

        SearchWatch w = new SearchWatch("Find Nova X10 512 GB price", T0);
        w.recordShopPage(fail1);
        w.recordShopPage(fail2);

        java.util.List<ShopPage.Choice> all = w.takePendingChoices();
        assertEquals("both failed shops kept in order", 2, all.size());
        assertEquals("amazon.example", all.get(0).site);
        assertEquals("shop2.example", all.get(1).site);
        assertTrue("queue cleared after take", w.takePendingChoices().isEmpty());

        // If the first failed shop succeeds on a later read, only the second shop remains pending.
        SearchWatch w2 = new SearchWatch("Find Nova X10 512 GB price", T0);
        w2.recordShopPage(fail1);
        w2.recordShopPage(fail2);
        ShopPage.Result ok1 = ShopPage.read(
                "https://www.amazon.example/dp/B0OK",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", "<html><body><h1>Nova X10</h1><div>₹1,24,999</div></body></html>", ""),
                null);
        assertTrue(ok1.ok);
        w2.recordShopPage(ok1);
        java.util.List<ShopPage.Choice> rem = w2.takePendingChoices();
        assertEquals("only still-failed second shop stays pending", 1, rem.size());
        assertEquals("shop2.example", rem.get(0).site);

        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertTrue("MayaService offers next failed shop after first is answered",
                svc.contains("void offerShopChoices(") && svc.contains("offerShopChoiceAt(ses, choices, index + 1)"));
    }

    @Test
    public void browserReturnPressesBackAtMostOnceBringsPrevAppOrMayaAndRespectsOwnerTouch() throws Exception {
        String chrome = "com.android.chrome";
        String maya = "app.maya";
        String notes = "com.example.notes";

        // Own opened page detection.
        assertTrue("same browser and same opened site",
                ShopPage.isOwnOpenedPage(chrome, chrome, "https://amazon.example/dp/B01", "amazon.example", ""));
        assertTrue("same browser and redirected final site",
                ShopPage.isOwnOpenedPage(chrome, chrome, "https://shop2.example/item", "amazon.example", "shop2.example"));
        assertFalse("user switched to another app -> not own page",
                ShopPage.isOwnOpenedPage(notes, chrome, "", "amazon.example", ""));
        assertFalse("user navigated browser to another site -> not own page",
                ShopPage.isOwnOpenedPage(chrome, chrome, "https://news.example/article", "amazon.example", ""));

        // Step 1: own page in front, untouched -> Back once.
        assertEquals(ShopPage.ReturnAction.BACK_ONCE,
                ShopPage.decideBrowserReturn(false, true, false, notes, chrome, maya));

        // Step 2: still on Maya's opened page after 1 Back -> bring earlier app back (never Back again!).
        assertEquals(ShopPage.ReturnAction.BRING_PREV_APP,
                ShopPage.decideBrowserReturn(false, true, true, notes, chrome, maya));

        // Step 2 when earlier app was Maya (or browser/null) -> bring Maya back.
        assertEquals(ShopPage.ReturnAction.BRING_MAYA,
                ShopPage.decideBrowserReturn(false, true, true, maya, chrome, maya));
        assertEquals(ShopPage.ReturnAction.BRING_MAYA,
                ShopPage.decideBrowserReturn(false, true, true, chrome, chrome, maya));
        assertEquals(ShopPage.ReturnAction.BRING_MAYA,
                ShopPage.decideBrowserReturn(false, true, true, null, chrome, maya));

        // Owner touched the phone meanwhile -> leave everything as it is!
        assertEquals(ShopPage.ReturnAction.NONE,
                ShopPage.decideBrowserReturn(true, true, false, notes, chrome, maya));
        assertEquals(ShopPage.ReturnAction.NONE,
                ShopPage.decideBrowserReturn(true, true, true, notes, chrome, maya));

        // Maya's opened page is no longer in front -> leave everything as it is!
        assertEquals(ShopPage.ReturnAction.NONE,
                ShopPage.decideBrowserReturn(false, false, false, notes, chrome, maya));
        assertEquals(ShopPage.ReturnAction.NONE,
                ShopPage.decideBrowserReturn(false, false, true, notes, chrome, maya));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("Tools checks owner touch via lastTouch and takeovers and uses decideBrowserReturn",
                tools.contains("ap.lastTouch() > touchBefore")
                        && tools.contains("HandBack.takeovers() != takeoversBefore")
                        && tools.contains("ShopPage.isOwnOpenedPage(")
                        && tools.contains("ShopPage.decideBrowserReturn(")
                        && tools.contains("bringAppBackAfterShopBrowser("));
    }
}
