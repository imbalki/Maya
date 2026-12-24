package app.maya;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MayaBrowserLogicTest {

    @Test
    public void settingsRowsContainOnlyBuddyBackedSwitch() {
        assertEquals(Collections.singletonList(MayaBrowserLogic.SettingRow.BACKGROUND_BROWSER),
                MayaBrowserLogic.settingsRows());
    }

    @Test
    public void statusCoversOffLinuxMissingInstallingStartingRunningIdleAndError() {
        assertEquals(MayaBrowserLogic.StatusKind.LINUX_MISSING,
                MayaBrowserLogic.statusFor(false, false, false, MayaBrowserLogic.EngineState.OFF, ""));
        assertEquals(MayaBrowserLogic.StatusKind.INSTALLING,
                MayaBrowserLogic.statusFor(false, true, false, MayaBrowserLogic.EngineState.INSTALLING, ""));
        assertEquals(MayaBrowserLogic.StatusKind.OFF,
                MayaBrowserLogic.statusFor(false, true, true, MayaBrowserLogic.EngineState.OFF, ""));
        assertEquals(MayaBrowserLogic.StatusKind.NOT_INSTALLED,
                MayaBrowserLogic.statusFor(true, true, false, MayaBrowserLogic.EngineState.OFF, ""));
        assertEquals(MayaBrowserLogic.StatusKind.IDLE,
                MayaBrowserLogic.statusFor(true, true, true, MayaBrowserLogic.EngineState.OFF, ""));
        assertEquals(MayaBrowserLogic.StatusKind.STARTING,
                MayaBrowserLogic.statusFor(true, true, true, MayaBrowserLogic.EngineState.STARTING, ""));
        assertEquals(MayaBrowserLogic.StatusKind.RUNNING,
                MayaBrowserLogic.statusFor(true, true, true, MayaBrowserLogic.EngineState.READY, ""));
        assertEquals(MayaBrowserLogic.StatusKind.ERROR,
                MayaBrowserLogic.statusFor(true, true, true, MayaBrowserLogic.EngineState.ERROR, "failed"));
    }

    @Test
    public void networkKindAndDownloadConfirmAreTruthful() {
        assertEquals(MayaBrowserLogic.NetworkKind.UNKNOWN, MayaBrowserLogic.downloadNetworkKind(true, true, true));
        assertEquals(MayaBrowserLogic.NetworkKind.OFFLINE, MayaBrowserLogic.downloadNetworkKind(false, false, false));
        assertEquals(MayaBrowserLogic.NetworkKind.WIFI, MayaBrowserLogic.downloadNetworkKind(false, true, true));
        assertEquals(MayaBrowserLogic.NetworkKind.MOBILE, MayaBrowserLogic.downloadNetworkKind(false, true, false));

        assertTrue(MayaBrowserLogic.needsDownloadConfirm(true, true, false, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.needsDownloadConfirm(true, true, true, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.needsDownloadConfirm(true, false, false, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.needsDownloadConfirm(false, true, false, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.needsDownloadConfirm(true, true, false, MayaBrowserLogic.EngineState.INSTALLING));
    }

    @Test
    public void wipeAndProgressGating() {
        assertTrue(MayaBrowserLogic.canWipe(true, true, false, false, MayaBrowserLogic.EngineState.OFF));
        assertTrue(MayaBrowserLogic.canWipe(true, false, true, false, MayaBrowserLogic.EngineState.READY));
        assertFalse(MayaBrowserLogic.canWipe(true, true, true, true, MayaBrowserLogic.EngineState.READY));
        assertFalse(MayaBrowserLogic.canWipe(true, false, false, false, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.canWipe(false, true, true, false, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.canWipe(true, true, true, false, MayaBrowserLogic.EngineState.INSTALLING));

        assertTrue(MayaBrowserLogic.showProgressBar(MayaBrowserLogic.StatusKind.INSTALLING));
        assertTrue(MayaBrowserLogic.showProgressBar(MayaBrowserLogic.StatusKind.STARTING));
        assertFalse(MayaBrowserLogic.showProgressBar(MayaBrowserLogic.StatusKind.RUNNING));
        assertFalse(MayaBrowserLogic.showProgressBar(MayaBrowserLogic.StatusKind.OFF));
    }

    @Test
    public void controlStatePrioritizesApprovalCardsMarksAndPausedCorrectly() {
        assertEquals(MayaBrowserLogic.ControlState.LINUX_MISSING,
                MayaBrowserLogic.controlStateFor(false, true, MayaBrowserLogic.EngineState.READY, true, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.OFF,
                MayaBrowserLogic.controlStateFor(true, false, MayaBrowserLogic.EngineState.OFF, false, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.INSTALLING,
                MayaBrowserLogic.controlStateFor(true, true, MayaBrowserLogic.EngineState.INSTALLING, false, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.ERROR,
                MayaBrowserLogic.controlStateFor(true, true, MayaBrowserLogic.EngineState.ERROR, false, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.WAITING_CARD,
                MayaBrowserLogic.controlStateFor(true, true, MayaBrowserLogic.EngineState.READY, true, true, true, true, true));
        assertEquals(MayaBrowserLogic.ControlState.WAITING_MARKS,
                MayaBrowserLogic.controlStateFor(true, true, MayaBrowserLogic.EngineState.READY, true, false, false, false, true));
        assertEquals(MayaBrowserLogic.ControlState.PAUSED_BROWSER,
                MayaBrowserLogic.controlStateFor(true, true, MayaBrowserLogic.EngineState.READY, true, true, true, false, false));
        assertEquals(MayaBrowserLogic.ControlState.PAUSED_OTHER,
                MayaBrowserLogic.controlStateFor(true, true, MayaBrowserLogic.EngineState.READY, true, true, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.MAYA_WORKING,
                MayaBrowserLogic.controlStateFor(true, true, MayaBrowserLogic.EngineState.READY, true, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.STARTING,
                MayaBrowserLogic.controlStateFor(true, true, MayaBrowserLogic.EngineState.STARTING, false, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.USER_IDLE,
                MayaBrowserLogic.controlStateFor(true, true, MayaBrowserLogic.EngineState.READY, false, false, false, false, false));

        assertTrue(MayaBrowserLogic.showCarryOnButton(MayaBrowserLogic.ControlState.PAUSED_BROWSER));
        assertTrue(MayaBrowserLogic.showCarryOnButton(MayaBrowserLogic.ControlState.PAUSED_OTHER));
        assertFalse(MayaBrowserLogic.showCarryOnButton(MayaBrowserLogic.ControlState.MAYA_WORKING));
        assertTrue(MayaBrowserLogic.showTakeOverButton(MayaBrowserLogic.ControlState.MAYA_WORKING));
        assertFalse(MayaBrowserLogic.showTakeOverButton(MayaBrowserLogic.ControlState.PAUSED_BROWSER));
    }

    @Test
    public void normalizeUrlAndDisplayUrlHandleBlankSchemesAndSearch() {
        assertEquals("", MayaBrowserLogic.displayUrl(null));
        assertEquals("", MayaBrowserLogic.displayUrl(""));
        assertEquals("", MayaBrowserLogic.displayUrl("about:blank"));
        assertEquals("https://example.com/shop", MayaBrowserLogic.displayUrl(" https://example.com/shop "));

        assertEquals("", MayaBrowserLogic.normalizeUrl("   "));
        assertEquals("https://example.com", MayaBrowserLogic.normalizeUrl("https://example.com"));
        assertEquals("http://example.com/a", MayaBrowserLogic.normalizeUrl("http://example.com/a"));
        assertEquals("https://example.com", MayaBrowserLogic.normalizeUrl("example.com"));
        assertEquals("https://duckduckgo.com/?q=usb+charger", MayaBrowserLogic.normalizeUrl("usb charger"));
        assertEquals("", MayaBrowserLogic.normalizeUrl("javascript:alert(1)"));
        assertEquals("", MayaBrowserLogic.normalizeUrl("file:///etc/passwd"));
        assertEquals("", MayaBrowserLogic.normalizeUrl("content://app.maya.files/secret"));
    }

    @Test
    public void engineStateAndHelpersHandleNullAndUnknown() {
        assertEquals(MayaBrowserLogic.EngineState.OFF, MayaBrowserLogic.engineStateFromName(null));
        assertEquals(MayaBrowserLogic.EngineState.OFF, MayaBrowserLogic.engineStateFromName("unknown"));
        assertEquals(MayaBrowserLogic.EngineState.READY, MayaBrowserLogic.engineStateFromName("READY"));
        assertEquals("fallback", MayaBrowserLogic.safeDetail("  ", "fallback"));
        assertEquals("oops", MayaBrowserLogic.safeDetail(" oops ", "fallback"));
        assertEquals("user", MayaBrowserLogic.resolveKey(null));
        assertEquals("user", MayaBrowserLogic.resolveKey("  "));
        assertEquals("chat-1", MayaBrowserLogic.resolveKey(" chat-1 "));
    }
}
