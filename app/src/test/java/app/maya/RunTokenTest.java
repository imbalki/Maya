package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** An event of an old run must not end or mark the chat's newer run. */
public class RunTokenTest {
    @Test
    public void aNewerRunMakesTheOlderTokenStale() {
        assertFalse("the current run", RunToken.stale("run-new", "run-new"));
        assertTrue("an earlier run of the same chat", RunToken.stale("run-new", "run-old"));
        assertFalse("Maya's own token has no run", RunToken.stale("run-new", null));
        assertFalse("no run granted in this process yet", RunToken.stale(null, "run-old"));
        assertFalse(RunToken.stale(null, null));
    }

    @Test
    public void eventsOfAnOldRunAreDroppedAndNotesStayOnTheLatest() throws Exception {
        String mcp = TestFiles.read("src/main/java/app/maya/McpServer.java");
        int event = mcp.indexOf("if (\"/event\".equals(path) && \"POST\".equals(method)) {");
        assertTrue(event >= 0);
        String block = mcp.substring(event, mcp.indexOf("} else if (\"/mcp\".equals(path))", event));
        assertTrue("old-run events never reach the hub", block.contains("RunToken.stale(")
                || block.contains("takesEvent("));
        assertTrue(block.contains("LATEST.get(chat)") || block.contains("takesEvent(chat, shown)"));
        assertTrue("maya_done of an old run is among them", block.contains("maya_done")
                || mcp.contains("an event of an old run"));
        int notes = mcp.indexOf("boolean current = chat != null && shown != null && shown.equals(LATEST.get(chat));");
        assertTrue("notes while running still follow the latest token", notes >= 0);
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("the person's Stop still ends that run", hub.contains("ses.outcome = \"stopped\""));
        assertTrue(hub.contains("void stop(Sessions.Session ses)"));
        assertTrue("a resumed chat starts a new run", hub.contains("startRun(ses)"));
    }

    @Test
    public void aBusyGrantDoesNotDropTheOlderRunsEvents() {
        String chat = "run-token-busy-" + System.nanoTime();
        try {
            String old = McpServer.grant(chat);
            McpServer.claim(chat, old);
            assertEquals(old, McpServer.latest(chat));
            String neu = McpServer.grant(chat);
            assertEquals("LATEST stays on the running run until the new helper is alive", old, McpServer.latest(chat));
            assertTrue("events of the older run still count between grant and refused", McpServer.takesEvent(chat, old));
            assertTrue("the pending token is accepted too, so a fast first event is not dropped",
                    McpServer.takesEvent(chat, neu));
            McpServer.refused(chat, neu);
            assertEquals(old, McpServer.latest(chat));
            assertTrue(McpServer.takesEvent(chat, old));
            assertFalse("the refused token never becomes latest", neu.equals(McpServer.latest(chat)));
        } finally {
            McpServer.forget(chat);
        }
    }

    @Test
    public void claimMakesTheNewTokenLatestAndDropsTheOlderEvents() {
        String chat = "run-token-claim-" + System.nanoTime();
        try {
            String old = McpServer.grant(chat);
            McpServer.claim(chat, old);
            String neu = McpServer.grant(chat);
            McpServer.claim(chat, neu);
            assertEquals(neu, McpServer.latest(chat));
            assertFalse("once the new helper is running, old events are stale", McpServer.takesEvent(chat, old));
            assertTrue(McpServer.takesEvent(chat, neu));
        } finally {
            McpServer.forget(chat);
        }
    }

    @Test
    public void helperClaimsOnlyOnceTheProcessIsAlive() throws Exception {
        String helper = TestFiles.read("src/main/java/app/maya/Helper.java");
        assertTrue(helper.contains("McpServer.grant(chat)"));
        assertTrue("claim after start, while the process is alive", helper.contains("McpServer.claim(chat, runToken)"));
        int start = helper.indexOf("Linux.builder(app, cmd).start()");
        int claim = helper.indexOf("McpServer.claim(chat, runToken)");
        int refused = helper.indexOf("McpServer.refused(chat, runToken)");
        assertTrue(start >= 0 && claim > start);
        assertTrue("BUSY still restores the older token", refused > claim);
        assertTrue(helper.contains("p.isAlive()") && helper.indexOf("p.isAlive()", start) < claim + 1
                || helper.substring(start, claim + 40).contains("isAlive()"));
    }
}
