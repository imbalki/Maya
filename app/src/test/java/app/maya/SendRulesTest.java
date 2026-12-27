package app.maya;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/** AP-6 (send approvals per contact) and CS-1 (no call in a task that doesn't ask for one): SendRules. */
public class SendRulesTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static List<String> l(String... s) {
        return Arrays.asList(s);
    }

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

    @Test
    public void cs1_favouriteTileInRealDialer_mayCall() {
        assertTrue(SendRules.dialerTapMayCall("com.google.android.dialer", l("big friend"), false));
        assertTrue(SendRules.dialerTapMayCall("com.android.dialer", l("Asha", "Mobile"), false));
    }

    @Test
    public void cs1_dialerTabsKeysAndFields_dontCall() {
        assertFalse(SendRules.dialerTapMayCall("com.google.android.dialer", l("Favourites"), false));
        assertFalse(SendRules.dialerTapMayCall("com.google.android.dialer", l("5", "JKL"), false));
        assertFalse(SendRules.dialerTapMayCall("com.google.android.dialer", l("End call"), false));
        assertFalse(SendRules.dialerTapMayCall("com.google.android.dialer", l("Search contacts"), true));
    }

    @Test
    public void cs1_onlyRealDialers() { // r29: not every app whose package ends in "contacts" or "dialer"
        assertFalse(SendRules.dialerTapMayCall("com.example.mycontacts", l("big friend"), false));
        assertFalse(SendRules.dialerTapMayCall("com.google.android.keep", l("big friend"), false));
        assertFalse(SendRules.dialer("com.google.android.contacts"));
    }

    @Test
    public void cs1_callButtons() {
        assertTrue(SendRules.callButton("com.whatsapp", l("Voice call"), null));
        assertTrue(SendRules.callButton("com.whatsapp", l("Video call"), null));
        assertTrue(SendRules.callButton("com.google.android.apps.messaging", l("Call"), null));
        assertTrue(SendRules.callButton("com.google.android.dialer", l("Call big friend"), null));
        assertTrue(SendRules.callButton("com.whatsapp", Collections.<String>emptyList(), "com.whatsapp:id/voice_call"));
    }

    @Test
    public void cs1_notCallButtons() {
        assertFalse(SendRules.callButton("com.google.android.apps.messaging", l("Send"), null));
        assertFalse(SendRules.callButton("com.google.android.dialer", l("Call history"), null));
        assertFalse(SendRules.callButton("com.google.android.dialer", l("Calls"), null));
        assertFalse(SendRules.callButton("com.whatsapp", l("call me later"), null));
        assertFalse(SendRules.callButton("com.google.android.keep", l("Call"), null)); // a note's title
        assertFalse(SendRules.callButton("com.google.android.keep", Collections.<String>emptyList(),
                "com.google.android.keep:id/speed_dial_create_close_button")); // phone test 24
    }

    @Test
    public void ap6_aTextOrACallHasNoAlways() {
        assertFalse(SendRules.alwaysCounts(SendRules.Channel.CALL));
        assertFalse(SendRules.alwaysCounts(SendRules.Channel.SMS));
        assertTrue(SendRules.alwaysCounts(SendRules.Channel.WHATSAPP));
        for (SendRules.Channel ch : new SendRules.Channel[]{SendRules.Channel.CALL, SendRules.Channel.SMS}) {
            assertFalse(SendRules.options(ch, false).contains(SendRules.ALWAYS));
            assertTrue(SendRules.options(ch, false).contains(SendRules.NEVER));
        }
        assertEquals(SendRules.options(false), SendRules.options(SendRules.Channel.WHATSAPP, false));
    }

    // ---------------------------------------------------------------- AP-6: who it goes to

    @Test
    public void ap6_channels() {
        assertEquals(SendRules.Channel.WHATSAPP, SendRules.channelOf("com.whatsapp"));
        assertEquals(SendRules.Channel.SMS, SendRules.channelOf("com.google.android.apps.messaging"));
        assertEquals(SendRules.Channel.MAIL, SendRules.channelOf("com.google.android.gm"));
        assertEquals(SendRules.Channel.CALL, SendRules.channelOf("com.google.android.dialer"));
        assertNull(SendRules.channelOf("com.android.chrome"));
        assertTrue(SendRules.messaging("com.whatsapp"));
        assertTrue(SendRules.messaging("org.telegram.messenger"));
        assertTrue(SendRules.messaging("org.thoughtcrime.securesms"));
        assertTrue(SendRules.messaging("com.facebook.orca"));
        assertFalse(SendRules.messaging("com.android.chrome"));
        assertFalse(SendRules.messaging("com.phonepe.app"));
    }

    @Test
    public void ap6_titleContact_oneNameOnly() {
        assertEquals("big friend", SendRules.titleContact(Arrays.asList(
                new String[]{"com.whatsapp:id/conversation_contact_name", "big friend"},
                new String[]{"com.whatsapp:id/conversation_contact_status", "online"})));
        assertNull(SendRules.titleContact(Arrays.asList( // a list of chats: no single contact
                new String[]{"com.whatsapp:id/contact_name", "Asha"},
                new String[]{"com.whatsapp:id/contact_name", "Ravi"})));
        assertNull(SendRules.titleContact(Collections.singletonList(new String[]{"com.whatsapp:id/contact_name", "online"})));
    }

    @Test
    public void ap6_vagueRecipients() {
        assertTrue(SendRules.vague(null));
        assertTrue(SendRules.vague("a@x.com, b@y.com"));
        assertTrue(SendRules.vague("Family group"));
        assertTrue(SendRules.vague("Big Frien\u2026"));
        assertTrue(SendRules.vague("Broadcast list"));
        assertTrue(SendRules.groupish("Broadcast list"));
        assertTrue(SendRules.groupish("Team"));
        assertFalse(SendRules.vague("big friend"));
        assertFalse(SendRules.vague("rb@example.com"));
        assertFalse(SendRules.groupish("Anna Example"));
    }

    @Test
    public void titleFromBitsKeepsVisibleTextAndMayCompleteFromDescription() {
        SendRules.TitlePick cut = SendRules.titlePick(java.util.Collections.singletonList(
                new SendRules.TitleBit("com.whatsapp:id/conversation_contact_name", "Anna Exa\u2026",
                        "Anna Example", null)));
        assertEquals("Anna Exa\u2026", cut.shown);
        assertEquals("Anna Example", cut.completed);
        assertEquals("Anna Exa\u2026", SendRules.titleFromBits(java.util.Collections.singletonList(
                new SendRules.TitleBit("com.whatsapp:id/conversation_contact_name", "Anna Exa\u2026",
                        "Anna Example", null))));
        assertEquals("Anna Example", SendRules.preferUncut("Anna Exa\u2026", "Anna Example"));
        assertTrue(SendRules.cutShort("Anna Exa\u2026"));
        assertFalse(SendRules.cutShort("Anna Example"));
        assertEquals("Anna Exa", SendRules.visiblePrefix("Anna Exa\u2026"));
        assertNull(SendRules.completeCutName("Anna", "Video call Anna"));
        assertEquals("Anna Example", SendRules.completeCutName("Anna Exa\u2026", "Anna Example"));
        assertNull(SendRules.completeCutName("Anna\u2026", "Anna\u2026 Business account"));
        assertNull(SendRules.completeCutName("Anna\u2026", "Anna, Ravi"));
        assertEquals("Anna Online", SendRules.cleanName("Anna Online"));
    }

    @Test
    public void ap6_vagueCard_hasNoAlways() {
        assertEquals(l("This time", "Always", "Never"), SendRules.options(false));
        assertEquals(l("This time", "Don't"), SendRules.options(true));
    }

    @Test
    public void ap6_mailRecipients() {
        assertEquals(l("rb@example.com"), SendRules.mailRecipients(l("RB Krishna <RB@example.com>", "rb@example.com")));
        assertEquals(2, SendRules.mailRecipients(l("a@x.com", "b@y.org")).size());
    }

    @Test
    public void ap6_pickedAnswer() {
        assertEquals("Always", SendRules.picked("ANSWER: \u201cAlways\u201d"));
        assertNull(SendRules.picked("ANSWER (typed by the user): \u201cno\u201d"));
        assertNull(SendRules.picked("NO ANSWER: the user closed the question."));
    }

    // ---------------------------------------------------------------- AP-6: saved answers

    @Test
    public void ap6_alwaysIsPerContactAndChannel() throws Exception {
        SendRules.Store s = new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
        assertTrue(s.put(SendRules.Channel.SMS, "Big Friend", SendRules.Choice.ALWAYS));
        assertEquals(SendRules.Choice.ALWAYS, s.get(SendRules.Channel.SMS, "big friend"));
        assertEquals(SendRules.Choice.ALWAYS, s.get(SendRules.Channel.SMS, "~Big Friend \uD83D\uDE0A"));
        assertNull(s.get(SendRules.Channel.WHATSAPP, "big friend")); // another channel asks again
        assertNull(s.get(SendRules.Channel.CALL, "big friend"));
        assertNull(s.get(SendRules.Channel.SMS, "Asha")); // another contact asks again
    }

    @Test
    public void ap6_neverReplacesAlways_andForget() throws Exception {
        File f = new File(tmp.getRoot(), "rules.tsv");
        SendRules.Store s = new SendRules.Store(f);
        s.put(SendRules.Channel.WHATSAPP, "big friend", SendRules.Choice.ALWAYS);
        s.put(SendRules.Channel.WHATSAPP, "Big Friend", SendRules.Choice.NEVER);
        assertEquals(1, s.all().size());
        assertEquals(SendRules.Choice.NEVER, new SendRules.Store(f).get(SendRules.Channel.WHATSAPP, "big friend")); // kept on disk
        s.remove(SendRules.Channel.WHATSAPP, SendRules.key("big friend"));
        assertNull(s.get(SendRules.Channel.WHATSAPP, "big friend"));
    }

    @Test
    public void ap6_vagueNeverKept() throws Exception {
        SendRules.Store s = new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
        assertFalse(s.put(SendRules.Channel.MAIL, "a@x.com, b@y.com", SendRules.Choice.ALWAYS));
        assertFalse(s.put(SendRules.Channel.SMS, null, SendRules.Choice.ALWAYS));
        assertTrue(s.all().isEmpty());
    }

    @Test
    public void ap6_numbersCompareByLastTenDigits() throws Exception {
        SendRules.Store s = new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
        s.put(SendRules.Channel.CALL, "+91 5550101234", SendRules.Choice.NEVER);
        assertEquals(SendRules.Choice.NEVER, s.get(SendRules.Channel.CALL, "+44 5550101234"));
        assertTrue(s.neverApplies(SendRules.Channel.CALL, "+44 5550101234"));
        SendRules.Store always = new SendRules.Store(new File(tmp.getRoot(), "always.tsv"));
        always.put(SendRules.Channel.CALL, "+91 5550101234", SendRules.Choice.ALWAYS);
        assertEquals(SendRules.Choice.ALWAYS, always.get(SendRules.Channel.CALL, "+44 5550101234"));
        assertFalse(always.alwaysApplies(SendRules.Channel.CALL, "+44 5550101234",
                ContactNames.PLUS_ONLY, null));
        assertTrue(always.alwaysApplies(SendRules.Channel.CALL, "+91 555 010 1234",
                ContactNames.PLUS_ONLY, null));
    }

    @Test
    public void storeChecksAllRecordsForAKeyNeverWinsAndAnyFullAlwaysMatches() throws Exception {
        File mixed = new File(tmp.getRoot(), "mixed.tsv");
        String key = SendRules.key("+91 5550101234");
        String encodedKey = java.net.URLEncoder.encode(key, "UTF-8");
        try (java.io.Writer w = new java.io.OutputStreamWriter(
                new java.io.FileOutputStream(mixed), java.nio.charset.StandardCharsets.UTF_8)) {
            // ALWAYS precedes NEVER with the same last-10-digit key.
            w.write("v1\tCALL\tALWAYS\t" + encodedKey + "\t"
                    + java.net.URLEncoder.encode("+91 5550101234", "UTF-8") + "\n");
            w.write("v1\tCALL\tNEVER\t" + encodedKey + "\t"
                    + java.net.URLEncoder.encode("+44 5550101234", "UTF-8") + "\n");
            // Two ALWAYS records on SMS with the same last-10-digit key; second one matches +91.
            w.write("v1\tSMS\tALWAYS\t" + encodedKey + "\t"
                    + java.net.URLEncoder.encode("+44 5550101234", "UTF-8") + "\n");
            w.write("v1\tSMS\tALWAYS\t" + encodedKey + "\t"
                    + java.net.URLEncoder.encode("+91 5550101234", "UTF-8") + "\n");
        }
        SendRules.Store s = new SendRules.Store(mixed);
        assertEquals(SendRules.Choice.NEVER, s.get(SendRules.Channel.CALL, "+91 5550101234"));
        assertTrue(s.neverApplies(SendRules.Channel.CALL, "+91 5550101234"));
        assertFalse(s.alwaysApplies(SendRules.Channel.CALL, "+91 5550101234", ContactNames.PLUS_ONLY, null));
        assertEquals(SendRules.Choice.ALWAYS, s.get(SendRules.Channel.SMS, "+91 5550101234"));
        assertTrue(s.alwaysApplies(SendRules.Channel.SMS, "+91 555 010 1234", ContactNames.PLUS_ONLY, null));
        assertTrue(s.alwaysApplies(SendRules.Channel.SMS, "+44 555 010 1234", ContactNames.PLUS_ONLY, null));
        assertFalse(s.alwaysApplies(SendRules.Channel.SMS, "+1 555 010 1234", ContactNames.PLUS_ONLY, null));
    }
}
