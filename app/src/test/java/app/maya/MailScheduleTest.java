package app.maya;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;

/** Schedule send asks at the tap that fixes the time; Resend is a Send; moving between header fields asks nothing. */
public class MailScheduleTest {
    private static final String GM = "com.google.android.gm";

    @Test
    public void resendAndSendAgainAreSend() {
        for (String l : new String[]{"Resend", "Re-send", "Send again", "Resend button"}) {
            assertTrue(l, MailFlow.isSendLabel(l));
            assertTrue(l, MailFlow.mailSend(GM, Arrays.asList(l), null));
        }
        assertTrue(MailFlow.mailSend(GM, null, GM + ":id/resend"));
        assertTrue(MailFlow.mailSend(GM, null, GM + ":id/send_again"));
        assertFalse(MailFlow.isSendLabel("Sent"));
        assertFalse(MailFlow.isSendLabel("Resend code later"));
    }

    @Test
    public void nextDoneOrGoInToOrSubjectOnlyMovesOn() {
        assertTrue(MailFlow.headerField(GM + ":id/subject", "Subject", null));
        assertTrue(MailFlow.headerField(GM + ":id/to", null, null));
        assertTrue(MailFlow.headerField(null, "To", null));
        assertTrue(MailFlow.headerField(GM + ":id/peoplekit_autocomplete_cc", null, null));
        assertFalse(MailFlow.headerField(GM + ":id/body", "Compose email", null));
        assertFalse(MailFlow.headerField(null, "Compose email", null));

        for (String key : new String[]{"Next", "Done", "Go", "Enter", "Return"}) {
            assertFalse(key, MailFlow.mailKeyboardSend(GM, true, Arrays.asList(key), null, false, true));
        }
        assertFalse("unnamed action key in Subject", MailFlow.mailKeyboardSend(GM, true, null,
                "com.google.android.inputmethod.latin:id/key_pos_ime_action", false, true));
        assertTrue("a key that says Send still asks", MailFlow.mailKeyboardSend(GM, true, Arrays.asList("Send"), null, false, true));
        // in the body, Done and Go still ask
        assertTrue(MailFlow.mailKeyboardSend(GM, true, Arrays.asList("Done"), null, false, false));
        assertTrue(MailFlow.mailKeyboardSend(GM, true, Arrays.asList("Go"), null, false, false));
        // Enter through type_text in To or Subject moves on; in the body it asks
        assertFalse(MailFlow.mailEnterNeedsCard(GM, false, true));
        assertTrue(MailFlow.mailEnterNeedsCard(GM, false, false));
    }

    @Test
    public void theTimeChoiceIsTheSendAndTheCardSaysTheTime() {
        java.util.List<String> sheet = Arrays.asList("Schedule send", "Tomorrow morning", "Dec 31, 8:00 AM",
                "Monday morning", "Jan 4, 8:00 AM", "Pick date & time");
        String when = MailFlow.scheduleAt("Tomorrow morning, Dec 31, 8:00 AM", "Tomorrow morning", sheet);
        assertEquals("Tomorrow morning, Dec 31, 8:00 AM", when);
        assertNull("Pick date & time only opens the picker", MailFlow.scheduleAt("Pick date & time", "Pick date & time", sheet));
        assertNull("not on the Schedule send sheet", MailFlow.scheduleAt("Tomorrow morning", "Tomorrow morning",
                Arrays.asList("Inbox", "Tomorrow morning")));
        assertNull("an ordinary row", MailFlow.scheduleAt("Cancel", "Cancel", sheet));

        // the picker's own Schedule send button: the date and time it shows
        assertEquals("Dec 31, 2026, 8:00 AM", MailFlow.scheduleAt("Schedule send", "Schedule send",
                Arrays.asList("Pick date & time", "Dec 31, 2026", "8:00 AM", "Cancel", "Schedule send")));
        assertEquals(MailFlow.UNKNOWN_TIME, MailFlow.scheduleAt("Schedule send", "Schedule send",
                Arrays.asList("Schedule send", "Settings", "Help")));

        String card = MailFlow.withScheduleTime("Gmail\nTo: alice@example.com", when);
        assertEquals("Gmail\nTo: alice@example.com\nSchedule send: Tomorrow morning, Dec 31, 8:00 AM", card);
        assertEquals("no time: the card as it was", "Gmail", MailFlow.withScheduleTime("Gmail", null));
    }

    @Test
    public void toolsAsksAtTheTimeTapAndPutsTheTimeOnTheCard() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("String scheduleAt = scheduleAt(pkg, named);"));
        assertTrue(tools.contains("boolean isMailSend = scheduleAt != null ||"));
        assertTrue(tools.contains("String place = s != null && s.app != null ? appNameOf(s.app) : frontName();"));
        assertTrue(tools.contains("MailFlow.withScheduleTime(sendCardText(place, s, quote), SCHEDULE_AT.get())"));
        assertTrue(tools.contains("SCHEDULE_AT.set(scheduleAt);"));
        assertTrue("keyboard keys know the header field", tools.contains("n.getViewIdResourceName(), search, header);"));
        assertTrue("type_text Enter knows the header field", tools.contains("MailFlow.mailEnterNeedsCard(pkg, nowSearch, !web && MailFlow.headerField("));
    }
}
