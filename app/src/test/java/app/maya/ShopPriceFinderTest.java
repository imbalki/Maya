package app.maya;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Regression tests for price answers showing what was read and truthful read failures. */
public class ShopPriceFinderTest {
    private static final long T0 = 1_000_000L;
    private static final ShopPage.Resolver PUBLIC_DNS =
            host -> new InetAddress[]{InetAddress.getByAddress(new byte[]{1, 1, 1, 1})};

    private static ShopPage.Result readHtml(String url, String html) {
        return ShopPage.read(url, PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", html, ""),
                null, () -> false, 5_000);
    }

    private static ShopPage.Result readTimedOutBrowser(String url) {
        return ShopPage.read(url, PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", "", ""),
                (u, ms) -> ShopPage.PhoneReply.fail("page could not be read in 8 s"));
    }

    // Fault 3a/c: when no exact model fits, say so and list up to 3 closest matches with prices.

    @Test
    public void noExactModelListsUpToThreeClosestMatchesWithPriceShopNameAndLink() {
        String cromaHtml = "<html><body>"
                + "<div><a href='/philips-hl7705-750w-mixer-grinder/p/1001'>Philips HL7705 750 W Mixer Grinder</a><div>\u20b92,499</div></div>"
                + "<div><a href='/philips-hl7756-cover/p/1002'>Philips HL7756 Mixer Grinder Cover</a><div>\u20b9299</div></div>"
                + "<div><a href='/philips-hl7756-oos/p/1003'>Philips HL7756 Mixer Grinder Out of stock</a><div>\u20b91,899</div></div>"
                + "</body></html>";
        String flipkartHtml = "<html><body>"
                + "<div><a href='/philips-hl7751-750w/p/itm1'>Philips HL7751 750 W Mixer Grinder</a><div>\u20b92,749</div></div>"
                + "<div><a href='/philips-hl7710-750w/p/itm2'>Philips HL7710 750 W Mixer Grinder</a><div>\u20b92,999</div></div>"
                + "<div><a href='/philips-hl7699-750w/p/itm3'>Philips HL7699 750 W Mixer Grinder</a><div>\u20b93,499</div></div>"
                + "</body></html>";
        ShopPage.Result croma = readHtml("https://www.croma.com/search?q=philips+hl7756", cromaHtml);
        ShopPage.Result flipkart = readHtml("https://www.flipkart.com/search?q=philips+hl7756", flipkartHtml);
        assertTrue(croma.ok && flipkart.ok);

        String out = ShopPage.buildAppFallbackPrices(Arrays.asList(croma, flipkart), java.util.Collections.emptyMap(),
                "compare Philips HL7756 prices on Croma and Flipkart", null, null);
        assertTrue("says no exact model was found: " + out, out.toLowerCase().contains("no exact model"));
        assertTrue("marks every closest row as not the exact model: " + out, out.contains("not the exact model"));
        assertEquals("exactly three closest matches listed", 3, countOf(out, " - not the exact model"));
        assertTrue("shows each closest price: " + out,
                out.contains("\u20b92,499") && out.contains("\u20b92,749") && out.contains("\u20b92,999"));
        assertTrue("shows shop, name and link: " + out,
                out.contains("[Croma](https://www.croma.com/philips-hl7705-750w-mixer-grinder/p/1001")
                        && out.contains("Philips HL7705 750 W Mixer Grinder")
                        && out.contains("[Flipkart](https://www.flipkart.com/philips-hl7751-750w/p/itm1")
                        && out.contains("Philips HL7751 750 W Mixer Grinder"));
        assertFalse("fourth match is left out: " + out, out.contains("?3,499") || out.contains("\u20b93,499"));
        assertFalse("accessory is not a closest match: " + out, out.contains("Cover") || out.contains("\u20b9299"));
        assertFalse("out of stock is not a closest match: " + out, out.contains("Out of stock") || out.contains("1,899"));
    }

    @Test
    public void otherPrestige750WMixersShownAsClosestNotExactWhenIrisMissing() {
        String html = "<html><body>"
                + "<div><a href='/prestige-atlas-750w/p/itm1'>Prestige Atlas 750 W Mixer Grinder</a><div>\u20b92,499</div></div>"
                + "<div><a href='/prestige-thunder-750w/p/itm2'>Prestige Thunder 750 W Mixer Grinder</a><div>\u20b92,899</div></div>"
                + "<div><a href='/prestige-iris-600w/p/itm3'>Prestige Iris 600 W Mixer Grinder</a><div>\u20b92,199</div></div>"
                + "<div><a href='/bajaj-rex-750w/p/itm4'>Bajaj Rex 750 W Mixer Grinder</a><div>\u20b91,999</div></div>"
                + "</body></html>";
        ShopPage.Result page = readHtml("https://www.flipkart.com/search?q=prestige+iris+750+w", html);
        assertTrue(page.ok);
        String out = ShopPage.buildAppFallbackPrices(java.util.Collections.singletonList(page),
                java.util.Collections.emptyMap(), "price of Prestige Iris 750 W on Flipkart", null, null);
        assertTrue("says no exact model: " + out, out.toLowerCase().contains("no exact model"));
        assertTrue("lists other Prestige matches clearly not exact: " + out,
                out.contains("Prestige Atlas 750 W") && out.contains("Prestige Thunder 750 W")
                        && out.contains("not the exact model"));
        assertTrue("shows prices and links: " + out,
                out.contains("\u20b92,499") && out.contains("\u20b92,899") && out.contains("/prestige-atlas-750w/p/itm1"));
        assertFalse("other brand is not a closest match: " + out, out.contains("Bajaj"));
    }

    @Test
    public void exactModelPricesShowShopNameAndLinkForEachShop() {
        String cromaHtml = "<html><body><div><a href='/philips-hl7756/p/100001'>Philips HL7756 750 W Mixer Grinder</a>"
                + "<div>\u20b92,999</div></div></body></html>";
        String flipkartHtml = "<html><body><div><a href='/philips-hl7756/p/itm1'>Philips HL7756 750 W Mixer Grinder</a>"
                + "<div>\u20b92,749</div></div></body></html>";
        ShopPage.Result croma = readHtml("https://www.croma.com/search?q=philips+hl7756", cromaHtml);
        ShopPage.Result flipkart = readHtml("https://www.flipkart.com/search?q=philips+hl7756", flipkartHtml);
        assertTrue("both pages read", croma.ok && flipkart.ok);
        String out = ShopPage.buildAppFallbackPrices(Arrays.asList(croma, flipkart), java.util.Collections.emptyMap(),
                "compare Philips HL7756 prices on Croma and Flipkart", null, null);
        assertTrue("Croma row: " + out, out.contains("[Croma](https://www.croma.com/philips-hl7756/p/100001")
                && out.contains("\u20b92,999") && out.contains("Philips HL7756 750 W Mixer Grinder"));
        assertTrue("Flipkart row: " + out, out.contains("[Flipkart](https://www.flipkart.com/philips-hl7756/p/itm1")
                && out.contains("\u20b92,749") && out.contains("Philips HL7756 750 W Mixer Grinder"));
    }

    // Fault 3b: a page that opened without a price is not called a timeout.

    @Test
    public void pageOpenedWithoutPriceIsNotReportedAsTimeout() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertFalse("readable page without a live price must not use the 8 s timeout reason",
                tools.contains("barTrack.mayRead() ? \"page could not be read in 8 s\" : \"could not be read\""));
        assertTrue("browser reader uses the honest failure reason helper",
                tools.contains("phoneReadFailureReason("));
        assertTrue("browser reader marks a confirmed shop page and screen read for the timeout path",
                tools.contains("run.onShopPage = true") && tools.contains("run.sawScreen = true"));

        String honest = ShopPage.phoneReadFailureReason(true, true);
        assertFalse("honest reason is not a timeout: " + honest, honest.contains("8 s") || honest.toLowerCase().contains("timed out"));
        assertTrue("honest reason says the page opened without a price: " + honest,
                honest.contains("opened") && honest.contains("no price"));
        ShopPage.ChoiceRow opened = ShopPage.ChoiceRow.of(
                ShopPage.Result.fail("https://www.croma.com/search?q=mixer", "croma.com", honest));
        assertNotNull(opened);
        assertFalse("choice row does not call it timed out: " + opened.label(),
                opened.label().toLowerCase().contains("timed out"));
        ShopPage.ChoiceRow timeout = ShopPage.ChoiceRow.of(
                ShopPage.Result.fail("https://www.croma.com/search?q=mixer", "croma.com", "page could not be read in 8 s"));
        assertNotNull(timeout);
        assertTrue("real timeout still says timed out: " + timeout.label(), timeout.label().contains("timed out"));
    }

    @Test
    public void readableShopPageAtDeadlineSaysNoPriceInsteadOfTimeout() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        ShopPage.PhoneFallback phone = new ShopPage.PhoneFallback() {
            @Override
            public ShopPage.PhoneReply read(String url, ShopPage.PhoneRun run) {
                run.onShopPage = true;
                run.sawScreen = true;
                try {
                    Thread.sleep(1_200);
                } catch (InterruptedException ignored) {
                } finally {
                    done.countDown();
                }
                return ShopPage.PhoneReply.fail("stopped");
            }
            @Override
            public ShopPage.PhoneReply read(String url, int timeoutMs) {
                throw new UnsupportedOperationException("test uses PhoneRun overload");
            }
        };
        ShopPage.Result r = ShopPage.read("https://www.croma.com/search?q=mixer", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"), phone, () -> false, 700);
        assertTrue(done.await(2, TimeUnit.SECONDS));
        assertFalse("still a failure, not empty", r.ok);
        assertTrue("honest reason, not a timeout: " + r.reason, r.reason.contains("page opened but no price was shown"));
        assertFalse("must not call it 8 s or timed out: " + r.reason,
                r.reason.contains("8 s") || r.reason.toLowerCase().contains("timed out"));
    }

    @Test
    public void livePriceReadJustBeforeDeadlineIsStillShown() throws Exception {
        final String url = "https://www.croma.com/search?q=philips+hl7756";
        final String screen = "Croma\nPhilips HL7756 750 W Mixer Grinder\n\u20b92,999\nAdd to cart";
        CountDownLatch done = new CountDownLatch(1);
        ShopPage.PhoneFallback phone = new ShopPage.PhoneFallback() {
            @Override
            public ShopPage.PhoneReply read(String u, ShopPage.PhoneRun run) {
                run.onShopPage = true;
                run.sawScreen = true;
                run.foundUrl = url;
                run.foundScreen = screen;
                try {
                    Thread.sleep(1_200);
                } catch (InterruptedException ignored) {
                } finally {
                    done.countDown();
                }
                return ShopPage.PhoneReply.fail("stopped");
            }
            @Override
            public ShopPage.PhoneReply read(String u, int timeoutMs) {
                throw new UnsupportedOperationException("test uses PhoneRun overload");
            }
        };
        ShopPage.Result r = ShopPage.read(url, PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(503, "", "", "HTTP 503"), phone, () -> false, 700);
        assertTrue(done.await(2, TimeUnit.SECONDS));
        assertTrue("price read on screen is kept: " + r.reason, r.ok);
        assertTrue("shows the read price: " + r.plainText, r.plainText.contains("2,999"));
    }

    // Fault 3d: open the tried shop app by itself when the web read gave no price.

    @Test
    public void triedShopAppAllowedWhenWebReadGaveNoPriceUnlessBackground() {
        String req = "price of Nova X25 256 GB on Flipkart";
        String fkUrl = "https://www.flipkart.com/search?q=nova+x25";
        SearchWatch w = new SearchWatch(req, T0);
        w.recordShopPage(readTimedOutBrowser(fkUrl));
        assertNull("tried shop app opens by itself when web read gave no price",
                w.openAppScreenBlock("Flipkart", "com.flipkart.android", "Flipkart", false, req, false, false, null));

        SearchWatch bg = new SearchWatch(req + " in the background", T0);
        bg.recordShopPage(readTimedOutBrowser(fkUrl));
        assertNotNull("background request keeps the refusal",
                bg.openAppScreenBlock("Flipkart", "com.flipkart.android", "Flipkart", false,
                        req + " in the background", false, false, null));

        SearchWatch priced = new SearchWatch(req, T0);
        priced.recordShopPage(readHtml(fkUrl,
                "<html><body><div><a href='/nova-x25/p/itm1'>Nova X25 5G (256 GB)</a><div>\u20b961,499</div></div></body></html>"));
        assertNotNull("tried shop app stays refused when the web read already gave a price",
                priced.openAppScreenBlock("Flipkart", "com.flipkart.android", "Flipkart", false, req, false, false, null));
    }

    @Test
    public void galaxyA14IsNotListedAsExactWhenGalaxyA15WasAsked() {
        String html = "<html><body><div><a href='/samsung-galaxy-a14/p/itm1'>Samsung Galaxy A14 5G (Black, 128 GB)</a>"
                + "<div>\u20b918,999</div></div></body></html>";
        ShopPage.Result page = readHtml("https://www.flipkart.com/search?q=samsung+galaxy+a15", html);
        assertTrue(page.ok);
        String out = ShopPage.buildAppFallbackPrices(java.util.Collections.singletonList(page),
                java.util.Collections.emptyMap(), "price of Samsung Galaxy A15 on Flipkart", null, null);
        assertTrue("says no exact model: " + out, out.toLowerCase().contains("no exact model"));
        assertTrue("A14 is shown as closest and marked not exact: " + out,
                out.contains("Samsung Galaxy A14") && out.contains("not the exact model"));
    }

    @Test
    public void negatedShopAppRequestStaysBackgroundOnlyAndBlocksOpenApp() {
        for (String req : new String[]{
                "price of a mixer on Flipkart, don't open Flipkart",
                "check mixer prices on Flipkart without opening the Flipkart app"}) {
            assertTrue("background only: " + req, ShopPage.backgroundOnly(req));
            assertTrue("screen blocked: " + req, ShopPage.backgroundScreenBlocked(req, false, false, false));
            String fkUrl = "https://www.flipkart.com/search?q=mixer";
            SearchWatch w = new SearchWatch(req, T0);
            w.recordShopPage(readTimedOutBrowser(fkUrl));
            assertNotNull("open_app is refused for background-only words: " + req,
                    w.openAppScreenBlock("Flipkart", "com.flipkart.android", "Flipkart", false,
                            req, false, false, null));
        }
        assertFalse(ShopPage.backgroundOnly("price of a mixer on Flipkart"));
    }

    private static int countOf(String s, String needle) {
        int n = 0, p = 0;
        while ((p = s.indexOf(needle, p)) >= 0) { n++; p += needle.length(); }
        return n;
    }
}
