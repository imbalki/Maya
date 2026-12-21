package app.maya;

import app.maya.run.WorkMode;
import android.content.Context;
import android.content.pm.PackageManager;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Background mode: a chat's agent works on an invisible display of its own, so the user keeps their screen, their
 * keyboard and their Back button. Android lets only the shell user make such a display, so Maya pairs with the
 * phone's own Wireless debugging once (adb, run in Maya's Linux) and starts a small helper as the shell user (see
 * Shell). From then on Maya talks to the helper directly; adb is needed again only to start it after a reboot or an
 * update.
 *
 * The phone tools ask here which display a chat works on (display), and send the helper what the accessibility
 * service can only do on the real screen: touches, Back, opening an app, a picture.
 */
final class Background {
    /** In front of a chat's id: the bubble's live picture is that chat's background screen, not a browser tab. */
    static final String KEY = "bg:";
    /** Where the helper listens (this phone only). */
    static final int PORT = 8771;
    /** Where the helper's own output goes (the shell user's folder): read back when it doesn't start. */
    private static final String LOG = "/data/local/tmp/maya-helper.log";
    /** Maya's adb keeps a server of its own: another app's (Termux's) on the usual port has other keys. */
    private static final String ADB = "export HOME=/root ANDROID_ADB_SERVER_PORT=5138; ";
    private static final String SECURE = "android.permission.WRITE_SECURE_SETTINGS";

    /** Set up, step by step; the screen shows it. */
    enum Step {IDLE, INSTALLING, WAITING, PAIRING, STARTING, READY, FAILED}

    private static volatile Step step = Step.IDLE;
    private static volatile String detail = "";
    private static volatile Runnable listener;
    private static volatile long waitUntil;
    /** chat → the id of its display, while the helper has one for it. */
    private static final Map<String, Integer> displays = new ConcurrentHashMap<>();
    private static final Object starting = new Object();

    private Background() {
    }

    static final class Unavailable extends Exception {
        Unavailable(String why) {
            super(why);
        }
    }

    // ------------------------------------------------------------------ which chats, which display

    /** Paired with this phone's Wireless debugging: background mode can be used. */
    static boolean setUp(Context c) {
        return Prefs.backgroundPaired(c);
    }

    /**
     * The hidden screen of sessions outside Maya (an agent in Termux, or on a PC over Tailscale): they have no chat,
     * so they share this one, when the user switched it on (Prefs.outsideBackground). It closes after OUTSIDE_IDLE_MS
     * without a call. A step for the user's own eyes brings its app to the real screen, and the session then works
     * there until it has been idle that long.
     */
    static final String OUTSIDE = "outside";
    /** The hidden screen of routines started from Settings → Routines (an outside screen: no chat of their own). */
    static final String ROUTINES = OUTSIDE + "-routines";
    private static final long OUTSIDE_IDLE_MS = 10 * 60_000L;
    /** When each outside screen's session last made a call, and which of them work on the real screen for now. */
    private static final java.util.Map<String, Long> outsideUsed = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> outsideOnScreen = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** The outside session making this call (read on its thread), or null for a chat's agent. */
    static String outsideCaller() {
        String k = McpServer.CALLER_KEY.get();
        return outside(k) ? k : null;
    }

    /** A hidden screen of sessions outside Maya: OUTSIDE (this phone's own terminal) or OUTSIDE-<computer>. */
    static boolean outside(String key) {
        return key != null && (key.equals(OUTSIDE) || key.startsWith(OUTSIDE + "-"));
    }

    /** own: the calls of its own the asker is in (its own call doesn't make it busy). */
    private static boolean idle(String key, int own) {
        java.util.concurrent.atomic.AtomicInteger busy = outsideBusy.get(key);
        if (busy != null && busy.get() > own) return false; // another call still going (a card waiting): it stays
        Long at = outsideUsed.get(key);
        return at == null || System.currentTimeMillis() - at > OUTSIDE_IDLE_MS;
    }

    /** An outside session working on the real screen (not its hidden one) now. */
    static boolean outsideWorkingOnRealScreen() {
        for (String k : outsideActive()) if (!outsideHidden(k)) return true;
        return false;
    }

    /** Does a call for this key (a chat id, or an outside key) work on a hidden screen? */
    static boolean onFor(Context c, String key) {
        if (!outside(key)) return on(c, key);
        if (!WorkMode.supported()) return false; // (PC-2: Android 13+ only)
        // (asked from within the session's call, which counts as one going)
        if (outsideOnScreen.contains(key) && idle(key, 1)) outsideOnScreen.remove(key);
        return !outsideOnScreen.contains(key) && setUp(c) && (ROUTINES.equals(key) || Prefs.outsideBackground(c));
    }

    /** An outside session made a call: its hidden screen (or its turn on the real one) lasts a while longer. */
    static void outsideUsed(String key) {
        outsideUsed.put(key, System.currentTimeMillis());
    }

    /** An outside session counts as working (the Sessions tab, the "working" notification) this long after its last call. */
    static final long OUTSIDE_WORKING_MS = 60_000;
    /** After the user stops an outside session, its calls are refused this long (the agent should stop and ask). */
    private static final long OUTSIDE_STOP_MS = 60_000;
    private static final java.util.Map<String, Long> outsideStopped = new java.util.concurrent.ConcurrentHashMap<>();

    /** Each outside session's calls still going (one can wait minutes on a card or a phone command). */
    private static final java.util.Map<String, java.util.concurrent.atomic.AtomicInteger> outsideBusy =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** An outside session's call starts (+1) or ends (-1), around the whole call (Tools.call). */
    static void outsideCall(String key, int delta) {
        outsideBusy.computeIfAbsent(key, k -> new java.util.concurrent.atomic.AtomicInteger()).addAndGet(delta);
    }

    /**
     * The outside sessions at work on the phone, most recent first: a call in the last minute, a call still going
     * (waiting on a card, say), or a hidden screen still open.
     */
    static java.util.List<String> outsideWorking() {
        return outsideSessions(true);
    }

    /** As above, without the ones whose only sign is an open screen: those really at work (notification, pager). */
    static java.util.List<String> outsideActive() {
        return outsideSessions(false);
    }

    private static java.util.List<String> outsideSessions(boolean withScreens) {
        long now = System.currentTimeMillis();
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (java.util.Map.Entry<String, Long> e : outsideUsed.entrySet())
            if (now - e.getValue() < OUTSIDE_WORKING_MS) keys.add(e.getKey());
        // (a call still going counts once the session has used the phone: browser_* calls alone don't touch it)
        for (java.util.Map.Entry<String, java.util.concurrent.atomic.AtomicInteger> e : outsideBusy.entrySet())
            if (e.getValue().get() > 0 && outsideUsed.containsKey(e.getKey())) keys.add(e.getKey());
        if (withScreens) for (String k : displays.keySet()) if (outside(k)) keys.add(k);
        // a stopped one isn't at work, even while a call it made before the Stop (a long wait) is still returning
        for (java.util.Map.Entry<String, Long> e : outsideStopped.entrySet()) if (e.getValue() > now) keys.remove(e.getKey());
        java.util.List<String> l = new java.util.ArrayList<>(keys);
        l.sort((a, b) -> Long.compare(outsideLastCall(b), outsideLastCall(a)));
        return l;
    }

    /**
     * An outside session that used the phone on the real screen within ms (and wasn't stopped): it may tap there again
     * after thinking a while, so the user's touch still pauses it (see MayaService.onScreenTouched).
     */
    static boolean outsideOnRealScreenWithin(long ms) {
        long now = System.currentTimeMillis();
        for (java.util.Map.Entry<String, Long> e : outsideUsed.entrySet()) {
            Long stop = outsideStopped.get(e.getKey());
            if (now - e.getValue() < ms && !outsideHidden(e.getKey()) && (stop == null || stop <= now)) return true;
        }
        return false;
    }

    /** Is this outside session among outsideActive() (without building that list)? */
    static boolean outsideIsActive(String key) {
        long now = System.currentTimeMillis();
        Long stop = outsideStopped.get(key);
        if (stop != null && stop > now) return false;
        Long used = outsideUsed.get(key);
        java.util.concurrent.atomic.AtomicInteger busy = outsideBusy.get(key);
        return used != null && (now - used < OUTSIDE_WORKING_MS || busy != null && busy.get() > 0);
    }

    /** When this outside session last made a call (0: never). */
    static long outsideLastCall(String key) {
        Long t = outsideUsed.get(key);
        return t == null ? 0 : t;
    }

    /** Does this outside session work on its hidden screen right now (rather than on the real one)? */
    static boolean outsideHidden(String key) {
        return displays.containsKey(key);
    }

    /** Who an outside session is: the paired computer's name, or this phone's own terminal. */
    static String outsideName(Context c, String key) {
        if (OUTSIDE.equals(key)) return c.getString(R.string.outside_terminal);
        if (ROUTINES.equals(key)) return c.getString(R.string.routines_title);
        String id = key == null ? "" : key.substring(OUTSIDE.length() + 1);
        String known = names.get(id); // asked on every repaint: the paired list is read once per computer
        if (known != null) return known;
        for (Tailnet.Device d : Tailnet.devices(c)) {
            if (!d.id.equals(id)) continue;
            names.put(id, d.name);
            return d.name;
        }
        String unknown = c.getString(R.string.outside_computer); // no longer paired: not looked up again
        names.put(id, unknown);
        return unknown;
    }

    private static final java.util.Map<String, String> names = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The user stopped an outside session (the Sessions tab, or Stop on the "working" notification): its hidden screen
     * closes, its waiting cards are denied, and its calls are refused for a minute, which tells the agent to stop.
     */
    static void stopOutside(MayaService svc, String key) {
        outsideStopped.put(key, System.currentTimeMillis() + OUTSIDE_STOP_MS);
        outsideUsed.remove(key);
        outsideOnScreen.remove(key);
        close(svc, key);
        svc.runOnMain(() -> {
            if (svc.bubble() != null) svc.bubble().denyFrom(key);
            svc.outsideChanged();
        });
    }

    /** What a stopped outside session's call is told, or null when it isn't stopped. */
    static String outsideStopped(String key) {
        Long until = outsideStopped.get(key);
        if (until == null) return null;
        if (System.currentTimeMillis() > until) {
            outsideStopped.remove(key);
            return null;
        }
        return "STOPPED: the user stopped your work on the phone from Maya. Don't use the phone tools now; stop and ask "
                + "the user what they want.";
    }

    /** An outside session's app comes to the real screen; the session works there from now on (see onFor). */
    static String bringOutsideToScreen(MayaService svc, String key) {
        String pkg = appOn(svc, key);
        android.content.Intent launch = pkg == null ? null : svc.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch != null && launch.getComponent() != null) {
            try {
                call(svc, "show\t" + launch.getComponent().flattenToString());
            } catch (IOException ignored) {
            }
        }
        outsideOnScreen.add(key);
        close(svc, key);
        return launch == null ? null : pkg;
    }

    /** Does this chat work in the background (its switch is on and the phone is set up for it)? */
    static boolean on(Context c, String chat) {
        // PC-2, UX-4: the hidden screen only on Android 13+ (its display flags); older phones always work as Watch
        if (chat == null || !WorkMode.supported() || !setUp(c)) return false;
        Sessions.Session s = ChatHub.get(c).sessions.find(chat);
        return s != null && s.background;
    }

    /**
     * The display the chat works on, made now if it has none (and the helper started if it isn't running). Called for
     * every phone tool of a background chat, which also tells the helper the display is still in use.
     */
    static int display(Context c, String chat) throws Unavailable {
        DisplayMetrics m = c.getResources().getDisplayMetrics();
        String open = "open\t" + chat + "\t" + m.widthPixels + "\t" + m.heightPixels + "\t" + m.densityDpi;
        String id;
        try {
            id = call(c, open);
        } catch (IOException e) {
            String why = start(c);
            if (why != null) throw new Unavailable(why);
            try {
                id = call(c, open);
            } catch (IOException e2) {
                throw new Unavailable(String.valueOf(e2.getMessage()));
            }
        }
        int d = Integer.parseInt(id.trim());
        TakeOver.watchFrom(c); // (the user opening this chat's app themselves pauses it, see TakeOver)
        displays.put(chat, d);
        keepAlive(c.getApplicationContext());
        HiddenMute.check(c); // an app that starts playing there stays quiet
        return d;
    }

    /** hasApp's last answers, per chat {when, yes}, and the chats being looked at now. */
    private static final Map<String, long[]> hasAppSeen = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> hasAppLooking = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final ExecutorService hasAppPool = Executors.newSingleThreadExecutor();

    /**
     * An app is on the chat's hidden screen now (one it opened and left, or none yet: no). Never blocks: the answer
     * looked at last (within a second or so), and a fresh look in the background when it's older. Looking means asking
     * the app on that screen for its window, which waits as long as that app is busy, and its callers (the chat screen,
     * the team panel, the page's chat) run on the main thread: there it held the whole app up.
     */
    static boolean hasApp(String chat) {
        final int d = displayOf(chat);
        final MayaService svc = MayaService.get();
        if (d == Display.DEFAULT_DISPLAY || svc == null) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        long[] seen = hasAppSeen.get(chat);
        if ((seen == null || now - seen[0] >= 1000) && hasAppLooking.add(chat)) {
            hasAppPool.execute(() -> {
                try {
                    boolean yes = hasAppNow(svc, d);
                    hasAppSeen.put(chat, new long[]{android.os.SystemClock.elapsedRealtime(), yes ? 1 : 0});
                } finally {
                    hasAppLooking.remove(chat);
                }
            });
        }
        return seen != null && seen[1] == 1;
    }

    private static boolean hasAppNow(MayaService svc, int d) {
        try {
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> l = svc.getWindowsOnAllDisplays().get(d);
            if (l != null) for (android.view.accessibility.AccessibilityWindowInfo w : l) {
                android.view.accessibility.AccessibilityNodeInfo r = w.getRoot();
                if (w.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && r != null
                        && r.getPackageName() != null) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** The chat's display if it has one right now, else the real screen's id. Doesn't make one. */
    static int displayOf(String chat) {
        Integer d = chat == null ? null : displays.get(chat);
        return d == null ? Display.DEFAULT_DISPLAY : d;
    }

    /** The chats (and outside sessions) that have a hidden screen now. */
    static List<String> hiddenChats() {
        return new ArrayList<>(displays.keySet());
    }

    /** The chat's display goes, with what's on it. */
    static void close(Context c, String chat) {
        boolean had = displays.remove(chat) != null;
        TakeOver.closed(chat); // (after: a look() under way finds no display for it, and stores nothing new)
        if (!had) return;
        HiddenMute.check(c); // its apps are heard again
        new Thread(() -> {
            try {
                call(c, "close\t" + chat);
            } catch (IOException ignored) {
            }
        }).start();
    }

    /**
     * The chat's run ended: its display sleeps until the next tool call wakes it. An app left awake there counts as
     * on screen, so a messenger would mark new messages read and post no notification (which notification rules wait
     * for).
     */
    static void rest(final Context c, final String chat) {
        if (!displays.containsKey(chat)) return;
        new Thread(() -> {
            try {
                call(c, "rest\t" + chat);
            } catch (IOException ignored) {
            }
        }).start();
    }

    /** What the chat's display shows, as JPEG (maxWidth 0: full size); null when there's nothing to show. */
    static byte[] frame(Context c, String chat, int maxWidth, int quality) {
        if (!displays.containsKey(chat)) return null;
        try {
            byte[] b = request(c, "frame\t" + chat + "\t" + maxWidth + "\t" + quality);
            return b.length == 0 ? null : b;
        } catch (IOException e) {
            if (String.valueOf(e.getMessage()).contains("no display")) displays.remove(chat); // let go after idling
            return null;
        }
    }

    /** One finger along the points on the chat's display, in that time (a tap or a long press: one point). */
    static boolean gesture(Context c, String chat, List<float[]> points, long ms) {
        if (points.isEmpty()) return false;
        StringBuilder b = new StringBuilder("gesture\t").append(chat).append('\t').append(ms);
        for (float[] xy : points) b.append('\t').append(Math.round(xy[0])).append(',').append(Math.round(xy[1]));
        try {
            call(c, b.toString());
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** The app in front on the chat's display (its package), or null. */
    static String appOn(MayaService svc, String chat) {
        int d = displayOf(chat);
        if (d == Display.DEFAULT_DISPLAY) return null;
        List<AccessibilityWindowInfo> ws = svc.getWindowsOnAllDisplays().get(d);
        AccessibilityWindowInfo top = null;
        if (ws != null) for (AccessibilityWindowInfo w : ws)
            if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && (top == null || w.getLayer() > top.getLayer())) top = w;
        AccessibilityNodeInfo root = top == null ? null : top.getRoot();
        return root == null || root.getPackageName() == null ? null : root.getPackageName().toString();
    }

    /**
     * "Show on my screen": the app the chat works in comes to the real screen, the chat's display goes and the chat
     * works on the real screen from here on. Returns the app's package, or null when the display was empty. Not for
     * the main thread (it talks to the helper).
     */
    static String bringToScreen(MayaService svc, Sessions.Session ses) {
        String pkg = appOn(svc, ses.id);
        android.content.Intent launch = pkg == null ? null : svc.getPackageManager().getLaunchIntentForPackage(pkg);
        // the chat's own task, by its id: a relaunch brought up the user's own copy of the app instead of the page the
        // agent opened by a link (see TakeOver); only when that fails, the relaunch as before
        boolean moved = false;
        // (not a take-over: TakeOver's watch would see the chat's task arrive on the user's screen and pause the chat)
        boolean mine = TakeOver.BUSY.add(ses.id);
        try {
            try {
                moved = TakeOver.moveToUser(svc, displayOf(ses.id));
            } catch (Unavailable ignored) {
            }
            if (!moved && !TakeOver.active(ses.id) && launch != null && launch.getComponent() != null) {
                try {
                    call(svc, "show\t" + launch.getComponent().flattenToString());
                } catch (IOException ignored) {
                }
            }
            if (displays.remove(ses.id) != null) {
                try {
                    call(svc, "close\t" + ses.id);
                } catch (IOException ignored) {
                }
            }
            TakeOver.release(svc, ses.id); // (one taken over is on the user's screen already: its bar goes)
            TakeOver.closed(ses.id);
        } finally {
            if (mine) TakeOver.BUSY.remove(ses.id);
        }
        HiddenMute.check(svc); // on the user's screen, the app is heard again
        svc.runOnMain(() -> ChatHub.get(svc).setBackground(ses, false));
        return launch == null ? null : pkg;
    }

    /** Displays of chats that are still at work stay, however long the agent thinks or a card waits (see Shell.IDLE_MS). */
    private static java.util.concurrent.ScheduledExecutorService keeper;

    private static synchronized void keepAlive(final Context c) {
        if (keeper != null) return;
        keeper = Executors.newSingleThreadScheduledExecutor();
        keeper.scheduleWithFixedDelay(() -> {
            for (String chat : new ArrayList<>(displays.keySet())) {
                if (outside(chat)) { // no run to end it: it goes after a while without calls, or when switched off
                    if (idle(chat, 0) || !Prefs.outsideBackground(c)) {
                        close(c, chat);
                    } else {
                        try {
                            call(c, "keep\t" + chat);
                        } catch (IOException e) {
                            displays.remove(chat);
                        }
                    }
                    continue;
                }
                Sessions.Session s = ChatHub.get(c).sessions.find(chat);
                if (s == null || !s.background) {
                    close(c, chat);
                } else if (s.running) {
                    try {
                        call(c, "keep\t" + chat);
                    } catch (IOException e) {
                        displays.remove(chat); // the helper let it go, or is gone itself
                    }
                }
            }
        }, 2, 2, TimeUnit.MINUTES);
    }

    // ------------------------------------------------------------------ the helper

    /** One request to the helper: its answer without the "OK ", or an IOException saying what went wrong. */
    static String call(Context c, String command) throws IOException {
        return new String(request(c, command), StandardCharsets.UTF_8);
    }

    private static byte[] request(Context c, String command) throws IOException {
        return request(c, command, 70_000);
    }

    private static byte[] request(Context c, String command, int waitMs) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 1500);
            s.setSoTimeout(waitMs);
            s.getOutputStream().write((Prefs.backgroundToken(c) + "\n" + command + "\n").getBytes(StandardCharsets.UTF_8));
            s.getOutputStream().flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            for (int ch; (ch = in.read()) >= 0 && ch != '\n'; ) head.write(ch);
            String line = new String(head.toByteArray(), StandardCharsets.UTF_8);
            if (!line.startsWith("OK")) {
                String why = line.startsWith("ERR ") ? line.substring(4) : "no answer";
                // the hidden screen went dark with the phone's own: such a phone (a Pixel 6a, issue #91). Kept, so
                // "Keep the screen on while it works" holds the screen for a background chat there, also locked
                if (why.contains("sleeps and wakes")) {
                    Prefs.setBackgroundSharedPower(c);
                    why += ". With \"Keep the screen on while it works\" on for the chat (Chat options), Maya keeps the "
                            + "screen on while the chat works, also while the phone is locked, so it doesn't go dark mid-task";
                }
                throw new IOException(why);
            }
            String rest = line.length() > 3 ? line.substring(3) : "";
            if (!command.startsWith("frame\t") && !command.startsWith("exec\t")) return rest.getBytes(StandardCharsets.UTF_8);
            int n = Integer.parseInt(rest.trim());
            byte[] body = new byte[n];
            for (int at = 0, r; at < n; at += r) {
                r = in.read(body, at, n - at);
                if (r < 0) throw new IOException("cut off");
            }
            return body;
        }
    }

    /**
     * Phone commands (issue #22): a command line run on the phone itself by the helper, as the shell user (what
     * `adb shell` gives). {exit code, output}; the helper is started first if it isn't running.
     */
    static String[] exec(Context c, String command, int seconds) throws Unavailable {
        String line = "exec\t" + seconds + "\t" + android.util.Base64.encodeToString(
                command.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP);
        byte[] body;
        try {
            if (!alive(c)) {
                String why = start(c);
                if (why != null) throw new Unavailable(why);
            }
            body = request(c, line, (seconds + 20) * 1000);
        } catch (IOException e) {
            throw new Unavailable(String.valueOf(e.getMessage()));
        }
        String all = new String(body, StandardCharsets.UTF_8);
        int nl = all.indexOf('\n');
        return nl < 0 ? new String[]{all.trim(), ""} : new String[]{all.substring(0, nl), all.substring(nl + 1)};
    }

    /**
     * A command through the helper only if it already runs (this version's or an earlier one's): never starts it, so
     * nothing opens on the user's screen. {exit code, output}, or null when no helper answers. Blocks: not for the
     * main thread.
     */
    static String[] execIfRunning(Context c, String command, int seconds) {
        try {
            if (call(c, "ping").trim().isEmpty()) return null;
            String all = new String(request(c, "exec\t" + seconds + "\t" + android.util.Base64.encodeToString(
                    command.getBytes(StandardCharsets.UTF_8), android.util.Base64.NO_WRAP), (seconds + 20) * 1000), StandardCharsets.UTF_8);
            int nl = all.indexOf('\n');
            return nl < 0 ? new String[]{all.trim(), ""} : new String[]{all.substring(0, nl), all.substring(nl + 1)};
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Installs an APK through the helper, as the shell user: Android then shows no dialog of its own (measured on a
     * OnePlus 12 with Android 16). The caller has the user's yes, on Maya's own card. Only through a helper that
     * already runs. {"1" or "0", pm's own words ("Success", "Failure [REASON]")}, or null when no helper answers or
     * the file can't be handed to it.
     */
    static String[] install(Context c, File apk) {
        File f = handOver(c, apk);
        if (f == null) return new String[]{"0", "Maya couldn't hand the file to its helper (no shared storage, or no room for a copy)"};
        String q = sq(f.getAbsolutePath());
        // (pm can't open a file under /sdcard itself; it reads the bytes from the pipe)
        String[] r = execIfRunning(c, "cat " + q + " | pm install -r -S " + f.length() + " 2>&1; rm -f " + q, 180);
        f.delete();
        if (r == null) return null;
        String said = r[1].trim();
        return new String[]{said.contains("Success") ? "1" : "0", said.isEmpty() ? "Android's pm said nothing" : said};
    }

    /**
     * Maya's own update, the same way, after the user's tap on Update. Replacing Maya ends this process, so the
     * command opens Maya again itself once pm says Success. Returns only when it did not install: pm's words, or
     * null when no helper answers (the caller then opens Android's installer).
     */
    static String installSelf(Context c, File apk) {
        File f = handOver(c, apk);
        if (f == null) return null;
        String q = sq(f.getAbsolutePath());
        String[] r = execIfRunning(c, "out=$(cat " + q + " | pm install -r -S " + f.length() + " 2>&1); echo \"$out\"; rm -f " + q
                + "; case \"$out\" in *Success*) am start -n " + c.getPackageName() + "/.MainActivity >/dev/null 2>&1;; esac", 180);
        f.delete();
        return r == null ? null : r[1].trim().isEmpty() ? "Android's pm said nothing" : r[1].trim();
    }

    /** A copy of the file where the shell user can read it (Maya's own storage is closed to it). */
    private static File handOver(Context c, File apk) {
        File dir = c.getExternalFilesDir("install");
        if (dir == null) return null;
        File f = new File(dir, "app-" + System.nanoTime() + ".apk");
        try (java.io.InputStream in = new java.io.FileInputStream(apk); java.io.OutputStream o = new java.io.FileOutputStream(f)) {
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
            return f;
        } catch (IOException e) {
            f.delete();
            return null;
        }
    }

    private static String sq(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /**
     * Is a helper from an earlier Maya still running (it answers, with another version)? Chats still work through
     * it; only starting this version's needs Wireless debugging (issue #79: it showed as just "not running").
     */
    static boolean olderRunning(Context c) {
        try {
            String r = call(c, "ping").trim();
            return !r.isEmpty() && !r.startsWith(Shell.VERSION + " ");
        } catch (IOException e) {
            return false;
        }
    }

    /** Is the helper running, and this version's? */
    static boolean alive(Context c) {
        try {
            return call(c, "ping").trim().startsWith(Shell.VERSION + " ");
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Starts the helper over adb (once per boot, or after an update changed it). null when it runs; else why not, in
     * words for the agent and the user.
     */
    static String start(Context c) {
        return start(c, false);
    }

    /**
     * asked: the user tapped Start now, so where Wireless debugging is off Maya may switch it on itself by walking
     * Settings (a phone that lets Maya's adb grant it the right needs no walk).
     */
    static String start(Context c, boolean asked) {
        if (asked) startBusy.incrementAndGet();
        String why;
        try {
            why = startNow(c, asked);
        } finally {
            if (asked) startBusy.decrementAndGet();
        }
        if (why == null) { // (it runs: why it didn't before is history)
            restartNote = null;
            keepWhy(null, false);
        } else { // whoever asked (Start now, a chat's task, Maya itself after a restart): Check Maya says it too
            keepWhy(why, why.contains("paired")); // (Wireless debugging forgot Maya: Pair again)
        }
        if (asked) { // the user's Start now: why it didn't work, kept for the screen that asked (issue #89)
            Runnable l = startShown; // (the Background mode screen, if open, shows it; nothing else is opened)
            if (l != null) l.run();
        }
        return why;
    }

    private static final java.util.concurrent.atomic.AtomicInteger startBusy = new java.util.concurrent.atomic.AtomicInteger();
    /** The Background mode screen while it is in front: drawn again when a Start now ends. */
    private static volatile Runnable startShown;

    static void onStartEnded(Runnable r) {
        startShown = r;
    }

    /** A user's Start now is still at it (the screen may have been drawn anew meanwhile). */
    static boolean startBusy() {
        return startBusy.get() > 0;
    }

    /**
     * Why the last set-up, Pair again or Start now didn't work, kept until one works, also when Maya's process starts
     * anew. The paired screen never drew a failed Pair again's reason, a Start now's was gone after half an hour, and
     * Check Maya said nothing of either: reports came with "no error" (issues #93, #105).
     */
    private static void keepWhy(String why, boolean pair) {
        Context c = MayaApp.context();
        if (c == null || why == null && Prefs.backgroundWhy(c) == null) return; // (nothing kept, nothing to forget)
        Prefs.setBackgroundWhy(c, why, pair);
    }

    /** That reason and, when it's more than a few minutes old, how long ago (in the phone's words); null when none. */
    static String keptWhy(Context c) {
        String why = Prefs.backgroundWhy(c);
        if (why == null || why.trim().isEmpty()) return null;
        long at = Prefs.backgroundWhyAt(c), now = System.currentTimeMillis();
        if (at <= 0 || now - at < 3 * 60_000) return why;
        return why + "\n(" + android.text.format.DateUtils.getRelativeTimeSpanString(at, now,
                android.text.format.DateUtils.MINUTE_IN_MILLIS) + ")";
    }

    private static String startNow(Context c, boolean asked) {
        synchronized (starting) {
            if (alive(c)) return null;
            if (!setUp(c)) return "background mode isn't set up (Settings → Background mode)";
            if (handOver(c)) return null; // an earlier Maya's helper starts this one's: no Wireless debugging needed
            if (!Linux.installed(c)) return "background mode needs Maya's Linux, which isn't installed";
            int known = Prefs.backgroundAdbPort(c);
            if (known > 0 && listening(known)) { // the port it had last time, or the one Settings just showed
                launch(c, Collections.singletonList(known));
                for (int i = 0; i < 12; i++) {
                    if (alive(c)) {
                        stay(c);
                        return null;
                    }
                    sleep(300);
                }
            }
            MayaService svc = MayaService.get();
            boolean walked = false;
            List<Integer> ports = null;
            // The phone says Wireless debugging is off. Where Maya may switch it on itself, it does so first; where
            // it may not and the user tapped Start now, it goes straight to Settings, where the switch and its port
            // are. Before, it scanned for open ports first, found other apps' ones and spent a minute or more trying
            // those with adb before it looked in Settings (and with the right to switch, never switched)
            if (!wirelessDebuggingOn(c)) {
                if (wirelessDebugging(c, true)) {
                    sleep(1500);
                } else if (asked && svc != null) {
                    walked = true;
                    walk(svc, false);
                    List<Integer> on = portsOnceOn(c);
                    if (!on.isEmpty()) ports = on;
                }
            }
            if (ports == null) {
                ports = adbPorts(c);
                if (ports.isEmpty() && wirelessDebugging(c, true)) {
                    for (int i = 0; i < 12 && ports.isEmpty(); i++) {
                        sleep(700);
                        ports = adbPorts(c);
                    }
                }
                if (ports.isEmpty() && asked && svc != null && !walked) {
                    walked = true;
                    walk(svc, false);
                    ports = portsOnceOn(c);
                }
            }
            // (on, with no port found by the scan: adb's own discovery in launch may still find it)
            if (ports.isEmpty() && !wirelessDebuggingOn(c)) {
                return "Wireless debugging is off, and background mode needs it once after a restart of the phone: the "
                        + "user opens Maya → Settings → Background mode and taps Start now (Wi-Fi must be connected)";
            }
            String out = "";
            for (int round = 0; ; round++) {
                // once more with a fresh adb server (a stale one can fail), unless Settings can still be asked: then
                // that comes next, with the right port, sooner than the same ports again
                int tries = round == 0 && !walked && asked && svc != null ? 1 : 2;
                for (int attempt = 0; attempt < tries; attempt++) {
                    out = launch(c, ports);
                    // (the helper takes a moment to answer once adb has started it; without a connection nothing was)
                    for (int i = 0; i < (out.contains("PORT=") ? 20 : 2); i++) {
                        if (alive(c)) {
                            stay(c);
                            return null;
                        }
                        sleep(300);
                    }
                    if (out.contains("PORT=")) break; // adb worked: the helper itself didn't start
                }
                // Nothing behind the open ports was Wireless debugging (other apps listen in that range too), and
                // nothing turned Maya's key away: Wireless debugging may simply be off, as after a restart of the
                // phone. Maya then looks in Settings, as it does when no port is open at all. It didn't before: with
                // a stray port open, Start now only ever said that adb couldn't connect, at length
                if (round > 0 || walked || !asked || svc == null || out.contains("PORT=") || out.contains("unauthorized")
                        || out.contains("failed to authenticate") || refusedKey(out)) break;
                walked = true;
                walk(svc, false);
                List<Integer> on = portsOnceOn(c);
                if (on.isEmpty()) break;
                ports = on;
            }
            if (out.contains("PORT=")) return "its helper didn't start" + said(out);
            String tried = tried(out);
            // only what adb itself says means the pairing is gone; anything else is shown as adb said it
            if (out.contains("unauthorized") || out.contains("failed to authenticate")) {
                return "Maya isn't paired with this phone's Wireless debugging any more (Settings → Background mode → "
                        + "Pair again). adb said: " + tried;
            }
            if (refusedKey(out)) { // issue #89: Settings said paired, Wireless debugging no longer listed Maya
                return "Maya isn't paired with this phone's Wireless debugging any more: it refused Maya's key, which "
                        + "it does once it has forgotten the pairing (Maya is then missing from Wireless debugging → "
                        + "Paired devices). Tap Pair again (Settings → Background mode). adb said: " + tried;
            }
            return "adb couldn't connect to this phone's Wireless debugging. adb said: " + tried;
        }
    }

    /**
     * adb's answers per port from launch's output (its TRIED lines), or the whole output when it had none. adb names
     * the address again inside every answer and Maya tries each port on every address the phone has, so the same
     * words came eight times over and filled the screen: here each answer stands once per port, in adb's own words,
     * with the addresses that got it counted.
     */
    private static String tried(String out) {
        Map<String, Map<String, List<String>>> ports = new java.util.LinkedHashMap<>();
        StringBuilder other = new StringBuilder();
        for (String l : out.split("\n")) {
            if (!l.startsWith("TRIED ")) continue;
            String t = l.substring(6).trim();
            Matcher m = Pattern.compile("^(\\S+?):(\\d+):\\s*(.*)$").matcher(t);
            if (!m.find()) {
                other.append(other.length() == 0 ? "" : "; ").append(t);
                continue;
            }
            String host = m.group(1), port = m.group(2), at = host + ":" + port;
            String said = m.group(3).replace("'" + at + "'", "").replace(at, "")
                    .replaceAll("\\s*/\\s*error: device\\s+not found", "") // (only says again that it didn't connect)
                    .replaceAll("failed to connect to\\s*:", "failed to connect:").replaceAll("failed to connect to\\s*$", "failed to connect")
                    .replaceAll("^\\s*/\\s*", "").replaceAll("\\s+", " ").trim();
            if (said.isEmpty()) said = "no answer";
            Map<String, List<String>> answers = ports.get(port);
            if (answers == null) ports.put(port, answers = new java.util.LinkedHashMap<>());
            List<String> hosts = answers.get(said);
            if (hosts == null) answers.put(said, hosts = new ArrayList<>());
            hosts.add(host);
        }
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Map<String, List<String>>> p : ports.entrySet()) {
            b.append(b.length() == 0 ? "" : "; ").append("port ").append(p.getKey()).append(": ");
            int n = 0;
            for (Map.Entry<String, List<String>> a : p.getValue().entrySet()) {
                List<String> h = a.getValue();
                b.append(n++ == 0 ? "" : ", ").append(a.getKey()).append(" (")
                        .append(h.size() == 1 ? h.get(0) : h.size() + " addresses").append(')');
            }
        }
        if (other.length() > 0) b.append(b.length() == 0 ? "" : "; ").append(other);
        String s = b.length() > 0 ? b.toString() : out.trim().isEmpty() ? "nothing" : out.trim();
        return s.length() > 500 ? s.substring(0, 500) + "…" : s;
    }

    /**
     * Did Wireless debugging turn Maya's key away? adb then says just "failed to connect to host:port", with no
     * reason after it (measured with a key the phone doesn't trust; a closed port adds ": Connection refused", a port
     * that isn't adb's gives "offline").
     */
    private static boolean refusedKey(String out) {
        for (String l : out.split("\n")) {
            Matcher m = Pattern.compile("^TRIED (\\S+): failed to connect to (\\S+)\\s*/").matcher(l.trim());
            if (m.find() && m.group(1).equals(m.group(2))) return true;
        }
        return false;
    }

    /** What the helper itself printed before it gave up (launch's output after LOG=), as ": …", or "". */
    private static String said(String out) {
        int at = out.indexOf("LOG=");
        String log = at < 0 ? "" : out.substring(at + 4).trim();
        if (log.length() > 1200) log = "…" + log.substring(log.length() - 1200);
        return log.isEmpty() ? " (it printed nothing)" : ": " + log;
    }

    /** What the running helper says is wrong with it (this phone gives it no screens of its own), or null. */
    static String problem(Context c) {
        try {
            String p = call(c, "ping").trim();
            int at = p.indexOf(" nodisplays ");
            return at < 0 ? null : "this phone doesn't let the helper make a screen of its own (" + p.substring(at + 12) + ")";
        } catch (IOException e) {
            return null;
        }
    }

    /** The helper switches USB debugging on, so it outlives Wireless debugging going off (see Shell's "stay"). */
    private static void stay(Context c) {
        try {
            // PC-1, phone test 7: some phones (realme UI 2) refuse changes to secure settings, even the helper's. Asked
            // only when USB debugging is off, and a refusal is noted quietly: background mode works without it
            if (android.provider.Settings.Global.getInt(c.getContentResolver(), android.provider.Settings.Global.ADB_ENABLED, 0) == 1) return;
            String r = String.valueOf(call(c, "stay")).trim();
            if (!"0".equals(r)) android.util.Log.d("Maya", "USB debugging not switched on by the helper (" + r + ")");
        } catch (Exception ignored) {
        }
    }

    /** adb in Maya's Linux: connect to the first port that is this phone's adb, and start the helper there. */
    /**
     * The command line, run as the shell user, that ends a running helper and starts this version's. The pattern is
     * anchored: unanchored it also matches the shell that runs this very line (which names the helper further on), and
     * killed it before the new helper started.
     */
    private static String helperLine(Context c) {
        return "pkill -f '^app_process.*assistant.Shell'; CLASSPATH=" + c.getPackageCodePath()
                + " setsid app_process / " + Shell.class.getName() + " " + PORT + " " + Prefs.backgroundToken(c)
                + " >" + LOG + " 2>&1 </dev/null &";
    }

    /**
     * After an update (issue #79): the earlier Maya's helper still runs, as the shell user, and runs commands; it
     * starts this version's itself, as adb would (its exec has been there since the first helper), so an update no
     * longer needs Wireless debugging, nor Wi-Fi. True once this version's answers.
     */
    static boolean handOver(Context c) {
        if (!olderRunning(c)) return false;
        // (the old helper ends on the way, before its answer: no answer is expected)
        execIfRunning(c, "pm grant " + c.getPackageName() + " " + SECURE + " >/dev/null 2>&1; " + helperLine(c), 15);
        for (int i = 0; i < 20; i++) {
            if (alive(c)) {
                stay(c);
                return true;
            }
            sleep(300);
        }
        return false;
    }

    /** Maya started after an update: an earlier version's helper hands over to this one's, by itself. */
    static void afterUpdate(final Context c) {
        if (!setUp(c)) return;
        new Thread(() -> {
            synchronized (starting) {
                if (!alive(c)) handOver(c);
            }
        }, "helper-handover").start();
    }

    private static String launch(Context c, List<Integer> ports) {
        StringBuilder list = new StringBuilder();
        for (int p : ports) list.append(' ').append(p);
        // an old helper goes first (see helperLine)
        String helper = helperLine(c);
        // the port Wireless debugging announces on the Wi-Fi first (adb's own discovery): it moves now and then, and a
        // scan can miss it while finding other apps' ports, which adb only calls "offline"
        // each port on the phone's own address first, then on its Wi-Fi address: a Pixel on Android 17 answered
        // "failed to connect to 127.0.0.1" while Wireless debugging listened there (issue #79)
        String script = ADB + "adb start-server >/dev/null 2>&1; mp=''; for i in 1 2 3 4; do "
                + "mp=$(adb mdns services 2>/dev/null | awk '/_adb-tls-connect._tcp/ {n=split($NF,a,\":\"); print a[n]; exit}'); "
                + "[ -n \"$mp\" ] && break; sleep 1; done; ok=''; for p in $mp" + list + "; do for h in " + hosts() + "; do "
                // what adb said for each port, for the reason when none works (it was guessed as "not paired")
                + "d=$h:$p; r=$(timeout 8 adb connect $d 2>&1); s=$(timeout 5 adb -s $d get-state 2>&1); "
                + "echo \"TRIED $d: $r / $s\" | tr '\\n' ' '; echo; "
                + "if [ \"$s\" = device ]; then echo PORT=$p; ok=1; "
                + "adb -s $d shell \"pm grant " + c.getPackageName() + " " + SECURE + "\" >/dev/null 2>&1; "
                + "adb -s $d shell \"" + helper + "\"; sleep 2; echo LOG=; "
                + "adb -s $d shell \"tail -c 1500 " + LOG + "\" 2>&1; break; fi; "
                + "adb disconnect $d >/dev/null 2>&1; done; [ -n \"$ok\" ] && break; done; adb kill-server >/dev/null 2>&1";
        try {
            String out = Linux.exec(c, script, 150);
            Matcher m = Pattern.compile("PORT=(\\d+)").matcher(out);
            if (m.find()) Prefs.setBackgroundAdbPort(c, Integer.parseInt(m.group(1)));
            return out;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    /**
     * Where Wireless debugging may listen, in the order to try: the phone's own address, then its Wi-Fi (and other
     * network) IPv4 addresses. Some phones listen on the Wi-Fi address only (issue #79).
     */
    static String hosts() {
        StringBuilder b = new StringBuilder("127.0.0.1");
        try {
            for (java.net.NetworkInterface n : Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (java.net.InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress()) {
                        // Wi-Fi first: mobile data addresses aren't where Wireless debugging listens
                        if (n.getName().startsWith("wlan")) b.insert("127.0.0.1".length(), " " + a.getHostAddress());
                        else b.append(' ').append(a.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) { // (the phone's own address only, as before)
        }
        return b.toString();
    }

    private static boolean listening(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Ports on this phone that something listens on, in the range Wireless debugging picks its port from. */
    /**
     * Wireless debugging's ports once Maya's walk has switched it on (they open a moment later). The walk no longer
     * opens the Wireless debugging page to read the port there: on a phone that is already paired only the switch is
     * needed, and the port is found as adb finds it. Empty when it isn't on, or nothing opened in time.
     */
    private static List<Integer> portsOnceOn(Context c) {
        List<Integer> p = new ArrayList<>();
        for (int i = 0; i < 6 && p.isEmpty() && wirelessDebuggingOn(c); i++) {
            if (i > 0) sleep(1000);
            p = adbPorts(c);
        }
        return p;
    }

    private static List<Integer> adbPorts(Context c) {
        final List<Integer> open = Collections.synchronizedList(new ArrayList<>());
        ExecutorService ex = Executors.newFixedThreadPool(32);
        for (int p = 30000; p < 50000; p++) {
            final int port = p;
            ex.execute(() -> {
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress("127.0.0.1", port), 200);
                    open.add(port);
                } catch (IOException ignored) {
                }
            });
        }
        ex.shutdown();
        try {
            ex.awaitTermination(30, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        List<Integer> out = new ArrayList<>(open);
        int last = Prefs.backgroundAdbPort(c);
        if (out.remove((Integer) last)) out.add(0, last); // the one that worked last time first
        return out;
    }

    /**
     * Where to pair: the port the dialog shows, or, when it shows none, the one the phone announces on the local
     * network for pairing (as adb on a computer finds it), then the other ports listening on this phone that could
     * be it. The first that takes the code is the one; at most six are tried.
     */
    private static List<Integer> pairingPorts(Context c, String shown) {
        List<Integer> out = new ArrayList<>();
        if (shown != null) {
            out.add(Integer.parseInt(shown));
            return out;
        }
        int announced = announcedPairingPort(c, 6000);
        if (announced > 0) out.add(announced);
        int connect = Prefs.backgroundAdbPort(c);
        for (int p : adbPorts(c)) if (p != connect && !out.contains(p) && out.size() < 6) out.add(p);
        return out;
    }

    /** The port this phone announces for pairing (_adb-tls-pairing._tcp), or 0 when none shows up in time. */
    private static int announcedPairingPort(Context c, long ms) {
        final android.net.nsd.NsdManager nsd = (android.net.nsd.NsdManager) c.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return 0;
        final int[] port = {0};
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        android.net.nsd.NsdManager.DiscoveryListener l = new android.net.nsd.NsdManager.DiscoveryListener() {
            @Override
            public void onServiceFound(android.net.nsd.NsdServiceInfo info) {
                try {
                    nsd.resolveService(info, new android.net.nsd.NsdManager.ResolveListener() {
                        @Override
                        public void onResolveFailed(android.net.nsd.NsdServiceInfo i, int error) {
                        }

                        @Override
                        public void onServiceResolved(android.net.nsd.NsdServiceInfo i) {
                            try { // this phone's own, not another device pairing on the same network
                                java.net.InetAddress host = i.getHost();
                                if (host != null && !host.isLoopbackAddress()
                                        && java.net.NetworkInterface.getByInetAddress(host) == null) return;
                            } catch (Exception ignored) {
                            }
                            port[0] = i.getPort();
                            done.countDown();
                        }
                    });
                } catch (Exception ignored) {
                }
            }

            @Override
            public void onServiceLost(android.net.nsd.NsdServiceInfo info) {
            }

            @Override
            public void onDiscoveryStarted(String type) {
            }

            @Override
            public void onDiscoveryStopped(String type) {
            }

            @Override
            public void onStartDiscoveryFailed(String type, int error) {
                done.countDown();
            }

            @Override
            public void onStopDiscoveryFailed(String type, int error) {
            }
        };
        try {
            nsd.discoverServices("_adb-tls-pairing._tcp", android.net.nsd.NsdManager.PROTOCOL_DNS_SD, l);
            done.await(ms, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        } finally {
            try {
                nsd.stopServiceDiscovery(l);
            } catch (Exception ignored) {
            }
        }
        return port[0];
    }

    /** Wireless debugging on or off, if Maya was given the right to (granted over adb when it paired). */
    private static boolean wirelessDebugging(Context c, boolean on) {
        if (c.checkSelfPermission(SECURE) != PackageManager.PERMISSION_GRANTED) return false;
        try {
            return android.provider.Settings.Global.putInt(c.getContentResolver(), "adb_wifi_enabled", on ? 1 : 0);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean wirelessDebuggingOn(Context c) {
        return android.provider.Settings.Global.getInt(c.getContentResolver(), "adb_wifi_enabled", 0) == 1;
    }

    /** May Maya switch Wireless debugging on by itself (the right its adb gave it when it paired, where the phone allows that)? */
    static boolean canSwitchWireless(Context c) {
        return c.checkSelfPermission(SECURE) == PackageManager.PERMISSION_GRANTED;
    }

    // ------------------------------------------------------------------ after a restart of the phone

    private static final int RESTART_TRIES = 3;
    /** How long Maya waits for Wi-Fi after a restart before it leaves the helper to Start now. */
    private static final long RESTART_WIFI_MS = 30 * 60_000L;
    private static volatile boolean restarting;
    private static volatile String restartNote;
    private static android.net.ConnectivityManager.NetworkCallback wifiWait;
    /** Until when Maya waits for Wi-Fi after this restart (ms since boot, sleep included; 0: it hasn't had to yet). */
    private static long wifiUntil;
    /** No try before then (ms since boot): the wait between two tries, which an unlock in between doesn't cut short. */
    private static volatile long restartNotBefore;

    /** Android's count of this phone's boots, or -1. */
    private static int boot(Context c) {
        return android.provider.Settings.Global.getInt(c.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, -1);
    }

    /**
     * The switch "Start again after a restart". Turned on, it is for the restarts to come: the boot the phone is in
     * counts as done, so a helper that isn't running now is still the user's to start.
     */
    static void setRestart(Context c, boolean on) {
        Prefs.setBackgroundRestart(c, on);
        restartNote = null;
        if (on) Prefs.setBackgroundRestartTries(c, boot(c), RESTART_TRIES);
    }

    /** Why the helper wasn't started again after this restart, for the Background mode screen, or null. */
    static String restartNote() {
        return restartNote;
    }

    /**
     * The phone was restarted, which ended the helper, and the user asked Maya to start it again by itself (main
     * thread; called when the accessibility service connects and each time the phone is unlocked, and it does
     * something once per boot). With the phone unlocked and on Wi-Fi (it waits RESTART_WIFI_MS for one), Maya switches Wireless debugging on if the
     * phone gave it the right to, and starts the helper the way Start now does, only without walking Settings on the
     * user's screen. At most RESTART_TRIES tries per boot, a minute and then two apart, kept in Prefs so that Maya
     * being restarted doesn't begin anew. It stops at once where trying again can't help: Maya has no right to
     * switch Wireless debugging on, Android took the switch back (on a Wi-Fi that isn't "always allowed" it asks the
     * user instead), or the pairing is gone. Nothing is said to the user; the Background mode screen shows why.
     */
    static void afterRestart(final MayaService svc) {
        if (MayaService.get() != svc || !Prefs.backgroundRestart(svc) || !setUp(svc) || restarting) return;
        final int boot = boot(svc);
        if (boot < 0) return;
        if (Prefs.backgroundRestartBoot(svc) != boot) Prefs.setBackgroundRestartTries(svc, boot, 0);
        if (Prefs.backgroundRestartTries(svc) >= RESTART_TRIES) return;
        if (android.os.SystemClock.elapsedRealtime() < restartNotBefore) return; // (its turn comes: see below)
        if (svc.getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) return; // again when it's unlocked
        restarting = true;
        new Thread(() -> {
            long again = 0;
            try {
                again = restartTry(svc, boot);
            } catch (Exception ignored) {
            } finally {
                restarting = false;
            }
            if (again > 0) {
                restartNotBefore = android.os.SystemClock.elapsedRealtime() + again;
                svc.mainHandler().postDelayed(() -> afterRestart(svc), again + 500);
            }
        }, "background-restart").start();
    }

    /** One try. When to try again (ms from now), or 0: it runs, it waits for Wi-Fi, or it's given up for this boot. */
    private static long restartTry(MayaService svc, int boot) {
        if (alive(svc)) { // nothing to do in this boot (the switch came on, or the service came back, with it running)
            Prefs.setBackgroundRestartTries(svc, boot, RESTART_TRIES);
            return 0;
        }
        // the wait for Wi-Fi ran out, whether or not anything was still listening for one (a Wi-Fi that came while the
        // phone was locked ended that) and however long the phone slept: not hours later on whatever Wi-Fi it finds
        synchronized (Background.class) {
            if (wifiUntil != 0 && android.os.SystemClock.elapsedRealtime() >= wifiUntil) {
                stopWifiWait(svc);
                return gaveUp(svc, boot, "there was no Wi-Fi after the restart");
            }
        }
        if (!onWifi(svc)) { // Wireless debugging only exists on Wi-Fi: waiting for it isn't a try
            waitForWifi(svc, boot);
            return 0;
        }
        int tries = Prefs.backgroundRestartTries(svc) + 1;
        Prefs.setBackgroundRestartTries(svc, boot, tries);
        boolean was = wirelessDebuggingOn(svc);
        if (!was) {
            if (!wirelessDebugging(svc, true)) {
                return gaveUp(svc, boot, "this phone doesn't let Maya switch Wireless debugging on by itself after a restart");
            }
            sleep(3000);
            if (!wirelessDebuggingOn(svc)) {
                // (off again in Maya's own words too: Android may be asking the user about this Wi-Fi, and a yes
                // after Maya has left would leave Wireless debugging on with nothing using it)
                wirelessDebugging(svc, false);
                return gaveUp(svc, boot, "Android didn't keep Wireless debugging on after the restart (it asks first on a "
                        + "Wi-Fi it isn't always allowed on)");
            }
        }
        String why;
        try {
            why = start(svc);
        } catch (RuntimeException e) {
            if (!was) wirelessDebugging(svc, false); // not started: as it was
            throw e;
        }
        if (why == null) { // (Wireless debugging stays on, as after Start now; it goes off with the Wi-Fi)
            restartNote = null;
            Prefs.setBackgroundRestartTries(svc, boot, RESTART_TRIES);
            return 0;
        }
        if (!was) wirelessDebugging(svc, false); // not started: as it was
        restartNote = why; // (kept by start() too)
        // the pairing is gone, or Wireless debugging didn't come up although it was switched on: no use trying again
        if (tries >= RESTART_TRIES || why.contains("paired") || why.startsWith("Wireless debugging is off")) {
            Prefs.setBackgroundRestartTries(svc, boot, RESTART_TRIES);
            return 0;
        }
        return tries * 60_000L;
    }

    private static long gaveUp(Context c, int boot, String why) {
        restartNote = why;
        keepWhy(why, why.contains("paired")); // (newer than the last Start now's: this one shows)
        Prefs.setBackgroundRestartTries(c, boot, RESTART_TRIES);
        return 0;
    }

    /** Is the phone on a Wi-Fi network (under a VPN or not)? */
    private static boolean onWifi(Context c) {
        try {
            android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        && !nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /**
     * No Wi-Fi after the restart: afterRestart goes on when one connects. If none does within RESTART_WIFI_MS, that
     * was it for this boot: Wireless debugging isn't switched on hours later, on whatever Wi-Fi the phone then finds.
     */
    private static synchronized void waitForWifi(final MayaService svc, final int boot) {
        if (wifiWait != null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (wifiUntil == 0) wifiUntil = now + RESTART_WIFI_MS; // (one wait in all: a Wi-Fi that comes and goes doesn't stretch it)
        if (now >= wifiUntil) {
            gaveUp(svc, boot, "there was no Wi-Fi after the restart");
            return;
        }
        final android.net.ConnectivityManager.NetworkCallback cb = new android.net.ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(android.net.Network n) {
                stopWifiWait(svc);
                restartNotBefore = android.os.SystemClock.elapsedRealtime() + 5000; // (a moment for it to settle)
                svc.mainHandler().postDelayed(() -> afterRestart(svc), 5500);
            }
        };
        try {
            svc.getSystemService(android.net.ConnectivityManager.class).registerNetworkCallback(
                    new android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build(), cb);
        } catch (Exception e) {
            return;
        }
        wifiWait = cb;
        svc.mainHandler().postDelayed(() -> {
            synchronized (Background.class) {
                if (wifiWait != cb) return;
                stopWifiWait(svc);
                gaveUp(svc, boot, "there was no Wi-Fi after the restart");
            }
        }, wifiUntil - now);
    }

    /** Stops waiting for Wi-Fi (it came, it took too long, or the accessibility service ends). */
    static synchronized void stopWifiWait(Context c) {
        if (wifiWait == null) return;
        try {
            c.getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(wifiWait);
        } catch (Exception ignored) {
        }
        wifiWait = null;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    // ------------------------------------------------------------------ setting up: adb, then pairing

    static Step step() {
        return step;
    }

    static String detail() {
        return detail;
    }

    /** The set-up screen redraws when the step changes (null when it closes). */
    static void listen(Runnable r) {
        listener = r;
    }

    /**
     * The set-up stopped: why, kept for the screen and Check Maya. pair: pairing is what failed, so Pair again is
     * the way on (not when adb didn't install, or it paired and only the helper didn't start).
     */
    private static void fail(String why, boolean pair) {
        keepWhy(why, pair);
        set(Step.FAILED, why);
    }

    /** As it was before this try: a set-up that never got to pairing leaves Pair again where it was. */
    private static boolean pairWanted() {
        Context c = MayaApp.context();
        return c != null && Prefs.backgroundWhy(c) != null && Prefs.backgroundWhyPair(c);
    }

    private static void set(Step s, String d) {
        step = s;
        detail = d == null ? "" : d;
        if (s == Step.READY) keepWhy(null, false);
        Runnable r = listener;
        if (r != null) r.run();
    }

    /**
     * Set up: installs adb in Maya's Linux if it isn't there, then waits (5 minutes) for the user to open "Pair
     * device with pairing code" in Wireless debugging. Maya's accessibility service reads the code and the port
     * off that dialog, pairs, and starts the helper. Only this flow reads that dialog, and only while it waits.
     */
    static void beginSetup(final MayaService svc) {
        if (step == Step.INSTALLING || step == Step.WAITING || step == Step.PAIRING || step == Step.STARTING) return;
        set(Step.INSTALLING, "");
        new Thread(() -> {
            try {
                if (!Linux.installed(svc)) {
                    fail(svc.getString(R.string.background_needs_linux), pairWanted());
                    return;
                }
                String out = Linux.exec(svc, "command -v adb >/dev/null && echo ADB_OK && exit 0; "
                        + "grep -q '^@edge .*/edge/community' /etc/apk/repositories || "
                        + "echo '@edge " + Mirrors.alpine(svc) + "/edge/community' >>/etc/apk/repositories; "
                        + "grep -q '^@edge .*/edge/main' /etc/apk/repositories || "
                        + "echo '@edge " + Mirrors.alpine(svc) + "/edge/main' >>/etc/apk/repositories; "
                        + Linux.apk(240) + "update -q 2>&1 | tail -2; " + Linux.apk(240) + "add -q android-tools-adb@edge 2>&1 | tail -3; "
                        + "command -v adb >/dev/null && echo ADB_OK", 900);
                if (!out.contains("ADB_OK")) {
                    fail(Linux.lockNote(svc, out.trim()), pairWanted());
                    return;
                }
                // (Settings.Global.DEVELOPMENT_SETTINGS_ENABLED isn't asked: a Pixel on Android 17 answers 0 with
                // Developer options on, issue #29. Whether they're on shows when Maya opens them.)
                // (this attempt's: a question left open by an earlier one counts for nothing in it, see askForCode)
                final int mine = ++attempt;
                typed = null;
                dialogRead = null;
                lastSeen = null;
                settingsInFront = false;
                frontUnread = false;
                dialogSeen = false;
                tappedPair = false;
                asking = false;
                askAgainAt = 0;
                asks = 0;
                noticeUp = false;
                waitUntil = System.currentTimeMillis() + 5 * 60_000;
                final long latest = System.currentTimeMillis() + 10 * 60_000;
                boolean extended = false;
                outOfWay(svc, true); // PC-1, phone test 7: the bubble covered Wireless debugging's switch
                set(Step.WAITING, "");
                // PC-1, phone test 8: the pairing and connect ports come from this phone's own mDNS (as Shizuku finds
                // them on Android 11, on any skin), and the code from a notification with a reply box, asked the moment
                // the pairing service appears (the dialog opened). Reading the dialog is only an extra try: on realme
                // UI accessibility can't see it at all
                final app.maya.background.PairingAsk mdns = new app.maya.background.PairingAsk();
                pairAsk = mdns;
                app.maya.background.PairingNotice.setOnCode(code -> {
                    if (attempt == mine && step == Step.WAITING) {
                        int p = mdns.getPort();
                        typed = new String[]{code, p > 0 ? String.valueOf(p) : null};
                    }
                    return kotlin.Unit.INSTANCE;
                });
                watcher = new app.maya.background.PairingWatcher(svc, port -> {
                    if (attempt != mine || step != Step.WAITING) return kotlin.Unit.INSTANCE;
                    if (port == 0) { // the dialog closed: its code no longer pairs
                        mdns.lost();
                        if (noticeUp) app.maya.background.PairingNotice.cancel(svc);
                        noticeUp = false;
                        noticeShown(svc, false);
                    } else if (mdns.found(port) && typed == null) {
                        dialogSeen = true;
                        noticeUp = app.maya.background.PairingNotice.post(svc, false);
                        // PC-1, phone test 9: the bubble sat on the notification's "Type code": away while it waits
                        noticeShown(svc, noticeUp);
                        // no notifications (Android 13+ without the permission): the bubble's box asks instead
                        if (!noticeUp && !asking) {
                            asking = true;
                            asks++;
                            askForCode(svc, mine);
                        }
                    }
                    return kotlin.Unit.INSTANCE;
                }, port -> {
                    Prefs.setBackgroundAdbPort(svc, port); // where to connect once paired
                    connectSeen = true; // (Wireless debugging is on: the guide's sign the user found its page)
                    return kotlin.Unit.INSTANCE;
                }).start();
                // Maya goes there itself, for 90 seconds at most; wherever that stops short, the user does the step
                walkUntil = System.currentTimeMillis() + WALK_MS;
                connectSeen = false;
                pageStarted = false;
                settingsChangedAt = 0;
                // PC-1, phone test 9: after 15 s without progress a card on the screen guides the user instead
                final app.maya.background.PairGuide guide = new app.maya.background.PairGuide(System.currentTimeMillis(),
                        app.maya.background.PairGuide.GUIDE_AFTER_MS, false);
                app.maya.background.PairGuide.Stage shownStage = app.maya.background.PairGuide.Stage.WALKING;
                final java.util.concurrent.atomic.AtomicBoolean walked = new java.util.concurrent.atomic.AtomicBoolean();
                new Thread(() -> {
                    try {
                        walkNote(svc, true); // (it uses the screen now: said on it)
                        try {
                            openWireless(svc, true);
                        } finally {
                            walkNote(svc, false);
                        }
                    } catch (Exception ignored) {
                    } finally {
                        walked.set(true);
                    }
                }, "pair-walk").start();
                String[] found = null;
                long inSettings = 0; // since when Settings has been in front with Maya's walk over, unread
                long lastTap = 0;
                java.util.concurrent.Future<String[]> reading = null;
                long readAt = 0;
                while (step == Step.WAITING && System.currentTimeMillis() < waitUntil && found == null) {
                    sleep(700);
                    found = typed;
                    long now = System.currentTimeMillis();
                    // PC-1, phone test 9: guided mode. Maya's walk can't read realme's Developer options: after 15 s
                    // without progress it stops (no swipes while the user scrolls) and a card says the next step.
                    // mDNS still signals the dialog: then the card goes and the notification asks for the code
                    app.maya.background.PairGuide.Stage st = guide.update(now, tappedPair || dialogSeen || pageStarted,
                            connectSeen || wirelessDebuggingOn(svc), mdns.getPort() > 0, settingsChangedAt);
                    if (guide.getGuiding()) walkUntil = 0; // (Maya's own walk stops at its next look)
                    if (st != shownStage) {
                        shownStage = st;
                        guideCard(svc, app.maya.background.PairGuide.text(st));
                    }
                    // the screen, read on a thread of its own with a time limit: a slow or stuck read never holds
                    // the wait (it is looked at again next round, and a new read starts only when it's over)
                    if (found == null && (reading == null || reading.isDone()) && now - readAt >= 1400) {
                        if (reading != null) {
                            try {
                                found = reading.get();
                            } catch (Exception ignored) {
                            }
                        }
                        if (found == null) {
                            readAt = now;
                            final boolean tap = !mdns.getSeen() && walked.get() && now - lastTap > 8000;
                            if (tap) lastTap = now;
                            reading = READER.submit(() -> {
                                String[] f = pairingDialog(svc);
                                if (f != null) dialogRead = f;
                                // on the Wireless debugging page with the dialog not open yet: Maya taps "Pair device
                                // with pairing code" itself (also when the user found the page by hand)
                                if (f == null && tap) tapPairRow(svc);
                                return f;
                            });
                        }
                    } else if (found == null && reading != null && !reading.isDone() && now - readAt > READ_LIMIT_MS) {
                        reading.cancel(true); // (over its time: the next round starts a new one)
                        reading = null;
                    }
                    // PC-1, phone test 7: 5 minutes from when the pairing dialog is likely open, not only from the start
                    // (the user may still be finding the page by hand), and 10 minutes at most in all
                    if (!extended && found == null && (tappedPair || dialogSeen || mdns.getSeen())) {
                        extended = true;
                        waitUntil = Math.min(latest, Math.max(waitUntil, now + 5 * 60_000));
                    }
                    // without mDNS's word (a network that drops it): the bubble's box asks once Settings has been in
                    // front a while, 20 s where the dialog is likely open, a minute and a half otherwise. It never
                    // waits for Maya's own walk any more (phone test 8: the walk didn't end, so nobody was asked)
                    if (found != null || noticeUp || !(settingsInFront || frontUnread || tappedPair)) inSettings = 0;
                    else if (inSettings == 0) inSettings = now;
                    // (guided, the card does the asking: the bubble's box only once the dialog has had time to open)
                    long need = guide.getGuiding() ? 90_000 : tappedPair || dialogSeen || frontUnread ? 20_000 : 90_000;
                    if (found == null && !asking && asks < 3 && inSettings != 0 && now - inSettings > need && now > askAgainAt) {
                        asking = true;
                        asks++;
                        askForCode(svc, mine);
                    }
                }
                if (reading != null) reading.cancel(true);
                if (found == null && step == Step.WAITING) found = typed;
                if (step != Step.WAITING) return; // cancelled
                if (found == null) { // the likeliest reason comes along when the phone says Developer options are off
                    fail(svc.getString(R.string.background_no_dialog)
                            + (walkStopped.isEmpty() ? "" : "\n(" + walkStopped + ")")
                            + (lastSeen == null ? "" : "\n(Maya saw " + lastSeen + ")"), true);
                    return;
                }
                set(Step.PAIRING, "");
                if (noticeUp) app.maya.background.PairingNotice.pairing(svc);
                StringBuilder tryPorts = new StringBuilder();
                // the port the dialog shows or the user typed, else the one this phone announces for pairing (mDNS)
                String shownPort = found[1];
                if (shownPort == null && pairAsk != null && pairAsk.getPort() > 0) shownPort = String.valueOf(pairAsk.getPort());
                for (int port : pairingPorts(svc, shownPort)) tryPorts.append(' ').append(port);
                if (tryPorts.length() == 0) {
                    fail(svc.getString(R.string.background_no_dialog) + "\n(no pairing port found)", true);
                    return;
                }
                // (on the phone's own address, then its Wi-Fi one, as for connecting: issue #79)
                String paired = Linux.exec(svc, ADB + "adb start-server >/dev/null 2>&1; ok=''; for p in" + tryPorts + "; do "
                        + "for h in " + hosts() + "; do "
                        + "r=$(timeout 15 adb pair $h:$p " + found[0] + " 2>&1 | tail -2); echo \"$h:$p: $r\"; "
                        + "case \"$r\" in *'Successfully paired'*) ok=1; break;; esac; done; [ -n \"$ok\" ] && break; done; "
                        + "adb kill-server >/dev/null 2>&1", 150);
                if (!paired.contains("Successfully paired")) {
                    fail(paired.trim(), true);
                    return;
                }
                Prefs.setBackgroundPaired(svc, true);
                set(Step.STARTING, "");
                sleep(1500); // the dialog closes and Wireless debugging lists the new device
                String why = start(svc);
                if (why != null) {
                    fail(why, why.contains("paired")); // (paired just now: Start now is the way on)
                    return;
                }
                set(Step.READY, "");
            } catch (Exception e) {
                fail(e.getMessage() == null ? e.toString() : e.getMessage(), true);
            } finally {
                guideCard(svc, null);
                outOfWay(svc, false);
                endWait(svc);
            }
        }, "pair-setup").start();
    }

    /** PC-1, phone test 8: every wait of the set-up ends here: mDNS stops, the notification and its listener go. */
    private static void endWait(Context c) {
        app.maya.background.PairingWatcher w = watcher;
        watcher = null;
        if (w != null) w.stop();
        app.maya.background.PairingNotice.setOnCode(null);
        app.maya.background.PairingNotice.cancel(c);
        noticeUp = false;
        MayaService ms = MayaService.get();
        if (ms != null) noticeShown(ms, false);
        walkUntil = 0; // (Maya's own walk through Settings stops at its next look)
    }

    /** The set-up's mDNS discovery while it waits, its pairing service's state, and whether its notification is up. */
    private static volatile app.maya.background.PairingWatcher watcher;
    private static volatile app.maya.background.PairingAsk pairAsk;
    /** What the wait's last read of the screen found in the dialog (the bubble's question closes on it). */
    private static volatile String[] dialogRead;
    private static volatile boolean noticeUp;
    /** Maya's own walk through Settings stops by then (ms, wall clock): PC-1, phone test 8, no wait without an end. */
    private static volatile long walkUntil;
    private static final long WALK_MS = 90_000;
    /** A read of the screen while the set-up waits gets this long; its rounds come one at a time on READER. */
    private static final long READ_LIMIT_MS = 2500;
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pair-read");
        t.setDaemon(true);
        return t;
    });

    /**
     * PC-1, phone test 8: "Pair device with pairing code" tapped by Maya when it's on the screen (the Wireless
     * debugging page, reached by Maya's walk or by the user). A row that takes no tap is tapped where it shows, as a
     * finger does. True when it was tapped.
     */
    private static boolean tapPairRow(MayaService svc) {
        AccessibilityNodeInfo row = inSettings(svc, textAny(labels(svc, "Pair device with pairing code", "adb_pair_method_code_title")));
        if (row == null) return false;
        boolean ok = click(row) || tapAt(svc, row);
        if (ok) tappedPair = true;
        return ok;
    }

    /** A tap in the middle of a node, Maya's own gesture (for a row Android says can't be clicked). */
    private static boolean tapAt(MayaService svc, AccessibilityNodeInfo n) {
        try {
            android.graphics.Rect r = new android.graphics.Rect();
            n.getBoundsInScreen(r);
            if (r.isEmpty()) return false;
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(r.exactCenterX(), r.exactCenterY());
            android.accessibilityservice.GestureDescription g = new android.accessibilityservice.GestureDescription.Builder()
                    .addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60)).build();
            svc.autoPauser().ownGesture(60); // Maya's own touch: not the user taking the phone
            boolean ok = svc.dispatchGesture(g, null, null);
            sleep(500);
            return ok;
        } catch (Exception e) {
            return false;
        }
    }

    /** PC-1, phone test 9: the guide's signs, set while the set-up waits (see PairGuide). */
    private static volatile boolean connectSeen, pageStarted;
    private static volatile long settingsChangedAt;

    /** A Settings screen changed (MayaService's window events, which come even where its content can't be read). */
    static void settingsWindowChanged(CharSequence pkg) {
        if (step != Step.WAITING || pkg == null) return;
        String p = pkg.toString();
        if (p.equals("com.android.settings") || p.contains("settings")) settingsChangedAt = System.currentTimeMillis();
    }

    /** The bubble away while Maya's pairing notification waits for the code (PC-1, phone test 9). */
    private static void noticeShown(final MayaService svc, final boolean on) {
        svc.runOnMain(() -> {
            Bubble b = svc.bubble();
            if (b != null) b.setNoticePending(on);
        });
    }

    private static android.view.View guideCard;

    /**
     * PC-1, phone test 9: the guide's card near the top of the screen (over Settings' title, not its list), or none
     * (null). It takes no touches, so the user's taps go to Settings under it.
     */
    private static void guideCard(final MayaService svc, final String text) {
        svc.runOnMain(() -> {
            android.view.WindowManager wm = svc.getSystemService(android.view.WindowManager.class);
            if (guideCard != null) {
                try {
                    wm.removeView(guideCard);
                } catch (Exception ignored) {
                }
                guideCard = null;
            }
            if (text == null) return;
            android.widget.TextView t = Ui.text(svc, text, 16, Ui.TEXT);
            int pad = Ui.dp(svc, 16);
            t.setPaddingRelative(pad, Ui.dp(svc, 12), pad, Ui.dp(svc, 12));
            t.setBackground(Ui.rounded(svc, Ui.CARD2, 18));
            t.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
            lp.y = Ui.dp(svc, 28);
            lp.horizontalMargin = 0.04f;
            try {
                wm.addView(t, lp);
                guideCard = t;
            } catch (Exception ignored) { // then the notification and the bubble's box are the way, as before
            }
        });
    }

    /** The bubble out of the way while Maya works in Settings (a question it asks still shows: see Bubble). */
    private static void outOfWay(final MayaService svc, final boolean on) {
        svc.runOnMain(() -> {
            Bubble b = svc.bubble();
            if (b != null) b.setOutOfWay(on);
        });
    }

    static void cancelSetup() {
        if (step == Step.WAITING) set(Step.IDLE, "");
        Context c = MayaApp.context();
        if (c != null) endWait(c);
    }

    /** Forget the pairing and stop the helper (its displays go with it). */
    static void remove(final Context c) {
        Prefs.setBackgroundPaired(c, false);
        displays.clear();
        keepWhy(null, false);
        set(Step.IDLE, "");
        new Thread(() -> {
            HiddenMute.restoreAllNow(c); // while the helper still runs: what Maya silenced is heard again
            try {
                call(c, "quit");
            } catch (IOException ignored) {
            }
            try {
                Linux.exec(c, "rm -f /root/.android/adbkey /root/.android/adbkey.pub", 30);
            } catch (Exception ignored) {
            }
        }).start();
    }

    // ------------------------------------------------------------------ Settings, walked by Maya itself

    /** A label of Android's Settings app in the phone's language (its own text, by its name there), or null. */
    private static String settingsLabel(Context c, String name) {
        try {
            Context s = c.createPackageContext("com.android.settings", 0);
            int id = s.getResources().getIdentifier(name, "string", "com.android.settings");
            return id == 0 ? null : s.getString(id);
        } catch (Exception e) {
            return null;
        }
    }

    private interface Match {
        boolean is(AccessibilityNodeInfo n);
    }

    private static AccessibilityNodeInfo first(AccessibilityNodeInfo n, Match m, int depth) {
        if (n == null || depth > 40) return null;
        if (m.is(n)) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo f = first(n.getChild(i), m, depth + 1);
            if (f != null) return f;
        }
        return null;
    }

    /**
     * The first node that matches in a window of Settings, or null. PC-1, phone test 7: any window on the screen but
     * Maya's own and the status bar's, so a maker's settings app (another package) and Android's dialogs count too.
     */
    private static AccessibilityNodeInfo inSettings(MayaService svc, Match m) {
        try {
            String own = svc.getPackageName();
            for (AccessibilityNodeInfo root : allRoots(svc)) {
                if (app.maya.background.PairingText.INSTANCE.ignored(String.valueOf(root.getPackageName()), own)) continue;
                AccessibilityNodeInfo f = first(root, m, 0);
                if (f != null) return f;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static AccessibilityNodeInfo await(MayaService svc, Match m, long ms) {
        long until = System.currentTimeMillis() + ms;
        do {
            AccessibilityNodeInfo n = inSettings(svc, m);
            if (n != null) return n;
            sleep(300);
        } while (System.currentTimeMillis() < until && going());
        return null;
    }

    /** Maya walks Settings only while the set-up waits for the pairing dialog, or Start now asked for it. */
    private static volatile boolean walking;

    private static boolean going() {
        return (step == Step.WAITING || walking) && System.currentTimeMillis() < walkUntil;
    }

    private static boolean click(AccessibilityNodeInfo n) {
        for (int i = 0; n != null && i < 5; i++, n = n.getParent())
            if (n.isClickable()) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return false;
    }

    /**
     * Developer options → Wireless debugging (switched on if it's off, "Allow" on Android's question), and only with
     * pair on into the Wireless debugging page and its "Pair device with pairing code" (a phone that is paired already
     * needs just the switch: the port is found as adb finds it, see portsOnceOn). The rows are found by Settings' own labels, so in any language; where one
     * isn't found this stops and the user goes on by hand (the set-up's loop sees the pairing dialog either way).
     * With pair, returns the port the page shows for connecting (0 when it didn't get that far); without, 0.
     */
    /** Where Maya's own walk through Settings stopped short, for the error the user reports ("" when it didn't). */
    private static volatile String walkStopped = "";

    private static int stopped(String where) {
        walkStopped = where;
        return 0;
    }

    /** One walk through Settings at a time (Start now's and the lock notification's shared walking and alwaysAllow). */
    private static final Object WALK = new Object();

    /** Maya's own walk through Settings for Start now, with the note on the screen while it lasts. */
    private static int walk(MayaService svc, boolean pairToo) {
        return walk(svc, pairToo, false);
    }

    /** always: tick "Always allow on this network" on Android's question too. */
    private static int walk(MayaService svc, boolean pairToo, boolean always) {
        synchronized (WALK) {
            walking = true;
            walkUntil = System.currentTimeMillis() + WALK_MS; // (PC-1, phone test 8: every walk ends)
            alwaysAllow = always;
            walkNote(svc, true);
            outOfWay(svc, true);
            try {
                return openWireless(svc, pairToo);
            } finally {
                walking = false;
                alwaysAllow = false;
                walkNote(svc, false);
                outOfWay(svc, false);
            }
        }
    }

    /** Tick "Always allow on this network" on Android's question too (the lock's notification: see below). */
    private static volatile boolean alwaysAllow;

    /**
     * For the lock's "allow it on this Wi-Fi" notification: the walk Start now does (Developer options, the switch
     * flipped there the way a finger does, so Android asks about this Wi-Fi; "Always allow" ticked and Allow tapped).
     * Before, the notification only opened Settings on the switch and left the tap to the user, which read as "it
     * opened Developer options and did nothing". True when Wireless debugging is on afterwards.
     */
    static boolean switchWirelessInSettings(MayaService svc) {
        walk(svc, false, true);
        sleep(1500); // (the phone takes a moment to say it is on)
        return DebugLock.reallyOn(svc);
    }

    private static android.view.View walkNote;

    /**
     * A line at the bottom of the screen while Maya itself works in Settings (it opens Developer options and flips
     * Wireless debugging): without it the screen changed by itself with no word of who did it. A small window that
     * takes no touches, like the bubble; the walk reads Settings' own window only, so the line can't mislead it.
     */
    private static void walkNote(final MayaService svc, final boolean show) {
        svc.runOnMain(() -> {
            android.view.WindowManager wm = svc.getSystemService(android.view.WindowManager.class);
            if (walkNote != null) {
                try {
                    wm.removeView(walkNote);
                } catch (Exception ignored) {
                }
                walkNote = null;
            }
            if (!show) return;
            android.widget.TextView t = Ui.text(svc, svc.getString(R.string.background_using_screen), 14, Ui.TEXT);
            int pad = Ui.dp(svc, 16);
            t.setPaddingRelative(pad, Ui.dp(svc, 12), pad, Ui.dp(svc, 12));
            t.setBackground(Ui.rounded(svc, Ui.CARD2, 22));
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT, android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL;
            lp.y = Ui.dp(svc, 96);
            try {
                wm.addView(t, lp);
                walkNote = t;
            } catch (Exception ignored) { // then it walks without the line, as before
            }
        });
    }

    /** The phone's own words for one row or switch (Settings' texts by name, in its language), then the English. */
    private static List<String> labels(Context c, String english, String... names) {
        List<String> out = new ArrayList<>();
        for (String n : names) {
            String s = settingsLabel(c, n);
            if (s != null && !s.trim().isEmpty() && !out.contains(s.trim())) out.add(s.trim());
        }
        if (!out.contains(english)) out.add(english);
        return out;
    }

    private static Match textAny(final List<String> labels) {
        return n -> {
            if (n.getText() == null || !n.isVisibleToUser()) return false;
            String t = n.getText().toString().trim();
            for (String l : labels) if (l.equalsIgnoreCase(t)) return true;
            return false;
        };
    }

    /**
     * PC-1, phone test 7: the Wireless debugging page itself, where the phone has a door to it (newer Android's
     * Settings does; on others the start is refused and Maya goes through Developer options). True when it opened.
     */
    private static boolean openWirelessPage(MayaService svc) {
        // PC-1, phone test 9: each door this phone may have, the first that opens (none is depended on)
        android.content.Intent[] doors = {
                new android.content.Intent().setClassName("com.android.settings", "com.android.settings.Settings$WirelessDebuggingActivity"),
                new android.content.Intent("com.android.settings.WIRELESS_DEBUGGING"),
                new android.content.Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"),
                new android.content.Intent().setClassName("com.android.settings", "com.android.settings.SubSettings")
                        .putExtra(":settings:show_fragment", "com.android.settings.development.WirelessDebuggingFragment"),
        };
        for (android.content.Intent i : doors) {
            try {
                if (i.getComponent() == null && svc.getPackageManager().resolveActivity(i, 0) == null) continue;
                svc.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP));
                pageStarted = true;
                return true;
            } catch (Exception e) { // (not there, or not open to other apps)
            }
        }
        return false;
    }

    /** Nothing on the screen that Maya can read (realme UI's Settings): only a window it can't see into. */
    private static boolean nothingReadable(MayaService svc) {
        return inSettings(svc, n -> n.getText() != null && n.getText().length() > 0) == null;
    }

    /**
     * A swipe up the middle of the screen, Maya's own: for a Developer options list that doesn't say it scrolls
     * (realme UI 2 on the Narzo 20, phone test 7). False when Android didn't take it.
     */
    private static boolean swipeUp(MayaService svc) {
        try {
            android.util.DisplayMetrics dm = svc.getResources().getDisplayMetrics();
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(dm.widthPixels / 2f, dm.heightPixels * 0.72f);
            path.lineTo(dm.widthPixels / 2f, dm.heightPixels * 0.32f);
            android.accessibilityservice.GestureDescription g = new android.accessibilityservice.GestureDescription.Builder()
                    .addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 350)).build();
            svc.autoPauser().ownGesture(350); // Maya's own touch: not the user taking the phone
            boolean ok = svc.dispatchGesture(g, null, null);
            sleep(700);
            return ok;
        } catch (Exception e) {
            return false;
        }
    }

    /** What's on the screen, in short: when a scroll leaves it the same, the list is at its end. */
    private static String screenShape(MayaService svc) {
        StringBuilder b = new StringBuilder();
        for (AccessibilityNodeInfo r : allRoots(svc)) {
            if (!svc.getPackageName().contentEquals(String.valueOf(r.getPackageName()))) {
                List<String> t = new ArrayList<>();
                collect(r, t, new boolean[1], 0, new java.util.HashSet<>(), new int[1]);
                b.append(t.size() > 30 ? t.subList(0, 30) : t);
            }
            recycle(r);
        }
        return b.toString();
    }

    /** Android's question about this Wi-Fi after the switch ("Allow"), answered, with "Always allow" where asked for. */
    private static void allowOnWifi(MayaService svc) {
        AccessibilityNodeInfo allow = await(svc, n -> "android:id/button1".equals(n.getViewIdResourceName()), 4000);
        if (allow != null && alwaysAllow) {
            // "Always allow on this network" ticked too, as the lock's notification asks for, or the phone asks again at
            // every access point change (its own check box, by its id; where a maker named it otherwise nothing is ticked)
            try {
                android.view.accessibility.AccessibilityWindowInfo w = allow.getWindow();
                AccessibilityNodeInfo root = w == null ? null : w.getRoot();
                AccessibilityNodeInfo always = root == null ? null : first(root, n -> n.isCheckable() && !n.isChecked()
                        && n.getViewIdResourceName() != null && n.getViewIdResourceName().endsWith(":id/alwaysUse"), 0);
                if (always != null) {
                    always.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    sleep(200);
                }
            } catch (Exception ignored) {
            }
        }
        if (allow != null) click(allow);
        sleep(1500);
    }

    /**
     * The Wireless debugging page's own switch, when it's off: the one named as Settings names it, or the only switch
     * on the page (realme UI and ColorOS put it there, not in Developer options' row). Null when none is off.
     */
    private static AccessibilityNodeInfo pageSwitch(MayaService svc, List<String> names) {
        AccessibilityNodeInfo sw = rowSwitch(inSettings(svc, textAny(names)));
        if (sw != null) return sw.isChecked() ? null : sw;
        // the only switch on the page, and only on that page: never on Developer options (its other switches)
        if (inSettings(svc, textAny(labels(svc, "Developer options", "development_settings_title"))) != null) return null;
        final List<AccessibilityNodeInfo> all = new ArrayList<>();
        inSettings(svc, n -> {
            if (n.isCheckable() && n.isVisibleToUser()) all.add(n);
            return false;
        });
        return all.size() == 1 && !all.get(0).isChecked() ? all.get(0) : null;
    }

    /**
     * The switch in the row of this label, or null. It looks up to the row and never into the list that holds the
     * rows: in a row with no switch of its own (realme UI's Wireless debugging), that would find another row's switch.
     */
    private static AccessibilityNodeInfo rowSwitch(AccessibilityNodeInfo label) {
        AccessibilityNodeInfo row = label;
        for (int i = 0; i < 4 && row != null; i++, row = row.getParent()) {
            if (i > 0 && (row.isScrollable() || isList(row))) return null;
            AccessibilityNodeInfo sw = first(row, n -> n.isCheckable(), 0);
            if (sw != null) return sw;
        }
        return null;
    }

    private static int openWireless(final MayaService svc, boolean pairToo) {
        walkStopped = "";
        final List<String> wireless = labels(svc, "Wireless debugging", "enable_adb_wireless", "adb_wireless_settings");
        final List<String> switches = new ArrayList<>(labels(svc, "Use wireless debugging", "wireless_debugging_main_switch_title"));
        switches.addAll(wireless);
        final List<String> pair = labels(svc, "Pair device with pairing code", "adb_pair_method_code_title");
        // the page itself first, where the phone opens it straight (it has the switch and the pairing row)
        boolean opened = openWirelessPage(svc);
        boolean onPage = opened && await(svc, n -> textAny(pair).is(n) || textAny(switches).is(n), 4000) != null;
        // PC-1, phone test 9: the page opened but can't be read: it stays (Developer options over it would undo it);
        // the guide's card tells the user to tap "Pair device with pairing code"
        if (!onPage && opened && nothingReadable(svc)) return stopped("the " + wireless.get(0) + " page opened, but Maya can't read it");
        if (!onPage) {
            svc.runOnMain(() -> {
                try {
                    // Android's own Settings scrolls to a row named this way and marks it (its key has been the same since
                    // Android 11); a maker's Settings that doesn't know the extras just opens the page
                    android.os.Bundle row = new android.os.Bundle();
                    row.putString(":settings:fragment_args_key", "toggle_adb_wireless");
                    svc.startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                            .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
                            .putExtra(":settings:show_fragment_args", row)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP));
                } catch (Exception ignored) {
                }
            });
            // Developer options open: their title or a list (realme UI 2's doesn't say it scrolls: phone test 7)
            final List<String> dev = labels(svc, "Developer options", "development_settings_title");
            await(svc, n -> n.isScrollable() || textAny(dev).is(n) || textAny(wireless).is(n), 5000);
            sleep(500);
            AccessibilityNodeInfo title = null;
            String before = null;
            int same = 0;
            for (int i = 0; i < 40 && going() && title == null; i++) {
                title = inSettings(svc, textAny(wireless));
                if (title != null) break;
                // the list itself: on stock Android the page's collapsing title bar is scrollable too, comes first, and
                // answers "scrolled" for ever without moving the list (issue #29, a Pixel)
                AccessibilityNodeInfo list = inSettings(svc, n -> n.isScrollable() && isList(n));
                if (list == null) list = inSettings(svc, n -> n.isScrollable());
                boolean moved = list != null && list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                if (moved) sleep(450);
                else moved = swipeUp(svc); // a list that doesn't say it scrolls: a swipe, as a finger does
                String now = screenShape(svc);
                same = now.equals(before) ? same + 1 : 0; // (scrolled to the end: nothing moves any more)
                before = now;
                if (!moved || same >= 2) break;
            }
            if (title == null) return stopped("no row named \"" + wireless.get(0) + "\" in Developer options");
            sleep(400); // the list comes to rest
            title = inSettings(svc, textAny(wireless));
            if (title == null) return stopped("the row \"" + wireless.get(0) + "\" went out of sight");
            AccessibilityNodeInfo sw = rowSwitch(title);
            if (sw != null && !sw.isChecked()) { // a switch in the row itself (stock Android)
                if (!sw.isEnabled() || !click(sw)) return stopped("the switch of \"" + wireless.get(0) + "\" can't be turned on (no Wi-Fi?)"); // the user sees why
                allowOnWifi(svc);
                title = inSettings(svc, textAny(wireless));
                if (title == null) return stopped("the row \"" + wireless.get(0) + "\" was gone after switching it on");
            }
            if (!pairToo && sw != null) return 0; // switched on (or on already): the page itself is only for pairing
            if (!click(title)) return stopped("the row \"" + wireless.get(0) + "\" took no tap");
            sleep(800); // (the page opens over the list, whose row has the same name)
            await(svc, n -> textAny(pair).is(n) || textAny(switches).is(n), 4000);
        }
        // on the Wireless debugging page: its own switch where it's off (realme UI and ColorOS keep it here)
        if (!wirelessDebuggingOn(svc)) {
            AccessibilityNodeInfo sw = pageSwitch(svc, switches);
            if (sw != null) {
                if (!sw.isEnabled() || !click(sw)) return stopped("the switch of \"" + wireless.get(0) + "\" can't be turned on (no Wi-Fi?)");
                allowOnWifi(svc);
            }
        }
        if (!pairToo) return 0;
        AccessibilityNodeInfo code = await(svc, textAny(pair), 6000);
        if (code == null) return stopped("no \"" + pair.get(0) + "\" on the " + wireless.get(0) + " screen");
        // this screen also shows the port to connect to: no need to look for it
        int port = 0;
        AccessibilityNodeInfo address = inSettings(svc, n -> n.getText() != null && ADDRESS.matcher(n.getText().toString().trim()).matches());
        if (address != null) {
            Matcher m = ADDRESS.matcher(address.getText().toString().trim());
            if (m.matches()) port = Integer.parseInt(m.group(1));
        }
        if (port > 0) Prefs.setBackgroundAdbPort(svc, port);
        click(code);
        tappedPair = true; // (the dialog is likely open now: see beginSetup's wait)
        return port;
    }

    /** The pairing code the user typed into the bubble (askForCode), as {code, port or null}, or null. */
    private static volatile String[] typed;
    /** That question is open; not before when it is asked again (after "It isn't open yet"); how often it was asked. */
    private static volatile boolean asking;
    private static volatile long askAgainAt;
    private static volatile int asks;
    /** Signs the dialog is open: Maya's walk tapped its row; its own fields are on screen (pairingDialog's last look). */
    private static volatile boolean tappedPair, dialogSeen;
    /** Settings is in front right now, or a window Maya can't read at all (pairingDialog's last look). */
    private static volatile boolean settingsInFront, frontUnread;
    /** Which setup attempt runs: an earlier one's question, still open, is told apart by it. */
    private static volatile int attempt;

    /**
     * Asks in the bubble for the code that "Pair with device" shows, next to the bubble so the dialog stays open; it
     * closes by itself if Maya reads the dialog meanwhile. A code goes to typed (Maya finds the port itself, see
     * pairingPorts: a number typed beside the code is as likely the connect port, which doesn't pair); an answer
     * without one is asked again at once; "It isn't open yet", a closed question or none in time asks again later
     * (see beginSetup's wait). mine: the setup attempt it belongs to; in a later one it counts for nothing.
     */
    private static void askForCode(MayaService svc, final int mine) {
        new Thread(() -> {
            McpServer.CALLER_REMOTE.set("Maya"); // (the card's label: Maya's own question, of no chat or session)
            try {
                for (int i = 0; i < 3 && step == Step.WAITING && attempt == mine; i++) {
                    // what closes the question by itself: Maya read the dialog after all (kept: the question looks
                    // twice, and a second look that finds nothing must not undo the first), or this setup is over
                    final String[][] read = {null};
                    final boolean[] over = {false};
                    String a = svc.askQuestion(svc.getString(R.string.background_type_code),
                            java.util.Collections.singletonList(svc.getString(R.string.background_no_code)), true, () -> {
                                if (read[0] == null && !over[0]) {
                                    // (or the code came in the notification meanwhile: PC-1, phone test 8)
                                    // (PC-1, phone test 9: or the notification asks now: the bubble goes off its button)
                                    if (step != Step.WAITING || attempt != mine || typed != null || noticeUp) over[0] = true;
                                    else read[0] = dialogRead; // (the wait's own reads: one reader at a time)
                                }
                                return read[0] != null || over[0] ? "read" : null;
                            });
                    if (attempt != mine || step != Step.WAITING) return; // (another attempt's by now, or over)
                    if (read[0] != null) {
                        typed = read[0];
                        return;
                    }
                    if (over[0] || !a.startsWith("ANSWER (typed")) return; // the button, closed, or no answer in time
                    // PC-1, phone test 7: the code and the port the dialog shows under "IP address & Port" (that one is
                    // tried first; Maya finds the port itself when only the code was typed, see pairingPorts)
                    app.maya.background.PairingText.Found t = app.maya.background.PairingText.INSTANCE.typed(a.substring(a.indexOf(':') + 1));
                    if (t != null) {
                        typed = new String[]{t.getCode(), t.getPort() == null ? null : String.valueOf(t.getPort())};
                        return;
                    }
                }
            } catch (Exception ignored) {
            } finally {
                McpServer.CALLER_REMOTE.remove();
                if (attempt == mine) { // (asked again in a while, if the code still isn't there)
                    askAgainAt = System.currentTimeMillis() + 45_000;
                    asking = false;
                }
            }
        }, "pair-code-ask").start();
    }

    /**
     * The 6-digit pairing code in what the user typed, or null: digits of any script, written in one piece or as
     * "482 913" (with spaces or dashes inside it).
     */
    static String codeIn(String said) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < said.length(); ) {
            int cp = said.codePointAt(i), d = Character.digit(cp, 10);
            b.append(d >= 0 ? String.valueOf(d) : new String(Character.toChars(cp)));
            i += Character.charCount(cp);
        }
        Matcher whole = Pattern.compile("(?<!\\d)(\\d{6})(?!\\d)").matcher(b);
        if (whole.find()) return whole.group(1);
        Matcher parts = Pattern.compile("(?<!\\d)(\\d{3})[ \\-\u00a0](\\d{3})(?!\\d)").matcher(b);
        return parts.find() ? parts.group(1) + parts.group(2) : null;
    }

    private static boolean isList(AccessibilityNodeInfo n) {
        String cls = String.valueOf(n.getClassName()), id = String.valueOf(n.getViewIdResourceName());
        return cls.endsWith("RecyclerView") || cls.endsWith("ListView") || id.endsWith(":id/recycler_view") || id.endsWith(":id/list");
    }

    private static final Pattern ADDRESS = Pattern.compile("^(?:\\d{1,3}\\.){3}\\d{1,3}:(\\d{4,5})$");

    /**
     * Every window on the user's screen (PC-1, phone test 7): the ones Android lists as interactive, those of the
     * default display (dialogs and system windows too, on Android 11 the dialog can be a window of its own that the
     * first list leaves out), and the active window's root. One entry per window.
     */
    static List<AccessibilityNodeInfo> allRoots(MayaService svc) {
        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        List<AccessibilityWindowInfo> ws = new ArrayList<>();
        try {
            ws.addAll(svc.getWindows());
        } catch (Exception ignored) {
        }
        try {
            List<AccessibilityWindowInfo> d = svc.getWindowsOnAllDisplays().get(Display.DEFAULT_DISPLAY);
            if (d != null) ws.addAll(d);
        } catch (Exception ignored) {
        }
        for (AccessibilityWindowInfo w : ws) {
            if (w == null || !seen.add(w.getId())) continue;
            AccessibilityNodeInfo r = null;
            try {
                r = w.getRoot();
            } catch (Exception ignored) {
            }
            if (r != null) roots.add(r);
        }
        try {
            AccessibilityNodeInfo active = svc.getRootInActiveWindow();
            if (active != null && seen.add(active.getWindowId())) roots.add(active);
        } catch (Exception ignored) {
        }
        return roots;
    }

    /** The phone's own words for the pairing dialog (Settings' texts by name, in its language), for PairingText. */
    private static List<String> pairingLabels(Context c) {
        List<String> out = new ArrayList<>();
        for (String name : new String[]{"adb_pairing_device_dialog_title", "adb_pairing_device_dialog_pairing_code_label",
                "adb_pair_method_code_title"}) {
            String s = settingsLabel(c, name);
            if (s != null && !s.trim().isEmpty()) out.add(s);
        }
        return out;
    }

    /**
     * {code, port} when "Pair with device" shows right now, else null. The port is null when the dialog doesn't show
     * it: Android 17 moved the address to a page of its own (issue #29), so it's found another way (see pairingPorts).
     * PC-1, phone test 7: every window is read (dialogs and system windows too), not only Settings' page behind the
     * dialog; PairingText decides which window is the dialog. Notifications and Maya's own windows are never read.
     */
    private static final Object READING = new Object();

    private static String[] pairingDialog(MayaService svc) {
        synchronized (READING) { // (one read at a time: the wait's and the bubble question's)
            return pairingDialog0(svc);
        }
    }

    private static String[] pairingDialog0(MayaService svc) {
        try {
            java.util.Set<String> apps = new java.util.LinkedHashSet<>();
            boolean settings = false, unread = false;
            sawDialogFields = false;
            java.util.Set<String> shapes = new java.util.LinkedHashSet<>();
            int[] texts = {0};
            List<app.maya.background.PairingText.Window> windows = new ArrayList<>();
            String own = svc.getPackageName();
            try {
                for (AccessibilityWindowInfo w : svc.getWindows()) {
                    // (an app's window, as the dialog would be: bars and overlays that give nothing don't count)
                    if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) unread = true;
                    else recycle(r);
                }
            } catch (Exception ignored) {
            }
            for (AccessibilityNodeInfo root : allRoots(svc)) {
                try {
                    String pkg = String.valueOf(root.getPackageName());
                    apps.add(pkg);
                    if (app.maya.background.PairingText.INSTANCE.ignored(pkg, own)) continue;
                    if (pkg.toLowerCase(java.util.Locale.ROOT).contains("settings")) settings = true;
                    List<String> all = new ArrayList<>();
                    boolean[] fields = {false};
                    collect(root, all, fields, 0, shapes, texts);
                    if (fields[0]) sawDialogFields = true;
                    windows.add(new app.maya.background.PairingText.Window(pkg, all, fields[0]));
                } finally {
                    recycle(root); // (read for its texts only: PC-1, phone test 8)
                }
            }
            if (unread) apps.add("(a window Maya can't read)");
            app.maya.background.PairingText.Found f = app.maya.background.PairingText.INSTANCE.pick(windows, pairingLabels(svc), own);
            if (f != null) return new String[]{f.getCode(), f.getPort() == null ? null : String.valueOf(f.getPort())};
            settingsInFront = settings;
            frontUnread = unread;
            dialogSeen = sawDialogFields;
            // what Maya could see instead, for the reason when setup gives up (issue #93): the apps in front and how
            // many texts all their windows had, with the shapes of the numbers among them (digits as #, never the numbers)
            String now = "in front: " + (apps.isEmpty() ? "no window" : android.text.TextUtils.join(", ", apps))
                    + "; " + windows.size() + " windows read, " + texts[0] + " texts, numbers shaped: "
                    + (shapes.isEmpty() ? "none" : shapes);
            if (settings || lastSeen == null || !lastSeen.contains("texts")) lastSeen = now;
        } catch (Exception e) {
            lastSeen = "reading the screen failed: " + e;
            frontUnread = true;
        }
        return null;
    }

    /** scan's note for pairingDialog: the dialog's own fields were among what it read. */
    private static volatile boolean sawDialogFields;

    /** What pairingDialog last saw in place of the dialog (see there), for the reason when setup gives up. */
    private static volatile String lastSeen;

    /** A window's texts in order (text, else content description), and whether the dialog's own fields are there. */
    private static void collect(AccessibilityNodeInfo n, List<String> out, boolean[] fields, int depth,
                                java.util.Set<String> shapes, int[] texts) {
        if (n == null || depth > 40 || out.size() > 600) return;
        CharSequence t = n.getText();
        if (t == null || t.toString().trim().isEmpty()) t = n.getContentDescription();
        String id = String.valueOf(n.getViewIdResourceName());
        // (Android's own names for the dialog's fields: it is open, also where its code isn't one Maya knows)
        if (id.endsWith(":id/pairing_code") || id.endsWith(":id/ip_addr") || id.endsWith(":id/pairing_caption")) fields[0] = true;
        if (t != null) {
            String s = t.toString().trim();
            if (!s.isEmpty()) {
                texts[0]++;
                out.add(s);
                if (s.length() <= 30 && s.matches(".*\\d.*") && shapes.size() < 12) shapes.add(s.replaceAll("\\d", "#").replaceAll("[^#:. -]", "x"));
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo ch = n.getChild(i);
            collect(ch, out, fields, depth + 1, shapes, texts);
            recycle(ch); // (PC-1, phone test 8: Maya's memory grew from 11 to 62 MB while it read the screen in a loop)
        }
    }

    /** Gives a node read only for its texts back to Android's pool (Android 11 and 12; later ones need nothing). */
    static void recycle(AccessibilityNodeInfo n) {
        if (n == null || android.os.Build.VERSION.SDK_INT >= 33) return;
        try {
            n.recycle();
        } catch (Exception ignored) { // (already given back)
        }
    }
    /**
     * Opens a screen on the user's real screen, not a session's hidden one: Android's installer and its "allow from
     * this source" page are for the user to tap (an agent's taps are refused there), so on a hidden screen they'd
     * wait where nobody can see them.
     */
    static void startOnUserScreen(android.content.Context c, android.content.Intent i) {
        android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY);
        c.startActivity(i, o.toBundle());
    }
}
