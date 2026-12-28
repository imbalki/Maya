package app.maya;

import android.app.Activity;
import android.app.Dialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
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
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static app.maya.Ui.*;

/**
 * Maya's own updates, only ever from its official GitHub release (Android also refuses an APK that isn't signed
 * like the installed one). Used by the update_maya tool, the daily check behind the "update available"
 * notification (Settings → Update notices), and the sheet that notification opens.
 */
public final class Updates extends BroadcastReceiver {
    static final String REPO = "https://github.com/imbalki/maya";
    /** For the agent (update_maya), so English; the sheet shows R.string.update_failed_manual instead. */
    static final String MANUAL = "You can also get it at " + REPO + "/releases/latest (maya.apk), or with Obtainium "
            + "for automatic updates (see " + REPO + "#updating).";
    private static final String API = "https://api.github.com/repos/imbalki/maya/releases/latest";
    private static final String CHANNEL = "updates", ACTION_MUTE = "app.maya.MUTE_UPDATES";
    private static final int ID = 3;
    private static final long DAY = 24 * 3600_000L;

    private static final String DOWNLOAD_PREFIX_LOWER = "https://github.com/imbalki/maya/releases/download/";
    private static final Pattern STABLE_TAG = Pattern.compile("^v?(\\d+\\.\\d+\\.\\d+)$");
    private static final Pattern SHA256_HEX = Pattern.compile("(?i)(?:sha256:)?([0-9a-f]{64})");

    /** The latest release. apkSize is the APK asset's size in bytes from GitHub (0 when not given). */
    static final class Release {
        final String version, notes, apkUrl, sha256Url, expectedSha256;
        final long apkSize;

        Release(String version, String notes, String apkUrl) {
            this(version, notes, apkUrl, null, null, 0L);
        }

        Release(String version, String notes, String apkUrl, String sha256Url, String expectedSha256) {
            this(version, notes, apkUrl, sha256Url, expectedSha256, 0L);
        }

        Release(String version, String notes, String apkUrl, String sha256Url, String expectedSha256, long apkSize) {
            this.version = version;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.sha256Url = sha256Url;
            this.expectedSha256 = expectedSha256;
            this.apkSize = Math.max(0L, apkSize);
        }

        boolean newer() {
            return isStableReleaseTag(version, false, false) && compare(version, BuildInfo.VERSION) > 0;
        }
    }

    /** True only for HTTPS download links under this project's official GitHub releases. */
    static boolean isOfficialDownloadUrl(String url) {
        if (url == null) return false;
        String trimmed = url.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith(DOWNLOAD_PREFIX_LOWER)) return false;
        if (trimmed.contains("..") || trimmed.contains("@") || trimmed.contains("\\")) return false;
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch <= 0x20 || ch == 0x7f) return false;
        }
        return trimmed.length() > DOWNLOAD_PREFIX_LOWER.length();
    }

    /** True only for stable release tags (never drafts, prereleases, or alpha/beta/rc/test/dev tags). */
    static boolean isStableReleaseTag(String tagName, boolean draft, boolean prerelease) {
        if (draft || prerelease || tagName == null) return false;
        String trimmed = tagName.trim();
        return STABLE_TAG.matcher(trimmed).matches();
    }

    /** Extracts a lowercase 64-hex SHA-256 digest from a checksum file, bare hex, or GitHub digest field. */
    static String parseSha256(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return null;
        Matcher m = SHA256_HEX.matcher(trimmed);
        if (!m.find()) return null;
        return m.group(1).toLowerCase(Locale.ROOT);
    }

    /** Constant-time comparison of two 64-hex SHA-256 digests. */
    static boolean hashesMatch(String expectedHex, String actualHex) {
        String exp = parseSha256(expectedHex);
        String act = parseSha256(actualHex);
        if (exp == null || act == null) return false;
        return MessageDigest.isEqual(exp.getBytes(StandardCharsets.UTF_8), act.getBytes(StandardCharsets.UTF_8));
    }

    /** Fail-closed signer check: both sets must be non-empty and identical. */
    static boolean signersMatch(Set<String> installedDigests, Set<String> archiveDigests) {
        if (installedDigests == null || archiveDigests == null) return false;
        if (installedDigests.isEmpty() || archiveDigests.isEmpty()) return false;
        return installedDigests.equals(archiveDigests);
    }

    /** Asks GitHub (network: call off the main thread). Refuses drafts and prereleases. */
    static Release latest() throws Exception {
        JSONObject rel = new JSONObject(get(API));
        boolean draft = rel.optBoolean("draft", false);
        boolean prerelease = rel.optBoolean("prerelease", false);
        String tagName = rel.optString("tag_name");
        if (!isStableReleaseTag(tagName, draft, prerelease)) {
            throw new IOException("This release is a draft or test build and won't be offered as an update.");
        }
        String apk = null;
        String shaUrl = null;
        String digest = null;
        long apkSize = 0L;
        JSONArray assets = rel.optJSONArray("assets");
        for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            String name = a.optString("name");
            String url = a.optString("browser_download_url");
            if (!isOfficialDownloadUrl(url)) continue;
            if ("maya.apk".equals(name)) {
                apk = url;
                apkSize = a.optLong("size", 0L);
                String rawDigest = a.optString("digest", "");
                if (!rawDigest.isEmpty()) digest = parseSha256(rawDigest);
            } else if ("maya.apk.sha256".equals(name)) {
                shaUrl = url;
            }
        }
        String notes = rel.optString("body").trim();
        if (notes.length() > 1200) notes = notes.substring(0, 1200) + "…";
        return new Release(tagName.replaceFirst("^v", ""), notes, apk, shaUrl, digest, apkSize);
    }

    /** Result of {@link #install}: the installer is open, or Android's "allow installs" page is (then try again). */
    static final String OPENED = "opened", NEEDS_PERMISSION = "permission";

    /**
     * Downloads the release's maya.apk, checks it's a newer Maya, and opens Android's installer (network: off the
     * main thread). Returns OPENED, NEEDS_PERMISSION, or what went wrong (in English, for the agent).
     */
    static String install(Context c, Release r) {
        return install(c, r, false);
    }

    /** What Android's pm said when installing through the helper didn't work (the installer opens then): for the sheet. */
    private static volatile String quietSaid;

    /** One update at a time, from the sheet or from update_maya. Plain Java so it is JVM-tested. */
    static final class UpdateLock {
        interface Work {
            String run();
        }

        private final java.util.concurrent.atomic.AtomicBoolean running =
                new java.util.concurrent.atomic.AtomicBoolean(false);

        /** Runs work unless an update is running; always frees the lock when work ends or throws. */
        String run(Work work, String busy) {
            if (!running.compareAndSet(false, true)) return busy;
            try {
                return work.run();
            } finally {
                running.set(false);
            }
        }
    }

    private static final UpdateLock UPDATE_LOCK = new UpdateLock();

    /** Update files being downloaded or used right now (never cleaned). */
    private static final Set<String> inUse = java.util.Collections.synchronizedSet(new HashSet<String>());
    /** The APK download under way, for the sheet's "done of total". */
    static volatile boolean downloading;
    static volatile long downloadDone, downloadTotal;

    private static final String HANDOVER_PREFS = "maya_update_handovers";
    private static final String HANDOVER_KEY = "handed.";

    /** The small part of Android's preferences handover bookkeeping needs, so cleanup runs on the JVM. */
    interface HandoverStore {
        Map<String, ?> all();

        void put(String key, String value);

        void remove(String key);
    }

    private static HandoverStore handoverStore(final Context c) {
        final SharedPreferences sp = c.getSharedPreferences(HANDOVER_PREFS, Context.MODE_PRIVATE);
        return new HandoverStore() {
            @Override
            public Map<String, ?> all() {
                return sp.getAll();
            }

            @Override
            public void put(String key, String value) {
                sp.edit().putString(key, value).apply();
            }

            @Override
            public void remove(String key) {
                sp.edit().remove(key).apply();
            }
        };
    }

    /** {@link #install(Context, Release)}; with user, what went wrong is in the user's language (for the sheet). */
    private static String install(Context c, Release r, boolean user) {
        if (r == null || r.apkUrl == null) {
            return user ? c.getString(R.string.update_error_no_apk) : "The release has no maya.apk yet.";
        }
        if (!isOfficialDownloadUrl(r.apkUrl)) {
            return user ? c.getString(R.string.maya_update_error_bad_source)
                    : "This update didn't come from Maya's official release page, so it wasn't opened.";
        }
        if (!isStableReleaseTag(r.version, false, false)) {
            return user ? c.getString(R.string.maya_update_error_not_stable)
                    : "This release is a draft or test build and won't be offered as an update.";
        }
        String busy = user ? c.getString(R.string.maya_update_error_busy)
                : "An update is already running. Wait for it to finish, then try again.";
        return UPDATE_LOCK.run(() -> installRunning(c, r, user), busy);
    }

    private static String installRunning(Context c, Release r, boolean user) {
        String id = FilesProvider.newUpdateId();
        File cache = c.getCacheDir();
        FilesProvider.updateDir(cache).mkdirs();
        File out = FilesProvider.updateFile(cache, id);
        String outName = out.getName();
        synchronized (inUse) {
            inUse.add(outName);
        }
        try {
            cleanupOldUpdates(c, out);
            downloading = true;
            downloadDone = 0L;
            downloadTotal = r.apkSize;
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(r.apkUrl).openConnection();
                h.setConnectTimeout(10000);
                h.setReadTimeout(60000);
                try (InputStream in = h.getInputStream(); OutputStream o = new FileOutputStream(out)) {
                    long length = h.getContentLengthLong();
                    if (length > 0) downloadTotal = length;
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    long done = 0;
                    while ((n = in.read(buf)) > 0) {
                        o.write(buf, 0, n);
                        done += n;
                        downloadDone = done;
                    }
                } finally {
                    h.disconnect();
                }
            } catch (IOException e) {
                safeDelete(out);
                return user ? c.getString(R.string.update_error_download, e.getMessage())
                        : "The download failed (" + e.getMessage() + ").";
            }
            boolean needHash = r.expectedSha256 != null || r.sha256Url != null;
            String expectedHash = r.expectedSha256;
            if (needHash && expectedHash == null && isOfficialDownloadUrl(r.sha256Url)) {
                try {
                    expectedHash = parseSha256(get(r.sha256Url));
                } catch (IOException e) {
                    expectedHash = null;
                }
            }
            String err = verifyReady(c, out, needHash, expectedHash, user);
            if (err != null) {
                safeDelete(out);
                return err;
            }
            // the user's own tap on Update, and they chose installs without Android's dialog: the helper installs it and
            // opens Maya again. That only comes back when it didn't install; Android's installer is then the way, as ever.
            // (an agent's update_maya still opens the installer: its word that the user said yes isn't the user's tap)
            quietSaid = null;
            if (user && Prefs.quietInstall(c) && Background.alive(c)) {
                err = verifyReady(c, out, needHash, expectedHash, user);
                if (err != null) {
                    safeDelete(out);
                    return err;
                }
                cancel(c); // (the "update available" notice: Maya is replaced before it could take it down)
                markHandedOver(c, outName);
                quietSaid = Background.installSelf(c, out);
            }
            if (!c.getPackageManager().canRequestPackageInstalls()) {
                Background.startOnUserScreen(c, new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return NEEDS_PERMISSION;
            }
            err = verifyReady(c, out, needHash, expectedHash, user);
            if (err != null) {
                safeDelete(out);
                return err;
            }
            markHandedOver(c, outName);
            Tools.installerOpened(c, out);
            Background.startOnUserScreen(c, new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(FilesProvider.updateUri(id), "application/vnd.android.package-archive")
                    // (CLEAR_TASK: a fresh installer, not the last one left in Recents with this same intent; see Tools.installApk)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION));
            cancel(c);
            return OPENED;
        } finally {
            downloading = false;
            synchronized (inUse) {
                inUse.remove(outName);
            }
        }
    }

    /** Cleans older, unused or failed update files at the start of an update, never one in use or still pending. */
    private static void cleanupOldUpdates(Context c, File keep) {
        Set<String> busy;
        synchronized (inUse) {
            busy = new HashSet<>(inUse);
        }
        cleanupOldUpdates(FilesProvider.updateDir(c.getCacheDir()), handoverStore(c), busy, keep,
                BuildInfo.VERSION, System.currentTimeMillis());
    }

    /** Plain-Java cleanup, also called directly by JVM tests. Never deletes a file in use, kept, or still handed over. */
    static void cleanupOldUpdates(File dir, HandoverStore store, Set<String> inUseNow, File keep,
                                  String currentVersion, long now) {
        File[] files = dir.listFiles();
        if (files == null) return;
        List<String> names = new ArrayList<>();
        Map<String, Long> ages = new HashMap<>();
        for (File f : files) {
            names.add(f.getName());
            ages.put(f.getName(), Math.max(0L, now - f.lastModified()));
        }
        Map<String, FilesProvider.HandedOver> handed = readHandedOver(store);
        Set<String> busy = new HashSet<>();
        if (inUseNow != null) busy.addAll(inUseNow);
        if (keep != null) busy.add(keep.getName());
        for (String name : FilesProvider.updateFilesToDelete(names, ages, busy, handed, currentVersion, now)) {
            //noinspection ResultOfMethodCallIgnored
            new File(dir, name).delete();
            forgetHandedOver(store, name);
        }
        for (String name : handed.keySet()) {
            if (!new File(dir, name).exists()) forgetHandedOver(store, name);
        }
    }

    /** Remembers that this file was handed to Android's installer or the helper while running this version. */
    private static void markHandedOver(Context c, String name) {
        markHandedOver(handoverStore(c), name, BuildInfo.VERSION, System.currentTimeMillis());
    }

    /** Plain-Java part of {@link #markHandedOver(Context, String)}, also called by JVM tests. */
    static void markHandedOver(HandoverStore store, String name, String version, long now) {
        store.put(HANDOVER_KEY + name, version + "\n" + now);
    }

    private static Map<String, FilesProvider.HandedOver> readHandedOver(HandoverStore store) {
        Map<String, FilesProvider.HandedOver> out = new HashMap<>();
        Map<String, ?> all = store.all();
        for (Map.Entry<String, ?> e : all.entrySet()) {
            if (!e.getKey().startsWith(HANDOVER_KEY) || !(e.getValue() instanceof String)) continue;
            String name = e.getKey().substring(HANDOVER_KEY.length());
            String[] parts = ((String) e.getValue()).split("\n");
            long at = 0;
            try {
                if (parts.length > 1) at = Long.parseLong(parts[1]);
            } catch (NumberFormatException ignored) {
            }
            out.put(name, new FilesProvider.HandedOver(parts.length > 0 ? parts[0] : "", at));
        }
        return out;
    }

    private static void forgetHandedOver(HandoverStore store, String name) {
        store.remove(HANDOVER_KEY + name);
    }

    /**
     * Checksum (when the release supplied one), package, version and signer of this exact file. Called after
     * download and again immediately before the file is given to the quiet helper or Android's installer.
     */
    private static String verifyReady(Context c, File apk, boolean needHash, String expectedHash, boolean user) {
        if (needHash) {
            if (!hashesMatch(expectedHash, sha256Hex(apk))) {
                return user ? c.getString(R.string.maya_update_error_checksum)
                        : "The downloaded update didn't match its safety checksum, so it wasn't installed.";
            }
        }
        PackageManager pm = c.getPackageManager();
        PackageInfo pi = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (pi == null || !c.getPackageName().equals(pi.packageName) || pi.getLongVersionCode() <= BuildInfo.VERSION_CODE) {
            return user ? c.getString(R.string.update_error_not_newer)
                    : "The downloaded file isn't a newer Maya, so it wasn't opened.";
        }
        Set<String> installed = signerDigests(installedPackageInfo(pm, c.getPackageName()));
        Set<String> archive = signerDigests(pi);
        if (!signersMatch(installed, archive)) {
            return user ? c.getString(R.string.maya_update_error_signature)
                    : "This update isn't signed with the same Maya key, so it wasn't installed.";
        }
        return null;
    }

    // ------------------------------------------------------------ daily check

    /** At most once a day (if Update notices is on): notify once per new version. */
    static void maybeCheck(Context c) {
        if (!Prefs.updateNotices(c)) return;
        long now = System.currentTimeMillis();
        if (now - Prefs.updateCheckedAt(c) < DAY) return;
        new Thread(() -> {
            try {
                Release r = latest();
                Prefs.setUpdateCheckedAt(c, now);
                if (r.newer() && r.apkUrl != null && !r.version.equals(Prefs.updateNotified(c))) {
                    notify(c, r);
                    Prefs.setUpdateNotified(c, r.version);
                }
            } catch (Exception ignored) {
                // offline: try again at the next check
            }
        }).start();
    }

    private static void notify(Context c, Release r) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.update_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(c, 30,
                new Intent(c, MayaHomeActivity.class).putExtra("update", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent mute = PendingIntent.getBroadcast(c, 31,
                new Intent(c, Updates.class).setAction(ACTION_MUTE),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String text = c.getString(R.string.update_notification_text, BuildInfo.VERSION);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(c.getString(R.string.update_available_title, r.version))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, c.getString(R.string.update_action), open).build())
                .addAction(new Notification.Action.Builder(null, c.getString(R.string.update_mute), mute).build())
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(ID, n);
        } catch (SecurityException ignored) {
            // notifications not allowed
        }
    }

    static void cancel(Context c) {
        c.getSystemService(NotificationManager.class).cancel(ID);
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        if (!ACTION_MUTE.equals(intent.getAction())) return;
        Prefs.setUpdateNotices(c, false);
        cancel(c);
        Toast.makeText(c, R.string.update_muted, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------ the sheet

    /** "Maya X is available": what's new, and Update. Checks GitHub first; says so if Maya is up to date. */
    static void showSheet(Activity a) {
        Handler main = new Handler(Looper.getMainLooper());
        Toast checking = Toast.makeText(a, R.string.update_checking, Toast.LENGTH_SHORT);
        checking.show();
        new Thread(() -> {
            Release r;
            try {
                r = latest();
            } catch (Exception e) {
                main.post(() -> Toast.makeText(a, R.string.update_check_failed, Toast.LENGTH_LONG).show());
                return;
            }
            main.post(() -> {
                checking.cancel();
                if (a.isFinishing() || a.isDestroyed()) return;
                if (!r.newer()) {
                    Toast.makeText(a, a.getString(R.string.update_up_to_date, BuildInfo.VERSION), Toast.LENGTH_LONG).show();
                    cancel(a);
                    return;
                }
                sheet(a, r);
            });
        }).start();
    }

    private static void sheet(Activity a, Release r) {
        LinearLayout c = column(a);
        c.addView(title(a, a.getString(R.string.update_available_title, r.version), 18));
        TextView sub = text(a, a.getString(R.string.update_sheet_text, BuildInfo.VERSION), 13, MUTED);
        sub.setPaddingRelative(0, dp(a, 4), 0, dp(a, 12));
        c.addView(sub);
        if (!r.notes.isEmpty()) {
            ScrollView sv = new ScrollView(a);
            TextView notes = text(a, r.notes.replace("**", "").replace("## ", "").replace("### ", ""), 14, TEXT);
            notes.setPaddingRelative(dp(a, 12), dp(a, 10), dp(a, 12), dp(a, 10));
            sv.addView(notes);
            sv.setBackground(rounded(a, BG, 12));
            c.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    Math.min(dp(a, 280), (int) (a.getResources().getDisplayMetrics().heightPixels * 0.4f))));
        }
        String sizeLine = r.apkSize > 0
                ? a.getString(R.string.maya_update_size,
                        android.text.format.Formatter.formatShortFileSize(a, r.apkSize))
                : a.getString(R.string.maya_update_size_unknown);
        TextView sizeNote = text(a, Ui.downloadNote(a, sizeLine), 13, MUTED);
        LinearLayout.LayoutParams sp = full();
        sp.topMargin = dp(a, 10);
        c.addView(sizeNote, sp);
        LinearLayout btns = row(a);
        Button later = button(a, a.getString(R.string.update_later), false);
        Button update = button(a, a.getString(R.string.update_action), true);
        btns.addView(later, new LinearLayout.LayoutParams(0, dp(a, 44), 1));
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(0, dp(a, 44), 1);
        up.setMarginStart(dp(a, 10));
        btns.addView(update, up);
        LinearLayout.LayoutParams bp = full();
        bp.topMargin = dp(a, 14);
        c.addView(btns, bp);
        Dialog d = bottomSheet(a, c);
        later.setOnClickListener(v -> d.dismiss());
        Handler main = new Handler(Looper.getMainLooper());
        final boolean[] finished = {false};
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (!d.isShowing() || finished[0]) return;
            if (downloading) {
                long total = downloadTotal;
                update.setText(total > 0
                        ? a.getString(R.string.maya_update_progress,
                                android.text.format.Formatter.formatShortFileSize(a, Math.min(downloadDone, total)),
                                android.text.format.Formatter.formatShortFileSize(a, total))
                        : a.getString(R.string.update_downloading));
            }
            main.postDelayed(tick[0], 300);
        };
        update.setOnClickListener(v -> {
            update.setEnabled(false);
            update.setText(R.string.update_downloading);
            main.post(tick[0]);
            new Thread(() -> {
                String res = install(a, r, true);
                main.post(() -> {
                    finished[0] = true;
                    if (OPENED.equals(res)) {
                        // (the helper couldn't install it: Android's own reason, and its installer is open now)
                        if (quietSaid != null) Toast.makeText(a, quietSaid, Toast.LENGTH_LONG).show();
                        d.dismiss();
                    } else if (NEEDS_PERMISSION.equals(res)) {
                        Toast.makeText(a, R.string.update_needs_permission, Toast.LENGTH_LONG).show();
                        update.setEnabled(true);
                        update.setText(R.string.update_action);
                    } else {
                        Toast.makeText(a, a.getString(R.string.update_failed_manual, res, REPO + "/releases/latest",
                                REPO + "#updating"), Toast.LENGTH_LONG).show();
                        update.setEnabled(true);
                        update.setText(R.string.update_action);
                    }
                });
            }).start();
        });
        d.show();
    }

    // ------------------------------------------------------------ helpers

    private static String get(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(20000);
        h.setRequestProperty("Accept", "application/vnd.github+json");
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            copy(in, b);
            return b.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }

    private static void safeDelete(File f) {
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static PackageInfo installedPackageInfo(PackageManager pm, String pkg) {
        try {
            return pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (Exception e) {
            return null;
        }
    }

    private static Set<String> signerDigests(PackageInfo info) {
        Set<String> out = new HashSet<>();
        if (info == null) return out;
        SigningInfo si = info.signingInfo;
        if (si == null) return out;
        Signature[] sigs = si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
        if (sigs == null) return out;
        for (Signature sig : sigs) {
            if (sig == null) continue;
            String hex = sha256Hex(sig.toByteArray());
            if (hex != null) out.add(hex);
        }
        return out;
    }

    static String sha256Hex(File f) {
        if (f == null || !f.isFile()) return null;
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            return toHex(md.digest());
        } catch (Exception e) {
            return null;
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return toHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            return null;
        }
    }

    private static String toHex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }

    static void copy(InputStream in, OutputStream o) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
    }

    /** "2.1.10" vs "2.1.9": compares number by number. */
    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s.replaceAll("\\D.*", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
