package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Bug A: SMS and WhatsApp send detection through {@link ComposerSend} and {@link ApprovalRules}.
 * Trees use the same geometry {@link ScreenWalk#besideFilledMessage} as Tools.
 */
public class ComposerSendTest {

    private static final String WA = "com.whatsapp";
    private static final String GM = "com.google.android.apps.messaging";
    private static final String SM = "com.samsung.android.messaging";

    private static List<String> l(String... s) {
        return Arrays.asList(s);
    }

    private static boolean smsSend(boolean enter, boolean guard, boolean sendLike, List<String> labels,
                                   String viewId, boolean filled, boolean share) {
        return ComposerSend.isSend(SendRules.Channel.SMS, enter, guard, sendLike, labels, viewId, filled, share);
    }

    private static boolean waSend(boolean enter, boolean guard, boolean sendLike, List<String> labels,
                                  String viewId, boolean filled, boolean share) {
        return ComposerSend.isSend(SendRules.Channel.WHATSAPP, enter, guard, sendLike, labels, viewId, filled, share);
    }

    @Test
    public void mailAndEmptyChannelNeverUseComposerSend() {
        assertFalse(ComposerSend.isSend(SendRules.Channel.MAIL, true, true, true, l("Send"), "id/send", true, true));
        assertFalse(ComposerSend.isSend(SendRules.Channel.CALL, false, true, true, l("Send"), "id/send", true, false));
        assertFalse(ComposerSend.isSend(null, false, true, true, l("Send"), "id/send", true, false));
    }

    @Test
    public void unlabeledOrOddButtonBesideFilledBoxIsSendInGoogleSamsungAndWhatsApp() {
        for (SendRules.Channel ch : Arrays.asList(SendRules.Channel.SMS, SendRules.Channel.WHATSAPP)) {
            assertTrue(ch.name(), ComposerSend.isSend(ch, false, false, false, l(), null, true, false));
            assertTrue(ch.name(), ComposerSend.isSend(ch, false, false, false, l("→"), null, true, false));
            assertTrue(ch.name(), ComposerSend.isSend(ch, false, false, false, l(), "pkg:id/btn_xyz", true, false));
        }
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, GM, false,
                SendRules.Channel.SMS, l(), null, false, true, false, false));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, SM, false,
                SendRules.Channel.SMS, l("→"), "com.samsung.android.messaging:id/send_btn", false, true, false, false));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l(), "com.whatsapp:id/send", false, true, false, false));
    }

    @Test
    public void voiceLabelBesideFilledTextIsSendInEnglishHindiAndTamil() {
        String[] voice = {
                "record a voice message",
                "Hold to record a voice message",
                "Tap to record a voice message",
                "voice message",
                "Voice note",
                "आवाज़ संदेश",
                "वॉइस मैसेज",
                "குரல் செய்தி"
        };
        for (String label : voice) {
            assertTrue(label, ComposerSend.voiceHolding(l(label), null));
            assertTrue(label, waSend(false, false, false, l(label), "com.whatsapp:id/conversation_entry_action_button",
                    true, false));
            assertTrue(label, smsSend(false, false, false, l(label), GM + ":id/send_message_button_icon", true, false));
            assertEquals(label, ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, WA, false,
                    SendRules.Channel.WHATSAPP, l(label), "com.whatsapp:id/conversation_entry_action_button",
                    false, true, false, false));
            assertEquals(label, ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, GM, false,
                    SendRules.Channel.SMS, l(label), null, false, true, false, false));
            assertEquals(label, ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, SM, false,
                    SendRules.Channel.SMS, l(label), SM + ":id/compose_voice", false, true, false, false));
        }
    }

    @Test
    public void emptyBoxVoiceButtonStaysSilent() {
        assertFalse(waSend(false, false, false, l("record a voice message"),
                "com.whatsapp:id/conversation_entry_action_button", false, false));
        assertEquals(ApprovalRules.Kind.OTHER, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l("record a voice message"),
                "com.whatsapp:id/conversation_entry_action_button", false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER, ApprovalRules.classifyUnclassified(false, GM, false,
                SendRules.Channel.SMS, l("Hold to record a voice message"), null, false, false, false, false));
    }

    @Test
    public void sendIdAndLabeledSendAreSendEvenWithoutGeometry() {
        assertTrue(ComposerSend.voiceHolding(l(), "com.whatsapp:id/conversation_entry_action_button"));
        assertTrue(waSend(false, false, false, l(), "com.whatsapp:id/conversation_entry_action_button", true, false));
        assertTrue(ComposerSend.sendId("com.whatsapp:id/send"));
        assertTrue(ComposerSend.sendId(GM + ":id/send_button"));
        assertTrue(ComposerSend.sendId(SM + ":id/compose_send_btn"));
        assertTrue(waSend(false, false, false, l(), "com.whatsapp:id/send", false, false));
        assertTrue(smsSend(false, true, false, l("Send"), null, false, false));
        assertTrue(smsSend(false, false, true, l("भेजें"), null, false, false));
        assertTrue(waSend(false, false, true, l("அனுப்பு"), null, false, false));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l("Send"), "com.whatsapp:id/send", false, false, false, false));
    }

    @Test
    public void enterInSmsAndWhatsAppIsSend() {
        assertTrue(smsSend(true, false, false, l(), null, false, false));
        assertTrue(waSend(true, false, false, l(), null, false, false));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(true, GM, false,
                SendRules.Channel.SMS, l(), null, true, false, false, false));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(true, WA, false,
                SendRules.Channel.WHATSAPP, l(), null, true, false, false, false));
        assertFalse(ComposerSend.isSend(SendRules.Channel.MAIL, true, false, false, l(), null, true, false));
    }

    @Test
    public void shareOrPickerScreenWhereOneTapSends() {
        assertTrue(ComposerSend.sharePicker("Send to"));
        assertTrue(ComposerSend.sharePicker("Share"));
        assertTrue(ComposerSend.sharePicker("Share with"));
        assertTrue(ComposerSend.sharePicker("Forward to\u2026"));
        assertTrue(ComposerSend.sharePicker("Select conversation"));
        assertTrue(ComposerSend.sharePicker("Forward"));
        assertTrue(ComposerSend.sharePicker("भेजें"));
        assertTrue(ComposerSend.sharePicker("பகிர்"));
        assertFalse(ComposerSend.sharePicker("Anna Example"));
        assertFalse(ComposerSend.sharePicker(""));
        assertTrue(waSend(false, false, false, l("Anna Example"), null, false, true));
        assertTrue(smsSend(false, false, false, l(), SM + ":id/contact_row", false, true));
        assertFalse(waSend(false, false, false, l("Back"), null, false, true));
        assertFalse(smsSend(false, false, false, l("Cancel"), null, false, true));
        assertFalse(ComposerSend.pickerControlAsks(l("Search"), null, false, false));
        assertFalse(ComposerSend.pickerControlAsks(l(), null, true, false));
        assertFalse(ComposerSend.pickerControlAsks(l(), null, false, true));
        assertFalse(ComposerSend.pickerControlAsks(l("More options"), null, false, false));
        assertTrue(ComposerSend.pickerControlAsks(l("Anna Example"), null, false, false));

        // Picker rows named with navigation words, search_result_row id, or scrollable clickable rows ask
        // through both ComposerSend.isSend and ApprovalRules.classifyUnclassified as Tools calls them.
        String listRow = "android.widget.LinearLayout";
        String recycler = "androidx.recyclerview.widget.RecyclerView";
        String tabView = "com.google.android.material.tabs.TabLayout$TabView";
        assertTrue(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("More"), null,
                false, true, false, false, true, true, listRow, null));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l("More"), null, false, false, false, false, false, false, false,
                true, true, false, true, listRow, null));
        assertTrue(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("Search"), null,
                false, true, false, false, true, true, listRow, null));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l("Search"), null, false, false, false, false, false, false, false,
                true, true, false, true, listRow, null));
        assertTrue(ComposerSend.isSend(SendRules.Channel.SMS, false, false, false, l("Tab"), null,
                false, true, false, false, true, true, listRow, null));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, GM, false,
                SendRules.Channel.SMS, l("Tab"), null, false, false, false, false, false, false, false,
                true, true, false, true, listRow, null));
        assertTrue(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("Tab"), null,
                false, true, false, false, true, false, "android.widget.TextView", null));
        assertTrue(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("More"), null,
                false, true, false, false, true, false, "android.widget.TextView", null));
        assertTrue(ComposerSend.isSend(SendRules.Channel.SMS, false, false, false, l("Anna Example"),
                GM + ":id/search_result_row", false, true, false, false, true, true, listRow, null));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, GM, false,
                SendRules.Channel.SMS, l("Anna Example"), GM + ":id/search_result_row",
                false, false, false, false, false, false, false,
                true, true, false, true, listRow, null));
        // View id alone never silences.
        assertTrue(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l(),
                WA + ":id/back", false, true, false, false, true, false, "android.widget.ImageButton", null));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l(), WA + ":id/search_result_row",
                false, false, false, false, false, false, false,
                true, true, false, false, listRow, null));
        // Clickable row that reports scrollable asks; list container itself stays silent.
        assertTrue(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("Anna Example"),
                null, false, true, false, true, true, true, listRow, null));
        assertEquals(ApprovalRules.Kind.SEND, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l("Anna Example"), null,
                false, false, false, false, false, false, false,
                true, true, true, false, listRow, null));
        assertFalse(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l(),
                WA + ":id/list", false, true, false, true, false, false, recycler, null));
        assertEquals(ApprovalRules.Kind.OTHER, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l(), WA + ":id/list",
                false, false, false, false, false, false, false,
                true, false, true, false, recycler, null));
        // Real toolbar Search, Back, Hindi/Tamil nav words, editable fields, and tabs outside a list stay silent.
        assertFalse(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("Search"),
                WA + ":id/menuitem_search", false, true, false, false, true, false, "android.widget.Button", null));
        assertEquals(ApprovalRules.Kind.OTHER, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l("Search"), WA + ":id/menuitem_search",
                false, false, false, false, false, false, false,
                true, true, false, false, "android.widget.Button", null));
        assertFalse(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("Back"),
                WA + ":id/back", false, true, false, false, true, false, "android.widget.ImageButton", null));
        assertEquals(ApprovalRules.Kind.OTHER, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l("Back"), WA + ":id/back",
                false, false, false, false, false, false, false,
                true, true, false, false, "android.widget.ImageButton", null));
        assertFalse(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("पीछे"),
                null, false, true, false, false, true, false, "android.widget.ImageButton", null));
        assertFalse(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("தேடு"),
                null, false, true, false, false, true, false, "android.widget.ImageButton", null));
        assertFalse(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("Chats"),
                null, false, true, false, false, true, false, tabView, null));
        assertFalse(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("Chats"),
                null, false, true, false, false, true, false, "android.widget.LinearLayout", "tab"));
        assertTrue(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("Chats"),
                null, false, true, false, false, true, true, tabView, "tab"));
        assertEquals(ApprovalRules.Kind.OTHER, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l("Anna Example"), null,
                true, false, false, false, false, false, false,
                true, true, false, true, "android.widget.EditText", null));
        // Mixed label combining a nav word and a name asks.
        assertTrue(ComposerSend.isSend(SendRules.Channel.WHATSAPP, false, false, false, l("Back", "Anna Example"),
                null, false, true, false, false, true, false, "android.widget.Button", null));
    }

    @Test
    public void aChatNamedShareefIsNotAPicker() {
        assertFalse(ComposerSend.sharePicker("Shareef"));
        assertFalse(ComposerSend.sharePicker("Shareef", false));
        assertFalse(ComposerSend.sharePicker("Send to", true));
        assertTrue(SendRules.conversationTitleOnScreen(java.util.Collections.singletonList(
                new SendRules.TitleBit("com.whatsapp:id/conversation_contact_name", "Shareef", null, null))));
        assertFalse(waSend(false, false, false, l("Emoji"), "com.whatsapp:id/emoji_picker_btn", false, false));
    }

    @Test
    public void emojiAttachAndCameraBesideFilledStaySilent() {
        assertFalse(waSend(false, false, false, l("Emoji"), "com.whatsapp:id/emoji_picker_btn", true, false));
        assertFalse(waSend(false, false, false, l("Attach"), "com.whatsapp:id/input_attach_button", true, false));
        assertFalse(smsSend(false, false, false, l(), GM + ":id/camera_btn", true, false));
        assertEquals(ApprovalRules.Kind.OTHER, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l("Emoji"), "com.whatsapp:id/emoji_picker_btn", false, true, false, false));
        assertEquals(ApprovalRules.Kind.OTHER, ApprovalRules.classifyUnclassified(false, WA, false,
                SendRules.Channel.WHATSAPP, l("Emoji"), "com.whatsapp:id/emoji_picker_btn",
                false, true, false, false, false, false, true));
    }

    @Test
    public void filledBoxHintGoneIsBesideSendOnRealAppTrees() {
        ScreenWalk.Tree box = ScreenWalk.Tree.edit("hello from Maya", "id/entry", "", "text", 100, 1900, 800, 2000);
        ScreenWalk.Tree send = ScreenWalk.Tree.button("", "record a voice message",
                "com.whatsapp:id/conversation_entry_action_button", 820, 1910, 920, 1990);
        ScreenWalk.Tree root = ScreenWalk.Tree.win(0, 0, 1080, 1920, box, send);
        assertTrue(ScreenWalk.besideFilledMessage(send, root));
        ScreenWalk.Tree gmSend = ScreenWalk.Tree.button("", "", GM + ":id/send_message_button_icon",
                820, 1910, 920, 1990);
        ScreenWalk.Tree gm = ScreenWalk.Tree.win(0, 0, 1080, 1920,
                ScreenWalk.Tree.edit("caption on a picture", GM + ":id/compose_message_text", "", "text",
                        100, 1900, 800, 2000),
                gmSend);
        assertTrue(ScreenWalk.besideFilledMessage(gmSend, gm));
        ScreenWalk.Tree smSend = ScreenWalk.Tree.button("→", "", SM + ":id/send_btn", 820, 1910, 920, 1990);
        ScreenWalk.Tree sm = ScreenWalk.Tree.win(0, 0, 1080, 1920,
                ScreenWalk.Tree.edit("hi", SM + ":id/message_edit", "", "text", 100, 1900, 800, 2000),
                smSend);
        assertTrue(ScreenWalk.besideFilledMessage(smSend, sm));
        ScreenWalk.Tree empty = ScreenWalk.Tree.edit("", "id/entry", "Type a message", "text", 100, 1900, 800, 2000);
        assertFalse(ScreenWalk.besideFilledMessage(send, ScreenWalk.Tree.win(0, 0, 1080, 1920, empty, send)));
    }

    @Test
    public void preTapLogKeepsTheButtonWordsAndDropsNamesNumbersAndMessageText() {
        assertEquals("Send", ComposerSend.logButton(l("Send"), "id/send"));
        assertEquals("record a voice message", ComposerSend.logButton(l("record a voice message"), null));
        assertEquals("unlabeled", ComposerSend.logButton(l(), null));
        assertEquals("unlabeled", ComposerSend.logButton(l("Anna Example"), null));
        assertEquals("unlabeled", ComposerSend.logButton(l("555 010 1234"), null));
        assertEquals("unlabeled", ComposerSend.logButton(l("Al"), null));
        assertEquals("unlabeled", ComposerSend.logButton(l("12"), null));
        assertEquals("unlabeled", ComposerSend.logButton(l("Send 123"), null));
        assertNull(ComposerSend.safeLabel("Send 123"));
        assertNull(ComposerSend.safeLabel("123 Send"));
        assertNull(ComposerSend.safeLabel("Send 1"));
        assertNull(ComposerSend.safeLabel("Send!"));
        assertNull(ComposerSend.safeLabel("Send\u0967"));
        assertEquals("→", ComposerSend.logButton(l("→"), null));
        assertNull(ComposerSend.safeLabel("Al"));
        assertNull(ComposerSend.safeLabel("12"));
        assertEquals("send", ComposerSend.logButton(l(), "com.whatsapp:id/send"));
        assertNull(ComposerSend.safeLabel("555 010 1234"));
        assertNull(ComposerSend.safeLabel("Anna Example"));
        assertNull(ComposerSend.safeLabel("hello from Maya this is a long draft that must not be logged at all"));
        assertNull(ComposerSend.safeLabel("rb@example.com"));
        ComposerSend.note(l("Send"), "id/send");
        assertEquals("Send", ComposerSend.peek());
        assertEquals("Send", ComposerSend.take());
        assertNull(ComposerSend.take());
    }
}
