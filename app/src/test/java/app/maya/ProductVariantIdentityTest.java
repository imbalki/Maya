package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.InetAddress;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** MUST 4: product identity keeps pid/size/colour variants apart and readPage returns the exact match first. */
public class ProductVariantIdentityTest {
    private static final long NOW = 100_000L;

    private static ShopPage.Result html(String url, String price, String title) {
        return ShopPage.read(url, host -> new InetAddress[]{InetAddress.getByName("93.184.216.34")},
                (u, ms) -> new ShopPage.HttpReply(200, "",
                        "<html><body><h1>" + title + "</h1><div>Price: " + price + "</div><div>In stock</div></body></html>", ""),
                null, null, 5000);
    }

    @Test
    public void sameItmWithAnotherPidOrSizeOrColourIsAnotherProduct() {
        String base = "https://www.shopkart.example/prestige-pic/p/itmSame01";
        String pidA = base + "?pid=SKU-A&lid=LST1&utm_source=ads";
        String pidB = base + "?pid=SKU-B&lid=LST1&utm_source=ads";
        assertNotEquals(ShopPage.productPageKey(pidA), ShopPage.productPageKey(pidB));
        assertFalse(ShopPage.sameProductItem(pidA, pidB));

        String sizeM = base + "?pid=SKU-A&size=M";
        String sizeL = base + "?pid=SKU-A&size=L";
        assertNotEquals(ShopPage.productPageKey(sizeM), ShopPage.productPageKey(sizeL));
        assertFalse(ShopPage.sameProductItem(sizeM, sizeL));

        String blue = "https://www.shopkart.example/prestige-blue/p/itmSame01?pid=SKU-A";
        String red = "https://www.shopkart.example/prestige-red/p/itmSame01?pid=SKU-A";
        assertNotEquals(ShopPage.productPageKey(blue), ShopPage.productPageKey(red));
        assertFalse(ShopPage.sameProductItem(blue, red));

        String sameTracking = "https://www.shopkart.example/other-slug/p/itmSame01?pid=SKU-A&lid=LST9&smid=S1&utm_campaign=x";
        assertEquals(ShopPage.productPageKey(pidA), ShopPage.productPageKey(sameTracking));
        assertTrue(ShopPage.sameProductItem(pidA, sameTracking));
    }

    @Test
    public void memoryDoesNotReuseASizeMPriceForSizeL() {
        String base = "https://www.shopkart.example/prestige-pic/p/itmSize01";
        String m = base + "?pid=SKU-SIZE&size=M";
        String l = base + "?pid=SKU-SIZE&size=L";
        ShopPage.Result mPage = html(m, "\u20b92,499", "Prestige Cooktop M");
        ShopPageMemory memory = new ShopPageMemory();
        ShopPageMemory.Read r1 = memory.begin(m, "", NOW);
        assertTrue(r1.fetch);
        assertNotNull(memory.keep(mPage, r1, NOW));
        memory.end(r1);
        assertFalse("same variant is reused", memory.begin(m, "", NOW + 1).fetch);
        ShopPageMemory.Read r2 = memory.begin(l, "", NOW + 2);
        assertTrue("another size is another product", r2.fetch);
    }

    @Test
    public void readPageReturnsTheExactUrlAtOnceAndFuzzyMatchIsUnchecked() {
        String exactUrl = "https://www.shopkart.example/prestige-pic/p/itmExact01?pid=SKU-X&lid=LST1";
        String otherUrl = "https://www.shopkart.example/prestige-other/p/itmExact01?pid=SKU-X&lid=LST1";
        ShopPage.Result exact = html(exactUrl, "\u20b92,499", "Prestige Cooktop");
        ShopPage.Result other = html(otherUrl, "\u20b93,999", "Prestige Cooktop");
        Map<String, ShopPage.Result> pages = new LinkedHashMap<>();
        pages.put(ShopPage.canonicalShopUrl(exactUrl), exact);
        pages.put(ShopPage.canonicalShopUrl(otherUrl), other);
        assertSame("exact page wins even when a fuzzy page comes later", exact, ShopPage.readPage(pages, exactUrl));

        Map<String, ShopPage.Result> fuzzyOnly = new LinkedHashMap<>();
        fuzzyOnly.put(ShopPage.canonicalShopUrl(otherUrl), other);
        JSONArray items = new JSONArray();
        try {
            items.put(new JSONObject().put("url", exactUrl).put("name", "Prestige Cooktop").put("price", "\u20b93,999"));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        ShopPage.ShowPricesResult res = ShopPage.buildPriceList(items, fuzzyOnly, Collections.emptySet());
        assertNotNull(res.message, res.list);
        assertEquals(1, res.list.items.size());
        assertTrue("a fuzzy page match is never treated as verified", res.list.items.get(0).uncheckedSearchPage);
        assertTrue(res.list.text, res.list.text.contains("check before buying"));
    }
}
