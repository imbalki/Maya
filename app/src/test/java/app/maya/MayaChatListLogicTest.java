package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.DateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** JVM tests for the pure parts of Maya's All chats screen: time words, plain preview line and row icon. */
public class MayaChatListLogicTest {
    private static File repoFile(String relative) {
        File direct = new File(relative);
        if (direct.isFile()) return direct;
        return new File("app/" + relative);
    }

    private static String read(String relative) throws Exception {
        File f = repoFile(relative);
        assertTrue(relative + " not found", f.isFile());
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static long utc(TimeZone tz, int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance(tz);
        c.clear();
        c.set(year, month, day, hour, minute, 0);
        return c.getTimeInMillis();
    }

    @Test
    public void timeWordsShowClockTodayDayNameThisWeekAndShortDateOlder() {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        long now = utc(utc, 2026, Calendar.DECEMBER, 28, 12, 0); // Monday

        // Today: phone's 12-hour or 24-hour clock time.
        long morning = utc(utc, 2026, Calendar.DECEMBER, 28, 11, 20);
        assertEquals("11:20 am", MayaChatListLogic.timeLabel(morning, now, utc, Locale.ENGLISH, false));
        assertEquals("11:20", MayaChatListLogic.timeLabel(morning, now, utc, Locale.ENGLISH, true));
        long afternoon = utc(utc, 2026, Calendar.DECEMBER, 28, 14, 5);
        assertEquals("2:05 pm", MayaChatListLogic.timeLabel(afternoon, now, utc, Locale.ENGLISH, false));
        assertEquals("14:05", MayaChatListLogic.timeLabel(afternoon, now, utc, Locale.ENGLISH, true));
        assertEquals("12:05 am", MayaChatListLogic.timeLabel(
                utc(utc, 2026, Calendar.DECEMBER, 28, 0, 5), now, utc, Locale.ENGLISH, false));

        // Earlier this week (including yesterday): the day's name.
        assertEquals("Sunday", MayaChatListLogic.timeLabel(
                utc(utc, 2026, Calendar.DECEMBER, 27, 9, 5), now, utc, Locale.ENGLISH, false));
        assertEquals("Friday", MayaChatListLogic.timeLabel(
                utc(utc, 2026, Calendar.DECEMBER, 25, 9, 5), now, utc, Locale.ENGLISH, false));

        // Older: a short date, not a day name or clock time.
        long older = utc(utc, 2026, Calendar.DECEMBER, 1, 10, 0);
        DateFormat expectedFmt = DateFormat.getDateInstance(DateFormat.SHORT, Locale.ENGLISH);
        expectedFmt.setTimeZone(utc);
        assertEquals(expectedFmt.format(new java.util.Date(older)),
                MayaChatListLogic.timeLabel(older, now, utc, Locale.ENGLISH, false));
        assertFalse(MayaChatListLogic.timeLabel(older, now, utc, Locale.ENGLISH, false).contains("Tuesday"));
        assertEquals("", MayaChatListLogic.timeLabel(0L, now, utc, Locale.ENGLISH, false));
    }

    @Test
    public void previewLineRemovesMarkdownMarksAndStaysOneLine() {
        assertEquals("Title Bold text", MayaChatListLogic.plainPreview("## Title\n\n**Bold** text"));
        assertEquals("Here is bold and OpenRouter.",
                MayaChatListLogic.plainPreview("Here is **bold** and [OpenRouter](https://openrouter.ai)."));
        assertEquals("Use code and italic.", MayaChatListLogic.plainPreview("Use `code` and *italic*."));
        assertEquals("A \u00b7 B 1 \u00b7 2",
                MayaChatListLogic.plainPreview("| A | B |\n|---|---|\n| 1 | 2 |"));
        String line = MayaChatListLogic.plainPreview("## Heading\n**One**\n# Two");
        assertFalse(line.contains("**"));
        assertFalse(line.contains("#"));
        assertFalse(line.contains("\n"));
        assertEquals("Heading One Two", line);
        assertEquals("", MayaChatListLogic.plainPreview(null));
        assertEquals("", MayaChatListLogic.plainPreview(""));
    }

    @Test
    public void keptDraftWordsNameAndPresenceIgnoreMicDotsAndUntouchedChats() {
        assertEquals("hello world", MayaChatListLogic.draftWords("  hello \u2022\u2022\u2022\n  world "));
        assertEquals("", MayaChatListLogic.draftWords("   "));
        assertEquals("", MayaChatListLogic.draftWords(" \u2022\u2022\u2022 "));
        assertEquals("", MayaChatListLogic.draftWords(null));
        assertFalse(MayaChatListLogic.draftExists("   ", 0));
        assertFalse(MayaChatListLogic.draftExists(" \u2022\u2022\u2022 ", 0));
        assertTrue(MayaChatListLogic.draftExists("half typed", 0));
        assertTrue(MayaChatListLogic.draftExists("", 2));
        assertEquals("half typed", MayaChatListLogic.draftRowName("", "New Maya chat", "half typed"));
        assertEquals("Trip to Ooty", MayaChatListLogic.draftRowName("Trip to Ooty", "Trip to Ooty", "hello"));
        assertEquals("New Maya chat", MayaChatListLogic.draftRowName("", "New Maya chat", ""));
        assertEquals("words", MayaChatListLogic.draftRowName(null, "Label", "words"));
    }

    @Test
    public void rowIconFollowsTheDrawingKinds() {
        MayaChatListLogic.ChatIcon shop = MayaChatListLogic.iconFor("Compare chargers", "Checking shop 2");
        assertEquals("cart", shop.icon);
        assertEquals(MayaActivityLogic.Tile.ORANGE, shop.tile);
        assertEquals("mail", MayaChatListLogic.iconFor("Trip to Ooty", "Trains leave at 6 and 9 am").icon);
        assertEquals("play", MayaChatListLogic.iconFor("Old songs", "Played the 90s list").icon);
        assertEquals("chat", MayaChatListLogic.iconFor("Rain today?", "Light rain after 4 pm").icon);
        assertEquals("alarm", MayaChatListLogic.iconFor("Wake me at 6", "Alarm is set").icon);
        assertEquals(MayaActivityLogic.Tile.GOLD, MayaChatListLogic.iconFor("Wake me at 6", "").tile);
    }

    @Test
    public void screenUsesSharedLogicAndDrawingStringsExist() throws Exception {
        String src = read("src/main/java/app/maya/MayaChatListActivity.java");
        assertTrue("uses MayaLook top bar and cards", src.contains("MayaLook.topBar(")
                && src.contains("MayaLook.listCard(") && src.contains("MayaLook.sectionTitle("));
        assertTrue("uses shared card, tile, buttons and bird",
                src.contains("MayaLook.iconTile(") && src.contains("MayaLook.mainButton(")
                        && src.contains("MayaLook.secondaryButton(") && src.contains("MayaLook.birdie("));
        assertTrue("overrides only drawing parts and keeps Buddy logic",
                src.contains("protected View buildPageFrame()") && src.contains("protected void draw()")
                        && src.contains("protected LinearLayout chatGroup(") && src.contains("protected View makeChatRow(")
                        && src.contains("protected void chatMenu(") && src.contains("protected void renameSheet(")
                        && src.contains("chatRow(") && src.contains("answerCard("));
        assertTrue("waiting cards come from the bubble and answer through Buddy's card action",
                src.contains("bubble.openCards()") && src.contains("answerCard(card, bubble)"));
        assertTrue("new chat and menu actions stay Buddy's shared logic",
                src.contains("newChat()") && src.contains("newChatSheet()")
                        && src.contains("togglePinned(") && src.contains("toggleArchived(")
                        && src.contains("openStorage(") && src.contains("openDelete(") && src.contains("saveRename("));
        String main = read("src/main/java/app/maya/MainActivity.java");
        assertTrue("MainActivity keeps the hub and storage calls",
                main.contains("protected void togglePinned(") && main.contains("protected void toggleArchived(")
                        && main.contains("protected void openStorage(") && main.contains("protected void openDelete(")
                        && main.contains("protected void saveRename(") && main.contains("protected void answerCard(")
                        && main.contains("protected String rowSignature(") && main.contains("rowCache"));
        assertTrue("back returns from archived view and search opens SearchActivity",
                src.contains("showArchivedView(false)") && src.contains("SearchActivity.class"));
        assertTrue("private chats protect the screen and dialogs", src.contains("MayaLook.secureScreen(")
                && src.contains("MayaLook.secureWindow("));
        assertTrue("rows keep a spoken hold-for-more action", src.contains("maya_chats_action_hold_more")
                && src.contains("maya_chats_hold_more"));
        assertTrue("drafts are read once per drawing and reach the groups, archived list and row signature",
                main.contains("keptDrafts()") && main.contains("drafts = keptDrafts();")
                        && main.contains("archivedChats(drafts)") && main.contains("chatLists(bubble, drafts)")
                        && main.contains("draftSig")
                        && src.contains("drafts = keptDrafts();")
                        && src.contains("archivedChats(drafts)") && src.contains("chatLists(bubble, drafts)")
                        && src.contains("chatRowTitle(ses, draft)") && src.contains("showsKeptDraft("));
        assertTrue("large text puts the pill or time under the name",
                src.contains("boolean large = MayaLook.effectiveScale(this, look) > 1.4f")
                        && src.contains("if (large) {"));
        String chat = read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("kept drafts include attached files and send uses only snapshot files still in the tray",
                chat.contains("PENDING_FILES") && chat.contains("static java.util.Map<String, Draft> keptDrafts()")
                        && chat.contains("MicRules.stillAttached(") && chat.contains("waitingSpoken"));

        String strings = read("src/main/res/values/strings_maya_chats.xml");
        for (String name : new String[]{"maya_chats_title", "maya_chats_waiting", "maya_chats_answer",
                "maya_chats_working_now", "maya_chats_working", "maya_chats_waiting_pill",
                "maya_chats_pinned", "maya_chats_recent", "maya_chats_archived_title",
                "maya_chats_new_chat", "maya_chats_pin", "maya_chats_unarchive",
                "maya_chats_space", "maya_chats_delete", "maya_chats_close"}) {
            assertTrue("missing string " + name, strings.contains("name=\"" + name + "\""));
        }
        assertTrue(strings.contains(">All chats<") && strings.contains(">Waiting for you<")
                && strings.contains(">Pin to the top<") && strings.contains(">Take out of archive<")
                && strings.contains(">Space it uses<"));
    }
}
