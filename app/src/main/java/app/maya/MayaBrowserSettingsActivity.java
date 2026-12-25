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
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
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
    private boolean hasSigninsData;
    private String feedback = "";
    private boolean feedbackError;
    private boolean feedbackOfferRetryWipe;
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
            final boolean profile = linux && hasProfileLeftovers(new File(Linux.root(app), "root/.maya/browser"));
            final boolean signins = app.getSharedPreferences("browser", 0).contains("signins");
            main.post(() -> {
                if (!started || isFinishing() || isDestroyed()) return;
                boolean changed = linux != linuxInstalled
                        || installed != chromiumInstalled
                        || profile != hasProfileData
                        || signins != hasSigninsData;
                linuxInstalled = linux;
                chromiumInstalled = installed;
                hasProfileData = profile;
                hasSigninsData = signins;
                if (changed) render();
            });
        });
    }

    /**
     * Checks whether the browser profile directory still contains anything (or cannot be read).
     * An unreadable directory or leftover file/symlink counts as remaining data so the screen
     * never falsely claims browser data was cleared.
     */
    static boolean hasProfileLeftovers(File dir) {
        if (dir == null) return false;
        try {
            if (Files.isSymbolicLink(dir.toPath())) return true;
        } catch (Exception ignored) {
            return true;
        }
        if (!dir.exists()) return false;
        if (!dir.isDirectory()) return true;
        File[] kids = dir.listFiles();
        return kids == null || kids.length > 0;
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

        // Feedback banner (with retry button when browser data could not be completely cleared)
        boolean canWipe = MayaBrowserLogic.canWipe(linuxInstalled, chromiumInstalled, hasProfileData,
                hasSigninsData, busy, engineState);
        if (!feedback.isEmpty()) {
            LinearLayout banner = MayaLook.card(this, s, 10,
                    MayaLook.text(this, s, feedback, 16f, 600, feedbackError ? s.p.red : s.p.ink));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(feedbackError ? s.p.redBg : s.p.goldBg);
            bg.setCornerRadius(MayaLook.dp(this, 22));
            banner.setBackground(bg);
            if (feedbackOfferRetryWipe && canWipe) {
                Button retry = MayaLook.secondaryButton(this, s, getString(R.string.maya_browser_wipe_try_again),
                        v -> confirmWipe(s));
                banner.addView(retry);
            }
            content.addView(banner);
        }

        // Open browser main button
        boolean canOpen = MayaBrowserLogic.canOpenBrowser(enabled, linuxInstalled);
        Button openBtn = MayaLook.mainButton(this, s, getString(R.string.maya_browser_open), "globe",
                v -> openBrowser(s));
        openBtn.setEnabled(canOpen);
        openBtn.setAlpha(canOpen ? 1f : 0.5f);
        content.addView(openBtn);
        if (canOpen) {
            TextView hint = MayaLook.secondary(this, s, getString(R.string.maya_browser_open_hint));
            hint.setGravity(Gravity.START);
            content.addView(hint);
        }

        // Wipe browser data row (when the browser, profile or saved sign-ins note exists)
        if (MayaBrowserLogic.hasBrowserData(chromiumInstalled, hasProfileData, hasSigninsData)) {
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
        setContentView(MayaProtectedDialog.protect(root));
    }

    private void onToggleBrowser(MayaLook.Style s, boolean on) {
        feedback = "";
        feedbackError = false;
        feedbackOfferRetryWipe = false;
        MayaBrowserLogic.EngineState state = currentEngineState();
        if (on && !linuxInstalled) {
            feedback = getString(R.string.maya_browser_status_linux_missing);
            feedbackError = true;
            render();
            return;
        }
        boolean installedNow = linuxInstalled && Browser.installed(getApplicationContext());
        chromiumInstalled = installedNow;
        if (MayaBrowserLogic.needsDownloadConfirm(on, linuxInstalled, installedNow, state)) {
            // Re-render immediately so the switch stays OFF until the person confirms the download.
            render();
            dismissDialog();
            activeDialog = showFirstDownloadDialog(this, s, () -> {
                Prefs.setBrowser(this, true);
                Browser.install(this);
                render();
            }, d -> {
                if (activeDialog == d) activeDialog = null;
            });
            return;
        }
        Prefs.setBrowser(this, on);
        if (on) {
            if (!installedNow) Browser.install(this);
        } else {
            if (state == MayaBrowserLogic.EngineState.INSTALLING) {
                feedback = getString(R.string.maya_browser_turned_off_installing);
                feedbackError = false;
            }
            WORK.execute(Browser::stop);
        }
        render();
    }

    /**
     * Shared protected confirmation dialog for the first ~300 MB browser download.
     * Reused by both Browser settings (switch ON and Open browser) and the live view.
     */
    static AlertDialog showFirstDownloadDialog(Activity activity, MayaLook.Style s,
                                               Runnable onConfirm,
                                               android.content.DialogInterface.OnDismissListener onDismiss) {
        MayaBrowserLogic.NetworkInfo net = detectNetwork(activity);
        String netLine = networkLine(activity, net);

        LinearLayout body = MayaLook.column(activity, 10);
        int pad = MayaLook.dp(activity, 20);
        body.setPadding(pad, MayaLook.dp(activity, 12), pad, MayaLook.dp(activity, 8));
        body.addView(MayaLook.secondary(activity, s,
                Ui.downloadNote(activity, activity.getString(R.string.maya_browser_download_body))));
        boolean warn = net.mayCostData()
                || net.kind == MayaBrowserLogic.NetworkKind.MOBILE
                || net.kind == MayaBrowserLogic.NetworkKind.OFFLINE
                || net.kind == MayaBrowserLogic.NetworkKind.UNKNOWN;
        TextView netView = MayaLook.text(activity, s, netLine, 16f, 600, warn ? s.p.orange : s.p.ink);
        body.addView(netView);
        body.addView(MayaLook.secondary(activity, s, activity.getString(R.string.maya_browser_download_note)));

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(false);
        scroll.addView(body);

        final Runnable[] refreshRef = new Runnable[1];
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.maya_browser_download_title)
                .setView(scroll)
                .setNegativeButton(R.string.maya_storage_cancel, null)
                .setPositiveButton(R.string.maya_browser_download_start, (d, which) -> {
                    if (refreshRef[0] != null) refreshRef[0].run();
                    if (!MayaBrowserLogic.downloadAllowed(detectNetwork(activity))) return;
                    if (onConfirm != null) onConfirm.run();
                })
                .create();

        Handler main = new Handler(Looper.getMainLooper());
        Runnable refresh = () -> {
            if (!dialog.isShowing()) return;
            MayaBrowserLogic.NetworkInfo now = detectNetwork(activity);
            boolean warnNow = now.mayCostData()
                    || now.kind == MayaBrowserLogic.NetworkKind.MOBILE
                    || now.kind == MayaBrowserLogic.NetworkKind.OFFLINE
                    || now.kind == MayaBrowserLogic.NetworkKind.UNKNOWN;
            netView.setText(networkLine(activity, now));
            netView.setTextColor(warnNow ? s.p.orange : s.p.ink);
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive != null) {
                boolean allowed = MayaBrowserLogic.downloadAllowed(now);
                positive.setEnabled(allowed);
                positive.setAlpha(allowed ? 1f : 0.5f);
            }
        };
        refreshRef[0] = refresh;

        final ConnectivityManager cm = activity.getSystemService(ConnectivityManager.class);
        final ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                main.post(refresh);
            }

            @Override
            public void onLost(Network network) {
                main.post(refresh);
            }

            @Override
            public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                main.post(refresh);
            }
        };
        boolean registered = false;
        if (cm != null) {
            try {
                cm.registerDefaultNetworkCallback(callback);
                registered = true;
            } catch (Exception ignored) {
                // The dialog still evaluates the connection whenever it is opened or the button is tapped.
            }
        }
        final boolean callbackRegistered = registered;
        dialog.setOnDismissListener(d -> {
            if (callbackRegistered && cm != null) {
                try {
                    cm.unregisterNetworkCallback(callback);
                } catch (Exception ignored) {
                }
            }
            main.removeCallbacksAndMessages(null);
            if (onDismiss != null) onDismiss.onDismiss(d);
        });
        MayaProtectedDialog.show(dialog, scroll, false, null);
        refresh.run();
        return dialog;
    }

    static MayaBrowserLogic.NetworkInfo detectNetwork(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            if (cm == null) return MayaBrowserLogic.downloadNetworkInfo(true, false, false, false, false);
            Network active = cm.getActiveNetwork();
            if (active == null) return MayaBrowserLogic.downloadNetworkInfo(false, false, false, false, false);
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null) return MayaBrowserLogic.downloadNetworkInfo(true, false, false, false, false);
            boolean connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            if (connected && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                // Joined, but Android has not checked it yet (or a sign-in page waits): not known, never "offline".
                return MayaBrowserLogic.downloadNetworkInfo(true, false, false, false, false);
            }
            boolean onWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            boolean onCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
            boolean metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            return MayaBrowserLogic.downloadNetworkInfo(false, connected, onWifi, onCellular, metered);
        } catch (Exception e) {
            return MayaBrowserLogic.downloadNetworkInfo(true, false, false, false, false);
        }
    }

    private static String networkLine(Context c, MayaBrowserLogic.NetworkInfo net) {
        switch (net.kind) {
            case WIFI:
                return c.getString(net.metered
                        ? R.string.maya_browser_download_net_wifi_metered
                        : R.string.maya_browser_download_net_wifi);
            case MOBILE:
                return c.getString(net.metered
                        ? R.string.maya_browser_download_net_mobile
                        : R.string.maya_browser_download_net_mobile_unmetered);
            case OTHER:
                return c.getString(net.metered
                        ? R.string.maya_browser_download_net_other_metered
                        : R.string.maya_browser_download_net_other);
            case OFFLINE:
                return c.getString(R.string.maya_browser_download_net_offline);
            case UNKNOWN:
            default:
                return c.getString(R.string.maya_browser_download_net_unknown);
        }
    }

    private void confirmWipe(MayaLook.Style s) {
        if (wiping) return;
        dismissDialog();

        LinearLayout body = MayaLook.column(this, 10);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, MayaLook.dp(this, 12), pad, MayaLook.dp(this, 8));
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_browser_wipe_body)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(body);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.maya_browser_wipe_title)
                .setView(scroll)
                .setNegativeButton(R.string.maya_storage_cancel, null)
                .setPositiveButton(R.string.maya_browser_wipe_action, (d, which) -> runWipe())
                .create();
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) activeDialog = null;
        });
        MayaProtectedDialog.show(dialog, scroll, false, null);
    }

    private void runWipe() {
        if (wiping) return;
        if (Storage.busy(hub)) {
            feedback = getString(R.string.maya_browser_wipe_busy);
            feedbackError = true;
            feedbackOfferRetryWipe = false;
            render();
            return;
        }
        wiping = true;
        feedback = "";
        feedbackError = false;
        feedbackOfferRetryWipe = false;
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
            final boolean linux = Linux.installed(app);
            final boolean installed = linux && Browser.installed(app);
            // (looked at also when Linux is not installed: files that could not be deleted are never called cleared)
            final boolean profileRemains =
                    hasProfileLeftovers(new File(Linux.root(app), "root/.maya/browser"));
            final boolean signinsRemain = app.getSharedPreferences("browser", 0).contains("signins");
            final MayaBrowserLogic.WipeOutcome outcome = MayaBrowserLogic.wipeOutcome(
                    finalBusy, finalErr != null, profileRemains, signinsRemain);
            main.post(() -> {
                wiping = false;
                MayaBrowserSettingsActivity live = liveRef.get();
                if (live != null && !live.isFinishing() && !live.isDestroyed()) {
                    live.linuxInstalled = linux;
                    live.chromiumInstalled = installed;
                    live.hasProfileData = profileRemains;
                    live.hasSigninsData = signinsRemain;
                    switch (outcome) {
                        case BUSY:
                            live.feedback = live.getString(R.string.maya_browser_wipe_busy);
                            live.feedbackError = true;
                            live.feedbackOfferRetryWipe = false;
                            break;
                        case FAILED:
                            live.feedback = live.getString(R.string.maya_browser_wipe_failed, finalErr);
                            live.feedbackError = true;
                            live.feedbackOfferRetryWipe = true;
                            break;
                        case LEFTOVERS:
                            live.feedback = live.getString(R.string.maya_browser_wipe_leftovers);
                            live.feedbackError = true;
                            live.feedbackOfferRetryWipe = true;
                            break;
                        case DONE:
                        default:
                            live.feedback = live.getString(R.string.maya_browser_wipe_done);
                            live.feedbackError = false;
                            live.feedbackOfferRetryWipe = false;
                            break;
                    }
                    live.render();
                }
            });
        });
    }

    private void openBrowser(MayaLook.Style s) {
        boolean installedNow = linuxInstalled && Browser.installed(getApplicationContext());
        chromiumInstalled = installedNow;
        if (MayaBrowserLogic.needsDownloadBeforeOpen(linuxInstalled, installedNow, currentEngineState())) {
            // Even when the switch is already ON, never enter a first download without asking first.
            dismissDialog();
            activeDialog = showFirstDownloadDialog(this, s, () -> {
                Prefs.setBrowser(this, true);
                Browser.install(this);
                launchBrowserScreen();
            }, d -> {
                if (activeDialog == d) activeDialog = null;
            });
            return;
        }
        launchBrowserScreen();
    }

    private void launchBrowserScreen() {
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
                feedbackOfferRetryWipe = false;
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
