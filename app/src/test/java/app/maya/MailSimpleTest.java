package app.maya;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Simple mail flow: the person presses Send; Maya opens a mailto compose and never presses Send in a mail app. */
public class MailSimpleTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static String source(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile() && path.startsWith("app/")) f = new File(path.substring(4));
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void mailtoParsesAddressSubjectBodyAndNeverShowsThemInTheStepLabel() throws Exception {
        MailFlow.Mailto m = MailFlow.parseMailto(
                "mailto:first@example.com,second@example.com?subject=Hi%20there&body=Line%201%0ALine%202");
        assertNotNull(m);
        assertEquals(2, m.addresses.length);
        assertEquals("first@example.com", m.addresses[0]);
        assertEquals("second@example.com", m.addresses[1]);
        assertEquals("Hi there", m.subject);
        assertEquals("Line 1\nLine 2", m.body);
        assertTrue(MailFlow.isMailto("mailto:name@example.com"));
        assertFalse(MailFlow.isMailto("https://example.com"));
        assertEquals("Opening a new mail", MailFlow.stepLabel(
                "mailto:secret@example.com?subject=Private&body=Secret"));
        assertFalse(MailFlow.stepLabel("mailto:secret@example.com?subject=Private&body=Secret")
                .contains("secret@example.com"));
        assertFalse(MailFlow.stepLabel("mailto:secret@example.com?subject=Private&body=Secret")
                .contains("Private"));
        assertFalse(MailFlow.stepLabel("mailto:secret@example.com?subject=Private&body=Secret")
                .contains("Secret"));
        assertEquals("Opening a new mail", ChatHub.describeTool("open_url",
                new org.json.JSONObject().put("url", "mailto:secret@example.com?subject=Private&body=Secret")));
        assertEquals("Opening a new mail", ChatHub.describeTool("open_url",
                new org.json.JSONObject().put("url", "mailto:secret@example.com?subject=Private&body=Secret"), true));

        String tools = source("app/src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("Intent.ACTION_SENDTO"));
        assertTrue(tools.contains("Intent.EXTRA_EMAIL"));
        assertTrue(tools.contains("Intent.EXTRA_SUBJECT"));
        assertTrue(tools.contains("Intent.EXTRA_TEXT"));
        assertTrue(tools.contains("String label = mail ? \"a new mail\" : url;"));
        assertTrue(tools.contains("Opened a new mail."));
        assertTrue(tools.contains("MailFlow.stepLabel(url)"));
        String hub = source("app/src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("MailFlow.stepLabel(url)"));
        String shell = source("app/src/main/java/app/maya/Shell.java");
        assertTrue(shell.contains("android.intent.action.SENDTO"));
        assertTrue(shell.contains("android.intent.extra.SUBJECT"));
        assertTrue(shell.contains("android.intent.extra.TEXT"));
    }

    @Test
    public void mailSendIsRecognizedByLabelOrIdOnlyInListedMailApps() {
        assertTrue(MailFlow.mailSend("com.google.android.gm", Arrays.asList("Send"), "x"));
        assertTrue(MailFlow.mailSend("com.google.android.gm", Arrays.asList(), "com.google.android.gm:id/send"));
        assertTrue(MailFlow.mailSend("com.microsoft.office.outlook", Arrays.asList("\u092d\u0947\u091c\u0947\u0902"), null));
        assertFalse(MailFlow.mailSend("com.google.android.gm", Arrays.asList("Continue"), "pkg:id/next"));
        assertFalse(MailFlow.mailSend("com.android.chrome", Arrays.asList("Send"), "pkg:id/send"));
        assertFalse(MailFlow.mailSend("in.amazon.mShop.android.shopping", Arrays.asList("Place order"), "pkg:id/place_order"));
        assertFalse(MailFlow.mailSend("com.google.android.gm", Arrays.asList("Add Cc/Bcc"), "pkg:id/add_cc"));
    }

    @Test
    public void mailSavedAlwaysNoLongerSkipsAndStaysInTheStore() throws Exception {
        SendRules.Store store = new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
        assertTrue(store.put(SendRules.Channel.MAIL, "name@example.com", SendRules.Choice.ALWAYS));
        assertEquals(SendRules.Choice.ALWAYS, store.get(SendRules.Channel.MAIL, "name@example.com"));
        assertFalse(SendRules.alwaysCounts(SendRules.Channel.MAIL, "send mail to name@example.com", "name@example.com"));
        String tools = source("app/src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("if (!enter && mailSendTarget(target, hit, pkg, labels, viewId)) return mailHandsOn(target, pkg);"));
        assertTrue(tools.contains("svc.askMailYourself"));
        assertTrue(tools.contains("MailFlow.refused(task, userRevision())"));
        String service = source("app/src/main/java/app/maya/MayaService.java");
        assertTrue(service.contains("MayaCards.next(MayaCards.Action.QUESTION);"));
        assertTrue(service.contains("WebDevices.questionOnPhone(this, question, options, true, stepDone)"));
    }

    @Test
    public void mailCardWordsAndPaymentWordsStayDistinct() throws Exception {
        String xml = source("app/src/main/res/values/strings_maya_safety.xml");
        assertTrue(xml.contains("<string name=\"maya_mail_yourself\">Your mail is ready. Check it, then tap Send yourself.</string>"));
        assertTrue(xml.contains("<string name=\"maya_mail_done\">Done</string>"));
        assertTrue(xml.contains("<string name=\"maya_mail_dont\">Don\\'t send</string>"));
        assertTrue(xml.contains("You pay in the store app"));
        assertTrue(xml.contains("Maya never pays"));
        assertTrue(SafetyMode.payStopped("ANSWER: \u201cDone\u201d").contains("Maya never pays"));
        // A shop's Place order is not a mail Send and keeps the payment words.
        assertFalse(MailFlow.mailSend("in.amazon.mShop.android.shopping", Arrays.asList("Place order"), "id/place_order"));
        assertTrue(SafetyMode.payTap(Arrays.asList("Place order")));
    }

    @Test
    public void dontSendLatchesUntilANewUserMessageAndDoneReadsTheScreenOnce() throws Exception {
        MailFlow.clearForTests();
        MailFlow.refuse("run-1", "1:100");
        assertTrue(MailFlow.refused("run-1", "1:100"));
        assertTrue(MailFlow.refused("run-1", "1:100"));
        assertFalse(MailFlow.refused("run-2", "1:100"));
        assertFalse(MailFlow.refused("run-1", "2:200")); // the user wrote something new
        assertFalse(MailFlow.refused("run-1", "1:100")); // the new message cleared the old latch
        assertTrue(MailFlow.refusedMessage().contains("said no"));
        assertTrue(MailFlow.refusedMessage().contains("Stop"));
        assertTrue(MailFlow.refusedMessage().contains("never presses") || MailFlow.refusedMessage().contains("did not press Send"));

        assertTrue(MailFlow.isDoneAnswer("ANSWER: \u201cDone\u201d", "Done"));
        assertFalse(MailFlow.isDoneAnswer("ANSWER: \u201cDon't send\u201d", "Done"));
        assertFalse(MailFlow.isDoneAnswer("NO ANSWER: the user closed the question.", "Done"));
        String sent = MailFlow.afterDone("A toast just showed: \"Message sent\"");
        assertTrue(sent, sent.contains("sent"));
        assertTrue(sent, sent.contains("mail app says"));
        assertTrue(MailFlow.afterDone("(A toast just showed: \"Sent\")").contains("sent"));
        String pressed = MailFlow.afterDone("Inbox\nSent\nMessages");
        assertTrue(pressed, pressed.contains("you pressed Send"));
        assertFalse(pressed, pressed.contains("the mail app says"));
        MailFlow.clearForTests();
    }
}
