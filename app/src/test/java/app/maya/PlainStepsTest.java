package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Opening an item, and words in a search box, need no question; written words and buttons that act still do. */
public class PlainStepsTest {
    private static final String VIDEOS = "com.google.android.youtube", APP = "com.example.garden";
    private static final String TITLE = "How to prune roses in winter without harming them \u2013 12 minutes, 7 seconds \u2013 Garden talk";

    @Test
    public void anItemWithALongTitleOpensWithoutACard() {
        for (String pkg : new String[]{VIDEOS, APP}) {
            ScreenWalk.Tree item = item(TITLE, pkg, true), picture = ScreenWalk.Tree.group(0, 300, 1080, 700);
            item.add(picture);
            String title = ScreenWalk.itemTitle(item, item);
            assertEquals(TITLE, title);
            assertEquals("the finger is on its picture", TITLE, ScreenWalk.itemTitle(picture, picture));
            assertEquals(ApprovalRules.Kind.OTHER, kind(pkg, title));
        }
        assertEquals("with no name at all it asks as before", ApprovalRules.Kind.UNKNOWN, kind(VIDEOS, null));
        for (String l : new String[]{"Play video", "Pause video", "Close minimised player"}) assertEquals(l, ApprovalRules.Kind.OTHER, kind(VIDEOS, l));
    }

    @Test
    public void aLongTextThatIsNoItemKeepsItsCard() {
        assertNull("not in a list", ScreenWalk.itemTitle(item(TITLE, VIDEOS, false), null));
        assertNull("no words", ScreenWalk.itemTitle(item("", VIDEOS, true), null));
        for (String pkg : new String[]{"com.whatsapp", "com.google.android.gm", "org.telegram.messenger", "com.google.android.dialer",
                "in.swiggy.android", "com.example.bank"}) {
            assertNull(pkg, ScreenWalk.itemTitle(item(TITLE, pkg, true), null));
        }
        String more = " to this channel for the garden talks, the extra videos and the monthly letter";
        for (String l : new String[]{"Subscribe", "Join", "Comment", "Post", "Buy", "Send"}) {
            assertNull(l, ScreenWalk.itemTitle(item(l + more, VIDEOS, true), null));
        }
        assertNull("a price", ScreenWalk.itemTitle(item("Garden talk membership" + more + ", \u20b9159 a month", VIDEOS, true), null));
        ScreenWalk.Tree item = item(TITLE, VIDEOS, true), other = ScreenWalk.Tree.button("", 900, 300, 990, 390);
        assertNull("another button lies there", ScreenWalk.itemTitle(item, other));
        ScreenWalk.Tree inPage = button(TITLE);
        setPkg(ScreenWalk.Tree.scrollWeb(0, 0, 1080, 2000, inPage), "com.android.chrome");
        assertNull("a web page", ScreenWalk.itemTitle(inPage, null));
    }

    @Test
    public void wordsInASearchOrAddressBoxWaitForNothing() {
        assertFalse(beside(APP, "roses", "search_src_text", "Search"));
        assertFalse(beside(VIDEOS, "roses", "search_edit_text", "Search the videos"));
        assertFalse(beside("com.android.chrome", "garden.example", "com.android.chrome:id/url_bar", ""));
        assertFalse(waits(APP, "roses", "search_src_text", "Search"));
        for (String[] b : new String[][]{{"message", "Write a message"}, {"comment", "Add a comment"}, {"title", "Title"}, {"", ""}}) {
            assertTrue(b[0], beside(APP, "hello", b[0], b[1]));
            assertTrue(b[0], waits(APP, "hello", b[0], b[1]));
        }
        assertTrue("a messaging app keeps today's answer", beside("com.whatsapp", "hello", "search_src_text", "Search"));
        assertTrue("so does a web page", SafetyNet.writtenWords("hello", "", "search", "Search", "text", "com.android.chrome", true));
    }

    @Test
    public void aBoxThatOnlyShowsItsLabelIsEmpty() {
        String label = "Amount input field";
        assertFalse(SafetyNet.pressMaySend(label + " ", label, "", "", "text", APP, false));
        assertFalse(SafetyNet.pressMaySend(label, "", "", label, "text", APP, false));
        assertTrue("typed, nothing says otherwise", SafetyNet.pressMaySend(label, "", "", "", "text", APP, false));
        assertTrue("some apps repeat what was typed", SafetyNet.pressMaySend("See you at five", "See you at five", "", "", "text", APP, false));
        assertTrue("a box for a code still counts", SafetyNet.pressMaySend("PIN input field", "PIN input field", "", "", "text", APP, false));
    }

    @Test
    public void theGateUsesTheseRules() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/Tools.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/Tools.java");
        String tools = new String(Files.readAllBytes(p), StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertTrue(tools.contains("String title = !enter && labels.isEmpty() && !moneyApp && !checkout\n"));
        assertTrue(tools.contains("title == null ? labels : Collections.singletonList(title), viewId,"));
        assertTrue(tools.contains("if (t != null && SafetyNet.writtenWords("));
    }

    private static ApprovalRules.Kind kind(String pkg, String label) {
        List<String> l = label == null ? Collections.<String>emptyList() : Collections.singletonList(label);
        return ApprovalRules.classifyUnclassified(false, pkg, false, null, l, "", false, false, false, false, false, false);
    }

    private static boolean beside(String pkg, String words, String id, String hint) {
        ScreenWalk.Tree box = ScreenWalk.Tree.edit(words, id, hint, "text", 0, 100, 800, 220), icon = ScreenWalk.Tree.button("", 820, 100, 940, 220);
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, 1080, 2000, box, icon);
        setPkg(root, pkg);
        return ScreenWalk.besideFilledMessage(icon, root);
    }

    private static boolean waits(String pkg, String words, String id, String hint) {
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, 1080, 2000, ScreenWalk.Tree.edit(words, id, hint, "text", 0, 100, 800, 220));
        setPkg(root, pkg);
        return ScreenWalk.unsentWords(Arrays.asList(new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 2, pkg, root, 0, 0, 1080, 2000, true, true)),
                System.nanoTime() + 5_000_000_000L);
    }

    private static ScreenWalk.Tree button(String words) {
        return ScreenWalk.Tree.button("", words, "", 0, 300, 1080, 900);
    }

    private static ScreenWalk.Tree item(String words, String pkg, boolean inList) {
        ScreenWalk.Tree item = button(words);
        ScreenWalk.Tree around = inList ? new ScreenWalk.Tree("", "", "", "", "", "androidx.recyclerview.widget.RecyclerView", 0, 0, 1080, 2000,
                false, false, true, true, false) : ScreenWalk.Tree.group(0, 0, 1080, 2000);
        around.add(item);
        setPkg(ScreenWalk.Tree.group(0, 0, 1080, 2000, around), pkg);
        return item;
    }

    private static void setPkg(ScreenWalk.Tree n, String pkg) {
        n.pkg = pkg;
        for (ScreenWalk.Tree k : n.kids) setPkg(k, pkg);
    }
}
