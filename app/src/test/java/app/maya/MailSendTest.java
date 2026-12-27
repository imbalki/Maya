package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Gmail/mail sending: compose fields, mail card content, not-paying once and refusal memory. */
public class MailSendTest {
    private static String source(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile() && path.startsWith("app/")) f = new File(path.substring(4));
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void mailCardShowsEveryRecipientSubjectAndBody() {
        SendRules.MailDraft one = SendRules.mailDraft(Arrays.asList("Name <name@example.com>"),
                Arrays.asList("Invoice"), Arrays.asList("Hello there"));
        assertFalse(one.recipientUnreadable);
        assertFalse(one.vague());
        assertEquals("name@example.com", one.who());
        String details = ContactCard.mailDetails(one);
        assertTrue(details.contains("To: name@example.com"));
        assertTrue(details.contains("Subject: Invoice"));
        assertTrue(details.contains("Message: Hello there"));

        SendRules.MailDraft many = SendRules.mailDraft(
                Arrays.asList("a@example.com", "b@example.com"), Arrays.asList("Hi"), Arrays.asList("Text"));
        assertTrue(many.vague());
        assertEquals("a@example.com, b@example.com", many.recipientText());
        assertEquals(Arrays.asList("This time", "Don't"), SendRules.options(many.vague()));
        assertTrue(ContactCard.mailDetails(many).contains("a@example.com, b@example.com"));

        SendRules.MailDraft unread = SendRules.mailDraft(Arrays.asList("To"), Arrays.asList(""), Arrays.asList(""));
        assertTrue(unread.recipientUnreadable);
        assertTrue(unread.vague());
        assertNull(unread.who());
        assertEquals(Arrays.asList("This time", "Don't"), SendRules.options(unread.vague()));
        assertTrue(ContactCard.mailDetails(unread).contains("Maya can't read the recipient"));
        assertTrue(ContactCard.mailDetails(unread).contains("Subject: (empty)"));
        assertTrue(ContactCard.mailDetails(unread).contains("Message: (empty)"));

        assertEquals("recipient", SendRules.mailFieldKind("com.google.android.gm:id/to", "To", ""));
        assertEquals("subject", SendRules.mailFieldKind("com.google.android.gm:id/subject", "Subject", ""));
        assertEquals("body", SendRules.mailFieldKind("com.google.android.gm:id/body", "", "Compose email"));
        assertEquals("", SendRules.mailFieldKind("com.google.android.gm:id/search", "Search", ""));
    }

    @Test
    public void mailRefusalStopsSameMailInSameRunUnlessUserWritesSomethingNew() {
        GateMemory.clearForTests();
        SendRules.MailDraft mail = SendRules.mailDraft(Arrays.asList("name@example.com"),
                Arrays.asList("Invoice"), Arrays.asList("Hello"));
        String key = mail.key();
        assertFalse(GateMemory.mailRefused("run-1", key, "send mail to name@example.com"));
        GateMemory.rememberMailRefusal("run-1", key, "send mail to name@example.com");
        assertTrue(GateMemory.mailRefused("run-1", key, "send mail to name@example.com"));
        assertTrue(GateMemory.mailRefused("run-1", key, "send mail to name@example.com"));
        assertFalse(GateMemory.mailRefused("run-2", key, "send mail to name@example.com"));
        assertFalse(GateMemory.mailRefused("run-1", key, "send mail to name@example.com with subject Invoice"));
        // The new words cleared the refusal, so going back to the old words asks again.
        assertFalse(GateMemory.mailRefused("run-1", key, "send mail to name@example.com"));
        assertTrue(ContactCard.mailSaidNo().contains("said no"));
        assertTrue(ContactCard.mailSaidNo().contains("Stop"));
        assertTrue(ContactCard.mailAlreadyRefused().contains("said no"));
        assertTrue(ContactCard.mailAlreadyRefused().contains("Stop"));
        GateMemory.clearForTests();
    }

    @Test
    public void notPayingAppliesOnceToSameControlAndScreenInSameTask() {
        GateMemory.clearForTests();
        ScreenDecision.Control send = ScreenDecision.control("Send", "btn", "button", false, false, false);
        ScreenDecision.Screen ordinary = ScreenDecision.screen("Compose",
                Arrays.asList("To", "Subject", "Message"), null, null, false, false);
        ScreenDecision.Screen checkout = ScreenDecision.screen("Checkout",
                Arrays.asList("Order summary", "Total 500", "Pay with UPI"), "https://shop.example/checkout",
                null, true, false);
        assertTrue(ScreenDecision.isSendLike(send));
        assertTrue(GateMemory.canBypassPayment(ordinary, send, "com.google.android.gm", true));
        assertFalse(GateMemory.canBypassPayment(checkout, send, "com.google.android.gm", true));
        assertFalse(GateMemory.canBypassPayment(ordinary, send, "com.phonepe.app", true));
        assertFalse(GateMemory.canBypassPayment(ordinary,
                ScreenDecision.control("Pay now", "btn", "button", false, false, false), "com.google.android.gm", false));

        assertFalse(GateMemory.takeNotPaying("run-1", "screen-1", "ctl-1"));
        GateMemory.rememberNotPaying("run-1", "screen-1", "ctl-1");
        assertTrue(GateMemory.takeNotPaying("run-1", "screen-1", "ctl-1"));
        assertFalse("only once", GateMemory.takeNotPaying("run-1", "screen-1", "ctl-1"));

        GateMemory.rememberNotPaying("run-1", "screen-1", "ctl-1");
        assertFalse("other task", GateMemory.takeNotPaying("run-2", "screen-1", "ctl-1"));
        assertFalse("other screen", GateMemory.takeNotPaying("run-1", "screen-2", "ctl-1"));
        assertFalse("other control", GateMemory.takeNotPaying("run-1", "screen-1", "ctl-2"));
        assertTrue(SafetyMode.notPayingReply(SafetyMode.payStopped("ANSWER: \u201cThat's not paying\u201d")));
        assertFalse(SafetyMode.notPayingReply(SafetyMode.payStopped("ANSWER: \u201cDone\u201d")));
        GateMemory.clearForTests();
    }

    @Test
    public void gateWiringUsesMailCardNotPayingAndOwnScreenMarks() throws Exception {
        String tools = source("app/src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("mailSendCard(labels, viewId, unclear)"));
        assertTrue(tools.contains("ContactCard.mailDetails(mail)"));
        assertTrue(tools.contains("GateMemory.mailRefused(taskKey(), mail.key(), taskWords())"));
        assertTrue(tools.contains("GateMemory.rememberMailRefusal(taskKey(), mail.key(), taskWords())"));
        assertTrue(tools.contains("GateMemory.takeNotPaying(gateTask, gateScreen, gateControl)"));
        assertTrue(tools.contains("GateMemory.rememberNotPaying(gateTask, gateScreen, gateControl)"));
        assertTrue(tools.contains("SafetyMode.notPayingReply(r)"));
        assertTrue(tools.contains("mailto: link with address, subject"));

        String marks = source("app/src/main/java/app/maya/Marks.java");
        assertTrue(marks.contains("mayaOwnInFront()"));
        assertTrue(marks.contains("LEFT: Maya's own screen is in front"));

        String service = source("app/src/main/java/app/maya/MayaService.java");
        assertTrue(service.contains("if (front.equals(getPackageName())) {"));
        assertTrue(service.contains("marks.clear(\"LEFT: the user switched to another app before doing it.\");"));
    }
}
