package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Every way into a chat uses Maya's look (A): floating bubble, Share to Maya, chat sheets, live bar. */
public class MayaChatWaysTest {
    private static File file(String rel) {
        File f = new File(rel);
        if (f.isFile()) return f;
        return new File("app/" + rel);
    }

    private static String read(String rel) throws Exception {
        File f = file(rel);
        assertTrue(rel + " not found", f.isFile());
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void bubbleUsesMayaChatStyleForItsChatAndMenus() throws Exception {
        String bubble = read("src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("st = MayaChatStyle.of(svc)"));
        assertTrue("bubble text uses Maya's type and scale", bubble.contains("st.text(svc"));
        assertTrue("user bubble uses MayaChatStyle", bubble.contains("st.userBubble(svc"));
        assertTrue("confirm steps/cards get Maya style", bubble.contains("ChatCards.recheck(svc, ses, st)")
                && bubble.contains("ChatCards.interrupted(svc, hub, ses, st)")
                && bubble.contains("FreeLimitCard.build(svc, hub, renderedFor, text, st)")
                && bubble.contains("NoPicturesCard.build(svc, text,")
                && bubble.contains("ModelTroubleCard.build(svc, text,"));
        assertTrue("Turns draws step rows in Maya's style", bubble.contains("public MayaChatStyle style() {")
                && bubble.contains("return st;"));
        assertTrue("voice bars get Maya style", bubble.contains("}, st);")
                && bubble.contains("}, true, st);"));
        assertFalse("no Buddy palette colour constants in the bubble", bubble.contains("Ui.ACCENT")
                || bubble.contains("Ui.MUTED") || bubble.contains("Ui.TEXT") || bubble.contains("Ui.CARD")
                || bubble.contains("Ui.BG") || bubble.contains("Ui.ERR"));
        String radial = read("src/main/java/app/maya/RadialMenu.java");
        assertTrue("hold menu uses MayaChatStyle", radial.contains("MayaChatStyle.of(c)")
                && radial.contains("st.accent") && radial.contains("st.card"));
        String hand = read("src/main/java/app/maya/HandBackBar.java");
        assertTrue("in-control and finished bars use MayaChatStyle", hand.contains("MayaChatStyle.of(svc)")
                && hand.contains("style.accent"));
        assertFalse(hand.contains("Ui.CARD") || hand.contains("Ui.ACCENT") || hand.contains("Ui.TEXT"));
    }

    @Test
    public void shareToMayaUsesMayaLookAndKeepsEveryAgentAndRecentChat() throws Exception {
        String share = read("src/main/java/app/maya/ShareActivity.java");
        assertTrue(share.contains("MayaLook.style(this)"));
        assertTrue(share.contains("MayaChatStyle.from(s)"));
        assertTrue(share.contains("MayaLook.heading(this, s, getString(R.string.share_title)"));
        assertTrue("every signed-in agent stays offered", share.contains("for (Account acc : Account.ALL)"));
        assertTrue("recent idle chats stay offered", share.contains("hub.sessions.all")
                && share.contains("if (n == RECENT) break;"));
        assertTrue("nothing is sent on its own", share.contains("if (!text.isEmpty()) i.putExtra(\"draft\", text);"));
        assertFalse(share.contains("setBackgroundColor(BG)"));
    }

    @Test
    public void chatSheetsLiveBarAndCursorUseMayaLookAndNewWords() throws Exception {
        String chat = read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("attach sheet uses Maya style sheet", chat.contains("d[0] = chatStyle.bottomSheet(this, c);"));
        assertTrue("model picker uses Maya style sheet", chat.contains("d[0] = chatStyle.bottomSheet(this, c);"));
        assertTrue("chat options and its files rows use Maya style", chat.contains("chatStyle.sheetGroup(c")
                && chat.contains("chatStyle.iconSwitchRow(this")
                && chat.contains("chatStyle.iconLinkRow(this")
                && chat.contains("chatStyle.switchRow(this"));
        assertTrue("cursor uses Maya caret", chat.contains("chatStyle.caret(field)")
                && !chat.contains("Ui.caret("));
        assertTrue("both voice bars get Maya style", chat.contains("}, chatStyle);")
                && chat.contains("}, true, chatStyle);"));
        String strings = read("src/main/res/values/strings.xml");
        assertTrue(strings.contains("<string name=\"chat_empty_hint\">New chat. Ask Maya to do something.</string>"));
        assertTrue(strings.contains("<string name=\"live_started\">Live voice is on. Talk: Maya hears you, answers out loud and does what you ask in this chat.</string>"));
        assertFalse(strings.contains("OpenCode hears you"));
        String voice = read("src/main/java/app/maya/VoiceBar.java");
        assertTrue("VoiceBar accepts Maya style", voice.contains("VoiceBar(Context c, Actions a, boolean live, MayaChatStyle style)")
                && voice.contains("st.text(c"));
        String codex = read("src/main/java/app/maya/CodexLive.java");
        assertTrue("live note still uses live_started", codex.contains("Bubble.Kind.NOTE, app.getString(R.string.live_started"));
    }

    @Test
    public void questionCardScrollsItselfAndClosesKeyboard() throws Exception {
        String chat = read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("question card wraps its choices and Skip in an inner scroll",
                chat.contains("hideKeyboardForQuestion();")
                        && chat.contains("renderQuestion(qbody, options, cardId);")
                        && chat.contains("ScrollView qs = new ScrollView(this)")
                        && chat.contains("qs.addView(qbody);")
                        && chat.contains("hideSoftInputFromWindow(input.getWindowToken(), 0);"));
        String workUi = read("src/main/java/app/maya/WorkUi.java");
        assertTrue("dark work preview controls stay light in light mode",
                workUi.contains("st.dark ? st.accentText : 0xFF8AB4F8")
                        && workUi.contains("st.dark ? st.text2 : 0xFFC9C3B9")
                        && workUi.contains("st.dark ? st.text2 : 0xFFA39D93"));
    }
}
