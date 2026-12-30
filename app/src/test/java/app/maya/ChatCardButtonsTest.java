package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/** Full-chat question answers match the floating chat: filled chip, gold outline, shared one-scroller card helper. */
public class ChatCardButtonsTest {
    @Test
    public void answersUseFilledChipAndGoldOutline() throws Exception {
        String style = TestFiles.read("src/main/java/app/maya/MayaChatStyle.java");
        assertTrue("outlined answers fill the chip colour, not the card",
                style.contains("styledButton(c, label, card2, color, 48, 16, Theme.withAlpha(accent, 0x40), 1)"));
        assertTrue("option buttons stay left-aligned and wrap",
                style.contains("b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL)")
                        && style.contains("b.setSingleLine(false)"));
        assertTrue("Skip, Type my own, Deny and Change get the same fill",
                style.contains("void paintCardChoice(Button b, int ink)"));
        String views = TestFiles.read("src/main/java/app/maya/CardViews.java");
        assertTrue("shared panel leaves the message box above the nav bar",
                views.contains("CardLayout.cardRoom(")
                        && views.contains("if (lp != null && lp.weight > 0f) continue"));
        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("full chat uses the shared card panel, shell and choice buttons",
                chat.contains("new CardViews.Panel(this, null)")
                        && chat.contains("new CardViews.Shell(this, chatStyle,")
                        && chat.contains("chatStyle.paintCardChoice(deny, chatStyle.err)")
                        && chat.contains("chatStyle.paintCardChoice(change, chatStyle.text)")
                        && chat.contains("chatStyle.paintCardChoice(skip, chatStyle.text)")
                        && chat.contains("chatStyle.paintCardChoice(own, chatStyle.text)"));
        assertTrue("answer spacing matches the floating chat",
                chat.contains("new CardViews.Choices(this, dp(this, 6), dp(this, 6), true)"));
    }
}
