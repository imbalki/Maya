package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Screenshot keep=true saves to Pictures/Maya unless the screen is private, OTP, bank or password. */
public class ScreenshotKeepTest {

    @Test
    public void keepIsOffByDefaultAndNamedInTheTool() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int shot = tools.indexOf("t.put(tool(\"screenshot\"");
        assertTrue(shot >= 0);
        String spec = tools.substring(shot, tools.indexOf("t.put(tool(\"wait\"", shot));
        assertTrue(spec.contains("\"keep\""));
        assertTrue("default off: optBoolean keep is false when omitted",
                tools.contains("screenshot(a.optBoolean(\"show\"), a.optBoolean(\"keep\"))"));
        assertTrue(tools.contains("Pictures/Maya"));
        assertTrue(tools.contains("Maya_"));
    }

    @Test
    public void passwordBankOtpAndUnknownAreNotKept() {
        Guard.clearPaySeen();
        assertTrue(Tools.keepForbidden(null, false));
        assertTrue(Tools.keepForbidden("", false));
        assertTrue(Tools.keepForbidden("com.android.chrome", true));
        assertTrue(Tools.keepForbidden("com.google.android.apps.authenticator2", false));
        assertTrue(Tools.keepForbidden("com.bitwarden.app", false));
        assertTrue(Tools.keepForbidden("com.example.mybank", false));
        assertTrue(Tools.keepForbidden("com.phonepe.app", false));
        assertFalse(Tools.keepForbidden("com.android.chrome", false));
        assertFalse(Tools.keepForbidden("com.google.android.gm", false));
    }

    @Test
    public void galleryOwnPicturesStaySkippedByAttach() {
        GalleryPick.Image maya = new GalleryPick.Image(1, "Maya_20261230_120000.jpg", "Maya",
                "Pictures/Maya/", 1, "image/jpeg", "content://img/1", 100);
        assertTrue(GalleryPick.own(maya));
        assertTrue(GalleryPick.isScreenshot(new GalleryPick.Image(2, "Screenshot_1.png", "Screenshots",
                "Pictures/Screenshots/", 2, "image/png", "content://img/2", 100)));
    }
}
