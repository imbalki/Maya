package app.maya;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Everyday names of a phone's own apps whose label on the phone is shorter ("Samsung Notes" is just "Notes" there).
 * Asked only when no label matched, and good only when that very package is installed: no guessing.
 */
final class KnownApps {
    private static final Map<String, String> NAMES = names();

    private static Map<String, String> names() {
        Map<String, String> m = new HashMap<>();
        m.put("samsung notes", "com.samsung.android.app.notes");
        m.put("samsung note", "com.samsung.android.app.notes");
        m.put("samsung internet", "com.sec.android.app.sbrowser");
        m.put("samsung browser", "com.sec.android.app.sbrowser");
        m.put("samsung calendar", "com.samsung.android.calendar");
        m.put("samsung clock", "com.sec.android.app.clockpackage");
        m.put("samsung calculator", "com.sec.android.app.popupcalculator");
        m.put("samsung gallery", "com.sec.android.gallery3d");
        m.put("samsung contacts", "com.samsung.android.app.contacts");
        m.put("samsung phone", "com.samsung.android.dialer");
        m.put("samsung messages", "com.samsung.android.messaging");
        m.put("samsung my files", "com.sec.android.app.myfiles");
        return Collections.unmodifiableMap(m);
    }

    /** The package of that name, or null. */
    static String pkg(String name) {
        return name == null ? null : NAMES.get(name.trim().toLowerCase(Locale.ROOT));
    }

    private KnownApps() {
    }
}
