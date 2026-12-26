package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Typing into an editor that refuses "set the text": another way, and never the words twice. */
public class TypeWaysTest {
    /** An editor: what it holds, whether it shows that, and when Stop was pressed. */
    private static final class Editor implements TypeWays.Field {
        String holds;
        boolean shows = true, stop;
        final List<String> tried = new ArrayList<>();

        Editor(String holds) {
            this.holds = holds;
        }

        @Override public String read() {
            return shows && !holds.trim().isEmpty() ? holds : null;
        }

        @Override public boolean stopped() {
            return stop;
        }

        @Override public void pause() {
        }

        TypeWays.Way takes(String name) {
            return (t, held, append) -> {
                tried.add(name);
                holds = append ? holds + t : t;
                return true;
            };
        }

        TypeWays.Way refuses(String name) {
            return (t, held, append) -> {
                tried.add(name);
                return false;
            };
        }

        /** Says yes and does nothing. */
        TypeWays.Way idle(String name) {
            return (t, held, append) -> {
                tried.add(name);
                return true;
            };
        }
    }

    private static TypeWays.Seen type(Editor e, String text, boolean append, TypeWays.Way... ways) throws Exception {
        return TypeWays.type(text, append, e, Arrays.asList(ways)).seen;
    }

    @Test
    public void theFirstWayThatWorksIsTheOnlyOne() throws Exception {
        Editor e = new Editor("");
        assertEquals(TypeWays.Seen.ONCE, type(e, "Water the roses", false, e.takes("line"), e.takes("paste")));
        assertEquals(Arrays.asList("line"), e.tried);
        assertEquals("Water the roses", e.holds);
    }

    @Test
    public void aRefusedWayIsFollowedByTheNext() throws Exception {
        Editor e = new Editor("Old");
        assertEquals(TypeWays.Seen.ONCE, type(e, "\nWater\nthe roses", true, e.refuses("line"), e.takes("paste")));
        assertEquals(Arrays.asList("line", "paste"), e.tried);
        assertEquals("Old\nWater\nthe roses", e.holds);
        Editor none = new Editor("");
        assertEquals(TypeWays.Seen.NONE, type(none, "Roses", false, none.refuses("line"), none.refuses("paste")));
    }

    /** It can't be told whether it arrived: it is not typed again. */
    @Test
    public void anEditorThatHidesItsWordsIsTypedInOnce() throws Exception {
        Editor e = new Editor("");
        e.shows = false;
        assertEquals(TypeWays.Seen.UNREAD, type(e, "Roses", false, e.takes("line"), e.takes("paste")));
        assertEquals(Arrays.asList("line"), e.tried);
        assertEquals("Roses", e.holds);
    }

    @Test
    public void oldWordsStillAloneMeanItDidNotArrive() throws Exception {
        Editor e = new Editor("Old");
        assertEquals(TypeWays.Seen.ONCE, type(e, "Roses", false, e.idle("line"), e.takes("paste")));
        assertEquals("Roses", e.holds);
        // added behind the old ones, a late arrival and a second try would be two
        Editor slow = new Editor("Old");
        assertEquals(TypeWays.Seen.NONE, type(slow, "Roses", true, slow.idle("line"), slow.takes("paste")));
        assertEquals(Arrays.asList("line"), slow.tried);
    }

    @Test
    public void alreadyThereChangedMeanwhileOrStopped() throws Exception {
        Editor there = new Editor("Roses ");
        assertEquals(TypeWays.Seen.ONCE, type(there, "Roses", false, there.takes("line")));
        assertTrue(there.tried.isEmpty());

        Editor late = new Editor("");
        assertEquals(TypeWays.Seen.OTHER, type(late, "Roses", false, (t, h, a) -> {
            late.holds = "someone else writes";
            return false;
        }, late.takes("paste")));
        assertTrue(late.tried.isEmpty());

        Editor stopped = new Editor("");
        stopped.stop = true;
        assertEquals(TypeWays.Seen.STOPPED, type(stopped, "Roses", false, stopped.takes("line")));
        assertEquals("", stopped.holds);
    }

    @Test
    public void whatTheFieldTells() {
        assertEquals(TypeWays.Seen.TWICE, TypeWays.judge(null, "Roses", false, "RosesRoses"));
        assertEquals(TypeWays.Seen.TWICE, TypeWays.judge("Roses", " Roses", true, "Roses Roses Roses"));
        assertEquals(TypeWays.Seen.ONCE, TypeWays.judge("Roses", " Roses", true, "Roses Roses"));
        assertEquals(TypeWays.Seen.ONCE, TypeWays.judge(null, "Roses", true, "Title Roses"));
        assertEquals(TypeWays.Seen.OTHER, TypeWays.judge(null, "Roses", false, "Ros"));
        assertEquals(TypeWays.Seen.OTHER, TypeWays.judge("Old", "Roses", false, "OldRoses"));
        assertEquals(TypeWays.Seen.OTHER, TypeWays.judge("Old", "Roses", false, null));
        assertEquals(TypeWays.Seen.UNREAD, TypeWays.judge(null, "Roses", false, " "));
    }

    /** The phone's side: secret boxes never get there, the gates come after it, and they see hidden words. */
    @Test
    public void secretBoxesAndGates() throws Exception {
        String tools = read("src/main/java/app/maya/Tools.java"), line = read("src/main/java/app/maya/EditorLine.java");
        String type = body(tools, "private String typeText(JSONObject a)"), other = body(tools, "private String typeOtherWays(");
        assertTrue(type.indexOf("target.isPassword()") < type.indexOf("typeOtherWays("));
        assertTrue(type.indexOf("typeOtherWays(") < type.indexOf("mayaGate(target"));
        assertTrue(other.indexOf("if (secretNode(target)) throw") < other.indexOf("new EditorLine"));
        assertTrue(other.contains("!background() ? new EditorLine"));
        assertTrue(other.contains("finally {"));
        assertTrue(line.contains("field.isPassword()) return null") && line.contains("SafetyNet.secretBox("));
        assertFalse("Enter stays with typeText", other.contains("IME_ENTER") || line.contains("performEditorAction") || line.contains("sendKeyEvent"));
        for (String m : new String[]{"private static String fieldText(", "private static String firstFilledMessage(",
                "private static void collectFilledEditableBounds(", "@Override public String words()"}) {
            assertTrue(m, body(tools, m).contains("typedIn(n)") || body(tools, m).contains("typedIn(field)"));
        }
        assertTrue(read("src/main/res/xml/accessibility_config.xml").contains("flagInputMethodEditor"));
    }

    private static String body(String all, String head) {
        int i = all.indexOf(head);
        assertTrue(head, i >= 0);
        int end = all.indexOf(head.startsWith("@") ? "\n        }\n" : "\n    }\n", i);
        return all.substring(i, end);
    }

    private static String read(String p) throws Exception {
        java.nio.file.Path f = Paths.get(p);
        if (!Files.exists(f)) f = Paths.get("app", p);
        return new String(Files.readAllBytes(f), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
