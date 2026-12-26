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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** "OK" or "Save" in the phone's own apps that send nothing needs no question; anything else there keeps its answer. */
public class PlainOkTest {
    private static final String CLOCK = "com.google.android.deskclock", FILES = "com.sec.android.app.myfiles",
            GALLERY = "com.sec.android.gallery3d", SETTINGS = "com.android.settings", NOTES = "com.samsung.android.app.notes",
            CONTACTS = "com.google.android.contacts", CALENDAR = "com.google.android.calendar", OTHER = "com.example.garden";
    private static final String[] QUIET = {CLOCK, FILES, GALLERY, SETTINGS, NOTES};
    private static final String[] WORDS = {"OK", "Done", "Save", "Next", "Apply", "Set", "Rename"};

    @Test
    public void plainWordsGoInTheQuietApps() {
        for (String pkg : QUIET) for (String w : WORDS) {
            assertTrue(pkg + " " + w, goes(pkg, button(w), box("Roses", "Name")));
            assertTrue(pkg + " wait: today it would ask", waits(pkg));
        }
        for (String w : new String[]{"OK", "Done", "Save"}) {
            assertTrue(w, goes(CONTACTS, button(w), box("Rosa", "First name")));
            assertTrue(w, goes(CALENDAR, button(w), box("Garden day", "Title"), text("Add people")));
        }
        assertTrue("its id is a dialog's", goes(CLOCK, button("OK", "dialog_ok"), box("Roses", "Label")));
        assertTrue("what a note says is no sign", goes(NOTES, button("Done"), box("invite guests, share with all", "")));
    }

    @Test
    public void otherButtonsThereStillAsk() {
        for (String pkg : new String[]{CLOCK, FILES, GALLERY, SETTINGS, NOTES, CONTACTS, CALENDAR}) {
            for (String w : new String[]{"", "Share", "Send", "Post", "Delete", "Remove", "Reset", "Continue", "Submit", "Allow", "Yes", "Call",
                    "Save and send", "Done, share"}) {
                assertFalse(pkg + " " + w, goes(pkg, button(w), box("Roses", "Name")));
            }
            for (String id : new String[]{"send_button", "btn_share", "delete_ok", "reset_ok", "call_ok"}) {
                assertFalse(pkg + " " + id, goes(pkg, button("OK", id), box("Roses", "Name")));
            }
        }
        for (String w : new String[]{"Next", "Set", "Apply", "Rename"}) assertFalse(w, goes(CONTACTS, button(w), box("Rosa", "First name")));
        ScreenWalk.Tree longer = new ScreenWalk.Tree("OK", "Sends what is written to everyone who is in the list of the garden club members", "", "", "", "",
                "android.widget.Button", 800, 1000, 1000, 1100, true, false, false, true, false);
        assertFalse("more words than labels hold", goes(NOTES, longer, box("Roses", "")));
    }

    @Test
    public void otherAppsStillAsk() {
        for (String pkg : new String[]{OTHER, "com.whatsapp", "com.google.android.apps.messaging", "com.google.android.gm", "com.instagram.android",
                "com.google.android.youtube", "in.swiggy.android", "com.phonepe.app", "com.google.android.dialer", "com.android.chrome", CLOCK + ".x", ""}) {
            assertNull(pkg, PlainOk.app(pkg));
            assertFalse(pkg, goes(pkg, button("OK"), box("Roses", "Name")));
        }
        assertNull(PlainOk.app(null));
    }

    @Test
    public void aBoxForACodeOnTheScreenStillAsks() {
        for (String pkg : QUIET) {
            for (String hint : new String[]{"Password", "PIN", "Verification code"}) {
                assertFalse(pkg + " " + hint, goes(pkg, button("OK"), box("Roses", "Name"), box("", hint)));
            }
        }
        ScreenWalk.Tree ok = button("OK");
        assertFalse("also behind the dialog", ordinary(ok, "en", win(SETTINGS, 2, ok, box("Roses", "Name")), win(SETTINGS, 1, box("", "Password"))));
    }

    @Test
    public void settingsAsksWhereMoreIsAtStake() {
        for (String s : new String[]{"Reset network settings?", "Erase all data", "Remove account?", "Your account will be removed", "Allow Garden to display over other apps?",
                "Give Garden access to notifications", "Garden will have full control of your device", "Change default SMS app?", "Enter the password", "Forget network?"}) {
            assertFalse(s, goes(SETTINGS, button("OK"), box("Roses", "Name"), text(s)));
        }
        assertTrue(goes(SETTINGS, button("OK"), box("Roses", "Device name"), text("Other devices see this name.")));
    }

    @Test
    public void whatOtherPeopleSeeStillAsks() {
        for (String s : new String[]{"Guests", "2 guests", "Invitees", "Attendees", "Invited", "Organiser", "rosa@garden.example"}) {
            assertFalse(s, goes(CALENDAR, button("Save"), box("Garden day", "Title"), text(s)));
        }
        assertFalse("typed", goes(CALENDAR, button("Done"), box("rosa@garden.example", "Add people")));
        ScreenWalk.Tree ok = button("OK");
        ScreenWalk.Win picker = win(CALENDAR, 2, ok);
        assertTrue("the calendar's own account", ordinary(ok, "en", picker, win(CALENDAR, 1, box("Garden day", "Title"), text("me@garden.example"))));
        assertFalse("a guest too", ordinary(ok, "en", picker, win(CALENDAR, 1, text("me@garden.example"), text("rosa@garden.example"))));
        assertFalse(ordinary(ok, "en", picker, win(CALENDAR, 1, box("Garden day", "Title"), text("1 guest"))));
        for (String s : new String[]{"Collaborators", "Person or email to share with", "Shared album"}) {
            assertFalse(s, goes(NOTES, button("Save"), box("Roses", ""), text(s)));
            assertFalse(s, goes(GALLERY, button("Save"), box("Roses", ""), text(s)));
        }
    }

    @Test
    public void contactsOnlyWhileEditing() {
        assertFalse("no box", goes(CONTACTS, button("OK")));
        assertFalse("a search", goes(CONTACTS, button("Done"), box("Rosa", "Search contacts")));
        for (String s : new String[]{"Call", "Video call", "Message", "Text Rosa"}) {
            assertFalse(s, goes(CONTACTS, button("Done"), box("Rosa", "First name"), button(s)));
        }
    }

    @Test
    public void theFrontWindowMustBeThatApps() {
        ScreenWalk.Tree ok = button("OK");
        ScreenWalk.Win own = win(FILES, 1, ok, box("Roses", "Name"));
        assertTrue(ordinary(ok, "en", own));
        for (String pkg : new String[]{"android", "com.google.android.packageinstaller", "com.google.android.permissioncontroller", "com.whatsapp"}) {
            assertFalse(pkg, ordinary(ok, "en", own, win(pkg, 2, text("Share"))));
        }
        assertFalse("pressed behind the app's own dialog", ordinary(ok, "en", own, win(FILES, 2, text("Name"))));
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

    private static boolean goes(String pkg, ScreenWalk.Tree press, ScreenWalk.Tree... more) {
        ScreenWalk.Tree[] all = Arrays.copyOf(more, more.length + 1);
        all[more.length] = press;
        return ordinary(press, "en", win(pkg, 1, all));
    }

    private static boolean ordinary(ScreenWalk.Tree press, String language, ScreenWalk.Win... windows) {
        List<String> labels = new ArrayList<>();
        for (String s : new String[]{press.words, press.desc}) if (!s.isEmpty() && s.length() <= 60) labels.add(s);
        return PlainOk.ordinary(press, null, labels, Arrays.asList(windows), language, System.nanoTime() + 5_000_000_000L);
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
