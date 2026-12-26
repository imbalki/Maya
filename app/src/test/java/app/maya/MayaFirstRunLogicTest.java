package app.maya;

import org.junit.Test;

import static org.junit.Assert.*;

public class MayaFirstRunLogicTest {
    @Test public void oldGuideResumesAtUsefulStep() {
        assertEquals(MayaFirstRunLogic.HELLO, MayaFirstRunLogic.migrate(0));
        assertEquals(MayaFirstRunLogic.BRAIN, MayaFirstRunLogic.migrate(1));
        assertEquals(MayaFirstRunLogic.ACCESS, MayaFirstRunLogic.migrate(2));
        assertEquals(MayaFirstRunLogic.KEEP, MayaFirstRunLogic.migrate(3));
        assertEquals(MayaFirstRunLogic.STYLE, MayaFirstRunLogic.migrate(5));
        assertEquals(MayaFirstRunLogic.FIRST, MayaFirstRunLogic.clamp(100));
    }

    @Test public void downloadNeedsWifiUntilMobileDataIsChosen() {
        assertFalse(MayaFirstRunLogic.mayDownload(false, false));
        assertTrue(MayaFirstRunLogic.mayDownload(true, false));
        assertTrue(MayaFirstRunLogic.mayDownload(false, true));
    }

    @Test public void downloadSharesBrainProgressNumber() {
        assertEquals(2, MayaFirstRunLogic.progress(MayaFirstRunLogic.BRAIN));
        assertEquals(2, MayaFirstRunLogic.progress(MayaFirstRunLogic.DOWNLOAD));
        assertEquals(6, MayaFirstRunLogic.progress(MayaFirstRunLogic.FIRST));
    }

    @Test public void languagesAreCombinedAndNeverEmpty() {
        assertEquals("en-IN,hi-IN", MayaFirstRunLogic.languages(true, true, false));
        assertEquals("ta-IN", MayaFirstRunLogic.languages(false, false, true));
        assertEquals("en-IN", MayaFirstRunLogic.languages(false, false, false));
    }

    @Test public void unknownHomeStyleFallsBackToTalk() {
        assertEquals("talk", MayaFirstRunLogic.homeStyle("something else"));
        assertEquals("cards", MayaFirstRunLogic.homeStyle("cards"));
    }
}
