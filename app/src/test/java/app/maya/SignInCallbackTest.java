package app.maya;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/** E6: the address on this phone the browser comes back to, over real local connections. */
public class SignInCallbackTest {
    private final List<String> got = Collections.synchronizedList(new ArrayList<>());
    private SignInCallback server;

    private int open() throws Exception {
        server = new SignInCallback("/back", q -> {
            got.add(q);
            return "<p>done</p>";
        });
        return server.port();
    }

    @After
    public void close() {
        if (server != null) server.close();
    }

    private static Socket connect(int port) throws Exception {
        Socket s = new Socket(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), port);
        s.setSoTimeout(5_000);
        return s;
    }

    private static String ask(int port, String line) throws Exception {
        try (Socket s = connect(port)) {
            s.getOutputStream().write((line + "\r\nHost: localhost\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().flush();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            InputStream in = s.getInputStream();
            byte[] b = new byte[1024];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Test
    public void givesTheQueryAndAPageThatRepeatsNothing() throws Exception {
        String page = ask(open(), "GET /back?state=s&code=made-up HTTP/1.1");
        assertTrue(page, page.startsWith("HTTP/1.1 200 OK"));
        assertTrue(page, page.endsWith("<p>done</p>"));
        assertTrue(page.contains("Cache-Control: no-store"));
        assertFalse(page.contains("made-up"));
        assertEquals(Collections.singletonList("state=s&code=made-up"), got);
    }

    @Test
    public void otherAddressesAndMethodsGetNothing() throws Exception {
        int port = open();
        assertTrue(ask(port, "GET /favicon.ico HTTP/1.1").startsWith("HTTP/1.1 404"));
        assertTrue(ask(port, "GET /back2?code=x HTTP/1.1").startsWith("HTTP/1.1 404"));
        assertTrue(ask(port, "POST /back?code=x HTTP/1.1").startsWith("HTTP/1.1 404"));
        assertTrue(ask(port, "nonsense").startsWith("HTTP/1.1 404"));
        assertTrue(got.isEmpty());
    }

    @Test
    public void aSilentConnectionDoesNotHoldUpTheRealOne() throws Exception {
        int port = open();
        try (Socket silent = connect(port)) {
            assertTrue(silent.isConnected());
            assertTrue(ask(port, "GET /back?a=1 HTTP/1.1").startsWith("HTTP/1.1 200"));
        }
    }

    @Test
    public void closedMeansClosed() throws Exception {
        int port = open();
        server.close();
        long until = System.nanoTime() + 500_000_000L;
        java.io.IOException refused = null;
        while (System.nanoTime() < until) {
            try (Socket s = connect(port)) {
                Thread.sleep(10);
            } catch (java.io.IOException expected) {
                refused = expected;
                break;
            }
        }
        if (refused == null) fail("still open");
        assertTrue(got.isEmpty());
    }

    @Test
    public void serveChecksClosedBeforeCallingHandler() throws Exception {
        String src = TestFiles.read("src/main/java/app/maya/SignInCallback.java");
        int serve = src.indexOf("private void serve(Socket s)");
        int call = src.indexOf("handler.page(", serve);
        assertTrue(serve >= 0 && call > serve);
        assertTrue(src.substring(serve, call).contains("if (closed) return;"));
    }
}
