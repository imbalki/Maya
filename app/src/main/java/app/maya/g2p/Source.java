package app.maya.g2p;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** How the converter gets its data files (Android assets in the app, plain files on a PC). */
public interface Source {
    InputStream open(String name) throws IOException;

    static byte[] read(Source source, String name) throws IOException {
        try (InputStream in = source.open(name)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream(1 << 20);
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return b.toByteArray();
        }
    }
}
