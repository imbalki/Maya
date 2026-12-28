package app.maya;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * Maya's health screen (N8: {@code Check} and {@code CheckOff} from the approved designs).
 *
 * <p>It stays a subclass of Buddy's {@link CheckActivity} so the manifest alias and S0 routing keep working, but
 * draws Maya's approved screen and runs its own live checks off the main thread using Buddy's own lookups
 * ({@link SetupState}, {@link Prefs}, {@link Account}, {@link CheckActivity#agentHost}). When "See and tap" is off
 * it shows the CheckOff state with a red banner and "Turn it on"; otherwise it shows the five status rows, the
 * gold battery-saving fix banner and row when needed, and a working "Report a problem" row.
 *
 * <p>The old-intent extra {@code walk} from Buddy's Setup card is still honoured: each missing permission opens in
 * turn, through the same {@link SetupState} helpers. The whole screen is protected from agent taps.
 */
public class MayaCheckActivity extends CheckActivity {
    private int healthScrollY = 0;
    private boolean healthStarted = false;
    private int healthGeneration = 0;
    private boolean healthChecking = true;
    private MayaSavedHealthLogic.Health snapshot = new MayaSavedHealthLogic.Health();
    /** Every check and repair from Buddy's Check screen, shown below Maya's summary. */
    private List<CheckActivity.Result> detailed = new ArrayList<>();

    // Buddy's Setup card opens CheckActivity with "walk"; keep that walk working on Maya's screen.
    private static final int MAYA_WALK_ASK = 42;
    private boolean mayaWalkOn = false;
    private boolean mayaWalkStarted = false;
    private boolean mayaWalkPaused = false;
    private String mayaWalkPending = null;
    private ArrayList<String> mayaWalked = new ArrayList<>();
    private boolean mayaWalkRationaleBefore = false;
    private Intent mayaWalkFallback = null;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            healthScrollY = state.getInt("maya_health_scroll", 0);
            mayaWalkOn = state.getBoolean("maya_walk_on", false);
            mayaWalkStarted = state.getBoolean("maya_walk_started", false);
            mayaWalkPending = state.getString("maya_walk_pending", null);
            ArrayList<String> done = state.getStringArrayList("maya_walked");
            if (done != null) mayaWalked = done;
        } else if (getIntent().getBooleanExtra("walk", false)) {
            mayaWalkOn = true;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("maya_health_scroll", MayaYouUi.scrollY(this));
        out.putBoolean("maya_walk_on", mayaWalkOn);
        out.putBoolean("maya_walk_started", mayaWalkStarted);
        out.putString("maya_walk_pending", mayaWalkPending);
        out.putStringArrayList("maya_walked", mayaWalked);
    }

    @Override
    protected void onResume() {
        // Screen/Activity resume only: CheckActivity.onResume would start Buddy's old Check screen and walk.
        resumeScreen();
        mayaWalkPaused = false;
        healthStarted = true;
        healthGeneration++;
        healthChecking = true;
        snapshot = new MayaSavedHealthLogic.Health();
        render();
        startHealthCheck(healthGeneration);

        if (mayaWalkFallback != null) {
            Intent f = mayaWalkFallback;
            mayaWalkFallback = null;
            mayaStartWalkScreen(f);
            return;
        }
        if (mayaWalkOn && (mayaWalkPending != null || !mayaWalkStarted)) {
            mayaWalkPending = null;
            mayaWalkStarted = true;
            new Handler(Looper.getMainLooper()).post(this::mayaWalkNext);
        }
    }

    @Override
    protected void onPause() {
        mayaWalkPaused = true;
        healthStarted = false;
        healthGeneration++;
        super.onPause();
    }

    // ------------------------------------------------------------------ live health checks

    /**
     * Reads the same live health values the Check screen and You's top card count. Safe off the main thread;
     * defaults are false and never claim a check passed.
     */
    static MayaSavedHealthLogic.Health readHealth(android.content.Context app) {
        final MayaSavedHealthLogic.Health h = new MayaSavedHealthLogic.Health();
        try {
            MayaService svc = MayaService.get();
            if (svc == null && (MayaService.restoreAccess(app) || MayaService.accessRestoring())) {
                for (int i = 0; i < 15 && (svc = MayaService.get()) == null; i++) {
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            h.accessibility = SetupState.accessibilityEnabled(app);
            h.microphone = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
            boolean notificationPermission = SetupState.granted(app, SetupState.NOTIFY);
            boolean rulesWanted = SetupState.rulesWanted(app);
            boolean listenerAccess = SetupState.granted(app, SetupState.LISTENER);
            h.notifications = MayaSavedHealthLogic.notificationsOk(notificationPermission,
                    rulesWanted, listenerAccess);
            String agent = Prefs.backend(app);
            h.internet = internetReachable(agent);
            h.brain = MayaSavedHealthLogic.brainReady(SetupState.installed(app, agent),
                    SetupState.signedIn(app, agent));
            h.keepsRunning = SetupState.granted(app, SetupState.BATTERY);
        } catch (Throwable ignored) {
            // Keep whatever was read; defaults are false and never claim a check passed.
        }
        return h;
    }

    private void startHealthCheck(final int token) {
        new Thread(() -> {
            final android.content.Context app = getApplicationContext();
            final MayaSavedHealthLogic.Health h = readHealth(app);
            List<CheckActivity.Result> old = new ArrayList<>();
            try {
                old = checks(); // the same checks and repairs Buddy's Check screen runs
            } catch (Throwable ignored) {
            }
            final MayaSavedHealthLogic.Health done = h;
            final List<CheckActivity.Result> oldDone = old;
            runOnUiThread(() -> {
                if (!healthStarted || token != healthGeneration || isFinishing() || isDestroyed()) return;
                snapshot = done;
                detailed = oldDone;
                healthChecking = false;
                render();
            });
        }, "maya-health-check").start();
    }

    @Override
    protected void helperResynced() {
        if (isFinishing() || isDestroyed()) return;
        healthGeneration++;
        healthChecking = true;
        snapshot = new MayaSavedHealthLogic.Health();
        render();
        startHealthCheck(healthGeneration);
    }

    private static boolean internetReachable(String agent) {
        for (String host : new String[]{"github.com", CheckActivity.agentHost(agent)}) {
            try {
                InetAddress.getByName(host);
            } catch (Exception e) {
                return false;
            }
        }
        return true;
    }

    private void openBatterySettings() {
        Intent i = SetupState.screen(this, SetupState.BATTERY);
        if (i == null) {
            i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
        }
        try {
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ drawing

    private void render() {
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) healthScrollY = live;
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_about_check),
                getString(R.string.maya_back), v -> finish()));

        if (healthChecking) {
            content.addView(MayaLook.card(this, s, 8,
                    MayaLook.secondary(this, s, getString(R.string.maya_health_checking), 17f)));
        } else {
            MayaSavedHealthLogic.Screen screen = MayaSavedHealthLogic.screen(snapshot.accessibility);
            if (screen == MayaSavedHealthLogic.Screen.CHECK_OFF) {
                View turnOn = MayaLook.mainButton(this, s, getString(R.string.maya_health_turn_it_on),
                        "hand", v -> Ui.openAccessibilitySettings(this));
                content.addView(banner(s, s.p.redBg, s.p.red, "hand",
                        getString(R.string.maya_health_see_off_title),
                        getString(R.string.maya_health_see_off_body), turnOn));
                addStatusRows(content, s, MayaSavedHealthLogic.rows(screen));
            } else {
                int problems = MayaSavedHealthLogic.problemCount(screen, snapshot);
                if (problems > 0) {
                    boolean battery = MayaSavedHealthLogic.showKeepsRunningWarning(screen, snapshot);
                    String title = problems == 1 ? getString(R.string.maya_health_one_fix)
                            : getString(R.string.maya_health_things_to_fix, problems);
                    String body = battery ? getString(R.string.maya_health_battery_body)
                            : getString(R.string.maya_health_other_body);
                    View fix = battery ? MayaLook.mainButton(this, s,
                            getString(R.string.maya_health_fix_it), v -> openBatterySettings()) : null;
                    content.addView(banner(s, s.p.goldBg, s.p.ink, "warn", title, body, fix));
                }
                addStatusRows(content, s, MayaSavedHealthLogic.rows(screen));
                if (MayaSavedHealthLogic.showKeepsRunningWarning(screen, snapshot)) {
                    addKeepsRunningRow(content, s);
                }
            }
            addDetailedChecks(content, s);
            int missing = SetupState.missing(this).size();
            if (missing > 0 && !mayaWalkOn) {
                content.addView(MayaLook.secondaryButton(this, s,
                        getString(R.string.walk_button, missing), "check",
                        v -> mayaStartWalk()));
            }
            View report = MayaLook.secondaryButton(this, s,
                    getString(R.string.maya_about_report), "flag",
                    v -> MayaYouUi.open(this, MayaReportActivity.class));
            content.addView(report);
        }

        View root = MayaLook.screen(this, s, content, null);
        setContentView(MayaProtectedDialog.protect(root));
        MayaYouUi.restoreScroll(root, healthScrollY);
    }

    private View banner(MayaLook.Style s, int bg, int fg, String icon, String title,
                        String body, View action) {
        LinearLayout box = MayaLook.row(this, 12);
        box.setGravity(Gravity.TOP);
        int pad = MayaLook.dp(this, 16);
        box.setPadding(pad, pad, pad, pad);
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setColor(bg);
        background.setCornerRadius(MayaLook.dp(this, 20));
        box.setBackground(background);
        box.addView(MayaLook.iconView(this, icon, 24, fg));

        LinearLayout texts = MayaLook.column(this, 4);
        texts.addView(MayaLook.text(this, s, title, 18f, 700, s.p.ink));
        texts.addView(MayaLook.secondary(this, s, body, 16f));
        if (action != null) {
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            alp.topMargin = MayaLook.dp(this, 10);
            texts.addView(action, alp);
        }
        box.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return box;
    }

    private void addStatusRows(LinearLayout content, MayaLook.Style s,
                               List<MayaSavedHealthLogic.Row> rows) {
        LinearLayout card = MayaLook.listCard(this, s);
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) card.addView(MayaLook.divider(this, s));
            MayaSavedHealthLogic.Row row = rows.get(i);
            card.addView(statusRow(s, row, MayaSavedHealthLogic.rowOk(snapshot, row)));
        }
        content.addView(card);
    }

    private View statusRow(MayaLook.Style s, MayaSavedHealthLogic.Row row, boolean ok) {
        LinearLayout r = MayaLook.row(this, 14);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(MayaLook.dp(this, 60));
        r.addView(MayaLook.iconTile(this, MayaSavedHealthLogic.iconName(row), 44,
                ok ? s.p.greenBg : s.p.redBg, ok ? s.p.green : s.p.red));
        r.addView(MayaLook.text(this, s, getString(MayaSavedHealthLogic.labelRes(row)), 17f, 600, s.p.ink),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (ok) {
            r.addView(MayaLook.iconView(this, "check", 24, s.p.green));
        } else {
            r.addView(offPill(s));
        }
        return r;
    }

    private View offPill(MayaLook.Style s) {
        TextView pill = MayaLook.text(this, s, getString(R.string.maya_health_off), 16f, 600, s.p.red);
        int padH = MayaLook.dp(this, 12);
        pill.setPadding(padH, MayaLook.dp(this, 4), padH, MayaLook.dp(this, 4));
        pill.setGravity(Gravity.CENTER);
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setColor(s.p.redBg);
        background.setCornerRadius(MayaLook.dp(this, 15));
        pill.setBackground(background);
        pill.setMinimumHeight(MayaLook.dp(this, 30));
        return pill;
    }

    /** All of Buddy's Check screen checks, with their real details and tap-to-run repairs, in Maya's look. */
    private void addDetailedChecks(LinearLayout content, MayaLook.Style s) {
        if (detailed == null || detailed.isEmpty()) return;
        content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_health_more_checks)));
        LinearLayout card = MayaLook.listCard(this, s);
        for (int i = 0; i < detailed.size(); i++) {
            if (i > 0) card.addView(MayaLook.divider(this, s));
            card.addView(detailedRow(s, detailed.get(i)));
        }
        content.addView(card);
    }

    private View detailedRow(MayaLook.Style s, final CheckActivity.Result r) {
        LinearLayout col = MayaLook.column(this, 8);
        LinearLayout top = MayaLook.row(this, 12);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setMinimumHeight(MayaLook.dp(this, 48));
        top.addView(MayaLook.iconView(this, r.ok ? "check" : "warn", 22, r.ok ? s.p.green : s.p.red));
        LinearLayout texts = MayaLook.column(this, 2);
        texts.addView(MayaLook.text(this, s, r.name == null ? "" : r.name, 17f, 600, s.p.ink));
        if (r.detail != null && !r.detail.trim().isEmpty()) {
            TextView d = MayaLook.secondary(this, s, r.detail, 16f);
            d.setLineSpacing(0, 1.2f);
            texts.addView(d);
        }
        top.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(top, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        if (!r.ok && r.fix != null && r.fixLabel != null && !r.fixLabel.trim().isEmpty()) {
            Button b = MayaLook.secondaryButton(this, s, r.fixLabel, v -> {
                if (r.fix != null) r.fix.run();
            });
            col.addView(b, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        return col;
    }

    private void addKeepsRunningRow(LinearLayout content, MayaLook.Style s) {
        LinearLayout row = MayaLook.row(this, 14);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(MayaLook.dp(this, 56));
        row.addView(MayaLook.iconTile(this, "bolt", 44, s.p.redBg, s.p.rose));
        LinearLayout texts = MayaLook.column(this, 2);
        texts.addView(MayaLook.text(this, s, getString(R.string.maya_health_keeps_running),
                17f, 600, s.p.ink));
        texts.addView(MayaLook.secondary(this, s, getString(R.string.maya_health_battery_saving), 16f));
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(MayaLook.iconView(this, "warn", 22, s.p.red));
        content.addView(MayaLook.listCard(this, s, row));
    }

    // ------------------------------------------------------------------ Buddy's "walk" extra

    private void mayaStartWalk() {
        mayaWalkOn = true;
        mayaWalkStarted = true;
        mayaWalkPending = null;
        mayaWalked = new ArrayList<>();
        mayaWalkNext();
    }

    private void mayaWalkNext() {
        if (!mayaWalkOn || isFinishing()) return;
        List<String> left = SetupState.missing(this);
        for (String id : left) {
            if (mayaWalked.contains(id)) continue;
            int total = mayaWalked.size() + mayaCountNew(left);
            mayaWalked.add(id);
            mayaWalkPending = id;
            Toast.makeText(this, getString(R.string.walk_step, SetupState.name(this, id),
                    mayaWalked.size(), total), Toast.LENGTH_LONG).show();
            mayaOpenWalk(id);
            return;
        }
        mayaWalkOn = false;
        mayaWalkPending = null;
        if (left.isEmpty()) {
            Toast.makeText(this, R.string.walk_all_set, Toast.LENGTH_LONG).show();
        } else {
            StringBuilder names = new StringBuilder();
            for (String id : left) {
                if (names.length() > 0) names.append(", ");
                names.append(SetupState.name(this, id));
            }
            MayaLook.Style s = MayaLook.style(this);
            AlertDialog d = MayaDialog.builder(this, s)
                    .setTitle(R.string.walk_left_title)
                    .setMessage(getString(R.string.walk_left_text, names.toString()))
                    .setPositiveButton(R.string.walk_again, (dlg, w) -> mayaStartWalk())
                    .setNegativeButton(R.string.maya_done, null)
                    .create();
            MayaDialog.show(d, s);
            Ui.protect(d.getWindow().getDecorView());
        }
    }

    private int mayaCountNew(List<String> left) {
        int count = 0;
        for (String id : left) {
            if (!mayaWalked.contains(id)) count++;
        }
        return count;
    }

    private void mayaOpenWalk(String id) {
        if (SetupState.A11Y.equals(id)) {
            Ui.openAccessibilitySettings(this, () -> {
                if (mayaWalkOn && SetupState.A11Y.equals(mayaWalkPending)) {
                    mayaWalkPending = null;
                    mayaWalkNext();
                }
            });
            return;
        }
        String[] perms = SetupState.asked(id);
        if (perms != null) {
            mayaWalkRationaleBefore = shouldShowRequestPermissionRationale(perms[0]);
            requestPermissions(perms, MAYA_WALK_ASK);
            return;
        }
        mayaStartWalkScreen(SetupState.screen(this, id));
    }

    private void mayaStartWalkScreen(Intent i) {
        if (i == null) {
            mayaWalkPending = null;
            if (mayaWalkOn) new Handler(Looper.getMainLooper()).post(this::mayaWalkNext);
            return;
        }
        try {
            startActivity(i);
        } catch (Exception e) {
            mayaWalkPending = null;
            if (mayaWalkOn) new Handler(Looper.getMainLooper()).post(this::mayaWalkNext);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code != MAYA_WALK_ASK) {
            super.onRequestPermissionsResult(code, perms, results);
            return;
        }
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (!ok && perms.length > 0 && !mayaWalkRationaleBefore
                && !shouldShowRequestPermissionRationale(perms[0])) {
            mayaWalkFallback = SetupState.NOTIFY.equals(mayaWalkPending)
                    ? new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                    : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            if (!mayaWalkPaused) {
                Intent f = mayaWalkFallback;
                mayaWalkFallback = null;
                mayaStartWalkScreen(f);
            }
        }
    }
}
