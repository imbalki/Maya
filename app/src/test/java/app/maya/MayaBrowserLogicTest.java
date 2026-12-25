package app.maya;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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
    public void networkInfoUsesTransportAndMeteredFlagTruthfully() {
        MayaBrowserLogic.NetworkInfo unknown =
                MayaBrowserLogic.downloadNetworkInfo(true, true, true, false, false);
        assertEquals(MayaBrowserLogic.NetworkKind.UNKNOWN, unknown.kind);
        assertFalse(unknown.mayCostData());

        MayaBrowserLogic.NetworkInfo offline =
                MayaBrowserLogic.downloadNetworkInfo(false, false, false, false, false);
        assertEquals(MayaBrowserLogic.NetworkKind.OFFLINE, offline.kind);
        assertFalse(offline.mayCostData());

        MayaBrowserLogic.NetworkInfo wifiUnmetered =
                MayaBrowserLogic.downloadNetworkInfo(false, true, true, false, false);
        assertEquals(MayaBrowserLogic.NetworkKind.WIFI, wifiUnmetered.kind);
        assertFalse(wifiUnmetered.metered);
        assertFalse(wifiUnmetered.mayCostData());

        MayaBrowserLogic.NetworkInfo wifiMetered =
                MayaBrowserLogic.downloadNetworkInfo(false, true, true, false, true);
        assertEquals(MayaBrowserLogic.NetworkKind.WIFI, wifiMetered.kind);
        assertTrue(wifiMetered.metered);
        assertTrue(wifiMetered.mayCostData());

        MayaBrowserLogic.NetworkInfo mobileMetered =
                MayaBrowserLogic.downloadNetworkInfo(false, true, false, true, true);
        assertEquals(MayaBrowserLogic.NetworkKind.MOBILE, mobileMetered.kind);
        assertTrue(mobileMetered.metered);
        assertTrue(mobileMetered.mayCostData());

        MayaBrowserLogic.NetworkInfo mobileUnmetered =
                MayaBrowserLogic.downloadNetworkInfo(false, true, false, true, false);
        assertEquals(MayaBrowserLogic.NetworkKind.MOBILE, mobileUnmetered.kind);
        assertFalse(mobileUnmetered.metered);
        assertFalse(mobileUnmetered.mayCostData());

        MayaBrowserLogic.NetworkInfo otherMetered =
                MayaBrowserLogic.downloadNetworkInfo(false, true, false, false, true);
        assertEquals(MayaBrowserLogic.NetworkKind.OTHER, otherMetered.kind);
        assertTrue(otherMetered.mayCostData());

        MayaBrowserLogic.NetworkInfo otherUnmetered =
                MayaBrowserLogic.downloadNetworkInfo(false, true, false, false, false);
        assertEquals(MayaBrowserLogic.NetworkKind.OTHER, otherUnmetered.kind);
        assertFalse(otherUnmetered.mayCostData());
    }

    @Test
    public void downloadConfirmCannotBeBypassedWhenSwitchOnButNotInstalled() {
        assertTrue(MayaBrowserLogic.needsDownloadConfirm(true, true, false, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.needsDownloadConfirm(true, true, true, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.needsDownloadConfirm(true, false, false, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.needsDownloadConfirm(false, true, false, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.needsDownloadConfirm(true, true, false, MayaBrowserLogic.EngineState.INSTALLING));

        // Switch already ON, Chromium missing -> Open browser and live view must NOT auto-start.
        assertTrue(MayaBrowserLogic.needsDownloadBeforeOpen(true, false, MayaBrowserLogic.EngineState.OFF));
        assertTrue(MayaBrowserLogic.needsDownloadBeforeOpen(true, false, MayaBrowserLogic.EngineState.ERROR));
        assertFalse(MayaBrowserLogic.needsDownloadBeforeOpen(true, false, MayaBrowserLogic.EngineState.INSTALLING));
        assertFalse(MayaBrowserLogic.needsDownloadBeforeOpen(true, true, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.shouldAutoStartEngine(true, true, false, MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.shouldAutoStartEngine(true, true, false, MayaBrowserLogic.EngineState.INSTALLING));
        assertTrue(MayaBrowserLogic.shouldAutoStartEngine(true, true, true, MayaBrowserLogic.EngineState.OFF));
    }

    @Test
    public void wipeOutcomeOnlyReportsDoneWhenNothingRemains() {
        assertEquals(MayaBrowserLogic.WipeOutcome.DONE,
                MayaBrowserLogic.wipeOutcome(false, false, false, false));
        assertEquals(MayaBrowserLogic.WipeOutcome.LEFTOVERS,
                MayaBrowserLogic.wipeOutcome(false, false, true, false));
        assertEquals(MayaBrowserLogic.WipeOutcome.LEFTOVERS,
                MayaBrowserLogic.wipeOutcome(false, false, false, true));
        assertEquals(MayaBrowserLogic.WipeOutcome.FAILED,
                MayaBrowserLogic.wipeOutcome(false, true, false, false));
        assertEquals(MayaBrowserLogic.WipeOutcome.BUSY,
                MayaBrowserLogic.wipeOutcome(true, false, true, true));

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
    public void controlStateWhenNotPausedFollowsExpectedPriority() {
        assertEquals(MayaBrowserLogic.ControlState.LINUX_MISSING,
                MayaBrowserLogic.controlStateFor(false, true, false, MayaBrowserLogic.EngineState.READY, true, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.OFF,
                MayaBrowserLogic.controlStateFor(true, false, true, MayaBrowserLogic.EngineState.OFF, false, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.INSTALLING,
                MayaBrowserLogic.controlStateFor(true, true, false, MayaBrowserLogic.EngineState.INSTALLING, false, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.NOT_INSTALLED,
                MayaBrowserLogic.controlStateFor(true, true, false, MayaBrowserLogic.EngineState.OFF, false, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.ERROR,
                MayaBrowserLogic.controlStateFor(true, true, true, MayaBrowserLogic.EngineState.ERROR, false, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.WAITING_CARD,
                MayaBrowserLogic.controlStateFor(true, true, true, MayaBrowserLogic.EngineState.READY, true, false, false, true, true));
        assertEquals(MayaBrowserLogic.ControlState.WAITING_MARKS,
                MayaBrowserLogic.controlStateFor(true, true, true, MayaBrowserLogic.EngineState.READY, true, false, false, false, true));
        assertEquals(MayaBrowserLogic.ControlState.MAYA_WORKING,
                MayaBrowserLogic.controlStateFor(true, true, true, MayaBrowserLogic.EngineState.READY, true, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.STARTING,
                MayaBrowserLogic.controlStateFor(true, true, true, MayaBrowserLogic.EngineState.STARTING, false, false, false, false, false));
        assertEquals(MayaBrowserLogic.ControlState.USER_IDLE,
                MayaBrowserLogic.controlStateFor(true, true, true, MayaBrowserLogic.EngineState.READY, false, false, false, false, false));

        assertTrue(MayaBrowserLogic.showCarryOnButton(MayaBrowserLogic.ControlState.PAUSED_BROWSER));
        assertTrue(MayaBrowserLogic.showCarryOnButton(MayaBrowserLogic.ControlState.PAUSED_OTHER));
        assertFalse(MayaBrowserLogic.showCarryOnButton(MayaBrowserLogic.ControlState.MAYA_WORKING));
        assertTrue(MayaBrowserLogic.showTakeOverButton(MayaBrowserLogic.ControlState.MAYA_WORKING));
        assertFalse(MayaBrowserLogic.showTakeOverButton(MayaBrowserLogic.ControlState.PAUSED_BROWSER));
    }

    @Test
    public void pausedAlwaysShowsPersonInControlAndCarryOnPlusExtraNotices() {
        // Paused + browser OFF
        MayaBrowserLogic.LiveViewState pausedOff = MayaBrowserLogic.resolveLiveView(
                true, false, true, MayaBrowserLogic.EngineState.OFF, false, true, true, false, false);
        assertEquals(MayaBrowserLogic.ControlState.PAUSED_BROWSER, pausedOff.controlState);
        assertTrue(pausedOff.showCarryOn);
        assertFalse(pausedOff.showTakeOver);
        assertEquals(MayaBrowserLogic.ControlState.OFF, pausedOff.engineNotice);
        assertTrue(pausedOff.hasExtraNotice());

        // Paused + engine ERROR
        MayaBrowserLogic.LiveViewState pausedErr = MayaBrowserLogic.resolveLiveView(
                true, true, true, MayaBrowserLogic.EngineState.ERROR, true, true, true, false, false);
        assertEquals(MayaBrowserLogic.ControlState.PAUSED_BROWSER, pausedErr.controlState);
        assertTrue(pausedErr.showCarryOn);
        assertEquals(MayaBrowserLogic.ControlState.ERROR, pausedErr.engineNotice);

        // Paused + open approval card + highlighted marks + engine error
        MayaBrowserLogic.LiveViewState pausedAll = MayaBrowserLogic.resolveLiveView(
                true, true, true, MayaBrowserLogic.EngineState.ERROR, true, true, false, true, true);
        assertEquals(MayaBrowserLogic.ControlState.PAUSED_OTHER, pausedAll.controlState);
        assertTrue(pausedAll.showCarryOn);
        assertEquals(MayaBrowserLogic.ControlState.ERROR, pausedAll.engineNotice);
        assertTrue(pausedAll.showCardNotice);
        assertTrue(pausedAll.showMarksNotice);

        // Paused + Linux missing
        MayaBrowserLogic.LiveViewState pausedNoLinux = MayaBrowserLogic.resolveLiveView(
                false, true, false, MayaBrowserLogic.EngineState.OFF, false, true, false, false, false);
        assertEquals(MayaBrowserLogic.ControlState.PAUSED_OTHER, pausedNoLinux.controlState);
        assertTrue(pausedNoLinux.showCarryOn);
        assertEquals(MayaBrowserLogic.ControlState.LINUX_MISSING, pausedNoLinux.engineNotice);

        // Healthy paused state has no extra notice.
        MayaBrowserLogic.LiveViewState pausedClean = MayaBrowserLogic.resolveLiveView(
                true, true, true, MayaBrowserLogic.EngineState.READY, true, true, true, false, false);
        assertEquals(MayaBrowserLogic.ControlState.PAUSED_BROWSER, pausedClean.controlState);
        assertTrue(pausedClean.showCarryOn);
        assertNull(pausedClean.engineNotice);
        assertFalse(pausedClean.hasExtraNotice());
    }

    @Test
    public void frontTokenPreventsOlderActivityFromClearingNewerToken() {
        MayaBrowserLogic.FrontToken<Object> token = new MayaBrowserLogic.FrontToken<>();
        Object first = new Object();
        Object second = new Object();

        // Normal onPause -> onResume handoff
        String firstToken = token.acquire(first, "user");
        assertEquals("user", firstToken);
        assertTrue(token.release(first, firstToken, firstToken));
        String secondToken = token.acquire(second, "user");
        assertEquals("user", secondToken);
        assertEquals(second, token.owner());

        // Out-of-order stale release must NOT clear newer owner's token.
        assertFalse(token.release(first, firstToken, secondToken));
        assertEquals(second, token.owner());
        assertEquals("user", token.currentKey());

        // External Buddy activity changed front string: owner clears ref without falsely claiming clear.
        assertFalse(token.release(second, secondToken, "chat-2"));
        assertNull(token.owner());

        // Buddy's screen sets the same key text as a different String instance: Maya's release must
        // not clear it and must forget its own token.
        String thirdToken = token.acquire(first, "user");
        String buddySameKey = new String("user");
        assertFalse(token.release(first, thirdToken, buddySameKey));
        assertNull(token.owner());
        assertEquals("user", buddySameKey);
    }

    @Test
    public void pausedPreviewStateAlwaysShowsPausedNotLoading() {
        MayaBrowserLogic.LiveViewState browserPause = MayaBrowserLogic.resolveLiveView(
                true, true, true, MayaBrowserLogic.EngineState.READY, true, true, true, false, false);
        assertEquals(MayaBrowserLogic.ControlState.PAUSED_BROWSER, browserPause.controlState);
        assertTrue(MayaBrowserLogic.isPausedControl(browserPause.controlState));
        assertTrue(browserPause.showCarryOn);

        // A phone pause still pauses globally; the preview must not fall through to "Starting browser…".
        MayaBrowserLogic.LiveViewState phonePause = MayaBrowserLogic.resolveLiveView(
                true, true, true, MayaBrowserLogic.EngineState.READY, true, true, false, false, false);
        assertEquals(MayaBrowserLogic.ControlState.PAUSED_OTHER, phonePause.controlState);
        assertTrue(MayaBrowserLogic.isPausedControl(phonePause.controlState));
        assertTrue(phonePause.showCarryOn);

        // Paused with an engine issue keeps the paused primary state; the issue is shown as an extra notice.
        MayaBrowserLogic.LiveViewState pausedOff = MayaBrowserLogic.resolveLiveView(
                true, false, true, MayaBrowserLogic.EngineState.OFF, false, true, true, false, false);
        assertEquals(MayaBrowserLogic.ControlState.PAUSED_BROWSER, pausedOff.controlState);
        assertTrue(MayaBrowserLogic.isPausedControl(pausedOff.controlState));
        assertEquals(MayaBrowserLogic.ControlState.OFF, pausedOff.engineNotice);

        assertFalse(MayaBrowserLogic.isPausedControl(MayaBrowserLogic.ControlState.MAYA_WORKING));
        assertFalse(MayaBrowserLogic.isPausedControl(MayaBrowserLogic.ControlState.USER_IDLE));
        assertFalse(MayaBrowserLogic.isPausedControl(MayaBrowserLogic.ControlState.OFF));
    }

    @Test
    public void signinsOnlyCountsAsBrowserDataAndCanBeWiped() {
        assertFalse(MayaBrowserLogic.hasBrowserData(false, false, false));
        assertTrue(MayaBrowserLogic.hasBrowserData(true, false, false));
        assertTrue(MayaBrowserLogic.hasBrowserData(false, true, false));
        assertTrue(MayaBrowserLogic.hasBrowserData(false, false, true));

        assertTrue(MayaBrowserLogic.canWipe(true, false, false, true, false,
                MayaBrowserLogic.EngineState.OFF));
        assertTrue(MayaBrowserLogic.canWipe(false, false, false, true, false,
                MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.canWipe(true, false, false, true, true,
                MayaBrowserLogic.EngineState.OFF));
        assertFalse(MayaBrowserLogic.canWipe(true, false, false, true, false,
                MayaBrowserLogic.EngineState.INSTALLING));
    }

    @Test
    public void downloadActionIsDisabledWhileOfflineAndEnabledWhenConnectionReturns() {
        MayaBrowserLogic.NetworkInfo offline = MayaBrowserLogic.downloadNetworkInfo(
                false, false, false, false, false);
        assertFalse(MayaBrowserLogic.downloadAllowed(offline));
        assertFalse(MayaBrowserLogic.downloadAllowed(null));

        // The dialog re-evaluates the current network on every connection change or reopen.
        MayaBrowserLogic.NetworkInfo backOnline = MayaBrowserLogic.downloadNetworkInfo(
                false, true, true, false, false);
        assertTrue(MayaBrowserLogic.downloadAllowed(backOnline));
        assertTrue(MayaBrowserLogic.downloadAllowed(MayaBrowserLogic.downloadNetworkInfo(
                false, true, false, true, true)));
        assertTrue(MayaBrowserLogic.downloadAllowed(MayaBrowserLogic.downloadNetworkInfo(
                true, false, false, false, false)));
    }

    @Test
    public void previewHeightIsBoundedForPortraitLandscapeAndFullPreview() {
        int portrait = MayaBrowserLogic.previewHeightDp(800, false, false);
        assertTrue(portrait >= 180 && portrait <= 420);
        int landscape = MayaBrowserLogic.previewHeightDp(360, true, false);
        assertTrue(landscape >= 140 && landscape <= 280);
        int full = MayaBrowserLogic.previewHeightDp(800, false, true);
        assertTrue(full >= portrait && full <= 640);
        int tiny = MayaBrowserLogic.previewHeightDp(0, true, false);
        assertTrue(tiny >= 140 && tiny <= 280);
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
