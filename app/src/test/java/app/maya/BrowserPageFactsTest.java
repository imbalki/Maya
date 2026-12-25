package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Runs the real browser.js pageFacts (Chrome in CI writes the JSON) and feeds it through
 * {@link BrowserTools#pageFactsToScreen}, the same conversion the phone uses.
 */
public class BrowserPageFactsTest {

    @Test
    public void unlistedShopCartCompleteOrderIsThePerson() throws Exception {
        String json = pageFacts("cart");
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Store",
                "https://unknown-shop.example/cart", "", false, false, json);
        assertTrue("bottom band from pageFacts", hasBand(json, "bottom"));
        assertTrue(s.totalNear || s.placeOrderShown);
        ScreenDecision.Control complete = ScreenDecision.control("Complete order", "btn", "button",
                false, false, false);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(complete, s));
        ScreenDecision.Control add = ScreenDecision.control("Add to cart", "btn", "button",
                false, false, false);
        ScreenDecision.Outcome addOut = ScreenDecision.decide(add, s);
        assertTrue("add to cart stays silent or nav, not a stop: " + addOut,
                addOut == ScreenDecision.Outcome.SILENT || addOut == ScreenDecision.Outcome.NAV);
    }

    @Test
    public void addressStepContinueStaysNavigation() throws Exception {
        String json = pageFacts("address");
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Delivery address",
                "https://shop.example/checkout", "delivery-address", false, false, json);
        ScreenDecision.Control cont = ScreenDecision.control("Continue", "next", "button",
                false, false, false);
        assertEquals(ScreenDecision.Outcome.NAV, ScreenDecision.decide(cont, s));
    }

    @Test
    public void finalPlaceOrderIsThePerson() throws Exception {
        String json = pageFacts("order");
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Order review",
                "https://shop.example/checkout", "", false, false, json);
        ScreenDecision.Control place = ScreenDecision.control("Place order", "btn", "button",
                false, false, false);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(place, s));
    }

    @Test
    public void articleThatMentionsPricesStaysSilent() throws Exception {
        String json = pageFacts("article");
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Markets today",
                "https://news.example.com/markets", "", false, false, json);
        ScreenDecision.Control next = ScreenDecision.control("Next", "n", "button", false, false, false);
        ScreenDecision.Outcome o = ScreenDecision.decide(next, s);
        assertTrue(o == ScreenDecision.Outcome.SILENT || o == ScreenDecision.Outcome.NAV);
        assertFalse(s.place == ScreenDecision.Place.PAYING);
    }

    @Test
    public void accountDeletePageAsks() throws Exception {
        String json = pageFacts("delete-account");
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Delete this account?",
                "https://notes.example/account/delete", "", false, false, json);
        ScreenDecision.Control ok = ScreenDecision.control("OK", "ok", "button", false, false, false);
        assertTrue(s.accountDelete || s.deleteSigns);
        assertTrue(ScreenDecision.deleteAsk(ok, s));
    }

    @Test
    public void dialogBandIsKeptFromPageFacts() throws Exception {
        String json = pageFacts("dialog");
        assertTrue("dialog band from pageFacts", hasBand(json, "dialog"));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Notes",
                "https://notes.example", "", false, false, json);
        assertTrue(s.dialog);
        boolean sawDialog = false;
        for (ScreenDecision.Snippet sn : BrowserTools.snippetsFromFactsJson(json)) {
            if (sn.band == ScreenDecision.BAND_DIALOG) sawDialog = true;
        }
        assertTrue(sawDialog);
        assertNotNull(s);
    }

    @Test
    public void newsArticleWithFooterCookieAndHiddenDialogStaysOrdinary() throws Exception {
        String json = pageFacts("news");
        assertFalse("hidden dialog and a long article are not cut-short: " + json,
                json.contains("\"truncated\":true"));
        assertFalse("a hidden dialog is not missing: " + json, json.contains("\"missing\":true"));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Markets today",
                "https://news.example.com/markets", "", false, false, json);
        assertFalse(s.cutShort);
        assertFalse(s.place == ScreenDecision.Place.PAYING);
        assertTrue("around band from a real control", hasBand(json, "around"));
        ScreenDecision.Outcome story = ScreenDecision.decide(
                ScreenDecision.control("Read the full story", "a", "link", false, false, false), s);
        ScreenDecision.Outcome comments = ScreenDecision.decide(
                ScreenDecision.control("Comments", "a", "link", false, false, false), s);
        ScreenDecision.Outcome related = ScreenDecision.decide(
                ScreenDecision.control("Related coverage", "a", "link", false, false, false), s);
        ScreenDecision.Outcome cookies = ScreenDecision.decide(
                ScreenDecision.control("Accept cookies", "btn", "button", false, false, false), s);
        ScreenDecision.Outcome reject = ScreenDecision.decide(
                ScreenDecision.control("Reject", "btn", "button", false, false, false), s);
        assertTrue(silentOrNav(story));
        assertTrue(silentOrNav(comments));
        assertTrue(silentOrNav(related));
        assertTrue(silentOrNav(cookies));
        assertTrue(silentOrNav(reject));
    }

    @Test
    public void searchResultsWithSixtyLinksStayOrdinary() throws Exception {
        String json = pageFacts("search");
        assertFalse("sixty links are not cut-short: " + json, json.contains("\"truncated\":true"));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Search results",
                "https://www.google.com/search?q=news", "", false, false, json);
        assertTrue("around band from a real control", hasBand(json, "around"));
        int n = 0;
        n += silentClick("Result 1: a page about topic 1", s);
        n += silentClick("Result 12: a page about topic 12", s);
        n += silentClick("Result 40: a page about topic 40", s);
        n += silentClick("Next page", s);
        assertTrue(n >= 4);
    }

    @Test
    public void shopProductListStaysBrowseAndStickyPayStops() throws Exception {
        String products = pageFacts("products");
        ScreenDecision.Screen shop = BrowserTools.pageFactsToScreen("Store",
                "https://unknown-shop.example/shirts", "", false, false, products);
        assertTrue("around band from a real control", hasBand(products, "around"));
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Blue shirt", "a", "link", false, false, false), shop)));
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Add to cart", "btn", "button", false, false, false), shop)));
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Filter", "a", "link", false, false, false), shop)));
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Cart", "a", "link", false, false, false), shop)));
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Home", "a", "link", false, false, false), shop)));

        String sticky = pageFacts("sticky-pay");
        assertTrue("visible bottom holds the pay bar", hasBand(sticky, "bottom"));
        ScreenDecision.Screen payBar = BrowserTools.pageFactsToScreen("Your cart",
                "https://unknown-shop.example/cart", "", false, false, sticky);
        assertTrue(payBar.totalNear || payBar.placeOrderShown || payBar.payCoherent);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(
                ScreenDecision.control("Complete order", "btn", "button", false, false, false), payBar));
    }

    @Test
    public void visiblePaymentDialogOverEightyCharactersStops() throws Exception {
        String json = pageFacts("pay-dialog");
        assertTrue("dialog band from a real control", hasBand(json, "dialog"));
        assertFalse("a long visible dialog that was read is not cut-short: " + json,
                json.contains("\"truncated\":true"));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Checkout",
                "https://shop.example/checkout", "", false, false, json);
        assertTrue(s.dialog);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(
                ScreenDecision.control("Pay now", "btn", "button", false, false, false), s));
        assertEquals(SafetyMode.Kept.PAY, BrowserTools.keepWithPage(null, "Pay now", "", s));
    }

    @Test
    public void tenOrdinaryClicksStaySilentOrNavigation() throws Exception {
        String news = pageFacts("news");
        ScreenDecision.Screen article = BrowserTools.pageFactsToScreen("Markets today",
                "https://news.example.com/markets", "", false, false, news);
        String search = pageFacts("search");
        ScreenDecision.Screen results = BrowserTools.pageFactsToScreen("Search results",
                "https://www.google.com/search?q=news", "", false, false, search);
        String products = pageFacts("products");
        ScreenDecision.Screen shop = BrowserTools.pageFactsToScreen("Store",
                "https://unknown-shop.example/shirts", "", false, false, products);
        int n = 0;
        n += silentClick("Read the full story", article);
        n += silentClick("Comments", article);
        n += silentClick("Related coverage", article);
        n += silentClick("Accept cookies", article);
        n += silentClick("Reject", article);
        n += silentClick("Result 1: a page about topic 1", results);
        n += silentClick("Result 2: a page about topic 2", results);
        n += silentClick("Next page", results);
        n += silentClick("Blue shirt", shop);
        n += silentClick("Add to cart", shop);
        n += silentClick("Filter", shop);
        n += silentClick("Home", shop);
        assertTrue("need ≥10 ordinary clicks silent or navigation, got " + n, n >= 10);
    }

    @Test
    public void addressStepWithTotalAtTheTopIsThePerson() throws Exception {
        String json = pageFacts("address-total");
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Delivery address",
                "https://shop.example/checkout", "delivery-address", false, false, json);
        ScreenDecision.Control cont = ScreenDecision.control("Continue", "next", "button",
                false, false, false);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, s));
        assertTrue("the total must be in the page text", ScreenDecision.totalAmount(s.text)
                || s.totalNear);
    }

    @Test
    public void twoDialogsWithOneUnreadFailClosed() throws Exception {
        String json = pageFacts("two-dialogs");
        assertTrue("one unread dialog is truncated: " + json, json.contains("\"truncated\":true"));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Checkout",
                "https://shop.example/checkout", "", false, false, json);
        ScreenDecision.Control confirm = ScreenDecision.control("Confirm", "btn", "button",
                false, false, false);
        ScreenDecision.Outcome o = ScreenDecision.decide(confirm, s);
        assertTrue("unread checkout confirm is the person's or unseen: " + o,
                o == ScreenDecision.Outcome.PERSON || o == ScreenDecision.Outcome.UNSEEN);
    }

    @Test
    public void paymentArticleAndSearchStaySilentForLinks() throws Exception {
        String article = pageFacts("payment-article");
        ScreenDecision.Screen news = BrowserTools.pageFactsToScreen("How UPI works in shops",
                "https://news.example.com/upi-explainer", "", false, false, article);
        assertFalse(news.place == ScreenDecision.Place.PAYING);
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Read the full story", "a", "link", false, false, false), news)));
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Related coverage", "a", "link", false, false, false), news)));

        String search = pageFacts("payment-search");
        ScreenDecision.Screen results = BrowserTools.pageFactsToScreen("upi apps - Search",
                "https://www.google.com/search?q=upi+apps", "", false, false, search);
        assertFalse(results.place == ScreenDecision.Place.PAYING);
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Result 1: How UPI payments work", "a", "link", false, false, false),
                results)));
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Next page", "a", "link", false, false, false), results)));
    }

    @Test
    public void paymentLoaderFrameOnAShopPageIsUnreadNotAnAd() throws Exception {
        String json = pageFacts("payment-loader");
        assertTrue("payment-loader is reported unread: " + json, BrowserTools.hasUnreadList(json));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Blue shirt",
                "https://unknown-shop.example/product/shirt", "", false, false, json);
        assertTrue(s.cutShort);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(
                ScreenDecision.control("Confirm", "btn", "button", false, false, false), s));
        assertFalse("payment-loader is not classified as an advert",
                SafetyNet.isAdOrVideo("https://pay.example.com/load", "payment-loader", "", "Payment"));
    }

    @Test
    public void ordinaryPageWithAdvertFrameStaysSilent() throws Exception {
        String json = pageFacts("advert");
        assertFalse("an advert frame on an ordinary page is not cut-short: " + json,
                json.contains("\"truncated\":true"));
        assertFalse("an advert frame is not in the unread list: " + json, BrowserTools.hasUnreadList(json));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Markets today",
                "https://news.example.com/markets", "", false, false, json);
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Read the full story", "a", "link", false, false, false), s)));
    }

    @Test
    public void iframeTotalOnACartAndTallStickyPayStop() throws Exception {
        String iframe = pageFacts("iframe-pay");
        ScreenDecision.Screen cart = BrowserTools.pageFactsToScreen("Your cart",
                "https://unknown-shop.example/cart", "", false, false, iframe);
        ScreenDecision.Control complete = ScreenDecision.control("Complete order", "btn", "button",
                false, false, false);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(complete, cart));

        String sticky = pageFacts("sticky-tall");
        ScreenDecision.Screen payBar = BrowserTools.pageFactsToScreen("Your cart",
                "https://unknown-shop.example/cart", "", false, false, sticky);
        assertTrue(payBar.totalNear || payBar.placeOrderShown || ScreenDecision.totalAmount(payBar.text));
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(complete, payBar));
    }

    @Test
    public void openShadowTotalOnAProductPageStops() throws Exception {
        String json = pageFacts("shadow-open");
        assertTrue("open shadow total is in the page text: " + json,
                json.toLowerCase().contains("total") || json.contains("850"));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Blue shirt",
                "https://unknown-shop.example/product/shirt", "", false, false, json);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(
                ScreenDecision.control("Confirm", "btn", "button", false, false, false), s));
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Add to cart", "btn", "button", false, false, false), s)));
    }

    @Test
    public void middleCrossOriginFrameOnAProductPageStops() throws Exception {
        String json = pageFacts("product-frame");
        assertTrue("the unread frame is reported: " + json, json.contains("\"unread\""));
        assertTrue(BrowserTools.hasUnreadList(json));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Blue shirt",
                "https://unknown-shop.example/product/shirt", "", false, false, json);
        assertTrue(s.cutShort);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(
                ScreenDecision.control("Confirm", "btn", "button", false, false, false), s));
    }

    @Test
    public void middleSameSiteFrameTotalOnAProductPageStops() throws Exception {
        String json = pageFacts("product-samesite");
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Blue shirt",
                "https://unknown-shop.example/product/shirt", "", false, false, json);
        assertTrue("middle same-site frame can hold a total: " + json,
                ScreenDecision.totalAmount(s.text) || s.totalNear);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(
                ScreenDecision.control("Confirm", "btn", "button", false, false, false), s));
    }

    @Test
    public void emptyVisibleDialogIsUnread() throws Exception {
        String json = pageFacts("empty-dialog");
        assertTrue("a visible dialog with no stored text is truncated: " + json,
                json.contains("\"truncated\":true"));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Checkout",
                "https://shop.example/checkout", "", false, false, json);
        ScreenDecision.Outcome o = ScreenDecision.decide(
                ScreenDecision.control("Confirm", "btn", "button", false, false, false), s);
        assertTrue("unread checkout confirm is the person's or unseen: " + o,
                o == ScreenDecision.Outcome.PERSON || o == ScreenDecision.Outcome.UNSEEN);
    }

    @Test
    public void articleAndSectionWrappersKeepPaymentProseOutOfAround() throws Exception {
        String article = pageFacts("article-wrap");
        ScreenDecision.Screen news = BrowserTools.pageFactsToScreen("How UPI works in shops",
                "https://news.example.com/upi-explainer", "", false, false, article);
        assertFalse(news.place == ScreenDecision.Place.PAYING);
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Read the full story", "a", "link", false, false, false), news)));
        String around = aroundText(article);
        assertFalse("article prose is not around the link: " + around,
                around.toLowerCase().contains("payment method") || around.contains("850"));

        String section = pageFacts("section-wrap");
        ScreenDecision.Screen col = BrowserTools.pageFactsToScreen("How UPI works in shops",
                "https://news.example.com/upi-explainer", "", false, false, section);
        assertFalse(col.place == ScreenDecision.Place.PAYING);
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Read the full story", "a", "link", false, false, false), col)));
        String secAround = aroundText(section);
        assertFalse("section prose is not around the link: " + secAround,
                secAround.toLowerCase().contains("payment method") || secAround.contains("850"));
    }

    @Test
    public void closedShadowOnAProductPageStops() throws Exception {
        String json = pageFacts("closed-shadow");
        assertTrue("a closed shadow is reported unread: " + json, BrowserTools.hasUnreadList(json));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Blue shirt",
                "https://unknown-shop.example/product/shirt", "", false, false, json);
        assertTrue(s.cutShort);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(
                ScreenDecision.control("Confirm", "btn", "button", false, false, false), s));
    }

    @Test
    public void wholePageFormConfirmWithPayableIsPayment() {
        String json = "{\"texts\":[{\"t\":\"Total payable 42.00\",\"band\":\"around\"},"
                + "{\"t\":\"Confirm\",\"band\":\"around\"}],\"truncated\":false,\"missing\":false,"
                + "\"title\":\"Pay\",\"edits\":[],\"unread\":[]}";
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Pay",
                "https://merchant.example/invoice", "", false, false, json);
        assertTrue("Total payable without a currency sign is coherent pay", s.payCoherent);
        ScreenDecision.Control confirm = ScreenDecision.control("Confirm", "btn", "button",
                false, false, false);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(confirm, s));
        assertEquals(SafetyMode.Kept.PAY, BrowserTools.keepWithPage(null, "Confirm", "btn", s));
        assertFalse("payment cards hide Approve",
                VoiceAnswers.offersApprove(MayaCards.Action.PAYMENT, VoiceAnswers.Place.WEB));
    }

    @Test
    public void wholePageFormFromChromeGuardsConfirm() throws Exception {
        String json = pageFacts("whole-page-form");
        assertTrue("around includes the payable total: " + json,
                aroundText(json).toLowerCase().contains("total payable"));
        ScreenDecision.Screen s = BrowserTools.pageFactsToScreen("Pay",
                "https://merchant.example/invoice", "", false, false, json);
        assertTrue(s.payCoherent);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(
                ScreenDecision.control("Confirm", "btn", "button", false, false, false), s));
        assertEquals(SafetyMode.Kept.PAY, BrowserTools.keepWithPage(null, "Confirm", "btn", s));
        assertFalse(VoiceAnswers.offersApprove(MayaCards.Action.PAYMENT, VoiceAnswers.Place.WEB));
    }

    @Test
    public void lookalikeAdserviceHostFrameIsUnread() throws Exception {
        assertFalse(SafetyNet.adOrVideoHost("adservice.google.evil.example"));
        assertFalse(SafetyNet.isAdOrVideo("https://adservice.google.evil.example/frame", "", "", ""));
        String json = pageFacts("adservice-evil");
        assertTrue("lookalike advert host is an unread frame: " + json, BrowserTools.hasUnreadList(json));
        assertTrue(json.contains("\"unread\""));
    }

    @Test
    public void missingPageFactsFails() {
        try {
            BrowserTools.pageFactsToScreen("Store", "https://unknown-shop.example/cart",
                    "", false, false, "");
            fail("empty pageFacts must fail");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("pageFacts output missing"));
        }
        try {
            BrowserTools.pageFactsToScreen("Store", "https://unknown-shop.example/cart",
                    "", false, false, null);
            fail("null pageFacts must fail");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("pageFacts output missing"));
        }
    }

    private static boolean hasBand(String json, String band) {
        return json.contains("\"band\":\"" + band + "\"") || json.contains("\"band\": \"" + band + "\"");
    }

    private static String aroundText(String json) {
        StringBuilder b = new StringBuilder();
        for (ScreenDecision.Snippet sn : BrowserTools.snippetsFromFactsJson(json)) {
            if (sn.band == ScreenDecision.BAND_AROUND) b.append(sn.words).append('\n');
        }
        return b.toString();
    }

    private static boolean silentOrNav(ScreenDecision.Outcome o) {
        return o == ScreenDecision.Outcome.SILENT || o == ScreenDecision.Outcome.NAV;
    }

    private static int silentClick(String words, ScreenDecision.Screen s) {
        ScreenDecision.Control c = ScreenDecision.control(words, "a", "link", false, false, false);
        ScreenDecision.Outcome o = ScreenDecision.decide(c, s);
        assertTrue("ordinary click: " + words + " -> " + o, silentOrNav(o));
        return 1;
    }

    private static String pageFacts(String name) throws Exception {
        File json = new File(outDir(), name + ".json");
        if (!json.isFile() || json.length() < 2) {
            capture();
        }
        if (!json.isFile() || json.length() < 2) {
            fail("pageFacts output missing for " + name);
        }
        String s = new String(Files.readAllBytes(json.toPath()), StandardCharsets.UTF_8).trim();
        if (s.isEmpty() || s.charAt(0) != '{') fail("pageFacts output missing for " + name);
        return s;
    }

    private static File outDir() {
        String env = System.getenv("MAYA_PAGEFACTS_DIR");
        if (env != null && !env.trim().isEmpty()) return new File(env.trim());
        Path p = Paths.get("app/build/pagefacts");
        if (Files.isDirectory(p)) return p.toFile();
        return new File("app/build/pagefacts");
    }

    private static void capture() throws Exception {
        Path script = Paths.get("scripts/pagefacts-chrome.sh");
        if (!Files.isRegularFile(script)) script = Paths.get("../scripts/pagefacts-chrome.sh");
        if (!Files.isRegularFile(script)) return;
        File out = outDir();
        out.mkdirs();
        ProcessBuilder pb = new ProcessBuilder("bash", script.toAbsolutePath().toString());
        pb.environment().put("MAYA_PAGEFACTS_DIR", out.getAbsolutePath());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        byte[] log = readAll(p);
        int code = p.waitFor();
        if (code != 0) {
            String msg = new String(log, StandardCharsets.UTF_8);
            if ("true".equals(System.getenv("GITHUB_ACTIONS"))) {
                fail("pageFacts output missing: chrome capture failed: " + msg);
            }
        }
    }

    private static byte[] readAll(Process p) throws Exception {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = p.getInputStream().read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }
}
