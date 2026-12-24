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
