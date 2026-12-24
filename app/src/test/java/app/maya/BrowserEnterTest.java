package app.maya;

import org.json.JSONObject;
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
 * Enter revalidation and confirm-dialog inherit: both sides of the comparison come from
 * {@code fieldRead}, and a delete page without an unchanged DELETE approval is a DELETE card.
 */
public class BrowserEnterTest {

    @Test
    public void fieldReadIsNonMutatingInBrowserJs() throws Exception {
        String js = new String(Files.readAllBytes(browserJs()), StandardCharsets.UTF_8);
        int read = js.indexOf("B.fieldRead = function");
        assertTrue(read >= 0);
        int next = js.indexOf("\n  B.", read + 1);
        if (next < 0) next = js.indexOf("\n  function fieldBits", read + 1);
        String body = js.substring(read, next > read ? next : js.length());
        assertFalse("fieldRead must not focus", body.contains("el.focus()"));
        assertFalse("fieldRead must not select", body.contains("el.select()"));
        assertTrue(body.contains("value"));
        assertTrue(body.contains("submitLabel"));
        assertTrue(body.contains("missing"));
    }

    @Test
    public void appendBindsTheWholeFieldValueFromTheRead() throws Exception {
        JSONObject first = read("hello world extra", "a@example", "msg", "body", "Send");
        ScreenDecision.Screen page = ScreenDecision.browserPage("Mail", "https://mail.example/compose",
                "compose", false);
        ScreenDecision.Bound bound = BrowserTools.boundFromFieldRead(first, page, "https://mail.example/compose",
                "Send");
        assertEquals("hello world extra", bound.draft);
        assertEquals("a@example", bound.people);
        JSONObject again = read("hello world extra", "a@example", "msg", "body", "Send");
        assertNull(BrowserTools.refuseEnterRead(first, again, false, page, "https://mail.example/compose", bound));
    }

    @Test
    public void missingReplacedTouchedOrChangedDraftStopsEnter() throws Exception {
        JSONObject first = read("hello", "", "msg", "body", "Send");
        ScreenDecision.Screen page = ScreenDecision.browserPage("Notes", "https://notes.example", "", false);
        ScreenDecision.Bound bound = BrowserTools.boundFromFieldRead(first, page, "https://notes.example", "Send");
        JSONObject missing = new JSONObject().put("missing", true);
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, missing, false, page, "https://notes.example", bound));
        JSONObject replaced = new JSONObject().put("replaced", true).put("missing", true);
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, replaced, false, page, "https://notes.example", bound));
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, first, true, page, "https://notes.example", bound));
        JSONObject edited = read("hello there", "", "msg", "body", "Send");
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, edited, false, page, "https://notes.example", bound));
        JSONObject otherTo = read("hello", "b@example", "msg", "body", "Send");
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, otherTo, false, page, "https://notes.example", bound));
        JSONObject otherSubmit = read("hello", "", "msg", "body", "Place order");
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, otherSubmit, false, page, "https://notes.example", bound));
    }

    @Test
    public void deleteConfirmWithoutPriorApprovalIsADeleteCard() {
        ScreenDecision.Screen del = ScreenDecision.browserPage("Delete this account?",
                "https://notes.example/account/delete", "", false, false,
                java.util.Arrays.asList("This cannot be undone", "Delete this account?"), false, false);
        BrowserTools.DialogAnswer none = BrowserTools.dialogAnswer("Are you sure?", del, false, null, null, null);
        assertFalse(none.pay);
        assertFalse(none.ok);
        assertTrue(none.ask);
        assertEquals(SafetyMode.Kept.DELETE, none.kept);

        ScreenDecision.Bound judged = new ScreenDecision.Bound("notes|Delete", "https://notes.example/account/delete",
                "", "", "Delete this account?", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, true, true, false, false, false);
        ScreenDecision.Bound same = new ScreenDecision.Bound("notes|Delete", "https://notes.example/account/delete",
                "", "", "Delete this account?", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, true, true, false, false, false);
        BrowserTools.DialogAnswer inherit = BrowserTools.dialogAnswer("Are you sure?", del, true,
                SafetyMode.Kept.DELETE, judged, same);
        assertTrue(inherit.ok);
        assertFalse(inherit.ask);

        ScreenDecision.Bound changed = new ScreenDecision.Bound("notes|Delete", "https://notes.example/account/delete",
                "", "other", "Delete this account?", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, true, true, false, false, false);
        BrowserTools.DialogAnswer afterChange = BrowserTools.dialogAnswer("Are you sure?", del, true,
                SafetyMode.Kept.DELETE, judged, changed);
        assertFalse(afterChange.ok);
        assertTrue(afterChange.ask);
        assertEquals(SafetyMode.Kept.DELETE, afterChange.kept);

        BrowserTools.DialogAnswer otherKind = BrowserTools.dialogAnswer("Are you sure?", del, true,
                SafetyMode.Kept.PUBLIC_POST, judged, same);
        assertFalse(otherKind.ok);
        assertTrue(otherKind.ask);
    }

    @Test
    public void boundChangeClearsEverySensitiveKind() {
        ScreenDecision.Screen page = ScreenDecision.browserPage("Post", "https://social.example", "", false);
        ScreenDecision.Bound judged = new ScreenDecision.Bound("s|Post", "https://social.example", "Everyone",
                "hello", "Feed", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        ScreenDecision.Bound changed = new ScreenDecision.Bound("s|Post", "https://social.example", "Everyone",
                "edited", "Feed", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        BrowserTools.DialogAnswer a = BrowserTools.dialogAnswer("Post this?", page, true,
                SafetyMode.Kept.PUBLIC_POST, judged, changed);
        assertFalse(a.ok);
    }

    private static JSONObject read(String value, String to, String ids, String form, String submit) throws Exception {
        return new JSONObject()
                .put("ok", true)
                .put("value", value)
                .put("to", to)
                .put("ids", ids)
                .put("label", "body")
                .put("form", form)
                .put("submitLabel", submit);
    }

    private static Path browserJs() {
        Path p = Paths.get("app/src/main/assets/browser.js");
        if (Files.isRegularFile(p)) return p;
        p = Paths.get("src/main/assets/browser.js");
        assertTrue("browser.js not found", Files.isRegularFile(p));
        return p;
    }
}
