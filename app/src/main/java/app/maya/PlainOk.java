package app.maya;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * "OK", "Done" or "Save" in one of the phone's own apps that send nothing by themselves: it keeps an alarm, a file's
 * name or a note, so the words on the screen are no message waiting to be sent. Only for a short list of apps, with the
 * phone in English (the signs below are English words), and only when the front window is that app's and could be read
 * to the end. Everything else keeps the answer it had.
 */
final class PlainOk {
    enum App {CLOCK, FILES, GALLERY, SETTINGS, NOTES, CONTACTS, CALENDAR}

    private static final Map<String, App> APPS = new HashMap<>();

    private static void add(App app, String... pkgs) {
        for (String p : pkgs) APPS.put(p, app);
    }

    static {
        add(App.CLOCK, "com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage",
                "com.coloros.alarmclock", "com.oplus.alarmclock");
        add(App.FILES, "com.google.android.apps.nbu.files", "com.google.android.documentsui", "com.android.documentsui",
                "com.sec.android.app.myfiles", "com.coloros.filemanager");
        add(App.GALLERY, "com.google.android.apps.photos", "com.android.gallery3d", "com.sec.android.gallery3d",
                "com.coloros.gallery3d", "com.oplus.gallery");
        add(App.SETTINGS, "com.android.settings", "com.coloros.settings", "com.oplus.settings");
        add(App.NOTES, "com.google.android.keep", "com.samsung.android.app.notes", "com.coloros.note", "com.oplus.note");
        add(App.CONTACTS, "com.google.android.contacts", "com.android.contacts", "com.samsung.android.app.contacts");
        add(App.CALENDAR, "com.google.android.calendar", "com.android.calendar", "com.samsung.android.calendar",
                "com.coloros.calendar", "com.oplus.calendar");
    }

    private static final Pattern WORDS = Pattern.compile("(?i)(?:ok|okay|done|save|next|apply|set|rename)[.!]?");
    private static final Pattern CONTACT_WORDS = Pattern.compile("(?i)(?:ok|okay|done|save)[.!]?");
    /** An id that says the button does more than its word. */
    private static final Pattern ACTING_ID = Pattern.compile(
            "(?i)send|share|post|publish|delete|remove|reset|erase|invite|call|dial(?!og)|message|sms|pay|buy|allow|grant");

    /** Other people see or get what is kept here. */
    private static final Pattern PEOPLE = words("guests?|invitees?|attendees?|participants?|invit(?:e|ed|es|ing|ations?)|collaborat\\p{L}*|"
            + "shar(?:e|ed|ing) with|shared|recipients?|organi[sz]er|rsvp|schedules|comments?");
    /** A row that only offers to add someone: nobody is there yet. */
    private static final Pattern ADD_PEOPLE = Pattern.compile("(?i)(?:add|invite) (?:people|guests?|invitees?|attendees?|participants?)");
    private static final Pattern ADDRESS = Pattern.compile("[^\\s@<>(),;:]+@[^\\s@<>(),;:]+\\.\\p{L}{2,}");

    /** A dialog in Settings that resets, erases, removes an account, gives access or is about a code. */
    private static final Pattern SETTINGS_STAKES = words("reset\\p{L}*|eras\\p{L}*|wip(?:e|es|ed|ing)|format\\p{L}*|factory|delet\\p{L}*|remov\\p{L}*|"
            + "clear\\p{L}*|forget|uninstall\\p{L}*|disabl\\p{L}*|accounts?|sign(?:ed)? ?out|log(?:ged)? ?out|allow\\p{L}*|access|permissions?|permit\\p{L}*|"
            + "grant\\p{L}*|full control|administrators?|admin|trust\\p{L}*|unknown (?:apps|sources)|default|pair(?:ing)?|passwords?|passcodes?|passkeys?|pin|otp|codes?");
    private static final Pattern CALLS = Pattern.compile("(?i)(?:(?:voice |video |start |make )?call|dial|message|text|sms|send|chat)(?: .{1,40})?");

    private static Pattern words(String any) {
        return Pattern.compile("(?iu)(?<![\\p{L}\\p{M}\\p{N}])(?:" + any + ")(?![\\p{L}\\p{M}\\p{N}])");
    }

    static App app(String pkg) {
        return pkg == null ? null : APPS.get(pkg.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Is this press such an ordinary one? target: what is pressed; hit: what lies under the finger (or null); labels:
     * all the words it is known by; windows: the whole screen; language: the phone's.
     */
    static boolean ordinary(ScreenWalk.N target, ScreenWalk.N hit, List<String> labels, List<ScreenWalk.Win> windows,
                            String language, long deadlineNs) {
        App app = target == null ? null : app(target.pkg());
        if (app == null || !"en".equals(language) || windows == null || labels == null || labels.isEmpty()) return false;
        Pattern allowed = app == App.CONTACTS ? CONTACT_WORDS : WORDS;
        for (String l : labels) if (l == null || !allowed.matcher(l.trim()).matches()) return false;
        for (ScreenWalk.N n : new ScreenWalk.N[]{target, hit, ScreenWalk.press(target), hit == null ? null : ScreenWalk.press(hit)}) {
            if (n == null) continue;
            if (!target.pkg().equals(n.pkg()) || n.editable() || ScreenWalk.webViewClass(n) || ACTING_ID.matcher(idName(n)).find()) return false;
            // (labels leaves out long words)
            for (String s : new String[]{n.words(), n.desc()}) {
                if (s != null && !s.trim().isEmpty() && !allowed.matcher(s.trim()).matches()) return false;
            }
        }
        ScreenWalk.Win front = null;
        for (ScreenWalk.Win w : windows) {
            if (w == null || w.type != ScreenDecision.WIN_APPLICATION) continue;
            if (w.root == null) return false;
            if (SafetyNet.mayaApp(w.root.pkg())) continue;
            if ((w.focused || w.active) && !target.pkg().equals(w.root.pkg())) return false;
            if (front == null || w.layer > front.layer) front = w;
        }
        if (front == null || !target.pkg().equals(front.root.pkg())) return false;

        boolean pressedThere = false, writes = false;
        int seen = 0;
        Set<String> addresses = new HashSet<>();
        for (ScreenWalk.Win w : windows) {
            if (w == null || w.type != ScreenDecision.WIN_APPLICATION || !target.pkg().equals(w.root.pkg())) continue;
            List<ScreenWalk.N> todo = new ArrayList<>(Arrays.asList(w.root));
            while (!todo.isEmpty()) {
                if (++seen > ScreenWalk.FILLED_VISIT || System.nanoTime() - deadlineNs > 0) return false;
                ScreenWalk.N n = todo.remove(todo.size() - 1);
                if (n.editable() && SafetyNet.secretBox(n.desc(), n.viewId(), n.hint(), n.inputType())) return false;
                if (w == front && n.sameAs(target)) pressedThere = true;
                if (n.visible()) {
                    // what is typed in a note or a name says nothing about the app; in an event it may be a guest
                    for (String s : new String[]{n.editable() && app != App.CALENDAR ? "" : n.words(), n.desc(), n.hint()}) {
                        String t = s == null ? "" : s.trim();
                        if (t.isEmpty()) continue;
                        if (w == front || app == App.CALENDAR) {
                            if (PEOPLE.matcher(t).find() && !(app == App.CALENDAR && ADD_PEOPLE.matcher(t).matches())) return false;
                        }
                        if (app == App.CALENDAR) {
                            java.util.regex.Matcher m = ADDRESS.matcher(t);
                            // (one address behind a date picker is the calendar's own account)
                            while (m.find()) {
                                addresses.add(m.group().toLowerCase(Locale.ROOT));
                                if (w == front || addresses.size() > 1) return false;
                            }
                        }
                        if (app == App.SETTINGS && w == front && SETTINGS_STAKES.matcher(t).find()) return false;
                        if (app == App.CONTACTS && w == front && n.clickable() && CALLS.matcher(t).matches()) return false;
                    }
                    if (w == front && n.editable() && !"search".equals(SafetyNet.postFieldKind(n.desc(), n.viewId(), n.hint(), n.inputType()))) {
                        writes = true;
                    }
                }
                for (int i = 0; i < n.childCount(); i++) {
                    ScreenWalk.N c = n.child(i);
                    if (c == null) return false;
                    todo.add(c);
                }
            }
        }
        return pressedThere && (app != App.CONTACTS || writes);
    }

    private static String idName(ScreenWalk.N n) {
        String id = n.viewId() == null ? "" : n.viewId();
        return id.substring(id.lastIndexOf('/') + 1);
    }

    private PlainOk() {
    }
}
