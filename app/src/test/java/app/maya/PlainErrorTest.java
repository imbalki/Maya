package app.maya;

import org.junit.Test;
import static org.junit.Assert.*;

public class PlainErrorTest {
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
}
