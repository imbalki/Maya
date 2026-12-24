package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Maya's browser settings screen (N13: {@code BrowserSettings.dc.html}).
 * Reads and changes only what Buddy already has:
 * <ul>
 *   <li>{@link Prefs#browser(Context)} / {@link Prefs#setBrowser(Context, boolean)}</li>
 *   <li>{@link Browser#install(Context)}, {@link Browser#stop()}, {@link Browser#wipe(Context)}</li>
 * </ul>
 * "Start collapsed" and "Show when a site opens" from the design are omitted because Buddy has
 * no backing preference for either. Browser download does not restrict to Wi-Fi and has no
 * percentage or cancel method in {@link Browser}, which this screen states plainly.
 */
public class MayaBrowserSettingsActivity extends Activity implements Browser.Listener {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static volatile boolean wiping;
    private static WeakReference<MayaBrowserSettingsActivity> liveRef = new WeakReference<>(null);

    private final Handler main = new Handler(Looper.getMainLooper());
    private ChatHub hub;
    private boolean started;
    private boolean linuxInstalled;
    private boolean chromiumInstalled;
    private boolean hasProfileData;
    private String feedback = "";
    private boolean feedbackError;
    private AlertDialog activeDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        hub = ChatHub.get(this);
        refreshDiskState();
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        liveRef = new WeakReference<>(this);
        Browser.addListener(this);
        refreshDiskState();
        render();
    }

    @Override
    protected void onStop() {
        started = false;
        Browser.removeListener(this);
        main.removeCallbacksAndMessages(null);
        dismissDialog();
        if (liveRef.get() == this) liveRef.clear();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        Browser.removeListener(this);
        main.removeCallbacksAndMessages(null);
        dismissDialog();
        if (liveRef.get() == this) liveRef.clear();
        super.onDestroy();
    }

    @Override
    public void onBrowserChanged() {
        if (!started || isFinishing() || isDestroyed()) return;
        refreshDiskState();
        render();
    }

    private void dismissDialog() {
        AlertDialog d = activeDialog;
        activeDialog = null;
        if (d != null && d.isShowing()) d.dismiss();
    }

    private void refreshDiskState() {
        final Context app = getApplicationContext();
        linuxInstalled = Linux.installed(app);
        WORK.execute(() -> {
            final boolean linux = Linux.installed(app);
            final boolean installed = linux && Browser.installed(app);
            final boolean profile = linux && hasNonEmptyDir(new File(Linux.root(app), "root/.maya/browser"));
            main.post(() -> {
                if (!started || isFinishing() || isDestroyed()) return;
                boolean changed = linux != linuxInstalled
                        || installed != chromiumInstalled
                        || profile != hasProfileData;
                linuxInstalled = linux;
                chromiumInstalled = installed;
                hasProfileData = profile;
                if (changed) render();
            });
        });
    }

    private static boolean hasNonEmptyDir(File dir) {
        if (dir == null || !dir.isDirectory()) return false;
        String[] kids = dir.list();
        return kids != null && kids.length > 0;
    }

    private MayaBrowserLogic.EngineState currentEngineState() {
        return MayaBrowserLogic.engineStateFromName(Browser.state == null ? "OFF" : Browser.state.name());
    }

    private void render() {
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        boolean enabled = Prefs.browser(this);
        MayaBrowserLogic.EngineState engineState = currentEngineState();
        MayaBrowserLogic.StatusKind status = MayaBrowserLogic.statusFor(
                enabled, linuxInstalled, chromiumInstalled, engineState, Browser.detail);
        boolean busy = wiping || Storage.busy(hub);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 24), padH, MayaLook.dp(this, 24));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_browser_title),
                getString(R.string.maya_back), v -> finish()));

        // Background browser switch card
        LinearLayout switchCard = MayaLook.card(this, s, 10);
        String switchSub = Ui.downloadNote(this, getString(R.string.maya_browser_switch_sub));
        LinearLayout swRow = MayaLook.switchRow(this, s,
                getString(R.string.maya_browser_switch), switchSub, enabled, on -> onToggleBrowser(s, on));
        switchCard.addView(swRow);

        // Status row + indeterminate progress when installing/starting
        LinearLayout statusBox = MayaLook.column(this, 8);
        String statusText = statusText(status, Browser.detail);
        boolean isErr = status == MayaBrowserLogic.StatusKind.ERROR
                || status == MayaBrowserLogic.StatusKind.LINUX_MISSING;
        statusBox.addView(MayaLook.text(this, s, getString(R.string.maya_browser_status_label),
                16f, 600, s.p.sub));
        statusBox.addView(MayaLook.text(this, s, statusText, 16f, 600, isErr ? s.p.red : s.p.ink));
        if (MayaBrowserLogic.showProgressBar(status)) {
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(true);
            bar.setContentDescription(statusText);
            statusBox.addView(bar, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, MayaLook.dp(this, 8)));
        }
        switchCard.addView(MayaLook.divider(this, s));
        switchCard.addView(statusBox);
        content.addView(switchCard);

        // Feedback banner
        if (!feedback.isEmpty()) {
            LinearLayout banner = MayaLook.card(this, s, 6,
                    MayaLook.text(this, s, feedback, 16f, 600, feedbackError ? s.p.red : s.p.ink));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(feedbackError ? s.p.redBg : s.p.goldBg);
            bg.setCornerRadius(MayaLook.dp(this, 22));
            banner.setBackground(bg);
            content.addView(banner);
        }

        // Open browser main button
        boolean canOpen = MayaBrowserLogic.canOpenBrowser(enabled, linuxInstalled);
        Button openBtn = MayaLook.mainButton(this, s, getString(R.string.maya_browser_open), "globe",
                v -> openBrowser());
        openBtn.setEnabled(canOpen);
        openBtn.setAlpha(canOpen ? 1f : 0.5f);
        content.addView(openBtn);
        if (canOpen) {
            TextView hint = MayaLook.secondary(this, s, getString(R.string.maya_browser_open_hint));
            hint.setGravity(Gravity.START);
            content.addView(hint);
        }

        // Wipe browser data row (only when browser or profile exists)
        boolean canWipe = MayaBrowserLogic.canWipe(linuxInstalled, chromiumInstalled, hasProfileData, busy, engineState);
        if (chromiumInstalled || hasProfileData) {
            LinearLayout wipeCard = MayaLook.listCard(this, s);
            String wipeTitle = wiping ? getString(R.string.maya_browser_clearing)
                    : getString(R.string.maya_browser_wipe);
            String wipeSub = busy && !wiping
                    ? getString(R.string.maya_browser_wipe_busy)
                    : getString(R.string.maya_browser_wipe_sub);
            LinearLayout wipeRow = MayaLook.listRow(this, s, "trash", s.p.redBg, s.p.red,
                    wipeTitle, wipeSub, false, canWipe ? v -> confirmWipe(s) : null);
            wipeRow.setEnabled(canWipe);
            wipeRow.setAlpha(canWipe ? 1f : 0.5f);
            wipeCard.addView(wipeRow);
            content.addView(wipeCard);
        }

        // Honest note about switches omitted because Buddy lacks preferences for them
        content.addView(MayaLook.secondary(this, s, getString(R.string.maya_browser_note_missing_switches)));

        View root = MayaLook.screen(this, s, content, null);
        setContentView(Ui.protect(root));
    }

    private void onToggleBrowser(MayaLook.Style s, boolean on) {
        feedback = "";
        feedbackError = false;
        MayaBrowserLogic.EngineState state = currentEngineState();
        if (on && !linuxInstalled) {
            feedback = getString(R.string.maya_browser_status_linux_missing);
            feedbackError = true;
            render();
            return;
        }
        if (MayaBrowserLogic.needsDownloadConfirm(on, linuxInstalled, chromiumInstalled, state)) {
            // Re-render immediately so the switch stays OFF until the person confirms the download.
            render();
            confirmFirstDownload(s);
            return;
        }
        Prefs.setBrowser(this, on);
        if (on) {
            if (!chromiumInstalled) Browser.install(this);
        } else {
            if (state == MayaBrowserLogic.EngineState.INSTALLING) {
                feedback = getString(R.string.maya_browser_turned_off_installing);
                feedbackError = false;
            }
            WORK.execute(Browser::stop);
        }
        render();
    }

    private void confirmFirstDownload(MayaLook.Style s) {
        dismissDialog();
        MayaBrowserLogic.NetworkKind net = detectNetwork();
        String netLine;
        switch (net) {
            case WIFI: netLine = getString(R.string.maya_browser_download_net_wifi); break;
            case MOBILE: netLine = getString(R.string.maya_browser_download_net_mobile); break;
            case OFFLINE: netLine = getString(R.string.maya_browser_download_net_offline); break;
            case UNKNOWN:
            default: netLine = getString(R.string.maya_browser_download_net_unknown); break;
        }

        LinearLayout body = MayaLook.column(this, 10);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, MayaLook.dp(this, 12), pad, MayaLook.dp(this, 8));
        body.addView(MayaLook.secondary(this, s,
                Ui.downloadNote(this, getString(R.string.maya_browser_download_body))));
        body.addView(MayaLook.text(this, s, netLine, 16f, 600,
                net == MayaBrowserLogic.NetworkKind.MOBILE || net == MayaBrowserLogic.NetworkKind.OFFLINE
                        ? s.p.orange : s.p.ink));
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_browser_download_note)));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.maya_browser_download_title)
                .setView(Ui.protect(body))
                .setNegativeButton(R.string.maya_storage_cancel, null)
                .setPositiveButton(R.string.maya_browser_download_start, (d, which) -> {
                    Prefs.setBrowser(this, true);
                    Browser.install(this);
                    render();
                })
                .create();
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) activeDialog = null;
        });
        dialog.show();
    }

    private MayaBrowserLogic.NetworkKind detectNetwork() {
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            if (cm == null) return MayaBrowserLogic.NetworkKind.UNKNOWN;
            Network active = cm.getActiveNetwork();
            if (active == null) return MayaBrowserLogic.NetworkKind.OFFLINE;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null) return MayaBrowserLogic.NetworkKind.UNKNOWN;
            boolean connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            boolean unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            return MayaBrowserLogic.downloadNetworkKind(false, connected, unmetered);
        } catch (Exception e) {
            return MayaBrowserLogic.NetworkKind.UNKNOWN;
        }
    }

    private void confirmWipe(MayaLook.Style s) {
        if (wiping) return;
        dismissDialog();

        LinearLayout body = MayaLook.column(this, 10);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, MayaLook.dp(this, 12), pad, MayaLook.dp(this, 8));
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_browser_wipe_body)));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.maya_browser_wipe_title)
                .setView(Ui.protect(body))
                .setNegativeButton(R.string.maya_storage_cancel, null)
                .setPositiveButton(R.string.maya_browser_wipe_action, (d, which) -> runWipe())
                .create();
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) activeDialog = null;
        });
        dialog.show();
    }

    private void runWipe() {
        if (wiping) return;
        if (Storage.busy(hub)) {
            feedback = getString(R.string.maya_browser_wipe_busy);
            feedbackError = true;
            render();
            return;
        }
        wiping = true;
        feedback = "";
        feedbackError = false;
        render();

        final Context app = getApplicationContext();
        WORK.execute(() -> {
            String err = null;
            boolean wasBusy = false;
            if (Storage.busyNow(app, false)) {
                wasBusy = true;
            } else {
                try {
                    Browser.wipe(app);
                } catch (Exception e) {
                    err = FilePlaces.why(e);
                }
            }
            final String finalErr = err;
            final boolean finalBusy = wasBusy;
            final boolean installed = Linux.installed(app) && Browser.installed(app);
            final boolean profile = Linux.installed(app)
                    && hasNonEmptyDir(new File(Linux.root(app), "root/.maya/browser"));
            main.post(() -> {
                wiping = false;
                MayaBrowserSettingsActivity live = liveRef.get();
                if (live != null && !live.isFinishing() && !live.isDestroyed()) {
                    live.chromiumInstalled = installed;
                    live.hasProfileData = profile;
                    if (finalBusy) {
                        live.feedback = live.getString(R.string.maya_browser_wipe_busy);
                        live.feedbackError = true;
                    } else if (finalErr != null) {
                        live.feedback = live.getString(R.string.maya_browser_wipe_failed, finalErr);
                        live.feedbackError = true;
                    } else {
                        live.feedback = live.getString(R.string.maya_browser_wipe_done);
                        live.feedbackError = false;
                    }
                    live.render();
                }
            });
        });
    }

    private void openBrowser() {
        try {
            Intent i = new Intent(this, MayaBrowserLiveActivity.class);
            i.putExtra(MayaBrowserLiveActivity.EXTRA_KEY, Browser.USER);
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(this, BrowserActivity.class).putExtra("key", Browser.USER));
            } catch (ActivityNotFoundException ignored) {
                feedback = getString(R.string.maya_storage_open_failed);
                feedbackError = true;
                render();
            }
        }
    }

    private String statusText(MayaBrowserLogic.StatusKind kind, String detail) {
        switch (kind) {
            case LINUX_MISSING: return getString(R.string.maya_browser_status_linux_missing);
            case OFF: return getString(R.string.maya_browser_status_off);
            case NOT_INSTALLED: return getString(R.string.maya_browser_status_not_installed);
            case INSTALLING: return getString(R.string.maya_browser_status_installing);
            case STARTING: return getString(R.string.maya_browser_status_starting);
            case RUNNING: return getString(R.string.maya_browser_status_running);
            case IDLE: return getString(R.string.maya_browser_status_idle);
            case ERROR:
            default:
                return getString(R.string.maya_browser_status_error,
                        MayaBrowserLogic.safeDetail(detail, getString(R.string.maya_storage_unknown)));
        }
    }
}
