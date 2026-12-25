package app.maya;

import org.json.JSONArray;
import org.junit.After;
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
import static org.junit.Assert.fail;

/** Pure JVM tests for N12 Tools screens: counts, state specs, key hiding, server queue and plain skill text. */
public class MayaToolsLogicTest {

    @After
    public void resetMcpServersCache() {
        McpServers.resetCacheForTest(new ArrayList<McpServers.S>());
    }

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
        assertEquals(56, defaults.on);
        assertEquals(58, defaults.total);
        assertEquals(MayaToolsLogic.SummaryKey.COUNT, MayaToolsLogic.toolsSummaryKey(true, defaults));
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
        assertEquals(MayaToolsLogic.AccessibilityState.ON, MayaToolsLogic.accessibilityState(true));
        assertEquals(MayaToolsLogic.AccessibilityState.OFF, MayaToolsLogic.accessibilityState(false));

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

        String url = "https://tools.example.com/mcp?api_key=hidden";
        MayaToolsLogic.ServerSubtitleSpec spec = MayaToolsLogic.serverSubtitleSpec(
                url, true, 3, false, false, "Saved address");
        assertEquals("tools.example.com", spec.host);
        assertEquals(MayaToolsLogic.ServerSubtitleKey.ON_MANY, spec.key);
        assertEquals(3, spec.toolCount);
        assertEquals(MayaToolsLogic.ServerSubtitleKey.CHECKING,
                MayaToolsLogic.serverSubtitleSpec(url, true, 0, true, false, "Saved address").key);
        assertEquals(MayaToolsLogic.ServerSubtitleKey.ON_ONE,
                MayaToolsLogic.serverSubtitleSpec(url, true, 1, false, false, "Saved address").key);
        assertEquals(MayaToolsLogic.ServerSubtitleKey.ON_NONE,
                MayaToolsLogic.serverSubtitleSpec(url, true, 0, false, false, "Saved address").key);
        assertEquals(MayaToolsLogic.ServerSubtitleKey.ON_CHECK_FAILED,
                MayaToolsLogic.serverSubtitleSpec(url, true, 0, false, true, "Saved address").key);
        assertEquals(MayaToolsLogic.ServerSubtitleKey.ON_UNKNOWN,
                MayaToolsLogic.serverSubtitleSpec(url, true, -1, false, false, "Saved address").key);
        assertEquals(MayaToolsLogic.ServerSubtitleKey.OFF_MANY,
                MayaToolsLogic.serverSubtitleSpec(url, false, 2, false, false, "Saved address").key);
        assertFalse(spec.host.contains("hidden"));
        assertFalse(spec.host.contains("api_key"));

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

        @Override
        public boolean editChangesUrlOrKey(String id, Object expectedInstance, String url, String newKey) {
            FakeServer s = servers.get(id);
            if (s == null || s != expectedInstance) return true;
            return MayaToolsLogic.editChangesUrlOrKey(s.url, url, newKey);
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
            s.url = url;
            s.tools = (String) tools;
            if (newKey != null) s.key = newKey;
            try {
                maybeFail();
            } catch (Exception e) {
                s.url = oldUrl;
                s.tools = oldTools;
                // Key is not put back here: McpServers.save must restore it.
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
        public void remove(String id, Object expectedInstance) throws Exception {
            if (servers.get(id) != expectedInstance) return;
            maybeFail();
            servers.remove(id);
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
        assertEquals("new-key", notes.key);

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
        assertEquals(MayaToolsLogic.SkillOrigin.BUILT_IN,
                MayaToolsLogic.skillOrigin("android-app", "android-app"));
        assertEquals(MayaToolsLogic.SkillOrigin.WORKSPACE,
                MayaToolsLogic.skillOrigin("weekly-report", "android-app"));
        MayaToolsLogic.SkillRowSpec emptySpec = MayaToolsLogic.skillRowSpec(
                "weekly-report", "", "android-app", "Skill", "No description saved");
        assertEquals("No description saved", emptySpec.description);
        assertEquals(MayaToolsLogic.SkillAvailability.READY, emptySpec.availability);
        assertEquals(MayaToolsLogic.SkillOrigin.WORKSPACE, emptySpec.origin);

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
        assertEquals("gnp.exe spoofname", spec.name);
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

    // ------------------------------------------------------------------ Atomic McpServers.save

    private static final class FakePersist implements McpServers.StoreBackend {
        final Map<String, String> keys = new HashMap<>();
        String prefs = "[]";
        boolean linux = true;
        boolean helperExists = true;
        String helper = "[]";
        String failOn = "";
        String failKeyName = "";
        int putKeyCount = 0;
        int writePrefsCount = 0;
        int writeHelperCount = 0;

        @Override
        public boolean hasKey(String name) {
            return keys.containsKey(name);
        }

        @Override
        public String getKey(String name) {
            return keys.get(name);
        }

        @Override
        public void putKey(String name, String value) throws Exception {
            putKeyCount++;
            if (failKeyName.equals(name)) throw new Exception("key write failed");
            if ("putKey".equals(failOn) && putKeyCount == 1) throw new Exception("key write failed");
            if ("restoreKey".equals(failOn) && putKeyCount > 1) throw new Exception("key restore failed");
            keys.put(name, value);
        }

        @Override
        public void removeKey(String name) throws Exception {
            if ("restoreKey".equals(failOn) && putKeyCount >= 1) throw new Exception("key restore failed");
            keys.remove(name);
        }

        @Override
        public String prefsJson() {
            return prefs;
        }

        @Override
        public void writePrefs(String json) throws Exception {
            writePrefsCount++;
            if ("writePrefs".equals(failOn) && writePrefsCount == 1) throw new Exception("prefs write failed");
            if ("restorePrefs".equals(failOn) && writePrefsCount > 1) throw new Exception("prefs restore failed");
            prefs = json;
        }

        @Override
        public boolean linuxInstalled() {
            return linux;
        }

        @Override
        public boolean helperExists() {
            return helperExists;
        }

        @Override
        public String readHelper() {
            return helper;
        }

        @Override
        public void writeHelper(String json) throws Exception {
            writeHelperCount++;
            if (("writeHelper".equals(failOn) || "restoreKey".equals(failOn) || "restorePrefs".equals(failOn)
                    || "restoreHelper".equals(failOn)) && writeHelperCount == 1) {
                throw new Exception("helper write failed");
            }
            if ("restoreHelper".equals(failOn) && writeHelperCount > 1) throw new Exception("helper restore failed");
            helper = json;
            helperExists = true;
        }

        @Override
        public void deleteHelper() {
            helperExists = false;
            helper = null;
        }
    }

    private static McpServers.S notesServer(String url) {
        McpServers.S s = new McpServers.S("notes");
        s.url = url;
        s.on = true;
        s.tools = new JSONArray();
        return s;
    }

    private static String notesPrefs(String url) {
        return "[{\"id\":\"notes\",\"url\":\"" + url + "\",\"on\":true,\"tools\":[]}]";
    }

    @Test
    public void saveFailsAtKeyLeavesStateUnchanged() throws Exception {
        McpServers.resetCacheForTest(new ArrayList<McpServers.S>());
        FakePersist b = new FakePersist();
        b.failOn = "putKey";
        McpServers.S s = notesServer("https://notes.example.com/mcp");
        try {
            McpServers.saveWith(b, s, "secret-key");
            fail("expected key write to fail");
        } catch (McpServers.RestoreFailedException e) {
            fail("restore should succeed when the key was never written");
        } catch (Exception e) {
            assertTrue(e.getMessage().contains("key write failed"));
        }
        assertTrue(McpServers.all().isEmpty());
        assertFalse(b.keys.containsKey("mcp_notes"));
        assertEquals("[]", b.prefs);
        assertEquals("[]", b.helper);
    }

    @Test
    public void saveFailsAtPrefsLeavesStateUnchanged() throws Exception {
        McpServers.resetCacheForTest(new ArrayList<McpServers.S>());
        FakePersist b = new FakePersist();
        b.failOn = "writePrefs";
        McpServers.S s = notesServer("https://notes.example.com/mcp");
        try {
            McpServers.saveWith(b, s, "secret-key");
            fail("expected prefs write to fail");
        } catch (Exception e) {
            assertFalse(e instanceof McpServers.RestoreFailedException);
            assertTrue(e.getMessage().contains("prefs write failed"));
        }
        assertTrue(McpServers.all().isEmpty());
        assertFalse(b.keys.containsKey("mcp_notes"));
        assertEquals("[]", b.prefs);
        assertEquals("[]", b.helper);
    }

    @Test
    public void saveFailsAtHelperFileLeavesStateUnchanged() throws Exception {
        McpServers.S s = notesServer("https://old.example.com/mcp");
        List<McpServers.S> list = new ArrayList<>();
        list.add(s);
        McpServers.resetCacheForTest(list);
        FakePersist b = new FakePersist();
        b.prefs = notesPrefs("https://old.example.com/mcp");
        b.keys.put("mcp_notes", "old-key");
        b.helper = "[old]";
        b.failOn = "writeHelper";
        s.url = "https://new.example.com/mcp";
        try {
            McpServers.saveWith(b, s, "new-key");
            fail("expected helper write to fail");
        } catch (Exception e) {
            assertFalse(e instanceof McpServers.RestoreFailedException);
            assertTrue(e.getMessage().contains("helper write failed"));
        }
        assertEquals("https://old.example.com/mcp", s.url);
        assertEquals("old-key", b.keys.get("mcp_notes"));
        assertEquals(notesPrefs("https://old.example.com/mcp"), b.prefs);
        assertEquals("[old]", b.helper);
        assertEquals(s, McpServers.find("notes"));
    }

    @Test
    public void saveRestoreFailureIsReported() throws Exception {
        McpServers.S s = notesServer("https://old.example.com/mcp");
        List<McpServers.S> list = new ArrayList<>();
        list.add(s);
        McpServers.resetCacheForTest(list);
        FakePersist b = new FakePersist();
        b.prefs = notesPrefs("https://old.example.com/mcp");
        b.keys.put("mcp_notes", "old-key");
        b.failOn = "restoreKey";
        s.url = "https://new.example.com/mcp";
        try {
            McpServers.saveWith(b, s, "new-key");
            fail("expected restore failure");
        } catch (McpServers.RestoreFailedException e) {
            assertTrue(e.getMessage().contains("putting the previous state back also failed"));
        }
    }

    @Test
    public void importedNamedReportsAddedAndNotAddedByNameOnly() throws Exception {
        McpServers.resetCacheForTest(new ArrayList<McpServers.S>());
        FakePersist b = new FakePersist();
        b.failKeyName = "mcp_mail";
        String json = "{\"mcpServers\":{"
                + "\"Notes\":{\"url\":\"https://notes.example.com/mcp\"},"
                + "\"Mail\":{\"url\":\"https://mail.example.com/mcp\","
                + "\"headers\":{\"Authorization\":\"mail-secret\"}},"
                + "\"Cmd\":{\"command\":\"npx foo\"}"
                + "}}";
        MayaToolsLogic.ImportReport report = McpServers.importedNamedWith(b, json);
        assertEquals(Collections.singletonList("Notes"), report.added);
        assertEquals(Collections.singletonList("Mail"), report.notAdded);
        assertEquals(1, report.skipped);
        assertEquals("Notes, Mail", MayaToolsLogic.joinNames(Arrays.asList("Notes", "Mail")));
        String joined = MayaToolsLogic.joinNames(report.added) + MayaToolsLogic.joinNames(report.notAdded);
        assertFalse(joined.contains("https://"));
        assertFalse(joined.contains("example.com"));
        assertFalse(joined.contains("mail-secret"));
    }

    @Test
    public void toggleDuringTestStillSavesTools() {
        ManualQueue queue = new ManualQueue();
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(queue);
        FakeStore store = new FakeStore();
        FakeServer notes = new FakeServer("notes", "https://notes.example.com/mcp", true, "old", "k1");
        store.servers.put("notes", notes);
        int start = ops.currentVersion("notes");
        List<MayaToolsLogic.ServerOpResult> results = new ArrayList<>();
        ops.toggle(store, "notes", notes, false, results::add);
        ops.commitTools(store, "notes", notes, start, "discovered", 4, "k1", notes.url, results::add);
        queue.drain();
        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(0).status);
        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(1).status);
        assertEquals("discovered", notes.tools);
        assertFalse(notes.on);
    }

    @Test
    public void toggleDuringImportStillFillsTools() {
        ManualQueue queue = new ManualQueue();
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(queue);
        FakeStore store = new FakeStore();
        FakeServer notes = new FakeServer("notes", "https://notes.example.com/mcp", true, "", null);
        store.servers.put("notes", notes);
        Map<String, Integer> started = ops.recordImported(Collections.singletonList("notes"));
        int start = started.get("notes");
        List<MayaToolsLogic.ServerOpResult> results = new ArrayList<>();
        ops.toggle(store, "notes", notes, false, results::add);
        ops.commitTools(store, "notes", notes, start, "imported-tools", 2, null, notes.url, results::add);
        queue.drain();
        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(0).status);
        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(1).status);
        assertEquals("imported-tools", notes.tools);
    }

    @Test
    public void editStartedBeforeTestThatFinishesFirstStillSaves() {
        ManualQueue queue = new ManualQueue();
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(queue);
        FakeStore store = new FakeStore();
        FakeServer notes = new FakeServer("notes", "https://old.example.com/mcp", true, "t0", "k0");
        store.servers.put("notes", notes);
        int editStart = ops.currentVersion("notes");
        int testStart = ops.currentVersion("notes");
        List<MayaToolsLogic.ServerOpResult> results = new ArrayList<>();
        ops.commitTools(store, "notes", notes, testStart, "from-test", 3, "k0", notes.url, results::add);
        ops.commitEdit(store, "notes", notes, editStart, "https://new.example.com/mcp", "from-edit", 1, "k1", "k0", results::add);
        queue.drain();
        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(0).status);
        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(1).status);
        assertEquals("https://new.example.com/mcp", notes.url);
        assertEquals("from-edit", notes.tools);
        assertEquals("k1", notes.key);
    }

    @Test
    public void toolsOnlyEditDoesNotStaleALaterTest() {
        ManualQueue queue = new ManualQueue();
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(queue);
        FakeStore store = new FakeStore();
        FakeServer notes = new FakeServer("notes", "https://notes.example.com/mcp", true, "t0", "k0");
        store.servers.put("notes", notes);
        int editStart = ops.currentVersion("notes");
        List<MayaToolsLogic.ServerOpResult> results = new ArrayList<>();
        ops.commitEdit(store, "notes", notes, editStart, notes.url, "same-url-tools", 2, null, "k0", results::add);
        int testStart = ops.currentVersion("notes");
        ops.commitTools(store, "notes", notes, testStart, "later-test", 5, "k0", notes.url, results::add);
        queue.drain();
        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(0).status);
        assertEquals(MayaToolsLogic.ServerOpStatus.OK, results.get(1).status);
        assertEquals("later-test", notes.tools);
        assertFalse(MayaToolsLogic.editChangesUrlOrKey(notes.url, notes.url, null));
        assertTrue(MayaToolsLogic.editChangesUrlOrKey(notes.url, "https://other.example.com/mcp", null));
        assertTrue(MayaToolsLogic.editChangesUrlOrKey(notes.url, notes.url, "new-key"));
    }

    @Test
    public void dialogStateAfterLeaveSuccessAndFailure() {
        MayaToolsLogic.DialogOpState op = new MayaToolsLogic.DialogOpState();
        op.start(MayaToolsLogic.DialogOpState.Kind.TEST, "notes", "Testing connection…");
        MayaToolsLogic.DialogOpState.Snapshot running = op.snapshot();
        assertTrue(running.isRunning());
        assertFalse(running.primaryEnabled);
        assertEquals("Testing connection…", running.statusText);

        op.succeed("Connected · found 3 tools", false);
        MayaToolsLogic.DialogOpState.Snapshot afterSuccess = op.snapshot();
        assertTrue(afterSuccess.isFinished());
        assertTrue(afterSuccess.primaryEnabled);
        assertEquals("Connected · found 3 tools", afterSuccess.statusText);
        assertFalse(afterSuccess.error);

        op.start(MayaToolsLogic.DialogOpState.Kind.TEST, "notes", "Testing connection…");
        op.fail("Could not connect: timeout");
        MayaToolsLogic.DialogOpState.Snapshot afterFail = op.snapshot();
        assertEquals(MayaToolsLogic.DialogOpState.Phase.FAILURE, afterFail.phase);
        assertTrue(afterFail.primaryEnabled);
        assertTrue(afterFail.error);
        assertEquals("Could not connect: timeout", afterFail.statusText);
        assertFalse(afterFail.statusText.contains("Testing"));
    }

    @Test
    public void dialogOpAppliesOnlyToItsOwnDialogKindAndSubject() {
        MayaToolsLogic.DialogOpState op = new MayaToolsLogic.DialogOpState();
        op.start(MayaToolsLogic.DialogOpState.Kind.TEST, "notes", "Testing connection…");
        MayaToolsLogic.DialogOpState.Snapshot running = op.snapshot();
        assertTrue(running.belongsTo(MayaToolsLogic.DialogOpState.Kind.TEST, "notes"));
        assertFalse(running.belongsTo(MayaToolsLogic.DialogOpState.Kind.EDIT, "notes"));
        assertFalse(running.belongsTo(MayaToolsLogic.DialogOpState.Kind.TEST, "other"));
        assertFalse(running.belongsTo(MayaToolsLogic.DialogOpState.Kind.NONE, ""));
    }

    @Test
    public void removedServerLateTestDoesNotShowInLaterAddDialog() {
        MayaToolsLogic.DialogOpState op = new MayaToolsLogic.DialogOpState();
        int testOp = op.start(MayaToolsLogic.DialogOpState.Kind.TEST, "notes", "Testing connection…");
        op.clear();
        op.fail(testOp, "That server changed or was removed.");
        assertTrue(op.snapshot().isIdle());
        int addOp = op.start(MayaToolsLogic.DialogOpState.Kind.EDIT, "notes", "Checking…");
        op.fail(testOp, "That server changed or was removed.");
        MayaToolsLogic.DialogOpState.Snapshot add = op.snapshot();
        assertTrue(add.isRunning());
        assertEquals(MayaToolsLogic.DialogOpState.Kind.EDIT, add.kind);
        assertEquals("Checking…", add.statusText);
        assertFalse(add.error);
        assertTrue(add.belongsTo(MayaToolsLogic.DialogOpState.Kind.EDIT, "notes"));
        assertFalse(add.belongsTo(MayaToolsLogic.DialogOpState.Kind.TEST, "notes"));
        op.succeed(addOp, "Saved notes", true);
        assertTrue(op.snapshot().dismissOnSuccess);
    }

    @Test
    public void lateResultFromOldStartDoesNotEndOrFailNewStart() {
        MayaToolsLogic.DialogOpState op = new MayaToolsLogic.DialogOpState();
        int testOp = op.start(MayaToolsLogic.DialogOpState.Kind.TEST, "notes", "Testing connection…");
        int editOp = op.start(MayaToolsLogic.DialogOpState.Kind.EDIT, "notes", "Checking…");
        op.fail(testOp, "Old test failed");
        op.succeed(testOp, "Old test passed", true);
        MayaToolsLogic.DialogOpState.Snapshot edit = op.snapshot();
        assertTrue(edit.isRunning());
        assertEquals(MayaToolsLogic.DialogOpState.Kind.EDIT, edit.kind);
        assertEquals("Checking…", edit.statusText);
        assertFalse(edit.error);
        assertFalse(edit.primaryEnabled);
        assertTrue(edit.belongsTo(MayaToolsLogic.DialogOpState.Kind.EDIT, "notes"));
        op.succeed(editOp, "Saved notes", true);
        MayaToolsLogic.DialogOpState.Snapshot saved = op.snapshot();
        assertEquals(MayaToolsLogic.DialogOpState.Phase.SUCCESS, saved.phase);
        assertEquals("Saved notes", saved.statusText);
        assertTrue(saved.dismissOnSuccess);
        assertTrue(saved.primaryEnabled);
    }

    @Test
    public void sameDialogStillMatchesAfterLeaving() {
        MayaToolsLogic.DialogOpState op = new MayaToolsLogic.DialogOpState();
        int opId = op.start(MayaToolsLogic.DialogOpState.Kind.TEST, "notes", "Testing connection…");
        MayaToolsLogic.DialogOpState.Snapshot away = op.snapshot();
        assertTrue(away.isRunning());
        assertTrue(away.belongsTo(MayaToolsLogic.DialogOpState.Kind.TEST, "notes"));
        assertEquals("Testing connection…", away.statusText);
        assertFalse(away.primaryEnabled);
        op.succeed(opId, "Connected · found 3 tools", false);
        MayaToolsLogic.DialogOpState.Snapshot back = op.snapshot();
        assertTrue(back.isFinished());
        assertTrue(back.belongsTo(MayaToolsLogic.DialogOpState.Kind.TEST, "notes"));
        assertEquals("Connected · found 3 tools", back.statusText);
    }

    @Test
    public void failedImportCheckUsesCheckFailedKey() {
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(new ManualQueue());
        ops.markCheckFailed("notes", true);
        assertTrue(ops.isCheckFailed("notes"));
        MayaToolsLogic.ServerSubtitleSpec spec = MayaToolsLogic.serverSubtitleSpec(
                "https://notes.example.com/mcp", true, 0, false, ops.isCheckFailed("notes"), "Saved address");
        assertEquals(MayaToolsLogic.ServerSubtitleKey.ON_CHECK_FAILED, spec.key);
        ops.markCheckFailed("notes", false);
        assertEquals(MayaToolsLogic.ServerSubtitleKey.ON_NONE,
                MayaToolsLogic.serverSubtitleSpec(
                        "https://notes.example.com/mcp", true, 0, false, ops.isCheckFailed("notes"),
                        "Saved address").key);
    }

    @Test
    public void successfulEditClearsCheckFailedMark() {
        ManualQueue queue = new ManualQueue();
        MayaToolsLogic.ServerCoordinator ops = new MayaToolsLogic.ServerCoordinator(queue);
        FakeStore store = new FakeStore();
        FakeServer notes = new FakeServer("notes", "https://notes.example.com/mcp", true, "t0", "k0");
        store.servers.put("notes", notes);
        ops.markCheckFailed("notes", true);
        assertTrue(ops.isCheckFailed("notes"));

        List<MayaToolsLogic.ServerOpResult> ok = new ArrayList<>();
        ops.commitEdit(store, "notes", notes, ops.currentVersion("notes"),
                notes.url, new JSONArray(), 0, null, "k0", ok::add);
        queue.drain();
        assertTrue(ok.get(0).succeeded());
        assertFalse(ops.isCheckFailed("notes"));

        ops.markCheckFailed("notes", true);
        List<MayaToolsLogic.ServerOpResult> stale = new ArrayList<>();
        ops.commitEdit(store, "notes", notes, ops.currentVersion("notes") + 1,
                notes.url, new JSONArray(), 0, null, "k0", stale::add);
        queue.drain();
        assertEquals(MayaToolsLogic.ServerOpStatus.DROPPED_STALE, stale.get(0).status);
        assertTrue(ops.isCheckFailed("notes"));

        List<MayaToolsLogic.ServerOpResult> failed = new ArrayList<>();
        store.failNextSave = true;
        ops.commitEdit(store, "notes", notes, ops.currentVersion("notes"),
                notes.url, new JSONArray(), 0, null, "k0", failed::add);
        queue.drain();
        assertEquals(MayaToolsLogic.ServerOpStatus.ERROR, failed.get(0).status);
        assertTrue(ops.isCheckFailed("notes"));
    }

    @Test
    public void bannerClearedAfterSuccess() {
        MayaToolsLogic.BannerState error = new MayaToolsLogic.BannerState("Could not save that change: disk", true);
        MayaToolsLogic.BannerState ignored = MayaToolsLogic.BannerState.apply(error, "", false, false);
        assertEquals("Could not save that change: disk", ignored.message);
        assertTrue(ignored.error);
        MayaToolsLogic.BannerState cleared = MayaToolsLogic.BannerState.apply(error, "", false, true);
        assertTrue(cleared.isEmpty());
        assertFalse(cleared.error);
    }

    @Test
    public void twoResultsWaitingAreDeliveredInOrder() {
        MayaToolsLogic.ResultSlot<String> slot = new MayaToolsLogic.ResultSlot<>();
        List<String> got = new ArrayList<>();
        MayaToolsLogic.Callback<String> cb = got::add;
        slot.attach(cb);
        slot.beginWork();
        slot.beginWork();
        slot.detach(cb);
        slot.complete("first");
        slot.complete("second");
        assertTrue(got.isEmpty());
        slot.attach(cb);
        assertEquals(Arrays.asList("first", "second"), got);
    }
}
