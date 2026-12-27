package app.maya;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A new note already filled with a text, by Android's own "share a text" sent straight to a notes app on this phone:
 * the way to write in one whose page doesn't take typing. Only to the apps below, which keep it for the user.
 */
final class NewNote {
    /** The phone's own first. */
    static final List<String> APPS = Collections.unmodifiableList(Arrays.asList("com.samsung.android.app.notes", "com.coloros.note",
            "com.oplus.note", "com.google.android.keep"));

    /** Which app is meant, by its name or package, or just "notes"; null: none here. installed: package to name. */
    static String pick(String asked, Map<String, String> installed) {
        String q = asked == null ? "" : asked.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return null;
        String known = KnownApps.pkg(q);
        if (known != null) return APPS.contains(known) && installed.containsKey(known) ? known : null;
        for (String p : APPS) {
            String name = installed.get(p);
            if (name != null && (p.equals(q) || name.trim().toLowerCase(Locale.ROOT).equals(q))) return p;
        }
        for (String p : APPS) {
            if (!installed.containsKey(p)) continue;
            if (q.equals("notes") || q.equals("note") || p.endsWith(".keep") && (q.equals("keep") || q.equals("google keep") || q.equals("keep notes"))) return p;
        }
        return null;
    }

    private static final java.util.regex.Pattern NEW = java.util.regex.Pattern.compile("(?i)\\bnew note\\b");

    /**
     * An app may take a shared text in two ways ("Add to new note", "Add to existing note"), and Android then asks which.
     * takers: the ways by their class, with their labels. The one that says "new note", or null: leave it to Android.
     */
    static String newOne(Map<String, String> takers) {
        String found = null;
        for (Map.Entry<String, String> t : takers.entrySet()) {
            if (t.getValue() == null || !NEW.matcher(t.getValue()).find()) continue;
            if (found != null) return null;
            found = t.getKey();
        }
        return found;
    }

    private NewNote() {
    }
}
