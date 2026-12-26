package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** JVM checks for the download sizes and wording (no Android calls). */
public class DownloadSizesTest {
    private static File screens() {
        File f = new File("app/src/main/res/values/strings_maya_screens.xml");
        if (!f.isFile()) f = new File("src/main/res/values/strings_maya_screens.xml");
        return f;
    }

    private static File mainStrings() {
        File f = new File("app/src/main/res/values/strings.xml");
        if (!f.isFile()) f = new File("src/main/res/values/strings.xml");
        return f;
    }

    private static String source(String name) throws Exception {
        File f = new File("app/src/main/java/app/maya/" + name);
        if (!f.isFile()) f = new File("src/main/java/app/maya/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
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

    @Test
    public void everyAgentDownloadShowsItsSizeOrUnknownBeforeItStarts() throws Exception {
        for (Account a : Account.ALL) {
            assertEquals("Update size must be the honest unknown line for " + a.agent,
                    R.string.maya_update_size_unknown, a.updateSizeRes());
        }
        String signIn = source("SignInActivity.java");
        assertTrue(signIn.contains("note(Ui.downloadNote(this, getString(acc.installSizeRes())));"));
        int updateAt = signIn.indexOf("private void updateButton() {");
        assertTrue(updateAt >= 0);
        String updateButton = signIn.substring(updateAt, signIn.indexOf("secondary(", updateAt));
        assertTrue("The update button starts the update itself, so its download line stays",
                updateButton.contains("getString(acc.updateSizeRes())"));
        assertFalse(updateButton.contains("installSizeRes"));
        assertTrue(source("ChatActivity.java").contains("Account.of(a[0]).updateSizeRes()"));
        assertFalse(source("ChatActivity.java").contains("installSizeRes"));
        assertTrue(source("WebSettings.java").contains("version += \"\\n\" + Ui.downloadNote(c, t(a.updateSizeRes()));"));
    }

    @Test
    public void modelPriceWordingIsPlainAndComplete() throws Exception {
        String xml = new String(Files.readAllBytes(screens().toPath()), StandardCharsets.UTF_8);
        assertTrue(xml.contains("<string name=\"maya_model_price\">About $%1$s to read and $%2$s to write 1 million tokens (roughly 750,000 words)</string>"));
        assertFalse(xml.contains("words-pieces"));
    }

    @Test
    public void antigravitySetupStepHasItsOwnSize() throws Exception {
        String xml = new String(Files.readAllBytes(mainStrings().toPath()), StandardCharsets.UTF_8);
        assertTrue(xml.contains("name=\"setup_step_install_agy\">Maya downloads its own small Linux and %1$s from Google (about 145 MB).</string>"));
        assertTrue(source("SetupActivity.java").contains("R.string.setup_step_install_agy"));
    }

    @Test
    public void antigravityInstallsAndUpdatesThroughMayasScript() throws Exception {
        assertTrue(Account.AGY_INSTALL.contains("/root/bin/maya-agy --maya-install && ln -sf /root/bin/maya-agy /root/.local/bin/agy"));
        String account = source("Account.java");
        // (Google's installer stops on Alpine, and agy's own updater would replace the loader it runs through)
        assertFalse(account.contains("antigravity.google/cli/install.sh"));
        assertFalse(account.contains("AGY_BIN + \" update"));
        assertTrue(source("Helper.java").contains("{\"linux/maya-agy\", \"/root/bin/maya-agy\", \"755\"}"));
        for (String[] dirs : Storage.AGENT_DIRS) {
            if ("agy".equals(dirs[0])) assertTrue(java.util.Arrays.asList(dirs).contains("root/.local/share/maya-agy"));
        }
    }
}
