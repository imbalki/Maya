package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Mail cleanup: dead one-tap Send state is gone and a run flag refuses a second draft in the same run. */
public class MailRunFlagTest {
    @Test
    public void openedMailRunFlagRefusesASecondDraftInTheSameRunOnly() {
        long now = System.currentTimeMillis();
        MailFlow.noteMailOpened("chat-one", "run-one", now);
        assertTrue(MailFlow.mailOpenedInRun("chat-one", "run-one"));
        assertFalse("another run may open its own mail", MailFlow.mailOpenedInRun("chat-one", "run-two"));
        assertFalse("another chat may open its own mail", MailFlow.mailOpenedInRun("chat-two", "run-one"));
    }

    @Test
    public void deadOneTapSendStateIsRemovedAndOpenMailUsesTheRunFlag() throws Exception {
        String mail = TestFiles.read("src/main/java/app/maya/MailFlow.java");
        for (String dead : new String[]{"PENDING", "static synchronized void approved(", "static synchronized void opened(",
                "takeUnreadSendTap", "takeApprovedSendTap", "hasOpenUnsentMail", "hasPendingMail", "hasMailWindow",
                "pendingPackage", "noteScreenshot", "afterSend", "sendChecked", "afterSendLine", "SEND_CANT_TAP",
                "UNREAD_SEND_MS"}) {
            assertFalse("old one-tap state gone: " + dead, mail.contains(dead));
        }
        assertTrue(mail.contains("static synchronized void noteMailOpened(String chat, String run, long now)"));
        assertTrue(mail.contains("static synchronized boolean mailOpenedInRun(String chat, String run)"));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        for (String dead : new String[]{"MailFlow.approved(", "MailFlow.opened(", "MailFlow.hasOpenUnsentMail(",
                "MailFlow.takeUnreadSendTap(", "MailFlow.takeApprovedSendTap(", "MailFlow.afterSend(", "MAIL_SEND_TAP",
                "mailTapResult", "mailWindowId"}) {
            assertFalse("dead caller gone: " + dead, tools.contains(dead));
        }
        int open = tools.indexOf("private String openMail(String url)");
        int end = tools.indexOf("/** Read one phone browser page", open);
        String body = tools.substring(open, end);
        assertTrue("second draft refused by run flag", body.contains("MailFlow.mailOpenedInRun(chat, run)"));
        int start = body.indexOf("svc.startActivity(i)");
        int flag = body.indexOf("MailFlow.noteMailOpened(chat, run, System.currentTimeMillis())");
        assertTrue("flag set after the approved mail actually opened", start > 0 && flag > start);
        assertTrue(body.contains("MailFlow.readyLine(app)"));
    }
}
