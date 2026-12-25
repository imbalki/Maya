package app.maya;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * E2: Early background download of Maya's free AI runtime (Linux, Node.js and OpenCode).
 *
 * <p>Designed as a small API for the first-run screens (N3). No UI lives here.
 * <ul>
 *   <li>Starts after the welcome screen, on Wi-Fi only unless the user agrees to cellular.</li>
 *   <li>Checks free storage space first ({@link #REQUIRED_BYTES}, matching {@link Account#install}).</li>
 *   <li>Persists each finished step so an interrupted download carries on where it stopped.</li>
 *   <li>Alpine tarball downloads use HTTP byte-range resume ({@code Range: bytes=<offset>-}).</li>
 *   <li>Exposes five clear states: {@code NOT_STARTED}, {@code WAITING_FOR_WIFI},
 *       {@code DOWNLOADING}, {@code FAILED}, and {@code READY}.</li>
 * </ul>
 */
final class EarlyDownload {
    private EarlyDownload() {
    }

    /** Minimum free space before starting (1 GB, matching Account.install). */
    static final long REQUIRED_BYTES = 1024L * 1024 * 1024;
    /** Maximum time to wait for another install holding Account.INSTALL_LOCK. */
    static final long INSTALL_LOCK_WAIT_MS = 15 * 60_000L;
    private static final String PREFS = "maya_early_download";
    private static final String KEY_PENDING = "pending";
    private static final String KEY_CELLULAR = "allow_cellular";
    private static final String KEY_STEP_LINUX = "step_linux";
    private static final String KEY_STEP_TOOLS = "step_tools";
    private static final String KEY_STEP_OPENCODE = "step_opencode";
    private static final String KEY_VERIFIED_READY = "verified_node_opencode";

    enum State {
        NOT_STARTED,
        WAITING_FOR_WIFI,
        DOWNLOADING,
        FAILED,
        READY
    }

    enum Step {
        LINUX,
        TOOLS_AND_NODE,
        OPENCODE
    }

    /** Listener notified on the main thread when download status changes. */
    interface Listener {
        void onChanged(Status status);
    }

    /** Immutable snapshot for first-run screens (N3). */
    static final class Status {
        final State state;
        final int progress;
        final String stage;
        final String error;
        final long freeBytes;
        final long requiredBytes;
        final boolean cellularAllowed;
        final boolean resumable;

        Status(State state, int progress, String stage, String error, long freeBytes,
               long requiredBytes, boolean cellularAllowed, boolean resumable) {
            this.state = state == null ? State.NOT_STARTED : state;
            this.progress = Math.max(0, Math.min(100, progress));
            this.stage = stage == null ? "" : stage;
            this.error = error == null ? "" : error;
            this.freeBytes = freeBytes;
            this.requiredBytes = requiredBytes;
            this.cellularAllowed = cellularAllowed;
            this.resumable = resumable;
        }
    }

    // ------------------------------------------------------------------ pure-Java planner (JVM tested)

    enum StartAction {
        READY,
        WAIT_FOR_REVERIFY,
        ALREADY_RUNNING,
        RUN_DOWNLOAD
    }

    /**
     * Pure-Java guard for {@link #start(Context, boolean)} (E2 review-3 Finding 9).
     * Persisted READY is always reverified before setting KEY_PENDING or deciding download/network.
     */
    static StartAction decideStartAction(boolean isReady, boolean persistedReadyNeedsVerify,
                                         boolean running, boolean reverifying) {
        if (isReady) return StartAction.READY;
        if (persistedReadyNeedsVerify || reverifying) return StartAction.WAIT_FOR_REVERIFY;
        if (running) return StartAction.ALREADY_RUNNING;
        return StartAction.RUN_DOWNLOAD;
    }

    /** Decides what state starting right now enters. Checks free space before network. */
    static State decideStart(boolean alreadyReady, boolean hasNetwork, boolean onWifi,
                             boolean allowCellular, long freeBytes, long requiredBytes) {
        if (alreadyReady) return State.READY;
        if (freeBytes < requiredBytes) return State.FAILED;
        if (!allowCellular && (!hasNetwork || !onWifi)) return State.WAITING_FOR_WIFI;
        if (!hasNetwork) return State.FAILED;
        return State.DOWNLOADING;
    }

    /** Next unfinished step, or null when all three steps are done. */
    static Step nextStep(Set<Step> completed) {
        if (completed == null || !completed.contains(Step.LINUX)) return Step.LINUX;
        if (!completed.contains(Step.TOOLS_AND_NODE)) return Step.TOOLS_AND_NODE;
        if (!completed.contains(Step.OPENCODE)) return Step.OPENCODE;
        return null;
    }

    /** Maps current step and fractional step progress (0..1) into overall 0..100 progress. */
    static int progressFor(Step step, float stepFraction) {
        float f = Math.max(0f, Math.min(1f, stepFraction));
        if (step == null) return 100;
        switch (step) {
            case LINUX:
                return Math.round(f * 20f);
            case TOOLS_AND_NODE:
                return 20 + Math.round(f * 35f);
            case OPENCODE:
                return 55 + Math.round(f * 45f);
            default:
                return 0;
        }
    }

    /** HTTP Range header value for resuming a partial file, or null when starting fresh. */
    static String resumeHeader(long existingBytes) {
        return existingBytes > 0 ? "bytes=" + existingBytes + "-" : null;
    }

    /**
     * True when the HTTP response means any existing partial file must be discarded and
     * downloaded again from byte 0 (200 ignores Range; 416 means local size mismatches remote).
     */
    static boolean shouldResetPartial(int httpCode) {
        return httpCode == 200 || httpCode == 416;
    }

    /**
     * True when a Wi-Fi-only download must stop immediately because Wi-Fi is gone or unreachable.
     */
    static boolean shouldStopForNetwork(boolean allowCellular, boolean hasNetwork, boolean onWifi) {
        if (!hasNetwork) return true;
        return !allowCellular && !onWifi;
    }

    /**
     * Pure-Java check on {@code node --version && opencode --version && echo READY_OK} output.
     * True only when both Node.js and OpenCode really ran and printed a version line.
     */
    static boolean parseReadyVersions(String output) {
        if (output == null || !output.contains("READY_OK")) return false;
        boolean nodeOk = false;
        boolean ocOk = false;
        for (String raw : output.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.startsWith("NODE_VER=") && line.substring(9).matches(".*\\d+\\.\\d+.*")) {
                nodeOk = true;
            } else if (line.startsWith("OC_VER=") && line.substring(7).matches(".*\\d+\\.\\d+.*")) {
                ocOk = true;
            }
        }
        return nodeOk && ocOk;
    }

    /** Pure-Java check that the expected Linux, Node.js and OpenCode files exist before reporting READY. */
    static boolean hasExpectedFiles(boolean linuxMarkerExists, boolean nodeExists, boolean opencodeExists) {
        return linuxMarkerExists && nodeExists && opencodeExists;
    }

    static String stageLabel(Step step) {
        if (step == null) return "Ready";
        switch (step) {
            case LINUX:
                return "Linux";
            case TOOLS_AND_NODE:
                return "Node.js and tools";
            case OPENCODE:
                return "OpenCode";
            default:
                return "";
        }
    }

    // ------------------------------------------------------------------ Android runtime API

    private static final Object LOCK = new Object();
    private static final List<Listener> LISTENERS = new ArrayList<>();
    private static volatile boolean running;
    private static volatile boolean cancelled;
    private static volatile boolean pausedForWifi;
    /** True only after files and both node/opencode versions were verified in THIS app process. */
    private static volatile boolean verifiedThisProcess;
    private static final java.util.concurrent.atomic.AtomicBoolean REVERIFYING =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final Linux.ProcessHolder ACTIVE_PROC = new Linux.ProcessHolder();
    private static volatile Status current = new Status(State.NOT_STARTED, 0, "", "", 0,
            REQUIRED_BYTES, false, false);
    private static ConnectivityManager.NetworkCallback waitingCallback;
    private static Context callbackApp;

    static void addListener(Listener listener) {
        if (listener == null) return;
        synchronized (LISTENERS) {
            if (!LISTENERS.contains(listener)) LISTENERS.add(listener);
        }
    }

    static void removeListener(Listener listener) {
        if (listener == null) return;
        synchronized (LISTENERS) {
            LISTENERS.remove(listener);
        }
    }

    static boolean allowCellular(Context context) {
        return context != null && sp(context).getBoolean(KEY_CELLULAR, false);
    }

    static void setAllowCellular(Context context, boolean allow) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (app == null) return;
        sp(app).edit().putBoolean(KEY_CELLULAR, allow).apply();
        if (allow && current.state == State.WAITING_FOR_WIFI) {
            start(app, true);
        } else {
            publish(new Status(current.state, current.progress, current.stage, current.error,
                    current.freeBytes, REQUIRED_BYTES, allow, hasAnyCompleted(app)));
        }
    }

    /** Current status snapshot. Safe to call from any thread. */
    static Status status(Context context) {
        if (context == null) {
            return new Status(State.NOT_STARTED, 0, "", "", 0, REQUIRED_BYTES, false, false);
        }
        Context app = context.getApplicationContext();
        if (app == null) {
            return new Status(State.NOT_STARTED, 0, "", "", 0, REQUIRED_BYTES, false, false);
        }
        boolean cellular = allowCellular(app);
        if (isReady(app)) {
            Status ready = new Status(State.READY, 100, "Ready", "", availableBytes(app),
                    REQUIRED_BYTES, cellular, false);
            current = ready;
            return ready;
        }
        if (running) return current;
        if (hasPersistedReadyFlag(app) && !verifiedThisProcess) {
            reverifyReadyAsync(app);
            return new Status(State.NOT_STARTED, 100, "Checking Maya's workspace…", "",
                    availableBytes(app), REQUIRED_BYTES, cellular, true);
        }
        if (current.state == State.WAITING_FOR_WIFI || current.state == State.FAILED) {
            return new Status(current.state, current.progress, current.stage, current.error,
                    availableBytes(app), REQUIRED_BYTES, cellular, hasAnyCompleted(app));
        }
        boolean pending = sp(app).getBoolean(KEY_PENDING, false);
        return new Status(State.NOT_STARTED, completedProgress(app),
                pending ? "Paused" : "", "", availableBytes(app), REQUIRED_BYTES,
                cellular, hasAnyCompleted(app) || pending);
    }

    /** Clears persisted READY state before any OpenCode removal or reinstall (safe on any thread). */
    static void invalidateReady(Context context) {
        verifiedThisProcess = false;
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (app == null) return;
        SharedPreferences.Editor ed = sp(app).edit()
                .putBoolean(KEY_VERIFIED_READY, false)
                .putBoolean(KEY_STEP_OPENCODE, false);
        if (Looper.myLooper() == Looper.getMainLooper()) ed.apply();
        else ed.commit();
        if (current.state == State.READY) {
            publish(new Status(State.NOT_STARTED, completedProgress(app), "", "",
                    availableBytes(app), REQUIRED_BYTES, allowCellular(app), hasAnyCompleted(app)));
        }
    }

    /** Sets READY only after BOTH node and opencode versions were read cleanly. */
    static boolean markVerifiedReady(Context context, String versionOutput) {
        if (!parseReadyVersions(versionOutput)) {
            invalidateReady(context);
            return false;
        }
        if (context == null) return false;
        Context app = context.getApplicationContext();
        if (app == null) return false;
        SharedPreferences.Editor ed = sp(app).edit()
                .putBoolean(KEY_STEP_LINUX, true)
                .putBoolean(KEY_STEP_TOOLS, true)
                .putBoolean(KEY_STEP_OPENCODE, true)
                .putBoolean(KEY_VERIFIED_READY, true);
        if (Looper.myLooper() == Looper.getMainLooper()) ed.apply();
        else ed.commit();
        verifiedThisProcess = true;
        return true;
    }

    /** Checks expected files and both versions off the main thread before presenting persisted READY. */
    static void reverifyReadyAsync(Context context) {
        if (context == null || running || !REVERIFYING.compareAndSet(false, true)) return;
        final Context app = context.getApplicationContext();
        if (app == null) {
            REVERIFYING.set(false);
            return;
        }
        new Thread(() -> {
            try {
                if (running) return;
                if (!hasExpectedFilesOnDisk(app) || !verifyBinaries(app)) {
                    invalidateReady(app);
                    publish(new Status(State.FAILED, completedProgress(app), "",
                            "OpenCode is missing or couldn't start. Tap Try again.",
                            availableBytes(app), REQUIRED_BYTES, allowCellular(app),
                            hasAnyCompleted(app)));
                    return;
                }
                verifiedThisProcess = true;
                publish(new Status(State.READY, 100, "Ready", "", availableBytes(app),
                        REQUIRED_BYTES, allowCellular(app), false));
            } finally {
                REVERIFYING.set(false);
            }
        }, "maya-early-verify").start();
    }

    /**
     * Starts or resumes the background download using the saved Wi-Fi / cellular setting.
     * Called by the welcome screen (N3) after the user sees the welcome step.
     */
    static void start(Context context) {
        if (context == null) return;
        start(context, allowCellular(context));
    }

    /**
     * Starts or resumes the background download; persists {@code allowCellular}.
     * Called by the welcome screen (N3) after the user sees the welcome step (and when resuming).
     */
    static void start(Context context, boolean allowCellular) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        if (app == null) return;

        synchronized (LOCK) {
            StartAction action = decideStartAction(isReady(app),
                    hasPersistedReadyFlag(app) && !verifiedThisProcess,
                    running, REVERIFYING.get());
            if (action == StartAction.READY) {
                unregisterWifiWatch();
                sp(app).edit().putBoolean(KEY_CELLULAR, allowCellular).putBoolean(KEY_PENDING, false).apply();
                publish(new Status(State.READY, 100, "Ready", "", availableBytes(app),
                        REQUIRED_BYTES, allowCellular, false));
                return;
            }
            if (action == StartAction.WAIT_FOR_REVERIFY) {
                // Finding 9: do NOT persist KEY_PENDING or report offline/Wi-Fi errors while
                // checking already-installed workspace files off the main thread.
                sp(app).edit().putBoolean(KEY_CELLULAR, allowCellular).apply();
                reverifyReadyAsync(app);
                publish(new Status(State.NOT_STARTED, 100, "Checking Maya's workspace…", "",
                        availableBytes(app), REQUIRED_BYTES, allowCellular, true));
                return;
            }
            if (action == StartAction.ALREADY_RUNNING) {
                sp(app).edit().putBoolean(KEY_CELLULAR, allowCellular).putBoolean(KEY_PENDING, true).apply();
                return;
            }
            sp(app).edit().putBoolean(KEY_CELLULAR, allowCellular).putBoolean(KEY_PENDING, true).apply();
            cancelled = false;
            pausedForWifi = false;
            ACTIVE_PROC.reset();
            long free = availableBytes(app);
            boolean hasNet = FreeModels.hasInternet(app);
            boolean onWifi = isWifi(app);
            State next = decideStart(false, hasNet, onWifi, allowCellular, free, REQUIRED_BYTES);
            if (next == State.FAILED) {
                unregisterWifiWatch();
                String msg = free < REQUIRED_BYTES
                        ? "Not enough free space. About 1 GB is needed to download Maya's workspace."
                        : "No internet connection. Connect and try again.";
                publish(new Status(State.FAILED, completedProgress(app), "", msg,
                        free, REQUIRED_BYTES, allowCellular, hasAnyCompleted(app)));
                return;
            }
            if (next == State.WAITING_FOR_WIFI) {
                watchForWifi(app);
                publish(new Status(State.WAITING_FOR_WIFI, completedProgress(app),
                        "Waiting for Wi-Fi", "", free, REQUIRED_BYTES, false,
                        hasAnyCompleted(app)));
                return;
            }
            running = true;
            if (!allowCellular) {
                // Watch during the download too so a mid-download switch to mobile data stops immediately.
                watchForWifi(app);
            } else {
                unregisterWifiWatch();
            }
            Step first = nextStep(completedSteps(app));
            publish(new Status(State.DOWNLOADING, progressFor(first, 0f), stageLabel(first), "",
                    free, REQUIRED_BYTES, allowCellular, hasAnyCompleted(app)));
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                runSteps(app);
            }
        }, "maya-early-download").start();
    }

    /** Retries from the next unfinished step (or waits for Wi-Fi again if offline). */
    static void retry(Context context) {
        start(context);
    }

    /** Stops waiting for Wi-Fi and pauses starting further steps; completed steps stay saved. */
    static void cancel(Context context) {
        cancelled = true;
        ACTIVE_PROC.cancelAndKill();
        unregisterWifiWatch();
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (app == null) return;
        sp(app).edit().putBoolean(KEY_PENDING, false).apply();
        if (!running && !isReady(app)) {
            publish(new Status(State.NOT_STARTED, completedProgress(app), "", "",
                    availableBytes(app), REQUIRED_BYTES, allowCellular(app), hasAnyCompleted(app)));
        }
    }

    /**
     * Called from MayaApp.onCreate() to carry on an interrupted download.
     * Does nothing on a fresh install where nobody has called {@link #start(Context)} yet.
     */
    static void resumeIfPending(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (app == null) return;
        if (sp(app).getBoolean(KEY_PENDING, false) && !isReady(app)) {
            start(app);
        } else if (hasPersistedReadyFlag(app) && !verifiedThisProcess) {
            reverifyReadyAsync(app);
        }
    }

    // ------------------------------------------------------------------ worker

    private static void runSteps(Context app) {
        final Linux.CancelCheck cancelCheck = new Linux.CancelCheck() {
            @Override
            public boolean cancelled() {
                return cancelled || pausedForWifi;
            }
        };
        boolean lockHeld = false;
        try {
            // Shared cancellable lock with Account.install across the ENTIRE install.
            lockHeld = Account.acquireInstallLock("Early download", INSTALL_LOCK_WAIT_MS,
                    cancelCheck, reason -> publish(new Status(State.DOWNLOADING,
                            completedProgress(app), reason, "", availableBytes(app),
                            REQUIRED_BYTES, allowCellular(app), true)));
            if (!lockHeld) {
                if (cancelled || pausedForWifi) return;
                throw new IOException("Timed out waiting for another setup to finish. Tap Try again.");
            }
            {
                Set<Step> done = completedSteps(app);

                if (!done.contains(Step.LINUX) && !Linux.installed(app)) {
                    if (cancelled || pausedForWifi || stopIfWifiLost(app)) return;
                    Account.noteInstallStep(Linux.MAX_DOWNLOAD_MS);
                    publish(new Status(State.DOWNLOADING, progressFor(Step.LINUX, 0f),
                            stageLabel(Step.LINUX), "", availableBytes(app), REQUIRED_BYTES,
                            allowCellular(app), true));
                    // Bind the Alpine tarball download directly to the active Wi-Fi Network when cellular is off.
                    Network wifiNet = allowCellular(app) ? null : wifiNetwork(app);
                    if (!allowCellular(app) && wifiNet == null) {
                        pauseForWifi(app);
                        return;
                    }
                    Linux.installResumable(app, new Linux.Progress() {
                        @Override
                        public void onProgress(long read, long total) {
                            Account.touchInstallLock();
                            float frac = total > 0 ? (float) read / (float) total : 0.25f;
                            publish(new Status(State.DOWNLOADING, progressFor(Step.LINUX, frac),
                                    stageLabel(Step.LINUX), "", availableBytes(app),
                                    REQUIRED_BYTES, allowCellular(app), true));
                        }
                    }, wifiNet, cancelCheck);
                    Models.resetOpencodeGuard();
                    markStepDone(app, Step.LINUX);
                } else {
                    markStepDone(app, Step.LINUX);
                }

                // Note: apk and npm run as native Linux subprocesses inside proot, so their sockets cannot be
                // bound to an Android Network object from Java. They are stopped immediately via NetworkCallback
                // + atomic ProcessHolder.cancelAndKill + polling waitFor whenever Wi-Fi is lost.
                if (cancelled || pausedForWifi || stopIfWifiLost(app)) return;
                if (!done.contains(Step.TOOLS_AND_NODE)) {
                    Account.noteInstallStep(1200_000L);
                    publish(new Status(State.DOWNLOADING, progressFor(Step.TOOLS_AND_NODE, 0.1f),
                            stageLabel(Step.TOOLS_AND_NODE), "", availableBytes(app),
                            REQUIRED_BYTES, allowCellular(app), true));
                    Helper.sync(app);
                    String out = Linux.execCancellable(app, Linux.apk(240) + "update -q && " + Linux.apk(240)
                            + "add -q bash curl jq libgcc libstdc++ ripgrep git ca-certificates "
                            + "procps coreutils findutils nodejs npm && echo TOOLS_OK",
                            1200, cancelCheck, ACTIVE_PROC);
                    if (pausedForWifi || stopIfWifiLost(app)) {
                        pauseForWifi(app);
                        return;
                    }
                    if (!out.contains("TOOLS_OK")) {
                        throw new IOException(Linux.lockNote(app, Account.tail(out)));
                    }
                    markStepDone(app, Step.TOOLS_AND_NODE);
                }

                if (cancelled || pausedForWifi || stopIfWifiLost(app)) return;
                if (!done.contains(Step.OPENCODE)) {
                    // Invalidate READY BEFORE removing or reinstalling OpenCode.
                    Account.noteInstallStep(1800_000L);
                    invalidateReady(app);
                    publish(new Status(State.DOWNLOADING, progressFor(Step.OPENCODE, 0.1f),
                            stageLabel(Step.OPENCODE), "", availableBytes(app),
                            REQUIRED_BYTES, allowCellular(app), true));
                    String out = Linux.execCancellable(app, Account.OC_REMOVE
                            + " npm install -g @opencode/cli >/tmp/npm.log 2>&1;"
                            + " tail -5 /tmp/npm.log;" + Account.OC_GLIBC
                            + " opencode --version && echo AGENT_OK",
                            1800, cancelCheck, ACTIVE_PROC);
                    if (pausedForWifi || stopIfWifiLost(app)) {
                        pauseForWifi(app);
                        return;
                    }
                    if (!out.contains("AGENT_OK")) {
                        throw new IOException(Account.tail(out));
                    }
                    markStepDone(app, Step.OPENCODE);
                }

                if (cancelled || pausedForWifi) return;
                String verOut = readBinaryVersions(app);
                if (!markVerifiedReady(app, verOut)) {
                    throw new IOException("Node.js or OpenCode did not start after downloading. Tap Try again.");
                }
            }

            unregisterWifiWatch();
            sp(app).edit().putBoolean(KEY_PENDING, false).apply();
            publish(new Status(State.READY, 100, "Ready", "", availableBytes(app),
                    REQUIRED_BYTES, allowCellular(app), false));
            Account.OPENCODE.refresh(app);
        } catch (Exception e) {
            if (cancelled) return;
            if (pausedForWifi || (!allowCellular(app) && !isWifi(app))) {
                pauseForWifi(app);
                return;
            }
            String raw = String.valueOf(e.getMessage());
            String reason = FreeModels.isNoInternet(raw) || !FreeModels.hasInternet(app)
                    ? "Download paused: no internet connection."
                    : raw;
            publish(new Status(State.FAILED, completedProgress(app), "", reason,
                    availableBytes(app), REQUIRED_BYTES, allowCellular(app), true));
        } finally {
            if (lockHeld) Account.releaseInstallLock();
            boolean resumeNow;
            synchronized (LOCK) {
                running = false;
                resumeNow = pausedForWifi && !cancelled && !allowCellular(app) && isWifi(app)
                        && sp(app).getBoolean(KEY_PENDING, false) && !isReady(app);
            }
            if (resumeNow) start(app);
        }
    }

    /** Reads both node and opencode version strings inside Linux. */
    static String readBinaryVersions(Context app) {
        try {
            return Linux.exec(app,
                    "echo NODE_VER=$(node --version 2>/dev/null) && "
                            + "echo OC_VER=$(opencode --version 2>/dev/null) && echo READY_OK", 30);
        } catch (Exception ignored) {
            return "";
        }
    }

    /** Verifies both node and opencode actually execute and print version strings before marking READY. */
    private static boolean verifyBinaries(Context app) {
        return parseReadyVersions(readBinaryVersions(app));
    }

    private static boolean hasExpectedFilesOnDisk(Context app) {
        File root = Linux.root(app);
        boolean linuxOk = new File(root, "etc/alpine-release").isFile();
        boolean nodeOk = new File(root, "usr/bin/node").exists()
                || new File(root, "usr/local/bin/node").exists();
        boolean ocOk = new File(root, "usr/local/bin/opencode").exists();
        return hasExpectedFiles(linuxOk, nodeOk, ocOk);
    }

    private static boolean stopIfWifiLost(Context app) {
        if (shouldStopForNetwork(allowCellular(app), FreeModels.hasInternet(app), isWifi(app))
                && !allowCellular(app)) {
            pauseForWifi(app);
            return true;
        }
        return false;
    }

    private static void pauseForWifi(Context app) {
        if (cancelled) return;
        pausedForWifi = true;
        ACTIVE_PROC.cancelAndKill();
        watchForWifi(app);
        publish(new Status(State.WAITING_FOR_WIFI, completedProgress(app),
                "Waiting for Wi-Fi", "", availableBytes(app), REQUIRED_BYTES,
                false, true));
    }

    // ------------------------------------------------------------------ Wi-Fi watcher & prefs

    private static synchronized void watchForWifi(final Context app) {
        if (waitingCallback != null) return;
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            if (cm == null) return;
            ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    if (isWifi(app) && !running && sp(app).getBoolean(KEY_PENDING, false)) {
                        start(app);
                    }
                }

                @Override
                public void onLost(Network network) {
                    if (running && !allowCellular(app) && !isWifi(app)) {
                        pauseForWifi(app);
                    }
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    boolean wifiNow = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                            && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
                    if (wifiNow && !running && sp(app).getBoolean(KEY_PENDING, false)) {
                        start(app);
                    } else if (!wifiNow && running && !allowCellular(app) && !isWifi(app)) {
                        pauseForWifi(app);
                    }
                }
            };
            cm.registerDefaultNetworkCallback(cb);
            waitingCallback = cb;
            callbackApp = app;
        } catch (Exception ignored) {
        }
    }

    private static synchronized void unregisterWifiWatch() {
        if (waitingCallback == null || callbackApp == null) {
            waitingCallback = null;
            callbackApp = null;
            return;
        }
        try {
            ConnectivityManager cm = callbackApp.getSystemService(ConnectivityManager.class);
            if (cm != null) cm.unregisterNetworkCallback(waitingCallback);
        } catch (Exception ignored) {
        } finally {
            waitingCallback = null;
            callbackApp = null;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static Set<Step> completedSteps(Context app) {
        Set<Step> out = EnumSet.noneOf(Step.class);
        SharedPreferences p = sp(app);
        if (p.getBoolean(KEY_STEP_LINUX, false) && Linux.installed(app)) out.add(Step.LINUX);
        if (p.getBoolean(KEY_STEP_TOOLS, false) && out.contains(Step.LINUX)) out.add(Step.TOOLS_AND_NODE);
        if (p.getBoolean(KEY_STEP_OPENCODE, false) && out.contains(Step.TOOLS_AND_NODE)) out.add(Step.OPENCODE);
        return out;
    }

    private static boolean hasAnyCompleted(Context app) {
        return !completedSteps(app).isEmpty();
    }

    private static boolean hasPersistedReadyFlag(Context app) {
        return completedSteps(app).contains(Step.OPENCODE)
                && sp(app).getBoolean(KEY_VERIFIED_READY, false);
    }

    private static boolean isReady(Context app) {
        return hasPersistedReadyFlag(app) && verifiedThisProcess;
    }

    private static void markStepDone(Context app, Step step) {
        String key = step == Step.LINUX ? KEY_STEP_LINUX
                : step == Step.TOOLS_AND_NODE ? KEY_STEP_TOOLS : KEY_STEP_OPENCODE;
        sp(app).edit().putBoolean(key, true).apply();
    }

    private static int completedProgress(Context app) {
        return progressFor(nextStep(completedSteps(app)), 0f);
    }

    private static long availableBytes(Context app) {
        try {
            File dir = app.getFilesDir();
            return new StatFs(dir.getPath()).getAvailableBytes();
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static Network wifiNetwork(Context app) {
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            if (cm == null) return null;
            Network net = cm.getActiveNetwork();
            if (net == null) return null;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            if (caps != null
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return net;
            }
            return null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean isWifi(Context app) {
        return wifiNetwork(app) != null;
    }

    private static void publish(final Status next) {
        current = next;
        final List<Listener> snap;
        synchronized (LISTENERS) {
            if (LISTENERS.isEmpty()) return;
            snap = new ArrayList<>(LISTENERS);
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : snap) l.onChanged(next);
            }
        });
    }
}
