package app.maya;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** A text goes straight into a new note only in a notes app on this phone, never to an app that sends. */
public class NewNoteTest {
    private static final String SAMSUNG = "com.samsung.android.app.notes", KEEP = "com.google.android.keep";

    @Test
    public void onlyANotesAppIsPicked() {
        Map<String, String> here = new HashMap<>();
        assertNull("none here", NewNote.pick("notes", here));
        here.put(KEEP, "Keep Notes");
        assertEquals(KEEP, NewNote.pick("notes", here));
        assertNull("not on this phone", NewNote.pick("Samsung Notes", here));
        here.put("com.coloros.note", "Notes");
        assertNull("another maker's isn't it", NewNote.pick("Samsung Notes", here));
        assertNull(NewNote.pick("Samsung Internet", here));
        here.remove("com.coloros.note");
        here.put(SAMSUNG, "Notes");
        assertEquals("by its everyday name", SAMSUNG, NewNote.pick("Samsung Notes", here));
        assertEquals(SAMSUNG, NewNote.pick("samsung note", here));
        here.put(SAMSUNG, "Samsung Notes");
        here.put("com.whatsapp", "WhatsApp");
        here.put("com.example.garden", "Notes");
        assertEquals("the phone's own first", SAMSUNG, NewNote.pick("notes", here));
        assertEquals(SAMSUNG, NewNote.pick(" samsung notes ", here));
        assertEquals(KEEP, NewNote.pick("Keep", here));
        assertEquals(KEEP, NewNote.pick(KEEP, here));
        for (String s : new String[]{"WhatsApp", "com.whatsapp", "com.example.garden", "Gmail", "", null}) assertNull(s, NewNote.pick(s, here));
    }

    @Test
    public void theWayThatMakesANewNoteIsTaken() {
        Map<String, String> ways = new HashMap<>();
        assertNull(NewNote.newOne(ways));
        ways.put("a.Existing", "Add to existing note");
        assertNull("none says so", NewNote.newOne(ways));
        ways.put("a.New", "Add to new note");
        assertEquals("a.New", NewNote.newOne(ways));
        ways.put("a.Other", "New note in a folder");
        assertNull("two do: Android asks", NewNote.newOne(ways));
    }

    @Test
    public void onlyAWayThatIsOpenToMayaIsChosen() {
        assertTrue(NewNote.open(true, null, p -> false));
        assertTrue("a permission Maya has", NewNote.open(true, "x.HAS", "x.HAS"::equals));
        assertFalse("one it lacks", NewNote.open(true, "x.LACKS", "x.HAS"::equals));
        assertFalse("not open to other apps", NewNote.open(false, null, p -> true));
    }

    @Test
    public void aRefusedStartIsToldAndNeverThrown() throws Exception {
        int[] ran = {0};
        assertEquals(NewNote.Start.REQUESTED, NewNote.start(Runnable::run, () -> ran[0]++, 50));
        assertEquals(NewNote.Start.REFUSED, NewNote.start(Runnable::run, () -> {
            throw new SecurityException("not allowed");
        }, 50));
        Runnable[] late = {null};
        assertEquals(NewNote.Start.TOO_LATE, NewNote.start(r -> late[0] = r, () -> ran[0]++, 20));
        late[0].run();
        assertEquals("given up: it doesn't start later", 1, ran[0]);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1), begun = new java.util.concurrent.CountDownLatch(1);
        long from = System.nanoTime();
        assertEquals(NewNote.Start.TOO_LATE, NewNote.start(r -> late[0] = r, () -> ran[0]++, 5000, () -> true));
        assertTrue(System.nanoTime() - from < 3_000_000_000L);
        late[0].run();
        Thread.currentThread().interrupt();
        try {
            NewNote.start(r -> late[0] = r, () -> ran[0]++, 5000);
            org.junit.Assert.fail();
        } catch (InterruptedException expected) {
            late[0].run();
        }
        assertEquals("nobody waited any more: not begun", 1, ran[0]);
        assertEquals("begun, and no word yet", NewNote.Start.UNSURE, NewNote.start(r -> {
            new Thread(r).start();
            try {
                begun.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }, () -> {
            begun.countDown();
            try {
                go.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }, 20));
        go.countDown();
    }

    @Test
    public void theTextGoesToThatAppAndTheOldWaysStay() throws Exception {
        String phone = NamelessSpotTest.read("src/main/java/app/maya/PhoneTools.java"), tools = NamelessSpotTest.read("src/main/java/app/maya/Tools.java");
        String note = phone.substring(phone.indexOf("private String newNote("), phone.indexOf("private String saveToDownloads("));
        assertTrue(note.contains(".setPackage(") && note.contains("NewNote.pick("));
        assertTrue("not in a notification rule's run", phone.substring(phone.indexOf("NOT_IN_RULES ="), phone.indexOf("NOT_IN_RULES =") + 200).contains("\"share\""));
        assertTrue(phone.contains("use this first, with note_app"));
        String refused = tools.substring(tools.indexOf("private static String notTaken("));
        assertTrue("the refusal tells both ways", refused.contains("NewNote.APPS.contains(pkg)") && refused.contains("note_app") && refused.contains("clipboard_write") && refused.contains("Paste"));
    }
}
