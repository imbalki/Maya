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
