package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;

import org.junit.Test;

/** Attach cache is one folder per chat with unique names; another chat's draft stays. */
public class ShareCacheTest {

    @Test
    public void attachUsesOneFolderPerChatAndDoesNotTouchTheOther() throws Exception {
        File cache = Files.createTempDirectory("maya-share").toFile();
        File a = FilesProvider.shareFile(cache, "chatA", "Maya_20261230_120000.jpg", 1000L);
        Files.write(a.toPath(), new byte[]{1});
        File b = FilesProvider.shareFile(cache, "chatB", "Maya_20261230_120000.jpg", 1000L);
        Files.write(b.toPath(), new byte[]{2});
        assertTrue("chat A's draft stays when B attaches", a.isFile());
        assertTrue(b.isFile());
        assertEquals("chatA", a.getParentFile().getName());
        assertEquals("chatB", b.getParentFile().getName());
        assertEquals("share", a.getParentFile().getParentFile().getName());
        assertNotEquals(a.getCanonicalPath(), b.getCanonicalPath());
        assertEquals(1, Files.readAllBytes(a.toPath())[0]);
        assertEquals(2, Files.readAllBytes(b.toPath())[0]);
    }

    @Test
    public void uniqueNamesKeepTheFirstDraftInTheSameChat() throws Exception {
        File cache = Files.createTempDirectory("maya-share-one").toFile();
        File first = FilesProvider.shareFile(cache, "chatA", "Maya_20261230_120000.jpg", 1000L);
        Files.write(first.toPath(), new byte[]{1});
        File second = FilesProvider.shareFile(cache, "chatA", "Maya_20261230_120000.jpg", 1000L);
        Files.write(second.toPath(), new byte[]{2});
        assertTrue(first.isFile());
        assertTrue(second.isFile());
        assertNotEquals(first.getName(), second.getName());
        assertTrue(first.getName().contains("1000"));
        assertTrue(second.getName().contains("1000"));
        assertEquals(1, Files.readAllBytes(first.toPath())[0]);
        assertEquals(2, Files.readAllBytes(second.toPath())[0]);
    }

    @Test
    public void shareUriNamesTheChat() {
        assertEquals("content://app.maya.files/share/chatA/Maya_1.jpg",
                FilesProvider.shareUriString("chatA", "Maya_1.jpg"));
        assertNotEquals(FilesProvider.shareUriString("chatA", "Maya_1.jpg"),
                FilesProvider.shareUriString("chatB", "Maya_1.jpg"));
        assertNull(FilesProvider.shareUriString("../x", "Maya_1.jpg"));
        assertNull(FilesProvider.shareUriString("chatA", "../Maya_1.jpg"));
        assertNull(FilesProvider.shareFile(new File("x"), "../x", "Maya_1.jpg", 1L));
        assertNull(FilesProvider.shareFile(new File("x"), "chatA", "../x.jpg", 1L));
        assertNull(FilesProvider.shareFile(new File("x"), "chatA", ".hidden.jpg", 1L));
    }

    @Test
    public void anotherChatCannotOpenThisChatsSharePath() {
        File cache = new File("cache");
        File a = FilesProvider.shareLocated(cache, "chatA", "Maya_1.jpg");
        File other = FilesProvider.shareLocated(cache, "chatB", "Maya_1.jpg");
        assertNotEquals(a.getPath(), other.getPath());
        assertTrue(a.getPath().replace('\\', '/').contains("share/chatA/"));
        assertTrue(other.getPath().replace('\\', '/').contains("share/chatB/"));
        assertNull(FilesProvider.shareLocated(cache, "../chatA", "Maya_1.jpg"));
        assertNull(FilesProvider.shareLocated(cache, "chatA", ".."));
        assertNull(FilesProvider.shareLocated(cache, "chatA", "../Maya_1.jpg"));
    }

    @Test
    public void attachAndSharePassTheChatIntoTheCache() throws Exception {
        String attach = TestFiles.read("src/main/java/app/maya/GalleryAttach.java");
        String send = attach.substring(attach.indexOf("private static String sendKept("),
                attach.indexOf("private static List<GalleryPick.Image> gallery("));
        assertTrue("attach copies into this chat's cache", send.contains("shareFile(svc, chat,"));
        assertTrue(send.contains("shareUri(chat,"));
        String files = TestFiles.read("src/main/java/app/maya/FilesProvider.java");
        int from = files.indexOf("static File shareFile(File cacheDir");
        int to = files.indexOf("static String shareUriString(");
        assertTrue(from >= 0 && to > from);
        String share = files.substring(from, to);
        assertFalse("an attach does not wipe the whole share cache", share.contains(".delete()"));
        assertTrue(share.contains("uniqueShareName"));
        String phone = TestFiles.read("src/main/java/app/maya/PhoneTools.java");
        String tool = phone.substring(phone.indexOf("private String share("),
                phone.indexOf("private String newNote("));
        assertTrue(tool.contains("shareFile(svc, chat,"));
        assertTrue(tool.contains("shareUri(chat,"));
        assertTrue(files.contains("share/\" + chat") || files.contains("/share/\""));
        assertTrue("URI has three segments so chats cannot collide",
                files.contains("p.size() == 3") && files.contains("shareLocated"));
    }
}
