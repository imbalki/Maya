package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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
        assertTrue("Send click reads a nearby typed message", js.contains("function messageFacts"));
        assertTrue(js.contains("message:"));
        assertTrue("contenteditable values are stored", js.contains("inp.isContentEditable"));
    }

    @Test
    public void appendBindsTheWholeFieldValueFromTheRead() throws Exception {
        BrowserTools.FieldRead first = read("hello world extra", "a@example", "msg", "body", "Send");
        ScreenDecision.Screen page = ScreenDecision.browserPage("Mail", "https://mail.example/compose",
                "compose", false);
        ScreenDecision.Bound bound = BrowserTools.boundFromFieldRead(first, page, "https://mail.example/compose",
                "Send");
        assertEquals("hello world extra", bound.draft);
        assertEquals("a@example", bound.people);
        BrowserTools.FieldRead again = read("hello world extra", "a@example", "msg", "body", "Send");
        assertNull(BrowserTools.refuseEnterRead(first, again, false, page, "https://mail.example/compose", bound));
    }

    @Test
    public void missingReplacedTouchedOrChangedDraftStopsEnter() throws Exception {
        BrowserTools.FieldRead first = read("hello", "", "msg", "body", "Send");
        ScreenDecision.Screen page = ScreenDecision.browserPage("Notes", "https://notes.example", "", false);
        ScreenDecision.Bound bound = BrowserTools.boundFromFieldRead(first, page, "https://notes.example", "Send");
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, BrowserTools.FieldRead.missing(), false, page,
                        "https://notes.example", bound));
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, BrowserTools.FieldRead.replaced(), false, page,
                        "https://notes.example", bound));
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, first, true, page, "https://notes.example", bound));
        BrowserTools.FieldRead edited = read("hello there", "", "msg", "body", "Send");
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, edited, false, page, "https://notes.example", bound));
        BrowserTools.FieldRead otherTo = read("hello", "b@example", "msg", "body", "Send");
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, otherTo, false, page, "https://notes.example", bound));
        BrowserTools.FieldRead otherSubmit = read("hello", "", "msg", "body", "Place order");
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
    public void unfocusedComposerPassesAndChangedTextFailsAndTwoComposersCannotTell() {
        ScreenDecision.Screen page = ScreenDecision.browserPage("Chat", "https://chat.example", "", false);
        ScreenDecision.Control send = ScreenDecision.control("Send", "send", "button", false, false, false);
        SafetyNet.WebDraft meet = SafetyNet.WebDraft.pick(1, "Meet at 5", false, true, "train",
                "Asha", "", "", false);
        assertEquals("Meet at 5", meet.quotedOnCard());
        ScreenDecision.Bound judged = ScreenDecision.boundWithText(send, page, "chat|Send",
                "https://chat.example", meet.to, meet.boundText(), "https://chat.example", false, true);
        ScreenDecision.Bound same = ScreenDecision.boundWithText(send, page, "chat|Send",
                "https://chat.example", meet.to, meet.boundText(), "https://chat.example", false, true);
        assertNull("unfocused filled composer must pass after approval",
                ScreenDecision.refuseIfChanged(judged, same, BrowserTools.PAGE_CHANGED));
        SafetyNet.WebDraft edited = SafetyNet.WebDraft.pick(1, "Meet at 6", false, true, "train",
                "Asha", "", "", false);
        ScreenDecision.Bound changed = ScreenDecision.boundWithText(send, page, "chat|Send",
                "https://chat.example", edited.to, edited.boundText(), "https://chat.example", false, true);
        assertEquals("changed text must fail", BrowserTools.PAGE_CHANGED,
                ScreenDecision.refuseIfChanged(judged, changed, BrowserTools.PAGE_CHANGED));

        SafetyNet.WebDraft two = SafetyNet.WebDraft.pick(2, "Meet at 5", false, false, "", "", "", "", false);
        assertEquals("Maya cannot tell what will be sent.", two.cardSentence());
        assertEquals("", two.quotedOnCard());
        BrowserTools.FieldRead first = new BrowserTools.FieldRead(false, false, false, false, false, false, false,
                false, "Meet at 5", "Asha", "msg", "body", "chat", "Send", meet);
        ScreenDecision.Bound enterBound = BrowserTools.boundFromFieldRead(first, page, "https://chat.example", "Send");
        assertEquals("Meet at 5", enterBound.draft);
        BrowserTools.FieldRead again = new BrowserTools.FieldRead(false, false, false, false, false, false, false,
                false, "Meet at 5", "Asha", "msg", "body", "chat", "Send", meet);
        assertNull(BrowserTools.refuseEnterRead(first, again, false, page, "https://chat.example", enterBound));
        BrowserTools.FieldRead editedRead = new BrowserTools.FieldRead(false, false, false, false, false, false,
                false, false, "Meet at 6", "Asha", "msg", "body", "chat", "Send", edited);
        assertEquals(BrowserTools.PAGE_CHANGED,
                BrowserTools.refuseEnterRead(first, editedRead, false, page, "https://chat.example", enterBound));
    }

    @Test
    public void messageFactsCountsOnlyRealComposers() throws Exception {
        String js = new String(Files.readAllBytes(browserJs()), StandardCharsets.UTF_8);
        String tools = browserTools();
        assertTrue("never-composer types", js.contains("function isNeverComposer"));
        assertTrue(js.contains("checkbox|radio|file|button|submit|image|range|color|hidden|password|number|tel|url"));
        assertTrue(js.contains("datetime-local|datetime|month|week|time"));
        assertTrue("textarea or named is strong", js.contains("function isStrongComposer"));
        assertTrue("Send is send-like, Submit is not", js.contains("function isSendLikeLabel"));
        assertTrue(js.contains("send|भेजें|भेजो|अनुरोध|அனுப்பு|அனுப்பவும்"));
        assertTrue("named wins unnamed in the same area", js.contains("strongPick"));
        assertTrue("unnamed text only when it is the only text field",
                js.contains("textFieldCount(root) === 1") && js.contains("sendLikeIn(root, el)"));
        assertTrue("focused field is a composer when it is the pick", js.contains("focusedIsComposer"));
        assertTrue("Enter uses enterIsMessage", tools.contains("SafetyNet.enterIsMessage(webEnter)"));
        assertTrue("click and Enter share webDraftOf", tools.contains("webDraftOf"));
        assertTrue("webDraftOf passes focusedIsComposer into pick",
                tools.contains("t.optBoolean(\"focusedIsComposer\")"));
    }

    @Test
    public void ordinaryFormEnterIsNotAMessageAndChatStillAsks() {
        // Same arguments BrowserTools.webDraftOf passes to WebDraft.pick from messageFacts.
        SafetyNet.WebDraft pin = SafetyNet.WebDraft.pick(0, "", false, false, "560001",
                "", "", "", false);
        assertFalse("Enter in a pincode form", pin.countsAsTyped());
        assertFalse(SafetyNet.enterIsMessage(pin));
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, false, false, false, true, true,
                false, SafetyNet.enterIsMessage(pin)));

        SafetyNet.WebDraft address = SafetyNet.WebDraft.pick(0, "", false, false, "12 Main St",
                "", "", "", false);
        assertFalse("Enter in an address form", SafetyNet.enterIsMessage(address));
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, false, false, false, true, true,
                false, SafetyNet.enterIsMessage(address)));

        SafetyNet.WebDraft login = SafetyNet.WebDraft.pick(0, "", false, false, "asha",
                "", "", "", false);
        assertFalse("Enter in a login name field", SafetyNet.enterIsMessage(login));
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, false, false, false, true, true,
                false, SafetyNet.enterIsMessage(login)));

        SafetyNet.WebDraft contact = SafetyNet.WebDraft.pick(1, "Please call me", true, false,
                "Please call me", "a@example.com", "", "Please call me", true);
        assertEquals("Please call me", contact.quotedOnCard());
        assertEquals(null, contact.cardSentence());
        assertEquals("click Send on a contact form quotes the message", SafetyNet.ChatAsk.CONTACT,
                SafetyNet.chatAsk(false, false, true, true, true, false, contact.countsAsTyped(),
                        contact.countsAsTyped()));
        assertFalse("mail Enter is not a message card", SafetyNet.enterIsMessage(contact));

        SafetyNet.WebDraft chat = SafetyNet.WebDraft.pick(1, "hi there", true, false, "hi there",
                "", "", "", false);
        assertTrue(SafetyNet.enterIsMessage(chat));
        assertEquals("unnamed chat Enter", SafetyNet.ChatAsk.ONCE,
                SafetyNet.chatAsk(false, false, false, false, true, true, false, SafetyNet.enterIsMessage(chat)));
        assertEquals("unnamed chat click", SafetyNet.ChatAsk.ONCE,
                SafetyNet.chatAsk(false, false, false, false, true, false, chat.countsAsTyped(),
                        chat.countsAsTyped()));

        SafetyNet.WebDraft two = SafetyNet.WebDraft.pick(2, "", true, false, "one",
                "", "", "", false);
        assertEquals("Maya cannot tell what will be sent.", two.cardSentence());
        assertTrue(SafetyNet.enterIsMessage(two));
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, true,
                false, SafetyNet.enterIsMessage(two)));

        SafetyNet.WebDraft search = SafetyNet.WebDraft.pick(1, "hi there", false, true, "train",
                "", "", "", false);
        assertFalse("search with a chat box on the page", SafetyNet.enterIsMessage(search));
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, true, false, false, true, true,
                false, SafetyNet.enterIsMessage(search)));
    }

    @Test
    public void webChatEnterAsksAndSearchStaysSilent() {
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, true, false, true));
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, true, false, false, true, true, false, true));
        assertEquals(SafetyNet.ChatAsk.CONTACT, SafetyNet.chatAsk(false, false, true, true, true, false, true, true));
        assertFalse(SafetyNet.allowsAlways(SafetyNet.ChatAsk.ONCE));
        assertTrue(ScreenDecision.namedMessage("compose_message_text", "Type a message"));
        assertTrue(ScreenDecision.namedMessage("id/chat", "संदेश"));
        assertTrue(ScreenDecision.namedMessage("id/body", "செய்தி"));
        assertFalse(ScreenDecision.namedMessage("q", "Search"));
    }

    @Test
    public void mailFieldsStayOnTheComposerFormAndALongDraftIsBoundInFull() throws Exception {
        String js = new String(Files.readAllBytes(browserJs()), StandardCharsets.UTF_8);
        int facts = js.indexOf("function messageFacts");
        assertTrue(facts >= 0);
        String body = js.substring(facts, Math.min(js.length(), facts + 6000));
        int inRootAt = body.indexOf("var inRoot = within(n, root);");
        int toAt = body.indexOf("if (isRecipientField");
        assertTrue("inRoot is known before To/Cc are collected", inRootAt >= 0 && toAt > inRootAt);
        assertTrue(body.contains("if (inRoot && val) to = to ? to + ',' + val : val;"));
        assertTrue(body.contains("if (inRoot && val) subject = val;"));
        assertTrue(body.contains("if (strong && inRoot && val &&"));

        SafetyNet.WebDraft a = SafetyNet.WebDraft.pick(1, "hello A", false, false, "",
                "a@x.com", "Sub A", "hello A", true);
        SafetyNet.WebDraft b = SafetyNet.WebDraft.pick(1, "hello B", false, false, "",
                "b@x.com", "Sub B", "hello B", true);
        assertEquals("a@x.com", a.to);
        assertEquals("Sub A\nhello A", a.boundText());
        assertEquals("Sub A\nhello A", a.quotedOnCard());
        assertEquals("b@x.com", b.to);
        assertEquals("Sub B\nhello B", b.boundText());
        ScreenDecision.Screen page = ScreenDecision.browserPage("Mail", "https://mail.example/compose",
                "compose", false);
        ScreenDecision.Control send = ScreenDecision.control("Send", "send", "button", false, false, false);
        ScreenDecision.Bound judgedA = ScreenDecision.boundWithText(send, page, "web|Send",
                "https://mail.example/compose", a.to, a.boundText(), "https://mail.example/compose", false, true);
        ScreenDecision.Bound sameA = ScreenDecision.boundWithText(send, page, "web|Send",
                "https://mail.example/compose", a.to, a.boundText(), "https://mail.example/compose", false, true);
        assertNull(ScreenDecision.refuseIfChanged(judgedA, sameA, "changed"));
        ScreenDecision.Bound fromB = ScreenDecision.boundWithText(send, page, "web|Send",
                "https://mail.example/compose", b.to, b.boundText(), "https://mail.example/compose", false, true);
        assertNotNull("A's Send does not bind B's text or receivers",
                ScreenDecision.refuseIfChanged(judgedA, fromB, "changed"));

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 80; i++) sb.append("word ");
        String prefix = sb.toString();
        assertEquals(400, prefix.length());
        String first = prefix + "alpha";
        String later = prefix + "omega";
        SafetyNet.WebDraft longDraft = SafetyNet.WebDraft.pick(1, first, false, false, "",
                "", "", "", false);
        assertEquals(first, longDraft.boundText());
        assertTrue(longDraft.boundText().length() > 300);
        ScreenDecision.Screen chat = ScreenDecision.browserPage("Chat", "https://chat.example", "chat", false);
        ScreenDecision.Bound judged = ScreenDecision.boundWithText(send, chat, "web|Send",
                "https://chat.example", "", longDraft.boundText(), "https://chat.example", false, true);
        assertEquals(first, judged.draft);
        SafetyNet.WebDraft changed = SafetyNet.WebDraft.pick(1, later, false, false, "",
                "", "", "", false);
        ScreenDecision.Bound now = ScreenDecision.boundWithText(send, chat, "web|Send",
                "https://chat.example", "", changed.boundText(), "https://chat.example", false, true);
        assertNotNull("a 400 character draft whose last word changes is refused",
                ScreenDecision.refuseIfChanged(judged, now, "changed"));
        assertFalse("draft is not clipped at 300 in messageFacts",
                js.contains("draft = clean(filled[0].val, 300)") || js.contains("draft = clean(val, 300)"));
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

    private static BrowserTools.FieldRead read(String value, String to, String ids, String form, String submit) {
        return new BrowserTools.FieldRead(false, false, false, false, false, false, false, false,
                value, to, ids, "body", form, submit);
    }

    private static String browserTools() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/BrowserTools.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/BrowserTools.java");
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private static Path browserJs() {
        Path p = Paths.get("app/src/main/assets/browser.js");
        if (Files.isRegularFile(p)) return p;
        p = Paths.get("src/main/assets/browser.js");
        assertTrue("browser.js not found", Files.isRegularFile(p));
        return p;
    }
}
