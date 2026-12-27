package app.maya;

import org.junit.Test;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class PlainErrorTest {
    private static String source(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile() && path.startsWith("app/")) f = new File(path.substring(4));
        if (!f.isFile()) f = new File("../" + path);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void stripsTerminalColourCodes() {
        assertEquals("OpenCode failed: model not found",
                PlainError.stripAnsi("\u001B[93mOpenCode failed:\u001B[0m model not found"));
        assertEquals("plain text", PlainError.stripAnsi("plain text"));
        assertEquals("", PlainError.stripAnsi(null));
    }

    @Test
    public void cancelledOrRefusedToolIsNotAFailedAnswer() {
        assertEquals(PlainError.Kind.TOOL_REFUSED,
                PlainError.kind("Cancelled a request for input this run cannot answer: Web Search"));
        assertEquals(PlainError.Kind.TOOL_REFUSED,
                PlainError.kind("\u001B[93mThe user rejected permission to use this specific tool call.\u001B[0m"));
        assertEquals(PlainError.Kind.TOOL_REFUSED,
                PlainError.kind("Permission denied for bash"));
        assertEquals(PlainError.Kind.TOOL_REFUSED,
                PlainError.kind("Tool execution aborted"));
        assertTrue(PlainError.isToolRefusal("OpenCode failed: Cancelled a request for input this run cannot answer: Web Search"));
    }

    @Test
    public void limitsSignInAndNoInternetKeepTheirMeaning() {
        assertEquals(PlainError.Kind.LIMIT, PlainError.kind("HTTP 429 rate limit exceeded (usage limit)"));
        assertEquals(PlainError.Kind.SIGN_IN, PlainError.kind("401 Unauthorized: invalid API key"));
        assertEquals(PlainError.Kind.SIGN_IN, PlainError.kind("You are not signed in. Please log in again."));
        assertEquals(PlainError.Kind.NO_INTERNET, PlainError.kind("getaddrinfo ENOTFOUND api.example.com"));
        assertEquals(PlainError.Kind.NO_INTERNET, PlainError.kind("Network is unreachable"));
        assertEquals(PlainError.Kind.GENERIC, PlainError.kind("Error: ENOENT: no such file or directory, open '/tmp/a'"));
    }

    @Test
    public void plainLimitTextDoesNotOverrideToolRefusal() {
        assertEquals(PlainError.Kind.TOOL_REFUSED,
                PlainError.kind("permission denied: not allowed to run uptime"));
    }

    @Test
    public void ownSentencesStayAsTheyAreAndRawEngineErrorsBecomePlain() throws Exception {
        // Maya's own maya_error (no raw field) is shown word for word; raw:true and result errors go through PlainError.
        assertFalse(PlainError.isRawError("maya_error", true, false));
        assertTrue(PlainError.isRawError("maya_error", true, true));
        assertTrue("Claude's own result error line has no raw field but carries engine text",
                PlainError.isRawError("result", true, false));
        assertFalse(PlainError.isRawError("result", false, true));
        String hub = source("app/src/main/java/app/maya/ChatHub.java");
        assertTrue("own Maya sentence path exists", hub.contains("addOwnError(ses, text, text, true)"));
        assertTrue("raw engine error path exists", hub.contains("addRawError(ses, text, true)"));
        assertTrue("live voice gets the same plain sentence", hub.contains("CodexLive.agentSaid(ses, said)"));
        assertTrue("failRun shows why alone", hub.contains("addOwnError(ses, why, raw, true)"));
        String run = source("linux/maya-run");
        assertTrue("helper engine failure marked raw", run.contains("event_raw maya_error \"$name failed:"));
        assertTrue("helper own error not marked raw",
                run.contains("event maya_error \"OpenCode isn't installed yet"));
    }
}
