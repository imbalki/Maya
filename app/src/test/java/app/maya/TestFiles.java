package app.maya;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** A file of the app as text, from the project's folder or the app's. */
final class TestFiles {
    private TestFiles() {
    }

    static String read(String p) throws Exception {
        Path f = Paths.get(p);
        if (!Files.exists(f)) f = Paths.get("app", p);
        if (!Files.exists(f)) f = Paths.get("..", p);
        return new String(Files.readAllBytes(f), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
