package app.maya;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Small shared helpers for the You and help screens (N4): scroll position, clipboard, links, counts and licences. */
final class MayaYouUi {
    private MayaYouUi() {
    }

    static ScrollView findFirstScroll(View v) {
        if (v instanceof ScrollView) return (ScrollView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ScrollView found = findFirstScroll(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    static int scrollY(Activity a) {
        View decor = a.getWindow() == null ? null : a.getWindow().getDecorView();
        ScrollView sv = findFirstScroll(decor);
        return sv == null ? 0 : sv.getScrollY();
    }

    /** The scroll position the screen shows right now, or null when there is no ScrollView in the window yet. */
    static Integer liveScroll(Activity a) {
        View decor = a.getWindow() == null ? null : a.getWindow().getDecorView();
        ScrollView sv = findFirstScroll(decor);
        return sv == null ? null : sv.getScrollY();
    }

    static void restoreScroll(View root, int y) {
        if (y <= 0) return;
        final ScrollView sv = findFirstScroll(root);
        if (sv != null) sv.post(() -> sv.scrollTo(0, y));
    }

    static void open(Activity a, Class<?> cls) {
        a.startActivity(new Intent(a, cls));
    }

    static void openSetupPage(Activity a, String page) {
        a.startActivity(new Intent(a, SetupActivity.class).putExtra("page", page));
    }

    static boolean openUrl(Activity a, String url) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static void copy(Context c, String label, String text) {
        ClipboardManager cm = c.getSystemService(ClipboardManager.class);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    /** The chat sessions' snapshot for the automatic count (main thread): the hub's own list, copied at once. */
    static List<Sessions.Session> sessionSnapshot(Context c) {
        try {
            ChatHub hub = ChatHub.get(c);
            return hub == null ? null : new ArrayList<>(hub.sessions.all);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Automatic tasks that are on: enabled notification rules, active schedules and saved routines, from a snapshot
     * taken on the main thread; the files are read off it (review finding 9). null: unknown.
     */
    static Integer automaticOnCount(Context c, List<Sessions.Session> snapshot) {
        try {
            int rules = 0;
            if (Prefs.rulesOn(c)) {
                for (Rules.Rule r : Rules.all(c)) if (r != null && r.on) rules++;
            }
            int plans = 0;
            if (snapshot != null) {
                for (Sessions.Session s : snapshot) {
                    if (s.schedule != null && !s.schedule.paused) plans++;
                    if (s.later != null) plans += s.later.size();
                }
            }
            int routines = Routines.all(c).size();
            return MayaYouLogic.automaticOn(rules, plans, routines);
        } catch (Exception e) {
            return null;
        }
    }

    /** Buddy's credit, the bundled third-party licences and the bundled font licences, as one text. */
    static String licencesText(Context c) {
        StringBuilder b = new StringBuilder();
        b.append(c.getString(R.string.maya_about_licences_buddy)).append("\n\n");
        String third = SetupActivity.licenceText(c);
        if (third != null && !third.trim().isEmpty()) b.append(third.trim()).append("\n\n");
        for (String path : MayaLook.FONT_LICENCES) appendAsset(c, b, path);
        appendAsset(c, b, "fonts/OFL-Geist.txt");
        return b.toString().trim();
    }

    private static void appendAsset(Context c, StringBuilder b, String path) {
        String text = readAsset(c, path);
        if (text == null || text.trim().isEmpty()) return;
        b.append("──────── ").append(path).append(" ────────\n\n").append(text.trim()).append("\n\n");
    }

    private static String readAsset(Context c, String path) {
        try (InputStream in = c.getAssets().open(path)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            return o.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
}
