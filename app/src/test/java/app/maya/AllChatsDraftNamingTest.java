package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** A half-typed chat is named by its draft words in the All chats hold menu and its delete question. */
public class AllChatsDraftNamingTest {
    @Test
    public void draftWordsNameHalfTypedRowsAndSheets() {
        assertEquals("book a cab to the airport", MayaChatListLogic.draftRowName("", "New OpenCode chat", "book a cab to the airport"));
    }

    @Test
    public void holdMenuAndDeleteQuestionUseChatRowTitle() throws Exception {
        String list = TestFiles.read("src/main/java/app/maya/MayaChatListActivity.java");
        assertTrue(list.contains("private String listTitle(Sessions.Session ses)"));
        assertTrue(list.contains("return chatRowTitle(ses, draft);"));
        assertTrue("hold menu heading", list.contains("MayaLook.heading(this, look, listTitle(ses), 22f)"));
        assertTrue("delete sheet gets the row title", list.contains("StorageActivity.deleteChatSheet(this, ses, listTitle(ses), null)"));
        String menu = list.substring(list.indexOf("protected void chatMenu("), list.indexOf("private void addMenuRow("));
        assertFalse("no raw new-chat label in the menu", menu.contains("ses.label()"));
        String storage = TestFiles.read("src/main/java/app/maya/StorageActivity.java");
        assertTrue(storage.contains("deleteChatSheet(a, ses, MainActivity.chatRowTitle(ses, ChatActivity.keptDrafts().get(ses.id)), changed)"));
        int sheet = storage.indexOf("static void deleteChatSheet(final Activity a, final Sessions.Session ses, final String name");
        String body = storage.substring(sheet, sheet + 6500);
        assertFalse("delete sheet names the chat from the passed row title, not its raw label", body.contains("ses.label()"));
        assertTrue(body.contains("a.getString(R.string.main_delete_title), name,"));
        assertTrue(body.contains("text(a, name, 14, MUTED)"));
    }
}
