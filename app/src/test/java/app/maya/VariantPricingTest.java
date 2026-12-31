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

/** Variant pricing rule (Design C/D): choices, page variants, two shops, any, skip, stock-out, loop guard, ask limits. */
public class VariantPricingTest {
    private static final long T0 = 10_000L;
    private static final ShopPage.Resolver PUBLIC_DNS = host ->
            new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};
    private static final String SHOP_A = "https://www.flipkart.example/nova-x10/p/1";
    private static final String SHOP_B = "https://www.amazon.example/dp/B0TEST";

    private static ShopPage.Result readHtml(String url, String html) {
        return ShopPage.read(url, PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", html, ""), null);
    }

    private static String ldProduct(String name, String price, String avail) {
        return "<script type=\"application/ld+json\">{\"@context\":\"https://schema.org\",\"@type\":\"Product\","
                + "\"name\":\"" + name + "\",\"offers\":{\"@type\":\"Offer\",\"price\":\"" + price
                + "\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/" + avail + "\"}}</script>";
    }

    private static String singleHtml(String name, String price, String avail) {
        return "<html><body><h1>" + name + "</h1><div>Price: ₹" + price + "</div><div>"
                + ("InStock".equals(avail) ? "In stock" : "Out of stock") + "</div>" + ldProduct(name, price, avail)
                + "</body></html>";
    }

    private static String phonePage(String variant, String price, String avail) {
        return singleHtml("Nova X10 5G (" + variant + ")", price, avail);
    }

    private static String multiPhonePage() {
        return "<html><body><h1>Nova X10 5G</h1><div>In stock</div>"
                + "<script type=\"application/ld+json\">{\"@context\":\"https://schema.org\",\"@type\":\"ProductGroup\","
                + "\"name\":\"Nova X10 5G\",\"hasVariant\":["
                + "{\"@type\":\"Product\",\"name\":\"Nova X10 5G (128 GB)\",\"offers\":{\"@type\":\"Offer\",\"price\":\"24999\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}},"
                + "{\"@type\":\"Product\",\"name\":\"Nova X10 5G (256 GB)\",\"offers\":{\"@type\":\"Offer\",\"price\":\"27999\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}},"
                + "{\"@type\":\"Product\",\"name\":\"Nova X10 5G (512 GB)\",\"offers\":{\"@type\":\"Offer\",\"price\":\"32999\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/OutOfStock\"}}"
                + "]}</script></body></html>";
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
    public void saidAcceptedOnlyWhenVariantIsInUsersWordsAndRequestAlreadySayingIt() {
        ShopPage.Result page = readHtml(SHOP_A, phonePage("256 GB", "27,999", "InStock"));
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G 256 GB on Shop A?", T0);
        w.recordShopPage(page);
        String ok = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "said", new JSONArray());
        assertTrue("variant already said in request: " + ok, ok.contains("Price list ready (1)"));
        assertTrue("row shows variant beside the name", w.formatShopAnswer("Prices.").contains("Nova X10 5G (256 GB)"));

        SearchWatch other = new SearchWatch("What is the price of Nova X10 5G on Shop A?", T0);
        other.recordShopPage(readHtml(SHOP_A, multiPhonePage()));
        String refused = other.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹24,999")),
                "said", new JSONArray());
        assertTrue("variant not in user words is refused: " + refused,
                refused.startsWith("Refused:") && refused.contains("price-changing choice is open"));
        assertTrue("refusal lists real options from the page: " + refused,
                refused.contains("128 GB") && refused.contains("256 GB") && refused.contains("Call ask now"));
    }

    @Test
    public void chosenNeedsAnAnswerInThisJobAndVariantWordsInIt() {
        ShopPage.Result multi = readHtml(SHOP_A, multiPhonePage());
        SearchWatch answered = new SearchWatch("What is the price of Nova X10 5G on Shop A?", T0);
        answered.recordShopPage(multi);
        answered.userAnswered("256 GB");
        String ok = answered.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "chosen", new JSONArray());
        assertTrue("chosen after answer: " + ok, ok.contains("Price list ready (1)"));
        assertTrue("chosen row names the variant", answered.formatShopAnswer("Prices.").contains("Nova X10 5G (256 GB)"));

        SearchWatch notAsked = new SearchWatch("What is the price of Nova X10 5G on Shop A?", T0);
        notAsked.recordShopPage(multi);
        String refused = notAsked.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "chosen", new JSONArray());
        assertTrue("chosen without a question answered is refused: " + refused,
                refused.startsWith("Refused:") && refused.contains("no question was answered"));

        SearchWatch wrongAnswer = new SearchWatch("What is the price of Nova X10 5G on Shop A?", T0);
        wrongAnswer.recordShopPage(multi);
        wrongAnswer.userAnswered("128 GB");
        String refused2 = wrongAnswer.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "chosen", new JSONArray());
        assertTrue("chosen variant not in the answer is refused: " + refused2,
                refused2.startsWith("Refused:") && refused2.contains("was not chosen in an answer"));
    }

    @Test
    public void anyAndSkipAreAcceptedOnlyWhenUserSaidAnyOrSkipped() {
        ShopPage.Result a = readHtml(SHOP_A, phonePage("256 GB", "27,999", "InStock"));
        ShopPage.Result b = readHtml(SHOP_B, phonePage("128 GB", "24,999", "InStock"));
        String[] requests = {"Find Nova X10 5G price any storage", "Find Nova X10 5G price show all options"};
        for (String req : requests) {
            SearchWatch w = new SearchWatch(req, T0);
            w.recordShopPage(a);
            w.recordShopPage(b);
            JSONArray items = new JSONArray()
                    .put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"))
                    .put(item(SHOP_B, "Nova X10 5G", "128 GB", "₹24,999"));
            String ok = w.showPrices(items, "any", new JSONArray());
            assertTrue("any accepted for " + req + ": " + ok, ok.contains("Price list ready (2)"));
            String rows = w.formatShopAnswer("Prices found.");
            assertTrue("each any row shows its own variant",
                    rows.contains("Nova X10 5G (256 GB)") && rows.contains("Nova X10 5G (128 GB)"));
            assertTrue("different variants are grouped, not ranked as equal (first variant first)",
                    rows.indexOf("27,999") < rows.indexOf("24,999"));
        }

        SearchWatch skipped = new SearchWatch("Find Nova X10 5G price", T0);
        skipped.recordShopPage(a);
        skipped.userSkipped();
        String okSkip = skipped.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "any", new JSONArray());
        assertTrue("skipped question allows any: " + okSkip, okSkip.contains("Price list ready (1)"));

        SearchWatch noAny = new SearchWatch("Find Nova X10 5G price", T0);
        noAny.recordShopPage(a);
        String refused = noAny.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "any", new JSONArray());
        assertTrue("any without any/all or skip is refused: " + refused,
                refused.startsWith("Refused:") && refused.contains("did not say any/all"));
    }

    @Test
    public void singleAcceptedForOneKindAndBookButRefusedWhenPageShowsSeveralPricedVariants() {
        ShopPage.Result book = readHtml(SHOP_A, singleHtml("The Example Book", "499", "InStock"));
        SearchWatch wBook = new SearchWatch("What is the price of The Example Book on Shop A?", T0);
        wBook.recordShopPage(book);
        String ok = wBook.showPrices(new JSONArray().put(item(SHOP_A, "The Example Book", "", "₹499")),
                "single", new JSONArray());
        assertTrue("book with one kind needs no question: " + ok, ok.contains("Price list ready (1)"));
        assertFalse("book row has no extra variant text", wBook.formatShopAnswer("Prices.").contains("The Example Book ("));

        ShopPage.Result multi = readHtml(SHOP_A, multiPhonePage());
        SearchWatch wMulti = new SearchWatch("What is the price of Nova X10 5G on Shop A?", T0);
        wMulti.recordShopPage(multi);
        String refused = wMulti.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹24,999")),
                "single", new JSONArray());
        assertTrue("single refused when page shows several priced variants: " + refused,
                refused.startsWith("Refused:") && refused.contains("several priced variants"));
        assertTrue("refusal lists real options and ask: " + refused,
                refused.contains("128 GB") && refused.contains("Call ask now"));
    }

    @Test
    public void missingVariantRefusedOnMultiVariantPageButEmptyAllowedOnlyWhenOneKind() {
        ShopPage.Result multi = readHtml(SHOP_A, multiPhonePage());
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G on Shop A?", T0);
        w.recordShopPage(multi);
        String refused = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", null, "₹27,999")),
                "chosen", new JSONArray());
        assertTrue("missing variant refused on multi-variant page: " + refused,
                refused.startsWith("Refused:") && refused.contains("variant is missing"));
    }

    @Test
    public void twoShopsDifferentVariantsNamedAndMixedVariantsRefusedUnlessAny() {
        String urlA = "https://www.flipkart.example/nova-x10/p/1";
        String urlB = "https://www.amazon.example/dp/B0TEST";
        ShopPage.Result a = readHtml(urlA, phonePage("256 GB", "27,999", "InStock"));
        ShopPage.Result b = readHtml(urlB, phonePage("512 GB", "32,999", "InStock"));
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w.recordShopPage(a);
        w.recordShopPage(b);
        JSONArray same = new JSONArray()
                .put(item(urlA, "Nova X10 5G", "256 GB", "₹27,999"))
                .put(item(urlB, "Nova X10 5G", "256 GB", "₹32,999"));
        String refused = w.showPrices(same, "said", new JSONArray());
        assertTrue("shop without asked variant is named: " + refused,
                refused.startsWith("Refused:") && refused.contains("Amazon does not have 256 GB"));
        assertTrue("named shop refusal lists page's real options: " + refused,
                refused.contains("512 GB") && refused.contains("Call ask now"));

        JSONArray mixed = new JSONArray()
                .put(item(urlA, "Nova X10 5G", "256 GB", "₹27,999"))
                .put(item(urlB, "Nova X10 5G", "512 GB", "₹32,999"));
        String refusedMix = w.showPrices(mixed, "said", new JSONArray());
        assertTrue("non-any mixed variants refused naming the shop: " + refusedMix,
                refusedMix.startsWith("Refused:") && refusedMix.contains("does not have 256 GB"));

        SearchWatch wAny = new SearchWatch("Find Nova X10 5G price any storage", T0);
        wAny.recordShopPage(a);
        wAny.recordShopPage(b);
        String okAny = wAny.showPrices(mixed, "any", new JSONArray());
        assertTrue("any allows different variants: " + okAny, okAny.contains("Price list ready (2)"));
        String rows = wAny.formatShopAnswer("Prices.");
        assertTrue(rows.contains("Nova X10 5G (256 GB)") && rows.contains("Nova X10 5G (512 GB)"));
    }

    @Test
    public void twoRefusalsThenLoopGuardShowsListWithVariantNamed() {
        ShopPage.Result multi = readHtml(SHOP_A, multiPhonePage());
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G on Shop A?", T0);
        w.recordShopPage(multi);
        JSONArray items = new JSONArray().put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹24,999"));
        String first = w.showPrices(items, "said", new JSONArray());
        String second = w.showPrices(items, "said", new JSONArray());
        String third = w.showPrices(items, "said", new JSONArray());
        assertTrue("first bad claim refused: " + first, first.startsWith("Refused:"));
        assertTrue("second bad claim refused: " + second, second.startsWith("Refused:"));
        assertTrue("third try shows list instead of looping: " + third, third.contains("Price list ready (1)"));
        String rows = w.formatShopAnswer("Prices.");
        assertTrue("loop-guard list still names the variant plainly", rows.contains("Nova X10 5G (128 GB)"));
    }

    @Test
    public void stockOutOptionIsShownWithItsStatusInRefusalOptions() {
        ShopPage.Result multi = readHtml(SHOP_A, multiPhonePage());
        boolean stockOutListed = false;
        for (ShopPage.PageVariant v : ShopPage.pageVariants(multi)) {
            if ("512 GB".equals(v.label) && "OutOfStock".equals(v.availability)) stockOutListed = true;
        }
        assertTrue("page variants include stock status", stockOutListed);
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G on Shop A?", T0);
        w.recordShopPage(multi);
        String refused = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹24,999")),
                "said", new JSONArray());
        assertTrue("refusal lists the stock-out real option with status: " + refused,
                refused.contains("512 GB") && refused.contains("OutOfStock"));
    }

    @Test
    public void readShopPageGivesAllPageVariantsPastTheOldSixLineLimit() {
        StringBuilder vars = new StringBuilder();
        for (int i = 1; i <= 8; i++) {
            if (i > 1) vars.append(',');
            vars.append("{\"@type\":\"Product\",\"name\":\"Nova X10 5G (").append(i).append("00 GB)\",")
                    .append("\"offers\":{\"@type\":\"Offer\",\"price\":\"").append(10000 + i * 1000)
                    .append("\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}");
        }
        String html = "<html><body><h1>Nova X10 5G</h1><div>In stock</div>"
                + "<script type=\"application/ld+json\">{\"@context\":\"https://schema.org\",\"@type\":\"ProductGroup\","
                + "\"name\":\"Nova X10 5G\",\"hasVariant\":[" + vars + "]}</script></body></html>";
        ShopPage.Result r = readHtml(SHOP_A, html);
        assertTrue(r.ok);
        int lines = 0;
        for (String line : r.plainText.split("\\n")) if (line.startsWith("JSON-LD:")) lines++;
        assertEquals("all eight compact JSON-LD variant lines are shown", 8, lines);
        assertTrue("last variant not hidden", r.plainText.contains("800 GB"));
    }

    @Test
    public void shoppingAskLimitAllowsThreeAndRefusesFourth() {
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G?", T0);
        assertNull("first shopping question", w.claimPreSearchAsk(false));
        assertNull("second shopping question", w.claimPreSearchAsk(false));
        assertNull("third shopping question", w.claimPreSearchAsk(false));
        assertNotNull("fourth shopping question refused", w.claimPreSearchAsk(false));
        assertNull("hands-on questions never counted", w.claimPreSearchAsk(true));
        w.sawSearch();
        assertNotNull("still refused after search", w.claimPreSearchAsk(false));
    }
}
