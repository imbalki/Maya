package app.maya;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * A trial, not a feature: how long does a person wait when a live call (the phone's own voice) goes on over another app?
 * Switched on by hand in the live bar, for that call only, and only over Settings and YouTube; over anything else, and
 * on a screen that takes a password, the call waits with the microphone closed. A few commands are done here, through
 * the same tools and gates as an agent's; anything else is one question to a fast AI with the screen's text, whose
 * answer is said and pointed at: it can't touch anything. Every request leaves one line of times in files/guide-trial.csv.
 *
 * <p>Android lets an accessibility service use the microphone over other apps (the system binds it with its own
 * capabilities), so this needs no foreground service.
 */
final class GuideTrial {
    private static final String MODEL = "deepseek/deepseek-v4.1-flash-1214", FILE = "guide-trial.csv", PREFS = "maya_guide_trial", SPENT = "spent";
    /** The trial stops asking the AI at this many dollars, and counts this much for an answer that doesn't say its cost. */
    private static final float SPEND_LIMIT = 0.25f, SPEND_GUESS = 0.002f;
    /** The screen as last read counts for this long; it is read again this often. */
    private static final long SHOT_LASTS_MS = 1_500, READ_EVERY_MS = 350;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(), files = Executors.newSingleThreadExecutor();

    /** On for this call. */
    private static volatile boolean on;
    /** Counts the requests and the calls: what an older one still brings changes nothing. */
    private static volatile int now;
    private static volatile HttpURLConnection asking;
    private static GuideWords.Turn turn;
    private static final List<String[]> before = new ArrayList<>();

    private GuideTrial() {
    }

    // ------------------------------------------------------------------ on and off

    static boolean on() {
        return on;
    }

    /** The switch in the live bar (main thread); why it can't, or null. */
    static String set(Context c, boolean want) {
        if (want == on) return null;
        if (!want) {
            stop();
            return null;
        }
        MayaService svc = MayaService.get();
        Sessions.Session s = CodexLive.session();
        if (svc == null || s == null || !LiveTalk.on()) return c.getString(R.string.maya_guide_needs_access);
        if (Background.on(c, s.id)) return c.getString(R.string.maya_guide_needs_screen);
        on = true;
        before.clear();
        Thread t = new Thread(() -> watch(svc), "guide-trial");
        t.setDaemon(true);
        t.start();
        LiveTalk.say(c.getString(R.string.maya_guide_hello)); // (the voice is started by the time it's needed)
        return null;
    }

    /** The call begins or ends, or the switch went off (main thread). */
    static void stop() {
        flush();
        on = false;
        shot = null;
        waits();
        synchronized (WAKE) {
            WAKE.notifyAll();
        }
        MayaService svc = MayaService.get();
        if (svc != null && marked) svc.marks().clear();
        marked = false;
        hidePill();
    }

    /** The call waits now (main thread): the AI's answer under way is about a screen that's gone. */
    static void waits() {
        now++;
        HttpURLConnection c = asking;
        asking = null;
        if (c != null) files.execute(c::disconnect);
    }

    // ------------------------------------------------------------------ the screen, read ahead

    /** The screen as last read. at: when that reading began. */
    private static final class Shot {
        long at;
        String app;
        /** False: it takes a password, a PIN or a pattern. */
        boolean safe = true;
        final StringBuilder text = new StringBuilder();
        final List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        int walked;
    }

    private static final Object WAKE = new Object();
    private static volatile Shot shot;
    private static volatile long changedAt;
    private static final Pattern SECRET = Pattern.compile("(?i)lock_?pattern|password_?entry|passcode|pin_?pad|pin_?entry|keypad");

    /** The call may go on without its chat: Settings or YouTube is in front, and nothing on it is secret (main thread). */
    static boolean over() {
        Shot s = shot;
        MayaService svc = MayaService.get();
        return on && s != null && s.safe && SystemClock.elapsedRealtime() - s.at < SHOT_LASTS_MS
                && svc != null && ChatHub.get(svc).runningCount() == 0;
    }

    /** Another window came or went (main thread): only which app is in front is looked at here, the rest is read anew. */
    static void windowsChanged(AccessibilityService svc) {
        if (!on) return;
        changedAt = SystemClock.elapsedRealtime();
        if (front(svc) == null) shot = null;
        synchronized (WAKE) {
            WAKE.notifyAll();
        }
        CodexLive.recheck();
    }

    /** The windows of the trial's app when nothing else is in front of or beside it, else null. */
    private static List<AccessibilityNodeInfo> front(AccessibilityService svc) {
        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        try {
            for (AccessibilityWindowInfo w : svc.getWindows()) {
                if (w.getType() == AccessibilityWindowInfo.TYPE_SYSTEM && (w.isActive() || w.isFocused())) return null; // (the shade, a fingerprint question)
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null || r.getPackageName() == null || GuideWords.app(r.getPackageName().toString()) == null) return null;
                roots.add(r);
            }
        } catch (Exception e) {
            return null;
        }
        return roots.isEmpty() ? null : roots;
    }

    private static void watch(MayaService svc) {
        while (on && MayaService.get() == svc) {
            try {
                Shot s = read(svc);
                // (a window that can't be read for a moment, as it opens: the last reading runs out by itself)
                if (on && s != null) {
                    boolean news = shot == null || shot.safe != s.safe;
                    shot = s;
                    if (news) main.post(CodexLive::recheck);
                }
                synchronized (WAKE) {
                    if (changedAt <= (s == null ? 0 : s.at) || s == null) WAKE.wait(READ_EVERY_MS);
                }
            } catch (InterruptedException e) {
                return;
            } catch (Exception ignored) { // (the screen changed under the reading: again)
                SystemClock.sleep(100);
            }
        }
    }

    private static Shot read(AccessibilityService svc) {
        Shot s = new Shot();
        s.at = SystemClock.elapsedRealtime();
        List<AccessibilityNodeInfo> roots = front(svc);
        if (roots == null) return null;
        s.app = GuideWords.app(roots.get(0).getPackageName().toString());
        for (AccessibilityNodeInfo r : roots) walk(r, s, 0);
        return s;
    }

    private static void walk(AccessibilityNodeInfo n, Shot s, int depth) {
        if (n == null || depth > 60 || !n.isVisibleToUser()) return;
        if (++s.walked > 1500) return;
        String id = n.getViewIdResourceName();
        if (n.isPassword() || id != null && SECRET.matcher(id).find()) {
            s.safe = false;
            return;
        }
        // (what is typed in a box stays out; its hint tells which it is)
        CharSequence t = n.isEditable() ? n.getHintText() : n.getText() != null && n.getText().length() > 0 ? n.getText() : n.getContentDescription();
        String label = t == null ? "" : GuideWords.mask(t.toString().replaceAll("\\s+", " ").trim());
        if (label.length() > 80) label = label.substring(0, 80);
        boolean box = n.isCheckable();
        if ((!label.isEmpty() || box) && s.text.length() < 5000) {
            int last = s.labels.size() - 1;
            if (box || last < 0 || !s.labels.get(last).equals(label)) { // (a row and its text say the same)
                s.text.append(s.nodes.size()).append(' ').append(n.isEditable() ? "box " : box ? n.isChecked() ? "switch, on " : "switch, off "
                        : n.isClickable() ? "button " : "").append(label).append('\n');
                s.nodes.add(n);
                s.labels.add(label);
            }
        }
        for (int i = 0; i < n.getChildCount() && s.safe; i++) walk(n.getChild(i), s, depth + 1);
    }

    // ------------------------------------------------------------------ the moments of a request (main thread, but acted)

    static void listening() {
        if (!on) return;
        flush();
        turn = new GuideWords.Turn();
        turn.begun = SystemClock.elapsedRealtime();
        if (over()) warm();
    }

    static void level(float v) {
        if (turn != null) turn.level(v, SystemClock.elapsedRealtime());
    }

    static void partial() {
        if (turn != null && turn.words == 0) turn.partial = SystemClock.elapsedRealtime();
    }

    static void micEnded() {
        if (turn != null && turn.micEnd == 0) turn.micEnd = SystemClock.elapsedRealtime();
    }

    static void words() {
        if (turn != null && turn.words == 0) turn.words = SystemClock.elapsedRealtime();
    }

    static void sound() {
        if (turn != null && turn.sent != 0 && turn.sound == 0) turn.sound = SystemClock.elapsedRealtime();
    }

    /** Maya's touch, scroll or button press has just been made (the tool's thread); its look at the result comes after. */
    static void acted() {
        GuideWords.Turn t = turn;
        if (on && t != null && t.sent != 0 && !t.ai) t.acted = SystemClock.elapsedRealtime();
    }

    /** Writes the request's line, once; only requests made over the two apps have one. */
    private static void flush() {
        final GuideWords.Turn t = turn;
        turn = null;
        MayaService svc = MayaService.get();
        if (t == null || t.sent == 0 || svc == null) return;
        final String row = t.row(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date()));
        final File f = new File(svc.getFilesDir(), FILE);
        files.execute(() -> {
            boolean first = !f.exists();
            try (FileOutputStream o = new FileOutputStream(f, true)) {
                o.write(((first ? GuideWords.HEADER : "") + row).getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        });
    }

    // ------------------------------------------------------------------ what was said

    /** What the person said over one of the two apps (main thread). It is a command, or goes to the AI. */
    static void take(Sessions.Session s, String said) {
        final MayaService svc = MayaService.get();
        final int id = ++now;
        if (turn == null) turn = new GuideWords.Turn();
        final GuideWords.Turn t = turn;
        words();
        final Shot seen = shot;
        t.app = seen.app;
        if (marked) svc.marks().clear();
        marked = false;
        ChatHub.get(svc).note(s, Bubble.Kind.USER, said);
        final GuideWords.Command c = GuideWords.command(said);
        t.ai = c == null;
        t.sent = SystemClock.elapsedRealtime();
        svc.allowControl(); // (the person asks for something new, as with a message)
        if (c != null) worker.execute(() -> act(svc, s, c, id, t));
        else worker.execute(() -> ask(svc, s, said, seen, id, t));
    }

    /** One command, through the agent's own tools and all their gates; a card it needs is answered with a tap. */
    private static void act(MayaService svc, Sessions.Session s, GuideWords.Command c, int id, GuideWords.Turn t) {
        int say = 0;
        McpServer.CALLER_CHAT.set(s.id);
        try {
            Tools.runStarted(s.id); // (each is asked for by the person: no loop to stop)
            JSONObject r;
            switch (c.what) {
                case SCROLL_DOWN:
                case SCROLL_UP:
                    r = svc.callTool("scroll", new JSONObject().put("direction", c.what == GuideWords.Do.SCROLL_UP ? "up" : "down"));
                    break;
                case BACK:
                case HOME:
                    r = svc.callTool("press", new JSONObject().put("button", c.what == GuideWords.Do.BACK ? "back" : "home"));
                    break;
                default:
                    int item = GuideWords.match(text(svc.callTool("read_screen", new JSONObject())), c.on);
                    if (item < 0) {
                        r = null;
                        say = item == GuideWords.SEVERAL ? R.string.maya_guide_several : R.string.maya_guide_not_found;
                    } else r = svc.callTool("tap", new JSONObject().put("element", item));
            }
            if (r != null && !text(r).matches("(?s)(?:Tapped|Clicked|Pressed|Scrolled).*")) say = R.string.maya_guide_not_done;
        } catch (Exception e) {
            say = R.string.maya_guide_not_done;
        } finally {
            McpServer.CALLER_CHAT.remove();
        }
        final int tell = say;
        main.post(() -> {
            t.done = SystemClock.elapsedRealtime();
            if (id != now) return;
            if (tell != 0) say(svc, s, svc.getString(tell));
            CodexLive.guided();
        });
    }

    private static String text(JSONObject r) {
        JSONArray a = r == null ? null : r.optJSONArray("content");
        JSONObject first = a == null ? null : a.optJSONObject(0);
        return first == null ? "" : first.optString("text").trim();
    }

    private static void say(Context c, Sessions.Session s, String what) {
        ChatHub.get(c).note(s, Bubble.Kind.MAYA, CodexLive.VOICE_MARK + what);
        LiveTalk.say(what);
    }

    // ------------------------------------------------------------------ the AI

    private static Providers.P service() {
        for (Providers.P p : Providers.all()) if (!p.off && Connections.isOpenRouter(p)) return p;
        return null;
    }

    private static volatile long warmAt;

    /** While the person talks: the connection is opened, so that the question doesn't wait for it. Costs nothing. */
    private static void warm() {
        final MayaService svc = MayaService.get();
        if (svc == null || SystemClock.elapsedRealtime() - warmAt < 45_000) return;
        warmAt = SystemClock.elapsedRealtime();
        files.execute(() -> {
            try {
                Providers.P p = service();
                if (p == null) return;
                HttpURLConnection c = open(svc, p, Connections.url(p, "chat").replaceAll("/chat/completions$", "/key"));
                try (InputStream in = c.getInputStream()) {
                    byte[] b = new byte[4096];
                    while (in.read(b) > 0) ; // (read to its end, it can be used again)
                }
            } catch (Exception ignored) {
            }
        });
    }

    private static HttpURLConnection open(Context c, Providers.P p, String url) throws Exception {
        String key = Secrets.get(c, Providers.secretName(p.id));
        if (key == null || key.isEmpty()) throw new Exception("no key");
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8_000);
        h.setReadTimeout(15_000);
        h.setRequestProperty("Authorization", "Bearer " + key);
        return h;
    }

    /** One question, one answer: it's said as it comes, and what it names is marked. */
    private static void ask(MayaService svc, Sessions.Session s, String said, Shot seen, int id, GuideWords.Turn t) {
        SharedPreferences prefs = svc.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Providers.P p = service();
        if (p == null || prefs.getFloat(SPENT, 0) >= SPEND_LIMIT) {
            fail(svc, s, id, p == null ? R.string.maya_guide_no_key : R.string.maya_guide_spent);
            return;
        }
        Shot fresh = seen;
        // (the screen changed since it was read ahead: the answer would be about the old one)
        if (seen.at < changedAt || SystemClock.elapsedRealtime() - seen.at > SHOT_LASTS_MS) {
            fresh = read(svc);
            if (fresh == null || !fresh.safe) {
                fail(svc, s, id, R.string.maya_guide_moved);
                return;
            }
        }
        final Shot on = fresh;
        StringBuilder all = new StringBuilder();
        double cost = -1;
        boolean asked = false;
        HttpURLConnection h = null;
        try {
            JSONArray m = new JSONArray().put(message("system", GuideWords.SYSTEM));
            synchronized (before) {
                for (String[] b : before) m.put(message("user", b[0])).put(message("assistant", b[1]));
            }
            m.put(message("user", "App: " + on.app + "\nItems on the screen:\n" + Untrusted.defuse(on.text.toString()) + "\nThe person said: " + said));
            JSONObject body = new JSONObject().put("model", MODEL).put("messages", m).put("stream", true).put("max_tokens", 120).put("temperature", 0)
                    .put("reasoning", new JSONObject().put("effort", "none")) // (it thinks at length otherwise)
                    .put("usage", new JSONObject().put("include", true))
                    .put("provider", new JSONObject().put("sort", "latency").put("data_collection", "deny"));
            h = open(svc, p, Connections.url(p, "chat"));
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json");
            asking = h;
            if (id != now) return;
            asked = true;
            try (java.io.OutputStream o = h.getOutputStream()) {
                o.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            warmAt = SystemClock.elapsedRealtime();
            if (h.getResponseCode() != 200) {
                asked = false; // (refused: nothing to pay)
                throw new Exception("refused");
            }
            boolean marked = false;
            int read = 0; // how much of the sentence is with the voice already
            try (BufferedReader in = new BufferedReader(new InputStreamReader(h.getInputStream(), StandardCharsets.UTF_8))) {
                for (String l; id == now && (l = in.readLine()) != null; ) {
                    if (!l.startsWith("data: {")) continue;
                    JSONObject j = new JSONObject(l.substring(6));
                    if (j.has("error")) throw new Exception("error");
                    JSONObject u = j.optJSONObject("usage");
                    if (u != null && u.has("cost")) cost = u.optDouble("cost");
                    JSONArray ch = j.optJSONArray("choices");
                    JSONObject d = ch == null || ch.length() == 0 ? null : ch.getJSONObject(0).optJSONObject("delta");
                    String more = d == null || d.isNull("content") ? "" : d.optString("content");
                    if (more.isEmpty()) continue;
                    if (t.first == 0) t.first = SystemClock.elapsedRealtime();
                    all.append(more);
                    String sentence = GuideWords.said(all.toString(), false);
                    if (sentence == null) continue;
                    if (!marked) {
                        marked = true;
                        mark(svc, on, GuideWords.item(all.toString()), id, t);
                    }
                    int cut = GuideWords.cut(sentence.substring(read), read == 0);
                    if (cut > 0) {
                        voice(sentence.substring(read, read + cut), id);
                        read += cut;
                    }
                }
            }
            if (id != now) return;
            String sentence = GuideWords.said(all.toString(), true);
            if (sentence.trim().isEmpty()) throw new Exception("nothing");
            if (!marked) mark(svc, on, GuideWords.item(all.toString()), id, t);
            voice(sentence.substring(read), id);
            final String whole = sentence.trim();
            synchronized (before) { // (the last two, for "and then?")
                before.add(new String[]{said, whole});
                while (before.size() > 2) before.remove(0);
            }
            main.post(() -> {
                if (id != now) return;
                ChatHub.get(svc).note(s, Bubble.Kind.MAYA, CodexLive.VOICE_MARK + whole);
                CodexLive.guided();
            });
        } catch (Exception e) {
            fail(svc, s, id, R.string.maya_guide_no_answer);
        } finally {
            if (asking == h) asking = null;
            if (asked) prefs.edit().putFloat(SPENT, prefs.getFloat(SPENT, 0) + (cost >= 0 ? (float) cost : SPEND_GUESS)).apply();
        }
    }

    private static JSONObject message(String role, String text) throws Exception {
        return new JSONObject().put("role", role).put("content", text);
    }

    private static void voice(String part, int id) {
        if (part.trim().isEmpty()) return;
        main.post(() -> {
            if (id != now) return;
            LiveTalk.say(part);
            CodexLive.tick(); // (at once, not at the next look)
        });
    }

    private static void fail(MayaService svc, Sessions.Session s, int id, int why) {
        main.post(() -> {
            if (id != now) return;
            say(svc, s, svc.getString(why));
            CodexLive.guided();
        });
    }

    private static boolean marked;

    /** "Tap here", on the item the answer names, if it is still there and still says the same. */
    private static void mark(MayaService svc, Shot on, int item, int id, GuideWords.Turn t) {
        if (item < 0 || item >= on.nodes.size()) return;
        final AccessibilityNodeInfo n = on.nodes.get(item);
        final String was = String.valueOf(n.getText()) + n.getContentDescription();
        if (!n.refresh() || !n.isVisibleToUser() || !was.equals(String.valueOf(n.getText()) + n.getContentDescription())) return;
        final Rect r = new Rect();
        n.getBoundsInScreen(r);
        if (r.isEmpty()) return;
        main.post(() -> {
            if (id != now || !over()) return;
            svc.marks().show(Collections.singletonList(new Marks.Mark(n, n.isCheckable() ? n : null, r, svc.getString(R.string.maya_guide_tap_here))),
                    "box", 60_000, null);
            marked = true;
            t.done = SystemClock.elapsedRealtime();
        });
    }

    // ------------------------------------------------------------------ the sign on the screen: microphone on or off, and End

    private static LinearLayout pill;
    private static WindowManager.LayoutParams pillAt;
    private static TextView pillText;
    private static View pillDot;

    /** Shown whenever the call goes on without its chat in front (main thread). */
    static void paint(boolean chatInFront, boolean micOpen, String status) {
        MayaService svc = MayaService.get();
        if (!on || chatInFront || svc == null) {
            hidePill();
            return;
        }
        if (pill == null) showPill(svc);
        if (pill == null) return;
        String t = svc.getString(micOpen ? R.string.maya_guide_mic_on : R.string.maya_guide_mic_off) + " · " + status;
        if (t.contentEquals(pillText.getText())) return;
        pillText.setText(t);
        pillDot.setBackground(Ui.oval(micOpen ? VoiceBar.REC_RED : Ui.MUTED));
    }

    private static void showPill(MayaService svc) {
        LinearLayout v = Ui.row(svc);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPaddingRelative(Ui.dp(svc, 8), Ui.dp(svc, 4), Ui.dp(svc, 6), Ui.dp(svc, 4));
        v.setBackground(Ui.outlined(svc, Ui.CARD, 26, VoiceBar.REC_RED, 1));
        ImageView bird = new ImageView(svc);
        bird.setImageResource(R.drawable.maya_birdie_listen);
        v.addView(bird, new LinearLayout.LayoutParams(Ui.dp(svc, 32), Ui.dp(svc, 32)));
        pillDot = new View(svc);
        LinearLayout.LayoutParams dot = new LinearLayout.LayoutParams(Ui.dp(svc, 10), Ui.dp(svc, 10));
        dot.setMarginStart(Ui.dp(svc, 6));
        dot.setMarginEnd(Ui.dp(svc, 6));
        v.addView(pillDot, dot);
        pillText = Ui.text(svc, "", 13, Ui.TEXT);
        pillText.setMaxLines(2);
        v.addView(pillText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        android.widget.Button end = Ui.button(svc, svc.getString(R.string.live_end), false);
        end.setTextColor(Ui.ERR);
        end.setOnClickListener(x -> CodexLive.end(null));
        v.addView(end, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(svc, 44)));
        v.setOnClickListener(x -> CodexLive.tapped()); // (as on the live bar: the person's turn)
        pillAt = new WindowManager.LayoutParams(Ui.dp(svc, 320), WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        pillAt.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        pillAt.y = Ui.dp(svc, 4);
        try {
            svc.getSystemService(WindowManager.class).addView(v, pillAt);
            pill = v;
        } catch (Exception e) { // no sign, no listening over other apps
            on = false;
            shot = null;
        }
    }

    private static void hidePill() {
        if (pill == null) return;
        try {
            pill.getContext().getSystemService(WindowManager.class).removeView(pill);
        } catch (Exception ignored) {
        }
        pill = null;
    }

    /** Maya's own tap goes through the sign to what lies under it (main thread). */
    static void setPassThrough(boolean through) {
        if (pill == null) return;
        pillAt.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | (through ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0);
        try {
            pill.getContext().getSystemService(WindowManager.class).updateViewLayout(pill, pillAt);
        } catch (Exception ignored) {
        }
    }
}
