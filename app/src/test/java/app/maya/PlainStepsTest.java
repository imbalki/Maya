package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Opening an item needs no question; written words and buttons that act still do. */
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
        for (String l : new String[]{"Subscribe", "Join", "Comment", "Post", "Buy", "Send", "Call", "Repost", "Retweet", "Reply",
                "Follow", "Invite", "Forward", "Upload", "Submit", "Publish", "Confirm", "Accept"}) {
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
    public void aLongTitleInsideTheRowCountsToo() {
        ScreenWalk.Tree words = ScreenWalk.Tree.text(TITLE, 0, 700, 1080, 860), column = ScreenWalk.Tree.group(0, 700, 1080, 860, words);
        ScreenWalk.Tree row = item("", VIDEOS, true);
        row.add(column);
        setPkg(row, VIDEOS);
        assertEquals(TITLE, ScreenWalk.itemTitle(row, words));
        ScreenWalk.Tree button = ScreenWalk.Tree.button("", TITLE, "", 0, 700, 1080, 860), only = item("", VIDEOS, true);
        only.add(button);
        setPkg(only, VIDEOS);
        assertNull("another button's words", ScreenWalk.itemTitle(only, only));
        row.add(button);
        setPkg(row, VIDEOS);
        assertNull("another button says the same", ScreenWalk.itemTitle(row, row));
        for (String s : new String[]{"Send this to everyone who follows the garden talks and the monthly letter", TITLE + " \u20b9159"}) {
            ScreenWalk.Tree acts = item("", VIDEOS, true);
            acts.add(ScreenWalk.Tree.text(s, 0, 700, 1080, 860));
            setPkg(acts, VIDEOS);
            assertNull(s, ScreenWalk.itemTitle(acts, acts));
        }
    }

    @Test
    public void everyFilledBoxBesideAButtonCounts() {
        for (String[] b : new String[][]{{"message", "Write a message", "text"}, {"search_src_text", "Search", "text"}, {"time", "Time", "datetime"},
                {"", "Text input field", "text"}}) {
            assertTrue(b[1], beside("hello", b[0], b[1], b[2]));
        }
        assertTrue("words that are the hint too were typed all the same", SafetyNet.pressMaySend("Text input field", "", "", "Text input field", "text", APP, false));
    }

    @Test
    public void theGateUsesTheseRules() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/Tools.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/Tools.java");
        String tools = new String(Files.readAllBytes(p), StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertTrue(tools.contains("String title = !enter && labels.isEmpty() && !moneyApp && !checkout\n"));
        assertTrue(tools.contains("title == null ? labels : Collections.singletonList(title), viewId,"));
    }

    private static ApprovalRules.Kind kind(String pkg, String label) {
        List<String> l = label == null ? Collections.<String>emptyList() : Collections.singletonList(label);
        return ApprovalRules.classifyUnclassified(false, pkg, false, null, l, "", false, false, false, false, false, false);
    }

    private static boolean beside(String words, String id, String hint, String type) {
        ScreenWalk.Tree box = ScreenWalk.Tree.edit(words, id, hint, type, 0, 100, 800, 220), icon = ScreenWalk.Tree.button("", 820, 100, 940, 220);
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, 1080, 2000, box, icon);
        setPkg(root, APP);
        return ScreenWalk.besideFilledMessage(icon, root);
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
