package app.maya;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** S2: phone-book names stay off the tool result; a Never under the shown title or the resolved name refuses. */
public class ContactCardTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void phoneBookNameBecomesThisContactInToolResults() {
        assertEquals("this contact", ContactCard.logName("Anna Example", true));
        assertEquals("Anna Example", ContactCard.logName("Anna Example", false));
        assertTrue(ContactCard.blockedNever("text", "Anna Example", true).contains("this contact"));
        assertFalse(ContactCard.blockedNever("text", "Anna Example", true).contains("Anna Example"));
        assertTrue(ContactCard.blockedNotConfirmed("WhatsApp message", "Anna Example", true).contains("this contact"));
        assertTrue(ContactCard.blockedNotApproved("text", "Anna Example", true, false).contains("this contact"));
        assertTrue(ContactCard.blockedNever("text", "Anna Example", false).contains("Anna Example"));
        assertTrue(ContactNames.decide("+91 555 010 1234",
                ContactNames.listBook(java.util.Collections.singletonList(
                        new ContactNames.Person("Anna Example", java.util.Collections.singletonList("+915550101234")))),
                ContactNames.Access.GRANTED, false).fromPhoneBook);
        assertFalse(ContactNames.decide("Anna Example", ContactNames.emptyBook(),
                ContactNames.Access.NOT_ASKED, false).fromPhoneBook);
    }

    @Test
    public void neverSavedUnderTheNumberBeforeStillRefuses() throws Exception {
        SendRules.Store s = new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
        s.put(SendRules.Channel.SMS, "+91 5550101234", SendRules.Choice.NEVER);
        assertTrue(ContactCard.neverRefuses(s, SendRules.Channel.SMS, "+91 555 010 1234", "Anna Example"));
        assertEquals("+91 555 010 1234", ContactCard.neverName(s, SendRules.Channel.SMS,
                "+91 555 010 1234", "Anna Example"));
        assertFalse(ContactCard.neverNameFromBook(s, SendRules.Channel.SMS, "+91 555 010 1234",
                "Anna Example", true));
        String blocked = ContactCard.blockedNever("text",
                ContactCard.neverName(s, SendRules.Channel.SMS, "+91 555 010 1234", "Anna Example"),
                ContactCard.neverNameFromBook(s, SendRules.Channel.SMS, "+91 555 010 1234", "Anna Example", true));
        assertTrue(blocked.contains("+91 555 010 1234"));
        assertFalse(blocked.contains("Anna Example"));
    }

    @Test
    public void neverUnderResolvedPhoneBookNameSaysThisContact() throws Exception {
        SendRules.Store s = new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
        s.put(SendRules.Channel.WHATSAPP, "Anna Example", SendRules.Choice.NEVER);
        assertTrue(ContactCard.neverRefuses(s, SendRules.Channel.WHATSAPP, "+91 5550101234", "Anna Example"));
        assertTrue(ContactCard.neverNameFromBook(s, SendRules.Channel.WHATSAPP, "+91 5550101234",
                "Anna Example", true));
        String blocked = ContactCard.blockedNever("WhatsApp message", "Anna Example", true);
        assertTrue(blocked.contains("this contact"));
        assertFalse(blocked.contains("Anna Example"));
    }
}
