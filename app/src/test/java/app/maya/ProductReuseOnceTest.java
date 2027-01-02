package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.InetAddress;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Fault 3: same product id is one page; missing facts are read once in Chrome; extra URL parts still match. */
public class ProductReuseOnceTest {
    private static final String URL_A = "https://www.shopkart.example/prestige-pic-20/p/itmReuse01?pid=SKU1&lid=LST111&utm_source=ads";
    private static final String URL_B = "https://www.shopkart.example/prestige-pic-20-wiz/p/itmReuse01?pid=SKU1&lid=LST999&q=cooktop";
    private static final String URL_OTHER = "https://www.shopkart.example/other/p/itmOther02?pid=SKU2";
    private static final long NOW = 100_000L;

    private static ShopPage.Result html(String url, String body) {
        return ShopPage.read(url, host -> new InetAddress[]{InetAddress.getByName("93.184.216.34")},
                (u, ms) -> new ShopPage.HttpReply(200, "", "<html><body>" + body + "</body></html>", ""), null, null, 5000);
    }

    @Test
    public void sameProductIdIsOnePageAcrossPidLidAndTrackingParts() {
        assertEquals(ShopPage.productPageKey(URL_A), ShopPage.productPageKey(URL_B));
        assertNotEquals(ShopPage.productPageKey(URL_A), ShopPage.productPageKey(URL_OTHER));
        assertTrue(ShopPage.sameProductItem(URL_A, URL_B));

        ShopPageMemory memory = new ShopPageMemory();
        ShopPage.Result first = html(URL_A, "<h1>Prestige Cooktop</h1><div>Price: ₹3,399</div><div>In stock</div>");
        assertTrue(first.ok);
        ShopPageMemory.Read r1 = memory.begin(URL_A, "", NOW);
        assertTrue(r1.fetch);
        memory.keep(first, r1, NOW);
        memory.end(r1);
        assertFalse("same item via another address is not read again",
                memory.begin(URL_B, "", NOW + 1).fetch);
    }

    @Test
    public void missingWebFactsAreReadOnceInChromeThenAnsweredWithoutSecondRead() {
        ShopPageMemory memory = new ShopPageMemory();
        ShopPage.Result web = html(URL_A, "<h1>Prestige Cooktop</h1><div>Price: ₹3,399</div><div>In stock</div>");
        assertTrue(web.ok);
        ShopPageMemory.Read r1 = memory.begin(URL_A, "", NOW);
        assertTrue(r1.fetch);
        assertFalse("first read is the normal web read", r1.phoneOnly);
        memory.keep(web, r1, NOW);
        memory.end(r1);

        ShopPageMemory.Read r2 = memory.begin(URL_B, "warranty", NOW + 1);
        assertTrue("missing warranty asks for one Chrome read", r2.fetch);
        assertTrue("the retry is phone-only", r2.phoneOnly);

        String dump = "Screen 1080x2340 px\n## App window [com.android.chrome] \"Shop\"\n"
                + "WebView @540,1230 {scroll focused}\n"
                + "TextView \"Prestige Cooktop\" @766,1116\n"
                + "TextView \"₹3,399\" @610,1341\n"
                + "TextView \"In stock\" @757,1635\n"
                + "TextView \"1 year warranty\" @757,1700\n";
        AtomicInteger httpCalls = new AtomicInteger();
        ShopPage.Result phone = ShopPage.readPhone(URL_B,
                host -> new InetAddress[]{InetAddress.getByName("93.184.216.34")},
                (u, ms) -> { httpCalls.incrementAndGet(); return new ShopPage.HttpReply(200, "", "<html></html>", ""); },
                (u, timeout) -> ShopPage.PhoneReply.success(URL_B, dump), null);
        assertTrue(phone.ok);
        assertEquals("phone-only read does not use the plain web copy", 0, httpCalls.get());
        assertEquals("phone", phone.source);
        memory.keep(phone, r2, NOW + 2);
        memory.end(r2);

        ShopPageMemory.Read r3 = memory.begin(URL_A, "delivery,warranty", NOW + 3);
        assertFalse("no second read of the same product in one job", r3.fetch);
        ShopPageMemory.Entry kept = memory.fresh(URL_A, NOW + 4);
        assertNotNull(kept);
        String reply = kept.reply(NOW + 4, memory.pin(), true);
        assertTrue(reply, reply.contains("warranty"));
        assertTrue("says the page does not show the asked fact: " + reply, reply.contains("Delivery"));
        assertTrue(reply, reply.contains("checked and absent"));
    }

    @Test
    public void showPricesAcceptsTheSameProductLinkWithExtraParts() throws Exception {
        String clean = "https://www.shopkart.example/prestige-pic-20/p/itmReuse01?pid=SKU1";
        ShopPage.Result page = html(clean, "<h1>Prestige Cooktop</h1><div>Price: ₹3,399</div><div>In stock</div>");
        assertTrue(page.ok);
        Map<String, ShopPage.Result> pages = new LinkedHashMap<>();
        pages.put(ShopPage.canonicalShopUrl(clean), page);
        JSONArray items = new JSONArray().put(new JSONObject()
                .put("url", URL_A).put("name", "Prestige Cooktop").put("variant", "Standard").put("price", "₹3,399"));
        ShopPage.ShowPricesResult res = ShopPage.buildPriceList(items, pages, Collections.emptySet());
        assertNotNull("extra lid/tracking parts still match the checked page: " + res.message, res.list);
        assertTrue(res.list.text.contains("3,399"));
    }
}
