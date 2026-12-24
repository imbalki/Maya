package app.maya;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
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
        write(new File(alpine, "root/.android/adbkey"), "SECRET-KEY");
        write(new File(alpine, "root/.android/adbkey.pub"), "PUBLIC");

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        File privateBin = new File(new File(adb, "bin"), "adb");
        File privateKey = new File(new File(adb, ".android"), "adbkey");
        assertTrue(Linux.adbReady(adb));
        assertEquals("adb-bin", read(privateBin));
        assertEquals("SECRET-KEY", read(privateKey));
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
        write(new File(new File(adb, ".android"), "adbkey"), "PRIVATE-KEY");
        write(new File(alpine, "usr/bin/adb"), "old-alpine-adb");
        write(new File(alpine, "root/.android/adbkey"), "OLD-ALPINE-KEY");

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        assertEquals("PRIVATE-KEY", read(new File(new File(adb, ".android"), "adbkey")));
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
        write(new File(alpine, "root/.android/adbkey"), "SECRET-KEY");
        write(dest, "SEC"); // leftover from a crash mid-copy; not trusted because it exists

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        assertEquals("SECRET-KEY", read(dest));
        assertFalse(new File(alpine, "root/.android/adbkey").exists());
        assertFalse(new File(dest.getParent(), "adbkey.tmp").exists());
    }

    @Test
    public void leftoverTempIsNotTrusted() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        File dest = new File(new File(adb, ".android"), "adbkey");
        write(new File(alpine, "root/.android/adbkey"), "SECRET-KEY");
        write(new File(dest.getParent(), "adbkey.tmp"), "SEC");

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        assertEquals("SECRET-KEY", read(dest));
        assertFalse(new File(dest.getParent(), "adbkey.tmp").exists());
        assertFalse(new File(alpine, "root/.android/adbkey").exists());
    }

    @Test
    public void bothPresentKeepsTheWorkingKeyAndRemovesAlpine() throws Exception {
        File files = tmp.getRoot();
        File alpine = new File(files, "linux/alpine");
        File adb = Linux.adbHome(files);
        File dest = new File(new File(adb, ".android"), "adbkey");
        write(dest, "WORKING-KEY");
        write(new File(alpine, "root/.android/adbkey"), "OLD-ALPINE-KEY");

        assertEquals(null, Linux.isolateAdb(alpine, adb));

        assertEquals("WORKING-KEY", read(dest));
        assertFalse(new File(alpine, "root/.android/adbkey").exists());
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
}
