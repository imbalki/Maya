package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** JVM checks for the download sizes and wording (no Android calls). */
public class DownloadSizesTest {
    private static File screens() {
        File f = new File("app/src/main/res/values/strings_maya_screens.xml");
        if (!f.isFile()) f = new File("src/main/res/values/strings_maya_screens.xml");
        return f;
    }

    @Test
    public void parakeetSizeIsLibrariesPlusModel() {
        assertEquals(45300379L, Parakeet.libSize());
        assertEquals(670576784L, Parakeet.modelSize());
        assertEquals(Parakeet.libSize() + Parakeet.modelSize(), Parakeet.size());
    }

    @Test
    public void releaseKeepsGitHubAssetSizeAndNeverNegative() {
        assertEquals(12345678L, new Updates.Release("1.2.3", "", "https://example.invalid/maya.apk",
                null, null, 12345678L).apkSize);
        assertEquals(0L, new Updates.Release("1.2.3", "", "https://example.invalid/maya.apk",
                null, null, -5L).apkSize);
        assertEquals(0L, new Updates.Release("1.2.3", "", "https://example.invalid/maya.apk").apkSize);
    }

    @Test
    public void newSizeStringsUseBuddyWording() throws Exception {
        String xml = new String(Files.readAllBytes(screens().toPath()), StandardCharsets.UTF_8);
        for (String key : new String[]{"maya_download_progress", "maya_engine_download_progress",
                "maya_linux_download_progress", "maya_onphone_engine_size", "maya_parakeet_download_size",
                "maya_update_size", "maya_update_size_unknown", "maya_update_progress"}) {
            assertTrue("Missing string " + key, xml.contains("name=\"" + key + "\""));
        }
        assertTrue(xml.contains("Downloads about %1$s once"));
        assertTrue(xml.contains("Use Wi-Fi if you can"));
        assertTrue(xml.contains("%1$s of %2$s"));
    }
}
