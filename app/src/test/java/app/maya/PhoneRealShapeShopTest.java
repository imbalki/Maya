package app.maya;

import org.junit.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Fault 1: phone shop dumps shaped like Chrome's real results and product pages give clean items and prices. */
public class PhoneRealShapeShopTest {
    private static final String R = "\u20b9";
    private static final String ITEM_1 = "Prestige PIC 6.1 V3 2200W Single Induction Cooktop with 8 Preset Menus";
    private static final String ITEM_2 = "Prestige PIC 20 WIZ 1600W Induction Cooktop with 7 Preset Menus";
    private static final String PRODUCT = "Prestige PIC 16.0 Plus 2000W Single Induction Cooktop with 8 Preset Menus";
    private static final String SEARCH_URL = "https://www.croma.com/searchB?q=prestige%20induction%20cooktop%3Arelevance";
    private static final String PRODUCT_URL = "https://www.croma.com/prestige-pic-16-0-plus-2000w-single-induction-cooktop/p/123456";

    private static String shell(String title, String body) {
        return "Screen 1080x2340 px\n"
                + "## System window [com.android.systemui] \"Accessibility button\"\n"
                + "ViewGroup desc=\"Maya assistant\" state=\"ON\" @984,1444 {click}\n"
                + "## System window [com.android.systemui] \"Navigation bar\"\n"
                + "ImageView desc=\"Recents\" @237,2272 {click longclick}\n"
                + "ImageView desc=\"Back\" @842,2272 {click}\n"
                + "ImageView desc=\"Home\" @539,2272 {click}\n"
                + "## System window [com.sec.android.app.launcher]\n"
                + "FrameLayout pane=\"Edge\" @1040,656\n"
                + "ViewGroup desc=\"Edge panels\" @1040,656 {click}\n"
                + "## App window [com.android.chrome] \"" + title + "\" (active)\n"
                + "WebView @540,1230 {scroll focused}\n"
                + "Image tooltip=\"Hamburger Menu\" @75,325\n"
                + "View desc=\"Logo\" @243,318 {click}\n"
                + "Image desc=\"Logo\" @243,306\n"
                + "EditText @539,453 {click edit}\n"
                + "TextView \"Pune\" @223,578\n"
                + "TextView \",\" @279,578\n"
                + "TextView \" \" @285,578\n"
                + "TextView \"411001\" @337,578\n"
                + "Image tooltip=\"Pencil Icon\" @413,575\n"
                + body
                + "FrameLayout @540,176 {longclick}\n"
                + "ImageButton desc=\"Open the homepage\" @67,176 {click longclick}\n"
                + "LinearLayout tooltip=\"View site information\" @180,176 {click longclick}\n"
                + "ImageView desc=\"Connection is secure\" @180,176\n"
                + "EditText \"croma.com/searchB?q=cooktop\" hint=\"Search Google or type URL\" @444,176 {click edit}\n"
                + "ImageButton desc=\"Ask Gemini\" @737,176 {click longclick}\n"
                + "ImageButton desc=\"See 12 tabs\" @877,176 {click longclick}\n"
                + "ImageButton desc=\"Customise and control Google Chrome\" @1012,176 {click}\n";
    }

    private static String resultsDump() {
        return shell("Chrome: Search | Sample Shop",
                "View desc=\"0\" @1058,296 {click}\n"
                        + "TextView \"0\" @1017,288\n"
                        + "TextView \"Results for 'prestige induction cooktop'(5)\" @476,682 {heading}\n"
                        + "TextView \"Sort\" @328,2127\n"
                        + "TextView \"Filter\" @868,2127\n"
                        + "Button \"Categories\" @213,828 {click}\n"
                        + "Button \"Price\" @528,828 {click}\n"
                        + "Button \"Discount\" @822,828 {click}\n"
                        + "Button \"Brand\" @1040,828 {click}\n"
                        + "View desc=\"" + ITEM_1 + "\" @252,1385 {click}\n"
                        + "Image desc=\"" + ITEM_1 + "\" @252,1369\n"
                        + "CheckBox @172,1665 {click}\n"
                        + "View \"Compare\" @251,1687\n"
                        + "Button \"o\" @390,1066 {click}\n"
                        + "View \"" + ITEM_1 + "\" @773,1085 {click heading}\n"
                        + "View desc=\"" + ITEM_1 + "\" @749,1116 {click}\n"
                        + "TextView \"" + ITEM_1 + "\" @749,1116\n"
                        + "View desc=\"5 (1)\" @590,1254 {click}\n"
                        + "TextView \"5\" @532,1254\n"
                        + "TextView \"(\" @615,1254\n"
                        + "TextView \"1\" @635,1254\n"
                        + "TextView \")\" @654,1254\n"
                        + "TextView \"" + R + "4,599\" @610,1341\n"
                        + "TextView \"" + R + "6,270\" @575,1451\n"
                        + "TextView \"(Save " + R + "\" @711,1452\n"
                        + "TextView \"1,671\" @813,1452\n"
                        + "TextView \")\" @864,1452\n"
                        + "TextView \"27%\" @572,1535\n"
                        + "TextView \"Off\" @646,1535\n"
                        + "TextView \"Not Available at pincode\" @757,1635\n"
                        + "TextView \"Pune, 411001\" @709,1680\n"
                        + "View desc=\"" + ITEM_2 + "\" @252,2048 {click}\n"
                        + "Image desc=\"" + ITEM_2 + "\" @252,2130\n"
                        + "Button \"o\" @390,1966 {click}\n"
                        + "View \"" + ITEM_2 + "\" @773,1985 {click heading}\n"
                        + "View desc=\"" + ITEM_2 + "\" @769,2015 {click}\n"
                        + "TextView \"" + ITEM_2 + "\" @766,2015\n"
                        + "View desc=\"5 (1)\" @590,2154 {click}\n"
                        + "TextView \"5\" @532,2154\n"
                        + "TextView \"(\" @615,2154\n"
                        + "TextView \"1\" @635,2154\n"
                        + "TextView \")\" @654,2154\n"
                        + "TextView \"" + R + "2,799\" @610,2202\n");
    }

    private static String productDump() {
        return shell("Prestige Cooktop | Sample Shop",
                "TextView \"Sample Shop\" @240,700 {heading}\n"
                        + "TextView \"" + PRODUCT + "\" @500,900\n"
                        + "TextView \"" + R + "3,399\" @500,1050\n"
                        + "TextView \"Incl. all Taxes\" @500,1110\n"
                        + "Button \"EMI Options\" @680,1200 {click}\n"
                        + "TextView \"" + R + "98/mo\" @680,1260\n"
                        + "TextView \"MRP Rs. 4,999\" @500,1320\n"
                        + "TextView \"In stock\" @500,1380\n"
                        + "TextView \"1 year warranty\" @500,1440\n"
                        + "TextView \"Bank offer: " + R + "500 off\" @500,1500\n");
    }

    private static ShopPage.Result readPhone(String url, String dump) {
        return ShopPage.readPhone(url,
                host -> new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})},
                (u, ms) -> { throw new IOException("phone-only test"); },
                (u, timeout) -> ShopPage.PhoneReply.success(url, dump), null);
    }

    @Test
    public void realShapeResultsDumpGivesCleanItemsPricesAndFallbackPrices() {
        ShopPage.Result r = readPhone(SEARCH_URL, resultsDump());
        assertTrue(r.ok);
        assertEquals("phone", r.source);
        assertEquals(ITEM_1, r.title);
        assertTrue(r.plainText, r.plainText.contains(ITEM_1));
        assertTrue(r.plainText, r.plainText.contains(R + "4,599"));
        assertTrue(r.plainText, r.plainText.contains(R + "6,270"));
        assertTrue(r.plainText, r.plainText.contains("Not Available at pincode"));
        assertTrue(r.plainText, r.plainText.contains(ITEM_2));
        assertTrue(r.plainText, r.plainText.contains(R + "2,799"));
        for (String bad : new String[]{"Pune", "411001", "Compare", "(Save", "1,671", "27%", "Filter", "Sort",
                "Results for", "5 (1)", "Categories", "Croma"}) {
            assertFalse("noise leaked: " + bad + " in " + r.plainText, r.plainText.contains(bad));
        }

        assertEquals(2, r.searchCards.size());
        ShopPage.SearchCard one = r.searchCards.get(0);
        assertEquals(ITEM_1, one.title);
        assertEquals(Collections.singleton(4599L), one.prices);
        assertEquals(6270L, one.oldPrice);
        assertTrue(one.oldPriceText, one.oldPriceText.contains("6,270"));
        assertTrue(one.stock, one.stock.contains("Not Available at pincode"));
        ShopPage.SearchCard two = r.searchCards.get(1);
        assertEquals(ITEM_2, two.title);
        assertEquals("second item has only its own price", Collections.singleton(2799L), two.prices);
        assertEquals(0L, two.oldPrice);

        String fallback = ShopPage.buildAppFallbackPrices(Collections.singletonList(r), Collections.emptyMap(),
                "On croma.com search for Prestige induction cooktop and give me the 3 cheapest real matches with prices",
                null, null);
        assertFalse("fallback has matching prices: " + fallback,
                fallback.contains("price not confirmed") || fallback.contains("No exact model"));
        assertTrue(fallback, fallback.contains("4,599") && fallback.contains("2,799"));
        assertTrue(fallback, fallback.contains(ITEM_1) && fallback.contains(ITEM_2));
    }

    @Test
    public void realShapeProductDumpGivesProductTitlePriceAndFallbackUsesIt() {
        ShopPage.Result r = readPhone(PRODUCT_URL, productDump());
        assertTrue(r.ok);
        assertEquals("phone", r.source);
        assertEquals(PRODUCT, r.title);
        assertEquals("98/mo is EMI, never the price", 3399L, r.markedPrice);
        assertTrue(r.markedPriceLabel, r.markedPriceLabel.contains("3,399"));
        assertTrue(r.plainText, r.plainText.contains(PRODUCT));
        assertTrue(r.plainText, r.plainText.contains(R + "3,399"));
        assertTrue(r.plainText, r.plainText.contains("MRP Rs. 4,999"));
        assertFalse("shop header is never the title", r.title.toLowerCase().contains("sample shop"));

        String fallback = ShopPage.buildAppFallbackPrices(Collections.singletonList(r), Collections.emptyMap(),
                "Prestige PIC 16.0 Plus 2000W Single Induction Cooktop price", null, null);
        assertFalse(fallback, fallback.contains("price not confirmed"));
        assertTrue(fallback, fallback.contains("3,399"));
        assertTrue(fallback, fallback.contains(PRODUCT));
        assertFalse("never uses the EMI amount as price: " + fallback, fallback.contains("98]") || fallback.contains(" 98 "));

        ShopPageMemory memory = new ShopPageMemory();
        ShopPageMemory.Entry entry = memory.keep(r, null, 1000L);
        assertNotNull(entry);
        String reply = entry.reply(1000L, "", false);
        assertTrue(reply, reply.contains("3,399"));
        assertTrue(reply, reply.contains("4,999"));
        assertTrue(reply, reply.toLowerCase().contains("stock"));
    }
}
