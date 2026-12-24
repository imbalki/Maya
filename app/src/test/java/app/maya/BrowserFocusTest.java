package app.maya;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * S1 review blocker 3: browser_type with submit=true reads form and payForm from B.focus.
 * B.focus must return them so Enter on a payment form cannot go through silently.
 */
public class BrowserFocusTest {
    @Test
    public void bFocusReturnsFormPayFormAndDeleteForm() throws Exception {
        String js = new String(Files.readAllBytes(browserJs()), StandardCharsets.UTF_8);
        int focus = js.indexOf("B.focus = function");
        int next = js.indexOf("\n  B.", focus + 1);
        assertTrue(focus >= 0 && next > focus);
        String body = js.substring(focus, next);
        assertTrue("B.focus must return form", body.contains("form: formBits"));
        assertTrue("B.focus must return payForm", body.contains("payForm: pay"));
        assertTrue("B.focus must return deleteForm", body.contains("deleteForm: del"));
    }

    @Test
    public void typeSubmitWholePathAsksOnPaymentFormAndStaysSilentOnSearch() throws Exception {
        // Bad case: Enter (submit=true) on a payment form. B.focus now returns payForm; Confirm is generic.
        JSONObject payFocus = new JSONObject()
                .put("ok", true)
                .put("search", false)
                .put("submitLabel", "Confirm")
                .put("form", "/cart/pay")
                .put("payForm", true)
                .put("deleteForm", false);
        SafetyMode.Kept pay = typeSubmitKept(payFocus, "https://shop.example/cart");
        assertEquals(SafetyMode.Kept.PAY, pay);
        assertTrue(SafetyMode.browserMustAsk(pay, true, false, false, false));

        // Same path, delete-account form
        JSONObject delFocus = new JSONObject()
                .put("ok", true)
                .put("search", false)
                .put("submitLabel", "Submit")
                .put("form", "delete-account-form")
                .put("payForm", false)
                .put("deleteForm", true);
        assertEquals(SafetyMode.Kept.DELETE, typeSubmitKept(delFocus, "https://example.com/settings"));

        // Ordinary case: Enter in a search box stays silent even on a shop host
        JSONObject searchFocus = new JSONObject()
                .put("ok", true)
                .put("search", true)
                .put("submitLabel", "Search")
                .put("form", "/search")
                .put("payForm", false)
                .put("deleteForm", false);
        assertNull(typeSubmitKept(searchFocus, "https://shop.example/"));

        // Ordinary article comment with no payForm/form stays silent
        JSONObject article = new JSONObject()
                .put("ok", true)
                .put("search", false)
                .put("submitLabel", "Confirm")
                .put("form", "")
                .put("payForm", false)
                .put("deleteForm", false);
        assertNull(typeSubmitKept(article, "https://news.example/article"));
    }

    /** The kept check browser_type uses after B.focus when submit=true. */
    static SafetyMode.Kept typeSubmitKept(JSONObject f, String pageUrl) {
        if (f.optBoolean("search")) return null;
        return SafetyMode.browserKeptSubmit(f.optString("submitLabel", ""), f.optString("form", ""),
                pageUrl, f.optBoolean("payForm"), f.optBoolean("deleteForm"));
    }

    private static Path browserJs() {
        Path p = Paths.get("app/src/main/assets/browser.js");
        if (Files.isRegularFile(p)) return p;
        p = Paths.get("src/main/assets/browser.js");
        assertTrue("browser.js not found", Files.isRegularFile(p));
        return p;
    }
}
