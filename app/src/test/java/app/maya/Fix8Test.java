package app.maya;

import org.junit.Test;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/**
 * Tests for shared HTTP deadline enforcement and strict app-built fallback price matching
 * (including Flipkart JSON-LD ItemList cards with CSS line-through MRP).
 */
public class Fix8Test {

    private static final ShopPage.Resolver PUBLIC_DNS =
            host -> new InetAddress[]{InetAddress.getByAddress(new byte[]{1, 1, 1, 1})};

    @Test
    public void httpSharedDeadlineCapsSlowHeadersStalledBodyTrickleAndRedirects() throws Exception {
        // (a) Server delays headers 450 ms then stalls the body forever: must finish at the shared 850 ms deadline,
        //     NOT 450 + 850 ms.
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CountDownLatch serverDone = new CountDownLatch(1);
            Thread srv = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    s.setSoTimeout(5_000);
                    byte[] req = new byte[1024];
                    s.getInputStream().read(req);
                    Thread.sleep(450);
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 50000\r\n\r\n<html>")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    Thread.sleep(5_000); // stall body
                } catch (Exception ignored) {
                } finally {
                    serverDone.countDown();
                }
            }, "test-stall-srv");
            srv.setDaemon(true);
            srv.start();

            long t0 = System.currentTimeMillis();
            boolean timedOut = false;
            try {
                ShopPage.defaultHttpGet("http://127.0.0.1:" + ss.getLocalPort() + "/stall", 850);
            } catch (SocketTimeoutException e) {
                timedOut = true;
            }
            long dt = System.currentTimeMillis() - t0;
            assertTrue("stalled body must time out", timedOut);
            assertTrue("shared deadline enforced across headers + body: " + dt + " ms", dt < 1_450L);
            serverDone.await(1, TimeUnit.SECONDS);
        }

        // (b) Server trickles 1 byte every 150 ms forever: must finish at shared 750 ms deadline.
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread srv = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    byte[] req = new byte[1024];
                    s.getInputStream().read(req);
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 50000\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    for (int i = 0; i < 60; i++) {
                        Thread.sleep(150);
                        out.write('a');
                        out.flush();
                    }
                } catch (Exception ignored) {}
            }, "test-trickle-srv");
            srv.setDaemon(true);
            srv.start();

            long t0 = System.currentTimeMillis();
            boolean timedOut = false;
            try {
                ShopPage.defaultHttpGet("http://127.0.0.1:" + ss.getLocalPort() + "/trickle", 750);
            } catch (SocketTimeoutException e) {
                timedOut = true;
            }
            long dt = System.currentTimeMillis() - t0;
            assertTrue("trickling body must time out at shared deadline", timedOut);
            assertTrue("trickle stopped at shared deadline: " + dt + " ms", dt < 1_350L);
        }

        // (c) Multi-hop redirects share the single read budget.
        long t0 = System.currentTimeMillis();
        ShopPage.Result r = ShopPage.read("https://www.example-shop.in/s?k=item", PUBLIC_DNS,
                (u, ms) -> {
                    try { Thread.sleep(Math.min(320, ms)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return new ShopPage.HttpReply(302, "https://www.example-shop.in/s?k=item&hop=1", "", "");
                }, null, () -> false, 800);
        long dt = System.currentTimeMillis() - t0;
        assertFalse(r.ok);
        assertTrue("redirects share one budget: " + dt + " ms", dt < 1_400L);
    }

    @Test
    public void fallbackMatchesExactS25OnAmazonAndFlipkartAndRejectsWrongModelsAndUrls() {
        // Synthetic Amazon-style search page containing real failure cases:
        // - another brand (OnePlus Nord 6), wrong editions (FE, +, Ultra, Pro, Mini, Lite, SE, Air, Max),
        // - wrong storage (128 GB, 512 GB, 1 TB), wrong model number (S250),
        // - accessories (case, cover, protector, charger, "for Samsung Galaxy S25"),
        // - tiny swatch link right after a long href query string (must NEVER leak query params as product name),
        // - genuine Samsung Galaxy S25 5G 256 GB with "Snapdragon 8 Elite for Galaxy", "ProVisual Engine", and bank offer.
        String longHref = "/Samsung-Smartphone-JetBlack/dp/B0TESTFE00/ref=cs_sr?dib=eyJ2IjoiMSJ9."
                + "R1xwoe-Oxm_ka2Z82OJ1YRDZQ.h4Sb_cjnrdVo_KgjVjFayYWnr1laOxNwqHFsU-73nDk"
                + "&amp;dib_tag=se&amp;keywords=samsung+galaxy+s25+256+gb&amp;qid=1700000000&amp;sr=8-8";
        String amzHtml = "<html><head><title>Amazon.in : samsung galaxy s25 256 gb</title></head><body>"
                + "<div><a href=\"/OnePlus-Nord-6-256GB/dp/B0NORD6001\">OnePlus Nord 6 | 8GB+256GB | Pitch Black</a><span>₹48,307</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-FE-256GB/dp/B0S25FE001\">Samsung Galaxy S25 FE 5G (JetBlack, 8GB RAM, 256GB Storage)</a><span>₹48,656</span></div>"
                + "<div><a aria-label=\"Jetblack\" href=\"" + longHref + "\"></a>"
                + "<a aria-label=\"Navy\" href=\"/Samsung-S25-Navy/dp/B0SWATCH01\"></a><span>₹48,753</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-Plus/dp/B0S25PL001\">Samsung Galaxy S25+ 5G (256GB)</a><span>₹69,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-Ultra/dp/B0S25UL001\">Samsung Galaxy S25 Ultra 5G (256GB)</a><span>₹1,09,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-Pro/dp/B0S25PR001\">Samsung Galaxy S25 Pro 5G (256GB)</a><span>₹79,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-Mini/dp/B0S25MN001\">Samsung Galaxy S25 Mini 5G (256GB)</a><span>₹49,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-Lite/dp/B0S25LT001\">Samsung Galaxy S25 Lite 5G (256GB)</a><span>₹39,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-SE/dp/B0S25SE001\">Samsung Galaxy S25 SE 5G (256GB)</a><span>₹44,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-Air/dp/B0S25AR001\">Samsung Galaxy S25 Air 5G (256GB)</a><span>₹55,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-Max/dp/B0S25MX001\">Samsung Galaxy S25 Max 5G (256GB)</a><span>₹85,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-128/dp/B0S2512801\">Samsung Galaxy S25 5G (Navy, 12GB RAM, 128GB Storage)</a><span>₹56,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-512/dp/B0S2551201\">Samsung Galaxy S25 5G (Navy, 12GB RAM, 512GB Storage)</a><span>₹74,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-1TB/dp/B0S251TB01\">Samsung Galaxy S25 5G (Navy, 12GB RAM, 1TB Storage)</a><span>₹89,999</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S250/dp/B0S2500001\">Samsung Galaxy S250 5G (256GB)</a><span>₹29,999</span></div>"
                + "<div><a href=\"/Case-For-S25/dp/B0CASE0001\">Silicone Case for Samsung Galaxy S25 256 GB</a><span>₹499</span></div>"
                + "<div><a href=\"/Cover-For-S25/dp/B0COVR0001\">Back Cover for Samsung Galaxy S25</a><span>₹399</span></div>"
                + "<div><a href=\"/Protector-For-S25/dp/B0PROT0001\">Screen Protector for Samsung Galaxy S25</a><span>₹299</span></div>"
                + "<div><a href=\"/Charger-For-S25/dp/B0CHRG0001\">45W Fast Charger for Samsung Galaxy S25</a><span>₹1,299</span></div>"
                + "<div><a href=\"/Ring-For-S25/dp/B0RING0001\">Magnetic Ring for Samsung Galaxy S25 256 GB</a><span>₹599</span></div>"
                + "<div><a href=\"/Samsung-Galaxy-S25-Silver/dp/B0S25OK001\">Samsung Galaxy S25 5G Smartphone (Silver Shadow, 12GB RAM, 256GB Storage) | Snapdragon 8 Elite for Galaxy | ProVisual Engine</a>"
                + "<span>₹60,678</span><span>Buy for ₹59,900 with YES Bank credit card</span></div>"
                + "</body></html>";

        // Synthetic Flipkart mobile HTML: ZERO <a> product links, CSS line-through MRP class (.r-142tt33),
        // review count (27,694), bank offer on next line, exchange on next line, and Schema.org ItemList JSON-LD.
        String fkHtml = "<html><head><title>Samsung Galaxy S25 256 Gb | Flipkart.com</title>"
                + "<style>.r-142tt33{-webkit-text-decoration-line:line-through;text-decoration-line:line-through;}</style>"
                + "<script type=\"application/ld+json\">"
                + "[{\"@context\":\"https://schema.org\",\"@type\":\"ItemList\",\"itemListElement\":["
                + "{\"@type\":\"ListItem\",\"name\":\"Samsung Galaxy S25 5G Snapdragon (Silver Shadow, 256 GB)\",\"position\":1,"
                + "\"url\":\"https://www.flipkart.com/samsung-galaxy-s25-5g-silver-shadow-256-gb/p/itmfa24ddc3cf130?pid=MOBTEST256\"},"
                + "{\"@type\":\"ListItem\",\"name\":\"Samsung Galaxy S25 5G Snapdragon (Icyblue, 128 GB)\",\"position\":2,"
                + "\"url\":\"https://www.flipkart.com/samsung-galaxy-s25-5g-icyblue-128-gb/p/itm95bd766346a05?pid=MOBTEST128\"}"
                + "]}]</script></head><body>"
                + "<div><div>Samsung Galaxy S25 5G Snapdragon (Silver Shadow, 256 GB)</div><div>12 GB RAM</div>"
                + "<div>(27,694)</div><div class=\"r-142tt33\">₹1,14,999</div><div>₹91,499</div>"
                + "<div>₹87,499</div><div>with Bank offer</div><div>Upto</div><div>₹70,150</div><div>Off on Exchange</div></div>"
                + "<div><div>Samsung Galaxy S25 5G Snapdragon (Icyblue, 128 GB)</div><div>12 GB RAM</div>"
                + "<div>(27,694)</div><div class=\"r-142tt33\">₹1,04,999</div><div>₹81,499</div></div>"
                + "</body></html>";

        ShopPage.Result amz = ShopPage.read("https://www.amazon.in/s?k=samsung+galaxy+s25+256+gb", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", amzHtml, ""), null, () -> false, 5_000);
        ShopPage.Result fk = ShopPage.read("https://www.flipkart.com/search?q=samsung+galaxy+s25+256+gb", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", fkHtml, ""), null, () -> false, 5_000);
        assertTrue(amz.ok && fk.ok);
        assertEquals("Flipkart ItemList cards extracted despite zero <a> links", 2, fk.searchCards.size());
        assertEquals("Flipkart card holds only current selling price (no MRP, bank, exchange, or review count)",
                Collections.singleton(91_499L), fk.searchCards.get(0).prices);

        String out = ShopPage.buildAppFallbackPrices(Arrays.asList(fk, amz), Collections.emptyMap(),
                "price of Samsung Galaxy S25 256 GB on Flipkart and Amazon", null, null);
        assertTrue("L1 is Amazon S25 256 GB at 60,678: " + out, out.contains("L1  ₹60,678  [Amazon](https://www.amazon.in/Samsung-Galaxy-S25-Silver/dp/B0S25OK001)"));
        assertTrue("L2 is Flipkart S25 256 GB at 91,499: " + out, out.contains("L2  ₹91,499  [Flipkart](https://www.flipkart.com/samsung-galaxy-s25-5g-silver-shadow-256-gb/p/itmfa24ddc3cf130?pid=MOBTEST256)"));
        assertTrue("marked unchecked search price", out.contains(ShopPage.SEARCH_PAGE_NOTE));

        for (String forbidden : new String[]{
                "OnePlus", "Nord", "FE", "S25+", "Ultra", "Pro ", "Mini", "Lite", "SE", "Air", "Max",
                "128", "512", "1TB", "S250", "Case", "Cover", "Protector", "Charger", "Ring",
                "dib_tag", "R1xwoe", "27,694", "1,14,999", "87,499", "70,150", "59,900", "48,753"}) {
            assertFalse("must not include " + forbidden + " in:\n" + out, out.contains(forbidden));
        }

        // When nothing fits, fall back to page links L1, L2 with "price not confirmed, open to check".
        String noneFit = ShopPage.buildAppFallbackPrices(Arrays.asList(fk, amz), Collections.emptyMap(),
                "price of Pixel 9 256 GB on Flipkart and Amazon", null, null);
        assertTrue("nothing fits falls back to page links: " + noneFit, noneFit.contains(ShopPage.PAGE_NOT_CONFIRMED_NOTE));
        assertTrue(noneFit.contains("flipkart.com/search") && noneFit.contains("amazon.in/s"));
    }

    @Test
    public void fallbackMatchesTShirtBookAndRiceAndRejectsMismatches() {
        // 1. T-shirt ("Cotton T-shirt\nMen\nL")
        String tshirtHtml = "<html><body>"
                + "<div><a href=\"/mens-cotton-tshirt-m/dp/B0TSHIRT01\">Men's Cotton T-Shirt Regular Fit (M)</a><span>₹399</span></div>"
                + "<div><a href=\"/womens-cotton-tshirt-l/dp/B0TSHIRT02\">Women's Cotton T-Shirt (L)</a><span>₹349</span></div>"
                + "<div><a href=\"/mens-cotton-shirt-l/dp/B0TSHIRT03\">Men's Cotton Shirt (L)</a><span>₹420</span></div>"
                + "<div><a href=\"/mens-cotton-tshirt-l/dp/B0TSHIRT04\">Men's Cotton T-Shirt Crew Neck (L)</a><span>₹499</span></div>"
                + "<div><a href=\"/cover-for-tshirt/dp/B0TSHIRT05\">Storage Cover for Cotton T-Shirt (L)</a><span>₹199</span></div>"
                + "</body></html>";
        ShopPage.Result tshirtPage = ShopPage.read("https://www.amazon.in/s?k=cotton+tshirt", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", tshirtHtml, ""), null, () -> false, 5_000);
        String tshirtOut = ShopPage.buildAppFallbackPrices(Collections.singletonList(tshirtPage), Collections.emptyMap(),
                "Cotton T-shirt\nMen\nL", null, null);
        assertTrue("keeps Men's Cotton T-Shirt L: " + tshirtOut, tshirtOut.contains("₹499") && tshirtOut.contains("B0TSHIRT04"));
        assertFalse("drops size M: " + tshirtOut, tshirtOut.contains("B0TSHIRT01"));
        assertFalse("drops Women's: " + tshirtOut, tshirtOut.contains("B0TSHIRT02"));
        assertFalse("drops plain Shirt: " + tshirtOut, tshirtOut.contains("B0TSHIRT03"));
        assertFalse("drops cover accessory: " + tshirtOut, tshirtOut.contains("B0TSHIRT05"));

        // 2. Book ("Ikigai paperback")
        String bookHtml = "<html><body>"
                + "<div><a href=\"/atomic-habits/dp/B0BOOK0001\">Atomic Habits (Paperback)</a><span>₹199</span></div>"
                + "<div><a href=\"/ikigai-hardcover/dp/B0BOOK0002\">Ikigai: The Japanese Secret to a Long and Happy Life (Hardcover)</a><span>₹399</span></div>"
                + "<div><a href=\"/ikigai-cover/dp/B0BOOK0003\">Book Cover for Ikigai Paperback</a><span>₹99</span></div>"
                + "<div><a href=\"/ikigai-paperback/dp/B0BOOK0004\">Ikigai: The Japanese Secret to a Long and Happy Life (Paperback)</a><span>₹149</span></div>"
                + "</body></html>";
        ShopPage.Result bookPage = ShopPage.read("https://www.amazon.in/s?k=ikigai+paperback", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", bookHtml, ""), null, () -> false, 5_000);
        String bookOut = ShopPage.buildAppFallbackPrices(Collections.singletonList(bookPage), Collections.emptyMap(),
                "price of Ikigai paperback on Amazon", null, null);
        assertTrue("keeps Ikigai Paperback: " + bookOut, bookOut.contains("₹149") && bookOut.contains("B0BOOK0004"));
        assertFalse("drops Atomic Habits", bookOut.contains("B0BOOK0001"));
        assertFalse("drops Hardcover", bookOut.contains("B0BOOK0002"));
        assertFalse("drops book cover", bookOut.contains("B0BOOK0003"));

        // 3. Rice ("Basmati Rice 5 kg")
        String riceHtml = "<html><body>"
                + "<div><a href=\"/basmati-1kg/dp/B0RICE0001\">Classic Basmati Rice 1 kg</a><span>₹145</span></div>"
                + "<div><a href=\"/basmati-500g/dp/B0RICE0002\">Classic Basmati Rice 500 g</a><span>₹80</span></div>"
                + "<div><a href=\"/brown-rice-5kg/dp/B0RICE0003\">Classic Brown Rice 5 kg</a><span>₹520</span></div>"
                + "<div><a href=\"/pouch-for-rice/dp/B0RICE0004\">Storage Pouch for Basmati Rice 5 kg</a><span>₹120</span></div>"
                + "<div><a href=\"/basmati-5kg/dp/B0RICE0005\">Classic Basmati Rice 5 kg</a><span>₹649</span></div>"
                + "</body></html>";
        ShopPage.Result ricePage = ShopPage.read("https://www.amazon.in/s?k=basmati+rice+5+kg", PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", riceHtml, ""), null, () -> false, 5_000);
        String riceOut = ShopPage.buildAppFallbackPrices(Collections.singletonList(ricePage), Collections.emptyMap(),
                "price of Basmati Rice 5 kg on Amazon", null, null);
        assertTrue("keeps Basmati Rice 5 kg: " + riceOut, riceOut.contains("₹649") && riceOut.contains("B0RICE0005"));
        assertFalse("drops 1 kg", riceOut.contains("B0RICE0001"));
        assertFalse("drops 500 g", riceOut.contains("B0RICE0002"));
        assertFalse("drops Brown Rice", riceOut.contains("B0RICE0003"));
        assertFalse("drops storage pouch", riceOut.contains("B0RICE0004"));
    }
}
