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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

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

    /** Review of 3fbb241: an Enter card never shows a box about a card or a code, and a space counts as a change. */
    @Test
    public void anEnterCardHidesSecretBoxesAndSpacesCount() throws Exception {
        BrowserTools.FieldRead upi = read("name@bank", "", "vpa", "UPI", "Send");
        assertTrue(BrowserTools.enterWords(upi, "name@bank").contains("name@bank"));
        upi.secret = true;
        assertEquals(SafetyNet.WebDraft.CANNOT_READ, BrowserTools.enterWords(upi, "name@bank"));
        SafetyNet.WebDraft web = SafetyNet.WebDraft.pick(1, "a b", true, false, "a b", "", "", "", false);
        ScreenDecision.Screen page = ScreenDecision.browserPage("Chat", "https://chat.example", "chat", false);
        ScreenDecision.Bound one = BrowserTools.boundFromFieldRead(new BrowserTools.FieldRead(false, false, false, false,
                false, false, false, true, "a b", "", "msg", "body", "chat", "Send", web), page, "https://chat.example", "Send");
        ScreenDecision.Bound two = BrowserTools.boundFromFieldRead(new BrowserTools.FieldRead(false, false, false, false,
                false, false, false, true, "a\n\nb", "", "msg", "body", "chat", "Send", web), page, "https://chat.example", "Send");
        assertFalse(one.draft.equals(two.draft));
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
        assertTrue(js.contains("var MAYA_SEND_WORDS"));
        assertTrue(js.contains("var MAYA_SEND_IDS"));
        assertTrue(js.contains("var MAYA_SEND_LIKE"));
        assertTrue("input type=button is a send control", js.contains("input[type=button]"));
        assertTrue("named wins unnamed in the same area", js.contains("strongPick"));
        assertTrue("unnamed text only when it is the only text field",
                js.contains("textFieldCount(root) === 1") && js.contains("sendLikeIn(root, el)"));
        assertTrue(js.contains("cannotTellChat(root)"));
        assertTrue("focused field is a composer when it is the pick", js.contains("focusedIsComposer"));
        assertTrue("Enter uses enterIsMessage", tools.contains("SafetyNet.enterIsMessage(webEnter)"));
        assertTrue("click and Enter share webDraftOf", tools.contains("webDraftOf"));
        assertTrue("webDraftOf passes focusedIsComposer into pick",
                tools.contains("t.optBoolean(\"focusedIsComposer\")"));
        assertTrue("webDraftOf passes focusedMultiline into pick",
                tools.contains("t.optBoolean(\"focusedMultiline\")"));
        assertTrue("webDraftOf passes focusedMailField into pick",
                tools.contains("t.optBoolean(\"focusedMailField\")"));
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
                "Please call me", "a@example.com", "", "Please call me", true, true, false);
        assertEquals("Please call me", contact.quotedOnCard());
        assertEquals(null, contact.cardSentence());
        assertEquals("click Send on a contact form quotes the message", SafetyNet.ChatAsk.CONTACT,
                SafetyNet.chatAsk(false, false, true, true, true, false, contact.countsAsTyped(),
                        contact.countsAsTyped()));
        assertFalse("mail textarea Enter is not a message card", SafetyNet.enterIsMessage(contact));

        SafetyNet.WebDraft chatMail = SafetyNet.WebDraft.pick(1, "hi there", true, false, "hi there",
                "news@example.com", "", "hi there", true, false, false);
        assertTrue("one-line message with an e-mail field still asks", SafetyNet.enterIsMessage(chatMail));
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, true,
                false, SafetyNet.enterIsMessage(chatMail)));

        SafetyNet.WebDraft chat = SafetyNet.WebDraft.pick(1, "hi there", true, false, "hi there",
                "", "", "", false);
        assertTrue(SafetyNet.enterIsMessage(chat));
        assertEquals("unnamed chat Enter", SafetyNet.ChatAsk.ONCE,
                SafetyNet.chatAsk(false, false, false, false, true, true, false, SafetyNet.enterIsMessage(chat)));
        assertEquals("unnamed chat click", SafetyNet.ChatAsk.ONCE,
                SafetyNet.chatAsk(false, false, false, false, true, false, chat.countsAsTyped(),
                        chat.countsAsTyped()));

        SafetyNet.WebDraft sendNow = SafetyNet.WebDraft.pick(1, "hi there", true, false, "hi there",
                "", "", "", false);
        assertTrue("Send now is send-like", SafetyNet.enterIsMessage(sendNow));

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
        String body = js.substring(facts);
        int inRootAt = body.indexOf("var inRoot = within(n, root);");
        int ownsAt = body.indexOf("var ownsPage = !!(chosen && chosen.strong && strongComposerCount() === 1");
        int toAt = body.indexOf("if (isRecipientField");
        assertTrue("inRoot is known before To/Cc are collected", inRootAt >= 0 && toAt > inRootAt);
        int skipAt = body.indexOf("if (!ownsPage && !mf.inRoot) continue;");
        assertTrue("the composer is chosen before any To, subject or body is used", ownsAt >= 0 && skipAt > ownsAt);
        assertTrue(body.indexOf("to = to && mf.val ? to + ',' + mf.val : to || mf.val;") > skipAt);
        assertTrue(body.indexOf("subject = mf.val;") > skipAt);
        assertTrue(body.indexOf("else body = mf.val;") > skipAt);
        assertTrue(js.contains("function strongComposerCount"));
        assertTrue(js.contains("focusedMultiline"));
        assertTrue(js.contains("focusedMailField"));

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
    public void oneComposerWithoutAFormShowsReceiverAndAChangedReceiverIsRefused() throws Exception {
        String send = chromeJson("mail-no-form.target.send");
        SafetyNet.WebDraft draft = draftFromChrome(send);
        assertEquals("asha@example.com", draft.to);
        assertEquals("Hello\nSee you at 5", draft.quotedOnCard());
        assertTrue(draft.mail);
        assertEquals(null, draft.cardSentence());
        ScreenDecision.Screen page = ScreenDecision.browserPage("Mail", "https://mail.example/compose",
                "compose", false);
        ScreenDecision.Control btn = ScreenDecision.control("Send", "send", "button", false, false, false);
        ScreenDecision.Bound judged = ScreenDecision.boundWithText(btn, page, "web|Send",
                "https://mail.example/compose", draft.to, draft.boundText(),
                "https://mail.example/compose", false, true);
        ScreenDecision.Bound same = ScreenDecision.boundWithText(btn, page, "web|Send",
                "https://mail.example/compose", draft.to, draft.boundText(),
                "https://mail.example/compose", false, true);
        assertNull(ScreenDecision.refuseIfChanged(judged, same, BrowserTools.PAGE_CHANGED));
        SafetyNet.WebDraft edited = SafetyNet.WebDraft.pick(1, "See you at 5", false, false, "",
                "other@example.com", "Hello", "See you at 5", true);
        ScreenDecision.Bound changed = ScreenDecision.boundWithText(btn, page, "web|Send",
                "https://mail.example/compose", edited.to, edited.boundText(),
                "https://mail.example/compose", false, true);
        assertEquals(BrowserTools.PAGE_CHANGED,
                ScreenDecision.refuseIfChanged(judged, changed, BrowserTools.PAGE_CHANGED));
    }

    @Test
    public void twoComposersNeverShareTextOrReceiver() throws Exception {
        String aJson = chromeJson("two-composers.target.a");
        String bJson = chromeJson("two-composers.target.b");
        SafetyNet.WebDraft a = draftFromChrome(aJson);
        SafetyNet.WebDraft b = draftFromChrome(bJson);
        assertEquals("a@x.com", a.to);
        assertTrue(a.quotedOnCard().contains("hello A"));
        assertFalse(a.quotedOnCard().contains("hello B"));
        assertFalse("A's card does not take B's receiver", a.to.contains("b@x.com"));
        assertEquals("Maya cannot tell what will be sent.", b.cardSentence());
        assertEquals("", b.quotedOnCard());
        assertFalse("B's card does not quote A's text", b.boundText().contains("hello A"));
        ScreenDecision.Screen page = ScreenDecision.browserPage("Mail", "https://mail.example/compose",
                "compose", false);
        ScreenDecision.Control send = ScreenDecision.control("Send", "send", "button", false, false, false);
        ScreenDecision.Bound judgedA = ScreenDecision.boundWithText(send, page, "web|Send",
                "https://mail.example/compose", a.to, a.boundText(), "https://mail.example/compose", false, true);
        ScreenDecision.Bound fromB = ScreenDecision.boundWithText(send, page, "web|Send",
                "https://mail.example/compose",
                b.to.isEmpty() ? "b@x.com" : b.to,
                b.quotedOnCard().isEmpty() ? "hello B" : b.boundText(),
                "https://mail.example/compose", false, true);
        assertNotNull("A's Send does not bind B's text or receivers",
                ScreenDecision.refuseIfChanged(judgedA, fromB, BrowserTools.PAGE_CHANGED));
    }

    @Test
    public void oneLineMessageWithEmailAsksAndMailTextareaEnterDoesNot() throws Exception {
        String chatJson = chromeJson("chat-with-email.field.chat");
        SafetyNet.WebDraft chat = draftFromChrome(chatJson);
        assertTrue("one-line Type a message with a filled e-mail field", SafetyNet.enterIsMessage(chat));
        assertEquals("hi there", chat.quotedOnCard());
        assertEquals("a newsletter address is not the receiver", "", chat.to);
        for (boolean mailOnPage : new boolean[]{false, true}) {
            assertTrue("asks as BrowserTools calls it, mail " + mailOnPage, SafetyNet.ChatAsk.NONE
                    != SafetyNet.webEnterAsk(false, mailOnPage, false, SafetyNet.enterIsMessage(chat)));
        }
        String mailJson = chromeJson("mail-textarea.field.body");
        SafetyNet.WebDraft mail = draftFromChrome(mailJson);
        assertFalse("textarea of a mail", SafetyNet.enterIsMessage(mail));
        assertTrue(mail.mail);
        assertTrue(mail.quotedOnCard().contains("Please call me"));
        assertEquals("Enter in a mail adds a line", SafetyNet.ChatAsk.NONE,
                SafetyNet.webEnterAsk(false, true, false, SafetyNet.enterIsMessage(mail)));
        assertTrue(browserTools().contains(
                "SafetyNet.webEnterAsk(searchEnter, mailEnter, sendLikeEnter, typedEnter)"));
    }

    @Test
    public void aChatBoxBesideAMailNeverShowsTheMailsReceiverOrText() throws Exception {
        SafetyNet.WebDraft chat = draftFromChrome(chromeJson("mail-beside-chat.target.chat"));
        assertEquals("chat A", chat.quotedOnCard());
        assertEquals("", chat.to);
        assertFalse(chat.mail);
        SafetyNet.WebDraft mail = draftFromChrome(chromeJson("mail-beside-chat.target.mail"));
        assertEquals("b@example.com", mail.to);
        assertEquals("Plan\nmail B", mail.quotedOnCard());
        assertTrue(SafetyNet.enterIsMessage(draftFromChrome(chromeJson("mail-beside-chat.field.chat"))));
    }

    @Test
    public void sendWordListsAgreeBetweenGuardScreenDecisionAndBrowserJs() throws Exception {
        String js = new String(Files.readAllBytes(browserJs()), StandardCharsets.UTF_8);
        String guard = new String(Files.readAllBytes(javaSource("Guard.java")), StandardCharsets.UTF_8);
        String decision = new String(Files.readAllBytes(javaSource("ScreenDecision.java")), StandardCharsets.UTF_8);
        assertEquals(javaStringConst(guard, "SEND_WORDS"), jsAssign(js, "MAYA_SEND_WORDS"));
        assertEquals(javaStringConst(guard, "SEND_ID_WORDS"), jsAssign(js, "MAYA_SEND_IDS"));
        assertEquals(javaStringConst(decision, "SEND_LIKE_WORDS"), jsAssign(js, "MAYA_SEND_LIKE"));
        assertTrue("Send now is a send word", Guard.SEND_WORDS.contains("send now"));
        assertTrue(js.contains("input[type=button]"));
        assertTrue(js.contains("aria-label"));
        assertTrue(js.contains("SEND_CONTROLS"));
    }

    @Test
    public void unnamedOneLineChatSendLikeAsksAndOrdinaryFormsStaySilent() throws Exception {
        assertEnterAsks("chat-input-button.field.chat", "input type=button Send");
        assertEnterAsks("chat-send-now.field.chat", "button type=button Send now");
        assertEnterAsks("chat-send-hi.field.chat", "Hindi Send");
        assertEnterAsks("chat-send-ta.field.chat", "Tamil Send");
        assertEnterAsks("chat-send-id.field.chat", "icon-only send id");
        assertEnterAsks("chat-icon-unknown.field.chat", "unlabelled icon cannot tell");
        assertEnterSilent("form-ordinary-enter.field.pin", "pincode");
        assertEnterSilent("form-ordinary-enter.field.addr", "address");
        assertEnterSilent("form-ordinary-enter.field.user", "login name");
        assertEnterSilent("form-ordinary-enter.field.otpphone", "Send OTP beside tel");
        assertEnterSilent("form-ordinary-enter.field.offers", "Send me offers checkbox");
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

    private static Path javaSource(String name) {
        Path p = Paths.get("app/src/main/java/app/maya/" + name);
        if (Files.isRegularFile(p)) return p;
        p = Paths.get("src/main/java/app/maya/" + name);
        assertTrue(name + " not found", Files.isRegularFile(p));
        return p;
    }

    private static String jsAssign(String js, String name) {
        String needle = "var " + name + " = '";
        int i = js.indexOf(needle);
        assertTrue(name + " missing", i >= 0);
        int start = i + needle.length();
        int end = js.indexOf("';", start);
        assertTrue(name + " unclosed", end > start);
        return js.substring(start, end);
    }

    private static String javaStringConst(String src, String name) {
        String needle = "static final String " + name;
        int i = src.indexOf(needle);
        assertTrue(name + " missing", i >= 0);
        int semi = src.indexOf(';', i);
        assertTrue(name + " unclosed", semi > i);
        String block = src.substring(i, semi);
        StringBuilder b = new StringBuilder();
        int k = 0;
        while (k < block.length()) {
            int q = block.indexOf('"', k);
            if (q < 0) break;
            int e = q + 1;
            while (e < block.length()) {
                char c = block.charAt(e);
                if (c == '\\' && e + 1 < block.length()) {
                    b.append(block.charAt(e + 1));
                    e += 2;
                    continue;
                }
                if (c == '"') break;
                b.append(c);
                e++;
            }
            k = e + 1;
        }
        return b.toString();
    }

    /** QA round 2, P2: the same picture button in Maya's own browser. Facts from the real page script in Chrome. */
    @Test
    public void aWebPictureButtonAsksWhereverItIsWhileWordsWait() throws Exception {
        for (String name : new String[]{"post-picture.target.below", "post-picture.target.far",
                "post-picture.target.guessed", "post-picture.target.arrow", "post-picture-shadow.target.pic"}) {
            String json = chromeJson(name);
            assertTrue(name, BrowserTools.jsonFlag(json, "nameless"));
            assertEquals(name, "1", BrowserTools.jsonRaw(json, "unsent").trim());
            assertEquals(name, "hello test", BrowserTools.jsonString(json, "unsentText"));
        }
        for (String name : new String[]{"post-picture.target.word", "post-picture.target.cross", "post-picture.target.alt"}) {
            assertFalse(name, BrowserTools.jsonFlag(chromeJson(name), "nameless"));
        }
        String quiet = chromeJson("post-picture-empty.target.pic");
        assertTrue(BrowserTools.jsonFlag(quiet, "nameless"));
        assertEquals("empty, search and hidden boxes hold nothing to send", "0", BrowserTools.jsonRaw(quiet, "unsent").trim());
        for (String name : new String[]{"post-picture-subject.target.pic", "post-picture-subject.target.ok"}) {
            assertEquals(name, "1", BrowserTools.jsonRaw(chromeJson(name), "unsent").trim());
        }
        assertTrue(ApprovalRules.vagueGo(BrowserTools.jsonString(chromeJson("post-picture-subject.target.ok"), "label")));
        assertEquals("a receiver and a number count, a password's letters are not passed on", "3",
                BrowserTools.jsonRaw(chromeJson("post-picture-form.target.pic"), "unsent").trim());
        assertFalse(chromeJson("post-picture-form.target.pic").contains("hunter2"));
        for (String b : new String[]{"pic", "submit", "decorated"}) { // a note in one form, a link sent by the other
            String json = chromeJson("post-picture-two-forms.target." + b);
            assertEquals(b, "2", BrowserTools.jsonRaw(json, "unsent").trim());
            assertTrue(b, SafetyNet.namelessDraft(draftFromChrome(json), BrowserTools.jsonFlag(json, "nameless")
                    || ApprovalRules.vagueGo(BrowserTools.jsonString(json, "label")), 2, "").unknown);
        }
        String mark = BrowserTools.jsonString(chromeJson("post-picture-two-forms.target.pic"), "unsentMark");
        assertTrue(mark, mark.startsWith("#2:") && !mark.contains("note"));
        assertEquals("nothing written, no mark", "", nz(BrowserTools.jsonString(quiet, "unsentMark")));
        for (String name : new String[]{"post-picture-bank-card.target.pic", "post-picture-bank-card.target.send"}) {
            assertFalse("a box about a card is never quoted", chromeJson(name).contains("4111"));
        }
        assertFalse(chromeJson("post-picture-bank-card.target.send").contains("\"unsentMark\":\"\""));
        String all = chromeJson("post-picture-bank-card.targets");
        assertTrue("the page was read", all.contains("its words are hidden"));
        assertFalse("not by browser_read, a tap or a focused box", all.contains("4111"));
        String codes = chromeJson("post-picture-code.targets");
        for (String secret : new String[]{"AB12CD", "EF34GH", "IJ56KL"}) assertFalse(secret, codes.contains(secret));
        String hidden = chromeJson("post-picture-hidden.target.send");
        assertEquals("a hidden box still counts beside a message", "2",
                BrowserTools.jsonRaw(hidden, "composerCount").trim());
        assertEquals("so neither is quoted", "", nz(BrowserTools.jsonString(hidden, "draft")));
        assertFalse(hidden.contains("ZZ99YY"));
        assertFalse("PINCode is two words", chromeJson("post-picture-hidden.targets").contains("MN78OP"));
        assertEquals("an image button's value is on no screen", "true",
                BrowserTools.jsonRaw(chromeJson("post-picture-image.target.pic"), "nameless").trim());
        assertEquals("a research title is not a search", "My findings",
                BrowserTools.jsonString(chromeJson("post-picture-research.target.pic"), "unsentText"));
        assertEquals("a hidden label names nothing", "true",
                BrowserTools.jsonRaw(chromeJson("post-picture-decor.target.pic"), "nameless").trim());
        assertTrue("Next is seen, whatever the label says",
                BrowserTools.jsonRaw(chromeJson("post-picture-decor.target.next"), "names").contains("\"Next\""));
        for (String name : new String[]{"post-picture-search-code", "post-picture-holder"}) {
            String pic = chromeJson(name + ".target.pic");
            assertEquals(name, "1", BrowserTools.jsonRaw(pic, "unsent").trim());
            assertEquals(name, "", nz(BrowserTools.jsonString(pic, "unsentText")));
        }
        assertFalse(chromeJson("post-picture-search-code.targets").contains("QQ11WW"));
        assertFalse(chromeJson("post-picture-holder.targets").contains("Asha Holder"));
        for (String name : new String[]{"post-picture-expiry", "post-picture-search-type"}) {
            String pic = chromeJson(name + ".target.pic");
            assertEquals(name, "1", BrowserTools.jsonRaw(pic, "unsent").trim());
            assertEquals(name, "", nz(BrowserTools.jsonString(pic, "unsentText")));
        }
        assertEquals("a picture kept from hearing names nothing", "true",
                BrowserTools.jsonRaw(chromeJson("post-picture-hidden-icon.target.pic"), "nameless").trim());
        assertEquals("a box named Next is not a button", "false",
                BrowserTools.jsonRaw(chromeJson("post-picture-hidden-icon.target.box"), "press").trim());
        assertEquals("a hidden button's own label names nothing", "true",
                BrowserTools.jsonRaw(chromeJson("post-picture-secret-kinds.target.pic"), "nameless").trim());
        String kinds = chromeJson("post-picture-secret-kinds.target.pic");
        assertEquals("a month box for an expiry counts", "3", BrowserTools.jsonRaw(kinds, "unsent").trim());
        for (String secret : new String[]{"2029-12", "4821", "11-31"}) {
            assertFalse(secret, chromeJson("post-picture-secret-kinds.targets").contains(secret));
        }
        String described = chromeJson("post-picture-described.target.pic");
        assertEquals("1", BrowserTools.jsonRaw(described, "unsent").trim());
        assertEquals("", nz(BrowserTools.jsonString(described, "unsentText")));
        assertFalse(described.contains("RS78TU"));
        for (String b : new String[]{"icon", "font", "self"}) {
            assertEquals("an icon's word is not a name: " + b, "true",
                    BrowserTools.jsonRaw(chromeJson("post-picture-ligature.target." + b), "nameless").trim());
        }
        assertTrue("the word beside an icon is", BrowserTools.jsonRaw(
                chromeJson("post-picture-ligature.target.next"), "names").contains("\"Next\""));
        assertTrue(BrowserTools.jsonRaw(chromeJson("post-picture-ligature.target.plain"), "names").contains("\"arrow_forward\""));
        String step = chromeJson("post-picture-steps.target.next");
        assertEquals("a filled box of a hidden step goes with the form", "1", BrowserTools.jsonRaw(step, "unsent").trim());
        assertEquals("", nz(BrowserTools.jsonString(step, "unsentText")));
        assertFalse(nz(BrowserTools.jsonString(step, "unsentMark")).isEmpty());
        assertEquals("not with another form", "0",
                BrowserTools.jsonRaw(chromeJson("post-picture-steps.target.other"), "unsent").trim());
        String plain = chromeJson("post-picture-submit.target.plain");
        assertEquals("the browser draws its own Submit", "false", BrowserTools.jsonRaw(plain, "nameless").trim());
        assertTrue(BrowserTools.jsonRaw(plain, "names").contains("\"Submit\"") && ApprovalRules.vagueGo("Submit"));
        assertEquals("1", BrowserTools.jsonRaw(plain, "unsent").trim());
        assertEquals("a caption left empty is not drawn", "true",
                BrowserTools.jsonRaw(chromeJson("post-picture-submit.target.empty"), "nameless").trim());
        String card = chromeJson("post-picture-card.target.pic");
        assertEquals("1", BrowserTools.jsonRaw(card, "unsent").trim());
        assertEquals("a box about a card counts, its words are not passed on", "", nz(BrowserTools.jsonString(card, "unsentText")));
    }

    /** Review of 4887888: a UPI ID, a count as a name, a message carried past a preview, a box that mentions a search. */
    @Test
    public void aWebButtonCountsCarriedDraftsAndHidesPaymentAddresses() throws Exception {
        String upi = chromeJson("post-picture-upi.target.next");
        assertEquals("1", BrowserTools.jsonRaw(upi, "unsent").trim());
        assertEquals("", nz(BrowserTools.jsonString(upi, "unsentText")));
        String all = chromeJson("post-picture-upi.targets");
        assertTrue(all.contains("its words are hidden"));
        assertFalse(all.contains("someone@bank"));
        String count = chromeJson("post-picture-count.target.count");
        assertTrue("a number alone is no name", BrowserTools.jsonFlag(count, "nameless"));
        assertEquals("my note", BrowserTools.jsonString(count, "unsentText"));
        assertFalse(BrowserTools.jsonFlag(chromeJson("post-picture-count.target.word"), "nameless"));
        String next = chromeJson("post-picture-preview.target.next");
        assertEquals("both carried texts, no token or id", "2", BrowserTools.jsonRaw(next, "unsent").trim());
        assertFalse(nz(BrowserTools.jsonString(next, "unsentMark")).isEmpty());
        String preview = chromeJson("post-picture-preview.targets");
        assertFalse("carried words are never quoted", preview.contains("Tuesday") || preview.contains("see you at five"));
        for (String b : new String[]{"plain", "outside"}) {
            assertEquals(b, "0", BrowserTools.jsonRaw(chromeJson("post-picture-preview.target." + b), "unsent").trim());
        }
        String goals = chromeJson("post-picture-job-search.target.next");
        assertEquals("the search boxes stay out", "1", BrowserTools.jsonRaw(goals, "unsent").trim());
        assertEquals("a new role", BrowserTools.jsonString(goals, "unsentText"));
    }

    private static void assertEnterAsks(String name, String why) throws Exception {
        SafetyNet.WebDraft d = draftFromChrome(chromeJson(name));
        assertTrue(why, SafetyNet.enterIsMessage(d));
        assertEquals(why, SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, true,
                false, SafetyNet.enterIsMessage(d)));
    }

    private static void assertEnterSilent(String name, String why) throws Exception {
        SafetyNet.WebDraft d = draftFromChrome(chromeJson(name));
        assertFalse(why, SafetyNet.enterIsMessage(d));
        assertEquals(why, SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, false, false, false, true, true,
                false, SafetyNet.enterIsMessage(d)));
    }

    private static SafetyNet.WebDraft draftFromChrome(String json) {
        String message = nz(BrowserTools.jsonString(json, "message"));
        if (message.isEmpty()) message = nz(BrowserTools.jsonString(json, "draft"));
        String countRaw = BrowserTools.jsonString(json, "composerCount");
        int count = 0;
        if (countRaw != null && !countRaw.isEmpty()) {
            try {
                count = Integer.parseInt(countRaw.trim());
            } catch (NumberFormatException ignored) {
                count = message.isEmpty() ? 0 : 1;
            }
        } else if (!message.isEmpty()) {
            count = 1;
        }
        return SafetyNet.WebDraft.pick(count, message,
                BrowserTools.jsonFlag(json, "focusedIsComposer"),
                BrowserTools.jsonFlag(json, "focusedIsSearch") || BrowserTools.jsonFlag(json, "search"),
                nz(BrowserTools.jsonString(json, "focusedText")),
                nz(BrowserTools.jsonString(json, "to")),
                nz(BrowserTools.jsonString(json, "subject")),
                nz(BrowserTools.jsonString(json, "body")),
                BrowserTools.jsonFlag(json, "mail"),
                BrowserTools.jsonFlag(json, "focusedMultiline") || BrowserTools.jsonFlag(json, "multiline"),
                BrowserTools.jsonFlag(json, "focusedMailField"));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String chromeJson(String name) throws Exception {
        File json = new File(outDir(), name + ".json");
        if (!json.isFile() || json.length() < 2) capture();
        if (!json.isFile() || json.length() < 2) fail("pageFacts output missing for " + name);
        String s = new String(Files.readAllBytes(json.toPath()), StandardCharsets.UTF_8).trim();
        if (s.isEmpty() || (s.charAt(0) != '{' && s.charAt(0) != '[')) {
            fail("pageFacts output missing for " + name);
        }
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
        byte[] buf = new byte[4096];
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        int n;
        while ((n = p.getInputStream().read(buf)) > 0) b.write(buf, 0, n);
        int code = p.waitFor();
        if (code != 0 && "true".equals(System.getenv("GITHUB_ACTIONS"))) {
            fail("pageFacts output missing: chrome capture failed: "
                    + new String(b.toByteArray(), StandardCharsets.UTF_8));
        }
    }
}
