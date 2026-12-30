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
        assertTrue("question card scrolls the question and its choices in their own areas, Skip fixed below",
                chat.contains("hideKeyboardForQuestion();")
                        && chat.contains("renderQuestion(card, options, cardId, cap, heard);")
                        && chat.contains("ScrollView ts = new ScrollView(this)")
                        && chat.contains("CardLayout.fit(budget, wellBox.getMeasuredHeight(), hs)")
                        && chat.contains("hideSoftInputFromWindow(input.getWindowToken(), 0);"));
        String workUi = read("src/main/java/app/maya/WorkUi.java");
        assertTrue("dark work preview controls stay light in light mode",
                workUi.contains("st.dark ? st.accentText : 0xFF8AB4F8")
                        && workUi.contains("st.dark ? st.text2 : 0xFFC9C3B9")
                        && workUi.contains("st.dark ? st.text2 : 0xFFA39D93"));
    }

    private static int count(String src, String needle) {
        int n = 0, at = 0;
        while ((at = src.indexOf(needle, at)) >= 0) {
            n++;
            at += needle.length();
        }
        return n;
    }

    @Test
    public void outsideChatStartsUseTheSharedOpenIntentWithClearTopAndSingleTop() throws Exception {
        String chat = read("src/main/java/app/maya/ChatActivity.java");
        int at = chat.indexOf("static android.content.Intent openIntent(");
        assertTrue("ChatActivity has one outside-start helper", at >= 0);
        String helper = chat.substring(at, chat.indexOf('}', at) + 1);
        assertTrue("helper sets NEW_TASK, CLEAR_TOP and SINGLE_TOP and the chat id",
                helper.contains("FLAG_ACTIVITY_NEW_TASK")
                        && helper.contains("FLAG_ACTIVITY_CLEAR_TOP")
                        && helper.contains("FLAG_ACTIVITY_SINGLE_TOP")
                        && helper.contains(".putExtra(\"id\", chatId)"));
        String[][] sites = {
                {"ShareActivity.java", "1"},
                {"Bubble.java", "7"},
                {"ChatActivity.java", "1"},
                {"CodexLive.java", "2"},
                {"ControlIndicator.java", "1"},
                {"KeepAwake.java", "2"},
                {"LinuxFiles.java", "1"},
                {"ShortcutActivity.java", "1"},
                {"Schedules.java", "1"},
                {"Triggers.java", "1"},
                {"WorkNotice.java", "1"}
        };
        for (String[] site : sites) {
            String src = read("src/main/java/app/maya/" + site[0]);
            int got = count(src, "ChatActivity.openIntent(");
            assertTrue(site[0] + " uses the helper at each outside start (expected " + site[1] + ", got " + got + ")",
                    got == Integer.parseInt(site[1]));
        }
        String bubble = read("src/main/java/app/maya/Bubble.java");
        assertTrue("bubble keeps its one-shot extras on the helper intent",
                bubble.contains("if (!draft.trim().isEmpty()) i.putExtra(\"draft\", draft);")
                        && bubble.contains("if (attach) i.putExtra(\"attach\", true);")
                        && bubble.contains("if (files != null) i.putStringArrayListExtra(\"files\", files);")
                        && bubble.contains("if (step >= 0) i.putExtra(\"step\", step);")
                        && bubble.contains("ChatActivity.openIntent(svc, chat.id).putExtra(\"choose_model\", true)")
                        && bubble.contains(".putExtra(\"retry_task\", true)")
                        && bubble.contains("ChatActivity.openIntent(svc, sessions.current.id).putExtra(sheet, true)"));
        assertTrue("background return keeps REORDER_TO_FRONT as an extra flag",
                chat.contains("ChatActivity.openIntent(svc, ses.id)")
                        && chat.contains("FLAG_ACTIVITY_REORDER_TO_FRONT"));
        String linux = read("src/main/java/app/maya/LinuxFiles.java");
        assertTrue("Files notification keeps its own task flags; chat uses the helper",
                linux.contains("if (j.forChat) return ChatActivity.openIntent(c, j.chat);")
                        && linux.contains(".addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)"));
    }

    @Test
    public void newIntentOpensOtherChatOnTopAndAppliesSameChatStartsLikeFirstLaunch() throws Exception {
        String chat = read("src/main/java/app/maya/ChatActivity.java");
        int onNew = chat.indexOf("protected void onNewIntent(");
        int save = chat.indexOf("private void saveCurrentDraft(");
        assertTrue("onNewIntent and its draft saver exist", onNew >= 0 && save > onNew);
        String body = chat.substring(onNew, save);
        assertTrue("a different chat opens a fresh screen on top of the old one",
                body.contains("boolean otherChat = valid && !nextId.equals(ses.id);")
                        && body.contains("if (otherChat)")
                        && body.contains("saveCurrentDraft();")
                        && body.contains("new android.content.Intent(intent)")
                        && body.contains("next.setFlags(0);")
                        && body.contains("startActivity(next);"));
        assertFalse("the old chat screen is left under the new one, so Back shows its draft, pictures, quote and recipients unchanged",
                body.contains("finish();"));
        assertTrue("same chat applies draft, files, find and extras exactly as first launch",
                body.contains("applyDraft(nextDraft);")
                        && body.contains("attachSharedFiles(nextFiles);")
                        && body.contains("markFound(find);")
                        && body.contains("showAll();")
                        && body.contains("showFound();")
                        && body.contains("applyOpenExtras(intent);"));
        assertFalse("a same-chat start never replaces the intent (over_chat stays as it was)",
                chat.contains("setIntent(intent)"));
        assertTrue("first launch and onNewIntent reuse the same extras, draft, files and find code",
                chat.contains("if (state == null) markFound(getIntent().getIntExtra(\"find\", -1));")
                        && chat.contains("if (draft != null && state == null) applyDraft(draft);")
                        && chat.contains("attachSharedFiles(getIntent().getStringArrayListExtra(\"files\"));")
                        && chat.contains("applyOpenExtras(getIntent());")
                        && chat.contains("private void applyOpenExtras(android.content.Intent intent)"));
        String extras = chat.substring(chat.indexOf("private void applyOpenExtras("),
                chat.indexOf("protected void onNewIntent("));
        assertTrue("same-chat extras cover attach, full-screen step, choose model, sheets and files",
                extras.contains("getBooleanExtra(\"attach\", false)")
                        && extras.contains("getIntExtra(\"step\", -1)")
                        && extras.contains("getBooleanExtra(\"choose_model\", false)")
                        && extras.contains("getBooleanExtra(\"approvals\", false)")
                        && extras.contains("getBooleanExtra(\"linux\", false)")
                        && extras.contains("getBooleanExtra(\"background\", false)")
                        && chat.contains("attachSharedFiles(nextFiles);"));
        assertTrue("a same-chat start with nothing new changes nothing (no finish, no new screen, no setIntent)",
                body.contains("if (!valid) return;"));
        assertTrue("share extras are consumed once after use, so rotation does not add them again",
                chat.contains("getIntent().removeExtra(\"draft\");")
                        && chat.contains("getIntent().removeExtra(\"files\");"));
        assertTrue("current draft is flushed before the other chat opens over it",
                chat.substring(save, Math.min(chat.length(), save + 400)).contains("KEPT.flush();"));
    }

    @Test
    public void micSendFinishesWithItsOwnFilesAndExcludesFilesSharedMeanwhile() throws Exception {
        String mic = read("src/main/java/app/maya/ManualMic.java");
        String chat = read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("mic snapshots the attachments when the bar comes up",
                mic.contains("private Object micFiles;")
                        && mic.contains("micFiles = host.micFiles();")
                        && mic.contains("Object ownFiles = micFiles;")
                        && mic.contains("host.attachments(ownFiles)")
                        && mic.contains("host.send(ownFiles);"));
        assertTrue("chat host snapshots pending files, Linux files and recipients, and sends spoken messages with only those",
                chat.contains("public Object micFiles()")
                        && chat.contains("return new Object[]{new java.util.ArrayList<>(pending), new java.util.ArrayList<>(pendingLinux),")
                        && chat.contains("public boolean attachments(Object files)")
                        && chat.contains("private void sendSpoken(Object[] snap)")
                        && chat.contains("hub.sendFromUser(ses, text, ownFiles, ownLinux, ownTo);")
                        && chat.contains("pending.removeAll(ownFiles);")
                        && chat.contains("pendingLinux.removeAll(ownLinux);"));
    }

    @Test
    public void chatTablesAndCodeUseMayaChatStyleColoursInChatAndBubble() throws Exception {
        String chat = read("src/main/java/app/maya/ChatActivity.java");
        String bubble = read("src/main/java/app/maya/Bubble.java");
        String style = read("src/main/java/app/maya/MayaChatStyle.java");
        String ui = read("src/main/java/app/maya/Ui.java");
        assertTrue("chat passes its style to markdown, tables, quotes and formulas",
                chat.contains("Ui.markdown(text, null, chatStyle)")
                        && chat.contains("}, chatStyle)") && chat.contains("Ui.quoteBox(this, replyText(part[1]), part[1],")
                        && chat.contains("f -> copyOnLongPress(f, part[1]), chatStyle)"));
        assertTrue("bubble passes its style to markdown, tables, quotes and formulas",
                bubble.contains("Ui.markdown(text, this::collapse, st)")
                        && bubble.contains("}, st)") && bubble.contains("Toast.LENGTH_SHORT).show(), st)")
                        && bubble.contains("f -> copyOnLongPress(f, part[1]), st)"));
        assertTrue("user bubbles use Maya's markdown style",
                style.contains("Ui.markdown(q != null ? q[1] : text, then, this)"));
        assertTrue("code spans and blocks use the chat style's code background and ink",
                ui.contains("new android.text.style.BackgroundColorSpan(st != null ? st.code : CARD2)")
                        && ui.contains("new android.text.style.ForegroundColorSpan(st.codeText)"));
        assertTrue("tables use the chat style's line, text and cell backgrounds",
                ui.contains("rounded(c, st != null ? st.line : OUTLINE, 10)")
                        && ui.contains("text(c, \"\", 14, st != null ? st.text : TEXT)")
                        && ui.contains("st != null ? st.card2 : CARD2") && ui.contains("st != null ? st.bg : BG"));
    }

    @Test
    public void piBadgeHintAndChosenRadioAreReadableInLightMode() throws Exception {
        String style = read("src/main/java/app/maya/MayaChatStyle.java");
        String chat = read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("PI badge uses ink on goldBg",
                style.contains("\"pi\".equals(backend) ? p.ink : color")
                        && style.contains("\"pi\".equals(backend) ? p.goldBg : Theme.withAlpha(color, 0x29)"));
        assertTrue("default agent's composer hint says Maya; other agents keep their names",
                chat.contains("Account.OPENCODE.name().equals(name) ? \"Maya\" : name"));
        assertTrue("chosen radio ring uses blue in light mode, not pale gold",
                style.contains("int chosen = dark ? accent : accentText;")
                        && style.contains("on ? chosen : muted") && style.contains("oval(chosen)"));
    }
}
