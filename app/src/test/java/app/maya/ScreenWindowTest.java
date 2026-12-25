package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Status bar, navigation bar, notification shade, heads-up and volume panel are not dialogs.
 * Permission, uninstall, installer and power dialogs are. A split-screen app that is not the
 * control's app is not a dialog of it.
 */
public class ScreenWindowTest {
    private static final int W = 1080, H = 1920;
    private static final String UI = "com.android.systemui";
    private static final String APP = "com.whatsapp";

    @Test
    public void eachKindOfSystemWindow() {
        assertFalse("status bar", dialog(ScreenDecision.WIN_SYSTEM, UI, 0, 0, W, 72, false, false, APP, 540, 960));
        assertFalse("navigation bar", dialog(ScreenDecision.WIN_SYSTEM, UI, 0, 1848, W, H, false, false, APP, 540, 960));
        assertFalse("notification shade", dialog(ScreenDecision.WIN_SYSTEM, UI, 0, 0, W, H, true, true, APP, 540, 960));
        assertTrue("notification in the shade", dialog(ScreenDecision.WIN_SYSTEM, UI, 0, 0, W, H, true, true, UI, 540, 400));
        assertFalse("heads-up", dialog(ScreenDecision.WIN_SYSTEM, UI, 24, 16, 1056, 260, false, false, APP, 540, 960));
        assertFalse("volume panel", dialog(ScreenDecision.WIN_SYSTEM, UI, 720, 820, 1040, 1080, false, false, APP, 540, 960));

        assertTrue("permission", dialog(ScreenDecision.WIN_SYSTEM, "com.google.android.permissioncontroller",
                120, 560, 960, 1380, true, true, APP, 540, 960));
        assertTrue("uninstall / installer", dialog(ScreenDecision.WIN_SYSTEM, "com.google.android.packageinstaller",
                100, 500, 980, 1400, true, true, APP, 540, 960));
        assertTrue("power", dialog(ScreenDecision.WIN_SYSTEM, "com.android.settings",
                200, 640, 880, 1280, true, true, APP, 540, 960));
        assertTrue("systemui power / permission sheet", dialog(ScreenDecision.WIN_SYSTEM, UI,
                80, 700, 1000, 1400, true, true, APP, 540, 960));

        assertTrue("control in the status bar", dialog(ScreenDecision.WIN_SYSTEM, UI, 0, 0, W, 72, false, false, UI, 540, 36));
        assertFalse("keyboard", dialog(ScreenDecision.WIN_INPUT_METHOD, "com.google.android.inputmethod.latin",
                0, 1100, W, H, true, true, APP, 540, 960));
        assertFalse("a11y overlay", dialog(ScreenDecision.WIN_A11Y_OVERLAY, "app.maya.debug",
                0, 0, W, H, true, true, APP, 540, 960));

        assertFalse("focused app is not a dialog", dialog(ScreenDecision.WIN_APPLICATION, APP,
                0, 72, W, 1848, true, true, APP, 540, 960));
        assertTrue("in-app dialog of the same app", dialog(ScreenDecision.WIN_APPLICATION, APP,
                80, 400, 1000, 1500, false, false, APP, 540, 960));
        assertFalse("split-screen other app", dialog(ScreenDecision.WIN_APPLICATION, "com.google.android.youtube",
                0, 0, W / 2, H, false, false, APP, 810, 960));
        assertFalse("picture-in-picture other app", dialog(ScreenDecision.WIN_APPLICATION, "com.google.android.youtube",
                700, 1400, 1060, 1880, false, false, APP, 540, 960));
        assertFalse("split divider", dialog(ScreenDecision.WIN_SPLIT, "", 536, 0, 544, H, false, false, APP, 540, 960));
    }

    @Test
    public void chromeWindowsNeverHoldADecidingWord() {
        assertTrue("status bar", ScreenDecision.chromeWindow(ScreenDecision.WIN_SYSTEM, UI, 0, 0, W, 72, W, H));
        assertTrue("navigation bar", ScreenDecision.chromeWindow(ScreenDecision.WIN_SYSTEM, UI, 0, 1848, W, H, W, H));
        assertTrue("keyboard", ScreenDecision.chromeWindow(ScreenDecision.WIN_INPUT_METHOD,
                "com.google.android.inputmethod.latin", 0, 1100, W, H, W, H));
        assertTrue("Maya bubble", ScreenDecision.chromeWindow(ScreenDecision.WIN_A11Y_OVERLAY, "app.maya",
                800, 1600, 1040, 1840, W, H));
        assertTrue("Maya app window", ScreenDecision.chromeWindow(ScreenDecision.WIN_APPLICATION, "app.maya.debug",
                0, 0, W, H, W, H));
        assertFalse("permission dialog", ScreenDecision.chromeWindow(ScreenDecision.WIN_SYSTEM,
                "com.google.android.permissioncontroller", 120, 560, 960, 1380, W, H));
        assertFalse("Chrome page", ScreenDecision.chromeWindow(ScreenDecision.WIN_APPLICATION, "com.android.chrome",
                0, 72, W, 1848, W, H));
        assertFalse("bar shape without the system UI package is not a proven bar",
                ScreenDecision.chromeWindow(ScreenDecision.WIN_SYSTEM, "com.android.chrome", 0, 0, W, 72, W, H));
        assertFalse("no package name is not a proven bar",
                ScreenDecision.chromeWindow(ScreenDecision.WIN_SYSTEM, "", 0, 0, W, 72, W, H));
        assertFalse("short permission at the top is never chrome",
                ScreenDecision.chromeWindow(ScreenDecision.WIN_SYSTEM, "com.google.android.permissioncontroller",
                        0, 0, W, 72, W, H));
        assertFalse("short permission at the bottom is never chrome",
                ScreenDecision.chromeWindow(ScreenDecision.WIN_SYSTEM, "com.google.android.permissioncontroller",
                        0, 1848, W, H, W, H));
        assertFalse("installer at bar size is never chrome",
                ScreenDecision.chromeWindow(ScreenDecision.WIN_SYSTEM, "com.google.android.packageinstaller",
                        0, 0, W, 72, W, H));
        assertFalse("power window at bar size is never chrome",
                ScreenDecision.chromeWindow(ScreenDecision.WIN_SYSTEM, "com.android.settings",
                        0, 1848, W, H, W, H));
        assertTrue("Maya only by the exact app id",
                ScreenDecision.chromeWindow(ScreenDecision.WIN_APPLICATION, "app.maya", 0, 0, W, H, W, H));
        assertFalse("another app is not Maya chrome",
                ScreenDecision.chromeWindow(ScreenDecision.WIN_APPLICATION, "com.maya.helper", 0, 0, W, H, W, H));
    }

    @Test
    public void permissionInstallerAndPowerAlwaysCountWhateverTheirSize() {
        assertTrue("short permission at the top", dialog(ScreenDecision.WIN_SYSTEM,
                "com.google.android.permissioncontroller", 0, 0, W, 72, false, false, APP, 540, 960));
        assertTrue("short permission at the bottom", dialog(ScreenDecision.WIN_SYSTEM,
                "com.google.android.permissioncontroller", 0, 1848, W, H, false, false, APP, 540, 960));
        assertTrue("short installer at the top", dialog(ScreenDecision.WIN_SYSTEM,
                "com.google.android.packageinstaller", 0, 0, W, 72, false, false, APP, 540, 960));
        assertTrue("short power at the bottom", dialog(ScreenDecision.WIN_SYSTEM,
                "com.android.settings", 0, 1848, W, H, false, false, APP, 540, 960));
        assertFalse("a chrome-sized system UI bar still is not a dialog",
                dialog(ScreenDecision.WIN_SYSTEM, UI, 0, 0, W, 72, false, false, APP, 540, 960));
        assertTrue("unnamed bar shape is not a proven bar, so it is not excluded as chrome",
                ScreenDecision.unnamedBarWindow(ScreenDecision.WIN_SYSTEM, "", 0, 0, W, 72, W, H));
        assertTrue(ScreenDecision.unnamedBarWindow(ScreenDecision.WIN_SYSTEM, null, 0, 1848, W, H, W, H));
        assertFalse(ScreenDecision.unnamedBarWindow(ScreenDecision.WIN_SYSTEM, UI, 0, 0, W, 72, W, H));
    }

    private static boolean dialog(int type, String pkg, int l, int t, int r, int b, boolean focused, boolean active,
                                  String controlPkg, int x, int y) {
        return ScreenDecision.countsAsDialog(type, pkg, l, t, r, b, focused, active, controlPkg, x, y, W, H);
    }
}
