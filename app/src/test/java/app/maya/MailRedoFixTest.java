package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Fault 1: the whole mail is shown on Maya's card first, corrected there, opened once after approval, sent once. */
public class MailRedoFixTest {
    private static MailFlow.Draft draft(String to, String subject, String body) {
        return new MailFlow.Draft(Arrays.asList(to), Collections.<String>emptyList(),
                Collections.<String>emptyList(), false, true, subject, body, Boolean.FALSE,
                Collections.<String>emptyList());
    }

    @Test
    public void wholeMailShownOnOwnCardWithFullAddressSubjectBodyAndLinks() {
        MailFlow.Mailto m = MailFlow.parseMailto(
                "mailto:alice@example.com?subject=Class%20timing&body=Join%20https://example.org/class%20at%206");
        assertNull(MailFlow.problem(m));
        String card = MailFlow.composeCard("Gmail", m);
        assertTrue(card, card.contains("To: alice@example.com"));
        assertTrue(card, card.contains("Subject: Class timing"));
        assertTrue(card, card.contains("Body:\nJoin https://example.org/class at 6"));
        assertTrue(card, card.contains("Links: https://example.org/class"));
        assertEquals(Arrays.asList("https://example.org/class"), MailFlow.linksIn(m.body));

        MailFlow.Mailto named = MailFlow.parseMailto("mailto:Alice%20%3Calice@example.com%3E?subject=Hi&body=Hello");
        assertNull(MailFlow.problem(named));
        assertTrue(MailFlow.composeCard("Gmail", named).contains("To: Alice <alice@example.com>"));

        assertNotNull("a name without a full address is asked for", MailFlow.problem(MailFlow.parseMailto("mailto:Alice")));
        assertNotNull("no recipient at all is asked for", MailFlow.problem(MailFlow.parseMailto("mailto:?subject=Hi")));
        assertTrue(MailFlow.hasFullAddress("alice@example.com"));
        assertFalse(MailFlow.hasFullAddress("Alice"));
    }

    @Test
    public void approvedSendTapWorksOnceOnlyForExactMailInTheOpenedComposeWindow() {
        long t = System.currentTimeMillis();
        MailFlow.Mailto m = MailFlow.parseMailto("mailto:alice@example.com?subject=Hi&body=Hello%20there");

        // Unreadable compose window: only the exact opened window, top-right Send area, fresh screenshot, once
        MailFlow.approved("c-u", "r-u", "com.google.android.gm", m, t);
        assertFalse("not opened yet", MailFlow.takeUnreadSendTap("c-u", "r-u", "com.google.android.gm",
                7, 950, 80, 1000, 2000, t));
        MailFlow.opened("c-u", "r-u", 7, t + 100);
        MailFlow.noteScreenshot("c-u", "r-u", t + 150);
        assertFalse("another window stays refused", MailFlow.takeUnreadSendTap("c-u", "r-u", "com.google.android.gm",
                8, 950, 80, 1000, 2000, t + 200));
        assertTrue("one Send tap in the opened compose window", MailFlow.takeUnreadSendTap("c-u", "r-u",
                "com.google.android.gm", 7, 950, 80, 1000, 2000, t + 200));
        assertFalse("a second tap is refused", MailFlow.takeUnreadSendTap("c-u", "r-u", "com.google.android.gm",
                7, 950, 80, 1000, 2000, t + 300));
        assertFalse("no approval means refused", MailFlow.takeUnreadSendTap("c-none", "r-none", "com.google.android.gm",
                7, 950, 80, 1000, 2000, t + 200));

        MailFlow.approved("c-old", "r-old", "com.google.android.gm", m, t);
        MailFlow.opened("c-old", "r-old", 9, t);
        MailFlow.noteScreenshot("c-old", "r-old", t + 10);
        assertFalse("an old compose window is refused", MailFlow.takeUnreadSendTap("c-old", "r-old",
                "com.google.android.gm", 9, 950, 80, 1000, 2000, t + 10 * 60_000L));

        // Readable compose window: the exact approved mail goes once; a changed mail asks again
        MailFlow.approved("c-r", "r-r", "com.google.android.gm", m, t);
        MailFlow.opened("c-r", "r-r", 10, t + 100);
        assertFalse("wrong app", MailFlow.takeApprovedSendTap("c-r", "r-r", "com.other.mail", 10,
                draft("alice@example.com", "Hi", "Hello there"), t + 200));
        assertFalse("body changed after approval asks again", MailFlow.takeApprovedSendTap("c-r", "r-r",
                "com.google.android.gm", 10, draft("alice@example.com", "Hi", "Hello changed"), t + 200));
        assertFalse("the dropped approval cannot be reused", MailFlow.hasPendingMail("c-r", "r-r"));

        MailFlow.approved("c-ok", "r-ok", "com.google.android.gm", m, t);
        MailFlow.opened("c-ok", "r-ok", 11, t + 100);
        assertFalse("subject changed after approval asks again", MailFlow.takeApprovedSendTap("c-ok", "r-ok",
                "com.google.android.gm", 11, draft("alice@example.com", "Other", "Hello there"), t + 200));

        MailFlow.approved("c-yes", "r-yes", "com.google.android.gm", m, t);
        MailFlow.opened("c-yes", "r-yes", 12, t + 100);
        assertTrue("exact approved mail goes once", MailFlow.takeApprovedSendTap("c-yes", "r-yes",
                "com.google.android.gm", 12, draft("alice@example.com", "Hi", "Hello there"), t + 200));
        assertFalse("only once", MailFlow.takeApprovedSendTap("c-yes", "r-yes",
                "com.google.android.gm", 12, draft("alice@example.com", "Hi", "Hello there"), t + 300));
    }

    @Test
    public void secondDraftIsBlockedUntilTheOpenOneWentAndSendCheckReportsHonestly() {
        long t = System.currentTimeMillis();
        MailFlow.Mailto m = MailFlow.parseMailto("mailto:alice@example.com?subject=Hi&body=Hello");
        MailFlow.approved("c2", "r2", "com.google.android.gm", m, t);
        MailFlow.opened("c2", "r2", 20, t + 100);
        assertTrue("unsent open draft blocks a second draft", MailFlow.hasOpenUnsentMail("c2", "r2", t + 200));
        assertTrue(MailFlow.hasMailWindow("c2", "r2", 20));
        assertFalse(MailFlow.hasMailWindow("c2", "r2", 21));
        MailFlow.sendChecked("c2", "r2", MailFlow.Sent.SENT);
        assertFalse("once sent a later mail may open", MailFlow.hasOpenUnsentMail("c2", "r2", t + 300));

        assertEquals(MailFlow.Sent.SENT,
                MailFlow.afterSend(Arrays.asList("Inbox", "Message sent"), false, true));
        assertEquals(MailFlow.Sent.NOT_SENT,
                MailFlow.afterSend(Arrays.asList("Compose", "Subject Hi"), true, true));
        assertEquals(MailFlow.Sent.SENT, MailFlow.afterSend(Arrays.asList("Inbox"), false, true));
        assertEquals(MailFlow.Sent.UNKNOWN, MailFlow.afterSend(Arrays.asList("Home"), false, false));
        assertTrue(MailFlow.afterSendLine(MailFlow.Sent.SENT).contains("sent"));
        assertTrue(MailFlow.afterSendLine(MailFlow.Sent.NOT_SENT).contains("Leave it open"));
    }

    @Test
    public void mailWebsiteIsBlockedWhenAMailAppIsInstalled() {
        assertTrue(MailFlow.isWebmailUrl("https://mail.google.com/mail/u/0/#inbox"));
        assertTrue(MailFlow.isWebmailUrl("https://gmail.com"));
        assertTrue(MailFlow.isWebmailUrl("https://outlook.live.com/mail/0/"));
        assertTrue(MailFlow.isWebmailUrl("https://proton.me/mail"));
        assertFalse(MailFlow.isWebmailUrl("https://example.com/mail"));
        assertFalse(MailFlow.isWebmailUrl("mailto:alice@example.com"));
        assertEquals("com.google.android.gm", MailFlow.mailAppFor(
                Arrays.asList("com.example.notes", "com.google.android.gm")));
        assertNull(MailFlow.mailAppFor(Collections.<String>emptyList()));
        assertTrue(MailFlow.anyMailApp(Collections.singletonList("com.google.android.gm")));
        assertFalse(MailFlow.anyMailApp(Collections.singletonList("com.example.notes")));
    }

    @Test
    public void toolsCardComesBeforeTheMailAppOpensAndGuardUsesTheSingleSendAllowance() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int card = tools.indexOf("String answer = svc.askConfirm(card, false);");
        int open = tools.indexOf("Intent i = new Intent(Intent.ACTION_SENDTO", card);
        assertTrue("card shown and approved before any mail app intent", card > 0 && open > card);
        assertTrue(tools.contains("MailFlow.composeCard("));
        assertTrue(tools.contains("MailFlow.hasOpenUnsentMail("));
        assertTrue(tools.contains("MailFlow.takeUnreadSendTap("));
        assertTrue(tools.contains("MailFlow.takeApprovedSendTap("));
        assertTrue(tools.contains("MailFlow.afterSend("));
        assertTrue(tools.contains("webmailBlocked(svc, url)"));
        assertTrue(TestFiles.read("src/main/java/app/maya/BrowserTools.java")
                .contains("Tools.webmailBlocked(svc, url)"));
        String told = McpServer.INSTRUCTIONS;
        assertTrue(told, told.contains("shows the whole mail"));
        assertTrue(told, told.contains("leave the finished mail open"));
        assertTrue(told, told.contains("never open a mail website when a mail app is installed"));
    }
}

