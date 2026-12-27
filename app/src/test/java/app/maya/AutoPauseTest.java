package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Which touches are the user answering Android's permission question that Maya asked, and which take the phone. */
public class AutoPauseTest {
    private static final String OTHER = "com.example.notes";

    @Test
    public void aTouchOnTheQuestionDoesNotPause() {
        for (String front : new String[]{"com.android.permissioncontroller", "com.google.android.permissioncontroller",
                "com.samsung.android.permissioncontroller", "com.google.android.packageinstaller", null}) {
            assertTrue(front, AutoPause.onPermission(150, 100, 0, front));
        }
    }

    @Test
    public void theTapThatAnsweredItMayBeHeardOfLater() {
        assertTrue(AutoPause.onPermission(190, 100, 200, OTHER));
        assertFalse("after it had gone", AutoPause.onPermission(201, 100, 200, OTHER));
    }

    @Test
    public void aTouchInAnotherAppStillPauses() {
        assertFalse("the question was left for another app", AutoPause.onPermission(150, 100, 0, OTHER));
        assertFalse("before it was asked", AutoPause.onPermission(90, 100, 0, null));
        assertFalse("none was asked", AutoPause.onPermission(150, 0, 0, "com.android.permissioncontroller"));
    }

    @Test
    public void everyPermissionMayaAsksForCounts() throws Exception {
        String src = NamelessSpotTest.read("src/main/java/app/maya/PhoneToolActivity.java");
        assertTrue(src.contains("asking = !CLIPBOARD.equals(job) && !PHOTO.equals(job);"));
        assertEquals("told once when it ends, however it ends", 3, src.split("answered\\(\\)", -1).length - 1);
        assertTrue(NamelessSpotTest.read("src/main/java/app/maya/MayaService.java").contains("AutoPause.onPermission(at, front)"));
    }
}
