package app.maya;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * S1 review blocker 1: the paired adb key and program live outside Alpine, so Linux tools cannot run
 * {@code adb shell} on this phone. phoneShell is the only way in.
 */
public class LinuxAdbTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void adbHomeIsOutsideAlpineSoAiLinuxCannotReadIt() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        alpine.mkdirs();
        File adb = Linux.adbHome(files);
        assertEquals(new File(files, "adb"), adb);
        String adbPath = adb.getCanonicalPath();
        String alpinePath = alpine.getCanonicalPath();
        assertFalse("private adb must not sit inside Alpine",
                adbPath.equals(alpinePath) || adbPath.startsWith(alpinePath + File.separator));
        assertFalse("private adb must not sit inside linux/",
                adbPath.startsWith(new File(files, "linux").getCanonicalPath() + File.separator));
    }

    @Test
    public void aiProotBindsDoNotMountAdbHome() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        alpine.mkdirs();
        adb.mkdirs();
        List<String> ai = Linux.prootBinds(alpine, null);
        assertFalse(Linux.bindMountsAdb(ai, adb));
        assertFalse(ai.toString().contains(Linux.ADB_MOUNT));
        assertFalse(ai.toString().contains(adb.getAbsolutePath()));
    }

    @Test
    public void backgroundProotBindsMountAdbHome() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        alpine.mkdirs();
        adb.mkdirs();
        List<String> bg = Linux.prootBinds(alpine, adb);
        assertTrue(Linux.bindMountsAdb(bg, adb));
        assertTrue(bg.contains(Linux.adbBind(adb)));
        // ordinary mounts stay
        assertTrue(bg.contains("/dev"));
        assertTrue(bg.contains("/proc"));
    }

    @Test
    public void isolateMovesKeyAndProgramOutOfAlpine() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        write(new File(alpine, "usr/bin/adb"), "adb-bin");
        String key = validKey();
        write(new File(alpine, "root/.android/adbkey"), key);
        write(new File(alpine, "root/.android/adbkey.pub"), "PUBLIC");

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        File privateBin = new File(new File(adb, "bin"), "adb");
        File privateKey = new File(new File(adb, ".android"), "adbkey");
        assertTrue(Linux.adbReady(adb));
        assertEquals("adb-bin", read(privateBin));
        assertEquals(key, read(privateKey));
        assertEquals("PUBLIC", read(new File(new File(adb, ".android"), "adbkey.pub")));
        assertFalse("Alpine must not keep adb", new File(alpine, "usr/bin/adb").exists());
        assertFalse("Alpine must not keep the pairing key",
                new File(alpine, "root/.android/adbkey").exists());
        assertFalse(new File(alpine, "root/.android/adbkey.pub").exists());
    }

    @Test
    public void alreadyPairedPhoneMigratesLeftoverAlpineKeysWithoutReplacingPrivateOnes() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        write(new File(new File(adb, "bin"), "adb"), "private-adb");
        String privateKey = validKey();
        write(new File(new File(adb, ".android"), "adbkey"), privateKey);
        write(new File(alpine, "usr/bin/adb"), "old-alpine-adb");
        write(new File(alpine, "root/.android/adbkey"), validKey());

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        assertEquals(privateKey, read(new File(new File(adb, ".android"), "adbkey")));
        assertEquals("private-adb", read(new File(new File(adb, "bin"), "adb")));
        assertFalse(new File(alpine, "usr/bin/adb").exists());
        assertFalse(new File(alpine, "root/.android/adbkey").exists());
    }

    @Test
    public void interruptedCopyFinishesFromTheSource() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        File dest = new File(new File(adb, ".android"), "adbkey");
        String key = validKey();
        write(new File(alpine, "root/.android/adbkey"), key);
        write(dest, key.substring(0, Math.min(12, key.length()))); // leftover from a crash mid-copy; not trusted because it exists

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        assertEquals(key, read(dest));
        assertFalse(new File(alpine, "root/.android/adbkey").exists());
        assertFalse(new File(dest.getParent(), "adbkey.tmp").exists());
    }

    @Test
    public void leftoverTempIsNotTrusted() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        File dest = new File(new File(adb, ".android"), "adbkey");
        String key = validKey();
        write(new File(alpine, "root/.android/adbkey"), key);
        write(new File(dest.getParent(), "adbkey.tmp"), "SEC");

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        assertEquals(key, read(dest));
        assertFalse(new File(dest.getParent(), "adbkey.tmp").exists());
        assertFalse(new File(alpine, "root/.android/adbkey").exists());
    }

    @Test
    public void bothPresentMovesAlpineAsideAndKeepsAValidPrivateKey() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        File dest = new File(new File(adb, ".android"), "adbkey");
        String privateKey = validKey();
        String alpineKey = validKey();
        write(dest, privateKey);
        write(new File(alpine, "root/.android/adbkey"), alpineKey);

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        assertEquals(privateKey, read(dest));
        assertFalse("Alpine must not keep the pairing key",
                new File(alpine, "root/.android/adbkey").exists());
        File aside = new File(dest.getParent(), "adbkey.moved");
        assertTrue("the Alpine key must be kept aside, not thrown away", aside.isFile());
        assertEquals(alpineKey, read(aside));
    }

    @Test
    public void bothPresentInvalidPrivateUsesTheMovedAlpineKey() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        File dest = new File(new File(adb, ".android"), "adbkey");
        write(dest, "WORKING-KEY");
        String alpineKey = validKey();
        write(new File(alpine, "root/.android/adbkey"), alpineKey);

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        assertEquals(alpineKey, read(dest));
        assertFalse(new File(alpine, "root/.android/adbkey").exists());
        File stale = new File(dest.getParent(), "adbkey.stale");
        assertTrue("the invalid private file must be kept, not thrown away", stale.isFile());
        assertEquals("WORKING-KEY", read(stale));
    }

    @Test
    public void deleteRefusedKeepsTheWorkingKeyAndFailsClosed() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        File srcDir = new File(alpine, "root/.android");
        File src = new File(srcDir, "adbkey");
        File dest = new File(new File(adb, ".android"), "adbkey");
        write(src, "SECRET-KEY");
        write(dest, "SECRET-KEY");
        assertTrue(srcDir.setWritable(false));
        try {
            assertEquals(Linux.KEY_UNSAFE, Linux.isolateAdb(alpine, adb));
            assertEquals("SECRET-KEY", read(dest));
            assertTrue("Alpine key must stay when it cannot be deleted", src.isFile());
        } finally {
            srcDir.setWritable(true);
        }
    }

    @Test
    public void unsafeMoveSaysOnePlainSentenceAndNeverTheKey() {
        assertEquals("Could not move the pairing key safely, so pair the phone again.", Linux.KEY_UNSAFE);
        assertFalse(Linux.KEY_UNSAFE.contains("\n"));
        assertEquals(-1, Linux.KEY_UNSAFE.indexOf("BEGIN"));
        assertEquals(-1, Linux.KEY_UNSAFE.toLowerCase().indexOf("adbkey"));
        assertEquals("Restart the phone: Maya's old pairing server is still running.", Linux.ADB_STILL_RUNNING);
        assertFalse(Linux.ADB_STILL_RUNNING.contains("\n"));
        assertEquals(-1, Linux.ADB_STILL_RUNNING.toLowerCase().indexOf("adbkey"));
        assertEquals("Maya could not tell whether the old pairing server is still running. Open Maya again in a moment.",
                Linux.ADB_UNREADABLE);
        assertFalse(Linux.ADB_UNREADABLE.toLowerCase().contains("restart the phone"));
        assertEquals(-1, Linux.ADB_UNREADABLE.toLowerCase().indexOf("adbkey"));
        assertEquals("Pair the phone again: Maya could not find a working pairing key.", Linux.PAIR_AGAIN);
    }

    @Test
    public void onlyMayaUserAdbIsOurs() {
        assertTrue(Linux.isMayaAdbProcess(1000, 1000, "adb"));
        assertTrue(Linux.isMayaAdbProcess(1000, 1000, "/maya-adb/bin/adb"));
        assertTrue(Linux.isMayaAdbProcess(1000, 1000, "adb fork-server server"));
        assertFalse("another app's adb is not ours", Linux.isMayaAdbProcess(1000, 2000, "adb"));
        assertFalse(Linux.isMayaAdbProcess(1000, 1000, "chrome"));
        assertFalse(Linux.isMayaAdbProcess(1000, 1000, ""));
    }

    @Test
    public void missingProcMeansNoMayaAdbToStop() throws Exception {
        File proc = tmp.newFolder("empty-proc");
        assertTrue(Linux.findMayaAdb(1000, proc).isEmpty());
        assertEquals(null, Linux.stopMayaAdb(1000, proc));
    }

    @Test
    public void afterUpdateStopsMayaAdbNotARemovedLeftoverMethod() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/Background.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/Background.java");
        String src = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        assertFalse("the leftover method was removed; afterUpdate must call stopMayaAdb",
                src.contains("stopLeftoverAdbServer"));
        assertTrue(src.contains("stopMayaAdb()"));
        assertTrue("afterUpdate must show the same sentence to the person", src.contains("tellAdb"));
    }

    @Test
    public void clearAdbKeysDropsThePairingAndLeavesTheProgram() throws Exception {
        File files = tmp.getRoot();
        File adb = Linux.adbHome(files);
        write(new File(new File(adb, "bin"), "adb"), "adb-bin");
        write(new File(new File(adb, ".android"), "adbkey"), "SECRET");
        write(new File(new File(adb, ".android"), "adbkey.pub"), "PUBLIC");

        Linux.clearAdbKeys(adb);

        assertTrue(Linux.adbReady(adb));
        assertFalse(new File(new File(adb, ".android"), "adbkey").exists());
        assertFalse(new File(new File(adb, ".android"), "adbkey.pub").exists());
    }

    @Test
    public void ordinaryLinuxBindsStayWhenAdbIsAbsent() {
        File alpine = new File(tmp.getRoot(), "linux/alpine");
        alpine.mkdirs();
        List<String> binds = Linux.prootBinds(alpine, null);
        assertEquals(Arrays.asList(
                "-b", "/dev", "-b", "/proc", "-b", "/sys",
                "-b", alpine.getAbsolutePath() + "/etc/maya/asound-cards:/proc/asound/cards"),
                binds.subList(0, 8));
    }

    private static void write(File f, String s) throws Exception {
        f.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(s.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String read(File f) throws Exception {
        byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
        return new String(b, StandardCharsets.UTF_8);
    }

    @Test
    public void markerWordsAreNotAValidKey() throws Exception {
        File fake = tmp.newFile("fake.pem");
        StringBuilder b = new StringBuilder("-----BEGIN PRIVATE KEY-----\n");
        while (b.length() < 280) b.append("PRIVATE\n");
        b.append("-----END PRIVATE KEY-----\n");
        write(fake, b.toString());
        assertFalse(Linux.completeValidKey(fake));
        File shortFile = tmp.newFile("short.bin");
        write(shortFile, "x");
        assertFalse(Linux.completeValidKey(shortFile));
        File real = tmp.newFile("real.pem");
        write(real, validKey());
        assertTrue(Linux.completeValidKey(real));
    }

    @Test
    public void neitherValidKeyAsksToPairAgainAndLeavesAlpineEmpty() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        File dest = new File(new File(adb, ".android"), "adbkey");
        write(dest, "WORKING-KEY");
        write(new File(alpine, "root/.android/adbkey"), "ALPINE-JUNK");
        assertEquals(Linux.PAIR_AGAIN, Linux.isolateAdb(alpine, adb));
        assertFalse(new File(alpine, "root/.android/adbkey").exists());
    }

    @Test
    public void retryAfterMidFailureFindsTheMovedCopy() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        File dest = new File(new File(adb, ".android"), "adbkey");
        dest.getParentFile().mkdirs();
        String key = validKey();
        write(new File(dest.getParent(), "adbkey.moved"), key);
        write(dest, "WORKING-KEY");
        assertEquals(null, Linux.isolateAdb(alpine, adb));
        assertEquals(key, read(dest));
        assertTrue(Linux.completeValidKey(dest));
    }

    @Test
    public void lookMayaAdbHasThreeAnswers() throws Exception {
        File empty = tmp.newFolder("empty-proc");
        assertEquals(Linux.AdbLook.NONE, Linux.lookMayaAdb(1000, empty));
        File notDir = tmp.newFile("not-a-proc");
        assertEquals(Linux.AdbLook.UNKNOWN, Linux.lookMayaAdb(1000, notDir));
        assertEquals(Linux.ADB_UNREADABLE, Linux.stopMayaAdb(1000, notDir));

        File proc = tmp.newFolder("proc");
        File other = new File(proc, "22");
        other.mkdirs();
        write(new File(other, "status"), "Name:\tadb\nUid:\t2000\t2000\t2000\t2000\n");
        write(new File(other, "cmdline"), "adb");
        assertEquals(Linux.AdbLook.NONE, Linux.lookMayaAdb(1000, proc));

        File ours = new File(proc, "33");
        ours.mkdirs();
        write(new File(ours, "status"), "Name:\tadb\nUid:\t1000\t1000\t1000\t1000\n");
        write(new File(ours, "cmdline"), "adb fork-server server");
        assertEquals(Linux.AdbLook.FOUND, Linux.lookMayaAdb(1000, proc));

        File unread = tmp.newFolder("unread-proc");
        File live = new File(unread, "44");
        live.mkdirs();
        write(new File(live, "cmdline"), "adb");
        assertEquals(Linux.AdbLook.UNKNOWN, Linux.lookMayaAdb(1000, unread));
    }

    @Test
    public void vanishedProcessDuringLookIsGone() throws Exception {
        File proc = tmp.newFolder("gone-proc");
        File pid = new File(proc, "55");
        pid.mkdirs();
        write(new File(pid, "status"), "Name:\tadb\nUid:\t1000\t1000\t1000\t1000\n");
        write(new File(pid, "cmdline"), "adb");
        deleteTree(pid);
        assertEquals(Linux.AdbLook.NONE, Linux.lookMayaAdb(1000, proc));
        assertEquals(null, Linux.stopMayaAdb(1000, proc));
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static String validKey() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(1024);
        KeyPair pair = g.generateKeyPair();
        String b64 = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(pair.getPrivate().getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + b64 + "\n-----END PRIVATE KEY-----\n";
    }
}
