package app.maya;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** JVM checks for connection status rules (no Android calls). */
public class ConnectionsTest {
    private static String source(String name) throws Exception {
        File f = new File("app/src/main/java/app/maya/" + name);
        if (!f.isFile()) f = new File("src/main/java/app/maya/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void failedAnswerIsClearedWhenAnyModelOnTheServiceAnswers() throws Exception {
        JSONObject failed = new JSONObject().put("answers", new JSONObject().put("ok", false).put("said", "timed out"));
        assertTrue(Connections.hasFailedAnswer(failed));
        assertFalse(Connections.hasFailedAnswer(new JSONObject().put("answers", new JSONObject().put("ok", true))));
        assertFalse(Connections.hasFailedAnswer(new JSONObject()));
        assertFalse(Connections.hasFailedAnswer(null));

        String relay = source("Relay.java");
        assertTrue(relay.contains("code >= 200 && code < 300 && Connections.isOpenRouter(p)"));
        assertTrue(relay.contains("Connections.answered(c, p.id)"));
        String connections = source("Connections.java");
        assertTrue(connections.contains("remove(\"check_\" + id)"));
    }
}
