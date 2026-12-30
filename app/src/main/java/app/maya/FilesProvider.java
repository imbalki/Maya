package app.maya;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Shares single files with other apps by URI permission: the camera writes the new photo to
 * content://…/capture, attachments open in a viewer via content://…/a/&lt;id&gt;, and a file the user opens or shares
 * from the Files screen goes out as content://…/f/&lt;id&gt;/&lt;name&gt;, read in place whatever its size.
 */
public class FilesProvider extends ContentProvider {
    static final String AUTHORITY = "app.maya.files";

    static Uri captureUri() {
        return Uri.parse("content://" + AUTHORITY + "/capture");
    }

    static Uri attachmentUri(String id) {
        return Uri.parse("content://" + AUTHORITY + "/a/" + id);
    }

    /** A step's kept picture (Work.shot, under files/steps), for the picture viewer and what it shares to. */
    static Uri stepUri(String shot) {
        return Uri.parse("content://" + AUTHORITY + "/s/" + Uri.encode(shot));
    }

    static Uri apkUri() {
        return Uri.parse("content://" + AUTHORITY + "/apk/app.apk");
    }

    /** An app built in Maya's Linux, copied here for Android's installer (install_apk). */
    static File apkFile(android.content.Context c) {
        return new File(c.getCacheDir(), "install.apk");
    }

    /** Maya's own update APKs: each download is a new private file, never install.apk. */
    static File updateDir(File cacheDir) {
        return new File(cacheDir, "updates");
    }

    /** 32 lowercase hex chars; a name nobody else uses. */
    static String newUpdateId() {
        byte[] r = new byte[16];
        new java.security.SecureRandom().nextBytes(r);
        StringBuilder id = new StringBuilder(32);
        for (byte b : r) id.append(String.format("%02x", b));
        return id.toString();
    }

    static boolean isUpdateId(String id) {
        if (id == null || id.length() != 32) return false;
        for (int i = 0; i < 32; i++) {
            char ch = id.charAt(i);
            if (ch < '0' || (ch > '9' && ch < 'a') || ch > 'f') return false;
        }
        return true;
    }

    static File updateFile(File cacheDir, String id) {
        return isUpdateId(id) ? new File(updateDir(cacheDir), id + ".apk") : null;
    }

    static File updateFile(android.content.Context c, String id) {
        return updateFile(c.getCacheDir(), id);
    }

    static Uri updateUri(String id) {
        return Uri.parse("content://" + AUTHORITY + "/update/" + id + "/maya.apk");
    }

    /** A file already handed to Android's installer or the background helper, and Maya's version at that time. */
    static final class HandedOver {
        final String version;
        final long at;

        HandedOver(String version, long at) {
            this.version = version;
            this.at = at;
        }
    }

    /** How long a file handed to Android's installer or the helper is kept while Maya's version is unchanged. */
    static final long HANDOVER_KEEP_MS = 24 * 3600_000L;

    /**
     * Chooses which files in Maya's updates folder can be deleted now. Plain Java (no Android), so it is tested on
     * the JVM: names, ages, what is in use right now, and what was handed over.
     * A file that was handed to Android's installer or the helper is kept until Maya's version has changed or a day
     * has passed since the handover. Only older, unused or failed files (never a file in use) are deleted.
     *
     * @param names        file names in the updates folder
     * @param agesMs       now minus each file's last-modified time, in milliseconds (fallback when handover time is unknown)
     * @param inUse        names being downloaded or used by an update right now
     * @param handedOver   names handed to Android's installer or the helper, with the version and time
     * @param currentVersion Maya's installed version now
     * @param now          current time in milliseconds
     */
    static java.util.List<String> updateFilesToDelete(java.util.Collection<String> names,
            java.util.Map<String, Long> agesMs, java.util.Set<String> inUse,
            java.util.Map<String, HandedOver> handedOver, String currentVersion, long now) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (names == null) return out;
        for (String name : names) {
            if (name == null) continue;
            if (inUse != null && inUse.contains(name)) continue;
            HandedOver h = handedOver == null ? null : handedOver.get(name);
            if (h != null) {
                boolean sameVersion = currentVersion != null && currentVersion.equals(h.version);
                Long fileAge = agesMs == null ? null : agesMs.get(name);
                long age = h.at > 0 ? Math.max(0L, now - h.at)
                        : fileAge != null ? Math.max(0L, fileAge) : Long.MAX_VALUE;
                if (sameVersion && age < HANDOVER_KEEP_MS) continue; // still pending: keep
            }
            out.add(name); // unused, failed, stray, or handed over before a version change or a day ago
        }
        return out;
    }

    /** True when chat can name a share-cache folder: letters, digits, _ and - only. */
    static boolean shareChatOk(String chat) {
        return chat != null && chat.matches("[A-Za-z0-9_-]{1,64}");
    }

    /** True when name is a single file name, not a path. */
    static boolean shareNameOk(String name) {
        return name != null && !name.isEmpty() && name.indexOf('/') < 0 && name.indexOf('\\') < 0
                && !name.equals(".") && !name.equals("..") && !name.startsWith(".") && !name.contains("..");
    }

    /** This chat's folder under cache/share. Null when the chat is not theirs. */
    static File shareDir(File cacheDir, String chat) {
        if (cacheDir == null || !shareChatOk(chat)) return null;
        return new File(new File(cacheDir, "share"), chat);
    }

    /**
     * A unique name in dir: the original stem plus milliseconds, then a counter if that file is already there.
     */
    static String uniqueShareName(File dir, String name, long nowMs) {
        if (!shareNameOk(name)) return null;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        String candidate = base + "_" + nowMs + ext;
        int n = 0;
        while (dir != null && new File(dir, candidate).exists()) {
            n++;
            if (n > 999) return null;
            candidate = base + "_" + nowMs + "_" + n + ext;
        }
        return candidate;
    }

    /**
     * A copy for this chat's share or attach. Each chat has its own folder; a write never deletes another
     * chat's files. Names add milliseconds (and a counter) so two attaches cannot replace each other.
     */
    static File shareFile(File cacheDir, String chat, String name, long nowMs) {
        File dir = shareDir(cacheDir, chat);
        String unique = uniqueShareName(dir, name, nowMs);
        if (dir == null || unique == null) return null;
        if (!(dir.isDirectory() || dir.mkdirs())) return null;
        return new File(dir, unique);
    }

    static File shareFile(android.content.Context c, String chat, String name) {
        return c == null ? null : shareFile(c.getCacheDir(), chat, name, System.currentTimeMillis());
    }

    static String shareUriString(String chat, String name) {
        if (!shareChatOk(chat) || !shareNameOk(name)) return null;
        return "content://" + AUTHORITY + "/share/" + chat + "/" + name;
    }

    static Uri shareUri(String chat, String name) {
        String s = shareUriString(chat, name);
        return s == null ? null : Uri.parse(s);
    }

    /** The file a share URI names, or null when the chat or name is not theirs. */
    static File shareLocated(File cacheDir, String chat, String name) {
        File dir = shareDir(cacheDir, chat);
        if (dir == null || !shareNameOk(name)) return null;
        return new File(dir, name);
    }

    /** A file in cache/share/&lt;chat&gt;/. */
    static boolean isShareCopy(File f) {
        File chatDir = f == null ? null : f.getParentFile();
        File root = chatDir == null ? null : chatDir.getParentFile();
        return root != null && "share".equals(root.getName()) && shareChatOk(chatDir.getName());
    }

    /** A file of Maya's Linux handed out from the Files screen, with the chat whose folders it may be in (or null). */
    private static final class Served {
        final File file;
        final String chat;

        Served(File file, String chat) {
            this.file = file;
            this.chat = chat;
        }
    }

    /**
     * The files handed out, by an id made for each: another app never names a path, only an id Maya gave it. Kept in
     * memory (the newest few hundred): after Maya restarts, the old addresses open nothing.
     */
    private static final java.util.Map<String, Served> served = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, Served>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, Served> eldest) {
                    return size() > 512;
                }
            });

    /**
     * An address for a file the user picked on the Files screen (FilesActivity), to open or share it. The file is
     * checked again each time the address is used (FilePlaces.open): it must still be a regular file inside the
     * workspace or that chat's own folders.
     */
    static Uri linuxUri(File f, String chat) {
        byte[] r = new byte[16];
        new java.security.SecureRandom().nextBytes(r);
        StringBuilder id = new StringBuilder();
        for (byte b : r) id.append(String.format("%02x", b));
        served.put(id.toString(), new Served(f, chat));
        // (the name is for the other app's eyes: Maya goes by the id alone)
        return Uri.parse("content://" + AUTHORITY + "/f/" + id + "/" + Uri.encode(f.getName()));
    }

    private static boolean linux(Uri uri) {
        java.util.List<String> p = uri.getPathSegments();
        return p.size() == 3 && "f".equals(p.get(0));
    }

    private static Served served(Uri uri) {
        return linux(uri) ? served.get(uri.getPathSegments().get(1)) : null;
    }

    static File captureFile(android.content.Context c) {
        return new File(c.getCacheDir(), "capture.jpg");
    }

    private File fileFor(Uri uri) {
        java.util.List<String> p = uri.getPathSegments();
        if (p.size() == 1 && "capture".equals(p.get(0))) return captureFile(getContext());
        if (p.size() == 2 && "a".equals(p.get(0))) return Attachments.file(getContext(), p.get(1));
        if (p.size() == 2 && "apk".equals(p.get(0))) return apkFile(getContext());
        if (p.size() == 3 && "update".equals(p.get(0)) && "maya.apk".equals(p.get(2))) {
            return updateFile(getContext(), p.get(1));
        }
        if (p.size() == 2 && "s".equals(p.get(0)) && !p.get(1).contains("..")) { // (only inside steps)
            try {
                File steps = new File(getContext().getFilesDir(), "steps").getCanonicalFile(), f = new File(steps, p.get(1)).getCanonicalFile();
                if (f.getPath().startsWith(steps.getPath() + File.separator)) return f;
            } catch (java.io.IOException ignored) {
            }
            return null;
        }
        if (p.size() == 3 && "share".equals(p.get(0))) {
            return shareLocated(getContext().getCacheDir(), p.get(1), p.get(2));
        }
        return null;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (linux(uri)) {
            Served s = served(uri);
            if (s == null) throw new FileNotFoundException(uri.toString());
            if (!"r".equals(mode)) throw new FileNotFoundException("read-only");
            try {
                return FilePlaces.open(getContext(), s.chat, s.file);
            } catch (java.io.IOException e) {
                throw new FileNotFoundException(e.getMessage());
            }
        }
        File f = fileFor(uri);
        if (f == null) throw new FileNotFoundException(uri.toString());
        boolean capture = f.equals(captureFile(getContext()));
        if (!capture && !"r".equals(mode)) throw new FileNotFoundException("read-only");
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(capture ? mode : "r"));
    }

    @Override
    public String getType(Uri uri) {
        if (linux(uri)) {
            Served s = served(uri);
            return s == null ? null : type(s.file.getName());
        }
        File f = fileFor(uri);
        if (f == null) return null;
        return type(f.getName(), false);
    }

    /** The type of a file from the Files screen, by its name: the phone's own list of extensions knows most. */
    static String type(String name) {
        return type(name, true);
    }

    private static String type(String name, boolean any) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".csv")) return "text/plain";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "text/html";
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        int dot = n.lastIndexOf('.');
        String known = any && dot >= 0 ? android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(dot + 1)) : null;
        return known != null ? known : "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String sel, String[] args, String order) {
        if (linux(uri)) { // its name and size, while it is still a file where Maya may hand it out
            Served s = served(uri);
            if (s == null) return null;
            FilePlaces.Entry e;
            try {
                e = FilePlaces.stat(FilePlaces.entry(getContext(), s.chat, s.file));
            } catch (java.io.IOException x) {
                return null;
            }
            if (e == null || !e.regular) return null;
            MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            c.addRow(new Object[]{e.name, e.size});
            return c;
        }
        File f = fileFor(uri);
        if (f == null) return null;
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        String name = f.equals(apkFile(getContext())) ? "app.apk"
                : f.getParentFile() != null && "updates".equals(f.getParentFile().getName()) ? "maya.apk"
                : isShareCopy(f) ? f.getName()
                : f.getParentFile() != null && "attachments".equals(f.getParentFile().getName())
                ? Attachments.name(f.getName()) : "photo.jpg";
        c.addRow(new Object[]{name, f.length()});
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues v) {
        return null;
    }

    @Override
    public int delete(Uri uri, String s, String[] a) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues v, String s, String[] a) {
        return 0;
    }
}
