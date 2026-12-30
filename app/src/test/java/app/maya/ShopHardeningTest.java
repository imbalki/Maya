package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.InetAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pure-JVM tests running production code for the 5 shop blockers and 4 LATER fixes:
 * Stop/takeover/other-app touch during fetch, exchange-line price rejection, concurrent browser reads
 * and wrong-site rejection, stale run isolation across SearchWatch swaps, silent-end fallback,
 * browser return after failed read, https-only tool schema, disabled re-offer after browser failure,
 * and Try another shop keeping the bubble open.
 */
public class ShopHardeningTest {
    private static final long T0 = 10_000L;
    private static final ShopPage.Resolver PUBLIC_DNS = host ->
            new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};

    private static ShopPage.Result readHtml(String url, String html) {
        return ShopPage.read(url, PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", html, ""), null);
    }

    // ---------------------------------------------------------------- Blocker 1: Stop / takeover / touching other app

    @Test
    public void stopDuringWebFetchNeverOpensPhoneBrowser() {
        String chat = "chat-stop-fetch";
        String tok = McpServer.grant(chat);
        McpServer.claim(chat, tok);
        try {
            AtomicBoolean hubStopped = new AtomicBoolean(false);
            AtomicInteger browserCalls = new AtomicInteger(0);

            ShopPage.Result res = ShopPage.read(
                    "https://www.bazaarone.example/dp/LUMAK7",
                    PUBLIC_DNS,
                    (url, timeoutMs) -> {
                        // Owner presses Stop while the 10 s HTTP fetch is in flight.
                        hubStopped.set(true);
                        return new ShopPage.HttpReply(503, "", "", "HTTP 503");
                    },
                    (url, timeoutMs) -> {
                        browserCalls.incrementAndGet();
                        return ShopPage.PhoneReply.success(url, "Luma K7\n₹24,999");
                    },
                    () -> Tools.shopBrowserStopped(false, false, tok, chat, () -> false, hubStopped.get()));

            assertFalse("stopped fetch must not succeed", res.ok);
            assertEquals("phone browser fallback must never open after Stop", 0, browserCalls.get());
            assertTrue("reason records stop", res.reason.contains("stopped"));
        } finally {
            McpServer.revoke(tok);
            McpServer.forget(chat);
        }
    }

    @Test
    public void shopBrowserStoppedHelperCoversStopTakeoverRunOverReplacedAndGone() {
        String chat = "chat-stop-helper";
        String tok1 = McpServer.grant(chat);
        McpServer.claim(chat, tok1);
        String tok2 = null;
        try {
            assertFalse("live run is not stopped",
                    Tools.shopBrowserStopped(false, false, tok1, chat, () -> false, false));
            assertTrue("outside stop stops browser",
                    Tools.shopBrowserStopped(true, false, tok1, chat, () -> false, false));
            assertTrue("owner control revoked stops browser",
                    Tools.shopBrowserStopped(false, true, tok1, chat, () -> false, false));
            assertTrue("chat hub stop stops browser",
                    Tools.shopBrowserStopped(false, false, tok1, chat, () -> false, true));
            assertTrue("caller disconnected stops browser",
                    Tools.shopBrowserStopped(false, false, tok1, chat, () -> true, false));

            // New run replaces tok1 while tok1 is still in flight.
            tok2 = McpServer.grant(chat);
            McpServer.claim(chat, tok2);
            assertTrue("replaced run stops browser",
                    Tools.shopBrowserStopped(false, false, tok1, chat, () -> false, false));
            assertFalse("new run is allowed",
                    Tools.shopBrowserStopped(false, false, tok2, chat, () -> false, false));

            // Revoking tok2 marks it over.
            McpServer.revoke(tok2);
            assertTrue("revoked run stops browser",
                    Tools.shopBrowserStopped(false, false, tok2, chat, () -> false, false));
        } finally {
            McpServer.revoke(tok1);
            if (tok2 != null) McpServer.revoke(tok2);
            McpServer.forget(chat);
        }
    }

    @Test
    public void ownerTouchingAnotherAppSkipsBrowserAndReturnsOrdinaryChoices() {
        long now = 50_000L;
        assertTrue("touch in another app within TOUCHING_MS skips browser",
                Tools.ownerBusyInOtherApp(false, false, "com.example.chat", "app.maya", now, now - 1_000L));
        assertTrue("owner on a call always skips browser",
                Tools.ownerBusyInOtherApp(true, true, "app.maya", "app.maya", now, 0L));
        assertFalse("touch inside Maya itself does not skip",
                Tools.ownerBusyInOtherApp(false, false, "app.maya", "app.maya", now, now - 500L));
        assertFalse("stale touch in another app does not skip",
                Tools.ownerBusyInOtherApp(false, false, "com.example.chat", "app.maya", now, now - AskRules.TOUCHING_MS - 100L));
        assertFalse("explicit Check in browser tap is allowed over another app when not on call",
                Tools.ownerBusyInOtherApp(true, false, "com.example.chat", "app.maya", now, now - 200L));

        // When skipped for active use in another app, ShopPage produces NEEDS_BROWSER -> ordinary ChoiceRow.
        ShopPage.Result res = ShopPage.read(
                "https://www.bazaarone.example/dp/LUMAK7",
                PUBLIC_DNS,
                (url, ms) -> new ShopPage.HttpReply(403, "", "", "HTTP 403"),
                (url, ms) -> ShopPage.PhoneReply.skipped("skipped because you are using the phone"));
        assertFalse(res.ok);
        assertEquals(ShopPage.FailureKind.NEEDS_BROWSER, res.failureKind);
        ShopPage.ChoiceRow row = ShopPage.ChoiceRow.of(res);
        assertNotNull("ordinary could-not-read choices returned", row);
        assertTrue("Check in browser offered when skipped", row.offersBrowserCheck());
        assertTrue("Check button claimable", row.claimCheck());
    }

    @Test
    public void appOpenedAfterRequestSkipsBrowserWhileMayaHomeMayaAppAndBubbleStartAppFollowRules() {
        String maya = "app.maya";
        String launcher = "com.example.launcher";
        String clock = "com.example.clock";
        String notes = "com.example.notes";
        String browser = "com.example.browser";
        long reqStart = 10_000L;
        long now = 50_000L;
        long staleTouch = now - AskRules.TOUCHING_MS - 5_000L;
        long freshTouch = now - 500L;

        // Asked in Maya, user switched to Clock and left screen untouched >3 s -> must skip.
        assertTrue("switching to Clock after request skips even with stale touch",
                Tools.ownerBusyInOtherApp(false, false, clock, maya,
                        false, maya, false, reqStart, reqStart + 1_500L, now, staleTouch));
        // Even if the user briefly returned to launcher after opening Clock -> still skips.
        assertTrue("opening another app after request skips even back on launcher",
                Tools.ownerBusyInOtherApp(false, false, launcher, maya,
                        true, maya, false, reqStart, reqStart + 1_500L, now, staleTouch));
        // Even if the event raced, another app in front when started in Maya -> skips.
        assertTrue("another app in front when started in Maya skips",
                Tools.ownerBusyInOtherApp(false, false, clock, maya,
                        false, maya, false, reqStart, reqStart - 100L, now, staleTouch));

        // Still in Maya or on the home screen (no other app opened after asking) -> allowed.
        assertFalse("still in Maya with no other app opened allows browser",
                Tools.ownerBusyInOtherApp(false, false, maya, maya,
                        false, maya, false, reqStart, reqStart - 100L, now, freshTouch));
        assertFalse("on home screen with no other app opened allows browser",
                Tools.ownerBusyInOtherApp(false, false, launcher, maya,
                        true, maya, false, reqStart, reqStart - 100L, now, staleTouch));

        // App Maya itself opened in this job does not count as the user's app -> allowed.
        assertFalse("app Maya itself opened in this job allows browser",
                Tools.ownerBusyInOtherApp(false, false, browser, maya,
                        false, maya, true, reqStart, reqStart - 100L, now, staleTouch));
        // Unless the user themselves later opened another app.
        assertTrue("user switching to another app still skips even if Maya opened browser earlier",
                Tools.ownerBusyInOtherApp(false, false, browser, maya,
                        false, maya, true, reqStart, reqStart + 2_000L, now, staleTouch));

        // Request from floating bubble over Notes: Notes was in front at request start, so it
        // does not count as opened after asking; today's touch check stays as is.
        assertFalse("bubble over Notes stays allowed when untouched",
                Tools.ownerBusyInOtherApp(false, false, notes, maya,
                        false, notes, false, reqStart, reqStart - 100L, now, staleTouch));
        assertTrue("bubble over Notes still skips while actively touching Notes",
                Tools.ownerBusyInOtherApp(false, false, notes, maya,
                        false, notes, false, reqStart, reqStart - 100L, now, freshTouch));
        assertTrue("bubble over Notes skips if user switches to Clock after asking",
                Tools.ownerBusyInOtherApp(false, false, clock, maya,
                        false, notes, false, reqStart, reqStart + 1_000L, now, staleTouch));

        // Tapped "Check <shop> in the browser" button allows it once, unless on a call.
        assertFalse("tapped Check button allows once even after user opened Clock",
                Tools.ownerBusyInOtherApp(true, false, clock, maya,
                        false, maya, false, reqStart, reqStart + 1_500L, now, freshTouch));
        assertTrue("on a call always skips even with tapped Check button",
                Tools.ownerBusyInOtherApp(true, true, maya, maya,
                        false, maya, false, reqStart, reqStart - 100L, now, 0L));
    }

    // ---------------------------------------------------------------- Blocker 2: Exchange-line figure never the price

    @Test
    public void withExchangeAmountFollowedByUpToLineIsRejectedAndScrubbed() throws Exception {
        String url = "https://www.bazaarone.example/dp/LUMAK7PRO";
        String html = "<html><body><h1>Luma K7 Pro</h1>"
                + "<div>Price: ₹79,999</div>"
                + "<div><span>With Exchange</span> <span>54,999</span></div>"
                + "<div>Up to 25,000 off</div>"
                + "<div>In stock</div></body></html>";
        ShopPage.Result page = readHtml(url, html);
        assertTrue(page.ok);

        SearchWatch w = new SearchWatch("Find Luma K7 Pro price", T0);
        w.recordShopPage(page);

        // show_prices must refuse the exchange-subtracted 54,999 figure.
        String refused = w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", url).put("name", "Luma K7 Pro").put("price", "₹54,999")));
        assertTrue("54,999 refused by show_prices: " + refused, refused.startsWith("Refused:"));

        // ExchangeGuard must be active and scrub ₹54,999 from chat replies.
        assertTrue("ExchangeGuard active from following Up to line", w.exchangeGuard().active());
        String cleaned = w.formatShopAnswer("Luma K7 Pro is ₹79,999. With exchange it is ₹54,999.");
        assertTrue("real price kept", cleaned.contains("₹79,999"));
        assertFalse("exchange-subtracted 54,999 scrubbed", cleaned.contains("54,999"));

        // Real price 79,999 with exchange_up_to 25,000 is accepted.
        String ok = w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", url).put("name", "Luma K7 Pro")
                .put("price", "₹79,999").put("exchange_up_to", "₹25,000")));
        assertTrue("real price accepted: " + ok, ok.contains("Price list ready (1)"));
    }

    @Test
    public void exchangeLineAmountWithoutUpToLineIsStillNeverAcceptedAsPrice() throws Exception {
        String url = "https://www.shopkart.example/luma-k7/p/itm2";
        String html = "<html><body><h1>Luma K7</h1>"
                + "<div>Price: ₹79,999</div>"
                + "<div>With Exchange: from ₹54,999</div>"
                + "<div>In stock</div></body></html>";
        ShopPage.Result page = readHtml(url, html);
        assertTrue(page.ok);

        SearchWatch w = new SearchWatch("Find Luma K7 price", T0);
        w.recordShopPage(page);

        String refused = w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", url).put("name", "Luma K7").put("price", "₹54,999")));
        assertTrue("exchange-line figure without Up to still refused: " + refused, refused.startsWith("Refused:"));

        String ok = w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", url).put("name", "Luma K7").put("price", "₹79,999")));
        assertTrue("non-exchange price accepted: " + ok, ok.contains("Price list ready (1)"));
    }

    // ---------------------------------------------------------------- Blocker 3: One browser read at a time + wrong site rejected

    @Test
    public void twoConcurrentBrowserReadsAreSerializedOneAtATime() throws Exception {
        CountDownLatch bothHttpDone = new CountDownLatch(2);
        AtomicInteger inFlight = new AtomicInteger(0);
        AtomicInteger maxOverlap = new AtomicInteger(0);
        AtomicReference<ShopPage.Result> resA = new AtomicReference<>();
        AtomicReference<ShopPage.Result> resB = new AtomicReference<>();
        AtomicReference<Throwable> err = new AtomicReference<>();

        ShopPage.HttpClient failHttp = (url, ms) -> {
            bothHttpDone.countDown();
            try {
                bothHttpDone.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new ShopPage.HttpReply(503, "", "", "HTTP 503");
        };

        ShopPage.PhoneFallback serializedCheck = (url, ms) -> {
            int now = inFlight.incrementAndGet();
            maxOverlap.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(120);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                inFlight.decrementAndGet();
            }
            return url.contains("bazaarone")
                    ? ShopPage.PhoneReply.success("https://bazaarone.example", "Luma K7\n₹28,999\nIn stock")
                    : ShopPage.PhoneReply.success("https://shopkart.example", "Luma K7\n₹24,999\nIn stock");
        };

        Thread t1 = new Thread(() -> {
            try {
                resA.set(ShopPage.read("https://www.bazaarone.example/dp/B0K7", PUBLIC_DNS, failHttp, serializedCheck));
            } catch (Throwable t) {
                err.compareAndSet(null, t);
            }
        });
        Thread t2 = new Thread(() -> {
            try {
                resB.set(ShopPage.read("https://www.shopkart.example/luma-k7/p/itm1", PUBLIC_DNS, failHttp, serializedCheck));
            } catch (Throwable t) {
                err.compareAndSet(null, t);
            }
        });
        t1.start();
        t2.start();
        t1.join(5_000);
        t2.join(5_000);

        assertNull("no exception during concurrent reads", err.get());
        assertEquals("phone browser must never run two shop reads at once", 1, maxOverlap.get());
        assertNotNull(resA.get());
        assertNotNull(resB.get());
        assertTrue(resA.get().ok && resB.get().ok);
        assertTrue("Shop A kept Shop A's price", resA.get().plainText.contains("28,999"));
        assertTrue("Shop B kept Shop B's price", resB.get().plainText.contains("24,999"));
    }

    @Test
    public void browserPageFromDifferentSiteIsNeverUsedOrLinkedAsAskedShop() throws Exception {
        String askedA = "https://www.bazaarone.example/dp/B0K7";

        // Domain-only URL bar from a pre-existing Shop B tab.
        ShopPage.Result domainOnlyOther = ShopPage.read(
                askedA,
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.success("https://shopkart.example", "Luma K7\n₹24,999\nIn stock"));
        assertFalse("domain-only URL from another site must be rejected", domainOnlyOther.ok);
        assertTrue("reason names different site", domainOnlyOther.reason.contains("different site"));

        // Full product URL from Shop B must also be rejected.
        ShopPage.Result fullUrlOther = ShopPage.read(
                askedA,
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.success("https://www.shopkart.example/luma-k7/p/itm1", "Luma K7\n₹24,999\nIn stock"));
        assertFalse("full URL from another site must be rejected", fullUrlOther.ok);

        SearchWatch w = new SearchWatch("Find Luma K7 price", T0);
        w.recordShopPage(domainOnlyOther);
        w.recordShopPage(fullUrlOther);
        String refused = w.showPrices(new JSONArray().put(new JSONObject()
                .put("url", askedA).put("name", "Luma K7").put("price", "₹24,999")));
        assertTrue("Shop B's price must never verify under Shop A's link: " + refused, refused.startsWith("Refused:"));

        assertTrue(ShopPage.sameShopSite("bazaarone.example", "https://m.bazaarone.example/dp/B0K7"));
        assertTrue(ShopPage.sameShopSite("bazaarone.example", "https://dl.bazaarone.example/dp/B0K7"));
        assertFalse(ShopPage.sameShopSite("bazaarone.example", "https://shopkart.example/luma-k7"));
    }

    // ---------------------------------------------------------------- Blocker 4: Old run never enters next run

    @Test
    public void oldRunFinishingAfterNewRunBeganNeverEntersNewSearchWatch() throws Exception {
        String chat = "chat-stale-run";
        String tok1 = McpServer.grant(chat);
        McpServer.claim(chat, tok1);
        String tok2 = null;
        try {
            Sessions.Session s = new Sessions.Session(chat, "opencode");
            s.running = true;
            SearchWatch w1 = new SearchWatch("Find Luma K7 price", T0);
            s.search = w1;

            // User stops Run 1 and starts Run 2 ("Find AeroPods price").
            tok2 = McpServer.grant(chat);
            McpServer.claim(chat, tok2);
            SearchWatch w2 = new SearchWatch("Find AeroPods price", T0 + 5_000);
            s.search = w2;
            s.outcome = null;

            ShopPage.Result oldPage = readHtml("https://www.bazaarone.example/dp/LUMAK7",
                    "<html><body><h1>Luma K7</h1><div>₹79,900</div></body></html>");
            assertTrue(oldPage.ok);

            // Late Run 1 tool completion attempts to record page, show_prices, and take first shop.
            assertNull("old run gets no activeSearch", ChatHub.activeSearch(s, chat, tok1));
            assertSame("new run gets w2", w2, ChatHub.activeSearch(s, chat, tok2));

            ChatHub.recordShopPageForRun(s, chat, tok1, oldPage);
            assertFalse("Run 1 must not set usedShopTools on Run 2", w2.usedShopTools());
            assertTrue("Run 1 must not add failed shops to Run 2", w2.takeFailedShops().isEmpty());

            String staleShow = ChatHub.showPricesForRun(s, chat, tok1, new JSONArray().put(new JSONObject()
                    .put("url", "https://www.bazaarone.example/dp/LUMAK7").put("price", "₹79,900")));
            assertTrue("Run 1 show_prices refused: " + staleShow, staleShow.startsWith("Refused:"));
            assertNull("Run 1 firstShop ignored", ChatHub.firstShopForRun(s, chat, tok1, "Luma K7 ₹79,900"));
            assertNull("Run 1 firstShopPage ignored", ChatHub.firstShopPageForRun(s, chat, tok1, oldPage));

            // Run 2's own result records cleanly into w2.
            ShopPage.Result newPage = readHtml("https://www.novamart.example/p/aeropods",
                    "<html><body><h1>AeroPods</h1><div>₹12,900</div></body></html>");
            ChatHub.recordShopPageForRun(s, chat, tok2, newPage);
            assertTrue("Run 2 recorded its own page", w2.usedShopTools());
            String ok2 = ChatHub.showPricesForRun(s, chat, tok2, new JSONArray().put(new JSONObject()
                    .put("url", "https://www.novamart.example/p/aeropods").put("name", "AeroPods").put("price", "₹12,900")));
            assertTrue("Run 2 show_prices accepted: " + ok2, ok2.contains("Price list ready (1)"));

            // Once Run 2 is stopped, tok2 is also rejected.
            s.outcome = "stopped";
            assertNull("stopped run gets no activeSearch", ChatHub.activeSearch(s, chat, tok2));
        } finally {
            McpServer.revoke(tok1);
            if (tok2 != null) McpServer.revoke(tok2);
            McpServer.forget(chat);
        }
    }

    // ---------------------------------------------------------------- Blocker 5: Silent end with nothing read

    @Test
    public void silentEndWithNothingReadAlwaysProducesVisibleAnswerForPriceRequest() throws Exception {
        // 1. Price request where all read_shop_page calls fail (e.g. safety-blocked http://) and AI writes no text.
        SearchWatch wFail = new SearchWatch("Find Luma K7 price", T0);
        ShopPage.Result blocked = ShopPage.read("http://www.bazaarone.example/dp/B0K7", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", "₹24,999", ""), null);
        assertEquals(ShopPage.FailureKind.SAFETY_BLOCKED, blocked.failureKind);
        wFail.recordShopPage(blocked);
        assertEquals("Could not confirm a price on the shop's page.", wFail.consumeSilentEndReply(false, null));

        // 2. Price request where nothing was read at all and AI ended cleanly without text.
        SearchWatch wEmpty = new SearchWatch("Compare AeroPods prices", T0);
        assertEquals("Could not confirm a price on the shop's page.", wEmpty.consumeSilentEndReply(false, null));

        // 3. Price request where page was read, show_prices was refused, and AI wrote no text -> fallback uses page price.
        SearchWatch wRefused = new SearchWatch("Find Luma K7 price", T0);
        ShopPage.Result readOk = readHtml("https://www.bazaarone.example/dp/B0K7",
                "<html><body><h1>Luma K7</h1><div>₹24,999</div></body></html>");
        wRefused.recordShopPage(readOk);
        wRefused.showPrices(new JSONArray().put(new JSONObject()
                .put("url", "https://www.bazaarone.example/dp/B0K7").put("price", "₹19,999")));
        String fb = wRefused.consumeSilentEndReply(false, null);
        assertNotNull(fb);
        assertTrue("fallback states shop price: " + fb, fb.contains("₹24,999"));

        // 4. Not triggered when AI already wrote text, run stopped/failed, or non-shopping request.
        assertNull(wEmpty.consumeSilentEndReply(true, null));
        assertNull(wEmpty.consumeSilentEndReply(false, "stopped"));
        assertNull(wEmpty.consumeSilentEndReply(false, "failed"));
        SearchWatch nonShop = new SearchWatch("Draft a reply to Sam", T0);
        assertNull(nonShop.consumeSilentEndReply(false, null));
    }

    // ---------------------------------------------------------------- LATER fixes in Commit 1

    @Test
    public void browserReturnHandlesFailedRedirectTimeoutAndReusedTab() {
        String chrome = "com.android.chrome";
        String maya = "app.maya";
        String notes = "com.example.notes";

        // Failed cross-domain redirect timeout (finalSite empty) when Maya opened Chrome over Maya/Notes.
        boolean ownBefore = ShopPage.isOwnOpenedPage(chrome, chrome, maya, "https://verify.partner.example/check", "bazaarone.example", "");
        assertTrue("browser opened over Maya is still ours to leave when owner did not touch", ownBefore);
        assertEquals(ShopPage.ReturnAction.BACK_ONCE,
                ShopPage.decideBrowserReturn(false, ownBefore, false, maya, chrome, maya));

        // Second browser read reused EXTRA_APPLICATION_ID tab: BACK_ONCE landed on Shop 1 while still in Chrome.
        boolean stillOwn = ShopPage.isOwnOpenedPage(chrome, chrome, notes, "https://www.shopkart.example/item1", "bazaarone.example", "bazaarone.example");
        assertTrue("still in Chrome after Back over Notes brings Notes back", stillOwn);
        assertEquals(ShopPage.ReturnAction.BRING_PREV_APP,
                ShopPage.decideBrowserReturn(false, stillOwn, true, notes, chrome, maya));

        // When owner was ALREADY in Chrome before Maya opened the shop, Back to their own tab leaves them there.
        boolean ownersOwnTab = ShopPage.isOwnOpenedPage(chrome, chrome, chrome, "https://news.example/story", "bazaarone.example", "");
        assertFalse("owner's own browser tab is left alone", ownersOwnTab);
        assertEquals(ShopPage.ReturnAction.NONE,
                ShopPage.decideBrowserReturn(false, ownersOwnTab, true, chrome, chrome, maya));
    }

    @Test
    public void readShopPageSchemaSaysHttpsOnly() throws Exception {
        JSONObject schema = Tools.readShopPageToolSchema();
        String desc = schema.getString("description");
        String urlDesc = schema.getJSONObject("inputSchema")
                .getJSONObject("properties").getJSONObject("url").getString("description");
        assertTrue("description says https", desc.contains("https"));
        assertFalse("description no longer claims http/https", desc.contains("http/https") || desc.contains("http(s)"));
        assertTrue("url parameter says https", urlDesc.contains("https"));
        assertFalse("url parameter no longer claims http(s)", urlDesc.contains("http(s)") || urlDesc.contains("http/https"));
    }

    @Test
    public void failedBrowserCheckDoesNotOfferCheckInBrowserAgainAndTryAnotherDoesNotFold() {
        ShopPage.Result browserFailed = ShopPage.read(
                "https://www.bazaarone.example/dp/B0K7",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"),
                (u, ms) -> ShopPage.PhoneReply.fail("page did not finish loading in 20 s"));
        assertEquals(ShopPage.FailureKind.BROWSER_FAILED, browserFailed.failureKind);
        ShopPage.ChoiceRow failedRow = ShopPage.ChoiceRow.of(browserFailed);
        assertNotNull(failedRow);
        assertFalse("Check in browser not offered after browser check already failed", failedRow.offersBrowserCheck());
        assertFalse("Check button cannot be claimed after browser failure", failedRow.claimCheck());
        assertTrue("Try another shop still offered", failedRow.claimOther());

        // Try another shop in the bubble does not fold the chat; Check in browser does.
        assertFalse("Try another shop keeps bubble open", ShopChoiceCard.foldsOnTap(false));
        assertTrue("Check in browser folds bubble", ShopChoiceCard.foldsOnTap(true));
    }
}
