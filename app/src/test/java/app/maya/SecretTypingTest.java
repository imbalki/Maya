package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Boxes for passwords, PINs, cards and codes are the person's to type in, however the app tells what they are. */
public class SecretTypingTest {
    private static ScreenWalk.Tree box(String words, String id, String hint, String type) {
        return ScreenWalk.Tree.edit(words, id, hint, type, 40, 500, 1040, 600);
    }

    private static boolean secret(ScreenWalk.Tree box, ScreenWalk.Tree... beside) {
        ScreenWalk.Tree[] all = Arrays.copyOf(beside, beside.length + 1);
        all[beside.length] = box;
        ScreenWalk.Tree.win(0, 0, 1080, 2340, all);
        return SecretTyping.secret(SecretTyping.names(box), box.inputType());
    }

    private static ScreenWalk.Tree above(String words) {
        return ScreenWalk.Tree.text(words, 40, 430, 600, 490);
    }

    @Test
    public void byItsOwnNameOrType() {
        for (String hint : new String[]{"Password", "Enter OTP", "Card number", "CVV", "UPI PIN", "Verification code", "MM/YY"}) {
            assertTrue(hint, secret(box("", "", hint, "text")));
        }
        assertTrue(secret(box("", "app:id/otp_input", "", "number")));
        assertTrue(secret(box("", "", "", "pin")));
        assertTrue(secret(box("", "", "", "password")));
    }

    @Test
    public void byWhatTheKeyboardsLineTells() {
        assertTrue(SecretTyping.secret(Collections.emptyList(), "", "password"));
        assertTrue(SecretTyping.secret(Collections.emptyList(), "text", "pin"));
        assertTrue(SecretTyping.secret(Arrays.asList("", null, "One time password"), "text", "text"));
        assertFalse(SecretTyping.secret(Arrays.asList("", null, "Note"), "text", "textMultiLine"));
    }

    @Test
    public void byTheLabelBesideIt() {
        for (String label : new String[]{"Card number", "Verification code", "Enter the code", "Password", "OTP"}) {
            assertTrue(label, secret(box("", "", "", "text"), above(label)));
            assertTrue(label + " left of it", secret(box("", "", "", "text"), ScreenWalk.Tree.text(label, 40, 520, 200, 580)));
            assertTrue(label + " in a group", secret(box("", "", "", "text"), ScreenWalk.Tree.group(0, 420, 1080, 495, above(label))));
        }
    }

    @Test
    public void ordinaryBoxesStayOrdinary() {
        for (String hint : new String[]{"Message", "Title", "Pin code", "PIN code", "Postal code", "Promo code", "Country code", "Add a comment", "Search"}) {
            assertFalse(hint, secret(box("", "", hint, "text")));
            assertFalse(hint, secret(box("", "", "", "text"), above(hint)));
        }
        assertFalse("what is written says nothing", secret(box("buy a card, ask for the code", "", "Note", "text")));
        assertFalse("a label further up is another box's", secret(box("", "", "", "text"), ScreenWalk.Tree.text("Card number", 40, 200, 600, 260)));
        assertFalse("a button is no label", secret(box("", "", "", "text"), ScreenWalk.Tree.button("Use password", 40, 430, 600, 490)));
        assertFalse("nor is a message in a chat", secret(box("", "", "Message", "text"),
                ScreenWalk.Tree.list(0, 0, 1080, 495, above("Your code is ready"))));
    }
}
