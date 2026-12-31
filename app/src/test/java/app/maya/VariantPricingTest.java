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

    @Test
    public void sharedMatcherComparesWholeTokensInOrder() {
        ShopPage.Result p128 = readHtml(SHOP_A, singleHtml("Nova X10 5G (128 GB)", "24,999", "InStock"));
        assertTrue(ShopPage.variantOnPage(p128, "128 GB"));
        assertTrue(ShopPage.variantOnPage(p128, "128gb"));
        assertTrue(ShopPage.variantOnPage(p128, "128-GB"));
        assertFalse("8 is not part of 128", ShopPage.variantOnPage(p128, "8 GB"));
        assertTrue(ShopPage.variantSaid("128 GB", "128gb"));
        assertTrue(ShopPage.variantSaid("128 GB", "128-GB"));
        assertFalse(ShopPage.variantSaid("8 GB", "128 GB"));
        assertFalse("1.5 is not 15", ShopPage.variantSaid("1.5", "15"));
        assertFalse("1.5 is not 5", ShopPage.variantSaid("1.5", "5"));
        assertTrue(ShopPage.variantSaid("1.5 ton", "1.5 ton"));
        assertFalse(ShopPage.variantSaid("1 kg", "11 kg"));
        assertFalse(ShopPage.variantSaid("UK 1", "UK 10"));
        ShopPage.Result p10 = readHtml(SHOP_B, singleHtml("Shoe (UK 10)", "999", "InStock"));
        assertFalse(ShopPage.variantOnPage(p10, "UK 1"));
        assertTrue(ShopPage.variantOnPage(p10, "UK 10"));
        ShopPage.Result p11 = readHtml(SHOP_B, singleHtml("Rice (11 kg)", "999", "InStock"));
        assertFalse(ShopPage.variantOnPage(p11, "1 kg"));
        assertTrue(ShopPage.variantOnPage(p11, "11 kg"));
    }

    @Test
    public void variantSaidRegionGenderAndBareSizes() {
        assertTrue(ShopPage.variantSaid("UK 8", "size 8"));
        assertTrue(ShopPage.variantSaid("UK 8", "I need size 8 shoes"));
        assertFalse(ShopPage.variantSaid("UK 8", "size US 8"));
        assertTrue(ShopPage.variantSaid("UK 8 men", "size 8 men"));
        assertFalse(ShopPage.variantSaid("UK 8 men", "size 8"));
        assertFalse(ShopPage.variantSaid("UK 8 men", "size 8 women"));
        assertTrue(ShopPage.variantSaid("UK 8 women", "size 8 for women"));
        assertTrue(ShopPage.variantSaid("UK 8 kids", "size 8 kids"));
        assertFalse(ShopPage.variantSaid("UK 8 kids", "size 8 men"));
        assertTrue(ShopPage.variantSaid("M", "size M"));
        assertFalse(ShopPage.variantSaid("M", "medium"));
        assertTrue(ShopPage.variantSaid("L", "size L"));
        assertFalse(ShopPage.variantSaid("L", "large"));
        assertTrue(ShopPage.variantSaid("XL", "XL"));
        assertFalse(ShopPage.variantSaid("XL", "XXL"));
    }

    @Test
    public void variantNamingMoreThanUserIsAcceptedOnlyWhenNoOtherVariantFitsAtDifferentPrice() {
        ShopPage.Result unique = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (8 GB RAM, 128 GB)", "24,999",
                "Nova X10 5G (8 GB RAM, 256 GB)", "27,999"));
        SearchWatch w1 = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w1.recordShopPage(unique);
        String ok = w1.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8 GB RAM, 256 GB", "₹27,999")),
                "said", new JSONArray());
        assertTrue("unique longer label accepted: " + ok, ok.contains("Price list ready (1)"));

        ShopPage.Result ambiguous = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (8 GB RAM, 256 GB)", "27,999",
                "Nova X10 5G (12 GB RAM, 256 GB)", "31,999"));
        SearchWatch w2 = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w2.recordShopPage(ambiguous);
        String refused = w2.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8 GB RAM, 256 GB", "₹27,999")),
                "said", new JSONArray());
        assertTrue("ambiguous longer label refused: " + refused,
                refused.startsWith("Refused:") && refused.contains("still open") && refused.contains("Call ask now"));
    }

    @Test
    public void crossShopAgreementAndDoesNotHaveOnlyWhenPageShowsIt() {
        ShopPage.Result a = readHtml(SHOP_A, phonePage("256 GB", "27,999", "InStock"));
        ShopPage.Result bFull = readHtml(SHOP_B, singleHtml("Nova X10 5G (8 GB RAM, 256 GB)", "27,499", "InStock"));
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w.recordShopPage(a);
        w.recordShopPage(bFull);
        String ok = w.showPrices(new JSONArray()
                        .put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"))
                        .put(item(SHOP_B, "Nova X10 5G", "8 GB RAM, 256 GB", "₹27,499")),
                "said", new JSONArray());
        assertTrue("256 GB and longer label agree across shops: " + ok, ok.contains("Price list ready (2)"));

        ShopPage.Result both = readHtml(SHOP_B, groupPage(
                "Nova X10 5G (256 GB)", "27,999",
                "Nova X10 5G (512 GB)", "32,999"));
        SearchWatch wBoth = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        wBoth.recordShopPage(a);
        wBoth.recordShopPage(both);
        String refusedPresent = wBoth.showPrices(new JSONArray()
                        .put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"))
                        .put(item(SHOP_B, "Nova X10 5G", "512 GB", "₹32,999")),
                "said", new JSONArray());
        assertTrue("mixed variants refused: " + refusedPresent, refusedPresent.startsWith("Refused:"));
        assertFalse("page shows 256 GB, so never says shop does not have it: " + refusedPresent,
                refusedPresent.contains("does not have 256 GB"));
        assertTrue("says what the item says instead: " + refusedPresent, refusedPresent.contains("item says 512 GB"));

        ShopPage.Result only512 = readHtml(SHOP_B, phonePage("512 GB", "32,999", "InStock"));
        SearchWatch wLack = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        wLack.recordShopPage(a);
        wLack.recordShopPage(only512);
        String refusedLack = wLack.showPrices(new JSONArray()
                        .put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"))
                        .put(item(SHOP_B, "Nova X10 5G", "256 GB", "₹32,999")),
                "said", new JSONArray());
        assertTrue("page lacks 256 GB and says so: " + refusedLack, refusedLack.contains("Amazon does not have 256 GB"));
    }

    @Test
    public void pageVariantsPrefersJsonLdAndSkipsNoiseAndSearchPages() {
        String jsonLdPlusBody = "<html><body><h1>Nova X10 5G</h1>"
                + "<div>Nova X10 5G 256 GB ₹27,999</div><div>Nova X10 5G 512 GB ₹32,999</div>"
                + ldProduct("Nova X10 5G (256 GB)", "27,999", "InStock") + "</body></html>";
        ShopPage.Result ld = readHtml(SHOP_A, jsonLdPlusBody);
        int count = 0;
        for (ShopPage.PageVariant v : ShopPage.pageVariants(ld)) { count++; assertEquals("256 GB", v.label); }
        assertEquals("JSON-LD variants win over plain lines", 1, count);

        ShopPage.Result plain = readHtml(SHOP_A, "<html><body><div>Nova X10 5G 512 GB ₹32,999</div></body></html>");
        boolean saw512 = false;
        for (ShopPage.PageVariant v : ShopPage.pageVariants(plain)) if ("512 GB".equals(v.label)) saw512 = true;
        assertTrue("plain lines still work when JSON-LD has no variant", saw512);

        String noisy = "<html><body>"
                + "<div>Basmati Rice 5 kg ₹600</div>"
                + "<div>Basmati Rice / 100 g ₹12</div>"
                + "<div>Basmati Rice per kg ₹120</div>"
                + "<div>Basmati Rice 2 kg ₹250 delivery charge</div>"
                + "<div>Basmati Rice 3 kg ₹350 add-on</div>"
                + "<div>Similar product Basmati Rice 10 kg ₹900</div>"
                + "<div>Sponsored Basmati Rice 20 kg ₹1500</div>"
                + "<div>Recommended Basmati Rice 30 kg ₹2000</div>"
                + "</body></html>";
        ShopPage.Result noise = readHtml(SHOP_A, noisy);
        int noiseLabels = 0;
        for (ShopPage.PageVariant v : ShopPage.pageVariants(noise)) {
            noiseLabels++;
            assertEquals("only the real rice pack", "5 kg", v.label);
        }
        assertEquals("per-unit, delivery, add-on and similar rows skipped", 1, noiseLabels);

        String searchUrl = "https://www.flipkart.example/search?q=rice";
        String searchHtml = "<html><body><h1>Search results for rice</h1>"
                + "<div>Basmati Rice 5 kg ₹600</div><div>Basmati Rice 10 kg ₹1100</div></body></html>";
        ShopPage.Result search = readHtml(searchUrl, searchHtml);
        assertTrue("search page has no single-product variants", ShopPage.pageVariants(search).isEmpty());
        SearchWatch wSearch = new SearchWatch("Find Basmati Rice price", T0);
        wSearch.recordShopPage(search);
        String okSingle = wSearch.showPrices(new JSONArray().put(item(searchUrl, "Basmati Rice", "", "₹600")),
                "single", new JSONArray());
        assertTrue("search results page does not make single fail: " + okSingle, okSingle.contains("Price list ready (1)"));
    }

    @Test
    public void anyChoiceNeedsClearVariantWordsInRequestButBareAnswerCounts() {
        ShopPage.Result page = readHtml(SHOP_A, phonePage("256 GB", "27,999", "InStock"));
        JSONArray one = new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"));
        String[] clearRequests = {
                "Find Nova X10 5G price any size",
                "Find Nova X10 5G price any colour",
                "Show me all variants for Nova X10 5G",
                "Find Nova X10 5G price show all",
                "Find Nova X10 5G price doesn't matter"
        };
        for (String req : clearRequests) {
            SearchWatch w = new SearchWatch(req, T0);
            w.recordShopPage(page);
            String ok = w.showPrices(one, "any", new JSONArray());
            assertTrue("clear any request accepted: " + req + " -> " + ok, ok.contains("Price list ready (1)"));
        }
        String[] nonClear = {"Find Nova X10 5G price any offers", "Compare all shops for Nova X10 5G price"};
        for (String req : nonClear) {
            SearchWatch w = new SearchWatch(req, T0);
            w.recordShopPage(page);
            String refused = w.showPrices(one, "any", new JSONArray());
            assertTrue("non-variant any/all request refused: " + req + " -> " + refused,
                    refused.startsWith("Refused:") && refused.contains("did not say any/all"));
        }
        for (String ans : new String[]{"Any", "All", "Show all"}) {
            SearchWatch w = new SearchWatch("Find Nova X10 5G price", T0);
            w.recordShopPage(page);
            w.userAnswered(ans);
            String ok = w.showPrices(one, "any", new JSONArray());
            assertTrue("bare answer " + ans + " counts: " + ok, ok.contains("Price list ready (1)"));
        }
        SearchWatch noteOnly = new SearchWatch("Find Nova X10 5G price", T0);
        noteOnly.recordShopPage(page);
        noteOnly.userSaid("Any");
        String refusedNote = noteOnly.showPrices(one, "any", new JSONArray());
        assertTrue("bare Any in a note is not a clear request: " + refusedNote, refusedNote.startsWith("Refused:"));
    }

    @Test
    public void forceModeDropsUnconfirmedVariantAndAskPrefixesAreNeitherAnswerNorSkip() throws Exception {
        String html = groupPage("Nova X10 5G (128 GB)", "24,999", "Nova X10 5G (256 GB)", "27,999")
                .replace("</body>", "<div>Price: ₹30,000</div></body>");
        ShopPage.Result page = readHtml(SHOP_A, html);
        SearchWatch w = new SearchWatch("Find Nova X10 5G 512 GB price", T0);
        w.recordShopPage(page);
        JSONArray items = new JSONArray().put(item(SHOP_A, "Nova X10 5G", "512 GB", "₹30,000"));
        String first = w.showPrices(items, "said", new JSONArray());
        String second = w.showPrices(items, "said", new JSONArray());
        String third = w.showPrices(items, "said", new JSONArray());
        assertTrue("first claim refused: " + first, first.startsWith("Refused:"));
        assertTrue("second claim refused: " + second, second.startsWith("Refused:"));
        assertTrue("force mode shows list: " + third, third.contains("Price list ready (1)"));
        String rows = w.formatShopAnswer("Prices.");
        assertFalse("force mode shows no unconfirmed variant label: " + rows, rows.contains("512 GB"));
        assertFalse("force mode row has no made-up variant parentheses: " + rows, rows.contains("Nova X10 5G ("));

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("Nothing was asked and NO ANSWER: Refused are neither answer nor skip",
                hub.contains("a.startsWith(\"Nothing was asked:\") || a.startsWith(\"NO ANSWER: Refused:\")"));
        assertTrue("plain NO ANSWER still skips", hub.contains("else if (a.startsWith(\"NO ANSWER\")) w.userSkipped();"));
    }

    @Test
    public void promptsDescribeChosenVariantWordsAndSavedChoiceValue() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("show_prices says chosen needs chosen words in the variant",
                tools.contains("chosen (a question was answered in this job and the chosen words are in the variant)"));
        assertTrue("ask text offers saved answer with its value",
                tools.contains("a saved answer is offered with its value in the button, like \\\"UK 8, same as last time\\\""));
        for (String path : new String[]{"linux/system-prompt.md", "linux/lite-prompt.md"}) {
            String p = TestFiles.read(path);
            assertTrue(path, p.contains("a saved answer is offered with its value in the button, like \"UK 8, same as last time\""));
            assertFalse(path, p.contains("Same size as last time"));
        }
        String sys = TestFiles.read("linux/system-prompt.md");
        assertTrue(sys.contains("chosen (a question was answered in this job and the chosen words are in the variant)"));
    }

    @Test
    public void wholeCasesRunThroughShowPrices() {
        ShopPage.Result shoes = readHtml(SHOP_A, singleHtml("Running Shoe (UK 8 men)", "2,999", "InStock"));
        SearchWatch wShoes = new SearchWatch("What is the price of Running Shoe size 8 men?", T0);
        wShoes.recordShopPage(shoes);
        String shoeOk = wShoes.showPrices(new JSONArray().put(item(SHOP_A, "Running Shoe", "UK 8 men", "₹2,999")),
                "said", new JSONArray());
        assertTrue("shoes size 8 men accepted: " + shoeOk, shoeOk.contains("Price list ready (1)"));
        SearchWatch wShoesWrong = new SearchWatch("What is the price of Running Shoe US 8 men?", T0);
        wShoesWrong.recordShopPage(shoes);
        String shoeBad = wShoesWrong.showPrices(new JSONArray().put(item(SHOP_A, "Running Shoe", "UK 8 men", "₹2,999")),
                "said", new JSONArray());
        assertTrue("US 8 refuses UK 8: " + shoeBad, shoeBad.startsWith("Refused:"));

        ShopPage.Result tv = readHtml(SHOP_A, singleHtml("Smart TV (55 inch)", "45,000", "InStock"));
        SearchWatch wTv = new SearchWatch("What is the price of Smart TV 55 inch?", T0);
        wTv.recordShopPage(tv);
        String tvOk = wTv.showPrices(new JSONArray().put(item(SHOP_A, "Smart TV", "55 inch", "₹45,000")),
                "said", new JSONArray());
        assertTrue("TV 55 inch accepted: " + tvOk, tvOk.contains("Price list ready (1)"));

        ShopPage.Result ac = readHtml(SHOP_A, singleHtml("Split AC (1.5 ton, 5 star)", "35,000", "InStock"));
        SearchWatch wAc = new SearchWatch("What is the price of Split AC 1.5 ton 5 star?", T0);
        wAc.recordShopPage(ac);
        String acOk = wAc.showPrices(new JSONArray().put(item(SHOP_A, "Split AC", "1.5 ton, 5 star", "₹35,000")),
                "said", new JSONArray());
        assertTrue("AC 1.5 ton 5 star accepted: " + acOk, acOk.contains("Price list ready (1)"));

        String riceHtml = "<html><body><h1>Basmati Rice</h1>"
                + "<div>Basmati Rice 5 kg ₹600</div>"
                + "<div>Basmati Rice / 100 g ₹12</div>"
                + "<div>Basmati Rice per kg ₹120</div>"
                + ldProduct("Basmati Rice", "600", "InStock") + "</body></html>";
        ShopPage.Result rice = readHtml(SHOP_A, riceHtml);
        boolean onlyFiveKg = true;
        int riceVariants = 0;
        for (ShopPage.PageVariant v : ShopPage.pageVariants(rice)) {
            riceVariants++;
            if (!"5 kg".equals(v.label)) onlyFiveKg = false;
        }
        assertTrue("rice page keeps only the 5 kg pack", onlyFiveKg && riceVariants == 1);
        SearchWatch wRice = new SearchWatch("What is the price of Basmati Rice 5 kg?", T0);
        wRice.recordShopPage(rice);
        String riceOk = wRice.showPrices(new JSONArray().put(item(SHOP_A, "Basmati Rice", "5 kg", "₹600")),
                "said", new JSONArray());
        assertTrue("rice 5 kg accepted despite per-unit lines: " + riceOk, riceOk.contains("Price list ready (1)"));

        ShopPage.Result phoneA = readHtml(SHOP_A, phonePage("256 GB", "27,999", "InStock"));
        ShopPage.Result phoneB = readHtml(SHOP_B, singleHtml("Nova X10 5G (8 GB RAM, 256 GB)", "27,499", "InStock"));
        SearchWatch wPhone = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        wPhone.recordShopPage(phoneA);
        wPhone.recordShopPage(phoneB);
        String phoneOk = wPhone.showPrices(new JSONArray()
                        .put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"))
                        .put(item(SHOP_B, "Nova X10 5G", "8 GB RAM, 256 GB", "₹27,499")),
                "said", new JSONArray());
        assertTrue("256 GB and 8 GB RAM, 256 GB agree across shops: " + phoneOk, phoneOk.contains("Price list ready (2)"));

        ShopPage.Result phoneC = readHtml(SHOP_B, phonePage("512 GB", "32,999", "InStock"));
        SearchWatch wLack = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        wLack.recordShopPage(phoneA);
        wLack.recordShopPage(phoneC);
        String lackOk = wLack.showPrices(new JSONArray()
                        .put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"))
                        .put(item(SHOP_B, "Nova X10 5G", "256 GB", "₹32,999")),
                "said", new JSONArray());
        assertTrue("shop lacking variant is named: " + lackOk, lackOk.contains("Amazon does not have 256 GB"));
    }

    @Test
    public void variantPartsCompareInAnyOrderWithNumberAndUnitAsOnePart() {
        ShopPage.Result shoesA = readHtml(SHOP_A, singleHtml("Running Shoe (UK 8)", "2,999", "InStock"));
        ShopPage.Result shoesB = readHtml(SHOP_B, singleHtml("Running Shoe (8 UK Men)", "2,499", "InStock"));
        SearchWatch w = new SearchWatch("What is the price of Running Shoe size UK 8 men?", T0);
        w.recordShopPage(shoesA);
        w.recordShopPage(shoesB);
        String ok = w.showPrices(new JSONArray()
                        .put(item(SHOP_A, "Running Shoe", "UK 8", "₹2,999"))
                        .put(item(SHOP_B, "Running Shoe", "UK 8", "₹2,499")),
                "said", new JSONArray());
        assertTrue("UK 8 and 8 UK Men agree across shops: " + ok, ok.contains("Price list ready (2)"));
        assertFalse("no needless does-not-have question: " + ok, ok.contains("does not have UK 8"));
        assertTrue("UK 8 in 8 UK Men", ShopPage.variantOnPage(shoesB, "UK 8"));
        assertTrue("UK 8 in Men UK 8", ShopPage.variantOnPage(readHtml(SHOP_A, singleHtml("Shoe (Men UK 8)", "999", "InStock")), "UK 8"));
        assertTrue("256 GB in 8 GB RAM, 256 GB",
                ShopPage.variantOnPage(readHtml(SHOP_B, singleHtml("Nova X10 5G (8 GB RAM, 256 GB)", "27,499", "InStock")), "256 GB"));
        assertFalse("UK 8 is not US 8",
                ShopPage.variantOnPage(readHtml(SHOP_B, singleHtml("Shoe (US 8)", "999", "InStock")), "UK 8"));
        assertFalse("UK 8 men and UK 8 women disagree",
                ShopPage.variantOnPage(readHtml(SHOP_B, singleHtml("Shoe (UK 8 women)", "999", "InStock")), "UK 8 men"));
        assertFalse("8 GB is not in 128 GB, 8 MP",
                ShopPage.variantOnPage(readHtml(SHOP_B, singleHtml("Phone (128 GB, 8 MP)", "9,999", "InStock")), "8 GB"));
    }

    @Test
    public void freePageTextNeedsVariantPartsNextToOneAnother() {
        String farApart = "<html><body><div>UK delivery available</div><div>Size 8 shoes in stock</div><div>₹999</div></body></html>";
        assertFalse("UK and 8 far apart do not count",
                ShopPage.variantOnPage(readHtml(SHOP_A, farApart), "UK 8"));
        String together = "<html><body><div>Running Shoe 8 UK Men</div><div>₹999</div></body></html>";
        assertTrue("adjacent parts in any order count",
                ShopPage.variantOnPage(readHtml(SHOP_A, together), "UK 8"));
    }

    @Test
    public void bareUserVariantStillAsksWhenTwoPageVariantsFitAtDifferentPrices() {
        ShopPage.Result ambiguous = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (8 GB RAM, 256 GB)", "27,999",
                "Nova X10 5G (12 GB RAM, 256 GB)", "31,999"));
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w.recordShopPage(ambiguous);
        String refused = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "said", new JSONArray());
        assertTrue("two 256 GB variants at different prices still open: " + refused,
                refused.startsWith("Refused:") && refused.contains("still open") && refused.contains("Call ask now"));

        ShopPage.Result samePrice = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (8 GB RAM, 256 GB)", "27,999",
                "Nova X10 5G (12 GB RAM, 256 GB)", "27,999"));
        SearchWatch wSame = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        wSame.recordShopPage(samePrice);
        String okSame = wSame.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "said", new JSONArray());
        assertTrue("same price needs no question: " + okSame, okSame.contains("Price list ready (1)"));

        ShopPage.Result oneFits = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (8 GB RAM, 256 GB)", "27,999",
                "Nova X10 5G (8 GB RAM, 128 GB)", "24,999"));
        SearchWatch wOne = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        wOne.recordShopPage(oneFits);
        String okOne = wOne.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "said", new JSONArray());
        assertTrue("only one fitting variant needs no question: " + okOne, okOne.contains("Price list ready (1)"));
    }

    @Test
    public void onlyRealSearchAddressesCountAsSearchPages() {
        String html = singleHtml("Nova X10 5G (256 GB)", "27,999", "InStock");
        ShopPage.Result sPath = readHtml("https://www.flipkart.example/product/s/nova-x10", html);
        assertFalse("product URL with /s/ path is not a search page", ShopPage.pageVariants(sPath).isEmpty());
        ShopPage.Result sQuery = readHtml("https://www.flipkart.example/nova-x10/p/1?s=abc", html);
        assertFalse("product URL with ?s= is not a search page", ShopPage.pageVariants(sQuery).isEmpty());
        ShopPage.Result amazonSearch = readHtml("https://www.amazon.example/s?k=nova", html);
        assertTrue("/s?k= is a search page", ShopPage.pageVariants(amazonSearch).isEmpty());
        ShopPage.Result searchPath = readHtml("https://www.flipkart.example/search?q=nova", html);
        assertTrue("/search is a search page", ShopPage.pageVariants(searchPath).isEmpty());
        ShopPage.Result sEnd = readHtml("https://www.shop.example/catalog/s?q=nova", html);
        assertTrue("/s at end of path with a query is a search page", ShopPage.pageVariants(sEnd).isEmpty());
    }
}
