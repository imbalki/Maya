package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * One MayaGuard line per press, at the decision, with windows and node ids, never screen text.
 */
public class GuardHitTest {

    private static String src(String file) throws Exception {
        return TestFiles.read("src/main/java/app/maya/" + file);
    }

    @Test
    public void hitLineNamesTheDecisionWithoutScreenText() {
        String line = Guard.hitLine("tap", "982,201",
                "[overlay L20 pkg=app.maya read=1 hit=1 skipped] [system L12 pkg=com.android.systemui read=1 hit=1 chosen]",
                "none",
                "{pkg=com.android.systemui class=android.widget.Button id=com.android.systemui:id/reset click=1 check=0}",
                "none",
                "none", "quick settings", true, true, "", "smart",
                true, false, false, false, false, "settingsAsk", "ask");
        assertTrue(line.contains("tool=tap"));
        assertTrue(line.contains("xy=982,201"));
        assertTrue(line.contains("windows="));
        assertTrue(line.contains("skipped"));
        assertTrue(line.contains("chosen"));
        assertTrue(line.contains("hit={pkg=com.android.systemui"));
        assertTrue(line.contains("reach="));
        assertTrue(line.contains("kind=quick settings"));
        assertTrue(line.contains("mustAsk=1"));
        assertTrue(line.contains("qsStroke=1"));
        assertTrue(line.contains("mode=smart"));
        assertTrue(line.contains("pending=1"));
        assertTrue(line.contains("listedAllow=0"));
        assertTrue(line.contains("session=0"));
        assertTrue(line.contains("runRule=0"));
        assertTrue(line.contains("took=0"));
        assertTrue(line.contains("why=settingsAsk"));
        assertTrue(line.contains("outcome=ask"));
        assertFalse(line.contains("RESET"));
        assertFalse(line.contains("label="));
        assertFalse(line.contains("text="));
        assertFalse(line.contains("desc="));
        assertFalse(line.contains("pane="));
    }

    @Test
    public void windowsLineMarksOverlaySkippedAndHighestHitChosen() {
        List<Guard.Win> wins = Arrays.asList(
                new Guard.Win("overlay", 20, "app.maya", true, true, true),
                new Guard.Win("input", 16, "com.google.android.inputmethod.latin", true, true, false),
                new Guard.Win("system", 12, "com.android.systemui", true, true, false),
                new Guard.Win("app", 5, "com.android.launcher3", true, false, false),
                new Guard.Win("magnify", 18, "", false, true, false));
        String s = Guard.windowsLine(wins);
        assertTrue("top to bottom by layer", s.indexOf("overlay") < s.indexOf("magnify"));
        assertTrue(s.indexOf("magnify") < s.indexOf("input"));
        assertTrue(s.indexOf("input") < s.indexOf("system"));
        assertTrue("Maya overlay is skipped", s.contains("[overlay L20 pkg=app.maya read=1 hit=1 skipped]"));
        assertTrue("magnify can be chosen: windowAt does not skip it",
                s.contains("[magnify L18 pkg=- read=0 hit=1 chosen]"));
        assertTrue("input under magnify is not chosen",
                s.contains("input") && s.contains("under"));
        assertTrue("systemui under the input is not chosen",
                s.contains("[system L12 pkg=com.android.systemui read=1 hit=1 under]"));
        assertTrue(s.contains("app") && s.contains("miss"));
        assertTrue("unread magnify window is listed", s.contains("magnify") && s.contains("read=0"));
    }

    @Test
    public void nodeBitsAreIdsAndFlagsOnly() {
        assertEquals("pkg=com.android.systemui class=android.widget.Button id=com.android.systemui:id/reset click=1 check=0",
                Guard.nodeBits("com.android.systemui", "android.widget.Button",
                        "com.android.systemui:id/reset", true, false));
        assertEquals("pkg=- class=- id=- click=0 check=0", Guard.nodeBits(null, null, null, false, false));
    }

    @Test
    public void windowKindNamesEveryAndroidType() {
        assertEquals("app", Guard.windowKind(android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION));
        assertEquals("input", Guard.windowKind(android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD));
        assertEquals("system", Guard.windowKind(android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM));
        assertEquals("overlay", Guard.windowKind(android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY));
        assertEquals("split", Guard.windowKind(android.view.accessibility.AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER));
        assertEquals("magnify", Guard.windowKind(android.view.accessibility.AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY));
        assertEquals("t99", Guard.windowKind(99));
    }

    @Test
    public void formatterAndNodeWalkStayPrivate() throws Exception {
        String guard = src("Guard.java");
        int from = guard.indexOf("static final String HIT_TAG");
        assertTrue(from > 0);
        int to = guard.indexOf("static AccessibilityWindowInfo windowAt(", from);
        if (to < 0) to = guard.indexOf("/** The topmost window", from);
        String hit = to > from ? guard.substring(from, to) : guard.substring(from, from + 4000);
        assertTrue(hit.contains("\"MayaGuard\""));
        assertFalse("no screen text on the log line", hit.contains("getText("));
        assertFalse(hit.contains("getContentDescription"));
        assertFalse(hit.contains("getPaneTitle"));
        assertFalse(hit.contains("buttonLabel"));
        assertTrue(hit.contains("getPackageName"));
        assertTrue(hit.contains("getClassName"));
        assertTrue(hit.contains("getViewIdResourceName"));
        assertTrue(hit.contains("isClickable"));
        assertTrue(hit.contains("isCheckable"));
        assertTrue(hit.contains("getParent()"));
    }

    @Test
    public void everyPressPathLogsAtTheDecision() throws Exception {
        String tools = src("Tools.java");
        String tapPoint = tools.substring(tools.indexOf("private String tapPoint("),
                tools.indexOf("private static final class Aim"));
        assertTrue(tapPoint.contains("Guard.begin("));
        assertTrue("tap-memory refuse is a decision", tapPoint.contains("Guard.log(") && tapPoint.contains("tap_memory"));
        assertTrue("OTHER_WAY still goes through tapElement's guard",
                tapPoint.contains("OTHER_WAY") && tapPoint.contains("tapElement(hit"));
        assertTrue(tapPoint.contains("other_way"));

        String tapEl = tools.substring(tools.indexOf("private String tapElement("),
                tools.indexOf("private static TapPlan.Way way("));
        assertTrue(tapEl.contains("Guard.begin("));
        assertTrue(tapEl.contains("Guard.log("));
        assertTrue("CLICK and finger both reach guard", tapEl.contains("guard(n,"));

        String swipe = tools.substring(tools.indexOf("private String swipe("),
                tools.indexOf("private String guardStroke("));
        assertTrue(swipe.contains("Guard.begin("));
        assertTrue(swipe.contains("unread_swipe") || swipe.contains("\"unread_swipe\""));
        assertTrue(swipe.contains("Guard.log("));

        String stroke = tools.substring(tools.indexOf("private String guardStroke("),
                tools.indexOf("private static final class Stroke"));
        assertTrue(stroke.contains("Guard.log("));
        assertTrue("scroll/swipe with no settings check is named", stroke.contains("stroke_only"));

        String scroll = tools.substring(tools.indexOf("private String scroll(JSONObject a, boolean quick)"),
                tools.indexOf("private String swipe("));
        assertTrue(scroll.contains("Guard.begin("));
        assertTrue(scroll.contains("guardStroke("));

        String steps = tools.substring(tools.indexOf("private String doSteps("),
                tools.indexOf("private static final ThreadLocal<Boolean> QUICK"));
        assertTrue(steps.contains("step("));

        String bg = src("Background.java");
        String g = bg.substring(bg.indexOf("static boolean gesture("),
                bg.indexOf("static String appOn("));
        assertTrue(g.contains("MayaGuard") || g.contains("Guard.log(") || g.contains("Guard.hit("));
        assertTrue(g.contains("dispatch"));
    }

    @Test
    public void windowAtStillSkipsOnlyTheOverlayType() throws Exception {
        String guard = src("Guard.java");
        String at = guard.substring(guard.indexOf("static AccessibilityWindowInfo windowAt("),
                guard.indexOf("static String windowOwner("));
        assertTrue(at.contains("TYPE_ACCESSIBILITY_OVERLAY"));
        assertFalse("input, system, magnify and split can still be chosen",
                at.contains("TYPE_INPUT_METHOD") || at.contains("TYPE_MAGNIFICATION")
                        || at.contains("TYPE_SYSTEM") || at.contains("TYPE_SPLIT"));
    }
}
