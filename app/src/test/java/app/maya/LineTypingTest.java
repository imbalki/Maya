package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Typing through the keyboard's line: once, exactly, only where all is known; else nothing. */
public class LineTypingTest {
    private static final class Editor implements LineTyping.Line, LineTyping.Field {
        String text;
        int from, to, puts;
        /** What goes wrong in it. */
        boolean mute, stuck, hides, deaf, secret, changes, other, blind;

        Editor(String text, int from, int to) {
            this.text = text;
            this.from = from;
            this.to = to;
        }

        @Override public LineTyping.Held read() {
            return mute ? null : new LineTyping.Held(blind ? "" : text, blind ? 0 : from, blind ? 0 : to);
        }

        @Override public void select(int from, int to) {
            if (stuck) return;
            this.from = from;
            this.to = to;
        }

        @Override public void put(String words) {
            puts++;
            if (deaf) return;
            text = text.substring(0, from) + (changes ? words.replace("\n", " ") : words) + text.substring(to);
            from = to = from + words.length();
        }

        @Override public String shows() {
            return hides || blind ? "" : text;
        }

        @Override public boolean same() {
            return !other;
        }

        @Override public boolean secret() {
            return secret;
        }

        @Override public void pause() {
        }
    }

    private static void check(LineTyping.End end, String text, int puts, Editor e, String words, boolean append) throws Exception {
        assertEquals(end, LineTyping.type(words, append, e, e));
        assertEquals(text, e.text);
        assertEquals(puts, e.puts);
    }

    @Test
    public void typesOnceWhereItShould() throws Exception {
        check(LineTyping.End.DONE, "Water\n the  roses", 1, new Editor("", 0, 0), "Water\n the  roses", false);
        check(LineTyping.End.DONE, "New", 1, new Editor("Old words", 3, 3), "New", false);
        check(LineTyping.End.DONE, "Old words, new", 1, new Editor("Old words", 3, 3), ", new", true);
        check(LineTyping.End.DONE, "Old words, new", 1, new Editor("Old words", 0, 9), ", new", true);
        check(LineTyping.End.DONE, "Same", 0, new Editor("Same", 0, 0), "Same", false);
        check(LineTyping.End.DONE, "a\nb", 1, new Editor("a b", 0, 0), "a\nb", false);
    }

    @Test
    public void typesNothingWhereAnythingIsNotKnown() throws Exception {
        Editor mute = new Editor("", 0, 0), stuck = new Editor("Old words", 3, 3), other = new Editor("", 0, 0),
                hides = new Editor("Old", 3, 3), none = new Editor("Old", -1, -1);
        mute.mute = stuck.stuck = other.other = hides.hides = true;
        for (boolean append : new boolean[]{false, true}) {
            check(LineTyping.End.NOTHING, "", 0, mute, "New", append);
            check(LineTyping.End.NOTHING, "Old words", 0, stuck, "New", append);
            check(LineTyping.End.NOTHING, "", 0, other, "New", append);
            check(LineTyping.End.NOTHING, "Old", 0, hides, "New", append);
            check(LineTyping.End.NOTHING, "Old", 0, none, "New", append);
        }
    }

    @Test
    public void neverTwiceWhenItDoesNotArriveAsAsked() throws Exception {
        Editor deaf = new Editor("Old", 3, 3), changes = new Editor("", 0, 0), blind = new Editor("", 0, 0);
        deaf.deaf = changes.changes = blind.blind = true;
        check(LineTyping.End.UNSURE, "Old", 1, deaf, "New", true);
        check(LineTyping.End.UNSURE, "a b", 1, changes, "a\nb", false);
        check(LineTyping.End.UNSURE, "New", 1, blind, "New", false);
    }

    /** Maya's checks before a send go by what the screen shows: words they can't see are taken out again. */
    @Test
    public void wordsTheScreenDoesNotShowDoNotStay() throws Exception {
        Editor e = new Editor("", 0, 0);
        e.hides = true;
        check(LineTyping.End.NOTHING, "", 2, e, "New", false);
    }

    @Test
    public void aSecretBoxGetsNothing() throws Exception {
        Editor e = new Editor("", 0, 0);
        e.secret = true;
        check(LineTyping.End.SECRET, "", 0, e, "1234", false);
    }

    @Test
    public void thePhonesSide() throws Exception {
        String tools = NamelessSpotTest.read("src/main/java/app/maya/Tools.java"), type = body(tools, "private String typeText(JSONObject a)");
        assertTrue(type.indexOf("secretTyping(target, line)") < type.indexOf("paste(target"));
        assertTrue(type.indexOf("secretTyping(target, line)") < type.indexOf("ACTION_SET_TEXT"));
        assertTrue(type.indexOf("ACTION_SET_TEXT") < type.indexOf("typeByLine("));
        assertTrue(type.indexOf("typeByLine(") < type.indexOf("mayaGate(target"));
        assertTrue(type.contains("!background() ? new EditorLine"));
        assertEquals("only a web page is pasted into", 1, tools.split("ACTION_PASTE", -1).length - 1);
        assertEquals("and only that uses the clipboard", 1, tools.split("setPrimaryClip", -1).length - 1);
        assertFalse(tools.contains("clearPrimaryClip"));
        assertTrue("its text is not kept", tools.contains("if (said.contains(SECRET_MARK))"));
        assertTrue(NamelessSpotTest.read("src/main/java/app/maya/ChatHub.java").contains("hideSecret(m, reason);"));
        String line = NamelessSpotTest.read("src/main/java/app/maya/EditorLine.java");
        assertFalse(line.contains("Clip") || line.contains("performContextMenuAction") || line.contains("performEditorAction"));
        assertTrue(NamelessSpotTest.read("src/main/res/xml/accessibility_config.xml").contains("flagInputMethodEditor"));
    }

    private static String body(String all, String head) {
        int i = all.indexOf(head);
        assertTrue(head, i >= 0);
        return all.substring(i, all.indexOf("\n    }\n", i));
    }
}
