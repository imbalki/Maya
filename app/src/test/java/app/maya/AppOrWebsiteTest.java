package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertTrue;

/** C9: prefer an installed app for a named service, else the browser; use what the person named. */
public class AppOrWebsiteTest {
    @Test
    public void promptAndOpenUrlSayToCheckTheAppsFirst() throws Exception {
        String p = TestFiles.read("linux/system-prompt.md");
        assertTrue(p.contains("before opening a website check with list_apps whether its app is installed and use the app if it is"));
        assertTrue(p.contains("otherwise use the browser and say so in a few words"));
        assertTrue(p.contains("If the person names an app or a site, use that one"));
        File f = new File("app/src/main/java/app/maya/Tools.java");
        if (!f.isFile()) f = new File("src/main/java/app/maya/Tools.java");
        String tools = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        assertTrue(tools.contains("For a named service, check list_apps first"));
    }
}
