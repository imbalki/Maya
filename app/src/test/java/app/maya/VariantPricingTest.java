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
import java.util.Arrays;
import java.util.LinkedHashSet;

/** Variant nudges (JSON-LD + numbersOf): open choice once, label mismatch once, shop label on rows, never deadlocks. */
public class VariantPricingTest {
    private static final long T0 = 10_000L;
    private static final ShopPage.Resolver PUBLIC_DNS = host ->
            new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};
    private static final String SHOP_A = "https://www.flipkart.example/nova-x10/p/1";

    private static ShopPage.Result readHtml(String url, String html) {
        return ShopPage.read(url, PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", html, ""), null);
    }

    private static String singleHtml(String name, String price, String avail) {
        return "<html><body><h1>" + name + "</h1><div>Price: ₹" + price + "</div>"
                + "<script type=\"application/ld+json\">{\"@context\":\"https://schema.org\",\"@type\":\"Product\","
                + "\"name\":\"" + name + "\",\"offers\":{\"@type\":\"Offer\",\"price\":\"" + price
                + "\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/" + avail + "\"}}</script></body></html>";
    }

    private static String groupPage(String... namesAndPrices) {
        StringBuilder vars = new StringBuilder();
        for (int i = 0; i + 1 < namesAndPrices.length; i += 2) {
            if (i > 0) vars.append(',');
            vars.append("{\"@type\":\"Product\",\"name\":\"").append(namesAndPrices[i]).append("\",")
                    .append("\"offers\":{\"@type\":\"Offer\",\"price\":\"").append(namesAndPrices[i + 1])
                    .append("\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}");
        }
        return "<html><body><h1>Product</h1><div>In stock</div>"
                + "<script type=\"application/ld+json\">{\"@context\":\"https://schema.org\",\"@type\":\"ProductGroup\","
                + "\"name\":\"Product\",\"hasVariant\":[" + vars + "]}</script></body></html>";
    }

    private static JSONObject item(String url, String name, String variant, String price) {
        try {
            JSONObject o = new JSONObject().put("url", url).put("name", name).put("price", price);
            if (variant != null) o.put("variant", variant);
            return o;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void repeatingSameCallThreeTimesAlwaysBuildsPriceListForEveryChoice() {
        ShopPage.Result multi = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (128 GB)", "24,999",
                "Nova X10 5G (256 GB)", "27,999"));
        // Worst case: wrong variant ("512 GB" at ₹24,999) can trigger both Nudge 1 and Nudge 2; 3rd call must succeed.
        JSONArray items = new JSONArray().put(item(SHOP_A, "Nova X10 5G", "512 GB", "₹24,999"));
        for (String choice : new String[]{"said", "chosen", "any", "single", ""}) {
            SearchWatch w = new SearchWatch("What is the price of Nova X10 5G?", T0);
            w.recordShopPage(multi);
            String r1 = w.showPrices(items, choice, new JSONArray());
            String r2 = w.showPrices(items, choice, new JSONArray());
            String r3 = w.showPrices(items, choice, new JSONArray());
            assertTrue("choice='" + choice + "' must build list by 3rd call: " + r1 + " | " + r2 + " | " + r3,
                    r1.contains("Price list ready (1)") || r2.contains("Price list ready (1)") || r3.contains("Price list ready (1)"));
            assertTrue("shop label shown on row for choice='" + choice + "'",
                    w.formatShopAnswer("Prices.").contains("128 GB"));
        }
    }

    @Test
    public void nudge1OpenChoiceBothWaysAndOnceOnly() throws Exception {
        ShopPage.Result multi = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (128 GB)", "24,999",
                "Nova X10 5G (256 GB)", "27,999"));

        // (a) single on multi-variant JSON-LD nudges once, then 2nd call passes.
        SearchWatch wSingle = new SearchWatch("What is the price of Nova X10 5G?", T0);
        wSingle.recordShopPage(multi);
        JSONArray one = new JSONArray().put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹24,999"));
        String n1 = wSingle.showPrices(one, "single", new JSONArray());
        assertTrue("nudge 1 lists options and way on: " + n1,
                n1.startsWith("This page has:") && n1.contains("128 GB") && n1.contains("256 GB")
                        && n1.contains("call ask with these options plus Any") && n1.contains("call show_prices again"));
        assertTrue("second call passes", wSingle.showPrices(one, "single", new JSONArray()).contains("Price list ready (1)"));

        // (a) other_variants with a different price on unlisted page nudges once; same price does not nudge.
        ShopPage.Result unlisted = readHtml(SHOP_A, "<html><body><h1>Nova X10</h1><div>₹24,999</div></body></html>");
        JSONArray diffOther = new JSONArray().put(new JSONObject().put("variant", "256 GB").put("price", "₹27,999"));
        JSONArray sameOther = new JSONArray().put(new JSONObject().put("variant", "256 GB").put("price", "₹24,999"));
        SearchWatch wOther = new SearchWatch("What is the price of Nova X10?", T0);
        wOther.recordShopPage(unlisted);
        assertTrue("different price in other_variants nudges", wOther.showPrices(one, "single", diffOther).contains("call ask"));
        assertTrue("second call passes", wOther.showPrices(one, "single", diffOther).contains("Price list ready (1)"));
        SearchWatch wSame = new SearchWatch("What is the price of Nova X10?", T0);
        wSame.recordShopPage(unlisted);
        assertTrue("same price in other_variants does not nudge", wSame.showPrices(one, "single", sameOther).contains("Price list ready (1)"));

        // (b) said with number not in user's words nudges once; when user said the number, no nudge.
        SearchWatch wSaidExtra = new SearchWatch("What is the price of Nova X10 5G?", T0);
        wSaidExtra.recordShopPage(multi);
        assertTrue("said with unmentioned number nudges", wSaidExtra.showPrices(one, "said", new JSONArray()).startsWith("This page has:"));
        assertTrue("second call passes", wSaidExtra.showPrices(one, "said", new JSONArray()).contains("Price list ready (1)"));
        SearchWatch wSaidOk = new SearchWatch("What is the price of Nova X10 5G 128 GB?", T0);
        wSaidOk.recordShopPage(multi);
        assertTrue("said with mentioned number passes at once", wSaidOk.showPrices(one, "said", new JSONArray()).contains("Price list ready (1)"));

        // (c) any/chosen/missing before any answer nudge once; skipped or "any size" passes at once.
        for (String c : new String[]{"any", "chosen", ""}) {
            SearchWatch wC = new SearchWatch("What is the price of Nova X10 5G?", T0);
            wC.recordShopPage(multi);
            assertTrue("choice '" + c + "' nudges once", wC.showPrices(one, c, new JSONArray()).contains("call show_prices again"));
            assertTrue("choice '" + c + "' passes on 2nd call", wC.showPrices(one, c, new JSONArray()).contains("Price list ready (1)"));
        }
        SearchWatch wAnyWords = new SearchWatch("Find Nova X10 5G price any size", T0);
        wAnyWords.recordShopPage(multi);
        assertTrue("user said any size -> no nudge", wAnyWords.showPrices(one, "any", new JSONArray()).contains("Price list ready (1)"));
        SearchWatch wSkip = new SearchWatch("Find Nova X10 5G price", T0);
        wSkip.recordShopPage(multi);
        wSkip.userSkipped();
        assertTrue("user skipped -> no nudge", wSkip.showPrices(one, "any", new JSONArray()).contains("Price list ready (1)"));
    }

    @Test
    public void nudge2AcThreeStarClaimedAsFiveStarThenRowShowsShopLabel() {
        ShopPage.Result ac = readHtml(SHOP_A, groupPage(
                "CoolBreeze Split AC (1.5 Ton, 3 Star)", "34,990",
                "CoolBreeze Split AC (1.5 Ton, 5 Star)", "38,990"));

        // Wrong price (3 Star price claimed as 5 Star): Nudge 2 once, then passes and row shows "3 Star".
        SearchWatch w = new SearchWatch("What is the price of CoolBreeze 1.5 ton 5 star AC?", T0);
        w.recordShopPage(ac);
        JSONArray wrong = new JSONArray().put(item(SHOP_A, "CoolBreeze Split AC", "1.5 ton, 5 star", "₹34,990"));
        String nudge = w.showPrices(wrong, "said", new JSONArray());
        assertTrue("nudge 2 names price, page label, shop and AI text: " + nudge,
                nudge.contains("34,990") && nudge.contains("1.5 Ton, 3 Star")
                        && nudge.contains("Flipkart") && nudge.contains("1.5 ton, 5 star")
                        && nudge.contains("Check and call show_prices again."));
        String ok = w.showPrices(wrong, "said", new JSONArray());
        assertTrue("next call passes: " + ok, ok.contains("Price list ready (1)"));
        String row = w.formatShopAnswer("Prices.");
        assertTrue("row shows shop's own 3 Star label: " + row, row.contains("3 Star") && !row.contains("5 star"));

        // Also fires once after an answer.
        SearchWatch wAfter = new SearchWatch("What is the price of CoolBreeze AC?", T0);
        wAfter.recordShopPage(ac);
        wAfter.userAnswered("ANSWER: \u201c1.5 ton 5 star\u201d");
        assertTrue("nudge 2 still fires after an answer", wAfter.showPrices(wrong, "chosen", new JSONArray()).contains("is labelled '1.5 Ton, 3 Star'"));
        assertTrue("next call after answer passes", wAfter.showPrices(wrong, "chosen", new JSONArray()).contains("Price list ready (1)"));

        // Opposite: matching 5 Star price passes at once with no nudge.
        SearchWatch wRight = new SearchWatch("What is the price of CoolBreeze 1.5 ton 5 star AC?", T0);
        wRight.recordShopPage(ac);
        assertTrue("matching 5 star passes at once",
                wRight.showPrices(new JSONArray().put(item(SHOP_A, "CoolBreeze Split AC", "1.5 ton, 5 star", "₹38,990")),
                        "said", new JSONArray()).contains("Price list ready (1)"));

        // Word-only labels (no numbers on either side): L claimed for XL price nudges once, then row shows XL.
        ShopPage.Result shirt = readHtml(SHOP_A, groupPage("Cotton T-Shirt (L)", "599", "Cotton T-Shirt (XL)", "699"));
        SearchWatch wShirt = new SearchWatch("What is the price of Cotton T-Shirt L?", T0);
        wShirt.recordShopPage(shirt);
        JSONArray wrongShirt = new JSONArray().put(item(SHOP_A, "Cotton T-Shirt", "L", "₹699"));
        assertTrue("word mismatch nudges once", wShirt.showPrices(wrongShirt, "said", new JSONArray()).contains("is labelled 'XL'"));
        assertTrue("second call passes", wShirt.showPrices(wrongShirt, "said", new JSONArray()).contains("Price list ready (1)"));
        assertTrue("row shows shop's own XL label", wShirt.formatShopAnswer("Prices.").contains("(XL)"));
    }

    @Test
    public void realWrappedAnyMindChangedTwoSizesAndBook() {
        ShopPage.Result multi = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (128 GB)", "24,999",
                "Nova X10 5G (256 GB)", "27,999"));

        // Real wrapped ask card answers: ANSWER: “Any”, “Show all”, “Both”.
        for (String wrapped : new String[]{"ANSWER: \u201cAny\u201d", "ANSWER: \u201cShow all\u201d", "ANSWER: \u201cBoth\u201d"}) {
            SearchWatch w = new SearchWatch("Find Nova X10 5G price", T0);
            w.recordShopPage(multi);
            w.userAnswered(wrapped);
            String ok = w.showPrices(new JSONArray()
                            .put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"))
                            .put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹24,999")),
                    "any", new JSONArray());
            assertTrue("wrapped " + wrapped + " passes at once: " + ok, ok.contains("Price list ready (2)"));
        }

        // Mind changed: 128 said, 256 picked.
        SearchWatch wMind = new SearchWatch("Find Nova X10 5G 128 GB price", T0);
        wMind.recordShopPage(multi);
        wMind.userAnswered("ANSWER: \u201c256 GB\u201d");
        assertTrue("mind changed passes at once",
                wMind.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8 GB RAM, 256 GB", "₹27,999")),
                        "chosen", new JSONArray()).contains("Price list ready (1)"));

        // Two sizes asked for ("128 GB and 256 GB" and "both 128 GB and 256 GB").
        SearchWatch wTwo = new SearchWatch("Find Nova X10 5G 128 GB and 256 GB price", T0);
        wTwo.recordShopPage(multi);
        assertTrue("two sizes pass under said",
                wTwo.showPrices(new JSONArray()
                                .put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹24,999"))
                                .put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                        "said", new JSONArray()).contains("Price list ready (2)"));

        // Book: single item passes with no extra variant parens.
        ShopPage.Result book = readHtml(SHOP_A, singleHtml("The Example Book", "499", "InStock"));
        SearchWatch wBook = new SearchWatch("What is the price of The Example Book?", T0);
        wBook.recordShopPage(book);
        assertTrue("book passes at once",
                wBook.showPrices(new JSONArray().put(item(SHOP_A, "The Example Book", "", "₹499")),
                        "single", new JSONArray()).contains("Price list ready (1)"));
        assertFalse("book row has no duplicate parens", wBook.formatShopAnswer("Prices.").contains("The Example Book ("));
    }

    @Test
    public void kidsAgesMultipackInchesAndBmwMNeverBlocked() {
        // Kids' ages.
        ShopPage.Result kids = readHtml(SHOP_A, groupPage("Kids T-Shirt (6-7 Years)", "399", "Kids T-Shirt (7-8 Years)", "499"));
        SearchWatch wKids = new SearchWatch("What is the price of Kids T-Shirt 7-8 years?", T0);
        wKids.recordShopPage(kids);
        assertTrue("kids' ages pass at once",
                wKids.showPrices(new JSONArray().put(item(SHOP_A, "Kids T-Shirt", "7-8 Years", "₹499")),
                        "said", new JSONArray()).contains("Price list ready (1)"));

        // "2 x 5 kg" claimed as "10 kg": nudges once with shop label, then passes showing "2 x 5 kg".
        ShopPage.Result rice = readHtml(SHOP_A, singleHtml("Basmati Rice (2 x 5 kg)", "1,100", "InStock"));
        SearchWatch wRice = new SearchWatch("What is the price of Basmati Rice 10 kg?", T0);
        wRice.recordShopPage(rice);
        JSONArray riceItem = new JSONArray().put(item(SHOP_A, "Basmati Rice", "10 kg", "₹1,100"));
        assertTrue("2 x 5 kg nudges once", wRice.showPrices(riceItem, "said", new JSONArray()).contains("is labelled '2 x 5 kg'"));
        assertTrue("2 x 5 kg passes on 2nd call", wRice.showPrices(riceItem, "said", new JSONArray()).contains("Price list ready (1)"));
        assertTrue("row shows shop label 2 x 5 kg", wRice.formatShopAnswer("Prices.").contains("2 x 5 kg"));

        // "6.67 inch" claimed as "6.7 inch, 256 GB": nudges once, then passes showing "6.67 inch, 256 GB".
        ShopPage.Result phone = readHtml(SHOP_A, singleHtml("Nova X10 5G (6.67 inch, 256 GB)", "27,999", "InStock"));
        SearchWatch wInch = new SearchWatch("What is the price of Nova X10 5G 6.7 inch 256 GB?", T0);
        wInch.recordShopPage(phone);
        JSONArray inchItem = new JSONArray().put(item(SHOP_A, "Nova X10 5G", "6.7 inch, 256 GB", "₹27,999"));
        assertTrue("6.67 vs 6.7 nudges once", wInch.showPrices(inchItem, "said", new JSONArray()).contains("6.67 inch, 256 GB"));
        assertTrue("6.67 passes on 2nd call", wInch.showPrices(inchItem, "said", new JSONArray()).contains("Price list ready (1)"));

        // "BMW M" in model name never confuses size L.
        ShopPage.Result bmw = readHtml(SHOP_A, groupPage("BMW M Motorsport T-Shirt (L)", "1,999", "BMW M Motorsport T-Shirt (XL)", "2,199"));
        SearchWatch wBmw = new SearchWatch("What is the price of BMW M Motorsport T-Shirt L?", T0);
        wBmw.recordShopPage(bmw);
        assertTrue("BMW M size L passes at once",
                wBmw.showPrices(new JSONArray().put(item(SHOP_A, "BMW M Motorsport T-Shirt", "L", "₹1,999")),
                        "said", new JSONArray()).contains("Price list ready (1)"));
    }

    @Test
    public void numbersOfAskLimitAndDoesNotHavePromptLine() throws Exception {
        assertEquals(new LinkedHashSet<>(Arrays.asList("8", "256")), ShopPage.numbersOf("8/256 GB"));
        assertEquals(new LinkedHashSet<>(Arrays.asList("1.5", "5")), ShopPage.numbersOf("1.5 Ton 5 Star"));

        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G?", T0);
        assertNull(w.claimPreSearchAsk(false));
        assertNull(w.claimPreSearchAsk(false));
        assertNull(w.claimPreSearchAsk(false));
        assertNotNull("fourth shopping question refused", w.claimPreSearchAsk(false));
        assertNull("hands-on questions never counted", w.claimPreSearchAsk(true));

        for (String path : new String[]{"linux/system-prompt.md", "linux/lite-prompt.md"}) {
            String p = TestFiles.read(path);
            assertTrue(path, p.contains("Say \"this shop does not have it\" only after reading the shop's page or its search result; never fill the row with another variant."));
        }
    }
}
