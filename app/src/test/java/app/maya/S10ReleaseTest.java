package app.maya;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Pure JVM checks for S10 release workflow rules, Updates verification, manifest entries and empty support email. */
public class S10ReleaseTest {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    private static File repoFile(String relative) {
        File f = new File(relative);
        if (f.isFile()) return f;
        File parent = new File("../" + relative);
        assertTrue("File not found: " + relative, parent.isFile());
        return parent;
    }

    private static Document parseXml(File file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(file);
    }

    @Test
    public void officialDownloadUrlRejectsOtherReposAndHttp() {
        assertTrue(Updates.isOfficialDownloadUrl("https://github.com/imbalki/maya/releases/download/v2.9.2/maya.apk"));
        assertTrue(Updates.isOfficialDownloadUrl("https://github.com/imbalki/Maya/releases/download/v2.9.2/maya.apk.sha256"));
        assertFalse(Updates.isOfficialDownloadUrl("http://github.com/imbalki/maya/releases/download/v2.9.2/maya.apk"));
        assertFalse(Updates.isOfficialDownloadUrl("https://github.com/other/maya/releases/download/v2.9.2/maya.apk"));
        assertFalse(Updates.isOfficialDownloadUrl("https://evil.example/https://github.com/imbalki/maya/releases/download/v1/maya.apk"));
        assertFalse(Updates.isOfficialDownloadUrl("https://github.com/imbalki/maya/releases/download/../v2.9.2/maya.apk"));
        assertFalse(Updates.isOfficialDownloadUrl("https://user@github.com/imbalki/maya/releases/download/v2.9.2/maya.apk"));
        assertFalse(Updates.isOfficialDownloadUrl(null));
    }

    @Test
    public void stableReleaseTagRejectsDraftPrereleaseAndTestTags() {
        assertTrue(Updates.isStableReleaseTag("v2.9.2", false, false));
        assertTrue(Updates.isStableReleaseTag("2.9.2", false, false));
        assertFalse(Updates.isStableReleaseTag("v2.9.2", true, false));
        assertFalse(Updates.isStableReleaseTag("v2.9.2", false, true));
        assertFalse(Updates.isStableReleaseTag("v2.9.2-alpha1", false, false));
        assertFalse(Updates.isStableReleaseTag("v2.9.2-beta", false, false));
        assertFalse(Updates.isStableReleaseTag("v2.9.2-rc1", false, false));
        assertFalse(Updates.isStableReleaseTag("v2.9.2-test", false, false));
        assertFalse(Updates.isStableReleaseTag("", false, false));
        assertFalse(Updates.isStableReleaseTag(null, false, false));
    }

    @Test
    public void sha256ParsingAndMatchingAreStrict() {
        String hex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        assertEquals(hex, Updates.parseSha256(hex));
        assertEquals(hex, Updates.parseSha256(hex.toUpperCase() + "  maya.apk\n"));
        assertEquals(hex, Updates.parseSha256("sha256:" + hex));
        assertNull(Updates.parseSha256("not-a-hash"));
        assertNull(Updates.parseSha256("0123456789abcdef"));
        assertTrue(Updates.hashesMatch("sha256:" + hex.toUpperCase(), hex));
        assertFalse(Updates.hashesMatch(hex, "f" + hex.substring(1)));
        assertFalse(Updates.hashesMatch(null, hex));
    }

    @Test
    public void signerCheckFailsClosedOnMismatchOrMissing() {
        Set<String> s1 = new HashSet<>(Collections.singletonList("aaa"));
        Set<String> s1Copy = new HashSet<>(Collections.singletonList("aaa"));
        Set<String> s2 = new HashSet<>(Collections.singletonList("bbb"));
        Set<String> both = new HashSet<>(Arrays.asList("aaa", "bbb"));
        assertTrue(Updates.signersMatch(s1, s1Copy));
        assertFalse(Updates.signersMatch(s1, s2));
        assertFalse(Updates.signersMatch(s1, both));
        assertFalse(Updates.signersMatch(Collections.<String>emptySet(), s1));
        assertFalse(Updates.signersMatch(s1, Collections.<String>emptySet()));
        assertFalse(Updates.signersMatch(null, s1));
    }

    @Test
    public void manifestRegistersLookAndColoursAsNotExported() throws Exception {
        Document doc = parseXml(repoFile("app/src/main/AndroidManifest.xml"));
        Map<String, String> activities = new HashMap<>();
        NodeList nodes = doc.getElementsByTagName("activity");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            activities.put(el.getAttributeNS(ANDROID, "name"), el.getAttributeNS(ANDROID, "exported"));
        }
        assertEquals("false", activities.get(".MayaLookActivity"));
        assertEquals("false", activities.get(".MayaColoursActivity"));
    }

    @Test
    public void supportEmailStringIsPresentAndEmptyUntilOwnerSetsIt() throws Exception {
        Document doc = parseXml(repoFile("app/src/main/res/values/strings_maya_release.xml"));
        NodeList nodes = doc.getElementsByTagName("string");
        String email = null;
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            if ("maya_report_support_email".equals(el.getAttribute("name"))) {
                email = el.getTextContent();
                break;
            }
        }
        assertNotNull("maya_report_support_email must exist", email);
        assertEquals("", email.trim());
    }

    @Test
    public void releaseWorkflowIsDraftOnlyLeastPrivilegeAndShaPinned() throws Exception {
        File wfFile = repoFile(".github/workflows/release.yml");
        String yml = new String(Files.readAllBytes(wfFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(yml.contains("workflow_dispatch:"));
        assertTrue(yml.contains("tags:"));
        assertFalse("Must never run on pull requests", yml.contains("pull_request"));
        assertTrue("Must create a draft release", yml.contains("--draft"));
        assertTrue("Must set empty top-level permissions", yml.contains("permissions: {}"));
        assertTrue("Must clean up temporary keystore", yml.contains("trap cleanup EXIT"));
        assertTrue("Must have always cleanup step", yml.contains("if: always()"));
        assertTrue("Must verify against debug signing key", yml.contains("CN=Android Debug"));
        assertTrue("New tag must be created at the built commit", yml.contains("--target"));
        assertTrue("Tag must equal v plus BuildInfo.VERSION", yml.contains("v plus the version in BuildInfo"));
        assertTrue("Must fail before the signing key is used", yml.contains("Stopping before using the signing key."));
        assertTrue("Existing tag must already point at GITHUB_SHA", yml.contains("git ls-remote --tags origin"));
        int tagStep = yml.indexOf("Require tag equals v plus BuildInfo version");
        int firstSecret = yml.indexOf("secrets.MAYA_");
        assertTrue("The tag check must run before any signing secret is read", tagStep > 0 && firstSecret > tagStep);
        assertTrue("Secrets presence is checked after the tag check",
                yml.indexOf("Check signing secrets are present") > tagStep);

        Matcher uses = Pattern.compile("uses:\\s*([^\\s#]+)").matcher(yml);
        int count = 0;
        while (uses.find()) {
            count++;
            String ref = uses.group(1);
            assertTrue("Action must be pinned to a 40-char commit SHA: " + ref,
                    ref.matches("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+@[0-9a-f]{40}$"));
        }
        assertTrue("Expected at least 2 pinned actions", count >= 2);
    }

    @Test
    public void signingGuideExists() throws Exception {
        File guideFile = repoFile("docs/SIGNING.md");
        assertTrue(guideFile.length() > 500);
        String guide = new String(Files.readAllBytes(guideFile.toPath()), StandardCharsets.UTF_8);
        assertTrue("Make the key in a private folder outside the project",
                guide.contains("Do **not** create the key inside the Maya project folder"));
        assertTrue("Clear the clipboard after paste", guide.contains("clear the clipboard"));
        assertTrue("Mention clipboard history", guide.contains("clipboard history"));
        assertTrue("Check both backups with keytool before deleting",
                guide.contains("keytool -list -v -keystore maya-release.jks -alias maya"));
        assertTrue("Say what the person should see",
                guide.contains("PrivateKeyEntry") && guide.contains("Alias name: maya"));
        assertTrue("Compare the SHA-256 fingerprint of both backups with the original",
                guide.contains("same SHA-256 fingerprint") && guide.contains("SHA256:"));
        assertTrue("Restore each backup into a private folder",
                guide.contains("backup1") && guide.contains("backup2") && guide.contains("original"));
        assertFalse("No password in the keytool command", guide.contains("-storepass") || guide.contains("-keypass"));
        assertFalse("keytool -list with -alias does not print the keystore entry count",
                guide.contains("Your keystore contains 1 entry"));
        assertTrue("Guide says it uses one password for the keystore and the key",
                guide.contains("one password for the keystore and the key"));
        assertFalse("Guide must not describe a separate private-key password path",
                guide.contains("private-key password"));
        assertTrue("Key change later is not supported yet",
                guide.contains("Changing the signing key later is not supported yet, so the backups matter."));
    }

    @Test
    public void updateIdsAreUniqueHexAndMapToPrivateFiles() throws Exception {
        String a = FilesProvider.newUpdateId();
        String b = FilesProvider.newUpdateId();
        assertEquals(32, a.length());
        assertTrue(FilesProvider.isUpdateId(a));
        assertTrue(FilesProvider.isUpdateId(b));
        assertFalse(a.equals(b));
        assertFalse(FilesProvider.isUpdateId("install"));
        assertFalse(FilesProvider.isUpdateId("../install.apk"));
        assertFalse(FilesProvider.isUpdateId(a.toUpperCase()));
        File cache = Files.createTempDirectory("maya-s10-cache").toFile();
        try {
            File keep = FilesProvider.updateFile(cache, a);
            assertNotNull(keep);
            assertEquals(a + ".apk", keep.getName());
            assertEquals("updates", keep.getParentFile().getName());
            assertFalse(keep.getName().equals("install.apk"));
            File other = FilesProvider.updateFile(cache, b);
            keep.getParentFile().mkdirs();
            assertTrue(keep.createNewFile());
            assertTrue(other.createNewFile());
            File leftover = new File(keep.getParentFile(), "old.apk");
            assertTrue(leftover.createNewFile());
            long now = 2_000_000_000_000L;
            Map<String, Long> ages = new HashMap<>();
            ages.put(keep.getName(), 1_000L);
            ages.put(other.getName(), 0L);
            ages.put(leftover.getName(), 2 * FilesProvider.HANDOVER_KEEP_MS);
            Map<String, FilesProvider.HandedOver> handed = new HashMap<>();
            handed.put(keep.getName(), new FilesProvider.HandedOver("2.9.2", now - 60_000L));
            Set<String> inUse = new HashSet<>(Collections.singletonList(other.getName()));
            java.util.List<String> delete = FilesProvider.updateFilesToDelete(
                    Arrays.asList(keep.getName(), other.getName(), leftover.getName()),
                    ages, inUse, handed, "2.9.2", now);
            assertFalse("A second update must never remove the first pending file: " + delete,
                    delete.contains(keep.getName()));
            assertFalse("A file in use by the current update must stay: " + delete, delete.contains(other.getName()));
            assertTrue("A stray leftover is cleaned: " + delete, delete.contains(leftover.getName()));
            assertTrue("Handed-over file goes after Maya's version changed", FilesProvider.updateFilesToDelete(
                    Collections.singletonList(keep.getName()), ages, Collections.<String>emptySet(), handed, "2.9.3", now)
                    .contains(keep.getName()));
            assertTrue("Handed-over file goes after a day", FilesProvider.updateFilesToDelete(
                    Collections.singletonList(keep.getName()), ages, Collections.<String>emptySet(), handed, "2.9.2",
                    now + FilesProvider.HANDOVER_KEEP_MS).contains(keep.getName()));
            assertTrue("An unused failed download is cleaned", FilesProvider.updateFilesToDelete(
                    Collections.singletonList(other.getName()), ages, Collections.<String>emptySet(),
                    Collections.<String, FilesProvider.HandedOver>emptyMap(), "2.9.2", now)
                    .contains(other.getName()));
            assertNull(FilesProvider.updateFile(cache, "install.apk"));
            assertTrue(new File(cache, "install.apk").getName().equals("install.apk"));
        } finally {
            File dir = FilesProvider.updateDir(cache);
            File[] left = dir.listFiles();
            if (left != null) for (File f : left) f.delete();
            dir.delete();
            cache.delete();
        }
    }

    @Test
    public void updateLockRefusesSecondRunAndFreesAfterError() {
        Updates.UpdateLock lock = new Updates.UpdateLock();
        final int[] runs = {0};
        String first = lock.run(() -> {
            runs[0]++;
            String second = lock.run(() -> {
                runs[0]++;
                return "second ran";
            }, "An update is already running.");
            assertEquals("An update is already running.", second);
            return "opened";
        }, "busy");
        assertEquals("opened", first);
        assertEquals("A second update must not run while one is running", 1, runs[0]);
        try {
            lock.run(() -> {
                throw new IllegalStateException("simulated update error");
            }, "busy");
            fail("Update errors must reach the caller");
        } catch (IllegalStateException expected) {
            // expected
        }
        assertEquals("Lock must be free again after an error", "free again",
                lock.run(() -> "free again", "busy"));
    }

    @Test
    public void handedOverFileSurvivesRealCleanupThenGoesAfterADay() throws Exception {
        File dir = Files.createTempDirectory("maya-s10-handover").toFile();
        try {
            long now = System.currentTimeMillis();
            File handedFile = new File(dir, FilesProvider.newUpdateId() + ".apk");
            assertTrue(handedFile.createNewFile());
            assertTrue(handedFile.setLastModified(now - 3 * FilesProvider.HANDOVER_KEEP_MS));
            File nextFile = new File(dir, FilesProvider.newUpdateId() + ".apk");
            assertTrue(nextFile.createNewFile());
            FakeHandoverStore store = new FakeHandoverStore();
            Updates.markHandedOver(store, handedFile.getName(), "2.9.2", now - 60_000L);
            Updates.cleanupOldUpdates(dir, store, Collections.singleton(nextFile.getName()), nextFile,
                    "2.9.2", now);
            assertTrue("A file handed over for this version must survive the next cleanup",
                    handedFile.exists());
            assertEquals("Pending handover entry stays while its file stays", 1, store.all().size());
            Updates.cleanupOldUpdates(dir, store, Collections.<String>emptySet(), null, "2.9.2",
                    now - 60_000L + FilesProvider.HANDOVER_KEEP_MS);
            assertFalse("Handover file is cleaned after a day", handedFile.exists());
            assertTrue("Handover entry is forgotten with the file", store.all().isEmpty());
        } finally {
            File[] left = dir.listFiles();
            if (left != null) for (File f : left) f.delete();
            dir.delete();
        }
    }

    private static final class FakeHandoverStore implements Updates.HandoverStore {
        private final Map<String, String> values = new HashMap<>();

        @Override
        public Map<String, ?> all() {
            return new HashMap<String, String>(values);
        }

        @Override
        public void put(String key, String value) {
            values.put(key, value);
        }

        @Override
        public void remove(String key) {
            values.remove(key);
        }
    }

    @Test
    public void updatesUsePrivateFileNotSharedInstallApk() throws Exception {
        String updates = new String(Files.readAllBytes(repoFile("app/src/main/java/app/maya/Updates.java").toPath()),
                StandardCharsets.UTF_8);
        assertFalse("Updates must not write the shared install.apk", updates.contains("apkFile"));
        assertFalse("Updates must not hand the shared apk URI to the installer", updates.contains("apkUri"));
        assertTrue(updates.contains("updateFile"));
        assertTrue(updates.contains("updateUri"));
        assertTrue(updates.contains("verifyReady"));
        assertTrue(updates.contains("updateFilesToDelete"));
        assertTrue("One update at a time", updates.contains("compareAndSet(false, true)"));
        assertTrue("Second request says an update is already running", updates.contains("maya_update_error_busy"));
        String tools = new String(Files.readAllBytes(repoFile("app/src/main/java/app/maya/Tools.java").toPath()),
                StandardCharsets.UTF_8);
        assertTrue("install_apk keeps FilesProvider.apkFile", tools.contains("FilesProvider.apkFile"));
        assertTrue("install_apk keeps FilesProvider.apkUri", tools.contains("FilesProvider.apkUri"));
        String provider = new String(Files.readAllBytes(repoFile("app/src/main/java/app/maya/FilesProvider.java").toPath()),
                StandardCharsets.UTF_8);
        assertTrue(provider.contains("install.apk"));
        assertTrue(provider.contains("/update/"));
        int firstVerify = updates.indexOf("verifyReady(c, out, needHash, expectedHash, user)");
        int helper = updates.indexOf("Background.installSelf(c, out)");
        int installer = updates.indexOf("FilesProvider.updateUri(id)");
        assertTrue(firstVerify >= 0);
        assertTrue(helper > firstVerify);
        int beforeHelper = updates.lastIndexOf("verifyReady(c, out, needHash, expectedHash, user)", helper);
        int beforeInstaller = updates.lastIndexOf("verifyReady(c, out, needHash, expectedHash, user)", installer);
        assertTrue("Must re-check the same file just before the quiet helper", beforeHelper >= 0 && beforeHelper < helper);
        assertTrue("Must re-check the same file just before the installer URI", beforeInstaller >= 0 && beforeInstaller < installer);
        assertTrue(beforeHelper != firstVerify);
    }

    @Test
    public void checkActivityReportOmitsRawDetail() throws Exception {
        String src = new String(Files.readAllBytes(repoFile("app/src/main/java/app/maya/CheckActivity.java").toPath()),
                StandardCharsets.UTF_8);
        int report = src.indexOf("private String report()");
        assertTrue(report > 0);
        int end = src.indexOf("private void reportByEmail", report);
        assertTrue(end > report);
        String method = src.substring(report, end);
        assertFalse("report() must not append Result.detail", method.contains("r.detail"));
        assertTrue(method.contains("reportLine(r.check, r.outcome, r.category, r.number)"));
        assertTrue(method.contains("reportText("));
        assertTrue("reportText sanitizes the header and lines not made by reportLine",
                src.contains("ReportSanitizer.clean(header)")
                        && src.contains("own ? line : ReportSanitizer.clean(line)"));
    }
}
