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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fix7 tests:
 * 1. No wandering after two shops are read in a shop look-up.
 * 2. Never end empty-handed: early warning, app-built fallback prices from read pages (and silence detection),
 *    while a user-stopped run stays completely refused.
 * 5. Blocked shop read (HTTP + lock wait + phone browser) ends under 8 s.
 */
public class Fix7Test {
    private static final long T0 = 100_000L;
    private static final ShopPage.Resolver PUBLIC_DNS = host -> new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};

    private static ShopPage.Result readHtml(String url, String html) {
        return ShopPage.read(url, PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", html, ""), null);
    }

    // ---------------------------------------------------------------- Point 1: No wandering

    @Test
    public void noWanderingBlocksAlreadyReadShopAfterTwoShopsRead() throws Exception {
        SearchWatch w = new SearchWatch("Find cheapest Horizon Book paperback", T0);
        ShopPage.Result s1 = readHtml("https://www.shopalpha.example/search?q=horizon+book",
                "<html><body><a href='/p/itm111'>Horizon Book Paperback</a><div>₹210</div></body></html>");
        ShopPage.Result s2 = readHtml("https://www.shopbeta.example/s?k=horizon+book",
                "<html><body><a href='/dp/B0BOOK0001'>Horizon Book Paperback</a><div>₹240</div></body></html>");
        ShopPage.Result s3Fail = ShopPage.read("https://www.shopgamma.example/search?q=horizon", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(202, "", "", "robot check or verification page"), null);
        w.recordShopPage(s1);
        assertNull("only 1 shop read so far: still allowed", w.alreadyReadShopReply("https://www.shopalpha.example/search?q=horizon"));

        w.recordShopPage(s2);
        w.recordShopPage(s3Fail);
        assertEquals(SearchWatch.ALREADY_READ_SHOP,
                w.alreadyReadShopReply("https://www.shopalpha.example/search?q=horizon+paperback"));
        assertEquals(SearchWatch.ALREADY_READ_SHOP,
                w.alreadyReadShopReply("https://www.shopbeta.example/s?k=horizon"));
        assertNull("failed shop that could not be read is NOT blocked",
                w.alreadyReadShopReply("https://www.shopgamma.example/search?q=horizon"));
        assertTrue("FreshScreen skips already-read refusal",
                TestFiles.read("src/main/java/app/maya/FreshScreen.java").contains("\"already read;\""));

        // Exceptions: keep looking, user asked to open/act in that shop, or user named another page.
        SearchWatch keep = new SearchWatch("Find cheapest Horizon Book", T0);
        keep.recordShopPage(s1);
        keep.recordShopPage(s2);
        keep.userSaid("keep looking");
        assertNull("keep looking lifts no-wandering guard",
                keep.alreadyReadShopReply("https://www.shopalpha.example/search?q=horizon"));

        SearchWatch openReq = new SearchWatch("Open shopalpha and find Horizon Book price", T0);
        openReq.recordShopPage(s1);
        openReq.recordShopPage(s2);
        assertNull("user asked to open that shop: not blocked",
                openReq.alreadyReadShopReply("https://www.shopalpha.example/search?q=horizon"));

        SearchWatch namedPage = new SearchWatch("Compare Horizon Book price on another page", T0);
        namedPage.recordShopPage(s1);
        namedPage.recordShopPage(s2);
        assertNull("user named another page: not blocked",
                namedPage.alreadyReadShopReply("https://www.shopalpha.example/search?q=horizon"));

        // Wire check in Tools.java: openUrlChecked + tap/scroll/find call the guard.
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("openUrlChecked checks alreadyReadShopReply", tools.contains("alreadyReadShopReply("));
        assertTrue("browser tap/scroll/find check alreadyReadBrowserShop", tools.contains("alreadyReadBrowserShop()"));
        assertTrue("readShopPage checks searchEngineReadReply", tools.contains("searchEngineReadReply("));
        assertTrue("readShopPage skips phone browser for search engines", tools.contains("skipPhoneBrowserForSearchEngine("));
        assertTrue("screen-acting tools wait boundedly for phone browser return", tools.contains("awaitPhoneBrowserIdle("));
    }

    @Test
    public void searchEnginesNeverUsePhoneBrowserAndStopAfterTwoShops() {
        assertTrue(SearchWatch.isSearchEngineUrl("https://html.duckduckgo.com/html/?q=running+shoes"));
        assertTrue(SearchWatch.isSearchEngineUrl("https://lite.duckduckgo.com/lite/?q=shoes"));
        assertTrue(SearchWatch.isSearchEngineUrl("https://www.google.co.in/search?q=shoes"));
        assertTrue(SearchWatch.isSearchEngineUrl("https://in.search.yahoo.com/search?p=shoes"));
        assertEquals("", SearchWatch.site("https://html.duckduckgo.com/html/?q=running+shoes"));
        assertFalse(SearchWatch.isSearchEngineUrl("https://www.flipkart.com/search?q=shoes"));
        assertFalse(SearchWatch.isSearchEngineUrl("https://evil-duckduckgo.com/search?q=shoes"));

        assertTrue("search engine skips phone browser in shop look-up",
                ShopPage.skipPhoneBrowserForSearchEngine("https://html.duckduckgo.com/html/?q=shoes", true));
        assertFalse("normal shop still allows phone browser",
                ShopPage.skipPhoneBrowserForSearchEngine("https://www.flipkart.com/search?q=shoes", true));
        assertFalse("non-shop look-up unchanged",
                ShopPage.skipPhoneBrowserForSearchEngine("https://html.duckduckgo.com/html/?q=shoes", false));

        SearchWatch w = new SearchWatch("Find cheapest running shoes", T0);
        ShopPage.Result s1 = readHtml("https://www.shopalpha.example/search?q=shoes",
                "<html><body><a href='/p/itm111'>Running Shoes</a><div>₹999</div></body></html>");
        ShopPage.Result s2 = readHtml("https://www.shopbeta.example/s?k=shoes",
                "<html><body><a href='/dp/B0SHOE0001'>Running Shoes</a><div>₹1,199</div></body></html>");
        w.recordShopPage(s1);
        assertNull("before two shops, search engine read is still allowed (HTTP only)",
                w.searchEngineReadReply("https://html.duckduckgo.com/html/?q=shoes"));
        w.recordShopPage(s2);
        assertEquals(SearchWatch.TWO_SHOPS_SEARCH_ENGINE,
                w.searchEngineReadReply("https://html.duckduckgo.com/html/?q=site%3Aflipkart.com+shoes"));
        assertEquals(SearchWatch.TWO_SHOPS_SEARCH_ENGINE,
                w.searchEngineReadReply("https://www.google.com/search?q=shoes"));
        assertNull("ordinary shop is not a search engine",
                w.searchEngineReadReply("https://www.shopgamma.example/search?q=shoes"));

        // Same exceptions as already-read rule: keep looking / user action / named page.
        w.userSaid("keep looking");
        assertNull("keep looking lifts search-engine stop",
                w.searchEngineReadReply("https://html.duckduckgo.com/html/?q=shoes"));
    }

    // ---------------------------------------------------------------- Point 2: Never end empty-handed

    @Test
    public void earlyWarningAppFallbackPricesAndSilenceDetection() throws Exception {
        // 1. Early warning fires once before wrapUpDue.
        SearchWatch wWarn = new SearchWatch("Find Horizon Book price", T0);
        wWarn.sawSearch();
        wWarn.handed(T0 + 10_000);
        assertNull(wWarn.takeNearLimitNotice(T0 + 25_000, from -> (T0 + 25_000) - from));
        assertEquals(SearchWatch.TIME_NEARLY_UP,
                wWarn.takeNearLimitNotice(T0 + 31_000, from -> (T0 + 31_000) - from));
        assertNull("early warning is one-shot",
                wWarn.takeNearLimitNotice(T0 + 35_000, from -> (T0 + 35_000) - from));

        // 2. App builds prices directly from read search + product pages: fits request + card answers,
        //    both shops included, lowest first, sold out skipped, unchecked search rows marked clearly,
        //    refused show_prices matching cards preferred, AI-only invented price NEVER shown.
        SearchWatch w = new SearchWatch("Find GrainStar Grain Rice price", T0);
        w.userAnswered("ANSWER: \u201cClassic\u201d");
        w.userAnswered("ANSWER: \u201c5 kg\u201d");

        String shop1Html = "<html><body>"
                + "<div><a href='/grainstar-classic-5kg/p/itm100001'>GrainStar Classic Grain Rice 5 kg</a><div>₹490</div></div>"
                + "<div><a href='/grainstar-classic-1kg/p/itm100002'>GrainStar Classic Grain Rice 1 kg</a><div>₹150</div></div>"
                + "<div><a href='/grainstar-oos-5kg/p/itm100003'>GrainStar Classic Grain Rice 5 kg Out of stock</a><div>₹410</div></div>"
                + "<div><a href='/other-rice-5kg/p/itm100004'>OtherBrand Plain Rice 5 kg</a><div>₹320</div></div>"
                + "</body></html>";
        String shop2Html = "<html><body>"
                + "<div><a href='/dp/B0RICE0001'>GrainStar Classic Grain Rice 5 kg Pack</a><div>₹515</div></div>"
                + "<div><a href='/dp/B0RICE0002'>GrainStar Classic Grain Rice 5 kg Super</a><div>₹540</div></div>"
                + "</body></html>";
        String shop2Pdp = "<html><head><title>GrainStar Classic Grain Rice 5 kg Super</title>"
                + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"GrainStar Classic Grain Rice 5 kg Super\","
                + "\"offers\":{\"@type\":\"Offer\",\"price\":\"535\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}</script>"
                + "</head><body><h1>GrainStar Classic Grain Rice 5 kg Super</h1><div>₹535</div></body></html>";

        w.recordShopPage(readHtml("https://www.shopalpha.example/search?q=grainstar", shop1Html));
        w.recordShopPage(readHtml("https://www.shopbeta.example/s?k=grainstar", shop2Html));
        w.recordShopPage(readHtml("https://www.shopbeta.example/dp/B0RICE0002", shop2Pdp));

        // Refused show_prices with an AI-invented price (₹99) + a real matching card (₹515).
        JSONArray refusedItems = new JSONArray()
                .put(new JSONObject().put("url", "https://www.shopalpha.example/search?q=grainstar")
                        .put("name", "GrainStar Classic Grain Rice 5 kg").put("price", "₹99"))
                .put(new JSONObject().put("url", "https://www.shopbeta.example/dp/B0RICE0001")
                        .put("name", "GrainStar Classic Grain Rice 5 kg Pack").put("price", "₹515"));
        w.recordProposedItems(refusedItems);

        assertTrue(w.hasAppFallback());
        String fallback = w.buildAppFallbackReply(ShopPage.SEARCH_PAGE_NOTE);
        assertNotNull(fallback);
        assertTrue("includes lowest fitting card from shopalpha (₹490): " + fallback,
                fallback.contains("L1  ₹490") && fallback.contains("itm100001"));
        assertTrue("includes fitting card from shopbeta (₹515): " + fallback,
                fallback.contains("₹515") && fallback.contains("B0RICE0001"));
        assertTrue("includes verified PDP price (₹535): " + fallback,
                fallback.contains("₹535") && fallback.contains("B0RICE0002"));
        assertFalse("excludes wrong pack size (1 kg / ₹150): " + fallback, fallback.contains("₹150"));
        assertFalse("excludes sold-out card (₹410): " + fallback, fallback.contains("₹410"));
        assertFalse("excludes unrelated product (₹320): " + fallback, fallback.contains("₹320"));
        assertFalse("never shows AI-invented price (₹99): " + fallback, fallback.contains("₹99"));
        // Unchecked search rows carry the exact warning; verified PDP row does not.
        String[] lines = fallback.split("\n");
        assertTrue("L1 search card marked unchecked: " + lines[0], lines[0].contains(ShopPage.SEARCH_PAGE_NOTE));
        boolean foundCheckedPdp = false;
        for (String ln : lines) {
            if (ln.contains("B0RICE0002")) {
                foundCheckedPdp = true;
                assertFalse("checked PDP must not be marked unchecked: " + ln, ln.contains(ShopPage.SEARCH_PAGE_NOTE));
            }
        }
        assertTrue("verified PDP row present", foundCheckedPdp);

        // 3. Pages read, but NO card fits -> shows read page links L1, L2 with "price not confirmed, open to check".
        SearchWatch noFit = new SearchWatch("Find Cobalt Widget Pro 9000 price", T0);
        noFit.recordShopPage(readHtml("https://www.shopalpha.example/search?q=cobalt",
                "<html><body><a href='/other/p/itm999999'>Unrelated Item</a><div>₹500</div></body></html>"));
        noFit.recordShopPage(readHtml("https://www.shopbeta.example/s?k=cobalt",
                "<html><body><a href='/dp/B0OTHER999'>Something Else</a><div>₹600</div></body></html>"));
        String linksFallback = noFit.buildAppFallbackReply(ShopPage.SEARCH_PAGE_NOTE);
        assertNotNull(linksFallback);
        assertTrue("shows L1 with page link and not-confirmed note: " + linksFallback,
                linksFallback.contains("L1") && linksFallback.contains("shopalpha.example")
                        && linksFallback.contains(ShopPage.PAGE_NOT_CONFIRMED_NOTE));
        assertTrue("shows L2 with second shop link: " + linksFallback,
                linksFallback.contains("L2") && linksFallback.contains("shopbeta.example"));
        assertFalse("must not say Could not confirm a price when pages were read: " + linksFallback,
                linksFallback.contains("Could not confirm a price"));

        // 4. AI silence detection excludes waiting card time; triggers at AI_SILENCE_MS working silence.
        SearchWatch wSil = new SearchWatch("Find GrainStar Rice price", T0);
        wSil.recordShopPage(readHtml("https://www.shopalpha.example/search?q=grainstar", shop1Html));
        long lastEv = T0 + 20_000;
        // 120 s wall clock elapsed, but 100 s was spent waiting on a card -> only 20 s working -> NOT silent.
        assertFalse("card wait must not count as AI silence",
                wSil.aiSilentDue(lastEv + 120_000, lastEv, from -> 20_000L));
        // 90 s working silence -> triggers!
        assertTrue("90 s working silence triggers app fallback",
                wSil.aiSilentDue(lastEv + SearchWatch.AI_SILENCE_MS, lastEv, from -> SearchWatch.AI_SILENCE_MS));

        // 5. User-stopped run shows NOTHING new.
        wSil.userStopped();
        assertFalse("user-stopped run has no app fallback", wSil.hasAppFallback());
        assertNull("user-stopped run builds no fallback reply", wSil.buildAppFallbackReply(ShopPage.SEARCH_PAGE_NOTE));
        assertNull("user-stopped run silent end returns null", wSil.consumeSilentEndReply(false, null));
        assertFalse("user-stopped run is not aiSilentDue",
                wSil.aiSilentDue(lastEv + 200_000, lastEv, from -> 200_000L));
    }

    // ---------------------------------------------------------------- Point 5: Blocked shop read under 8 s

    @Test
    public void blockedShopReadWithSlowHttpLockAndPhoneBrowserEndsUnder8Seconds() throws Exception {
        // 1. Slow fake HTTP (2.2 s -> robot check) + slow fake phone browser (sleeps its given timeoutMs, capped).
        AtomicInteger seenPhoneBudget = new AtomicInteger();
        long t1 = System.currentTimeMillis();
        ShopPage.Result r1 = ShopPage.read("https://www.blockedshop.example/tshirts", PUBLIC_DNS,
                (u, ms) -> {
                    sleepQuiet(Math.min(2_200, ms));
                    return new ShopPage.HttpReply(202, "", "", "robot check or verification page");
                },
                (u, ms) -> {
                    seenPhoneBudget.set(ms);
                    sleepQuiet(Math.min(10_000, ms));
                    return ShopPage.PhoneReply.fail("page could not be read in 8 s");
                }, () -> false, 4_000);
        long dt1 = System.currentTimeMillis() - t1;
        assertFalse(r1.ok);
        assertTrue("phone budget was reduced by HTTP time (got " + seenPhoneBudget.get() + " ms)",
                seenPhoneBudget.get() > 0 && seenPhoneBudget.get() <= 2_100);
        assertTrue("slow HTTP + slow phone browser ended within shared budget: " + dt1 + " ms", dt1 < 4_600);

        // 2. Slow fake lock holder (holds PHONE_BROWSER_LOCK for 10 s): read must time out on lock within budget.
        CountDownLatch lockHeld = new CountDownLatch(1);
        AtomicBoolean releaseLock = new AtomicBoolean(false);
        Thread holder = new Thread(() -> {
            try {
                ShopPage.phoneBrowserLockForTests().acquire();
                lockHeld.countDown();
                long end = System.currentTimeMillis() + 10_000;
                while (!releaseLock.get() && System.currentTimeMillis() < end) sleepQuiet(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                ShopPage.phoneBrowserLockForTests().release();
            }
        });
        holder.setDaemon(true);
        holder.start();
        assertTrue(lockHeld.await(2, TimeUnit.SECONDS));
        try {
            long t2 = System.currentTimeMillis();
            ShopPage.Result r2 = ShopPage.read("https://www.blockedshop.example/tshirts", PUBLIC_DNS,
                    (u, ms) -> new ShopPage.HttpReply(202, "", "", "robot check or verification page"),
                    (u, ms) -> ShopPage.PhoneReply.fail("should not run while lock held"),
                    () -> false, 1_500);
            long dt2 = System.currentTimeMillis() - t2;
            assertFalse(r2.ok);
            assertTrue("blocked on lock ended within shared budget: " + dt2 + " ms", dt2 < 2_200);
            assertTrue("reports phone browser busy: " + r2.reason, r2.reason.contains("busy"));
        } finally {
            releaseLock.set(true);
            holder.join(2_000);
        }

        // 3. Slow fake HTTP that exhausts the whole budget: phone browser is skipped completely.
        AtomicBoolean phoneCalled = new AtomicBoolean(false);
        long t3 = System.currentTimeMillis();
        ShopPage.Result r3 = ShopPage.read("https://www.blockedshop.example/tshirts", PUBLIC_DNS,
                (u, ms) -> {
                    sleepQuiet(ms);
                    return new ShopPage.HttpReply(202, "", "", "robot check or verification page");
                },
                (u, ms) -> {
                    phoneCalled.set(true);
                    return ShopPage.PhoneReply.fail("should not run");
                }, () -> false, 1_200);
        long dt3 = System.currentTimeMillis() - t3;
        assertFalse(r3.ok);
        assertFalse("phone browser must be skipped when HTTP already used the budget", phoneCalled.get());
        assertTrue("slow HTTP alone ended within shared budget: " + dt3 + " ms", dt3 < 1_900);

        // 4. Default total read budget constant is strictly under 8 s.
        assertTrue("TOTAL_READ_BUDGET_MS < 8 s", ShopPage.TOTAL_READ_BUDGET_MS < 8_000);
    }

    @Test
    public void blockingInsideOpenReadOrReturnStillReturnsToCallerUnderBudgetAndFreesLock() throws Exception {
        java.util.List<String> logs = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        ShopPage.setTimingLogger(logs::add);
        try {
            // (a) Uninterruptible block INSIDE open: caller returns at deadline, no late result used, lock freed afterwards.
            CountDownLatch releaseOpen = new CountDownLatch(1);
            AtomicBoolean lateReadRan = new AtomicBoolean(false);
            long tA = System.currentTimeMillis();
            ShopPage.Result rA = ShopPage.read("https://www.blockedshop.example/open-hang", PUBLIC_DNS,
                    (u, ms) -> new ShopPage.HttpReply(202, "", "", "robot check or verification page"),
                    new ShopPage.PhoneFallback() {
                        @Override public ShopPage.PhoneReply read(String u, int ms) { throw new AssertionError(); }
                        @Override public ShopPage.PhoneReply read(String u, ShopPage.PhoneRun run) {
                            long o0 = System.currentTimeMillis();
                            awaitUninterruptibly(releaseOpen, 3_000);
                            run.mark("open", System.currentTimeMillis() - o0);
                            if (run.deadlinePassed()) return ShopPage.PhoneReply.fail("page could not be read in 8 s");
                            lateReadRan.set(true);
                            return ShopPage.PhoneReply.success(u, "₹999");
                        }
                    }, () -> false, 700);
            long dtA = System.currentTimeMillis() - tA;
            assertFalse(rA.ok);
            assertTrue("caller answered under budget despite open hang: " + dtA + "ms", dtA < 1_300);
            assertTrue("says could not be read in 8 s: " + rA.reason, rA.reason.contains("could not be read in 8 s"));
            assertFalse("lock still held while worker is in open", ShopPage.awaitPhoneBrowserIdle(80, () -> false));
            releaseOpen.countDown();
            assertTrue("lock comes free after worker exits", ShopPage.awaitPhoneBrowserIdle(2_000, () -> false));
            assertFalse("no late read after deadline", lateReadRan.get());

            // (b) Uninterruptible block INSIDE one screen read: caller returns at deadline, worker goes back & frees lock.
            CountDownLatch releaseRead = new CountDownLatch(1);
            AtomicBoolean secondReadRan = new AtomicBoolean(false);
            AtomicBoolean returnRan = new AtomicBoolean(false);
            long tB = System.currentTimeMillis();
            ShopPage.Result rB = ShopPage.read("https://www.blockedshop.example/read-hang", PUBLIC_DNS,
                    (u, ms) -> new ShopPage.HttpReply(202, "", "", "robot check or verification page"),
                    new ShopPage.PhoneFallback() {
                        @Override public ShopPage.PhoneReply read(String u, int ms) { throw new AssertionError(); }
                        @Override public ShopPage.PhoneReply read(String u, ShopPage.PhoneRun run) {
                            run.mark("open", 10);
                            try {
                                long rd0 = System.currentTimeMillis();
                                awaitUninterruptibly(releaseRead, 3_000);
                                run.mark("read1", System.currentTimeMillis() - rd0);
                                if (!run.deadlinePassed()) secondReadRan.set(true);
                                return ShopPage.PhoneReply.success(u, "₹999");
                            } finally {
                                long rt0 = System.currentTimeMillis();
                                returnRan.set(true);
                                run.mark("return", System.currentTimeMillis() - rt0);
                            }
                        }
                    }, () -> false, 700);
            long dtB = System.currentTimeMillis() - tB;
            assertFalse("late result after deadline must not be used", rB.ok);
            assertTrue("caller answered under budget despite screen read hang: " + dtB + "ms", dtB < 1_300);
            assertFalse("lock held while read is finishing", ShopPage.awaitPhoneBrowserIdle(80, () -> false));
            releaseRead.countDown();
            assertTrue("lock comes free after return", ShopPage.awaitPhoneBrowserIdle(2_000, () -> false));
            assertFalse("no second read after deadline", secondReadRan.get());
            assertTrue("clean return ran", returnRan.get());

            // (c) Uninterruptible block INSIDE return: caller returns at deadline without waiting for return;
            //     next screen tool waits boundedly until return finishes and releases lock.
            CountDownLatch inReturn = new CountDownLatch(1);
            CountDownLatch releaseReturn = new CountDownLatch(1);
            long tC = System.currentTimeMillis();
            ShopPage.Result rC = ShopPage.read("https://www.blockedshop.example/return-hang", PUBLIC_DNS,
                    (u, ms) -> new ShopPage.HttpReply(202, "", "", "robot check or verification page"),
                    new ShopPage.PhoneFallback() {
                        @Override public ShopPage.PhoneReply read(String u, int ms) { throw new AssertionError(); }
                        @Override public ShopPage.PhoneReply read(String u, ShopPage.PhoneRun run) {
                            run.mark("open", 5);
                            run.mark("read1", 10);
                            try {
                                return ShopPage.PhoneReply.fail("page could not be read in 8 s");
                            } finally {
                                long rt0 = System.currentTimeMillis();
                                inReturn.countDown();
                                awaitUninterruptibly(releaseReturn, 3_000);
                                run.mark("return", System.currentTimeMillis() - rt0);
                            }
                        }
                    }, () -> false, 700);
            long dtC = System.currentTimeMillis() - tC;
            assertFalse(rC.ok);
            assertTrue("caller answered under budget despite return hang: " + dtC + "ms", dtC < 1_300);
            assertTrue(inReturn.await(1, TimeUnit.SECONDS));
            assertFalse("next screen tool sees lock busy while worker returns", ShopPage.awaitPhoneBrowserIdle(80, () -> false));
            releaseReturn.countDown();
            assertTrue("lock comes free as soon as return finishes", ShopPage.awaitPhoneBrowserIdle(2_000, () -> false));

            // Timing logs recorded without any URL/address or page text.
            String joined = String.join("\n", logs);
            assertTrue("logs contain http/lock timings: " + joined, joined.contains("http=") && joined.contains("lock="));
            assertTrue("logs contain open/read/return timings: " + joined,
                    joined.contains("open=") && joined.contains("read1=") && joined.contains("return="));
            assertFalse("logs never contain shop host/URL", joined.contains("blockedshop.example"));
            assertFalse("logs never contain page prices", joined.contains("₹999"));
        } finally {
            ShopPage.setTimingLogger(null);
        }
    }

    private static void awaitUninterruptibly(CountDownLatch latch, long maxMs) {
        long end = System.currentTimeMillis() + maxMs;
        while (true) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) return;
            try {
                if (latch.await(left, TimeUnit.MILLISECONDS)) return;
            } catch (InterruptedException ignored) {
                // simulates an uninterruptible Binder IPC call
            }
        }
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(Math.max(0, ms)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
