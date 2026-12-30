package app.maya;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** A mail Send card always accounts for Cc and Bcc: read after Maya opens them, or said to be unseen. */
public class MailCcBccTest {
    private static final String G = "com.google.android.gm:id/";

    private static MailFlow.Node n(String id, String hint, String desc, String text, boolean editable, boolean clickable,
                                   int depth, String parent) {
        return new MailFlow.Node(id == null ? null : G + id, hint, desc, text, editable ? "android.widget.EditText"
                : "android.view.ViewGroup", editable, clickable, false, false, false, depth, parent == null ? null : G + parent, null);
    }

    private static List<MailFlow.Node> folded() {
        return Arrays.asList(
                n("to_content", null, "To", null, false, false, 1, null),
                n("peoplekit_chip", null, "alice@example.com", "Alice", false, true, 2, "to_content"),
                n("add_cc_bcc", null, "Add Cc/Bcc", null, false, true, 2, "to_content"),
                n("subject", "Subject", "Subject", "Notes", true, true, 1, null),
                n("body", "Compose email", null, "Private notes", true, true, 1, null));
    }

    private static List<MailFlow.Node> opened(String bccChip) {
        return Arrays.asList(
                n("to_content", null, "To", null, false, false, 1, null),
                n("peoplekit_chip", null, "alice@example.com", "Alice", false, true, 2, "to_content"),
                n("cc_content", null, "Cc", null, false, false, 1, null),
                n("bcc_content", null, "Bcc", null, false, false, 1, null),
                bccChip == null ? n("bcc_hint", null, null, null, false, false, 2, "bcc_content")
                        : n("peoplekit_chip", null, bccChip, bccChip, false, true, 2, "bcc_content"),
                n("subject", "Subject", "Subject", "Notes", true, true, 1, null),
                n("body", "Compose email", null, "Private notes", true, true, 1, null));
    }

    @Test
    public void foldedCcBccIsSaidOnTheCard() {
        MailFlow.Draft d = MailFlow.extractDraft(folded());
        assertEquals(Arrays.asList("alice@example.com"), d.to);
        assertFalse(d.ccBccSeen);
        String card = MailFlow.cardText("Gmail", d, null);
        assertTrue(card, card.contains("To: alice@example.com"));
        assertTrue(card, card.contains(MailFlow.UNKNOWN_CC_BCC));
        assertEquals("Maya can't see whether there are Cc or Bcc receivers", MailFlow.UNKNOWN_CC_BCC);
        assertTrue(MailFlow.cardText("Gmail", MailFlow.Draft.unreadable(), null).contains(MailFlow.UNKNOWN_CC_BCC));
    }

    @Test
    public void openedCcBccAreListedAndAHiddenBccIsShown() {
        MailFlow.Draft empty = MailFlow.extractDraft(opened(null));
        assertTrue(empty.ccBccSeen);
        assertEquals("Gmail\nTo: alice@example.com\nCc: none\nBcc: none\nSubject: Notes\n\u201cPrivate notes\u201d",
                MailFlow.cardText("Gmail", empty, null));

        MailFlow.Draft spy = MailFlow.extractDraft(opened("spy@example.com"));
        assertEquals(Arrays.asList("spy@example.com"), spy.bcc);
        String card = MailFlow.cardText("Gmail", spy, null);
        assertTrue(card, card.contains("Bcc: spy@example.com"));
        assertTrue(card, card.contains("Cc: none"));
        assertFalse(card.contains(MailFlow.UNKNOWN_CC_BCC));
    }

    @Test
    public void theCheckJustBeforePressingIncludesCcAndBcc() {
        MailFlow.Draft empty = MailFlow.extractDraft(opened(null));
        MailFlow.Draft spy = MailFlow.extractDraft(opened("spy@example.com"));
        MailFlow.Draft fold = MailFlow.extractDraft(folded());
        assertTrue(MailFlow.Draft.same(empty, MailFlow.extractDraft(opened(null))));
        assertFalse("a Bcc that appeared after the yes", MailFlow.Draft.same(empty, spy));
        assertFalse("fields folded again: unseen now", MailFlow.Draft.same(empty, fold));
    }

    @Test
    public void moreReceiversThanMayaReadsIsSaid() {
        MailFlow.Draft cut = MailFlow.extractDraft(opened(null), true);
        assertTrue(cut.receiversHidden);
        assertTrue(MailFlow.cardText("Gmail", cut, null).contains(MailFlow.HIDDEN_RECEIVERS));
        assertFalse(MailFlow.extractDraft(opened(null), false).receiversHidden);
    }

    @Test
    public void theToggleIsFoundByIdOrLabel() {
        assertTrue(MailFlow.isCcBccToggle(G + "add_cc_bcc", null, null));
        assertTrue(MailFlow.isCcBccToggle(null, "Show Cc/Bcc", null));
        assertTrue(MailFlow.isCcBccToggle(null, null, "Cc/Bcc"));
        assertTrue(MailFlow.isCcBccToggle(null, "Add Cc and Bcc", null));
        assertFalse(MailFlow.isCcBccToggle(null, "Cc", null));
        assertFalse(MailFlow.isCcBccToggle(G + "subject", "Subject", "Cc/Bcc rules for the team"));
    }

    @Test
    public void mayaOpensTheFieldsBeforeTheCardAndCountsTheNodeLimit() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int at = tools.indexOf("private MailFlow.Draft mailDraft(String pkg) {");
        assertTrue(at >= 0);
        String body = tools.substring(at, tools.indexOf("\n    }", at));
        assertTrue(body.contains("if (d.ccBccSeen) return d;"));
        assertTrue(body.indexOf("ACTION_CLICK") > body.indexOf("ccBccToggle("));
        assertTrue("the tap waits while the person has the phone", body.indexOf("HandBack.act()") > body.indexOf("ccBccToggle(")
                && body.indexOf("HandBack.act()") < body.indexOf("ACTION_CLICK"));
        assertTrue(body.indexOf("readMail(root)", body.indexOf("ACTION_CLICK")) > 0);
        assertTrue(tools.contains("return MailFlow.extractDraft(nodes, left[0] < 0);"));
    }
}
