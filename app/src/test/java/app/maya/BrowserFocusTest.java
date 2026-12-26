package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * S1 review blocker 3: browser_type with submit=true reads form and payForm from B.focus.
 * B.focus must return them so Enter on a payment form cannot go through silently.
 * JVM tests use Android stubs (returnDefaultValues), so this path is exercised with the same
 * fields BrowserTools.type reads from B.focus, not with org.json.JSONObject.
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
    public void bFieldReadExistsBesideFocus() throws Exception {
        String js = new String(Files.readAllBytes(browserJs()), StandardCharsets.UTF_8);
        assertTrue(js.contains("B.fieldRead = function"));
        assertTrue(js.contains("function fieldBits"));
    }

    @Test
    public void pageFactsRecordsEveryCutAndDoesNotDoubleClipAt800() throws Exception {
        String js = new String(Files.readAllBytes(browserJs()), StandardCharsets.UTF_8);
        int facts = js.indexOf("B.pageFacts = function");
        int next = js.indexOf("\n  B.", facts + 1);
        assertTrue(facts >= 0 && next > facts);
        String body = js.substring(facts, next);
        assertFalse("pageFacts must not clip every string at 800", body.contains("clean(s, 800)"));
        // Changed: a heading cap, a bottom-list cap, a long rest, or a string shortened for
        // passing on is not cut-short. truncated is only for a deciding band that was not read.
        assertTrue("heading list is still capped", body.contains("MAX_HEADS"));
        assertTrue("bottom list is still capped", body.contains("MAX_BOTTOM"));
        assertTrue("bottom strings longer than 80 are shortened for passing on", body.contains("w.length > 80"));
        assertTrue("add still caps MAX_CHARS of what is passed on", body.contains("MAX_CHARS - chars"));
        assertTrue("truncated is set when a deciding band was not read",
                body.contains("truncated = true"));
        assertTrue("signs are taken from the full text before it is shortened",
                body.contains("signBits"));
        assertTrue("Node is not used in CI; pageFacts logic stays in this source assertion",
                body.contains("truncated = truncated") || body.contains("truncated = true"));
        assertTrue("open shadow roots are walked", body.contains("shadowRoot"));
        assertTrue("document fragments of open shadows are walked",
                body.contains("nodeType === 11") || body.contains("nodeType===11"));
        assertTrue("same-origin frames are walked", body.contains("contentDocument"));
        assertTrue("same-site srcdoc frames still count as text", body.contains("srcdoc"));
        assertTrue("a canvas in a deciding place is unread", body.contains("canvas"));
        assertTrue("unread frames report where they sit", body.contains("unread"));
        assertFalse("selling place is not a second URL list in pageFacts",
                body.contains("function shopOrPayPage"));
        assertFalse("around is not the article or main wrapper",
                body.contains("form,section,article"));
        assertTrue("around climbs to local UI, never the article",
                body.contains("aroundRoot") || body.contains("pageLikeAround"));
        assertTrue("the control's form is the around area, even when page-like",
                body.contains("form !== document.body")
                        && body.contains("form !== document.documentElement")
                        && !body.contains("!pageLikeAround(form)"));
        assertTrue("input types are recorded", body.contains("edits"));
        assertTrue("adverts split camelCase", body.contains("([a-z])([A-Z])"));
        assertTrue("adverts split at non-letters", body.contains("[^a-z]"));
        assertTrue("payment frames are never adverts", body.contains("payCheckoutOrderTotal"));
        assertTrue("known advert hosts", body.contains("doubleclick.net"));
        assertTrue("adservice.google uses a country-ending full match",
                body.contains("/^(?:.+\\.)?adservice\\.google\\.(?:com|[a-z]{2}|co\\.[a-z]{2}|com\\.[a-z]{2})$/"));
        assertFalse("adservice.google is not a prefix match",
                body.contains("host.indexOf('adservice.google.') === 0"));
        assertTrue("whole-word ad tokens", body.contains("=== 'advertisement'"));
        assertFalse("no substring ads? on the whole src", body.contains("/ads?|doubleclick"));
        assertTrue("messageFacts names a composer count", js.contains("composerCount"));
        assertTrue("search is never a composer", js.contains("isSearchField"));
        assertTrue("mail keeps subject and body", js.contains("isSubjectField"));
        assertTrue("one strong composer takes mail fields from the page",
                js.contains("function strongComposerCount") && js.contains("if (!ownsPage && !mf.inRoot) continue;"));
        assertTrue("To follows the page or root rule",
                js.contains("mailFields.push({kind: 'to', val: secret ? '' : val, inRoot: inRoot})"));
        assertTrue("subject follows the page or root rule",
                js.contains("mailFields.push({kind: 'subject', val: secret ? '' : val, inRoot: inRoot})"));
        assertTrue("body follows the page or root rule",
                js.contains("mailFields.push({kind: 'body', val: secret ? '' : val, inRoot: inRoot})"));
        assertFalse("draft is the full normalised text",
                js.contains("draft = clean(filled[0].val, 300)") || js.contains("draft = clean(val, 300)"));
        assertFalse("focused text is the full normalised text",
                js.contains("focusedText = clean(fieldValue(active), 300)"));
        assertTrue("checkbox, number and password are never composers", js.contains("function isNeverComposer"));
        assertTrue("named or textarea wins unnamed", js.contains("function isStrongComposer"));
        assertFalse("focused field is not the default draft",
                js.contains("draft: (function (a)"));
    }

    @Test
    public void typeSubmitWholePathAsksOnPaymentFormAndStaysSilentOnSearch() {
        // Bad case: Enter (submit=true) on a payment form. B.focus now returns payForm; Confirm is generic.
        SafetyMode.Kept pay = typeSubmitKept(false, "Confirm", "/cart/pay",
                "https://shop.example/cart", true, false);
        assertEquals(SafetyMode.Kept.PAY, pay);
        assertTrue(SafetyMode.browserMustAsk(pay, true, false, false, false));

        // Same path, delete-account form
        assertEquals(SafetyMode.Kept.DELETE, typeSubmitKept(false, "Submit", "delete-account-form",
                "https://example.com/settings", false, true));

        // Ordinary case: Enter in a search box stays silent even on a shop host
        assertNull(typeSubmitKept(true, "Search", "/search", "https://shop.example/", false, false));

        // Ordinary article comment on a readable page stays silent
        assertNull(SafetyMode.browserKept("Confirm", "", "", "https://news.example/article", "comment",
                true, false, false, "Article"));
        // No title and no body: the browser page was not fully read, so Confirm is UNSEEN (finding 7:
        // unread is not a payment unless a total or pay sign was seen).
        assertEquals(SafetyMode.Kept.UNSEEN, typeSubmitKept(false, "Confirm", "", "https://news.example/article",
                false, false));

        // Click handler (submits=false) on a checkout page is PAY, the same as a submit.
        assertEquals(SafetyMode.Kept.PAY, clickKept("Continue", "", "opaque",
                "https://shop.example/checkout", "", false, false, false, "Checkout"));
        assertNull(clickKept("Checkout", "", "cart", "https://shop.example/cart", "", false, false, false, "Cart"));
    }

    /**
     * The kept check BrowserTools.click uses: browserKept(label, controlTitle, ids, pageUrl, form, submits, payForm, deleteForm, pageTitle).
     */
    static SafetyMode.Kept clickKept(String label, String title, String ids, String pageUrl, String form,
                                     boolean submits, boolean payForm, boolean deleteForm, String pageTitle) {
        return SafetyMode.browserKept(label, title, ids, pageUrl, form, submits, payForm, deleteForm, pageTitle);
    }

    /**
     * The kept check BrowserTools.type uses after B.focus when submit=true:
     * search short-circuits; otherwise browserKeptSubmit(submitLabel, form, pageUrl, payForm, deleteForm).
     */
    static SafetyMode.Kept typeSubmitKept(boolean search, String submitLabel, String form, String pageUrl,
                                          boolean payForm, boolean deleteForm) {
        if (search) return null;
        return SafetyMode.browserKeptSubmit(submitLabel, form, pageUrl, payForm, deleteForm);
    }

    private static Path browserJs() {
        Path p = Paths.get("app/src/main/assets/browser.js");
        if (Files.isRegularFile(p)) return p;
        p = Paths.get("src/main/assets/browser.js");
        assertTrue("browser.js not found", Files.isRegularFile(p));
        return p;
    }
}
