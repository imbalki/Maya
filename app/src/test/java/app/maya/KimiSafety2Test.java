package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Regression tests for Kimi's second safety review of 42891377 (points 1-6).
 */
public class KimiSafety2Test {

    private static final ShopPage.Resolver PUBLIC_DNS =
            host -> new InetAddress[]{InetAddress.getByAddress(new byte[]{1, 1, 1, 1})};

    // Point 1: DirectPhone captures CALLER_GONE and CALLER_KEY (outside session Stop), and reply_notification checks Stop.
    @Test
    public void point1DirectPhoneAndReplyNotificationCheckOutsideStopAndCallerGone() throws Exception {
        String dp = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        assertTrue("DirectPhone captures CALLER_KEY for outside-session Stop",
                dp.contains("McpServer.CALLER_KEY.get()"));
        assertTrue("DirectPhone captures CALLER_GONE on the calling thread",
                dp.contains("McpServer.CALLER_GONE.get()"));
        assertTrue("DirectPhone checks Background.outsideStopped",
                dp.contains("Background.outsideStopped"));
        assertTrue("DirectPhone uses non-blocking lastKnownGone on the main thread",
                dp.contains("McpServer.lastKnownGone"));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int rnStart = tools.indexOf("private String replyNotification(");
        int rnSend = tools.indexOf("Triggers.sendReply(", rnStart);
        assertTrue("replyNotification found", rnStart > 0 && rnSend > rnStart);
        String rnBody = tools.substring(rnStart, rnSend);
        assertTrue("replyNotification checks stoppedNow right before sendReply",
                rnBody.contains("stoppedNow()"));
    }

    // Point 2: Decoded path + query for action and sign-in/out URLs, ?action=buy fixed, Myntra /<digits>/buy preserved.
    @Test
    public void point2EncodedActionAndSignOutUrlsAndActionBuyAreRefused() {
        AtomicInteger browserOpens = new AtomicInteger(0);
        ShopPage.PhoneFallback fakeBrowser = (u, ms) -> {
            browserOpens.incrementAndGet();
            return ShopPage.PhoneReply.success(u, "₹999");
        };

        // Encoded action path /%61dd-to-cart
        ShopPage.Result encCart = ShopPage.read("https://shop.example/%61dd-to-cart?sku=nova",
                PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", "<html><body>₹999</body></html>", ""),
                fakeBrowser, () -> false, 5_000);
        assertFalse("encoded /%61dd-to-cart must be refused", encCart.ok);

        // ?action=buy (previously bypassed due to extra '=' in regex)
        ShopPage.Result actBuy = ShopPage.read("https://shop.example/dp/ITEM12345?action=buy",
                PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", "<html><body>₹999</body></html>", ""),
                fakeBrowser, () -> false, 5_000);
        assertFalse("?action=buy must be refused", actBuy.ok);

        // Encoded ?%61ction=%62uy
        ShopPage.Result encBuy = ShopPage.read("https://shop.example/dp/ITEM12345?%61ction=%62uy",
                PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", "<html><body>₹999</body></html>", ""),
                fakeBrowser, () -> false, 5_000);
        assertFalse("encoded ?%61ction=%62uy must be refused", encBuy.ok);

        // Double-encoded /%2561dd-to-cart
        ShopPage.Result dblCart = ShopPage.read("https://shop.example/%2561dd-to-cart",
                PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", "<html><body>₹999</body></html>", ""),
                fakeBrowser, () -> false, 5_000);
        assertFalse("double-encoded /%2561dd-to-cart must be refused", dblCart.ok);

        // Still encoded after 3 decodes (4x encoded) and broken percent-encoding -> refused
        ShopPage.Result overEnc = ShopPage.read("https://shop.example/%25252561dd-to-cart",
                PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", "<html><body>₹999</body></html>", ""),
                fakeBrowser, () -> false, 5_000);
        assertFalse("4x encoded URL must be refused", overEnc.ok);

        ShopPage.Result brokenPct = ShopPage.read("https://shop.example/dp/ITEM12345?x=%ZZ",
                PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", "<html><body>₹999</body></html>", ""),
                fakeBrowser, () -> false, 5_000);
        assertFalse("broken percent-encoding must be refused", brokenPct.ok);

        // Short link redirecting to encoded /%73ign-out -> refused before HTTP body or browser fallback
        ShopPage.Result shortSignOut = ShopPage.read("https://fkrt.in/xyz123",
                PUBLIC_DNS, (u, ms) -> {
                    if (u.contains("fkrt.in")) return new ShopPage.HttpReply(302, "https://www.flipkart.com/%73ign-out", "", "");
                    return new ShopPage.HttpReply(500, "", "", "HTTP 500");
                }, fakeBrowser, () -> false, 5_000);
        assertFalse("short link to encoded /%73ign-out must be refused", shortSignOut.ok);

        // Myntra product URL with ?action=buy -> refused
        ShopPage.Result myntraAct = ShopPage.read("https://www.myntra.com/tshirts/brand/tee/12345678/buy?action=buy",
                PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", "<html><body>₹999</body></html>", ""),
                fakeBrowser, () -> false, 5_000);
        assertFalse("Myntra product URL with ?action=buy must be refused", myntraAct.ok);

        assertEquals("phone browser must NEVER be opened for refused action/sign-out URLs", 0, browserOpens.get());

        // Exact Myntra /<digits>/buy product page stays allowed
        ShopPage.Result myntraOk = ShopPage.read("https://www.myntra.com/tshirts/brand/tee/12345678/buy",
                PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", "<html><body><h1>Cotton Tee</h1><div>₹799</div></body></html>", ""),
                null, () -> false, 5_000);
        assertTrue("Myntra exact /<digits>/buy product page stays allowed", myntraOk.ok);
    }

    // Point 3: Default HTTPS port rule also applies to the initial URL of read_shop_page.
    @Test
    public void point3NonDefaultPortOnInitialReadShopPageUrlIsRefused() {
        AtomicInteger httpCalls = new AtomicInteger(0);
        AtomicInteger browserOpens = new AtomicInteger(0);
        ShopPage.Result res = ShopPage.read("https://shop.example:8443/dp/ITEM12345",
                PUBLIC_DNS,
                (u, ms) -> { httpCalls.incrementAndGet(); return new ShopPage.HttpReply(500, "", "", "HTTP 500"); },
                (u, ms) -> { browserOpens.incrementAndGet(); return ShopPage.PhoneReply.success(u, "₹999"); },
                () -> false, 5_000);
        assertFalse("non-default port 8443 on initial URL must be refused", res.ok);
        assertEquals(ShopPage.FailureKind.SAFETY_BLOCKED, res.failureKind);
        assertEquals("neither HTTP nor phone browser may run on non-default port", 0, httpCalls.get());
        assertEquals("phone browser must not open non-default port", 0, browserOpens.get());
    }

    // Point 4: Phone browser with an empty address bar must fail unless the asked shop was shown and no other site followed.
    @Test
    public void point4EmptyPhoneBrowserUrlBarIsRefusedUnlessShopConfirmedWithoutLeaving() {
        ShopPage.Result emptyBar = ShopPage.read("https://www.shopkart.example/dp/ITEM12345",
                PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(202, "", "", "robot check or verification page"),
                (u, ms) -> ShopPage.PhoneReply.success("", "Nova Phone\n₹24,999\nIn stock"),
                () -> false, 5_000);
        assertFalse("empty finalUrl from phone browser must fail", emptyBar.ok);
        assertTrue("reason says could not be read: " + emptyBar.reason,
                emptyBar.reason.toLowerCase().contains("could not be read"));

        // BrowserBarTrack: empty throughout -> refused
        ShopPage.BrowserBarTrack neverShown = new ShopPage.BrowserBarTrack("flipkart.com");
        assertFalse(neverShown.update(""));
        assertFalse(neverShown.update("   "));
        assertEquals("", neverShown.confirmedUrl());

        // BrowserBarTrack: showed asked shop, then bar auto-hid (empty) -> allowed with confirmed URL
        ShopPage.BrowserBarTrack hidAfterShop = new ShopPage.BrowserBarTrack("flipkart.com");
        assertTrue(hidAfterShop.update("https://www.flipkart.com/s25/p/itm123"));
        assertTrue(hidAfterShop.update(""));
        assertEquals("https://www.flipkart.com/s25/p/itm123", hidAfterShop.confirmedUrl());

        // BrowserBarTrack: showed asked shop, then navigated to another site, then bar became empty -> refused
        ShopPage.BrowserBarTrack leftToOther = new ShopPage.BrowserBarTrack("flipkart.com");
        assertTrue(leftToOther.update("https://www.flipkart.com/s25/p/itm123"));
        assertFalse(leftToOther.update("https://evil.example/fake"));
        assertFalse(leftToOther.update(""));
        assertEquals("", leftToOther.confirmedUrl());
    }

    // Point 5: Non-product URL like /results?term=samsung+s25 must carry SEARCH_PAGE_NOTE in both show_prices and app fallback.
    @Test
    public void point5NonProductUrlCarriesCheckBeforeBuyingMarkInShowPricesAndAppFallback() throws Exception {
        String resultsUrl = "https://www.shop.example/results?term=samsung+s25";
        String html = "<html><head><title>Samsung Galaxy S25 256 GB</title></head>"
                + "<body><h1>Samsung Galaxy S25 256 GB</h1><div>₹60,678</div></body></html>";
        ShopPage.Result page = ShopPage.read(resultsUrl, PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", html, ""), null, () -> false, 5_000);
        assertTrue(page.ok);

        // (a) App's own fallback list
        String fallback = ShopPage.buildAppFallbackPrices(Collections.singletonList(page), Collections.emptyMap(),
                "price of Samsung Galaxy S25 256 GB", null, null);
        assertTrue("app fallback for /results?term=... must carry check-before-buying mark: " + fallback,
                fallback.contains(ShopPage.SEARCH_PAGE_NOTE));

        // (b) show_prices list
        Map<String, ShopPage.Result> readMap = new LinkedHashMap<>();
        readMap.put(ShopPage.canonicalShopUrl(resultsUrl), page);
        JSONArray items = new JSONArray().put(new JSONObject()
                .put("url", resultsUrl)
                .put("name", "Samsung Galaxy S25 256 GB")
                .put("price", "₹60,678"));
        ShopPage.ShowPricesResult sp = ShopPage.buildPriceList(items, readMap, Collections.emptySet());
        assertNotNull(sp.list);
        assertTrue("show_prices for /results?term=... must carry check-before-buying mark: " + sp.list.text,
                sp.list.text.contains(ShopPage.SEARCH_PAGE_NOTE));

        // (c) Known product URL (/dp/<id>) stays confirmed (no check-before-buying mark)
        String pdpUrl = "https://www.amazon.in/Samsung-Galaxy-S25/dp/B0S25OK001";
        ShopPage.Result pdp = ShopPage.read(pdpUrl, PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", html, ""), null, () -> false, 5_000);
        assertTrue(pdp.ok);
        Map<String, ShopPage.Result> pdpMap = new LinkedHashMap<>();
        pdpMap.put(ShopPage.canonicalShopUrl(pdpUrl), pdp);
        JSONArray pdpItems = new JSONArray().put(new JSONObject()
                .put("url", pdpUrl)
                .put("name", "Samsung Galaxy S25 256 GB")
                .put("price", "₹60,678"));
        ShopPage.ShowPricesResult spPdp = ShopPage.buildPriceList(pdpItems, pdpMap, Collections.emptySet());
        assertNotNull(spPdp.list);
        assertFalse("known /dp/ product page stays confirmed: " + spPdp.list.text,
                spPdp.list.text.contains(ShopPage.SEARCH_PAGE_NOTE));
    }

    // Point 6: "Sign into X", "Log into X", "Turn notifications on" stop on skip.
    @Test
    public void point6SignIntoLogIntoAndTurnNotificationsOnStopOnSkip() {
        assertEquals(AskRules.SKIPPED_STOP,
                AskRules.skippedReply("Sign in", true, "Sign into ExampleShop?", Arrays.asList("Sign in", "Cancel"), false));
        assertEquals(AskRules.SKIPPED_STOP,
                AskRules.skippedReply("Log in", true, "Log into ExampleShop?", Arrays.asList("Log in", "Skip"), false));
        assertEquals(AskRules.SKIPPED_STOP,
                AskRules.skippedReply("Yes", true, "Turn notifications on?", Arrays.asList("Yes", "No"), false));
        assertEquals(AskRules.SKIPPED_STOP,
                AskRules.skippedReply(null, true, "Sign into ExampleShop?", Arrays.asList("Yes", "No"), false));
        assertEquals(AskRules.SKIPPED_STOP,
                AskRules.skippedReply(null, true, "Turn notifications on?", Arrays.asList("Yes", "No"), false));
        assertFalse("Turn notifications on must not auto-proceed",
                AskRules.mayGoOn("Turn notifications on?", Arrays.asList("Yes", "No"), "Yes", false));
        assertFalse("Sign into X must not auto-proceed",
                AskRules.mayGoOn("Sign into ExampleShop?", Arrays.asList("Yes", "No"), "Yes", false));

        // Safe shopping choice still proceeds with Any on skip
        assertEquals(AskRules.SKIPPED_SHOPPING,
                AskRules.skippedReply(null, true, "Which storage?", Arrays.asList("128 GB", "256 GB", "Any"), false));
    }
}
