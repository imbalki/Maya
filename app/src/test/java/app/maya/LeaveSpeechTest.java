package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Every line of the leaving-speech rule: the owner's act stops it; Maya's own act goes on. */
public class LeaveSpeechTest {

    @Test
    public void ownerHomeRecentsBackFoldCloseSwitchAndTouchStop() {
        assertTrue(LeaveSpeech.stops(LeaveSpeech.Why.OWNER_HOME));
        assertTrue(LeaveSpeech.stops(LeaveSpeech.Why.OWNER_RECENTS));
        assertTrue(LeaveSpeech.stops(LeaveSpeech.Why.OWNER_BACK_OUT));
        assertTrue(LeaveSpeech.stops(LeaveSpeech.Why.OWNER_FOLD_BUBBLE));
        assertTrue(LeaveSpeech.stops(LeaveSpeech.Why.OWNER_CLOSE_BUBBLE));
        assertTrue(LeaveSpeech.stops(LeaveSpeech.Why.OWNER_SWITCH_APP));
        assertTrue(LeaveSpeech.stops(LeaveSpeech.Why.OWNER_TOUCH));
        assertTrue(LeaveSpeech.hush(LeaveSpeech.Why.OWNER_HOME, false));
        assertTrue(LeaveSpeech.hush(LeaveSpeech.Why.OWNER_RECENTS, false));
        assertTrue(LeaveSpeech.hush(LeaveSpeech.Why.OWNER_BACK_OUT, false));
        assertTrue(LeaveSpeech.hush(LeaveSpeech.Why.OWNER_FOLD_BUBBLE, false));
        assertTrue(LeaveSpeech.hush(LeaveSpeech.Why.OWNER_CLOSE_BUBBLE, false));
        assertTrue(LeaveSpeech.hush(LeaveSpeech.Why.OWNER_SWITCH_APP, false));
        assertTrue(LeaveSpeech.hush(LeaveSpeech.Why.OWNER_TOUCH, false));
    }

    @Test
    public void mayaOpenFoldHomeScreensPermissionRotationScreenOffAndLiveGoOn() {
        assertFalse(LeaveSpeech.stops(LeaveSpeech.Why.MAYA_OPEN_APP));
        assertFalse(LeaveSpeech.stops(LeaveSpeech.Why.MAYA_FOLD_STEP));
        assertFalse(LeaveSpeech.stops(LeaveSpeech.Why.MAYA_HOME_BACK));
        assertFalse(LeaveSpeech.stops(LeaveSpeech.Why.FLOAT_TO_FULL));
        assertFalse(LeaveSpeech.stops(LeaveSpeech.Why.MAYA_SCREENS));
        assertFalse(LeaveSpeech.stops(LeaveSpeech.Why.SYSTEM_BOX));
        assertFalse(LeaveSpeech.stops(LeaveSpeech.Why.ROTATION));
        assertFalse(LeaveSpeech.stops(LeaveSpeech.Why.SCREEN_OFF));
        assertFalse(LeaveSpeech.stops(LeaveSpeech.Why.LIVE_VOICE));
        assertFalse(LeaveSpeech.hush(LeaveSpeech.Why.MAYA_OPEN_APP, false));
        assertFalse(LeaveSpeech.hush(LeaveSpeech.Why.MAYA_FOLD_STEP, false));
        assertFalse(LeaveSpeech.hush(LeaveSpeech.Why.MAYA_HOME_BACK, false));
        assertFalse(LeaveSpeech.hush(LeaveSpeech.Why.FLOAT_TO_FULL, false));
        assertFalse(LeaveSpeech.hush(LeaveSpeech.Why.MAYA_SCREENS, false));
        assertFalse(LeaveSpeech.hush(LeaveSpeech.Why.SYSTEM_BOX, false));
        assertFalse(LeaveSpeech.hush(LeaveSpeech.Why.ROTATION, false));
        assertFalse(LeaveSpeech.hush(LeaveSpeech.Why.SCREEN_OFF, false));
        assertFalse(LeaveSpeech.hush(LeaveSpeech.Why.LIVE_VOICE, false));
    }

    @Test
    public void liveVoiceNeverStopsForAnOwnerLeave() {
        for (LeaveSpeech.Why why : LeaveSpeech.Why.values()) {
            assertFalse(LeaveSpeech.hush(why, true));
        }
    }

    @Test
    public void closeSystemDialogsHomeAndRecentsCountUnlessMayaPressed() {
        assertTrue(LeaveSpeech.ownerSystemLeave(LeaveSpeech.HOMEKEY, false));
        assertTrue(LeaveSpeech.ownerSystemLeave(LeaveSpeech.RECENTAPPS, false));
        assertTrue("gesture navigation swipe-home", LeaveSpeech.ownerSystemLeave(LeaveSpeech.FS_GESTURE, false));
        assertFalse("Maya pressed Home as a step", LeaveSpeech.ownerSystemLeave(LeaveSpeech.HOMEKEY, true));
        assertFalse(LeaveSpeech.ownerSystemLeave(LeaveSpeech.RECENTAPPS, true));
        assertFalse(LeaveSpeech.ownerSystemLeave(LeaveSpeech.FS_GESTURE, true));
        assertFalse(LeaveSpeech.ownerSystemLeave("voiceinteraction", false));
        assertFalse(LeaveSpeech.ownerSystemLeave("globalactions", false));
        assertFalse(LeaveSpeech.ownerSystemLeave(null, false));
        assertFalse(LeaveSpeech.ownerSystemLeave("", false));
    }

    @Test
    public void ownerBackOutIsTheLastMayaScreenFinishing() {
        assertTrue(LeaveSpeech.ownerBackOut(true, true, false));
        assertFalse("another Maya screen is under it", LeaveSpeech.ownerBackOut(true, false, false));
        assertFalse("still in this screen", LeaveSpeech.ownerBackOut(false, true, false));
        assertFalse("rotation", LeaveSpeech.ownerBackOut(true, true, true));
        assertFalse(LeaveSpeech.ownerBackOut(false, false, true));
    }

    @Test
    public void permissionAndInstallerBoxesAreSystemBoxes() {
        assertTrue(LeaveSpeech.systemBox("com.google.android.permissioncontroller"));
        assertTrue(LeaveSpeech.systemBox("com.google.android.packageinstaller"));
        assertTrue(LeaveSpeech.systemBox("com.android.systemui"));
        assertTrue(LeaveSpeech.systemBox("android"));
        assertTrue(LeaveSpeech.systemBox("com.android.intentresolver"));
        assertTrue(LeaveSpeech.systemBox("com.google.android.gms"));
        assertFalse(LeaveSpeech.systemBox("com.android.chrome"));
        assertFalse(LeaveSpeech.systemBox(null));
    }

    @Test
    public void mayaActingCoversTheNextSystemDialog() {
        LeaveSpeech.resetForTest();
        LeaveSpeech.mayaNav();
        assertTrue(LeaveSpeech.mayaNavNow());
        assertFalse(LeaveSpeech.ownerSystemLeave(LeaveSpeech.HOMEKEY, LeaveSpeech.mayaNavNow()));
    }

    @Test
    public void mayaActingEndsWhenTheOpenedAppIsInFront() {
        LeaveSpeech.resetForTest();
        LeaveSpeech.mayaActing();
        assertTrue(LeaveSpeech.mayaActingNow());
        LeaveSpeech.openedAppFront(true, "app.maya");
        assertTrue("still Maya: keep the window", LeaveSpeech.mayaActingNow());
        LeaveSpeech.openedAppFront(false, "com.android.systemui");
        assertTrue("a system dialog is not the opened app", LeaveSpeech.mayaActingNow());
        LeaveSpeech.openedAppFront(false, "com.android.chrome");
        assertFalse("the app she opened is in front", LeaveSpeech.mayaActingNow());
    }

    @Test
    public void ownerHomeDuringAppOpenStillStops() {
        LeaveSpeech.resetForTest();
        LeaveSpeech.mayaActing();
        assertTrue(LeaveSpeech.mayaActingNow());
        assertFalse(LeaveSpeech.mayaNavNow());
        assertTrue("the owner's Home still counts while Maya only opened an app",
                LeaveSpeech.ownerSystemLeave(LeaveSpeech.HOMEKEY, LeaveSpeech.mayaNavNow()));
        assertTrue(LeaveSpeech.stops(LeaveSpeech.Why.OWNER_HOME));
        assertTrue(LeaveSpeech.stops(LeaveSpeech.Why.OWNER_RECENTS));
        assertTrue(LeaveSpeech.stops(LeaveSpeech.Why.OWNER_TOUCH));
    }

    @Test
    public void actingUsesASteadyClockOfAboutSixSeconds() throws Exception {
        String src = TestFiles.read("src/main/java/app/maya/LeaveSpeech.java");
        assertTrue(src.contains("SystemClock.elapsedRealtime()"));
        assertTrue(src.contains("ACTING_MS = 6_000") || src.contains("ACTING_MS = 6000"));
        assertFalse(src.contains("currentTimeMillis()"));
    }
}
