package app.maya;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Read-aloud labels: Maya speaks typed replies only when this is on. */
public class ReadAloudCopyTest {
    @Test
    public void typedRepliesWordingIsInEveryLanguage() throws Exception {
        String en = TestFiles.read("src/main/res/values/strings.xml");
        assertTrue(en.contains("name=\"chat_read_aloud\">Read typed replies aloud<"));
        assertTrue(en.contains("name=\"chat_read_aloud_on\">Typed replies will be read aloud<"));
        assertTrue(en.contains("name=\"chat_read_aloud_off\">Typed replies stay silent<"));
        assertTrue(en.contains("name=\"setup_read_aloud\">Read typed replies aloud<"));
        assertTrue(en.contains("name=\"setup_read_aloud_info\">Off: Maya speaks only when you spoke to it. On: it also reads out replies to typed messages.<"));
        assertTrue(en.contains("name=\"setup_pause_media_info\">While Maya reads a reply out loud, other sound pauses.<"));
        File res = new File("app/src/main/res");
        if (!res.isDirectory()) res = new File("src/main/res");
        File[] dirs = res.listFiles(f -> f.isDirectory() && f.getName().startsWith("values"));
        assertTrue(dirs != null && dirs.length > 1);
        int n = 0;
        for (File dir : dirs) {
            File strings = new File(dir, "strings.xml");
            if (!strings.isFile()) continue;
            String xml = TestFiles.read("src/main/res/" + dir.getName() + "/strings.xml");
            if (!xml.contains("name=\"chat_read_aloud\"")) continue;
            n++;
            assertFalse(dir.getName() + " chat_read_aloud still says generic replies",
                    xml.contains("name=\"chat_read_aloud\">Read replies aloud<"));
            assertTrue(dir.getName() + " has setup_read_aloud", xml.contains("name=\"setup_read_aloud\""));
            assertTrue(dir.getName() + " has setup_read_aloud_info", xml.contains("name=\"setup_read_aloud_info\""));
            assertTrue(dir.getName() + " has setup_pause_media_info", xml.contains("name=\"setup_pause_media_info\""));
        }
        assertTrue("expected every locale", n >= 19);
    }
}
