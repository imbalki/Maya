package app.maya;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * "OK", "Done" or "Save" in the phone's own clock and notes, and a timer's "Start" or "Stop": it keeps an alarm or a
 * note, so the words on the screen are no message waiting to be sent. Only for these apps, with the phone in English
 * (the signs below are English words), and only when the front window is that app's and could be read to the end. Everything
 * else keeps the answer it had. No app belongs here where such a button can also change something other people see
 * without the screen saying so (a calendar, an album, a contact, a cloud folder), or can act for another app (a file picker).
 */
final class PlainOk {
    private static final Set<String> CLOCKS = set("com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage",
            "com.coloros.alarmclock", "com.oplus.alarmclock");
    private static final Set<String> NOTES = set("com.google.android.keep", "com.samsung.android.app.notes", "com.coloros.note", "com.oplus.note");

    private static Set<String> set(String... pkgs) {
        return new HashSet<>(Arrays.asList(pkgs));
    }

    private static final Pattern WORDS = Pattern.compile("(?i)(?:ok|okay|done|save)[.!]?");
    private static final Pattern RESET = Pattern.compile("(?i)reset(?: (?:timer|stopwatch))?[.!]?");
    private static final Pattern CLOCK_WORDS = Pattern.compile("(?i)(?:(?:ok|okay|done|save|next|apply|set|rename)|"
            + "(?:start|stop|pause|resume|reset|cancel)(?: (?:timer|stopwatch))?)[.!]?");
    /** The keyboard's key that goes to the next box or closes the keyboard; never Send, Go, Search or Enter. */
    private static final Pattern KEY_WORDS = Pattern.compile("(?i)(?:next|done)");
    /** An id that says the button does more than its word. */
    private static final Pattern ACTING_ID = Pattern.compile(
            "(?i)send|share|post|publish|delete|remove|reset|erase|invite|call|dial(?!og)|message|sms|pay|buy|allow|grant");
    private static final Pattern RESET_ID = Pattern.compile("(?i)reset");

    /** Other people see or get what is kept here. */
    private static final Pattern PEOPLE = Pattern.compile("(?iu)(?<![\\p{L}\\p{M}\\p{N}])(?:participants?|invit(?:e|ed|es|ing|ations?)|collaborat\\p{L}*|"
            + "share with|shared|sharing|recipients?|comments?)(?![\\p{L}\\p{M}\\p{N}])");

    /** What such a button may say in this app; null when the app isn't one of these. */
    private static Pattern allowed(String pkg) {
        String p = pkg == null ? "" : pkg.trim().toLowerCase(Locale.ROOT);
        return CLOCKS.contains(p) ? CLOCK_WORDS : NOTES.contains(p) ? WORDS : null;
    }

    /**
     * Is this press such an ordinary one? target: what is pressed; hit: what lies under the finger (or null); labels:
     * all the words it is known by; windows: the whole screen; language: the phone's.
     */
    static boolean ordinary(ScreenWalk.N target, ScreenWalk.N hit, List<String> labels, List<ScreenWalk.Win> windows,
                            String language, long deadlineNs) {
        if (target == null || windows == null) return false;
        ScreenWalk.Win keys = keyboard(target, windows);
        Pattern allowed = keys != null ? KEY_WORDS : allowed(target.pkg());
        if (allowed == null || !"en".equals(language) || labels == null || labels.isEmpty()) return false;
        for (String l : labels) if (l == null || !allowed.matcher(l.trim()).matches()) return false;
        for (ScreenWalk.N n : new ScreenWalk.N[]{target, hit, ScreenWalk.press(target), hit == null ? null : ScreenWalk.press(hit)}) {
            if (n == null) continue;
            String id = idName(n);
            // ("Reset" on a timer is that timer's; "OK" that resets is something else)
            if (keys == null && RESET.matcher(labels.get(0).trim()).matches()) id = RESET_ID.matcher(id).replaceAll("");
            if (!target.pkg().equals(n.pkg()) || n.editable() || ScreenWalk.webViewClass(n) || ACTING_ID.matcher(id).find()) return false;
            // (labels leaves out long words)
            for (String s : new String[]{n.words(), n.desc()}) {
                if (s != null && !s.trim().isEmpty() && !allowed.matcher(s.trim()).matches()) return false;
            }
        }
        if (keys == null) return readsPlain(target, target.pkg(), windows, deadlineNs);
        // a key of the keyboard: it acts in the app in front, which must be a clock
        ScreenWalk.Win front = null;
        for (ScreenWalk.Win w : windows) {
            if (w != null && w.type == ScreenDecision.WIN_APPLICATION && w.root != null && !SafetyNet.mayaApp(w.root.pkg())
                    && (front == null || w.layer > front.layer)) front = w;
        }
        return front != null && CLOCKS.contains(front.root.pkg().toLowerCase(Locale.ROOT))
                && readsPlain(null, front.root.pkg(), windows, deadlineNs);
    }

    /** Is this one of the phone's own notes apps? */
    static boolean notes(String pkg) {
        return pkg != null && NOTES.contains(pkg.toLowerCase(Locale.ROOT));
    }

    /**
     * Is the finger on the empty page of a note that is being written? Such a page draws itself and tells no words, so
     * it reads as a big blank. There the finger only puts the cursor, or (held down) opens the app's Paste menu. Only in
     * a notes app, on its front window, beside a box to write in, and with nothing on the page, or in what holds it, that
     * has a name or acts. hit: what lies under the finger; target: what is aimed at, hit or something that holds it.
     */
    static boolean emptyPage(ScreenWalk.N target, ScreenWalk.N hit, List<ScreenWalk.Win> windows, int screenW, int screenH,
                             String language, long deadlineNs) {
        if (hit == null || target == null || windows == null || !"en".equals(language) || !notes(hit.pkg())
                || !ScreenWalk.largeBlank(hit, screenW, screenH)) return false;
        boolean aimed = false;
        ScreenWalk.N top = hit;
        for (ScreenWalk.N n = hit; n != null; n = n.parent()) {
            if (!hit.pkg().equals(n.pkg()) || ScreenWalk.webViewClass(n) || ACTING_ID.matcher(idName(n)).find()) return false;
            if (n.clickable() && !(blank(n.words()) && blank(n.desc()))) return false;
            aimed |= n.sameAs(target);
            top = n;
        }
        return aimed && readsPlain(top, hit.pkg(), windows, deadlineNs) && writes(top, new int[]{ScreenWalk.FILLED_VISIT}, 0);
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /** Is there a box to write in? */
    private static boolean writes(ScreenWalk.N n, int[] left, int depth) {
        if (n == null || --left[0] < 0 || depth > ScreenDecision.MAX_DEPTH) return false;
        if (n.editable() && n.visible()) return true;
        for (int i = 0; i < n.childCount(); i++) if (writes(n.child(i), left, depth + 1)) return true;
        return false;
    }

    /** The keyboard's window, when that is where the thing pressed is; else null. */
    private static ScreenWalk.Win keyboard(ScreenWalk.N target, List<ScreenWalk.Win> windows) {
        ScreenWalk.N top = target;
        for (int i = 0; i < ScreenDecision.MAX_DEPTH + 20 && top.parent() != null; i++) top = top.parent();
        for (ScreenWalk.Win w : windows) {
            if (w != null && w.type == ScreenDecision.WIN_INPUT_METHOD && w.root != null && w.root.sameAs(top)) return w;
        }
        return null;
    }

    /**
     * The app pkg is in front, its windows can be read to the end, and nothing there takes a code or shows that other
     * people see it. target: must be in its front window (null: it is on the keyboard).
     */
    private static boolean readsPlain(ScreenWalk.N target, String pkg, List<ScreenWalk.Win> windows, long deadlineNs) {
        ScreenWalk.Win front = null;
        for (ScreenWalk.Win w : windows) {
            if (w == null || w.type != ScreenDecision.WIN_APPLICATION) continue;
            if (w.root == null) return false;
            if (SafetyNet.mayaApp(w.root.pkg())) continue;
            if ((w.focused || w.active) && !pkg.equals(w.root.pkg())) return false;
            if (front == null || w.layer > front.layer) front = w;
        }
        if (front == null || !pkg.equals(front.root.pkg())) return false;

        boolean pressedThere = target == null;
        int seen = 0;
        for (ScreenWalk.Win w : windows) {
            if (w == null || w.type != ScreenDecision.WIN_APPLICATION || !pkg.equals(w.root.pkg())) continue;
            List<ScreenWalk.N> todo = new ArrayList<>(Arrays.asList(w.root));
            while (!todo.isEmpty()) {
                if (++seen > ScreenWalk.FILLED_VISIT || System.nanoTime() - deadlineNs > 0) return false;
                ScreenWalk.N n = todo.remove(todo.size() - 1);
                if (n.editable() && SafetyNet.secretBox(n.desc(), n.viewId(), n.hint(), n.inputType())) return false;
                if (w == front && !pressedThere && n.sameAs(target)) pressedThere = true;
                if (w == front && n.visible()) {
                    // (what is typed in a note or a label says nothing about the app)
                    for (String s : new String[]{n.editable() ? "" : n.words(), n.desc(), n.hint()}) {
                        if (s != null && PEOPLE.matcher(s).find()) return false;
                    }
                }
                for (int i = 0; i < n.childCount(); i++) {
                    ScreenWalk.N c = n.child(i);
                    if (c == null) return false;
                    todo.add(c);
                }
            }
        }
        return pressedThere;
    }

    private static String idName(ScreenWalk.N n) {
        String id = n.viewId() == null ? "" : n.viewId();
        return id.substring(id.lastIndexOf('/') + 1);
    }

    private PlainOk() {
    }
}
