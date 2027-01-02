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
    public void toolsCardComesBeforeTheMailAppOpensAndNoOldSendAllowanceRemains() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int card = tools.indexOf("String answer = svc.askConfirm(card, false);");
        int open = tools.indexOf("Intent i = new Intent(Intent.ACTION_SENDTO", card);
        assertTrue("card shown and approved before any mail app intent", card > 0 && open > card);
        assertTrue(tools.contains("MailFlow.composeCard("));
        assertTrue(tools.contains("MailFlow.mailOpenedInRun("));
        assertTrue(tools.contains("MailFlow.noteMailOpened("));
        assertTrue(tools.contains("webmailBlocked(svc, url)"));
        assertTrue(TestFiles.read("src/main/java/app/maya/BrowserTools.java")
                .contains("Tools.webmailBlocked(svc, url)"));
        String told = McpServer.INSTRUCTIONS;
        assertTrue(told, told.contains("shows the whole mail"));
        assertTrue(told, told.contains("leave the finished mail open"));
        assertTrue(told, told.contains("never open a mail website when a mail app is installed"));
    }
}


