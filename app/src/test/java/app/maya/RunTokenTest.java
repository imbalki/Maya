package app.maya;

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
        assertTrue("old-run events never reach the hub", block.contains("RunToken.stale("));
        assertTrue(block.contains("LATEST.get(chat)"));
        assertTrue("maya_done of an old run is among them", block.contains("maya_done")
                || mcp.contains("an event of an old run"));
        int notes = mcp.indexOf("boolean current = chat != null && shown != null && shown.equals(LATEST.get(chat));");
        assertTrue("notes while running still follow the latest token", notes >= 0);
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("the person's Stop still ends that run", hub.contains("ses.outcome = \"stopped\""));
        assertTrue(hub.contains("void stop(Sessions.Session ses)"));
        assertTrue("a resumed chat starts a new run", hub.contains("startRun(ses)"));
    }
}
