package app.maya;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

import static org.junit.Assert.*;

/** AP-6 (saved answers per contact) and CS-1 (no call in a task that doesn't ask for one): SendRules. */
public class SendRulesTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    // ---------------------------------------------------------------- CS-1: calls only when asked

    @Test
    public void cs1_mailTask_refusesCall() {
        assertNotNull(SendRules.callRefusal("send a mail to rb@example.com with subject Hi", false));
        assertNotNull(SendRules.callRefusal("send an SMS to big friend: Test message from Maya, please ignore", false));
    }

    @Test
    public void cs1_callTask_mayCall() {
        assertNull(SendRules.callRefusal("call big friend", false));
        assertNull(SendRules.callRefusal("Please give big friend a call", false)); // "a call"
        assertNull(SendRules.callRefusal("video call big friend on WhatsApp", false));
        assertNull(SendRules.callRefusal("phone big friend", false));
    }

    @Test
    public void cs1_callWordInsideMessage_isNoCall() {
        assertNotNull(SendRules.callRefusal("text big friend saying call me later", false));
        assertNotNull(SendRules.callRefusal("WhatsApp big friend: \"call me when free\"", false));
    }

    @Test
    public void aRequestNotToCallIsNoRequest() {
        for (String no : new String[]{"Don't call Anna", "don\u2019t call Anna, text her", "dont ever call Anna", "Do not phone or ring Anna",
                "never call Anna", "text Anna without calling", "don't text or call Anna", "text Anna instead of calling",
                "Anna ko call mat karo"}) {
            assertNotNull(no, SendRules.callRefusal(no, true));
        }
        for (String yes : new String[]{"Don't forget to call Anna", "I want to call Anna", "Don't text Anna, call her", "don't text but call Anna",
                "Why don't you call Anna", "don't call Anna, call Bob", "urgent call to Anna"}) {
            assertNull(yes, SendRules.callRefusal(yes, true));
        }
        assertNotNull("not read in time", SendRules.callRefusal(null, true));
        assertNotNull(SendRules.callRefusal(" ", true));
    }

    @Test
    public void theNewestMessageAboutCallingDecides() {
        String then = SendRules.NEXT_MESSAGE;
        for (String no : new String[]{"don't call", "no, leave the call", "cancel that call please", "Just cancel the call", "no call"}) {
            assertNotNull(no, SendRules.callRefusal("call Anna" + then + no, true));
            assertNotNull(no, SendRules.callRefusal("call Anna" + then + no + then + "text her instead", true));
            assertNull(no, SendRules.callRefusal(no + then + "ok, call Anna now", true));
        }
        assertNull(SendRules.callRefusal("call Anna" + then + "be quick", true));
        assertNull(SendRules.callRefusal("Don't forget the call to Anna", true));
        assertNull(SendRules.callRefusal("Don\u2019t cancel the call to Anna", true));
        assertNull(SendRules.callRefusal("Do not skip the call to Anna", true));
    }

    @Test
    public void cs1_unknownTask_goesToCard() {
        assertNull(SendRules.callRefusal(null, false)); // a session outside Maya: the card asks
        assertNull(SendRules.callRefusal("  ", false));
    }

    // ---------------------------------------------------------------- AP-6: saved answers

    private SendRules.Store store() {
        return new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
    }

    @Test
    public void ap6_alwaysIsForOneContactWithOneNumber() {
        store().putAlways(SendRules.Channel.SMS, "Anna Example", "+15550101234");
        assertTrue(store().always(SendRules.Channel.SMS, "Anna Example", "+15550101234"));
        assertFalse(store().always(SendRules.Channel.CALL, "Anna Example", "+15550101234"));
        assertFalse(store().always(SendRules.Channel.SMS, "Anna Example", "+445550101234"));
        assertFalse(store().always(SendRules.Channel.SMS, "Bob Sample", "+15550101234"));
        assertFalse(store().always(SendRules.Channel.SMS, null, "+15550101234"));
        SendRules.Store.Rule r = store().all().get(0);
        assertEquals(SendRules.Channel.SMS.name(), r.app);
        store().remove(r.channel, r.key);
        assertTrue(store().all().isEmpty());
    }

    @Test
    public void ap6_oldAlwaysWithoutAppAsksAgainUntilATapCompletesIt() throws Exception {
        String key = java.net.URLEncoder.encode("=+15550101234", "UTF-8");
        String name = java.net.URLEncoder.encode("Anna Example", "UTF-8");
        java.nio.file.Files.write(new File(tmp.getRoot(), "rules.tsv").toPath(),
                ("v1\tSMS\tALWAYS\t" + key + "\t" + name + "\n").getBytes("UTF-8"));
        assertEquals(1, store().all().size());
        assertNull("old row has no app", store().all().get(0).app);
        assertFalse(store().always(SendRules.Channel.SMS, "Anna Example", "+15550101234"));
        store().putAlways(SendRules.Channel.SMS, "Anna Example", "+15550101234");
        assertEquals(1, store().all().size());
        assertEquals(SendRules.Channel.SMS.name(), store().all().get(0).app);
        assertTrue(store().always(SendRules.Channel.SMS, "Anna Example", "+15550101234"));
    }

    @Test
    public void ap6_neverIsPerContactAndChannelHoweverTheNumberIsWritten() {
        store().putNever(SendRules.Channel.CALL, "+91 5550101234");
        store().putNever(SendRules.Channel.SMS, "Anna Example");
        assertTrue(store().never(SendRules.Channel.CALL, "+44 5550101234"));
        assertFalse(store().never(SendRules.Channel.SMS, "+91 5550101234"));
        assertTrue(store().never(SendRules.Channel.SMS, "anna  example"));
        assertEquals(2, store().all().size());
    }

    @Test
    public void ap6_olderAnswersKeepTheirNeverButNotTheirAlways() throws Exception {
        String key = java.net.URLEncoder.encode(SendRules.key("+15550101234"), "UTF-8");
        java.nio.file.Files.write(new File(tmp.getRoot(), "rules.tsv").toPath(), ("v1\tSMS\tALWAYS\t" + key + "\tx\nv1\tWHATSAPP\tALWAYS\tanna\tAnna\n"
                + "broken\nv1\tCALL\tNEVER\t" + key + "\tx\n").getBytes("UTF-8"));
        assertEquals(1, store().all().size());
        assertTrue(store().never(SendRules.Channel.CALL, "+15550101234"));
        assertFalse(store().always(SendRules.Channel.SMS, "x", "+15550101234"));
    }
}
