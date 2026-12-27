package app.maya;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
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

    /** What an everyday name stands for on any phone: "messages" is the phone's own app for texts, whatever it's called. */
    enum Usual { SMS, PHONE, BROWSER, MAIL }

    static Usual usual(String name) {
        switch (name == null ? "" : name.trim().toLowerCase(Locale.ROOT)) {
            case "messages": case "message": case "messaging": case "text messages": case "texts": case "sms": return Usual.SMS;
            case "phone": case "dialer": case "dialler": case "calls": return Usual.PHONE;
            case "browser": case "web browser": case "internet": return Usual.BROWSER;
            case "mail": case "email": case "e-mail": return Usual.MAIL;
            default: return null;
        }
    }

    /** The phone's own choice of app for that everyday name, or null when the name isn't one or nothing is set. */
    static String usual(Context c, String name) {
        Usual u = usual(name);
        if (u == null) return null;
        try {
            if (u == Usual.SMS) return android.provider.Telephony.Sms.getDefaultSmsPackage(c);
            if (u == Usual.PHONE) return c.getSystemService(android.telecom.TelecomManager.class).getDefaultDialerPackage();
            Intent i = u == Usual.MAIL ? new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
                    : new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")).addCategory(Intent.CATEGORY_BROWSABLE);
            android.content.pm.ResolveInfo r = c.getPackageManager().resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            return r == null || r.activityInfo == null ? null : r.activityInfo.packageName; // ("android": the phone asks each time)
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The package of that name, or null. */
    static String pkg(String name) {
        return name == null ? null : NAMES.get(name.trim().toLowerCase(Locale.ROOT));
    }

    private KnownApps() {
    }
}
