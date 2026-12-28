package app.maya;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.Gravity;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import static app.maya.Ui.*;

/**
 * Settings → Check Maya: tests each part live (off the main thread, each with a short timeout) and says what's wrong
 * in a sentence, with a button that fixes it or opens the right settings. The screen may show the raw sentence. The
 * report (to copy or email) lists only known checks, a short fixed result, a known error category, and plain numbers
 * with limits — never chats, screen text, helper output, contact names, phone numbers, email addresses, keys, tokens,
 * file paths, or the signed-in account. ReportSanitizer.clean is a second net on that text.
 */
public class CheckActivity extends Screen {
    /** About what an agent, node and Alpine's packages need to install or update. */
    static final long SPACE_NEEDED = 1024L * 1024 * 1024;

    static final String REPORT_WORKS = "works", REPORT_FAILED = "failed",
            REPORT_NOT_SET_UP = "not set up", REPORT_UNKNOWN = "unknown";
    static final long REPORT_NUMBER_MAX = 1_000_000_000_000_000L;

    private static final String[] REPORT_CHECKS = {
            "accessibility", "notifications", "battery", "linux", "helper", "background", "server", "agent", "network", "space"};
    private static final String[] REPORT_RESULTS = {REPORT_WORKS, REPORT_FAILED, REPORT_NOT_SET_UP, REPORT_UNKNOWN};
    private static final String[] REPORT_CATEGORIES = {"missing", "start", "permission", "version", "kept", "reach", "space"};

    /** One check's result: ok, a sentence for the screen, the fix (null: none), and allowlisted report fields. */
    static final class Result {
        final String name, detail;
        final boolean ok;
        final String fixLabel;
        final Runnable fix;
        final String check, outcome, category;
        final Long number;

        Result(String name, boolean ok, String detail, String fixLabel, Runnable fix,
               String check, String outcome, String category, Long number) {
            this.name = name;
            this.ok = ok;
            this.detail = detail;
            this.fixLabel = fixLabel;
            this.fix = fix;
            this.check = check;
            this.outcome = outcome;
            this.category = category;
            this.number = number;
        }
    }

    private LinearLayout body;
    private final List<Result> results = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.check_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 4), dp(this, 20), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame));
        if (state != null) {
            walking = state.getBoolean("walking");
            started = state.getBoolean("started");
            pending = state.getString("pending");
            ArrayList<String> w = state.getStringArrayList("walked");
            if (w != null) walked = w;
        } else if (getIntent().getBooleanExtra("walk", false)) {
            walking = true; // from Settings' setup card: the walk starts as the screen shows (onResume)
        }
    }

    /**
     * Runs Screen's and Activity's resume work only: restores access, reloads the theme and recreates if needed.
     * Subclasses that draw their own screen call this from onResume instead of calling {@link #onResume()}, so the
     * framework gets its resume call without Buddy's live check and setup walk.
     */
    protected void resumeScreen() {
        super.onResume();
    }

    @Override
    protected void onResume() {
        resumeScreen();
        paused = false;
        run(); // again after a fix in Android's settings
        if (fallback != null) { // the settings Android's question gave way to: the walk goes on after them
            Intent f = fallback;
            fallback = null;
            openScreen(f);
            return;
        }
        if (walking && (pending != null || !started)) { // back from the last one's screen (or just opened): the next
            pending = null;
            started = true;
            body.post(this::walkNext);
        }
    }

    @Override
    protected void onPause() {
        paused = true;
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("walking", walking);
        out.putBoolean("started", started);
        out.putString("pending", pending);
        out.putStringArrayList("walked", walked);
    }

    // ------------------------------------------------------- set up what's missing

    /**
     * "Set up what's missing": each permission the user's setup needs and doesn't have, one after another. The first
     * one's screen opens; coming back to Maya opens the next one's, whether it was granted or not (each opens once
     * per walk, so one the user leaves off doesn't come back), until none is left.
     */
    private boolean walking, started;
    /** The one whose screen is open, or null. */
    private String pending;
    private ArrayList<String> walked = new ArrayList<>();
    /** Before Maya asked Android for a permission itself: would Android have explained it (the user said no once)? */
    private boolean rationaleBefore, paused;
    /** Android didn't put its question to the user: the app's settings, to open once Maya is in front again. */
    private Intent fallback;
    private static final int ASK_NOTIFY = 41; // (each permission Maya asks for itself)

    private void startWalk() {
        walking = true;
        started = true;
        pending = null;
        walked = new ArrayList<>();
        walkNext();
    }

    private void walkNext() {
        if (!walking || isFinishing()) return;
        List<String> left = SetupState.missing(this);
        for (String id : left) {
            if (walked.contains(id)) continue;
            int total = walked.size() + countNew(left);
            walked.add(id);
            pending = id;
            Toast.makeText(this, getString(R.string.walk_step, SetupState.name(this, id), walked.size(), total),
                    Toast.LENGTH_LONG).show();
            open(id);
            return;
        }
        walking = false;
        pending = null;
        if (left.isEmpty()) {
            Toast.makeText(this, R.string.walk_all_set, Toast.LENGTH_LONG).show();
        } else {
            StringBuilder b = new StringBuilder();
            for (String id : left) b.append(b.length() > 0 ? ", " : "").append(SetupState.name(this, id));
            messageSheet(this, getString(R.string.walk_left_title), getString(R.string.walk_left_text, b.toString()),
                    getString(R.string.walk_again), false, this::startWalk);
        }
        run();
    }

    /** Of those left, the ones this walk hasn't opened yet. */
    private int countNew(List<String> left) {
        int k = 0;
        for (String id : left) if (!walked.contains(id)) k++;
        return k;
    }

    /** Opens the screen that grants it (or asks Android for it); a walk goes on when the user comes back. */
    private void open(String id) {
        if (SetupState.A11Y.equals(id)) { // after the disclosure; "No thanks" goes on to the next
            Ui.openAccessibilitySettings(this, () -> {
                if (walking && SetupState.A11Y.equals(pending)) {
                    pending = null;
                    walkNext();
                }
            });
            return;
        }
        String[] perms = SetupState.asked(id);
        if (perms != null) {
            rationaleBefore = shouldShowRequestPermissionRationale(perms[0]);
            requestPermissions(perms, ASK_NOTIFY);
            return;
        }
        openScreen(SetupState.screen(this, id));
    }

    private void openScreen(Intent i) {
        try {
            startActivity(i);
        } catch (Exception e) { // this phone has no such screen after all: on to the next
            if (walking) {
                pending = null;
                body.post(this::walkNext);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != ASK_NOTIFY) return;
        boolean ok = results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
        // Android didn't put the question to the user (they said no for good before: no explanation offered before
        // nor after; a no in the question itself leaves one, or was said with one): the app's own settings instead (its notification settings for notifications), where it can still be
        // allowed. Opened once Maya is in front again, not over Android's question as it goes.
        if (!ok && perms.length > 0 && !rationaleBefore && !shouldShowRequestPermissionRationale(perms[0])) {
            fallback = SetupState.NOTIFY.equals(pending)
                    ? new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                    : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
            if (!paused) {
                Intent f = fallback;
                fallback = null;
                openScreen(f);
            }
        }
        // otherwise coming back from Android's question goes on to the next (onResume)
    }

    private void run() {
        body.removeAllViews();
        body.addView(text(this, getString(R.string.check_running), 14, MUTED), full());
        new Thread(() -> {
            List<Result> r = checks();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                results.clear();
                results.addAll(r);
                render();
            });
        }, "check").start();
    }

    /** After Helper.resync: Buddy's screen draws its checks again; MayaCheckActivity refreshes its own. */
    protected void helperResynced() {
        run();
    }

    /** Buddy's live checks and repairs; MayaCheckActivity shows them too so none are lost. */
    List<Result> checks() {
        List<Result> r = new ArrayList<>();
        MayaService svc = MayaService.get();
        // dropped by Android, and Maya may switch it back on itself: that first, and a moment for it to connect
        if (svc == null && (MayaService.restoreAccess(this) || MayaService.accessRestoring())) {
            for (int i = 0; i < 15 && (svc = MayaService.get()) == null; i++) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException ignored) {
                }
            }
        }
        String notBack = MayaService.notRestored(); // (why Maya didn't put it back itself: for the screen only)
        r.add(new Result(getString(R.string.check_a11y), svc != null, svc != null ? null : getString(R.string.check_a11y_bad)
                + (notBack == null ? "" : "\n(" + notBack + ")"),
                getString(R.string.check_open_settings), () -> Ui.openAccessibilitySettings(this),
                "accessibility", svc != null ? REPORT_WORKS : REPORT_FAILED, svc != null ? null : "permission", null));

        if (SetupState.rulesWanted(this)) {
            boolean granted = SetupState.granted(this, SetupState.LISTENER);
            r.add(new Result(getString(R.string.check_notifications), granted, granted ? null : getString(R.string.check_notifications_bad),
                    getString(R.string.check_open_settings), () -> open(SetupState.LISTENER),
                    "notifications", granted ? REPORT_WORKS : REPORT_NOT_SET_UP, null, null));
        }

        boolean battery = SetupState.granted(this, SetupState.BATTERY);
        r.add(new Result(getString(R.string.check_battery), battery, battery ? null : getString(R.string.check_battery_bad),
                getString(R.string.check_fix), () -> open(SetupState.BATTERY),
                "battery", battery ? REPORT_WORKS : REPORT_FAILED, battery ? null : "permission", null));

        Runnable openSettings = () -> startActivity(new Intent(this, SetupActivity.class));
        if (!Linux.installed(this)) {
            r.add(new Result(getString(R.string.check_linux), false, getString(R.string.check_linux_missing),
                    getString(R.string.check_open_settings), openSettings,
                    "linux", REPORT_NOT_SET_UP, "missing", null));
        } else {
            long t0 = System.currentTimeMillis();
            String out;
            try {
                out = Linux.exec(this, "true", 20);
            } catch (Exception e) {
                out = String.valueOf(e.getMessage());
            }
            boolean ok = out.trim().endsWith("[exit 0]");
            long secs = (System.currentTimeMillis() - t0) / 1000L;
            r.add(new Result(getString(R.string.check_linux), ok, ok ? getString(R.string.check_linux_ok,
                    (System.currentTimeMillis() - t0) / 1000.0) : getString(R.string.check_linux_bad, clip(out.trim(), 200)),
                    null, null,
                    "linux", ok ? REPORT_WORKS : REPORT_FAILED, ok ? null : "start", ok ? Long.valueOf(secs) : null));
            boolean current = helperCurrent(this);
            r.add(new Result(getString(R.string.check_helper), current, current ? null : getString(R.string.check_helper_bad),
                    getString(R.string.check_fix), () -> new Thread(() -> {
                try {
                    Helper.resync(this);
                } catch (Exception ignored) {
                }
                runOnUiThread(this::helperResynced);
            }).start(),
                    "helper", current ? REPORT_WORKS : REPORT_FAILED, current ? null : "version", null));
        }

        if (Background.setUp(this)) { // (reports said "All checks OK" with background mode not starting: issue #105)
            boolean alive = Background.alive(this);
            String problem = alive ? Background.problem(this) : null, why = alive ? null : Background.keptWhy(this);
            // Extra helper/kept text stays on this screen. The report uses a known category only.
            if (why != null) why = why.replaceAll("(?m)^\\(Maya saw [^\\n]*\\n?", "")
                    .replaceAll("\\b(?!127\\.0\\.0\\.1\\b)\\d{1,3}(?:\\.\\d{1,3}){3}\\b", "(address)").trim();
            boolean ok = problem == null && why == null;
            String category = ok ? null : !alive ? "start" : why != null ? "kept" : "start";
            r.add(new Result(getString(R.string.background_title), ok, problem != null ? clip(problem, 600)
                    : why != null ? clip(why, 600) : getString(alive ? R.string.background_ready : R.string.background_paired),
                    getString(R.string.check_fix), () -> startActivity(new Intent(this, BackgroundActivity.class)),
                    "background", ok ? REPORT_WORKS : REPORT_FAILED, category, null));
        }

        boolean server = svc != null && health(this);
        r.add(new Result(getString(R.string.check_server), server, server ? null : getString(R.string.check_server_bad, McpServer.PORT),
                getString(R.string.check_open_settings), () -> Ui.openAccessibilitySettings(this),
                "server", server ? REPORT_WORKS : REPORT_FAILED, null, null));

        String agent = Prefs.backend(this);
        Account acc = Account.of(agent);
        boolean installed = SetupState.installed(this, agent), signed = SetupState.signedIn(this, agent);
        String agentOutcome = !installed || !signed ? REPORT_NOT_SET_UP : REPORT_WORKS;
        String agentCategory = !installed ? "missing" : null;
        r.add(new Result(acc.name(), signed, !installed ? getString(R.string.setup_agent_not_installed)
                : !signed ? getString(R.string.setup_agent_not_signed_in)
                : acc.version.isEmpty() ? null : getString(R.string.check_agent_version, acc.version),
                getString(R.string.check_fix), () -> startActivity(new Intent(this, SignInActivity.class).putExtra("agent", agent)),
                "agent", agentOutcome, agentCategory, null));

        String host = null;
        for (String h : new String[]{"github.com", agentHost(agent)}) {
            try {
                InetAddress.getByName(h);
            } catch (Exception e) {
                host = h;
                break;
            }
        }
        r.add(new Result(getString(R.string.check_network), host == null, host == null ? null : getString(R.string.check_network_bad, host),
                null, null,
                "network", host == null ? REPORT_WORKS : REPORT_FAILED, host == null ? null : "reach", null));

        long free = new StatFs(getFilesDir().getPath()).getAvailableBytes();
        String size = Formatter.formatShortFileSize(this, free);
        r.add(new Result(getString(R.string.check_space), free >= SPACE_NEEDED, getString(free >= SPACE_NEEDED
                ? R.string.check_space_ok : R.string.check_space_bad, size), getString(R.string.storage_title),
                () -> startActivity(new Intent(this, StorageActivity.class)),
                "space", free >= SPACE_NEEDED ? REPORT_WORKS : REPORT_FAILED, free >= SPACE_NEEDED ? null : "space",
                Long.valueOf(free)));
        return r;
    }

    /** The phone tools server answers with this install's token. */
    static boolean health(android.content.Context c) {
        try {
            HttpURLConnection con = (HttpURLConnection) new URL("http://127.0.0.1:" + McpServer.PORT + "/health").openConnection();
            con.setConnectTimeout(3000);
            con.setReadTimeout(3000);
            con.setRequestProperty("Authorization", "Bearer " + Prefs.token(c));
            int code = con.getResponseCode();
            con.disconnect();
            return code == 200;
        } catch (Exception e) {
            return false;
        }
    }

    /** HELPER_VERSION in the helper copied into Linux (f), or in the app's own copy (null); 0 if not found. */
    static boolean helperCurrent(android.content.Context c) {
        int want = helperVersion(c, null);
        return want > 0 && want == helperVersion(c, new File(Linux.root(c), "root/bin/maya-run"));
    }

    private static int helperVersion(android.content.Context c, File f) {
        try (BufferedReader in = f == null ? new BufferedReader(new InputStreamReader(c.getAssets().open("linux/maya-run")))
                : new BufferedReader(new FileReader(f))) {
            for (int i = 0; i < 40; i++) {
                String l = in.readLine();
                if (l == null) break;
                if (l.startsWith("HELPER_VERSION=")) return Integer.parseInt(l.substring(15).trim());
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    static String agentHost(String agent) {
        switch (agent) {
            case "codex": return "chatgpt.com";
            case "opencode": return "opencode.ai";
            case "agy": return "generativelanguage.googleapis.com";
            case "grok": return "api.x.ai";
            case "copilot": return "api.githubcopilot.com";
            case "pi": return "pi.dev"; // (its models come from the provider the user connected)
            case "vibe": return "api.mistral.ai";
            case "muse": return "api.meta.ai";
            case "hermes": return "chatgpt.com"; // (or the provider the user connected)
            default: return "api.anthropic.com";
        }
    }

    private void render() {
        body.removeAllViews();
        int failed = 0;
        for (Result r : results) if (!r.ok) failed++;
        TextView sum = title(this, failed == 0 ? getString(R.string.check_all_ok)
                : MayaApp.plural(R.plurals.check_failed, failed, failed), 15);
        sum.setPaddingRelative(0, dp(this, 8), 0, dp(this, 12));
        body.addView(sum, full());
        int missing = SetupState.missing(this).size();
        if (missing > 0 && !walking) {
            Button walk = button(this, getString(R.string.walk_button, missing), true);
            walk.setOnClickListener(v -> startWalk());
            LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 48));
            wp.bottomMargin = dp(this, 12);
            body.addView(walk, wp);
        }
        LinearLayout card = column(this);
        card.setBackground(rounded(this, CARD, 16));
        for (int i = 0; i < results.size(); i++) {
            Result r = results.get(i);
            if (i > 0) card.addView(divider(), lineParams());
            card.addView(resultRow(r), full());
        }
        body.addView(card, full());
        TextView apart = text(this, getString(R.string.maya_check_report_apart), 13, MUTED);
        apart.setPaddingRelative(0, dp(this, 12), 0, 0);
        body.addView(apart, full());
        Button copy = button(this, getString(R.string.check_copy), false);
        copy.setOnClickListener(v -> {
            String cleaned = report();
            confirmSheet(this, getString(R.string.maya_check_copy_title), cleaned,
                    getString(R.string.check_copy), false, () -> {
                        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Maya", cleaned));
                        Toast.makeText(this, R.string.check_copied, Toast.LENGTH_SHORT).show();
                    });
        });
        body.addView(copy, topGap(16));
        String supportEmail = getString(R.string.maya_report_support_email).trim();
        if (!supportEmail.isEmpty()) {
            Button email = button(this, getString(R.string.maya_check_report_email), false);
            email.setOnClickListener(v -> reportByEmail(supportEmail));
            body.addView(email, topGap(8));
        }
    }

    private LinearLayout resultRow(Result r) {
        LinearLayout l = row(this);
        l.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 12), dp(this, 12));
        l.addView(icon(this, r.ok ? R.drawable.ms_check : R.drawable.ms_error, r.ok ? OK : ERR, 20));
        LinearLayout t = column(this);
        t.setPaddingRelative(dp(this, 12), 0, dp(this, 8), 0);
        t.addView(title(this, r.name, 15));
        if (r.detail != null) t.addView(text(this, r.detail, 13, r.ok ? MUTED : ERR), topGap(2));
        l.addView(t, weight1());
        if (!r.ok && r.fix != null) {
            Button b = outlinedButton(this, r.fixLabel, ACCENT_TEXT);
            b.setOnClickListener(v -> r.fix.run());
            l.addView(b);
        }
        return l;
    }

    private static String phone() {
        return Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")";
    }

    private static String maya() {
        return BuildInfo.VERSION + " (" + BuildInfo.VERSION_CODE + ", " + (Flavor.FDROID ? "F-Droid" : "GitHub") + ")";
    }

    /** Agents that are installed, with their versions only (never account names or emails). */
    private String agents() {
        StringBuilder b = new StringBuilder();
        for (Account a : Account.ALL) {
            if (!SetupState.installed(this, a.agent)) continue;
            if (b.length() > 0) b.append(", ");
            b.append(a.name()).append(a.version.isEmpty() ? "" : " " + a.version)
                    .append(SetupState.signedIn(this, a.agent) ? " (signed in)" : " (signed out)");
        }
        return b.length() == 0 ? "none" : b.toString();
    }

    /** Relevant boolean/enum settings only (never keys, tokens, accounts, or user text). */
    private String settingsSummary() {
        return "Settings: "
                + "background=" + (Background.setUp(this) ? "on" : "off")
                + ", phone_commands=" + (Prefs.phoneShell(this) ? "on" : "off")
                + ", browser=" + (Prefs.browser(this) ? "on" : "off")
                + ", voice_engine=" + Prefs.voiceEngine(this)
                + ", update_notices=" + (Prefs.updateNotices(this) ? "on" : "off");
    }

    /** Row text created by {@link #reportLine}; identity-matched so only our own rows skip ReportSanitizer. */
    private static final java.util.IdentityHashMap<String, Boolean> OWN_ROWS =
            new java.util.IdentityHashMap<>();

    private static String rememberOwnRow(String row) {
        synchronized (OWN_ROWS) {
            if (OWN_ROWS.size() >= 512) OWN_ROWS.clear();
            OWN_ROWS.put(row, Boolean.TRUE);
        }
        return row;
    }

    /**
     * One report row: known check, short result, optional known category, optional bounded number.
     * Unknown tokens become {@link #REPORT_UNKNOWN}; raw names, paths and helper text are dropped.
     */
    static String reportLine(String check, String result, String category, Long number) {
        String c = listed(REPORT_CHECKS, check) ? check : REPORT_UNKNOWN;
        String r = listed(REPORT_RESULTS, result) ? result : REPORT_UNKNOWN;
        StringBuilder line = new StringBuilder(c).append(": ").append(r);
        if (listed(REPORT_CATEGORIES, category)) line.append(" (").append(category).append(")");
        if (number != null) {
            long n = number;
            if (n < 0) n = 0;
            if (n > REPORT_NUMBER_MAX) n = REPORT_NUMBER_MAX;
            if ("space".equals(c)) line.append(' ').append(freeSpace(n));
            else line.append(' ').append(n);
        }
        return rememberOwnRow(line.toString());
    }

    /** Free bytes as whole megabytes or gigabytes with the unit, from a bounded number. */
    static String freeSpace(long bytes) {
        long n = Math.max(0L, Math.min(REPORT_NUMBER_MAX, bytes));
        if (n >= 1_000_000_000L) return Math.round(n / 1_000_000_000.0) + " GB";
        return Math.round(n / 1_000_000.0) + " MB";
    }

    static String reportText(String header, List<String> lines) {
        StringBuilder b = new StringBuilder(ReportSanitizer.clean(header));
        if (lines != null) {
            for (String line : lines) {
                if (line == null) continue;
                boolean own;
                synchronized (OWN_ROWS) {
                    own = OWN_ROWS.containsKey(line);
                }
                if (b.length() > 0) b.append('\n');
                b.append(own ? line : ReportSanitizer.clean(line));
            }
        }
        return b.toString().trim();
    }

    private static boolean listed(String[] all, String v) {
        if (v == null) return false;
        for (String s : all) if (s.equals(v)) return true;
        return false;
    }

    /** Versions, phone model, settings, then allowlisted check results only (never r.detail). */
    private String report() {
        List<String> lines = new ArrayList<>();
        for (Result r : results) lines.add(reportLine(r.check, r.outcome, r.category, r.number));
        return reportText("Maya " + maya() + "\n" + phone() + "\nDefault agent: "
                + Account.nameOf(Prefs.backend(this)) + "\nAgents: " + agents() + "\n"
                + settingsSummary() + "\n", lines);
    }

    /** Opens the user's own email app with the full sanitized report after showing every word first. */
    private void reportByEmail(String supportEmail) {
        String cleaned = report();
        String shown = getString(R.string.maya_check_report_email_intro) + "\n\n" + cleaned;
        confirmSheet(this, getString(R.string.maya_check_report_email_title), shown,
                getString(R.string.maya_check_report_email_open), false, () -> {
                    Intent intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(supportEmail)));
                    intent.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.maya_check_report_email_subject, BuildInfo.VERSION));
                    intent.putExtra(Intent.EXTRA_TEXT, cleaned);
                    try {
                        startActivity(intent);
                    } catch (Exception e) {
                        Toast.makeText(this, R.string.maya_check_report_no_email_app, Toast.LENGTH_LONG).show();
                    }
                });
    }

    private android.view.View divider() {
        android.view.View v = new android.view.View(this);
        v.setBackgroundColor(LINE);
        return v;
    }

    private LinearLayout.LayoutParams lineParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 1));
        p.leftMargin = p.rightMargin = dp(this, 16);
        return p;
    }

    private LinearLayout.LayoutParams topGap(int dpv) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, dpv);
        return p;
    }

    private static String clip(String s, int n) {
        return s.length() <= n ? s : s.substring(s.length() - n);
    }
}
