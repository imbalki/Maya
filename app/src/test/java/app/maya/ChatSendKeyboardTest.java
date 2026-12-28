package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Full chat hides the keyboard after a successful send from the button or the keyboard's send key. */
public class ChatSendKeyboardTest {
    @Test
    public void sendHidesKeyboardOnlyAfterSuccess() throws Exception {
        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        String send = method(chat, "private void send() {");
        int err = send.indexOf("if (err != null)");
        int hide = send.indexOf("hideComposerKeyboard();");
        assertTrue("send hides the keyboard after a successful sendFromUser", err >= 0 && hide > err);
        assertTrue("a failed send keeps the keyboard", send.indexOf("return;", err) < hide);
        String spoken = method(chat, "private void sendSpoken(Object[] snap) {");
        assertFalse("voice send keeps its own path", spoken.contains("hideComposerKeyboard()"));
        String change = method(chat, "private void askChange(LinearLayout card, LinearLayout btns, boolean answering");
        assertFalse("card-answer typing keeps the keyboard", change.contains("hideComposerKeyboard()"));
        assertTrue("the keyboard's send key sends",
                chat.contains("IME_ACTION_SEND")
                        && chat.contains("id == android.view.inputmethod.EditorInfo.IME_ACTION_SEND"));
    }

    private static String method(String src, String sig) {
        int at = src.indexOf(sig);
        assertTrue(sig, at >= 0);
        int depth = 0;
        for (int i = at; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return src.substring(at, i + 1);
            }
        }
        return src.substring(at);
    }
}
