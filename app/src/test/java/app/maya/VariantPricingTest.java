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

/** Variant pricing rule: open choice refused once, wrong-variant contradiction check, shop-lacks rule, ask limits. */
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
    public void acFiveStarWithThreeStarAndSplitLines() {
        String twoStars = "<html><body><h1>CoolBreeze Split AC</h1>"
                + "<div>1.5 Ton Split AC 3 Star — ₹34,990</div>"
                + "<div>1.5 Ton Split AC 5 Star — ₹38,990</div></body></html>";
        ShopPage.Result acPage = readHtml(SHOP_A, twoStars);
        SearchWatch w = new SearchWatch("What is the price of CoolBreeze 1.5 ton 5 star AC?", T0);
        w.recordShopPage(acPage);
        String ok = w.showPrices(new JSONArray().put(item(SHOP_A, "CoolBreeze Split AC", "1.5 ton, 5 star", "₹38,990")),
                "said", new JSONArray());
        assertTrue("5 star AC at its own price accepted: " + ok, ok.contains("Price list ready (1)"));
        assertTrue("row shows variant", w.formatShopAnswer("Prices.").contains("1.5 ton, 5 star"));

        // Opposite 1: 3-star price claimed as 5-star is refused naming the page's label and price.
        SearchWatch wWrongPrice = new SearchWatch("What is the price of CoolBreeze 1.5 ton 5 star AC?", T0);
        wWrongPrice.recordShopPage(acPage);
        String badPrice = wWrongPrice.showPrices(
                new JSONArray().put(item(SHOP_A, "CoolBreeze Split AC", "1.5 ton, 5 star", "₹34,990")),
                "said", new JSONArray());
        assertTrue("3-star price claimed as 5-star refused: " + badPrice, badPrice.startsWith("Refused:"));
        assertTrue("names page label and price: " + badPrice, badPrice.contains("3 Star") && badPrice.contains("34,990"));
        assertFalse("page has 5 star so never says does not have: " + badPrice, badPrice.contains("does not have"));

        // Opposite 2: 3-star claimed when user asked 5-star is refused even after an answer.
        SearchWatch wWrongVar = new SearchWatch("What is the price of CoolBreeze AC?", T0);
        wWrongVar.recordShopPage(acPage);
        wWrongVar.userAnswered("1.5 ton 5 star");
        String badVar = wWrongVar.showPrices(
                new JSONArray().put(item(SHOP_A, "CoolBreeze Split AC", "1.5 ton, 3 star", "₹34,990")),
                "chosen", new JSONArray());
        assertTrue("contradicting user answer refused: " + badVar, badVar.startsWith("Refused:"));

        // Split lines & words between ("1.5 Ton Split AC 5 Star" + price on next line) never refused.
        String splitPage = "<html><body><div>1.5 Ton Split AC 5 Star</div><div>₹38,990</div></body></html>";
        SearchWatch wSplit = new SearchWatch("What is the price of 1.5 ton 5 star AC?", T0);
        wSplit.recordShopPage(readHtml(SHOP_A, splitPage));
        String okSplit = wSplit.showPrices(
                new JSONArray().put(item(SHOP_A, "Split AC", "1.5 ton, 5 star", "₹38,990")),
                "said", new JSONArray());
        assertTrue("split-line 5 star AC accepted: " + okSplit, okSplit.contains("Price list ready (1)"));

        // Split-line 5 star alongside a 3-star priced line: 5 star accepted, 3-star price refused.
        String mixedPage = "<html><body><div>1.5 Ton Split AC 3 Star — ₹34,990</div>"
                + "<div>1.5 Ton Split AC 5 Star</div><div>₹38,990</div></body></html>";
        SearchWatch wMixed = new SearchWatch("What is the price of 1.5 ton 5 star AC?", T0);
        wMixed.recordShopPage(readHtml(SHOP_A, mixedPage));
        assertTrue("split 5 star accepted alongside 3 star line",
                wMixed.showPrices(new JSONArray().put(item(SHOP_A, "Split AC", "1.5 ton, 5 star", "₹38,990")),
                        "said", new JSONArray()).contains("Price list ready (1)"));
        String mixedBad = wMixed.showPrices(new JSONArray().put(item(SHOP_A, "Split AC", "1.5 ton, 5 star", "₹34,990")),
                "said", new JSONArray());
        assertTrue("3-star price still refused: " + mixedBad,
                mixedBad.startsWith("Refused:") && mixedBad.contains("3 Star") && mixedBad.contains("34,990"));
    }

    @Test
    public void shoesUk8MenWordOrderAcrossTwoShopsAndWomensRefused() {
        ShopPage.Result shoesA = readHtml(SHOP_A, singleHtml("Running Shoe (UK 8 men)", "2,999", "InStock"));
        ShopPage.Result shoesB = readHtml(SHOP_B, singleHtml("Running Shoe (8 UK Men)", "2,499", "InStock"));
        SearchWatch w = new SearchWatch("What is the price of Running Shoe UK 8 men?", T0);
        w.recordShopPage(shoesA);
        w.recordShopPage(shoesB);
        String ok = w.showPrices(new JSONArray()
                        .put(item(SHOP_A, "Running Shoe", "UK 8 men", "₹2,999"))
                        .put(item(SHOP_B, "Running Shoe", "8 UK Men", "₹2,499")),
                "said", new JSONArray());
        assertTrue("UK 8 men and 8 UK Men agree across two shops: " + ok, ok.contains("Price list ready (2)"));

        // Bare "size 8 men" also agrees with "UK 8 men", while "US 8 men" contradicts "UK 8 men".
        SearchWatch wSize8 = new SearchWatch("What is the price of Running Shoe size 8 men?", T0);
        wSize8.recordShopPage(shoesA);
        assertTrue("size 8 men accepted",
                wSize8.showPrices(new JSONArray().put(item(SHOP_A, "Running Shoe", "UK 8 men", "₹2,999")),
                        "said", new JSONArray()).contains("Price list ready (1)"));

        SearchWatch wUs8 = new SearchWatch("What is the price of Running Shoe US 8 men?", T0);
        wUs8.recordShopPage(shoesA);
        assertTrue("US 8 contradicts UK 8",
                wUs8.showPrices(new JSONArray().put(item(SHOP_A, "Running Shoe", "UK 8 men", "₹2,999")),
                        "said", new JSONArray()).startsWith("Refused:"));

        // Opposite: women's shoe at Shop B refused naming UK 8 women, without false "does not have".
        ShopPage.Result womens = readHtml(SHOP_B, singleHtml("Running Shoe (UK 8 women)", "2,499", "InStock"));
        SearchWatch wWomenPrice = new SearchWatch("What is the price of Running Shoe UK 8 men?", T0);
        wWomenPrice.recordShopPage(womens);
        String badWomen = wWomenPrice.showPrices(
                new JSONArray().put(item(SHOP_B, "Running Shoe", "UK 8 men", "₹2,499")),
                "said", new JSONArray());
        assertTrue("women's price claimed as men's refused: " + badWomen,
                badWomen.startsWith("Refused:") && badWomen.contains("UK 8 women") && badWomen.contains("2,499"));
        assertFalse("single-variant page never says does not have: " + badWomen, badWomen.contains("does not have"));

        String badWomenClaim = wWomenPrice.showPrices(
                new JSONArray().put(item(SHOP_B, "Running Shoe", "UK 8 women", "₹2,499")),
                "said", new JSONArray());
        assertTrue("women's variant contradicts men's request: " + badWomenClaim, badWomenClaim.startsWith("Refused:"));

        // US 8 / UK 9 page contradicts UK 8.
        ShopPage.Result us8uk9 = readHtml(SHOP_B, singleHtml("Running Shoe (US 8 / UK 9)", "2,499", "InStock"));
        SearchWatch wUk8 = new SearchWatch("What is the price of Running Shoe UK 8?", T0);
        wUk8.recordShopPage(us8uk9);
        assertTrue("US 8 / UK 9 contradicts UK 8",
                wUk8.showPrices(new JSONArray().put(item(SHOP_B, "Running Shoe", "UK 8", "₹2,499")),
                        "said", new JSONArray()).startsWith("Refused:"));
    }

    @Test
    public void phone256GbWithTwoRamPricesAsksOnceThenEachAnswerEndsIt() {
        ShopPage.Result twoRam = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (8 GB RAM, 256 GB)", "27,999",
                "Nova X10 5G (12 GB RAM, 256 GB)", "31,999"));

        // 1. Asks once, then answer "8 GB RAM" ends it; wrong RAM/price still refused.
        SearchWatch w1 = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w1.recordShopPage(twoRam);
        String open1 = w1.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "said", new JSONArray());
        assertTrue("open RAM choice refused once: " + open1,
                open1.startsWith("Refused:") && open1.contains("8 GB RAM, 256 GB") && open1.contains("12 GB RAM, 256 GB")
                        && open1.contains("Call ask now"));
        w1.userAnswered("8 GB RAM");
        String ok1 = w1.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8 GB RAM", "₹27,999")),
                "chosen", new JSONArray());
        assertTrue("answer '8 GB RAM' ends it: " + ok1, ok1.contains("Price list ready (1)"));
        String wrongRam = w1.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "12 GB RAM, 256 GB", "₹31,999")),
                "chosen", new JSONArray());
        assertTrue("wrong RAM after answer still refused: " + wrongRam, wrongRam.startsWith("Refused:"));
        String wrongPrice = w1.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8 GB RAM", "₹31,999")),
                "chosen", new JSONArray());
        assertTrue("12 GB price claimed as 8 GB still refused: " + wrongPrice,
                wrongPrice.startsWith("Refused:") && wrongPrice.contains("12 GB RAM, 256 GB") && wrongPrice.contains("31,999"));

        // 2. Answer "8 GB RAM, 256 GB" ends it.
        SearchWatch w2 = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w2.recordShopPage(twoRam);
        assertTrue(w2.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8 GB RAM, 256 GB", "₹27,999")),
                "said", new JSONArray()).startsWith("Refused:"));
        w2.userAnswered("8 GB RAM, 256 GB");
        String ok2 = w2.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8 GB RAM, 256 GB", "₹27,999")),
                "chosen", new JSONArray());
        assertTrue("answer '8 GB RAM, 256 GB' ends it: " + ok2, ok2.contains("Price list ready (1)"));

        // 3. Answer "Any" ends it.
        SearchWatch w3 = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w3.recordShopPage(twoRam);
        assertTrue(w3.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "said", new JSONArray()).startsWith("Refused:"));
        w3.userAnswered("Any");
        String ok3 = w3.showPrices(new JSONArray()
                        .put(item(SHOP_A, "Nova X10 5G", "8 GB RAM, 256 GB", "₹27,999"))
                        .put(item(SHOP_A, "Nova X10 5G", "12 GB RAM, 256 GB", "₹31,999")),
                "any", new JSONArray());
        assertTrue("answer 'Any' ends it: " + ok3, ok3.contains("Price list ready (2)"));

        // Opposites: same price needs no question; only one fitting variant needs no question.
        ShopPage.Result samePrice = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (8 GB RAM, 256 GB)", "27,999",
                "Nova X10 5G (12 GB RAM, 256 GB)", "27,999"));
        SearchWatch wSame = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        wSame.recordShopPage(samePrice);
        assertTrue("same price needs no question",
                wSame.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                        "said", new JSONArray()).contains("Price list ready (1)"));

        ShopPage.Result oneFits = readHtml(SHOP_A, groupPage(
                "Nova X10 5G (8 GB RAM, 128 GB)", "24,999",
                "Nova X10 5G (8 GB RAM, 256 GB)", "27,999"));
        SearchWatch wOne = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        wOne.recordShopPage(oneFits);
        assertTrue("only one fitting variant needs no question",
                wOne.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8 GB RAM, 256 GB", "₹27,999")),
                        "said", new JSONArray()).contains("Price list ready (1)"));
    }

    @Test
    public void slashStorageEightAgainstTwelve256Gb() {
        ShopPage.Result slashPage = readHtml(SHOP_A, "<html><body><h1>Nova X10 5G</h1>"
                + "<div>Nova X10 5G 8/256 GB — ₹27,999</div>"
                + "<div>Nova X10 5G 12/256 GB — ₹31,999</div></body></html>");

        // User asks 256 GB -> open choice asks once -> "8 GB RAM" accepts 8/256 GB, refuses 12/256 GB.
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w.recordShopPage(slashPage);
        String open = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8/256 GB", "₹27,999")),
                "said", new JSONArray());
        assertTrue("slash variants open once: " + open,
                open.startsWith("Refused:") && open.contains("8/256 GB") && open.contains("12/256 GB"));
        w.userAnswered("8 GB RAM");
        assertTrue("8/256 GB accepted after 8 GB RAM answer",
                w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8/256 GB", "₹27,999")),
                        "chosen", new JSONArray()).contains("Price list ready (1)"));
        assertTrue("12/256 GB refused after 8 GB RAM answer",
                w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "12/256 GB", "₹31,999")),
                        "chosen", new JSONArray()).startsWith("Refused:"));

        // Direct "8/256 GB" request accepts 8/256 GB and refuses 12/256 GB price or label.
        SearchWatch wDirect = new SearchWatch("What is the price of Nova X10 5G 8/256 GB?", T0);
        wDirect.recordShopPage(slashPage);
        assertTrue("8/256 GB accepted directly",
                wDirect.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8/256 GB", "₹27,999")),
                        "said", new JSONArray()).contains("Price list ready (1)"));
        String badSlash = wDirect.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "8/256 GB", "₹31,999")),
                "said", new JSONArray());
        assertTrue("12/256 GB price refused for 8/256 GB: " + badSlash,
                badSlash.startsWith("Refused:") && badSlash.contains("12/256 GB") && badSlash.contains("31,999"));
    }

    @Test
    public void wifiAgainstCellular() {
        ShopPage.Result tabPage = readHtml(SHOP_A, groupPage(
                "Nova Pad (256 GB, Wi-Fi)", "45,000",
                "Nova Pad (256 GB, Wi-Fi + Cellular)", "55,000"));

        // User asks 256 GB -> open choice asks once -> answering Wi-Fi accepts Wi-Fi and refuses Cellular.
        SearchWatch w = new SearchWatch("What is the price of Nova Pad 256 GB?", T0);
        w.recordShopPage(tabPage);
        String open = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova Pad", "256 GB, Wi-Fi", "₹45,000")),
                "said", new JSONArray());
        assertTrue("Wi-Fi vs Cellular asks once: " + open,
                open.startsWith("Refused:") && open.contains("Wi-Fi") && open.contains("Cellular"));
        w.userAnswered("Wi-Fi");
        assertTrue("Wi-Fi accepted after answer",
                w.showPrices(new JSONArray().put(item(SHOP_A, "Nova Pad", "256 GB, Wi-Fi", "₹45,000")),
                        "chosen", new JSONArray()).contains("Price list ready (1)"));
        String badCell = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova Pad", "256 GB, Cellular", "₹55,000")),
                "chosen", new JSONArray());
        assertTrue("Cellular refused after Wi-Fi answer: " + badCell, badCell.startsWith("Refused:"));
        String badCellPrice = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova Pad", "256 GB, Wi-Fi", "₹55,000")),
                "chosen", new JSONArray());
        assertTrue("Cellular price claimed as Wi-Fi refused: " + badCellPrice,
                badCellPrice.startsWith("Refused:") && badCellPrice.contains("Cellular") && badCellPrice.contains("55,000"));

        // Plain-line Wi-Fi vs Cellular: direct Wi-Fi request accepts Wi-Fi and refuses Cellular.
        ShopPage.Result plainTab = readHtml(SHOP_B, "<html><body>"
                + "<div>Nova Pad 256 GB Wi-Fi — ₹45,000</div>"
                + "<div>Nova Pad 256 GB Cellular — ₹55,000</div></body></html>");
        SearchWatch wDirect = new SearchWatch("What is the price of Nova Pad 256 GB Wi-Fi?", T0);
        wDirect.recordShopPage(plainTab);
        assertTrue("plain Wi-Fi accepted directly",
                wDirect.showPrices(new JSONArray().put(item(SHOP_B, "Nova Pad", "256 GB, Wi-Fi", "₹45,000")),
                        "said", new JSONArray()).contains("Price list ready (1)"));
        assertTrue("plain Cellular price refused for Wi-Fi",
                wDirect.showPrices(new JSONArray().put(item(SHOP_B, "Nova Pad", "256 GB, Wi-Fi", "₹55,000")),
                        "said", new JSONArray()).startsWith("Refused:"));
    }

    @Test
    public void riceWithPerUnitAndNoiseLinesSkipped() {
        String riceHtml = "<html><body><h1>Basmati Rice</h1>"
                + "<div>Basmati Rice 5 kg ₹600</div>"
                + "<div>Basmati Rice / 100 g ₹12</div>"
                + "<div>Basmati Rice per kg ₹120</div>"
                + "<div>Basmati Rice 2 kg ₹250 delivery charge</div>"
                + "<div>Basmati Rice 3 kg ₹350 add-on</div>"
                + "<div>Similar product Basmati Rice 10 kg ₹900</div>"
                + "<div>Sponsored Basmati Rice 20 kg ₹1500</div>"
                + "<div>Recommended Basmati Rice 30 kg ₹2000</div>"
                + ldProduct("Basmati Rice", "600", "InStock") + "</body></html>";
        ShopPage.Result rice = readHtml(SHOP_A, riceHtml);
        assertEquals("only the real 5 kg pack extracted", 1, ShopPage.pageVariants(rice).size());
        assertEquals("5 kg", ShopPage.pageVariants(rice).get(0).label);

        SearchWatch w = new SearchWatch("What is the price of Basmati Rice 5 kg?", T0);
        w.recordShopPage(rice);
        assertTrue("rice 5 kg accepted",
                w.showPrices(new JSONArray().put(item(SHOP_A, "Basmati Rice", "5 kg", "₹600")),
                        "said", new JSONArray()).contains("Price list ready (1)"));

        // Opposite: claiming 10 kg for the 5 kg price is refused naming 5 kg.
        SearchWatch wBad = new SearchWatch("What is the price of Basmati Rice 10 kg?", T0);
        wBad.recordShopPage(rice);
        String bad = wBad.showPrices(new JSONArray().put(item(SHOP_A, "Basmati Rice", "10 kg", "₹600")),
                "said", new JSONArray());
        assertTrue("wrong weight refused naming 5 kg: " + bad,
                bad.startsWith("Refused:") && bad.contains("5 kg") && bad.contains("600"));
    }

    @Test
    public void bookAcceptedSingleAndMultiVariantRefusedSingle() {
        ShopPage.Result book = readHtml(SHOP_A, singleHtml("The Example Book", "499", "InStock"));
        SearchWatch wBook = new SearchWatch("What is the price of The Example Book?", T0);
        wBook.recordShopPage(book);
        String ok = wBook.showPrices(new JSONArray().put(item(SHOP_A, "The Example Book", "", "₹499")),
                "single", new JSONArray());
        assertTrue("book accepted without question: " + ok, ok.contains("Price list ready (1)"));
        assertFalse("book row has no extra variant parens", wBook.formatShopAnswer("Prices.").contains("The Example Book ("));

        // Opposite: multi-variant page refuses single and lists real options including OutOfStock.
        ShopPage.Result multi = readHtml(SHOP_A, multiPhonePage());
        SearchWatch wMulti = new SearchWatch("What is the price of Nova X10 5G?", T0);
        wMulti.recordShopPage(multi);
        String refused = wMulti.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹24,999")),
                "single", new JSONArray());
        assertTrue("multi-variant page refused under single: " + refused,
                refused.startsWith("Refused:") && refused.contains("128 GB") && refused.contains("256 GB")
                        && refused.contains("512 GB") && refused.contains("OutOfStock") && refused.contains("Call ask now"));
    }

    @Test
    public void tShirtLAgainstXl() {
        ShopPage.Result shirt = readHtml(SHOP_A, "<html><body><h1>Cotton T-Shirt</h1>"
                + "<div>Cotton T-Shirt L — ₹599</div>"
                + "<div>Cotton T-Shirt XL — ₹699</div></body></html>");
        SearchWatch w = new SearchWatch("What is the price of Cotton T-Shirt L?", T0);
        w.recordShopPage(shirt);
        assertTrue("T-shirt L accepted at ₹599",
                w.showPrices(new JSONArray().put(item(SHOP_A, "Cotton T-Shirt", "L", "₹599")),
                        "said", new JSONArray()).contains("Price list ready (1)"));

        // Opposites: XL price claimed as L, and XL variant claimed for L request.
        String badPrice = w.showPrices(new JSONArray().put(item(SHOP_A, "Cotton T-Shirt", "L", "₹699")),
                "said", new JSONArray());
        assertTrue("XL price claimed as L refused: " + badPrice,
                badPrice.startsWith("Refused:") && badPrice.contains("XL") && badPrice.contains("699"));
        assertTrue("XL variant contradicts L request",
                w.showPrices(new JSONArray().put(item(SHOP_A, "Cotton T-Shirt", "XL", "₹699")),
                        "said", new JSONArray()).startsWith("Refused:"));

        // No size asked -> asks once with L and XL.
        SearchWatch wOpen = new SearchWatch("What is the price of Cotton T-Shirt?", T0);
        wOpen.recordShopPage(shirt);
        String open = wOpen.showPrices(new JSONArray().put(item(SHOP_A, "Cotton T-Shirt", "L", "₹599")),
                "said", new JSONArray());
        assertTrue("open T-shirt size asks once: " + open,
                open.startsWith("Refused:") && open.contains("L") && open.contains("XL"));
        wOpen.userAnswered("L");
        assertTrue("L accepted after answer",
                wOpen.showPrices(new JSONArray().put(item(SHOP_A, "Cotton T-Shirt", "L", "₹599")),
                        "chosen", new JSONArray()).contains("Price list ready (1)"));
    }

    @Test
    public void tv55Against65() {
        ShopPage.Result tv = readHtml(SHOP_A, groupPage(
                "Smart TV (55 inch)", "45,000",
                "Smart TV (65 inch)", "65,000"));
        SearchWatch w = new SearchWatch("What is the price of Smart TV 55 inch?", T0);
        w.recordShopPage(tv);
        assertTrue("TV 55 inch accepted at ₹45,000",
                w.showPrices(new JSONArray().put(item(SHOP_A, "Smart TV", "55 inch", "₹45,000")),
                        "said", new JSONArray()).contains("Price list ready (1)"));

        // Opposites: 65 inch price claimed as 55 inch, and 65 inch claimed for 55 inch request.
        String badPrice = w.showPrices(new JSONArray().put(item(SHOP_A, "Smart TV", "55 inch", "₹65,000")),
                "said", new JSONArray());
        assertTrue("65 inch price refused for 55 inch: " + badPrice,
                badPrice.startsWith("Refused:") && badPrice.contains("65 inch") && badPrice.contains("65,000"));
        assertTrue("65 inch contradicts 55 inch request",
                w.showPrices(new JSONArray().put(item(SHOP_A, "Smart TV", "65 inch", "₹65,000")),
                        "said", new JSONArray()).startsWith("Refused:"));

        // No size asked -> asks once.
        SearchWatch wOpen = new SearchWatch("What is the price of Smart TV?", T0);
        wOpen.recordShopPage(tv);
        assertTrue("open TV size asks once",
                wOpen.showPrices(new JSONArray().put(item(SHOP_A, "Smart TV", "55 inch", "₹45,000")),
                        "said", new JSONArray()).startsWith("Refused:"));
    }

    @Test
    public void oneShopLackingVariantSaysDoesNotHaveOnlyWithTwoOrMoreVariants() {
        ShopPage.Result has256 = readHtml(SHOP_A, phonePage("256 GB", "27,999", "InStock"));
        ShopPage.Result lacks256List = readHtml(SHOP_B, groupPage(
                "Nova X10 5G (128 GB)", "24,999",
                "Nova X10 5G (512 GB)", "32,999"));
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w.recordShopPage(has256);
        w.recordShopPage(lacks256List);
        String partial = w.showPrices(new JSONArray()
                        .put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"))
                        .put(item(SHOP_B, "Nova X10 5G", "256 GB", "₹32,999")),
                "said", new JSONArray());
        assertTrue("Shop A accepted while lacking Shop B is refused: " + partial,
                partial.contains("Price list ready (1)") && partial.contains("Amazon does not have 256 GB"));

        // Opposite 1: Shop B only has 1 variant (512 GB) -> refused naming 512 GB, NEVER says "does not have".
        ShopPage.Result only512 = readHtml(SHOP_B, phonePage("512 GB", "32,999", "InStock"));
        SearchWatch wSingle = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        wSingle.recordShopPage(only512);
        String badSingle = wSingle.showPrices(new JSONArray().put(item(SHOP_B, "Nova X10 5G", "256 GB", "₹32,999")),
                "said", new JSONArray());
        assertTrue("wrong variant refused naming 512 GB: " + badSingle,
                badSingle.startsWith("Refused:") && badSingle.contains("512 GB") && badSingle.contains("32,999"));
        assertFalse("single-variant page never says does not have: " + badSingle, badSingle.contains("does not have"));

        // Opposite 2: Shop B has both 256 GB and 512 GB; claiming 256 GB at 512 GB price never says "does not have".
        ShopPage.Result hasBoth = readHtml(SHOP_B, groupPage(
                "Nova X10 5G (256 GB)", "27,999",
                "Nova X10 5G (512 GB)", "32,999"));
        SearchWatch wBoth = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        wBoth.recordShopPage(hasBoth);
        String badBoth = wBoth.showPrices(new JSONArray().put(item(SHOP_B, "Nova X10 5G", "256 GB", "₹32,999")),
                "said", new JSONArray());
        assertTrue("wrong price refused naming 512 GB: " + badBoth,
                badBoth.startsWith("Refused:") && badBoth.contains("512 GB"));
        assertFalse("page has 256 GB so never says does not have: " + badBoth, badBoth.contains("does not have"));
    }

    @Test
    public void unlistedPageHasNoRefusalUnlessVariantContradictsUser() {
        ShopPage.Result unlisted = readHtml(SHOP_A,
                "<html><body><h1>Nova X10 5G</h1><div>256 GB</div><div>Price: ₹27,999</div></body></html>");
        assertTrue("unlisted page has empty pageVariants", ShopPage.pageVariants(unlisted).isEmpty());

        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G 256 GB?", T0);
        w.recordShopPage(unlisted);
        String ok = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                "said", new JSONArray());
        assertTrue("unlisted page accepted with no refusal: " + ok, ok.contains("Price list ready (1)"));

        // Opposite: claiming 128 GB when user asked 256 GB is still refused.
        String bad = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹27,999")),
                "said", new JSONArray());
        assertTrue("contradicting user still refused on unlisted page: " + bad, bad.startsWith("Refused:"));
    }

    @Test
    public void openChoiceRefusedOnceOnlyWhileWrongVariantStaysOnInForceMode() {
        ShopPage.Result multi = readHtml(SHOP_A, multiPhonePage());
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G?", T0);
        w.recordShopPage(multi);
        String first = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹24,999")),
                "said", new JSONArray());
        assertTrue("first open-choice call refused once: " + first, first.startsWith("Refused:"));

        // Wrong variant in force mode is STILL refused.
        String badInForce = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹24,999")),
                "said", new JSONArray());
        assertTrue("wrong variant stays refused in force mode: " + badInForce,
                badInForce.startsWith("Refused:") && badInForce.contains("128 GB") && badInForce.contains("24,999"));

        // Valid variant in force mode succeeds with no deadlock and row names the variant.
        String second = w.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "128 GB", "₹24,999")),
                "said", new JSONArray());
        assertTrue("second call not refused for open choice: " + second, second.contains("Price list ready (1)"));
        assertTrue("row names the variant", w.formatShopAnswer("Prices.").contains("Nova X10 5G (128 GB)"));
    }

    @Test
    public void anyRequiresClearVariantWordsOrAnswerOrSkipAndGroupsRows() {
        ShopPage.Result a = readHtml(SHOP_A, phonePage("256 GB", "27,999", "InStock"));
        ShopPage.Result b = readHtml(SHOP_B, phonePage("128 GB", "24,999", "InStock"));
        JSONArray one = new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"));

        for (String req : new String[]{
                "Find Nova X10 5G price any size",
                "Find Nova X10 5G price any storage",
                "Find Nova X10 5G price any RAM",
                "Find Nova X10 5G price any colour",
                "Show me all variants for Nova X10 5G",
                "Find Nova X10 5G price show all",
                "Find Nova X10 5G price doesn't matter"}) {
            SearchWatch w = new SearchWatch(req, T0);
            w.recordShopPage(a);
            w.recordShopPage(b);
            String ok = w.showPrices(new JSONArray()
                            .put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999"))
                            .put(item(SHOP_B, "Nova X10 5G", "128 GB", "₹24,999")),
                    "any", new JSONArray());
            assertTrue("clear any accepted: " + req + " -> " + ok, ok.contains("Price list ready (2)"));
            String rows = w.formatShopAnswer("Prices.");
            assertTrue("any groups by variant", rows.indexOf("27,999") < rows.indexOf("24,999"));
        }

        for (String req : new String[]{"Find Nova X10 5G price any offers", "Compare all shops for Nova X10 5G price"}) {
            SearchWatch w = new SearchWatch(req, T0);
            w.recordShopPage(a);
            assertTrue("non-variant any/all refused: " + req,
                    w.showPrices(one, "any", new JSONArray()).startsWith("Refused:"));
        }

        for (String ans : new String[]{"Any", "All", "Show all"}) {
            SearchWatch w = new SearchWatch("Find Nova X10 5G price", T0);
            w.recordShopPage(a);
            w.userAnswered(ans);
            assertTrue("bare answer " + ans + " accepted",
                    w.showPrices(one, "any", new JSONArray()).contains("Price list ready (1)"));
        }

        SearchWatch skipped = new SearchWatch("Find Nova X10 5G price", T0);
        skipped.recordShopPage(a);
        skipped.userSkipped();
        assertTrue("skipped allows any", skipped.showPrices(one, "any", new JSONArray()).contains("Price list ready (1)"));

        SearchWatch noteOnly = new SearchWatch("Find Nova X10 5G price", T0);
        noteOnly.recordShopPage(a);
        noteOnly.userSaid("Any");
        assertTrue("bare Any note is not a clear any request",
                noteOnly.showPrices(one, "any", new JSONArray()).startsWith("Refused:"));
    }

    @Test
    public void chosenNeedsAnAnswerAndSearchPagesGiveNoVariantsIncludingSlashS() {
        ShopPage.Result multi = readHtml(SHOP_A, multiPhonePage());
        SearchWatch notAsked = new SearchWatch("What is the price of Nova X10 5G?", T0);
        notAsked.recordShopPage(multi);
        assertTrue("chosen without answer refused",
                notAsked.showPrices(new JSONArray().put(item(SHOP_A, "Nova X10 5G", "256 GB", "₹27,999")),
                        "chosen", new JSONArray()).contains("no question was answered"));

        String html = singleHtml("Nova X10 5G (256 GB)", "27,999", "InStock");
        assertFalse("/product/s/ is not a search page",
                ShopPage.pageVariants(readHtml("https://www.flipkart.example/product/s/nova-x10", html)).isEmpty());
        assertFalse("?s= is not a search page",
                ShopPage.pageVariants(readHtml("https://www.flipkart.example/nova-x10/p/1?s=abc", html)).isEmpty());
        assertTrue("/s?k= is a search page",
                ShopPage.pageVariants(readHtml("https://www.amazon.example/s?k=nova", html)).isEmpty());
        assertTrue("/s/?k= is a search page",
                ShopPage.pageVariants(readHtml("https://www.amazon.example/s/?k=nova", html)).isEmpty());
        assertTrue("/search is a search page",
                ShopPage.pageVariants(readHtml("https://www.flipkart.example/search?q=nova", html)).isEmpty());
        assertTrue("heading 'Search results for' is a search page",
                ShopPage.pageVariants(readHtml(SHOP_A, "<html><body><h1>Search results for rice</h1><div>Rice 5 kg ₹600</div></body></html>")).isEmpty());
    }

    @Test
    public void contradictsSharedFunctionCoversAllKindsAndEdgeCases() {
        assertTrue(ShopPage.contradicts("1.5 ton 3 star", "1.5 ton 5 star"));
        assertFalse(ShopPage.contradicts("1.5 ton 5 star", "1.5 Ton Split AC 5 Star"));
        assertTrue(ShopPage.contradicts("8 gb", "128 gb"));
        assertTrue(ShopPage.contradicts("8 gb", "128 gb, 8 mp"));
        assertFalse(ShopPage.contradicts("UK 8", "8 UK Men"));
        assertTrue(ShopPage.contradicts("UK 8 women", "UK 8 men"));
        assertTrue(ShopPage.contradicts("UK 8", "US 8 / UK 9"));
        assertFalse(ShopPage.contradicts("256 GB", "8 GB RAM, 256 GB"));
        assertTrue(ShopPage.contradicts("8/256 GB", "12/256 GB"));
        assertFalse(ShopPage.contradicts("8 GB RAM", "8/256 GB"));
        assertTrue(ShopPage.contradicts("Wi-Fi", "Cellular"));
        assertTrue(ShopPage.contradicts("Wi-Fi", "Wi-Fi + Cellular"));
        assertTrue(ShopPage.contradicts("L", "XL"));
        assertFalse(ShopPage.contradicts("XXL", "2XL"));
        assertTrue(ShopPage.contradicts("55 inch", "65 inch"));
        assertFalse(ShopPage.contradicts("1 kg", "1000 g"));
        assertTrue(ShopPage.contradicts("500 g", "1 kg"));
        assertFalse(ShopPage.contradicts("1 L", "1000 ml"));
        assertTrue(ShopPage.contradicts("Pack of 2", "Pack of 6"));
        assertTrue(ShopPage.contradicts("1 TB", "256 GB"));
        assertFalse("5G is not 5 grams", ShopPage.contradicts("Nova X10 5G", "5 kg"));
    }

    @Test
    public void askLimitJsonLdCapacityAndChatHubAskPrefixesKept() throws Exception {
        SearchWatch w = new SearchWatch("What is the price of Nova X10 5G?", T0);
        assertNull(w.claimPreSearchAsk(false));
        assertNull(w.claimPreSearchAsk(false));
        assertNull(w.claimPreSearchAsk(false));
        assertNotNull("fourth shopping question refused", w.claimPreSearchAsk(false));
        assertNull("hands-on questions never counted", w.claimPreSearchAsk(true));

        StringBuilder vars = new StringBuilder();
        for (int i = 1; i <= 8; i++) {
            if (i > 1) vars.append(',');
            vars.append("{\"@type\":\"Product\",\"name\":\"Nova X10 5G (").append(i).append("00 GB)\",")
                    .append("\"offers\":{\"@type\":\"Offer\",\"price\":\"").append(10000 + i * 1000)
                    .append("\",\"priceCurrency\":\"INR\",\"availability\":\"https://schema.org/InStock\"}}");
        }
        ShopPage.Result r = readHtml(SHOP_A, "<html><body><h1>Nova X10 5G</h1>"
                + "<script type=\"application/ld+json\">{\"@context\":\"https://schema.org\",\"@type\":\"ProductGroup\","
                + "\"name\":\"Nova X10 5G\",\"hasVariant\":[" + vars + "]}</script></body></html>");
        assertEquals(8, ShopPage.pageVariants(r).size());

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("a.startsWith(\"Nothing was asked:\") || a.startsWith(\"NO ANSWER: Refused:\")"));
        assertTrue(hub.contains("else if (a.startsWith(\"NO ANSWER\")) w.userSkipped();"));
    }
}
