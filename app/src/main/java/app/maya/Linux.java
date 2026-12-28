package app.maya;

import android.content.Context;
import android.system.Os;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

/**
 * Maya's built-in Linux: an Alpine root filesystem in the app's storage, run through proot.
 * proot and its loader ship inside the APK as native libraries (lib*.so), because Android only lets
 * apps targeting SDK 29+ execute files from the APK's library folder, not from their own storage.
 */
final class Linux {
    /** After the server's address (see Mirrors.alpine): the same file on Alpine's own servers and on every mirror. */
    static final String ALPINE_PATH = "/v3.24/releases/aarch64/alpine-minirootfs-3.24.2-aarch64.tar.gz";
    /** The DNS servers Maya's Linux asks unless a mirror is chosen (resolv.conf). */
    static final String DNS = "nameserver 8.8.8.8\nnameserver 1.1.1.1\n";
    static final String ALPINE_SHA256 = "9bf70a7f18ea44094cbb5f70c58f9af129c8214745743db0e68e5502cc2ce773";

    private Linux() {
    }

    static File root(Context c) {
        return new File(c.getFilesDir(), "linux/alpine");
    }

    /**
     * Installed unless its marker is known to be missing: a marker that can't be looked at (a read error, storage
     * under pressure) is not a missing one, and "not installed" offers Install over a Linux that is there (issue #179).
     */
    static boolean installed(Context c) {
        return !java.nio.file.Files.notExists(new File(root(c), "etc/alpine-release").toPath());
    }

    /** Optional progress callback for resumable downloads (EarlyDownload). */
    interface Progress {
        void onProgress(long readBytes, long totalBytes);
    }

    /** Downloads, verifies and unpacks Alpine. Safe to call again; it starts over if a previous try didn't finish. */
    static synchronized void install(Context c) throws IOException {
        installResumable(c, null);
    }

    /** Overall deadline for a single Alpine tarball download (10 minutes) so a trickling peer cannot stall installs. */
    static final long MAX_DOWNLOAD_MS = 10 * 60_000L;
    /** Hard limit on HTTP 416 retries (non-recursive loop). */
    static final int MAX_416_RETRIES = 2;
    /** Poll interval while waiting for a cancellable process so pause/cancel reacts promptly. */
    static final long CANCEL_POLL_MS = 250L;

    /** Optional cancellation hook checked during downloads and cancellable exec calls. */
    interface CancelCheck {
        boolean cancelled();
    }

    /** Clock abstraction for JVM unit tests. */
    interface Clock {
        long nowMs();
    }

    /** Minimal process facade so cancellation races can be unit-tested on the JVM without spawning real processes. */
    interface ProcessLike {
        boolean waitFor(long timeoutMs) throws InterruptedException;
        void kill();
    }

    /**
     * Atomically tracks a running cancellable process together with a cancellation latch so a
     * Wi-Fi drop or cancel occurring right after {@code start()} kills the process immediately
     * instead of missing a null holder.
     */
    static final class ProcessHolder {
        private final Object lock = new Object();
        private final java.util.function.Consumer<Object> killer;
        private boolean cancelled;
        private Object process;

        ProcessHolder() {
            this(o -> {
                if (o instanceof Process) killTree((Process) o);
                else if (o instanceof ProcessLike) ((ProcessLike) o).kill();
            });
        }

        ProcessHolder(java.util.function.Consumer<Object> killer) {
            this.killer = killer == null ? o -> { } : killer;
        }

        /** Clears any prior cancellation before starting a fresh attempt. */
        void reset() {
            synchronized (lock) {
                cancelled = false;
                process = null;
            }
        }

        /**
         * Atomically publishes {@code p} if not cancelled; otherwise leaves holder empty and kills
         * {@code p} immediately. Returns {@code true} only when {@code p} was published.
         */
        boolean publishOrKill(Object p) {
            if (p == null) return false;
            boolean killNow;
            synchronized (lock) {
                if (cancelled) {
                    process = null;
                    killNow = true;
                } else {
                    process = p;
                    killNow = false;
                }
            }
            if (killNow) {
                killer.accept(p);
                return false;
            }
            return true;
        }

        /** Clears {@code p} only if it is still the active process. */
        void clear(Object p) {
            synchronized (lock) {
                if (process == p) process = null;
            }
        }

        void set(Process p) {
            if (p == null) {
                synchronized (lock) {
                    process = null;
                }
            } else {
                publishOrKill(p);
            }
        }

        /** Atomically marks cancelled and kills any currently published process. */
        void cancelAndKill() {
            Object toKill;
            synchronized (lock) {
                cancelled = true;
                toKill = process;
                process = null;
            }
            if (toKill != null) killer.accept(toKill);
        }

        void kill() {
            cancelAndKill();
        }

        boolean isCancelled() {
            synchronized (lock) {
                return cancelled;
            }
        }
    }

    /**
     * Same as {@link #install(Context)} but downloads to a {@code .part} file using HTTP Range
     * so an interrupted download carries on where it stopped, and reports progress if provided.
     */
    static synchronized void installResumable(Context c, Progress progress) throws IOException {
        installResumable(c, progress, null, null);
    }

    /**
     * Same as {@link #installResumable(Context, Progress)} but binds the HTTP download to {@code boundNet}
     * (when non-null, e.g. Wi-Fi only) and aborts cleanly if {@code cancel} reports true.
     */
    static synchronized void installResumable(Context c, Progress progress,
                                              android.net.Network boundNet,
                                              CancelCheck cancel) throws IOException {
        if (installed(c)) return;
        File root = root(c); // (what is there stays until the new one is unpacked: a failed download loses nothing)
        File tgz = new File(c.getCacheDir(), "alpine.tar.gz");
        File part = new File(c.getCacheDir(), "alpine.tar.gz.part");
        downloadResumable(Mirrors.alpine(c) + ALPINE_PATH, part, tgz, progress, boundNet, cancel);
        String sum = sha256(tgz);
        if (!ALPINE_SHA256.equals(sum)) {
            tgz.delete();
            throw new IOException(c.getString(R.string.linux_download_corrupt, sum));
        }
        File staging = new File(root.getParentFile(), "alpine.partial");
        // (a try that stopped after the home folder moved, see below: it goes back before the rest is cleared)
        File moved = new File(staging, "root"), back = new File(root, "root");
        if (!java.nio.file.Files.notExists(moved.toPath())) { // (there, or not known to be gone: nothing is cleared blind)
            String[] left = moved.list(), there = back.list();
            if (left == null || there == null && !java.nio.file.Files.notExists(back.toPath()))
                throw new IOException(c.getString(R.string.linux_move_failed));
            if (left.length > 0 && there != null && there.length > 0) {
                // two homes (something wrote a new one meanwhile): the earlier one is kept aside, next to the Linux
                if (!moved.renameTo(new File(root.getParentFile(), "alpine.home-kept-" + System.currentTimeMillis())))
                    throw new IOException(c.getString(R.string.linux_move_failed));
            } else if (left.length > 0 && (!(back.delete() || !back.exists())
                    || !(root.isDirectory() || root.mkdirs()) || !moved.renameTo(back))) {
                throw new IOException(c.getString(R.string.linux_move_failed));
            }
        }
        deleteTree(staging);
        staging.mkdirs();
        try (InputStream in = new GZIPInputStream(new BufferedInputStream(new FileInputStream(tgz)))) {
            untar(in, staging);
        }
        write(new File(staging, "etc/resolv.conf"), DNS);
        write(new File(staging, "etc/hosts"), "127.0.0.1 localhost\n::1 localhost\n");
        new File(staging, "root").mkdirs();
        new File(staging, "tmp").mkdirs();
        tgz.delete();
        // The home folder of a Linux that was there moves into the new one: the agents' sign-ins, their settings and
        // conversations, AGENTS.md. Only the system files around it are replaced (issue #179).
        File home = new File(root, "root"), fresh = new File(staging, "root");
        if (!java.nio.file.Files.notExists(home.toPath()) && !(fresh.delete() && home.renameTo(fresh)))
            throw new IOException(c.getString(R.string.linux_move_failed)); // (moved whole, also when it can't be listed)
        deleteTree(root);
        if (!staging.renameTo(root)) throw new IOException(c.getString(R.string.linux_move_failed));
    }

    /**
     * Maya's private adb (the program and the pairing keys). Sibling of {@code linux/}, never inside Alpine, so the
     * AI's Linux cannot read it unless this directory is bind-mounted. Only Background's adb exec bind-mounts it.
     */
    static final String ADB_MOUNT = "/maya-adb";

    /** Where Maya keeps adb and its keys, outside the Alpine root the AI can see. */
    static File adbHome(Context c) {
        return adbHome(c.getFilesDir());
    }

    static File adbHome(File filesDir) {
        return new File(filesDir, "adb");
    }

    static String adbBind(File adbHome) {
        return adbHome.getAbsolutePath() + ":" + ADB_MOUNT;
    }

    /** True when Maya's private adb binary is in place (pairing can use it). */
    static boolean adbReady(File adbHome) {
        return new File(new File(adbHome, "bin"), "adb").isFile();
    }

    static boolean adbReady(Context c) {
        return adbReady(adbHome(c));
    }

    /** One plain sentence when the pairing key cannot be moved out of Alpine. Never includes the key. */
    static final String KEY_UNSAFE = "Could not move the pairing key safely, so pair the phone again.";
    /** No complete valid pairing key: Maya asks to pair again. Never includes the key. */
    static final String PAIR_AGAIN = "Pair the phone again: Maya could not find a working pairing key.";

    /**
     * Move Alpine's adb binary and {@code /root/.android} keys into {@link #adbHome}, then delete them from Alpine.
     * Copy goes to a sibling temp file, is flushed and compared, then renamed; the source is deleted only after that
     * and must be gone. A leftover destination is compared, never trusted because it exists. Null on success.
     */
    static String isolateAdb(Context c) {
        return isolateAdb(root(c), adbHome(c));
    }

    static String isolateAdb(File alpineRoot, File adbHome) {
        try {
            File binDir = new File(adbHome, "bin"), androidDir = new File(adbHome, ".android");
            if (!binDir.mkdirs() && !binDir.isDirectory()) return KEY_UNSAFE;
            if (!androidDir.mkdirs() && !androidDir.isDirectory()) return KEY_UNSAFE;
            File destAdb = new File(binDir, "adb");
            String err = moveChecked(new File(alpineRoot, "usr/bin/adb"), destAdb, 0755);
            if (err != null) return err;
            err = moveChecked(new File(alpineRoot, "usr/local/bin/adb"), destAdb, 0755);
            if (err != null) return err;
            File srcAndroid = new File(alpineRoot, "root/.android");
            err = moveChecked(new File(srcAndroid, "adbkey"), new File(androidDir, "adbkey"), 0600);
            if (err != null) return err;
            return moveChecked(new File(srcAndroid, "adbkey.pub"), new File(androidDir, "adbkey.pub"), 0644);
        } catch (Exception e) {
            return KEY_UNSAFE;
        }
    }

    /** Forget the pairing keys. The adb program stays for the next pair. */
    static void clearAdbKeys(Context c) {
        clearAdbKeys(adbHome(c));
    }

    static void clearAdbKeys(File adbHome) {
        File dir = new File(adbHome, ".android");
        new File(dir, "adbkey").delete();
        new File(dir, "adbkey.pub").delete();
    }

    /**
     * Copy {@code src} to {@code dest} through a flushed temp file, or keep an already-complete dest. When dest
     * already holds a different file, the Alpine source is moved aside under another name in the same private
     * folder (checked the same way) and only then deleted there. Nothing is thrown away. Exactly one valid key
     * is used; both valid keeps the private dest; none means pair again. A retry with no source still finds a
     * kept {@code .moved} copy.
     */
    static String moveChecked(File src, File dest, int mode) {
        if (src == null || !src.isFile()) return recoverKeptKey(dest, mode);
        try {
            if (dest.isFile() && sameBytes(src, dest)) return deleteSource(src);
            if (dest.isFile() && dest.length() > 0 && !prefixOf(dest, src)) {
                return moveAsideDifferent(src, dest, mode);
            }
            String err = copyChecked(src, dest, mode);
            if (err != null) return err;
            err = deleteSource(src);
            if (err != null) return err;
            if (dest.getName().equals("adbkey") && !completeValidKey(dest)) return PAIR_AGAIN;
            return null;
        } catch (Exception e) {
            return KEY_UNSAFE;
        }
    }

    /**
     * Dest already holds a different file. Copy Alpine {@code src} to a sibling {@code .moved} name, then
     * delete {@code src}. Exactly one valid key is used. Both valid: keep the private dest. None valid:
     * pair again. Alpine no longer holds the key.
     */
    private static String moveAsideDifferent(File src, File dest, int mode) throws IOException {
        File parent = dest.getParentFile();
        File aside = uniqueSibling(parent, dest.getName() + ".moved");
        String err = copyChecked(src, aside, mode);
        if (err != null) return err;
        err = deleteSource(src);
        if (err != null) return err;
        boolean keyFile = dest.getName().equals("adbkey");
        if (!keyFile) return null;
        boolean destOk = completeValidKey(dest);
        boolean asideOk = completeValidKey(aside);
        if (destOk) return null;
        if (asideOk) {
            File stale = uniqueSibling(parent, dest.getName() + ".stale");
            if (dest.exists() && !dest.renameTo(stale) && dest.exists()) return KEY_UNSAFE;
            if (!aside.renameTo(dest) || !dest.isFile()) return KEY_UNSAFE;
            chmod(dest, mode);
            return null;
        }
        return PAIR_AGAIN;
    }

    /** Retry after a mid-move: src is gone, dest or {@code .moved} still holds the kept copy. */
    static String recoverKeptKey(File dest, int mode) {
        if (dest == null || !dest.getName().equals("adbkey")) return null;
        File parent = dest.getParentFile();
        File moved = parent == null ? null : new File(parent, dest.getName() + ".moved");
        boolean destOk = completeValidKey(dest);
        boolean movedOk = moved != null && completeValidKey(moved);
        if (destOk) return null;
        if (movedOk) {
            try {
                File stale = uniqueSibling(parent, dest.getName() + ".stale");
                if (dest.exists() && !dest.renameTo(stale) && dest.exists()) return KEY_UNSAFE;
                if (!moved.renameTo(dest) || !completeValidKey(dest)) return KEY_UNSAFE;
                chmod(dest, mode);
                return null;
            } catch (Exception e) {
                return KEY_UNSAFE;
            }
        }
        if (dest.isFile() || (moved != null && moved.isFile())) return PAIR_AGAIN;
        return null;
    }

    private static File uniqueSibling(File parent, String name) {
        File f = new File(parent, name);
        if (!f.exists()) return f;
        return new File(parent, name + "-" + System.nanoTime());
    }

    /** Copy {@code src} onto {@code dest} through a flushed temp file. Does not delete {@code src}. */
    static String copyChecked(File src, File dest, int mode) {
        try {
            File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
            if (tmp.exists() && !tmp.delete() && tmp.exists()) return KEY_UNSAFE;
            copyFlushed(src, tmp);
            if (!sameBytes(src, tmp)) {
                tmp.delete();
                return KEY_UNSAFE;
            }
            chmod(tmp, mode);
            if (dest.exists() && !dest.delete() && dest.exists()) {
                tmp.delete();
                return KEY_UNSAFE;
            }
            if (!tmp.renameTo(dest)) {
                tmp.delete();
                return KEY_UNSAFE;
            }
            if (!dest.isFile() || !sameBytes(src, dest)) return KEY_UNSAFE;
            chmod(dest, mode);
            return null;
        } catch (Exception e) {
            return KEY_UNSAFE;
        }
    }

    /** True only when the file parses as the private-key format adb writes (PEM / PKCS#8 / RSA). */
    static boolean completeValidKey(File f) {
        if (f == null || !f.isFile()) return false;
        try {
            return parseAdbPrivateKey(java.nio.file.Files.readAllBytes(f.toPath())) != null;
        } catch (Exception e) {
            return false;
        }
    }

    static PrivateKey parseAdbPrivateKey(byte[] raw) {
        if (raw == null || raw.length == 0) return null;
        byte[] der = pemToPkcs8(raw);
        if (der == null) der = raw;
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] pemToPkcs8(byte[] raw) {
        String s = new String(raw, StandardCharsets.US_ASCII);
        int start = indexOfPem(s, "-----BEGIN PRIVATE KEY-----");
        int end = indexOfPem(s, "-----END PRIVATE KEY-----");
        boolean rsa = false;
        if (start < 0 || end < 0 || end <= start) {
            start = indexOfPem(s, "-----BEGIN RSA PRIVATE KEY-----");
            end = indexOfPem(s, "-----END RSA PRIVATE KEY-----");
            rsa = true;
        }
        if (start < 0 || end < 0 || end <= start) return null;
        int headerEnd = s.indexOf('\n', start);
        if (headerEnd < 0 || headerEnd > end) headerEnd = start;
        String b64 = s.substring(headerEnd, end).replaceAll("\\s+", "");
        if (b64.isEmpty()) return null;
        byte[] der;
        try {
            der = Base64.getDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            return null;
        }
        return rsa ? wrapPkcs1(der) : der;
    }

    private static int indexOfPem(String s, String marker) {
        return s.indexOf(marker);
    }

    /** PKCS#1 RSA body wrapped as PKCS#8 so {@link KeyFactory} can parse it. */
    private static byte[] wrapPkcs1(byte[] pkcs1) {
        if (pkcs1 == null || pkcs1.length == 0) return null;
        byte[] alg = {0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x01,
                0x05, 0x00};
        byte[] octet = derOctet(pkcs1);
        byte[] version = {0x02, 0x01, 0x00};
        byte[] body = new byte[version.length + alg.length + octet.length];
        System.arraycopy(version, 0, body, 0, version.length);
        System.arraycopy(alg, 0, body, version.length, alg.length);
        System.arraycopy(octet, 0, body, version.length + alg.length, octet.length);
        return derSeq(body);
    }

    private static byte[] derOctet(byte[] v) {
        byte[] len = derLen(v.length);
        byte[] out = new byte[1 + len.length + v.length];
        out[0] = 0x04;
        System.arraycopy(len, 0, out, 1, len.length);
        System.arraycopy(v, 0, out, 1 + len.length, v.length);
        return out;
    }

    private static byte[] derSeq(byte[] v) {
        byte[] len = derLen(v.length);
        byte[] out = new byte[1 + len.length + v.length];
        out[0] = 0x30;
        System.arraycopy(len, 0, out, 1, len.length);
        System.arraycopy(v, 0, out, 1 + len.length, v.length);
        return out;
    }

    private static byte[] derLen(int n) {
        if (n < 128) return new byte[]{(byte) n};
        if (n < 256) return new byte[]{(byte) 0x81, (byte) n};
        return new byte[]{(byte) 0x82, (byte) (n >> 8), (byte) n};
    }

    private static String deleteSource(File src) {
        src.delete();
        return src.isFile() ? KEY_UNSAFE : null;
    }

    private static void copyFlushed(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.mkdirs() && !parent.isDirectory()) throw new IOException();
        try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            out.getFD().sync();
        }
    }

    private static boolean sameBytes(File a, File b) throws IOException {
        if (a.length() != b.length()) return false;
        return Arrays.equals(java.nio.file.Files.readAllBytes(a.toPath()),
                java.nio.file.Files.readAllBytes(b.toPath()));
    }

    /** True when dest is a strict prefix of src: an interrupted copy, not a finished different key. */
    private static boolean prefixOf(File dest, File src) throws IOException {
        if (!dest.isFile() || dest.length() == 0 || dest.length() >= src.length()) return false;
        byte[] d = java.nio.file.Files.readAllBytes(dest.toPath());
        byte[] s = java.nio.file.Files.readAllBytes(src.toPath());
        for (int i = 0; i < d.length; i++) if (d[i] != s[i]) return false;
        return true;
    }

    /** One plain sentence when Maya's own leftover adb cannot be stopped. Never includes a key. */
    static final String ADB_STILL_RUNNING = "Restart the phone: Maya's old pairing server is still running.";
    /** Could not tell whether a leftover adb is still running. Restarting the phone would not help. */
    static final String ADB_UNREADABLE = "Maya could not tell whether the old pairing server is still running. Open Maya again in a moment.";

    enum AdbLook { FOUND, NONE, UNKNOWN }

    /**
     * Stop adb processes that belong to Maya's own user, then confirm they are gone. adb of another app
     * is not ours and is not stopped. Null when none remain; {@link #ADB_STILL_RUNNING} when ours cannot
     * be stopped; {@link #ADB_UNREADABLE} when the look could not tell.
     */
    static String stopMayaAdb() {
        return stopMayaAdb(android.os.Process.myUid(), new File("/proc"));
    }

    static String stopMayaAdb(int uid, File proc) {
        AdbLook look = lookMayaAdb(uid, proc);
        if (look == AdbLook.UNKNOWN) return ADB_UNREADABLE;
        if (look == AdbLook.NONE) return null;
        List<Integer> pids = findMayaAdb(uid, proc);
        for (int pid : pids) {
            try {
                android.os.Process.killProcess(pid);
            } catch (Exception ignored) {
            }
            try {
                Os.kill(pid, 9);
            } catch (Exception ignored) {
            }
        }
        AdbLook after = lookMayaAdb(uid, proc);
        if (after == AdbLook.UNKNOWN) return ADB_UNREADABLE;
        if (after == AdbLook.FOUND) return ADB_STILL_RUNNING;
        return null;
    }

    /**
     * Three answers: found, none, could not tell. A process that vanished during the look is gone.
     * One that still exists and belongs to Maya's user, or whose owner cannot be read, is unknown.
     * Another app's adb is ignored.
     */
    static AdbLook lookMayaAdb(int uid, File proc) {
        File[] dirs = proc == null ? null : proc.listFiles();
        if (dirs == null) return AdbLook.UNKNOWN;
        AdbLook found = AdbLook.NONE;
        for (File d : dirs) {
            if (!d.getName().matches("\\d+")) continue;
            if (!d.exists()) continue;
            int procUid = uidOf(new File(d, "status"));
            String cmd = cmdlineOf(new File(d, "cmdline"));
            if (!d.exists()) continue;
            if (procUid >= 0 && procUid != uid) continue;
            boolean adb = cmdLooksLikeAdb(cmd);
            if (procUid < 0) {
                if (adb || cmd == null || cmd.isEmpty()) return AdbLook.UNKNOWN;
                continue;
            }
            if (adb) found = AdbLook.FOUND;
            else if (cmd == null || cmd.isEmpty()) return AdbLook.UNKNOWN;
        }
        return found;
    }

    static boolean cmdLooksLikeAdb(String cmdline) {
        if (cmdline == null || cmdline.isEmpty()) return false;
        String c = cmdline.replace('\0', ' ').trim();
        if (c.equals("adb") || c.endsWith("/adb") || c.endsWith("\\adb")) return true;
        return c.contains("adb fork-server") || c.contains("fork-server server");
    }

    static List<Integer> findMayaAdb(int uid, File proc) {
        List<Integer> out = new ArrayList<>();
        File[] dirs = proc == null ? null : proc.listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.getName().matches("\\d+")) continue;
            int pid;
            try {
                pid = Integer.parseInt(d.getName());
            } catch (NumberFormatException e) {
                continue;
            }
            int procUid = uidOf(new File(d, "status"));
            String cmd = cmdlineOf(new File(d, "cmdline"));
            if (isMayaAdbProcess(uid, procUid, cmd)) out.add(pid);
        }
        return out;
    }

    static boolean isMayaAdbProcess(int ourUid, int procUid, String cmdline) {
        if (procUid != ourUid) return false;
        if (cmdline == null || cmdline.isEmpty()) return false;
        String c = cmdline.replace('\0', ' ').trim();
        if (c.equals("adb") || c.endsWith("/adb") || c.endsWith("\\adb")) return true;
        return c.contains("adb fork-server") || c.contains("fork-server server");
    }

    private static int uidOf(File status) {
        try {
            String s = new String(java.nio.file.Files.readAllBytes(status.toPath()), StandardCharsets.UTF_8);
            for (String line : s.split("\n")) {
                if (line.startsWith("Uid:")) {
                    String[] p = line.substring(4).trim().split("\\s+");
                    return Integer.parseInt(p[0]);
                }
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    private static String cmdlineOf(File cmdline) {
        try {
            return new String(java.nio.file.Files.readAllBytes(cmdline.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * proot {@code -b} mounts. {@code adbHomeOrNull} is bind-mounted only for Background's adb; the AI's Linux passes
     * null, so it cannot read the key or the program.
     */
    static List<String> prootBinds(File alpineRoot, File adbHomeOrNull) {
        List<String> a = new ArrayList<>(Arrays.asList(
                "-b", "/dev", "-b", "/proc", "-b", "/sys",
                "-b", alpineRoot.getAbsolutePath() + "/etc/maya/asound-cards:/proc/asound/cards"));
        if (new File("/system/fonts").isDirectory()) {
            a.addAll(Arrays.asList("-b", "/system/fonts:/usr/share/fonts/android"));
        }
        if (adbHomeOrNull != null) a.addAll(Arrays.asList("-b", adbBind(adbHomeOrNull)));
        return a;
    }

    static boolean bindMountsAdb(List<String> argv, File adbHome) {
        if (argv == null || adbHome == null) return false;
        String want = adbBind(adbHome);
        for (int i = 0; i < argv.size() - 1; i++) {
            if ("-b".equals(argv.get(i)) && want.equals(argv.get(i + 1))) return true;
        }
        return false;
    }

    /** The proot command line for running {@code cmd} inside Alpine (the AI's Linux: no private adb). */
    static List<String> command(Context c, String... cmd) {
        return command(c, false, cmd);
    }

    /**
     * The proot command line. {@code adbPrivate} bind-mounts {@link #adbHome} at {@link #ADB_MOUNT} and puts it on
     * PATH and HOME, so only Background can run the paired adb.
     */
    static List<String> command(Context c, boolean adbPrivate, String... cmd) {
        String err = isolateAdb(c);
        if (err != null) throw new IllegalStateException(err);
        if (!adbPrivate) {
            String stop = stopMayaAdb();
            if (stop != null) throw new IllegalStateException(stop);
        }
        String lib = c.getApplicationInfo().nativeLibraryDir;
        File alpine = root(c);
        List<String> a = new ArrayList<>(Arrays.asList(lib + "/libproot.so",
                "--kill-on-exit", "--link2symlink", "-0",
                "-r", alpine.getAbsolutePath()));
        a.addAll(prootBinds(alpine, adbPrivate ? adbHome(c) : null));
        a.addAll(Arrays.asList("-w", "/root"));
        String home = adbPrivate ? "HOME=" + ADB_MOUNT : "HOME=/root";
        String path = adbPrivate
                ? "PATH=" + ADB_MOUNT + "/bin:/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
                : "PATH=/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin";
        List<String> env = new ArrayList<>(Arrays.asList("/usr/bin/env", "-i", home, "LANG=C.UTF-8",
                "TERM=xterm-256color", "COLORTERM=truecolor", path));
        env.add("TZ=" + DateLine.tz(System.currentTimeMillis(), java.util.TimeZone.getDefault()));
        env.add("MAYA_NOW=" + DateLine.now()); // (maya-run adds it to each request's message)
        if (adbPrivate) env.add("ANDROID_ADB_HOME=" + ADB_MOUNT + "/.android");
        a.addAll(env);
        a.addAll(Arrays.asList(cmd));
        return a;
    }

    static ProcessBuilder builder(Context c, String... cmd) {
        return builder(c, false, cmd);
    }

    static ProcessBuilder builder(Context c, boolean adbPrivate, String... cmd) {
        String lib = c.getApplicationInfo().nativeLibraryDir;
        File tmp = new File(c.getCacheDir(), "proot");
        tmp.mkdirs();
        if (adbPrivate) {
            File home = adbHome(c);
            new File(home, "bin").mkdirs();
            new File(home, ".android").mkdirs();
        }
        ProcessBuilder pb = new ProcessBuilder(command(c, adbPrivate, cmd));
        pb.environment().put("PROOT_LOADER", lib + "/libproot-loader.so");
        pb.environment().put("PROOT_TMP_DIR", tmp.getAbsolutePath());
        pb.environment().put("LD_LIBRARY_PATH", lib);
        pb.redirectErrorStream(true);
        return pb;
    }

    /** Runs a shell command inside Alpine and returns its output (stdout and stderr), with the exit code. */
    /** Whether a command of this thread was cut off since watchCuts: out of time, or ended by a signal. */
    private static final ThreadLocal<Boolean> CUT = new ThreadLocal<>();

    static void watchCuts() {
        CUT.set(false);
    }

    static boolean cut() {
        return Boolean.TRUE.equals(CUT.get());
    }

    static String exec(Context c, String shell, int timeoutSec) throws Exception {
        return exec(c, false, shell, timeoutSec);
    }

    /**
     * Run a shell command with Maya's private adb visible. Callers that pair or start the helper use this; the AI's
     * Linux tools use {@link #exec} and cannot see the key.
     */
    static String execAdb(Context c, String shell, int timeoutSec) throws Exception {
        String err = isolateAdb(c);
        if (err != null) throw new IOException(err);
        return exec(c, true, shell, timeoutSec);
    }

    private static String exec(Context c, boolean adbPrivate, String shell, int timeoutSec) throws Exception {
        return execCancellable(c, adbPrivate, shell, timeoutSec, null, null);
    }

    /**
     * Pure-Java wait loop for cancellable processes: publishes and checks cancellation atomically,
     * and polls {@link ProcessLike#waitFor(long)} every {@code pollMs} so a pause/cancel kills the
     * process immediately instead of blocking for the full timeout.
     *
     * @return {@code true} if the process exited before timeout, {@code false} if timed out.
     */
    static boolean awaitCancellable(ProcessLike p, long timeoutMs, long pollMs,
                                    CancelCheck cancel, ProcessHolder holder, Clock clock)
            throws IOException, InterruptedException {
        boolean published = holder == null || holder.publishOrKill(p);
        if (!published || (cancel != null && cancel.cancelled())) {
            p.kill();
            if (holder != null) holder.clear(p);
            throw new IOException("Cancelled");
        }
        long step = Math.max(10L, pollMs);
        long deadline = clock.nowMs() + Math.max(0L, timeoutMs);
        try {
            while (true) {
                if ((cancel != null && cancel.cancelled()) || (holder != null && holder.isCancelled())) {
                    p.kill();
                    throw new IOException("Cancelled");
                }
                long remaining = deadline - clock.nowMs();
                if (remaining <= 0) {
                    p.kill();
                    return false;
                }
                long wait = Math.min(remaining, step);
                if (p.waitFor(wait)) {
                    if ((cancel != null && cancel.cancelled()) || (holder != null && holder.isCancelled())) {
                        throw new IOException("Cancelled");
                    }
                    return true;
                }
            }
        } finally {
            if (holder != null) holder.clear(p);
        }
    }

    /** Same as {@link #exec} but exposes the running process so callers can stop it immediately (e.g. Wi-Fi dropped). */
    static String execCancellable(Context c, String shell, int timeoutSec,
                                  CancelCheck cancel, ProcessHolder holder) throws Exception {
        return execCancellable(c, false, shell, timeoutSec, cancel, holder);
    }

    /** adbPrivate: only for Maya's own phone-command runs, which alone see the pairing key (see execAdb). */
    private static String execCancellable(Context c, boolean adbPrivate, String shell, int timeoutSec,
                                          CancelCheck cancel, ProcessHolder holder) throws Exception {
        if ((cancel != null && cancel.cancelled()) || (holder != null && holder.isCancelled())) {
            throw new IOException("Cancelled");
        }
        final Process p = builder(c, adbPrivate, "/bin/sh", "-c", shell).start();
        ProcessLike adapter = new ProcessLike() {
            @Override
            public boolean waitFor(long timeoutMs) throws InterruptedException {
                return p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            }

            @Override
            public void kill() {
                killTree(p);
            }
        };
        if (holder != null && !holder.publishOrKill(adapter)) {
            throw new IOException("Cancelled");
        }
        if (cancel != null && cancel.cancelled()) {
            adapter.kill();
            if (holder != null) holder.clear(adapter);
            throw new IOException("Cancelled");
        }
        p.getOutputStream().close();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    synchronized (out) {
                        if (out.size() < 200_000) out.write(buf, 0, n);
                    }
                }
            } catch (IOException ignored) {
            }
        });
        reader.start();
        boolean done;
        try {
            done = awaitCancellable(adapter, timeoutSec * 1000L, CANCEL_POLL_MS, cancel, holder,
                    System::currentTimeMillis);
        } catch (IOException cancelled) {
            killTree(p);
            reader.join(2000);
            throw cancelled;
        }
        if (CUT.get() != null && (!done || p.exitValue() > 128 && p.exitValue() < 160)) CUT.set(true);
        reader.join(2000);
        String text;
        synchronized (out) {
            text = new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
        return text + (done ? "\n[exit " + p.exitValue() + "]" : "\n[timed out after " + timeoutSec + "s]");
    }

    /**
     * Ends a command that ran out of time, with everything it started. Ending proot alone leaves the programs it ran
     * going: on a phone whose kernel hangs them, one kept a CPU core busy until Maya was force-stopped (issue #111),
     * and a package install left that way holds apk's lock (issue #107).
     */
    static void killTree(Process p) {
        java.util.List<Integer> below = new java.util.ArrayList<>();
        int root = -1;
        try {
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            root = f.getInt(p);
        } catch (Exception ignored) {
        }
        if (root > 0) { // who descends from it, read while they still hang together
            java.util.Map<Integer, Integer> parent = new java.util.HashMap<>();
            File[] procs = new File("/proc").listFiles();
            for (File d : procs == null ? new File[0] : procs) {
                if (!d.getName().matches("\\d+")) continue;
                try { // (only Maya's own processes can be read: the rest aren't ours to end anyway)
                    String stat = new String(java.nio.file.Files.readAllBytes(new File(d, "stat").toPath()), StandardCharsets.UTF_8);
                    String[] after = stat.substring(stat.lastIndexOf(')') + 1).trim().split(" ");
                    parent.put(Integer.parseInt(d.getName()), Integer.parseInt(after[1]));
                } catch (Exception ignored) {
                }
            }
            int me = android.os.Process.myPid();
            for (java.util.Map.Entry<Integer, Integer> e : parent.entrySet()) {
                int up = e.getValue();
                for (int hops = 0; up > 1 && hops < 64; hops++) {
                    if (up == root) {
                        if (e.getKey() != me) below.add(e.getKey());
                        break;
                    }
                    Integer next = parent.get(up);
                    if (next == null) break;
                    up = next;
                }
            }
        }
        p.destroyForcibly();
        for (int pid : below) {
            try {
                android.os.Process.killProcess(pid);
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * "apk " that waits up to that many seconds for another install in Maya's Linux to end. apk takes one install at
     * a time and otherwise fails at once with "Unable to lock database" (the background browser's Chromium, an agent's
     * tools or an agent's own apk add may be at it: issue #107). Keep the wait under the caller's own time limit.
     */
    static String apk(int waitSec) {
        return "apk --wait " + waitSec + " ";
    }

    /** apk's words when that wait ran out too, after a line that says what they mean. */
    static String lockNote(Context c, String out) {
        return out != null && out.contains("Unable to lock database")
                ? c.getString(R.string.linux_install_busy) + "\n" + out : out;
    }

    // ------------------------------------------------------------------ helpers

    /** Minimal HTTP response abstraction so resumable download loops can be tested on the JVM. */
    interface HttpResponse extends AutoCloseable {
        int code() throws IOException;
        long contentLength();
        InputStream stream() throws IOException;
        @Override
        void close();
    }

    /** Opens an HTTP GET with optional Range header and bounded connect/read timeouts. */
    interface HttpFetcher {
        HttpResponse open(String url, String rangeHeader, int connectTimeoutMs, int readTimeoutMs)
                throws IOException;
    }

    /** Partial-file storage abstraction for JVM tests. */
    interface PartialStore {
        long existingBytes();
        void reset();
        OutputStream open(boolean append) throws IOException;
    }

    /**
     * Non-recursive resumable download loop with a hard overall deadline ({@code maxTotalMs})
     * and bounded HTTP 416 retries ({@code max416Retries}).
     */
    static void downloadResumableLoop(String url, HttpFetcher fetcher, PartialStore store,
                                      Progress progress, CancelCheck cancel, Clock clock,
                                      long maxTotalMs, int max416Retries) throws IOException {
        long deadline = clock.nowMs() + Math.max(1L, maxTotalMs);
        int retries416 = 0;
        while (true) {
            if (cancel != null && cancel.cancelled()) {
                throw new IOException("Download paused for network change");
            }
            long remaining = deadline - clock.nowMs();
            if (remaining <= 0) {
                throw new IOException("Download timed out. Check your connection and try again.");
            }
            long existing = Math.max(0L, store.existingBytes());
            String range = EarlyDownload.resumeHeader(existing);
            int connectMs = (int) Math.min(20_000L, Math.max(1_000L, remaining));
            int readMs = (int) Math.min(60_000L, Math.max(1_000L, remaining));
            try (HttpResponse res = fetcher.open(url, range, connectMs, readMs)) {
                int code = res.code();
                if (code == 416) {
                    store.reset();
                    if (retries416 >= max416Retries) {
                        throw new IOException("Download failed: server kept rejecting resume request (HTTP 416).");
                    }
                    retries416++;
                    continue;
                }
                if (code != 200 && code != 206) {
                    throw new IOException("HTTP " + code);
                }
                boolean append = code == 206 && existing > 0;
                if (EarlyDownload.shouldResetPartial(code)) {
                    store.reset();
                    existing = 0;
                }
                long contentLen = res.contentLength();
                long total = contentLen > 0 ? existing + contentLen : -1;
                long read = existing;
                try (InputStream in = res.stream();
                     OutputStream out = store.open(append)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancel != null && cancel.cancelled()) {
                            throw new IOException("Download paused for network change");
                        }
                        if (clock.nowMs() > deadline) {
                            throw new IOException("Download timed out. Check your connection and try again.");
                        }
                        out.write(buf, 0, n);
                        read += n;
                        if (progress != null) progress.onProgress(read, total);
                    }
                }
                return;
            }
        }
    }

    private static void downloadResumable(String url, final File part, File to, Progress progress,
                                          final android.net.Network boundNet, CancelCheck cancel) throws IOException {
        HttpFetcher fetcher = (targetUrl, rangeHeader, connectMs, readMs) -> {
            URL u = new URL(targetUrl);
            final HttpURLConnection con = boundNet != null
                    ? (HttpURLConnection) boundNet.openConnection(u)
                    : (HttpURLConnection) u.openConnection();
            con.setConnectTimeout(connectMs);
            con.setReadTimeout(readMs);
            if (rangeHeader != null) con.setRequestProperty("Range", rangeHeader);
            return new HttpResponse() {
                @Override
                public int code() throws IOException {
                    return con.getResponseCode();
                }

                @Override
                public long contentLength() {
                    return con.getContentLengthLong();
                }

                @Override
                public InputStream stream() throws IOException {
                    return con.getInputStream();
                }

                @Override
                public void close() {
                    con.disconnect();
                }
            };
        };
        PartialStore store = new PartialStore() {
            @Override
            public long existingBytes() {
                return part.isFile() ? part.length() : 0L;
            }

            @Override
            public void reset() {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }

            @Override
            public OutputStream open(boolean append) throws IOException {
                return new FileOutputStream(part, append);
            }
        };
        try {
            downloadResumableLoop(url, fetcher, store, progress, cancel, System::currentTimeMillis,
                    MAX_DOWNLOAD_MS, MAX_416_RETRIES);
        } catch (IOException e) {
            String msg = String.valueOf(e.getMessage());
            if (msg.startsWith("HTTP ")) {
                throw new IOException(MayaApp.str(R.string.linux_download_failed_http,
                        Integer.parseInt(msg.substring(5))));
            }
            throw e;
        }
        if (to.exists()) to.delete();
        if (!part.renameTo(to)) {
            copy(part, to);
            part.delete();
        }
    }

    private static String sha256(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** Minimal tar reader: files, directories, symlinks, hard links, GNU long names and pax paths. */
    private static void untar(InputStream in, File dest) throws IOException {
        byte[] h = new byte[512];
        String longName = null, longLink = null;
        while (readFully(in, h)) {
            if (isZero(h)) break;
            String name = longName != null ? longName : str(h, 0, 100);
            String prefix = str(h, 345, 155);
            if (longName == null && !prefix.isEmpty()) name = prefix + "/" + name;
            String link = longLink != null ? longLink : str(h, 157, 100);
            longName = null;
            longLink = null;
            int mode = (int) octal(h, 100, 8);
            long size = octal(h, 124, 12);
            char type = (char) h[156];
            if (type == 'L' || type == 'K' || type == 'x' || type == 'g') {
                byte[] data = readData(in, size);
                if (type == 'L') longName = cstr(data);
                else if (type == 'K') longLink = cstr(data);
                else if (type == 'x') {
                    String[] pax = paxPathAndLink(data);
                    longName = pax[0];
                    longLink = pax[1];
                }
                continue;
            }
            while (name.startsWith("./")) name = name.substring(2);
            if (name.isEmpty() || name.equals(".")) {
                skip(in, size);
                continue;
            }
            if (name.startsWith("/") || ("/" + name + "/").contains("/../")) {
                throw new IOException(MayaApp.str(R.string.linux_unsafe_path, name));
            }
            File f = new File(dest, name);
            f.getParentFile().mkdirs();
            switch (type) {
                case '5':
                    f.mkdirs();
                    chmod(f, mode == 0 ? 0755 : mode);
                    skip(in, size);
                    break;
                case '2':
                    f.delete();
                    try {
                        Os.symlink(link, f.getPath());
                    } catch (Exception e) {
                        throw new IOException(MayaApp.str(R.string.linux_symlink_failed, name, e.getMessage()));
                    }
                    skip(in, size);
                    break;
                case '1': {
                    File src = new File(dest, link.startsWith("./") ? link.substring(2) : link);
                    copy(src, f);
                    chmod(f, mode);
                    skip(in, size);
                    break;
                }
                case '0':
                case '\0':
                case '7': {
                    try (OutputStream out = new FileOutputStream(f)) {
                        long left = size;
                        byte[] buf = new byte[64 * 1024];
                        while (left > 0) {
                            int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                            if (n < 0) throw new IOException(MayaApp.str(R.string.linux_truncated_archive));
                            out.write(buf, 0, n);
                            left -= n;
                        }
                    }
                    skipPadding(in, size);
                    chmod(f, mode);
                    break;
                }
                default:
                    skip(in, size); // devices, fifos: not needed
            }
        }
    }

    private static String[] paxPathAndLink(byte[] data) {
        String path = null, link = null;
        String s = new String(data, StandardCharsets.UTF_8);
        int i = 0;
        while (i < s.length()) {
            int sp = s.indexOf(' ', i);
            if (sp < 0) break;
            int len = Integer.parseInt(s.substring(i, sp));
            String rec = s.substring(sp + 1, Math.min(s.length(), i + len - 1));
            if (rec.startsWith("path=")) path = rec.substring(5);
            else if (rec.startsWith("linkpath=")) link = rec.substring(9);
            i += len;
        }
        return new String[]{path, link};
    }

    private static void chmod(File f, int mode) {
        try {
            Os.chmod(f.getPath(), mode & 07777);
        } catch (Exception ignored) {
        }
    }

    private static void copy(File src, File dst) throws IOException {
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static byte[] readData(InputStream in, long size) throws IOException {
        byte[] d = new byte[(int) size];
        if (!readFully(in, d)) throw new IOException(MayaApp.str(R.string.linux_truncated_archive));
        skipPadding(in, size);
        return d;
    }

    private static void skip(InputStream in, long size) throws IOException {
        long total = size + ((512 - size % 512) % 512);
        while (total > 0) {
            long n = in.skip(total);
            if (n <= 0) {
                if (in.read() < 0) throw new IOException(MayaApp.str(R.string.linux_truncated_archive));
                n = 1;
            }
            total -= n;
        }
    }

    private static void skipPadding(InputStream in, long size) throws IOException {
        long pad = (512 - size % 512) % 512;
        while (pad > 0) {
            long n = in.skip(pad);
            if (n <= 0) {
                if (in.read() < 0) return;
                n = 1;
            }
            pad -= n;
        }
    }

    private static boolean readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) return false;
            off += n;
        }
        return true;
    }

    private static boolean isZero(byte[] b) {
        for (byte x : b) if (x != 0) return false;
        return true;
    }

    private static String str(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.UTF_8);
    }

    private static String cstr(byte[] b) {
        int end = 0;
        while (end < b.length && b[end] != 0) end++;
        return new String(b, 0, end, StandardCharsets.UTF_8);
    }

    private static long octal(byte[] b, int off, int len) {
        long v = 0;
        for (int i = off; i < off + len; i++) {
            byte x = b[i];
            if (x == 0 || x == ' ') {
                if (v > 0) break;
                continue;
            }
            if (x < '0' || x > '7') break;
            v = v * 8 + (x - '0');
        }
        return v;
    }

    static void write(File f, String s) throws IOException {
        f.getParentFile().mkdirs();
        if (f.exists() || isLink(f)) f.delete();
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(s.getBytes(StandardCharsets.UTF_8));
        }
    }

    static boolean isLink(File f) {
        try {
            return android.system.OsConstants.S_ISLNK(Os.lstat(f.getPath()).st_mode);
        } catch (Exception e) {
            return false;
        }
    }

    static void deleteTree(File f) {
        if (!f.exists() && !isLink(f)) return;
        if (f.isDirectory() && !isLink(f)) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        f.delete();
    }
}
