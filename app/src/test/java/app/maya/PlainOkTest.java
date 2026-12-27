package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** "OK" or "Save" in the phone's own apps that send nothing needs no question; anything else there keeps its answer. */
public class PlainOkTest {
    private static final String CLOCK = "com.google.android.deskclock", NOTES = "com.samsung.android.app.notes",
            CALENDAR = "com.google.android.calendar", OTHER = "com.example.garden";
    private static final String[] KEPT = {CLOCK, NOTES};
    private static final String[] WORDS = {"OK", "Done", "Save", "Next", "Apply", "Set", "Rename", "Start", "Stop", "Pause", "Resume",
            "Reset", "Cancel", "Start timer", "Reset stopwatch"};

    @Test
    public void plainWordsGoInTheseApps() {
        for (String w : WORDS) {
            assertTrue(w, goes(CLOCK, button(w), box("Roses", "Label")));
            assertEquals(w, Arrays.asList("OK", "Done", "Save").contains(w), goes(NOTES, button(w), box("Roses", "Title")));
        }
        for (String pkg : KEPT) assertTrue(pkg + ": today it would ask", waits(pkg));
        assertTrue("its id is a dialog's", goes(CLOCK, button("OK", "dialog_ok"), box("Roses", "Label")));
        assertTrue("what a note says is no sign", goes(NOTES, button("Done"), box("invite guests, share with all", "")));
    }

    @Test
    public void otherButtonsThereStillAsk() {
        for (String pkg : KEPT) {
            for (String w : new String[]{"", "Share", "Send", "Post", "Delete", "Remove", "Reset all", "Start call", "Stop sharing", "Continue", "Submit", "Allow", "Yes", "Call",
                    "Save and send", "Done, share"}) {
                assertFalse(pkg + " " + w, goes(pkg, button(w), box("Roses", "Name")));
            }
            for (String id : new String[]{"send_button", "btn_share", "delete_ok", "reset_ok", "call_ok"}) {
                assertFalse(pkg + " " + id, goes(pkg, button("OK", id), box("Roses", "Name")));
            }
        }
        ScreenWalk.Tree longer = new ScreenWalk.Tree("OK", "Sends what is written to everyone who is in the list of the garden club members", "", "", "", "",
                "android.widget.Button", 800, 1000, 1000, 1100, true, false, false, true, false);
        assertFalse("more words than labels hold", goes(NOTES, longer, box("Roses", "")));
    }

    /** Where others may see what is saved, or another app gets it: the words wait, and the button still asks. */
    @Test
    public void calendarsAlbumsFilesSettingsAndContactsStillAsk() {
        for (String pkg : new String[]{CALENDAR, "com.android.calendar", "com.samsung.android.calendar", "com.coloros.calendar", "com.oplus.calendar"}) {
            asks(pkg, "Save", box("Garden day", "Title"));
        }
        for (String pkg : new String[]{"com.google.android.apps.photos", "com.android.gallery3d", "com.sec.android.gallery3d", "com.coloros.gallery3d", "com.oplus.gallery"}) {
            asks(pkg, "Done", box("Garden", "Album title"));
        }
        for (String pkg : new String[]{"com.google.android.documentsui", "com.android.documentsui", "com.google.android.apps.nbu.files",
                "com.sec.android.app.myfiles", "com.coloros.filemanager"}) {
            asks(pkg, "Save", box("roses.pdf", "File name"));
        }
        for (String pkg : new String[]{"com.android.settings", "com.coloros.settings", "com.oplus.settings"}) {
            asks(pkg, "OK", box("Garden", ""), text("Hotspot name"));
        }
        for (String pkg : new String[]{"com.google.android.contacts", "com.android.contacts", "com.samsung.android.app.contacts"}) {
            asks(pkg, "OK", box("Garden club", "Label name"), text("Create label"));
            asks(pkg, "Save", box("Rosa", "First name"), text("Create contact"));
        }
    }

    private static void asks(String pkg, String word, ScreenWalk.Tree box, ScreenWalk.Tree... more) {
        for (String w : WORDS) {
            ScreenWalk.Tree[] all = Arrays.copyOf(more, more.length + 1);
            all[more.length] = box;
            assertFalse(pkg + " " + w, goes(pkg, button(w), all));
        }
        assertTrue(pkg, ScreenWalk.unsentWords(Arrays.asList(win(pkg, 1, box)), System.nanoTime() + 5_000_000_000L));
        List<String> label = Collections.singletonList(word);
        assertTrue(pkg + " " + word, word.equals("Save") || ApprovalRules.vagueGo(label));
        // (com.android.contacts counts as a dialer: there the box beside a button never mattered, only the vague word)
        assertEquals(pkg + " beside its box", SendRules.dialer(pkg) ? ApprovalRules.Kind.OTHER : ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, pkg, false, null, label, "", false, true, false, false, false, false));
    }

    @Test
    public void otherAppsStillAsk() {
        for (String pkg : new String[]{OTHER, "com.whatsapp", "com.google.android.apps.messaging", "com.google.android.gm", "com.instagram.android",
                "com.google.android.youtube", "in.swiggy.android", "com.phonepe.app", "com.google.android.dialer", "com.android.chrome", CLOCK + ".x", ""}) {
            assertFalse(pkg, goes(pkg, button("OK"), box("Roses", "Name")));
        }
    }

    @Test
    public void aBoxForACodeOnTheScreenStillAsks() {
        for (String pkg : KEPT) {
            for (String hint : new String[]{"Password", "PIN", "Verification code"}) {
                assertFalse(pkg + " " + hint, goes(pkg, button("OK"), box("Roses", "Name"), box("", hint)));
            }
        }
        ScreenWalk.Tree ok = button("OK");
        assertFalse("also behind the dialog", ordinary(ok, "en", win(NOTES, 2, ok, box("Roses", "Name")), win(NOTES, 1, box("", "Password"))));
    }

    @Test
    public void aSharedNoteStillAsks() {
        for (String s : new String[]{"Collaborators", "Person or email to share with", "Shared notebook", "Sharing", "Invite"}) {
            for (String w : new String[]{"OK", "Done", "Save"}) assertFalse(s, goes(NOTES, button(w), box("Roses", ""), text(s)));
        }
    }

    @Test
    public void theFrontWindowMustBeThatApps() {
        ScreenWalk.Tree ok = button("OK");
        ScreenWalk.Win own = win(CLOCK, 1, ok, box("Roses", "Name"));
        assertTrue(ordinary(ok, "en", own));
        for (String pkg : new String[]{"android", "com.google.android.packageinstaller", "com.google.android.permissioncontroller", "com.whatsapp"}) {
            assertFalse(pkg, ordinary(ok, "en", own, win(pkg, 2, text("Share"))));
        }
        assertFalse("pressed behind the app's own dialog", ordinary(ok, "en", own, win(CLOCK, 2, text("Name"))));
        assertFalse("a window that can't be read", ordinary(ok, "en", own, new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 2, "", null, 0, 0, 1080, 2000, false, false)));
        assertFalse("a phone in another language", ordinary(ok, "es", own));
        assertFalse("no time to read it", PlainOk.ordinary(ok, null, Collections.singletonList("OK"), Arrays.asList(own), "en", System.nanoTime() - 1));
    }

    @Test
    public void theGateLetsOnlyTheseGo() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/Tools.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/Tools.java");
        String src = new String(Files.readAllBytes(p), StandardCharsets.UTF_8).replace("\r\n", "\n");
        String gate = src.substring(src.indexOf("private String mayaGate("), src.indexOf("private ScreenDecision.Screen screenFor("));
        int at = gate.indexOf("PlainOk.ordinary(");
        assertTrue("paying, deleting, calls, posts and sends are judged first", at > gate.indexOf("SafetyMode.keptTap(") && at > gate.indexOf("ScreenDecision.deleteAsk(")
                && at > gate.indexOf("SendRules.callButton(") && at > gate.indexOf("SafetyMode.publicPostTap(") && at > gate.indexOf("SafetyNet.chatAsk("));
        assertTrue(gate.contains("boolean keeps = !enter && !nameless && !writing"));
        assertTrue(gate.contains("if (keeps) vague = false;"));
        List<String> save = Collections.singletonList("Save");
        assertEquals("beside its box", ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, NOTES, false, null, save, "", false, true, false, false, false, false));
        assertEquals(ApprovalRules.Kind.OTHER,
                ApprovalRules.classifyUnclassified(false, NOTES, false, null, save, "", false, false, false, false, false, false));
    }

    @Test
    public void aTimersOwnButtonsGo() {
        assertTrue(ApprovalRules.vagueGo("Start"));
        for (String[] b : new String[][]{{"Start", "timer_start_button"}, {"Stop", "timer_stop"}, {"Reset", "timer_reset_button"}, {"Cancel", "cancel"}}) {
            assertTrue(b[0], goes(CLOCK, button(b[0], b[1]), box("20", "Minute"), box("Garden", "Timer name")));
        }
        assertFalse("reset on another word", goes(CLOCK, button("OK", "reset_ok"), box("20", "Minute")));
        assertFalse("more than a reset", goes(CLOCK, button("Reset", "reset_and_delete"), box("20", "Minute")));
        for (String w : new String[]{"Start", "Stop", "Cancel", "Reset"}) assertFalse(w, goes(NOTES, button(w), box("Roses", "Title")));
    }

    @Test
    public void theKeyboardsNextKeyGoesInTheClockOnly() {
        for (String w : new String[]{"Next", "Done"}) {
            assertTrue(w, ordinary(key(w), "en", win(CLOCK, 1, box("20", "Minute"))));
            for (String pkg : new String[]{NOTES, OTHER, CALENDAR, "com.whatsapp", "com.google.android.gm", "com.phonepe.app"}) {
                assertFalse(pkg + " " + w, ordinary(key(w), "en", win(pkg, 1, box("Roses", "Name"))));
            }
            assertFalse("another app over it", ordinary(key(w), "en", win(CLOCK, 1, box("20", "Minute")), win(OTHER, 2, box("Roses", "Name"))));
            assertFalse("a box for a code", ordinary(key(w), "en", win(CLOCK, 1, box("20", "PIN"))));
            assertFalse("another language", ordinary(key(w), "de", win(CLOCK, 1, box("20", "Minute"))));
            assertFalse("no keyboard's window", PlainOk.ordinary(key(w), null, Collections.singletonList(w),
                    Arrays.asList(win(CLOCK, 1, box("20", "Minute"))), "en", System.nanoTime() + 5_000_000_000L));
        }
        for (String w : new String[]{"Send", "Go", "Search", "Enter", "OK", "Start", ""}) {
            assertFalse(w, ordinary(key(w), "en", win(CLOCK, 1, box("20", "Minute"))));
        }
    }

    private static boolean page(String pkg, String language, ScreenWalk.Tree at, ScreenWalk.Tree... more) {
        ScreenWalk.Tree[] all = Arrays.copyOf(more, more.length + 1);
        all[more.length] = at;
        return PlainOk.emptyPage(at, at, Arrays.asList(win(pkg, 1, all)), 1080, 2000, language, System.nanoTime() + 5_000_000_000L);
    }

    private static ScreenWalk.Tree paper(String words, String id, String cls) {
        return new ScreenWalk.Tree(words, "", id, "", "", "", cls, 0, 500, 1080, 1800, true, false, true, true, false);
    }

    /** A note's page draws itself: a finger on it only puts the cursor there. */
    @Test
    public void theEmptyPageOfANoteTakesTheCursor() {
        ScreenWalk.Tree blank = paper("", "body", "android.widget.ScrollView");
        assertTrue(ScreenWalk.largeBlank(blank, 1080, 2000));
        assertTrue(page(NOTES, "en", blank, box("Roses", "Title")));
        for (String pkg : new String[]{CLOCK, OTHER, CALENDAR, "com.whatsapp", "com.google.android.gm", "com.phonepe.app", "com.android.chrome"}) {
            assertFalse(pkg, page(pkg, "en", paper("", "body", ""), box("Roses", "Title")));
        }
        assertFalse("another language", page(NOTES, "de", paper("", "", ""), box("Roses", "Title")));
        assertFalse("nothing is being written", page(NOTES, "en", paper("", "", ""), text("Roses")));
        assertFalse("others see it", page(NOTES, "en", paper("", "", ""), box("Roses", "Title"), text("Shared notebook")));
        assertFalse("a box for a password", page(NOTES, "en", paper("", "", ""), box("", "Password")));
        assertFalse("it has words", page(NOTES, "en", paper("Delete note", "", ""), box("Roses", "Title")));
        assertFalse("its id acts", page(NOTES, "en", paper("", "share_area", ""), box("Roses", "Title")));
        assertFalse("a web page", page(NOTES, "en", paper("", "", "android.webkit.WebView"), box("Roses", "Title")));
        ScreenWalk.Tree small = ScreenWalk.Tree.button("", 800, 1000, 1000, 1100);
        assertFalse("a button without a name", page(NOTES, "en", small, box("Roses", "Title")));
        ScreenWalk.Tree under = paper("", "", "");
        assertFalse("a dialog over it", PlainOk.emptyPage(under, under, Arrays.asList(win(NOTES, 1, box("Roses", "Title"), under),
                win(NOTES, 2, text("Delete this note?"))), 1080, 2000, "en", System.nanoTime() + 5_000_000_000L));
        assertFalse("aimed at something else", PlainOk.emptyPage(small, under, Arrays.asList(win(NOTES, 1, box("Roses", "Title"), under)),
                1080, 2000, "en", System.nanoTime() + 5_000_000_000L));
    }

    /** A key on a keyboard, which is a window of its own. */
    private static ScreenWalk.Tree key(String words) {
        ScreenWalk.Tree key = ScreenWalk.Tree.button(words, 900, 2200, 1080, 2300);
        setPkg(ScreenWalk.Tree.group(0, 1500, 1080, 2340, key), "com.example.keyboard");
        return key;
    }

    private static boolean goes(String pkg, ScreenWalk.Tree press, ScreenWalk.Tree... more) {
        ScreenWalk.Tree[] all = Arrays.copyOf(more, more.length + 1);
        all[more.length] = press;
        return ordinary(press, "en", win(pkg, 1, all));
    }

    private static boolean ordinary(ScreenWalk.Tree press, String language, ScreenWalk.Win... windows) {
        List<String> labels = new ArrayList<>();
        for (String s : new String[]{press.words, press.desc}) if (!s.isEmpty() && s.length() <= 60) labels.add(s);
        List<ScreenWalk.Win> all = new ArrayList<>(Arrays.asList(windows));
        if ("com.example.keyboard".equals(press.pkg)) {
            all.add(new ScreenWalk.Win(ScreenDecision.WIN_INPUT_METHOD, 9, press.pkg, press.parent, 0, 1500, 1080, 2340, false, false));
        }
        return PlainOk.ordinary(press, null, labels, all, language, System.nanoTime() + 5_000_000_000L);
    }

    private static boolean waits(String pkg) {
        return ScreenWalk.unsentWords(Arrays.asList(win(pkg, 1, box("Roses", "Name"))), System.nanoTime() + 5_000_000_000L);
    }

    private static ScreenWalk.Win win(String pkg, int layer, ScreenWalk.Tree... kids) {
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, 1080, 2000, kids);
        setPkg(root, pkg);
        return new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, layer, pkg, root, 0, 0, 1080, 2000, false, false);
    }

    private static ScreenWalk.Tree button(String words) {
        return button(words, "");
    }

    private static ScreenWalk.Tree button(String words, String id) {
        return new ScreenWalk.Tree(words, id, "", "", "", "android.widget.Button", 800, 1000, 1000, 1100, true, false, false, true, false);
    }

    private static ScreenWalk.Tree text(String words) {
        return ScreenWalk.Tree.text(words, 0, 100, 1080, 200);
    }

    private static ScreenWalk.Tree box(String words, String hint) {
        return ScreenWalk.Tree.edit(words, "", hint, "text", 0, 300, 1080, 500);
    }

    private static void setPkg(ScreenWalk.Tree n, String pkg) {
        n.pkg = pkg;
        for (ScreenWalk.Tree k : n.kids) setPkg(k, pkg);
    }
}
