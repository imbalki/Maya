package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** C7: the strip's words, its single border colour, and when its slow glow may run. */
public class ControlStripRulesTest {
    private static String read(String rel) throws Exception {
        File f = new File(rel);
        if (!f.isFile()) f = new File("app/" + rel);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void titleAndStepShareOneLine() {
        assertTrue("Maya is using your phone \u00b7 Tapping Send".equals(
                ControlStripRules.text("Maya is using your phone", "Tapping Send")));
        assertTrue("Maya is using your phone".equals(
                ControlStripRules.text("Maya is using your phone", null)));
        assertTrue("Maya is using your phone".equals(
                ControlStripRules.text("Maya is using your phone", "   ")));
    }

    @Test
    public void glowRunsOnlyWhileShownAndScreenOnWithAnimationsOnAndNoBatterySaver() {
        assertTrue(ControlStripRules.animates(true, true, true, false));
        assertFalse(ControlStripRules.animates(false, true, true, false));
        assertFalse(ControlStripRules.animates(true, false, true, false));
        assertFalse("animations off: plain green border", ControlStripRules.animates(true, true, false, false));
        assertFalse("battery saver: plain green border", ControlStripRules.animates(true, true, true, true));
    }

    @Test
    public void middleHoleKeepsStopAtTheRightAndShortensTheLabelBeforeTheHole() {
        int w = 1080, stop = 190, pad = 20;
        ControlStripRules.Place p = ControlStripRules.place(w, 72, new int[][]{{492, 0, 610, 72}}, 0, 0, stop, pad);
        assertTrue("middle hole uses the short title", p.shortTitle);
        assertTrue("Stop stays at the far right", p.stopX == w - stop);
        assertTrue("no right safe inset from a middle hole", p.safeRight == 0);
        assertTrue("label starts at the left", p.labelLeft == pad);
        assertTrue("label ends before the hole", p.labelRight == 492 - pad);
    }

    @Test
    public void cornerHolesKeepSafeInsetsAndTheLongTitle() {
        int w = 1080, stop = 190, pad = 20;
        ControlStripRules.Place left = ControlStripRules.place(w, 72, new int[][]{{0, 0, 90, 72}}, 0, 0, stop, pad);
        assertFalse("left corner keeps the full title", left.shortTitle);
        assertTrue(left.safeLeft == 90 && left.safeRight == 0);
        assertTrue(left.stopX == w - stop);
        assertTrue(left.labelLeft == pad + 90);
        assertTrue(left.labelRight == w - stop - pad);

        ControlStripRules.Place right = ControlStripRules.place(w, 72, new int[][]{{990, 0, 1080, 72}}, 0, 0, stop, pad);
        assertFalse("right corner keeps the full title", right.shortTitle);
        assertTrue(right.safeLeft == 0 && right.safeRight == 90);
        assertTrue("Stop sits beside a right corner cutout", right.stopX == w - stop - 90);
        assertTrue(right.labelRight == right.stopX - pad);
    }

    @Test
    public void noCutoutAndSidewaysWorkAtAnyWidth() {
        ControlStripRules.Place none = ControlStripRules.place(1080, 72, null, 0, 0, 190, 20);
        assertFalse(none.shortTitle);
        assertTrue(none.stopX == 1080 - 190 && none.safeLeft == 0 && none.safeRight == 0);
        assertTrue(none.labelLeft == 20 && none.labelRight == 1080 - 190 - 20);

        // sideways: wide screen, a hole in the top middle, and another at the left edge
        ControlStripRules.Place middle = ControlStripRules.place(2400, 96, new int[][]{{1092, 0, 1210, 96}}, 0, 0, 190, 20);
        assertTrue(middle.shortTitle && middle.stopX == 2400 - 190 && middle.labelRight == 1092 - 20);
        ControlStripRules.Place edge = ControlStripRules.place(2400, 96, new int[][]{{0, 0, 130, 96}}, 0, 0, 190, 20);
        assertFalse(edge.shortTitle);
        assertTrue(edge.safeLeft == 130 && edge.labelLeft == 150 && edge.stopX == 2400 - 190);
    }

    @Test
    public void bandSitsBelowStatusBarAndCutoutsInPortraitAndLandscape() throws Exception {
        // Portrait with status bar 72px and taller middle punch-hole cutout 84px.
        ControlStripRules.Band portrait = ControlStripRules.band(1080, 72, 84, 0, 0, 48);
        assertTrue(portrait.x == 0 && portrait.y == 84 && portrait.width == 1080 && portrait.height == 72);
        // Cutout above the strip band is filtered out, so the full title shows below the status bar.
        assertTrue(ControlStripRules.bandCutouts(new int[][]{{492, 0, 610, 84}}, portrait.y, portrait.height, portrait.x, portrait.width) == null);

        // Landscape with side camera cutout (left=90), navigation bar (right=96), and status bar (48).
        ControlStripRules.Band landscape = ControlStripRules.band(2400, 48, 48, 90, 96, 48);
        assertTrue(landscape.x == 90 && landscape.y == 48 && landscape.width == 2400 - 90 - 96 && landscape.height == 48);
        assertTrue(ControlStripRules.bandCutouts(new int[][]{{0, 480, 90, 600}}, landscape.y, landscape.height, landscape.x, landscape.width) == null);

        String strip = read("src/main/java/app/maya/ControlStrip.java");
        assertTrue("uses ignoring-visibility window insets",
                strip.contains("getInsetsIgnoringVisibility") && strip.contains("setFitInsetsTypes(0)"));
    }

    @Test
    public void colourAndOverlayPropertiesHold() throws Exception {
        String colors = read("src/main/res/values/colors.xml");
        assertTrue(colors.contains("name=\"control_strip_border\""));
        String strip = read("src/main/java/app/maya/ControlStrip.java");
        assertTrue("border colour comes from the one resource",
                strip.contains("R.color.control_strip_border") && !strip.contains("#39FF88"));
        assertTrue("the strip is an accessibility overlay that takes no focus",
                strip.contains("TYPE_ACCESSIBILITY_OVERLAY") && strip.contains("FLAG_NOT_FOCUSABLE"));
        assertTrue("the strip body lets touches through", strip.contains("FLAG_NOT_TOUCHABLE"));
        assertTrue("the stop window is touchable", strip.contains("FLAG_NOT_TOUCH_MODAL"));
        assertTrue("clear of camera cutout", strip.contains("getBoundingRects()"));
        assertTrue("checks animators and battery saver",
                strip.contains("areAnimatorsEnabled()") && strip.contains("isPowerSaveMode()"));
    }

    @Test
    public void bubbleUsesStripInsteadOfLongPillLabelWhileControlling() throws Exception {
        String bubble = read("src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("controlStrip.show("));
        assertFalse("old marigold label is no longer put in the bubble pill",
                bubble.contains("R.string.bubble_using_phone_status"));
    }
}
