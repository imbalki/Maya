package app.maya;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * E6: where the browser comes back to after a sign-in: one page at an address on this phone only (127.0.0.1, a free
 * port), open while a sign-in waits. It is Maya's own, apart from the phone tools' server, so signing in doesn't need
 * Maya's screen access. It hands over the address's query and shows a short page; it never logs what came in.
 */
final class SignInCallback {
    interface Handler {
        /** The page to show for this query. */
        String page(String query);
    }

    private static final int LINE_MAX = 8 * 1024;
    private final String path;
    private final Handler handler;
    private final ServerSocket socket;
    private volatile boolean closed;

    SignInCallback(String path, Handler handler) throws java.io.IOException {
        this.path = path;
        this.handler = handler;
        socket = new ServerSocket();
        try {
            socket.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), 0), 8);
        } catch (java.io.IOException e) {
            socket.close();
            throw e;
        }
        Thread t = new Thread(this::run, "sign-in-callback");
        t.setDaemon(true);
        t.start();
    }

    int port() {
        return socket.getLocalPort();
    }

    void close() {
        closed = true;
        try {
            socket.close();
        } catch (java.io.IOException ignored) {
        }
    }

    private void run() {
        while (!closed && !socket.isClosed()) {
            final Socket s;
            try {
                s = socket.accept();
            } catch (java.io.IOException e) {
                return; // closed: the sign-in is over
            }
            if (closed) {
                try { s.close(); } catch (java.io.IOException ignored) {}
                return;
            }
            // each on its own: browsers open a spare connection that says nothing, and it mustn't hold up the real one
            Thread t = new Thread(() -> serve(s), "sign-in-page");
            t.setDaemon(true);
            t.start();
        }
    }

    private void serve(Socket s) {
        try (Socket c = s) {
            if (closed) return;
            c.setSoTimeout(10_000);
            String line = firstLine(c.getInputStream());
            if (closed) return;
            String[] p = line.split(" ");
            String target = p.length == 3 && "GET".equals(p[0]) ? p[1] : "";
            int q = target.indexOf('?');
            boolean ours = path.equals(q < 0 ? target : target.substring(0, q));
            byte[] body = (ours ? handler.page(q < 0 ? "" : target.substring(q + 1)) : "").getBytes(StandardCharsets.UTF_8);
            OutputStream out = c.getOutputStream();
            out.write(("HTTP/1.1 " + (ours ? "200 OK" : "404 Not Found") + "\r\nContent-Type: text/html; charset=utf-8\r\n"
                    + "Content-Length: " + body.length + "\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
        } catch (Exception ignored) { // (nothing of a request is logged: it may carry a code)
        }
    }

    /** The request line, with the headers after it read to their end so the browser gets its answer. */
    private static String firstLine(InputStream in) throws java.io.IOException {
        StringBuilder line = new StringBuilder();
        String first = null;
        int n = 0, b;
        while ((b = in.read()) != -1 && n++ < 4 * LINE_MAX) {
            if (b == '\r') continue;
            if (b != '\n') {
                if (line.length() < LINE_MAX) line.append((char) b);
                continue;
            }
            if (first == null) first = line.toString();
            else if (line.length() == 0) break;
            line.setLength(0);
        }
        return first == null ? "" : first;
    }
}
