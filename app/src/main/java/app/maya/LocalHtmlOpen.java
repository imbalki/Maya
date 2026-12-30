package app.maya;

import java.io.File;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java rules for opening a local HTML page that Maya made or saved in this chat in one step through
 * {@link FilesProvider} (with read permission for that single file only). Rejects all other paths, non-HTML files,
 * symlinks escaping the allowed root, and files from other chats.
 */
final class LocalHtmlOpen {
    /** Per-chat files saved via save_to_downloads: chat -> (lowercase filename -> read-only share copy). */
    private static final Map<String, Map<String, File>> SAVED_BY_CHAT = new ConcurrentHashMap<>();

    private LocalHtmlOpen() {
    }

    /** True when url is a file:// URI or a local path (Linux workspace or Download/Maya), not http(s)/mailto/tel/etc. */
    static boolean isLocalPathOrFileUri(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (u.isEmpty()) return false;
        String low = u.toLowerCase(Locale.ROOT);
        return low.startsWith("file:")
                || u.startsWith("/")
                || low.startsWith("download/maya/")
                || low.startsWith("downloads/maya/");
    }

    /** Strips file:// scheme, query/fragment, and percent-encoding; returns null on malformed or control characters. */
    static String stripFileScheme(String url) {
        if (url == null) return null;
        String u = url.trim();
        if (u.isEmpty()) return null;
        if (u.regionMatches(true, 0, "file:", 0, 5)) {
            u = u.substring(5);
            if (u.regionMatches(true, 0, "//localhost/", 0, 12)) u = u.substring(11);
            else if (u.startsWith("///")) u = u.substring(2);
            else if (u.startsWith("//")) {
                int slash = u.indexOf('/', 2);
                if (slash < 0) return null;
                String host = u.substring(2, slash);
                if (!host.isEmpty() && !"localhost".equalsIgnoreCase(host)) return null;
                u = u.substring(slash);
            }
            int cut = u.indexOf('?');
            if (cut >= 0) u = u.substring(0, cut);
            cut = u.indexOf('#');
            if (cut >= 0) u = u.substring(0, cut);
            try {
                u = URLDecoder.decode(u, StandardCharsets.UTF_8.name());
            } catch (Exception e) {
                return null;
            }
        }
        if (u.isEmpty() || u.indexOf('\0') >= 0 || u.indexOf('\n') >= 0 || u.indexOf('\r') >= 0) return null;
        return u;
    }

    /** True only for a single safe .html or .htm filename (no slashes, no "..", not hidden). */
    static boolean isHtmlName(String name) {
        if (!FilesProvider.shareNameOk(name)) return false;
        String low = name.toLowerCase(Locale.ROOT);
        return low.endsWith(".html") || low.endsWith(".htm");
    }

    /**
     * If rawUrl names a file directly inside Download/Maya (e.g. file:///sdcard/Download/Maya/page.html,
     * /storage/emulated/0/Download/Maya/page.html, or Download/Maya/page.html), returns its safe HTML filename;
     * otherwise null.
     */
    static String downloadsMayaName(String rawUrl) {
        String p = stripFileScheme(rawUrl);
        if (p == null) return null;
        String norm = p.replace('\\', '/');
        String[] prefixes = {
                "/sdcard/Download/Maya/", "/sdcard/Downloads/Maya/",
                "/storage/emulated/0/Download/Maya/", "/storage/emulated/0/Downloads/Maya/",
                "Download/Maya/", "Downloads/Maya/"
        };
        for (String pref : prefixes) {
            if (norm.regionMatches(true, 0, pref, 0, pref.length())) {
                String rest = norm.substring(pref.length());
                return isHtmlName(rest) ? rest : null;
            }
        }
        return null;
    }

    /** Records an HTML file saved to Download/Maya in this chat so open_url can open it in one step. */
    static void recordSaved(String chat, String name, File shareCopy) {
        if (!FilesProvider.shareChatOk(chat) || !isHtmlName(name) || shareCopy == null) return;
        SAVED_BY_CHAT.computeIfAbsent(chat, k -> new ConcurrentHashMap<>())
                .put(name.toLowerCase(Locale.ROOT), shareCopy);
    }

    /** Looks up a Download/Maya HTML file that Maya saved in THIS chat (never another chat). */
    static File savedCopy(String chat, String name) {
        if (!FilesProvider.shareChatOk(chat) || !isHtmlName(name)) return null;
        Map<String, File> m = SAVED_BY_CHAT.get(chat);
        if (m == null) return null;
        File f = m.get(name.toLowerCase(Locale.ROOT));
        return f != null && f.isFile() ? f : null;
    }

    static void forgetChat(String chat) {
        if (chat != null) SAVED_BY_CHAT.remove(chat);
    }

    static void clearForTests() {
        SAVED_BY_CHAT.clear();
    }

    /**
     * Resolves an HTML file inside Maya's Linux work folder (or this chat's files) that belongs to this chat.
     * Enforces canonical containment inside the allowed root so symlinks and ".." cannot escape, restricts
     * chat-scoped folders to that chat only, and accepts only regular .html/.htm files. Returns null if disallowed.
     */
    static File resolveWorkHtml(File linuxRoot, String chat, String chatFolder, boolean ownFolder, String rawUrl) {
        if (linuxRoot == null) return null;
        String path = stripFileScheme(rawUrl);
        if (path == null || !path.startsWith("/")) return null;
        try {
            File root = linuxRoot.getCanonicalFile();
            File work = new File(root, "root/.maya/work").getCanonicalFile();
            if (!inside(work, root)) return null;
            File candidate = new File(root, path.substring(1));
            if (!isHtmlName(candidate.getName())) return null;
            File real = candidate.getCanonicalFile();
            if (!real.isFile() || !isHtmlName(real.getName())) return null;

            // 1. This chat's own session files folder (/root/.maya/sessions/<chat>/files/...)
            if (FilePlaces.validChat(chat)) {
                File files = new File(root, "root/.maya/sessions/" + chat + "/files").getCanonicalFile();
                if (inside(files, root) && inside(real, files)) return real;
            }

            // 2. Work folder, scoped to this chat's own folder or project folder when set.
            if (!inside(real, work)) return null;
            if (ownFolder && FilePlaces.isOwnPath(chatFolder)) {
                File own = new File(work, chatFolder).getCanonicalFile();
                return inside(own, work) && inside(real, own) ? real : null;
            }
            if (chatFolder != null && !chatFolder.isEmpty() && FilePlaces.validProject(chatFolder)) {
                File proj = new File(work, chatFolder).getCanonicalFile();
                return inside(proj, work) && inside(real, proj) ? real : null;
            }
            // Workspace root chat: never allow reaching into another chat's private chats/<other> folder.
            File chatsDir = new File(work, FilePlaces.CHATS).getCanonicalFile();
            if (inside(real, chatsDir)) return null;
            return real;
        } catch (IOException e) {
            return null;
        }
    }

    /** True when browser package is a real browser (not Android's stripped HTML Viewer or Maya itself). */
    static boolean isRealBrowserPackage(String pkg, String mayaPkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        if ("android".equals(pkg) || pkg.equals(mayaPkg)) return false;
        String low = pkg.toLowerCase(Locale.ROOT);
        return !low.contains("htmlviewer") && !low.contains("documentsui") && !low.contains("filemanager");
    }

    private static boolean inside(File f, File root) {
        String rp = root.getPath();
        String fp = f.getPath();
        return fp.startsWith(rp + File.separator);
    }
}
