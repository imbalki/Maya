package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertTrue;

/** C6: one confirm covers one named place, and a screenshot asked for is shown in the chat. */
public class PictureShowTest {
    private static String read(String path) throws Exception {
        if (path.startsWith("linux/") || path.contains("/")) return TestFiles.read(path);
        File f = new File("app/src/main/java/app/maya/" + path);
        if (!f.isFile()) f = new File("src/main/java/app/maya/" + path);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void confirmTextAndInstructionsNameOnePlaceAndForbidTestUploads() throws Exception {
        String prompt = read("linux/system-prompt.md");
        assertTrue(prompt.contains("One confirm covers one named place"));
        assertTrue(prompt.contains("Another site, or a second try somewhere else, needs a new confirm first"));
        assertTrue(prompt.contains("Never upload full content as a test"));
        assertTrue(prompt.contains("curl"));
        String tools = read("Tools.java");
        assertTrue(tools.contains("One approval covers one named place"));
        assertTrue(tools.contains("never upload full content as a test"));
        assertTrue(tools.contains("commands like curl"));
    }

    @Test
    public void screenshotToolHasShowOptionAndTellsTheAi() throws Exception {
        String tools = read("Tools.java");
        assertTrue(tools.contains("case \"screenshot\": return screenshot(a.optBoolean(\"show\"), a.optBoolean(\"keep\"))"));
        assertTrue(tools.contains(".put(\"show\", boolProp("));
        assertTrue(tools.contains("showInChat(jpgBytes)"));
        assertTrue(tools.contains("let show=true") || tools.contains("set show=true")
                || tools.contains("show=true"));
        assertTrue(read("linux/system-prompt.md").contains("show=true"));
        assertTrue(read("McpServer.java").contains("show=true"));
        assertTrue(read("Attachments.java").contains("static String importBytes("));
    }
}
