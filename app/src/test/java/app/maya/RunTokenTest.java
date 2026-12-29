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
        int start = helper.indexOf("Linux.builder(app, cmd).start()");
        int wait = helper.indexOf("p.waitFor()");
        int refused = helper.indexOf("McpServer.refused(chat, runToken)");
        assertTrue(start >= 0 && wait > start);
        String between = helper.substring(start, wait);
        assertFalse("a BUSY helper is alive until it exits: do not take over LATEST on start",
                between.contains("McpServer.claim"));
        assertTrue("BUSY still restores the older token", refused > wait);
        String mcp = TestFiles.read("src/main/java/app/maya/McpServer.java");
        int event = mcp.indexOf("if (\"/event\".equals(path) && \"POST\".equals(method)) {");
        assertTrue(event >= 0);
        String block = mcp.substring(event, mcp.indexOf("} else if (\"/mcp\".equals(path))", event));
        assertTrue("a working helper's first event claims it", block.contains("noteWorking("));
    }

    @Test
    public void stopWhilePendingStopsTheWorkingRunAndThePendingOne() {
        String chat = "run-token-stop-" + System.nanoTime();
        try {
            String old = McpServer.grant(chat);
            McpServer.claim(chat, old);
            String neu = McpServer.grant(chat);
            String working = McpServer.runTag(chat);
            String stop = McpServer.stopTag(chat);
            assertFalse("Stop names the working run, not only the grant", stop.isEmpty());
            assertTrue("Stop names the run that is really working", stop.contains(working));
            assertTrue("Stop also names the pending grant", stop.contains(","));
            assertFalse("the working tag is not the pending token itself", working.equals(neu));
            McpServer.refused(chat, neu);
            assertEquals("once the pending grant is gone, Stop is only the working run",
                    McpServer.runTag(chat), McpServer.stopTag(chat));
        } finally {
            McpServer.forget(chat);
        }
    }

    @Test
    public void aBusyHelpersErrorDoesNotTakeOverLatest() {
        String chat = "run-token-busy-event-" + System.nanoTime();
        try {
            String old = McpServer.grant(chat);
            McpServer.claim(chat, old);
            String neu = McpServer.grant(chat);
            McpServer.noteWorking(chat, neu, "maya_error");
            assertEquals("BUSY's maya_error must not become LATEST", old, McpServer.latest(chat));
            McpServer.noteWorking(chat, neu, "assistant");
            assertEquals("a real working event claims the new run", neu, McpServer.latest(chat));
        } finally {
            McpServer.forget(chat);
        }
    }

    @Test
    public void stopMatchesEitherTagInMayaRun() throws Exception {
        String run = TestFiles.read("linux/maya-run");
        int stop = run.indexOf("\n  stop)");
        assertTrue(stop >= 0);
        String block = run.substring(stop, run.indexOf("\n  reap)", stop));
        assertTrue("Stop accepts the working tag and the pending tag together",
                block.contains("case \",$4,\""));
        assertTrue(block.contains("*\",$RT,\"*"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("the person's Stop uses both tags", hub.contains("McpServer.stopTag(ses.id)"));
        assertTrue("reap still names only the working run", hub.contains("McpServer.runTag(ses.id)"));
    }
}
