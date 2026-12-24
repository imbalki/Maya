package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Pure JVM tests for N12 Tools screens: counts, state sentences, shown rows, key hiding and plain skill text. */
public class MayaToolsLogicTest {
    private static final Set<String> LOCKED = new HashSet<>(Arrays.asList("confirm", "ask"));

    // ------------------------------------------------------------------ Phone tools counts and states

    @Test
    public void countsMatchAppList() {
        String[][] groups = {
                {"screen", "read_screen", "tap", "scroll"},
                {"info", "location", "call_log"},
                {"talk", "confirm", "ask"},
        };
        Set<String> off = Collections.singleton("call_log");
        MayaToolsLogic.ToolCounts total = MayaToolsLogic.countTools(groups, t -> !off.contains(t));
        assertEquals(6, total.on);
        assertEquals(7, total.total);
        assertEquals(86, total.percent());
        assertEquals("6 of 7 tools on", MayaToolsLogic.toolsSummaryText(total));
        assertEquals("6 of 7 on", MayaToolsLogic.toolsShortText(total));
        assertEquals(MayaToolsLogic.BarKind.SOME, MayaToolsLogic.barKind(total));

        MayaToolsLogic.ToolCounts screen = MayaToolsLogic.countGroup(groups[0], t -> !off.contains(t));
        assertEquals(3, screen.on);
        assertEquals(3, screen.total);
        assertEquals(100, screen.percent());
        assertEquals(MayaToolsLogic.BarKind.ALL, MayaToolsLogic.barKind(screen));

        MayaToolsLogic.ToolCounts info = MayaToolsLogic.countGroup(groups[1], t -> !off.contains(t));
        assertEquals(1, info.on);
        assertEquals(2, info.total);
        assertEquals(50, info.percent());
    }

    @Test
    public void emptyAndUnknownToolCountsArePlain() {
        MayaToolsLogic.ToolCounts empty = MayaToolsLogic.countTools(new String[0][], t -> true);
        assertTrue(empty.isEmpty());
        assertEquals(0, empty.percent());
        assertEquals(MayaToolsLogic.BarKind.NONE, MayaToolsLogic.barKind(empty));
        assertEquals("No tools listed", MayaToolsLogic.toolsSummaryText(empty));
        assertEquals("No tools listed", MayaToolsLogic.toolsShortText(empty));
        assertEquals("Not checked yet", MayaToolsLogic.toolsSummaryText(null, empty));
        assertEquals("Not checked yet", MayaToolsLogic.toolsSummaryText(false, empty));
        assertEquals("No tools listed", MayaToolsLogic.toolsSummaryText(true, empty));
        assertEquals(0, MayaToolsLogic.countGroup(new String[]{"only_key"}, t -> true).total);
        assertEquals(0, MayaToolsLogic.countGroup(null, t -> true).total);
    }

    @Test
    public void toolSwitchGroupsHasRealCount() {
        MayaToolsLogic.ToolCounts allOn = MayaToolsLogic.countTools(ToolSwitch.GROUPS, t -> true);
        assertEquals(58, allOn.total);
        assertEquals(58, allOn.on);
        MayaToolsLogic.ToolCounts defaults = MayaToolsLogic.countTools(ToolSwitch.GROUPS,
                t -> !"call_log".equals(t) && !"sms_list".equals(t));
        assertEquals("56 of 58 tools on", MayaToolsLogic.toolsSummaryText(defaults));
        assertEquals(Arrays.asList("screen", "apps", "info", "quick", "talk", "browser", "schedule", "advanced"),
                MayaToolsLogic.visibleGroupKeys(ToolSwitch.GROUPS));
    }

    @Test
    public void lockedAndUnavailableToolsReportHonestNotes() {
        assertFalse(MayaToolsLogic.isSwitchInteractive("confirm", LOCKED));
        assertFalse(MayaToolsLogic.isSwitchInteractive("ask", LOCKED));
        assertTrue(MayaToolsLogic.isSwitchInteractive("tap", LOCKED));

        assertEquals(MayaToolsLogic.ToolNote.LOCKED_ALWAYS_ON,
                MayaToolsLogic.toolNote("confirm", true, LOCKED, true, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_BACKGROUND_MODE,
                MayaToolsLogic.toolNote("call_log", true, LOCKED, false, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_BACKGROUND_MODE_OFF,
                MayaToolsLogic.toolNote("sms_list", false, LOCKED, false, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NONE,
                MayaToolsLogic.toolNote("call_log", true, LOCKED, true, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_BROWSER_ON,
                MayaToolsLogic.toolNote("browser_open", true, LOCKED, true, false, false));
        assertEquals(MayaToolsLogic.ToolNote.FDROID_NO_SELF_UPDATE,
                MayaToolsLogic.toolNote("update_maya", true, LOCKED, true, true, true));
        assertEquals(MayaToolsLogic.ToolNote.NONE,
                MayaToolsLogic.toolNote("update_maya", true, LOCKED, true, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_PHONE_COMMANDS_SWITCH,
                MayaToolsLogic.toolNote("phone_shell", true, LOCKED, true, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_LINUX_TOOLS,
                MayaToolsLogic.toolNote("install_apk", true, LOCKED, true, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_OTHER_DEVICES,
                MayaToolsLogic.toolNote("run_on_computer", true, LOCKED, true, true, false));

        assertEquals(MayaToolsLogic.GroupNote.BROWSER_OFF, MayaToolsLogic.groupNote("browser", false));
        assertEquals(MayaToolsLogic.GroupNote.NONE, MayaToolsLogic.groupNote("browser", true));
        assertEquals(MayaToolsLogic.GroupNote.NONE, MayaToolsLogic.groupNote("screen", false));
        assertFalse(MayaToolsLogic.shouldOfferSmsCodes());
        assertEquals("Read screen", MayaToolsLogic.plainToolFallback("read_screen"));
    }

    // ------------------------------------------------------------------ Key and URL hiding

    @Test
    public void hidesKeysTokensAndCredentialsInAddresses() {
        String withQuery = "https://mcp.example.com/v1?api_key=sk-test1234567890&mode=fast";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(withQuery));
        assertEquals("mcp.example.com", MayaToolsLogic.safeHost(withQuery));
        assertFalse(MayaToolsLogic.canPrefillAddress(withQuery));

        String withUserInfo = "https://alice:supersecret@api.example.org:8443/mcp";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(withUserInfo));
        assertEquals("api.example.org", MayaToolsLogic.safeHost(withUserInfo));
        assertFalse(MayaToolsLogic.canPrefillAddress(withUserInfo));

        String withFragment = "https://example.net/mcp#access_token=abc123def456";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(withFragment));
        assertEquals("example.net", MayaToolsLogic.safeHost(withFragment));
        assertFalse(MayaToolsLogic.canPrefillAddress(withFragment));

        String withTokenPath = "https://example.io/token/mysecretvalue/mcp";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(withTokenPath));
        assertEquals("example.io", MayaToolsLogic.safeHost(withTokenPath));

        String withOpaqueSegment = "https://example.io/hook/a1b2c3d4e5f6g7h8i9j0k1l2m3n4";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(withOpaqueSegment));

        String clean = "https://mcp.example.com/mcp";
        assertFalse(MayaToolsLogic.hasSensitiveUrlPart(clean));
        assertEquals("mcp.example.com", MayaToolsLogic.safeHost(clean));
        assertTrue(MayaToolsLogic.canPrefillAddress(clean));

        assertEquals("Saved address", MayaToolsLogic.safeHostLabel("not-a-url", "Saved address"));
        assertFalse(MayaToolsLogic.canPrefillAddress(""));
        assertFalse(MayaToolsLogic.canExportUrlsSafely(Arrays.asList(clean, withQuery)));
        assertTrue(MayaToolsLogic.canExportUrlsSafely(Collections.singletonList(clean)));
        assertFalse(MayaToolsLogic.canExportUrlsSafely(Collections.<String>emptyList()));
    }

    @Test
    public void redactsKeysAndSensitiveUrlsFromErrors() {
        String url = "https://api.example.com/mcp?token=topsecret999";
        String msg = "HTTP 401 for " + url + " with Authorization: Bearer myBearerToken123 and key=sk-live1234567890";
        String safe = MayaToolsLogic.redactSecrets(msg, "X-Api-Key: customSecretVal", url);
        assertFalse(safe.contains("topsecret999"));
        assertFalse(safe.contains("myBearerToken123"));
        assertFalse(safe.contains("sk-live1234567890"));
        assertTrue(safe.contains("api.example.com"));

        String headerLeak = "Server echoed customSecretVal back";
        String safe2 = MayaToolsLogic.redactSecrets(headerLeak, "X-Api-Key: customSecretVal", null);
        assertFalse(safe2.contains("customSecretVal"));
        assertTrue(safe2.contains("[hidden]"));

        String userPassLeak = "Failed connecting to https://user:pw123@host.example.com/path";
        String safe3 = MayaToolsLogic.redactSecrets(userPassLeak, null, null);
        assertFalse(safe3.contains("pw123"));
        assertTrue(safe3.contains("host.example.com"));
    }

    // ------------------------------------------------------------------ Connected states and rows

    @Test
    public void connectedStatesHandleUnknownEmptyAndLive() {
        assertEquals(MayaToolsLogic.AccessibilityState.UNKNOWN, MayaToolsLogic.accessibilityState(null));
        assertEquals("Not checked yet", MayaToolsLogic.accessibilityText(MayaToolsLogic.AccessibilityState.UNKNOWN));
        assertEquals("On", MayaToolsLogic.accessibilityText(MayaToolsLogic.AccessibilityState.ON));
        assertEquals("Off", MayaToolsLogic.accessibilityText(MayaToolsLogic.AccessibilityState.OFF));

        assertEquals(MayaToolsLogic.GitHubState.UNKNOWN, MayaToolsLogic.githubState(null, "IDLE", null));
        assertEquals(MayaToolsLogic.GitHubState.NEEDS_WORKSPACE, MayaToolsLogic.githubState(false, "IDLE", null));
        assertEquals(MayaToolsLogic.GitHubState.SIGNING_IN, MayaToolsLogic.githubState(true, "WAITING", ""));
        assertEquals(MayaToolsLogic.GitHubState.ERROR, MayaToolsLogic.githubState(true, "ERROR", ""));
        assertEquals(MayaToolsLogic.GitHubState.UNKNOWN, MayaToolsLogic.githubState(true, "IDLE", null));
        assertEquals(MayaToolsLogic.GitHubState.NOT_CONNECTED, MayaToolsLogic.githubState(true, "IDLE", ""));
        assertEquals(MayaToolsLogic.GitHubState.CONNECTED, MayaToolsLogic.githubState(true, "IDLE", "sample-user"));
        assertEquals("Connected as @sample-user",
                MayaToolsLogic.githubSummary(MayaToolsLogic.GitHubState.CONNECTED, "sample-user"));
        assertEquals("Not connected",
                MayaToolsLogic.githubSummary(MayaToolsLogic.GitHubState.NOT_CONNECTED, ""));
        assertEquals("Needs Maya's workspace",
                MayaToolsLogic.githubSummary(MayaToolsLogic.GitHubState.NEEDS_WORKSPACE, null));

        String url = "https://tools.example.com/mcp?api_key=hidden";
        assertEquals("tools.example.com · Checking tools…", MayaToolsLogic.serverSubtitle(url, true, 0, true));
        assertEquals("tools.example.com · On · 3 tools", MayaToolsLogic.serverSubtitle(url, true, 3, false));
        assertEquals("tools.example.com · On · 1 tool", MayaToolsLogic.serverSubtitle(url, true, 1, false));
        assertEquals("tools.example.com · On · No tools found yet", MayaToolsLogic.serverSubtitle(url, true, 0, false));
        assertEquals("tools.example.com · On · Tools not checked yet", MayaToolsLogic.serverSubtitle(url, true, -1, false));
        assertEquals("tools.example.com · Off · 2 tools", MayaToolsLogic.serverSubtitle(url, false, 2, false));
        String tb = MayaToolsLogic.serverTalkBack("notes", url, true, 3, false);
        assertFalse(tb.contains("hidden"));
        assertFalse(tb.contains("api_key"));

        assertEquals(Arrays.asList(MayaToolsLogic.ConnectedRow.PHONE_TOOLS, MayaToolsLogic.ConnectedRow.GITHUB),
                MayaToolsLogic.connectedRows(true, false, true));
        assertTrue(MayaToolsLogic.connectedRows(false, false, false).isEmpty());
    }

    // ------------------------------------------------------------------ Skills states and plain text

    @Test
    public void skillsStatesOriginsAndPlainText() {
        assertEquals(MayaToolsLogic.SkillsScreenState.LOADING,
                MayaToolsLogic.skillsScreenState(true, false, null, 0));
        assertEquals(MayaToolsLogic.SkillsScreenState.LOADING,
                MayaToolsLogic.skillsScreenState(false, false, null, 0));
        assertEquals(MayaToolsLogic.SkillsScreenState.ERROR,
                MayaToolsLogic.skillsScreenState(false, true, true, 2));
        assertEquals(MayaToolsLogic.SkillsScreenState.NO_WORKSPACE,
                MayaToolsLogic.skillsScreenState(false, false, false, 0));
        assertEquals(MayaToolsLogic.SkillsScreenState.EMPTY,
                MayaToolsLogic.skillsScreenState(false, false, true, 0));
        assertEquals(MayaToolsLogic.SkillsScreenState.LIST,
                MayaToolsLogic.skillsScreenState(false, false, true, 2));

        assertFalse(MayaToolsLogic.showSkillActions(MayaToolsLogic.SkillsScreenState.NO_WORKSPACE));
        assertTrue(MayaToolsLogic.showSkillActions(MayaToolsLogic.SkillsScreenState.EMPTY));
        assertTrue(MayaToolsLogic.showSkillActions(MayaToolsLogic.SkillsScreenState.LIST));

        assertTrue(MayaToolsLogic.isBuiltInSkill("android-app", "android-app"));
        assertFalse(MayaToolsLogic.canRemoveSkill("android-app", "android-app"));
        assertTrue(MayaToolsLogic.canRemoveSkill("weekly-report", "android-app"));
        assertEquals("Built into Maya",
                MayaToolsLogic.skillOriginText(MayaToolsLogic.skillOrigin("android-app", "android-app")));
        assertEquals("In Maya's workspace",
                MayaToolsLogic.skillOriginText(MayaToolsLogic.skillOrigin("weekly-report", "android-app")));
        assertEquals("No description saved · Ready · In Maya's workspace",
                MayaToolsLogic.skillSubtitle("", "weekly-report", "android-app"));
        assertEquals("No skills yet", MayaToolsLogic.skillCountText(0));
        assertEquals("1 skill", MayaToolsLogic.skillCountText(1));
        assertEquals("4 skills", MayaToolsLogic.skillCountText(4));

        // Strips control and bidi override chars, preserves normal text and newlines.
        String tricky = "<b>Hello</b>\r\n\u202Eevil\u0007\tline\n";
        assertEquals("<b>Hello</b>\nevil\tline", MayaToolsLogic.plainSkillText(tricky, 100));
        assertEquals("abcdef…", MayaToolsLogic.plainSkillText("abcdefghij", 6));
        assertEquals("", MayaToolsLogic.plainSkillText(null, 50));
    }
}
