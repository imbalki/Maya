package app.maya;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Pure JVM tests for N12 Tools screens: counts, state specs, key hiding, server queue and plain skill text. */
public class MayaToolsLogicTest {

    // ------------------------------------------------------------------ Phone tools counts and states

    @Test
    public void countsMatchAppList() {
        String[][] groups = {
                {"screen", "read_screen", "tap", "scroll"},
                {"info", "location", "call_log"},
                {"talk", "confirm", "ask"},
        };
        java.util.Set<String> off = Collections.singleton("call_log");
        MayaToolsLogic.ToolCounts total = MayaToolsLogic.countTools(groups, t -> !off.contains(t));
        assertEquals(6, total.on);
        assertEquals(7, total.total);
        assertEquals(86, total.percent());
        assertEquals(MayaToolsLogic.SummaryKey.COUNT, MayaToolsLogic.toolsSummaryKey(true, total));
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
        assertEquals(MayaToolsLogic.SummaryKey.EMPTY, MayaToolsLogic.toolsSummaryKey(true, empty));
        assertEquals(MayaToolsLogic.SummaryKey.UNKNOWN, MayaToolsLogic.toolsSummaryKey(null, empty));
        assertEquals(MayaToolsLogic.SummaryKey.UNKNOWN, MayaToolsLogic.toolsSummaryKey(false, empty));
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
        assertFalse(MayaToolsLogic.isSwitchInteractive("confirm", ToolSwitch.LOCKED));
        assertFalse(MayaToolsLogic.isSwitchInteractive("ask", ToolSwitch.LOCKED));
        assertTrue(MayaToolsLogic.isSwitchInteractive("tap", ToolSwitch.LOCKED));

        assertEquals(MayaToolsLogic.ToolNote.LOCKED_ALWAYS_ON,
                MayaToolsLogic.toolNote("confirm", true, ToolSwitch.LOCKED, true, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_BACKGROUND_MODE,
                MayaToolsLogic.toolNote("call_log", true, ToolSwitch.LOCKED, false, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_BACKGROUND_MODE_OFF,
                MayaToolsLogic.toolNote("sms_list", false, ToolSwitch.LOCKED, false, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NONE,
                MayaToolsLogic.toolNote("call_log", true, ToolSwitch.LOCKED, true, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_BROWSER_ON,
                MayaToolsLogic.toolNote("browser_open", true, ToolSwitch.LOCKED, true, false, false));
        assertEquals(MayaToolsLogic.ToolNote.FDROID_NO_SELF_UPDATE,
                MayaToolsLogic.toolNote("update_maya", true, ToolSwitch.LOCKED, true, true, true));
        assertEquals(MayaToolsLogic.ToolNote.NONE,
                MayaToolsLogic.toolNote("update_maya", true, ToolSwitch.LOCKED, true, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_PHONE_COMMANDS_SWITCH,
                MayaToolsLogic.toolNote("phone_shell", true, ToolSwitch.LOCKED, true, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_LINUX_TOOLS,
                MayaToolsLogic.toolNote("install_apk", true, ToolSwitch.LOCKED, true, true, false));
        assertEquals(MayaToolsLogic.ToolNote.NEEDS_OTHER_DEVICES,
                MayaToolsLogic.toolNote("run_on_computer", true, ToolSwitch.LOCKED, true, true, false));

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
    public void hidesPercentEncodedLettersOnlyAndTokenHostAddresses() {
        String encodedQuery = "https://example.com/mcp%3Fapi_key%3Dsk-abcdefgh1234";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(encodedQuery));
        assertFalse(MayaToolsLogic.canPrefillAddress(encodedQuery));
        String redactedEncoded = MayaToolsLogic.redactSecrets("Error reaching " + encodedQuery, null, encodedQuery);
        assertFalse(redactedEncoded.contains("sk-abcdefgh1234"));
        assertFalse(redactedEncoded.contains("api_key"));
        assertTrue(redactedEncoded.contains("example.com"));

        String encodedSlash = "https://example.com/mcp%2Fsk-abcdefgh1234";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(encodedSlash));
        assertFalse(MayaToolsLogic.canPrefillAddress(encodedSlash));

        String lettersOnlySegment = "https://example.com/mcp/AbCdEfGhIjKlMnOpQrStUvWxYz";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(lettersOnlySegment));
        assertFalse(MayaToolsLogic.canPrefillAddress(lettersOnlySegment));

        String semicolonParam = "https://example.com/mcp;key=secretvalue";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(semicolonParam));
        assertFalse(MayaToolsLogic.canPrefillAddress(semicolonParam));

        String tokenSubdomainMixed = "https://a1b2c3d4e5f6g7h8i9j0k1l2.example.com/mcp";
        assertTrue(MayaToolsLogic.hasTokenHostLabel("a1b2c3d4e5f6g7h8i9j0k1l2.example.com"));
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(tokenSubdomainMixed));
        assertEquals("", MayaToolsLogic.safeHost(tokenSubdomainMixed));
        assertEquals("Saved address", MayaToolsLogic.safeHostLabel(tokenSubdomainMixed, "Saved address"));
        assertFalse(MayaToolsLogic.canPrefillAddress(tokenSubdomainMixed));
        String redactedHost = MayaToolsLogic.redactSecrets("Timeout for " + tokenSubdomainMixed, null, tokenSubdomainMixed);
        assertFalse(redactedHost.contains("a1b2c3d4e5f6g7h8i9j0k1l2"));
        assertTrue(redactedHost.contains("[address hidden]"));

        String tokenSubdomainLongLetters = "https://abcdefghijklmnopqrstuvwxyz.example.com/mcp";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(tokenSubdomainLongLetters));
        assertEquals("", MayaToolsLogic.safeHost(tokenSubdomainLongLetters));
        assertFalse(MayaToolsLogic.canPrefillAddress(tokenSubdomainLongLetters));

        String tokenSubdomainShortMixed = "https://deadbeef12345678.example.com/mcp";
        assertTrue(MayaToolsLogic.hasSensitiveUrlPart(tokenSubdomainShortMixed));
        assertEquals("", MayaToolsLogic.safeHost(tokenSubdomainShortMixed));
        assertFalse(MayaToolsLogic.canPrefillAddress(tokenSubdomainShortMixed));

        // Harmless addresses remain allowed.
        assertFalse(MayaToolsLogic.hasSensitiveUrlPart("https://my-notes-server.example.org/v1/mcp"));
        assertTrue(MayaToolsLogic.canPrefillAddress("https://my-notes-server.example.org/v1/mcp"));
        assertEquals("127.0.0.1", MayaToolsLogic.safeHost("http://127.0.0.1:8080/mcp"));
    }

    @Test
    public void importErrorNeverEchoesHeaderKeyOrException() {
        Exception jsonTokenerLike = new RuntimeException(
                "Unterminated object at character 42 of {\"mcpServers\":{\"x\":{\"url\":\"https://example.com/mcp\","
                        + "\"headers\":{\"X-Api-Key\":\"my-secret-header-123\",\"Authorization\":\"abcdef123\"}}}}");
        String msg = MayaToolsLogic.importErrorMessage(jsonTokenerLike);
        assertEquals(MayaToolsLogic.IMPORT_ERROR_FIXED, msg);
        assertFalse(msg.contains("my-secret-header-123"));
        assertFalse(msg.contains("X-Api-Key"));
        assertFalse(msg.contains("abcdef123"));
        assertFalse(msg.contains("Authorization"));
        assertFalse(msg.contains("Unterminated"));
        assertFalse(msg.contains("example.com"));
        assertEquals(MayaToolsLogic.IMPORT_ERROR_FIXED, MayaToolsLogic.importErrorMessage(null));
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
        assertEquals(MayaToolsLogic.GitHubActionKey.MANAGE,
                MayaToolsLogic.githubActionKey(MayaToolsLogic.GitHubState.CONNECTED));
        assertEquals(MayaToolsLogic.GitHubActionKey.TRY_AGAIN,
                MayaToolsLogic.githubActionKey(MayaToolsLogic.GitHubState.ERROR));
        assertEquals(MayaToolsLogic.GitHubActionKey.CONNECT,
                MayaToolsLogic.githubActionKey(MayaToolsLogic.GitHubState.NOT_CONNECTED));
        assertEquals(MayaToolsLogic.GitHubActionKey.OPEN,
                MayaToolsLogic.githubActionKey(MayaToolsLogic.GitHubState.NEEDS_WORKSPACE));
        assertEquals("Connected as @sample-user",
                MayaToolsLogic.githubSummary(MayaToolsLogic.GitHubState.CONNECTED, "sample-user"));
        assertEquals("Not connected",
                MayaToolsLogic.githubSummary(MayaToolsLogic.GitHubState.NOT_CONNECTED, ""));
        assertEquals("Needs Maya's workspace",
                MayaToolsLogic.githubSummary(MayaToolsLogic.GitHubState.NEEDS_WORKSPACE, null));

        String url = "https://tools.example.com/mcp?api_key=hidden";
        MayaToolsLogic.ServerSubtitleSpec spec = MayaToolsLogic.serverSubtitleSpec(url, true, 3, false, "Saved address");
        assertEquals("tools.example.com", spec.host);
        assertEquals(MayaToolsLogic.ServerSubtitleKey.ON_MANY, spec.key);
        assertEquals(3, spec.toolCount);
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

    // ------------------------------------------------------------------ Single-queue server coordinator

    private static final class FakeServer {
        final String id;
        String url;
        boolean on;
        String tools;
        String key;

        FakeServer(String id, String url, boolean on, String tools, String key) {
            this.id = id;
            this.url = url;
            this.on = on;
            this.tools = tools;
            this.key = key;
        }
    }

    private static final class FakeStore implements MayaToolsLogic.ServerStore {
        final Map<String, FakeServer> servers = new HashMap<>();
        boolean failNextSave = false;
        String failMessage = "disk full";

        @Override
        public Object find(String id) {
            return servers.get(id);
        }

        @Override
        public boolean isFree(String id) {
            return id != null && !id.isEmpty() && !"phone".equals(id) && !servers.containsKey(id);
        }

        private void maybeFail() throws Exception {
            if (failNextSave) {
                failNextSave = false;
                throw new Exception(failMessage);
            }
        }

        @Override
        public void saveToggle(String id, Object expectedInstance, boolean on) throws Exception {
            FakeServer s = servers.get(id);
            if (s == null || s != expectedInstance) throw new IllegalStateException("gone");
            boolean oldOn = s.on;
            s.on = on;
            try {
                maybeFail();
            } catch (Exception e) {
                s.on = oldOn;
                throw e;
            }
        }

        @Override
        public void saveTools(String id, Object expectedInstance, Object tools) throws Exception {
            FakeServer s = servers.get(id);
            if (s == null || s != expectedInstance) throw new IllegalStateException("gone");
            String oldTools = s.tools;
            s.tools = (String) tools;
            try {
                maybeFail();
            } catch (Exception e) {
                s.tools = oldTools;
                throw e;
            }
        }

        @Override
        public void saveEdit(String id, Object expectedInstance, String url, Object tools,
                             String newKey) throws Exception {
            FakeServer s = servers.get(id);
            if (s == null || s != expectedInstance) throw new IllegalStateException("gone");
            String oldUrl = s.url;
            String oldTools = s.tools;
            String oldKey = s.key;
            s.url = url;
            s.tools = (String) tools;
            if (newKey != null) s.key = newKey;
            try {
                maybeFail();
            } catch (Exception e) {
                s.url = oldUrl;
                s.tools = oldTools;
                s.key = oldKey;
                throw e;
            }
        }

        @Override
        public void saveAdd(String id, String url, Object tools, String newKey) throws Exception {
            FakeServer s = new FakeServer(id, url, true, (String) tools, newKey);
            servers.put(id, s);
            try {
                maybeFail();
            } catch (Exception e) {
                servers.remove(id);
                throw e;
            }
        }

        @Override
        public void remove(String id, Object expectedInstance) {
            if (servers.get(id) == expectedInstance) servers.remove(id);
        }
    }

    private static final class ManualQueue implements Executor {
        private final Deque<Runnable> pending = new ArrayDeque<>();

        @Override
        public void execute(Runnable command) {
            pending.addLast(command);
        }

        void drain() {
            while (!pending.isEmpty()) pending.removeFirst().run();
        }
    }

    @Test
    public void removeDuringTestDoesNotResurrectServer() {
        ManualQueue queue = new ManualQueue();
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(queue);
        FakeStore store = new FakeStore();
        FakeServer notes = new FakeServer("notes", "https://notes.example.com/mcp", true, "old", "k1");
        store.servers.put("notes", notes);

        int testStartVersion = ops.currentVersion("notes");
        List<MayaToolsLogic.ServerOpResult> results = new ArrayList<>();
        ops.remove(store, "notes", notes, results::add);
        ops.commitTools(store, "notes", notes, testStartVersion, "new-tools", 3, "k1", notes.url, results::add);
        queue.drain();

        assertEquals(2, results.size());
        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(0).status);
        assertEquals(MayaToolsLogic.ServerOpStatus.DROPPED_STALE, results.get(1).status);
        assertNull(store.servers.get("notes"));
    }

    @Test
    public void staleEditIsDroppedWithoutOverwritingNewerEdit() {
        ManualQueue queue = new ManualQueue();
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(queue);
        FakeStore store = new FakeStore();
        FakeServer notes = new FakeServer("notes", "https://old.example.com/mcp", true, "t0", "k0");
        store.servers.put("notes", notes);

        int edit1Start = ops.currentVersion("notes");
        int edit2Start = ops.currentVersion("notes");
        List<MayaToolsLogic.ServerOpResult> results = new ArrayList<>();
        ops.commitEdit(store, "notes", notes, edit2Start, "https://new.example.com/mcp", "t2", 2, "k2", "k0", results::add);
        ops.commitEdit(store, "notes", notes, edit1Start, "https://stale.example.com/mcp", "t1", 1, "k1", "k0", results::add);
        queue.drain();

        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(0).status);
        assertEquals(MayaToolsLogic.ServerOpStatus.DROPPED_STALE, results.get(1).status);
        assertEquals("https://new.example.com/mcp", notes.url);
        assertEquals("t2", notes.tools);
        assertEquals("k2", notes.key);
    }

    @Test
    public void duplicateAddDropsSecondAsNameTaken() {
        ManualQueue queue = new ManualQueue();
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(queue);
        FakeStore store = new FakeStore();

        int startVer = ops.currentVersion("notes");
        List<MayaToolsLogic.ServerOpResult> results = new ArrayList<>();
        ops.commitAdd(store, "notes", startVer, "https://one.example.com/mcp", "t1", 1, null, results::add);
        ops.commitAdd(store, "notes", startVer, "https://two.example.com/mcp", "t2", 2, null, results::add);
        queue.drain();

        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(0).status);
        assertEquals(MayaToolsLogic.ServerOpStatus.DROPPED_NAME_TAKEN, results.get(1).status);
        assertEquals("https://one.example.com/mcp", store.servers.get("notes").url);
    }

    @Test
    public void failedSaveReportsErrorAndRollsBackSharedServer() {
        ManualQueue queue = new ManualQueue();
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(queue);
        FakeStore store = new FakeStore();
        FakeServer notes = new FakeServer("notes", "https://orig.example.com/mcp", true, "orig-tools", "orig-key");
        store.servers.put("notes", notes);

        // Failed tools save
        store.failNextSave = true;
        store.failMessage = "Cannot write with Bearer secretTokenXYZ";
        List<MayaToolsLogic.ServerOpResult> res1 = new ArrayList<>();
        ops.commitTools(store, "notes", notes, ops.currentVersion("notes"), "new-tools", 5,
                "secretTokenXYZ", notes.url, res1::add);
        queue.drain();
        assertFalse(res1.get(0).succeeded());
        assertEquals(MayaToolsLogic.ServerOpStatus.ERROR, res1.get(0).status);
        assertFalse(res1.get(0).error.contains("secretTokenXYZ"));
        assertEquals("orig-tools", notes.tools);

        // Failed edit save
        store.failNextSave = true;
        store.failMessage = "save error";
        List<MayaToolsLogic.ServerOpResult> res2 = new ArrayList<>();
        ops.commitEdit(store, "notes", notes, ops.currentVersion("notes"),
                "https://bad.example.com/mcp", "bad-tools", 2, "new-key", "orig-key", res2::add);
        queue.drain();
        assertFalse(res2.get(0).succeeded());
        assertEquals("https://orig.example.com/mcp", notes.url);
        assertEquals("orig-tools", notes.tools);
        assertEquals("orig-key", notes.key);

        // Failed add save
        store.failNextSave = true;
        List<MayaToolsLogic.ServerOpResult> res3 = new ArrayList<>();
        ops.commitAdd(store, "fresh", ops.currentVersion("fresh"), "https://fresh.example.com/mcp", "t", 1, null, res3::add);
        queue.drain();
        assertFalse(res3.get(0).succeeded());
        assertNull(store.servers.get("fresh"));

        // Failed toggle save
        store.failNextSave = true;
        List<MayaToolsLogic.ServerOpResult> res4 = new ArrayList<>();
        ops.toggle(store, "notes", notes, false, res4::add);
        queue.drain();
        assertFalse(res4.get(0).succeeded());
        assertTrue(notes.on);
    }

    @Test
    public void twoQuickTapsFollowFifoOrderAndLastTapWins() {
        ManualQueue queue = new ManualQueue();
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(queue);
        FakeStore store = new FakeStore();
        FakeServer notes = new FakeServer("notes", "https://notes.example.com/mcp", true, "t", null);
        store.servers.put("notes", notes);

        List<MayaToolsLogic.ServerOpResult> results = new ArrayList<>();
        ops.toggle(store, "notes", notes, false, results::add);
        ops.toggle(store, "notes", notes, true, results::add);
        queue.drain();

        assertEquals(2, results.size());
        assertTrue(results.get(0).succeeded());
        assertTrue(results.get(1).succeeded());
        assertTrue(notes.on);

        results.clear();
        ops.toggle(store, "notes", notes, true, results::add);
        ops.toggle(store, "notes", notes, false, results::add);
        queue.drain();
        assertFalse(notes.on);

        // Toggle queued for a removed server drops cleanly.
        results.clear();
        ops.remove(store, "notes", notes, results::add);
        ops.toggle(store, "notes", notes, true, results::add);
        queue.drain();
        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(0).status);
        assertEquals(MayaToolsLogic.ServerOpStatus.DROPPED_STALE, results.get(1).status);
        assertNull(store.servers.get("notes"));
    }

    @Test
    public void workFinishedDuringRebuildIsDeliveredToNewScreen() {
        MayaToolsLogic.ResultSlot<String> slot = new MayaToolsLogic.ResultSlot<>();
        List<String> oldScreen = new ArrayList<>();
        List<String> newScreen = new ArrayList<>();
        List<String> thirdScreen = new ArrayList<>();

        MayaToolsLogic.Callback<String> oldCb = oldScreen::add;
        MayaToolsLogic.Callback<String> newCb = newScreen::add;
        MayaToolsLogic.Callback<String> thirdCb = thirdScreen::add;

        slot.attach(oldCb);
        slot.beginWork();
        assertTrue(slot.isBusy());

        // Screen is stopped/recreated while work runs.
        slot.detach(oldCb);
        slot.complete("Saved notes");
        assertFalse(slot.isBusy());
        assertTrue(oldScreen.isEmpty());

        // New screen attaches and receives the completion immediately, once.
        slot.attach(newCb);
        assertEquals(Collections.singletonList("Saved notes"), newScreen);

        // Detach guard ignores wrong owner.
        slot.detach(oldCb);
        slot.complete("Second event");
        assertEquals(Arrays.asList("Saved notes", "Second event"), newScreen);

        // Another screen attaching later gets no duplicate.
        slot.detach(newCb);
        slot.attach(thirdCb);
        assertTrue(thirdScreen.isEmpty());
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

    @Test
    public void enormousAndHostileSkillMetadataAndSizesAreBounded() {
        String hugeName = repeat("A", 10_000);
        String safeHugeName = MayaToolsLogic.safeSkillName(hugeName, "Skill");
        assertTrue(safeHugeName.length() <= MayaToolsLogic.MAX_SKILL_NAME_CHARS + 1);
        assertTrue(safeHugeName.endsWith("…"));

        String hugeDesc = repeat("word ", 25_000);
        String safeHugeDesc = MayaToolsLogic.safeSkillDescription(hugeDesc, "");
        assertTrue(safeHugeDesc.length() <= MayaToolsLogic.MAX_SKILL_DESC_CHARS + 1);
        assertTrue(safeHugeDesc.endsWith("…"));

        String hostileName = "\u202Egnp.exe\u2066\n\t\u0007\u200B\uFEFFspoof\u0085name";
        String cleanName = MayaToolsLogic.safeSkillName(hostileName, "Skill");
        assertFalse(cleanName.contains("\u202E"));
        assertFalse(cleanName.contains("\u2066"));
        assertFalse(cleanName.contains("\u200B"));
        assertFalse(cleanName.contains("\uFEFF"));
        assertFalse(cleanName.contains("\u0007"));
        assertFalse(cleanName.contains("\u0085"));
        assertFalse(cleanName.contains("\n"));
        assertEquals("gnp.exe spoofname", cleanName);

        String leadingBidi = repeat("\u202E", 5_000) + "real description\r\nline two\u2069";
        String cleanDesc = MayaToolsLogic.safeSkillDescription(leadingBidi, "");
        assertEquals("real description line two", cleanDesc);

        MayaToolsLogic.SkillRowSpec spec = MayaToolsLogic.skillRowSpec(
                hostileName, leadingBidi, "android-app", "Skill", "No description saved");
        assertEquals("gnp.exe spoof name", spec.name);
        assertEquals("real description line two", spec.description);
        assertTrue(spec.hasDescription);
        assertTrue(spec.removable);

        assertTrue(MayaToolsLogic.isSkillFileTooLarge(-1));
        assertFalse(MayaToolsLogic.isSkillFileTooLarge(0));
        assertFalse(MayaToolsLogic.isSkillFileTooLarge(MayaToolsLogic.MAX_SKILL_FILE_BYTES));
        assertTrue(MayaToolsLogic.isSkillFileTooLarge(MayaToolsLogic.MAX_SKILL_FILE_BYTES + 1));

        String toolName = MayaToolsLogic.safeServerToolName("\u202Esearch_docs\n" + repeat("x", 200));
        assertNotNull(toolName);
        assertFalse(toolName.contains("\u202E"));
        assertFalse(toolName.contains("\n"));
        assertTrue(toolName.length() <= MayaToolsLogic.MAX_SERVER_TOOL_NAME_CHARS + 1);

        String toolDesc = MayaToolsLogic.safeServerToolDesc("\u2066desc\t\u0007" + repeat("d", 500));
        assertFalse(toolDesc.contains("\u2066"));
        assertFalse(toolDesc.contains("\u0007"));
        assertTrue(toolDesc.length() <= MayaToolsLogic.MAX_SERVER_TOOL_DESC_CHARS + 1);
    }

    private static String repeat(String s, int count) {
        StringBuilder sb = new StringBuilder(s.length() * count);
        for (int i = 0; i < count; i++) sb.append(s);
        return sb.toString();
    }
}
