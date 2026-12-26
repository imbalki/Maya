package app.maya;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * "OK", "Done" or "Save" in the phone's own clock, notes and contacts: it keeps an alarm, a note or a name on the phone,
 * so the words on the screen are no message waiting to be sent. Only for these apps, with the phone in English (the
 * signs below are English words), and only when the front window is that app's and could be read to the end. Everything
 * else keeps the answer it had. No app belongs here where such a button can also change something other people see
 * without the screen saying so (a calendar, an album, a cloud folder), or can act for another app (a file picker).
 */
final class PlainOk {
    private static final Set<String> CLOCKS = set("com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage",
            "com.coloros.alarmclock", "com.oplus.alarmclock");
    private static final Set<String> NOTES = set("com.google.android.keep", "com.samsung.android.app.notes", "com.coloros.note", "com.oplus.note");
    private static final Set<String> CONTACTS = set("com.google.android.contacts", "com.android.contacts", "com.samsung.android.app.contacts");

    private static Set<String> set(String... pkgs) {
        return new HashSet<>(Arrays.asList(pkgs));
    }

    private static final Pattern WORDS = Pattern.compile("(?i)(?:ok|okay|done|save)[.!]?");
    private static final Pattern CLOCK_WORDS = Pattern.compile("(?i)(?:ok|okay|done|save|next|apply|set|rename)[.!]?");
    /** An id that says the button does more than its word. */
    private static final Pattern ACTING_ID = Pattern.compile(
            "(?i)send|share|post|publish|delete|remove|reset|erase|invite|call|dial(?!og)|message|sms|pay|buy|allow|grant");

    /** Other people see or get what is kept here. */
    private static final Pattern PEOPLE = Pattern.compile("(?iu)(?<![\\p{L}\\p{M}\\p{N}])(?:participants?|invit(?:e|ed|es|ing|ations?)|collaborat\\p{L}*|"
            + "share with|shared|sharing|recipients?|comments?)(?![\\p{L}\\p{M}\\p{N}])");
    private static final Pattern CALLS = Pattern.compile("(?i)(?:(?:voice |video |start |make )?call|dial|message|text|sms|send|chat)(?: .{1,40})?");

    /** What such a button may say in this app; null when the app isn't one of these. */
    private static Pattern allowed(String pkg) {
        String p = pkg == null ? "" : pkg.trim().toLowerCase(Locale.ROOT);
        return CLOCKS.contains(p) ? CLOCK_WORDS : NOTES.contains(p) || CONTACTS.contains(p) ? WORDS : null;
    }

    /**
     * Is this press such an ordinary one? target: what is pressed; hit: what lies under the finger (or null); labels:
     * all the words it is known by; windows: the whole screen; language: the phone's.
     */
    static boolean ordinary(ScreenWalk.N target, ScreenWalk.N hit, List<String> labels, List<ScreenWalk.Win> windows,
                            String language, long deadlineNs) {
        Pattern allowed = target == null ? null : allowed(target.pkg());
        if (allowed == null || !"en".equals(language) || windows == null || labels == null || labels.isEmpty()) return false;
        boolean contacts = CONTACTS.contains(target.pkg().trim().toLowerCase(Locale.ROOT));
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
        for (ScreenWalk.Win w : windows) {
            if (w == null || w.type != ScreenDecision.WIN_APPLICATION || !target.pkg().equals(w.root.pkg())) continue;
            List<ScreenWalk.N> todo = new ArrayList<>(Arrays.asList(w.root));
            while (!todo.isEmpty()) {
                if (++seen > ScreenWalk.FILLED_VISIT || System.nanoTime() - deadlineNs > 0) return false;
                ScreenWalk.N n = todo.remove(todo.size() - 1);
                if (n.editable() && SafetyNet.secretBox(n.desc(), n.viewId(), n.hint(), n.inputType())) return false;
                if (w == front && n.sameAs(target)) pressedThere = true;
                if (w == front && n.visible()) {
                    // (what is typed in a note or a name says nothing about the app)
                    for (String s : new String[]{n.editable() ? "" : n.words(), n.desc(), n.hint()}) {
                        String t = s == null ? "" : s.trim();
                        if (PEOPLE.matcher(t).find() || (contacts && n.clickable() && CALLS.matcher(t).matches())) return false;
                    }
                    writes |= n.editable() && !"search".equals(SafetyNet.postFieldKind(n.desc(), n.viewId(), n.hint(), n.inputType()));
                }
                for (int i = 0; i < n.childCount(); i++) {
                    ScreenWalk.N c = n.child(i);
                    if (c == null) return false;
                    todo.add(c);
                }
            }
        }
        return pressedThere && (!contacts || writes);
    }

    private static String idName(ScreenWalk.N n) {
        String id = n.viewId() == null ? "" : n.viewId();
        return id.substring(id.lastIndexOf('/') + 1);
    }

    private PlainOk() {
    }
}
