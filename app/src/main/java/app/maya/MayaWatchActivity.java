package app.maya;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Maya's Watch screen ({@code Watch} from the approved designs; replaces {@code MonitorActivity}).
 * Uses only what already exists in {@link MayaChats}: shows the latest step picture (decoded off the
 * main thread) instead of inventing live screen-capture code. Never loads or shows pictures for an
 * incognito chat, and never offers Resume for a pause started outside this screen.
 */
public class MayaWatchActivity extends Activity {
    static final String EXTRA_CHAT_ID = MayaTaskLogic.EXTRA_CHAT_ID;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MayaTaskLogic.ActionGuard guard = new MayaTaskLogic.ActionGuard();
    private final MayaChats.Listener listener = this::render;

    private String chatId = "";
    private String loadedPath = "";
    private Bitmap loadedBitmap = null;
    private boolean loadFailed = false;
    private boolean diskChecked = false;
    private final MayaTaskLogic.WatchLoadGate loadGate = new MayaTaskLogic.WatchLoadGate();
    private Future<?> pendingLoad = null;
    private String feedback = "";
    private boolean feedbackError = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        chatId = MayaTaskLogic.resolveChatId(
                getIntent() == null ? null : getIntent().getStringExtra(MayaTaskLogic.EXTRA_CHAT_ID),
                getIntent() == null ? null : getIntent().getStringExtra(MayaTaskLogic.LEGACY_EXTRA_ID));
        MayaLook.secureScreen(this, false, false);
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        MayaChats.addListener(this, listener);
        render();
    }

    @Override
    protected void onStop() {
        MayaChats.removeListener(this, listener);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        cancelPendingLoad();
        io.shutdownNow();
        if (loadedBitmap != null && !loadedBitmap.isRecycled()) {
            loadedBitmap.recycle();
            loadedBitmap = null;
        }
        super.onDestroy();
    }

    private void render() {
        MayaLook.secureScreen(this, false, false);
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        MayaChats.ChatSummary summary = chatId.isEmpty() ? null : MayaChats.chat(this, chatId);
        MayaChats.TaskInfo info = chatId.isEmpty() ? null : MayaChats.task(this, chatId);
        boolean known = summary != null && info != null;
        boolean privateChat = known && (summary.isPrivate || info.isPrivate);
        boolean incognito = !known || privateChat;
        loadGate.setPrivate(incognito);
        MayaLook.secureScreen(this, known, privateChat);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));

        if (info == null || summary == null) {
            clearBitmap();
            content.addView(MayaLook.topBar(this, s, getString(R.string.maya_watch_title),
                    getString(R.string.maya_back), v -> finish()));
            content.addView(MayaLook.card(this, s,
                    MayaLook.birdie(this, 96, MayaLook.POSE_OOPS),
                    MayaLook.secondary(this, s, getString(R.string.maya_task_missing_body), 17f)));
            View actions = MayaLook.actions(this, s,
                    MayaLook.mainButton(this, s, getString(R.string.maya_back), v -> finish()));
            setContentView(MayaLook.screen(this, s, content, actions));
            return;
        }

        MayaTaskLogic.Badge badge = MayaTaskLogic.badgeFor(
                info.state, info.pauseKind, info.waitingCardCount > 0, info.paused, info.running);

        LinearLayout top = MayaLook.column(this, 2);
        top.addView(MayaLook.topBar(this, s, getString(R.string.maya_watch_title),
                getString(R.string.maya_back), v -> finish()));
        String subtitle = info.currentStep.isEmpty() ? statusLabel(badge) : info.currentStep;
        top.addView(MayaLook.secondary(this, s, subtitle));
        content.addView(top);

        if (!feedback.isEmpty()) {
            TextView fb = MayaLook.text(this, s, feedback, 16f, 600, feedbackError ? s.p.red : s.p.ink);
            LinearLayout fbCard = MayaLook.card(this, s, 6, fb);
            GradientDrawable fbg = new GradientDrawable();
            fbg.setColor(feedbackError ? s.p.redBg : s.p.goldBg);
            fbg.setCornerRadius(MayaLook.dp(this, 22));
            fbCard.setBackground(fbg);
            content.addView(fbCard);
        }

        // Phone-frame preview card matching Watch.dc.html.
        LinearLayout frame = MayaLook.column(this, 10);
        frame.setGravity(Gravity.CENTER);
        frame.setMinimumHeight(MayaLook.dp(this, 360));
        int framePad = MayaLook.dp(this, 12);
        frame.setPadding(framePad, framePad, framePad, framePad);
        GradientDrawable frameBg = new GradientDrawable();
        frameBg.setColor(s.p.card);
        frameBg.setCornerRadius(MayaLook.dp(this, 34));
        frameBg.setStroke(MayaLook.dp(this, 8), s.p.ink);
        frame.setBackground(frameBg);
        frame.setClipToOutline(true);

        if (incognito) {
            clearBitmap();
            frame.addView(MayaLook.iconView(this, "lock", 40, s.p.sub));
            TextView priv = MayaLook.secondary(this, s, getString(R.string.maya_watch_private_hidden), 17f);
            priv.setGravity(Gravity.CENTER);
            frame.addView(priv);
        } else {
            String livePath = MayaTaskLogic.latestStepPicture(false, MayaChats.stepDetails(this, chatId));
            if (loadedBitmap != null && !loadedBitmap.isRecycled()) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(loadedBitmap);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setAdjustViewBounds(true);
                iv.setContentDescription(getString(R.string.maya_watch_picture_desc));
                frame.addView(iv, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                TextView cap = MayaLook.secondary(this, s, getString(R.string.maya_watch_latest_caption));
                cap.setGravity(Gravity.CENTER);
                frame.addView(cap);
            } else {
                frame.addView(MayaLook.birdie(this, 96, MayaTaskLogic.birdiePoseFor(badge)));
                TextView empty = MayaLook.secondary(this, s, getString(
                        loadFailed ? R.string.maya_watch_load_failed : R.string.maya_watch_no_picture), 17f);
                empty.setGravity(Gravity.CENTER);
                frame.addView(empty);
            }
            maybeLoadPicture(livePath);
        }
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        int side = MayaLook.dp(this, 16);
        flp.setMargins(side, 0, side, 0);
        content.addView(frame, flp);

        String hint = hintFor(badge);
        if (!hint.isEmpty()) {
            TextView hintTv = MayaLook.secondary(this, s, hint, 17f);
            hintTv.setGravity(Gravity.CENTER);
            content.addView(hintTv);
        }

        View actions = buildActions(s, info, badge);
        setContentView(MayaLook.screen(this, s, content, actions));
    }

    private View buildActions(MayaLook.Style s, MayaChats.TaskInfo info, MayaTaskLogic.Badge badge) {
        MayaTaskLogic.PauseAction pauseAction = MayaTaskLogic.watchActionFor(info);
        boolean showStop = info.running || badge == MayaTaskLogic.Badge.WORKING
                || badge == MayaTaskLogic.Badge.PAUSED_OWN || badge == MayaTaskLogic.Badge.PAUSED_OTHER
                || badge == MayaTaskLogic.Badge.WAITING;
        if (pauseAction == MayaTaskLogic.PauseAction.NONE && !showStop) return null;

        MayaLook.FlowLayout pair = new MayaLook.FlowLayout(this, MayaLook.dp(this, 10));
        if (pauseAction == MayaTaskLogic.PauseAction.PAUSE) {
            pair.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_watch_take_over), "hand",
                    v -> performPause()));
        } else if (pauseAction == MayaTaskLogic.PauseAction.RESUME) {
            pair.addView(MayaLook.mainButton(this, s, getString(R.string.maya_task_resume), "play",
                    v -> performResume()));
        }
        if (showStop) {
            pair.addView(MayaLook.dangerButton(this, s, getString(R.string.maya_task_stop),
                    v -> performStop()));
        }
        return MayaLook.actions(this, s, pair);
    }

    private void maybeLoadPicture(final String livePath) {
        if (!livePath.isEmpty() && livePath.equals(loadedPath)) return;
        if (livePath.isEmpty() && diskChecked) return;
        if (livePath.isEmpty()) diskChecked = true;
        cancelPendingLoad();
        final int seq = loadGate.startLoad();
        final Context app = getApplicationContext();
        final String currentChat = chatId;
        final int targetMaxPx = Math.max(480, getResources().getDisplayMetrics().widthPixels);
        pendingLoad = io.submit(() -> {
            Thread.interrupted(); // discard a cancel signal left by an earlier task on this worker
            if (!loadGate.canLoad(seq)) return;
            String path = livePath;
            if (path.isEmpty()) {
                if (!loadGate.canLoad(seq)) return;
                List<MayaChats.RunRecord> runs = MayaChats.recentRuns(app, currentChat);
                if (!loadGate.canLoad(seq)) return;
                path = MayaTaskLogic.latestRunPicture(false, runs);
                if (!loadGate.canLoad(seq)) return;
            }
            if (path.isEmpty()) {
                final int doneSeq = seq;
                main.post(() -> {
                    if (isDestroyed() || !loadGate.isCurrent(doneSeq)) return;
                    Bitmap old = detachBitmap();
                    render();
                    recycleLater(old);
                });
                return;
            }
            if (!loadGate.canLoad(seq)) return;
            if (path.equals(loadedPath) && loadedBitmap != null && !loadedBitmap.isRecycled()) return;
            if (!loadGate.canLoad(seq)) return;
            Bitmap bmp = decodeSampled(path, targetMaxPx);
            if (!loadGate.canLoad(seq)) {
                recycleLater(bmp);
                return;
            }
            final String finalPath = path;
            main.post(() -> {
                if (isDestroyed() || !loadGate.isCurrent(seq)) {
                    recycleLater(bmp);
                    return;
                }
                Bitmap old = detachBitmap();
                loadedPath = finalPath;
                if (bmp != null) {
                    loadedBitmap = bmp;
                    loadFailed = false;
                } else {
                    loadFailed = true;
                }
                render();
                recycleLater(old);
            });
        });
    }

    private void cancelPendingLoad() {
        Future<?> pending = pendingLoad;
        pendingLoad = null;
        if (pending != null) pending.cancel(true);
    }

    private Bitmap detachBitmap() {
        Bitmap old = loadedBitmap;
        loadedBitmap = null;
        loadedPath = "";
        loadFailed = false;
        return old;
    }

    private void clearBitmap() {
        loadGate.invalidate();
        diskChecked = false;
        cancelPendingLoad();
        recycleLater(detachBitmap());
    }

    private static void recycleLater(Bitmap bmp) {
        if (bmp != null && !bmp.isRecycled()) bmp.recycle();
    }

    private static Bitmap decodeSampled(String path, int reqWidth) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while ((bounds.outWidth / sample) > reqWidth * 2) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void performPause() {
        if (!guard.tryAcquire()) return;
        try {
            boolean ok = MayaChats.pause(this);
            feedback = getString(ok ? R.string.maya_task_paused_feedback : R.string.maya_task_pause_refused);
            feedbackError = !ok;
        } finally {
            guard.release();
        }
        render();
    }

    private void performResume() {
        if (!guard.tryAcquire()) return;
        try {
            boolean ok = MayaChats.resume(this);
            feedback = getString(ok ? R.string.maya_task_resumed_feedback : R.string.maya_task_resume_refused);
            feedbackError = !ok;
        } finally {
            guard.release();
        }
        render();
    }

    private void performStop() {
        if (!guard.tryAcquire()) return;
        try {
            boolean ok = MayaChats.stop(this, chatId);
            feedback = getString(ok ? R.string.maya_task_stopped_feedback : R.string.maya_task_stop_refused);
            feedbackError = !ok;
        } finally {
            guard.release();
        }
        render();
    }

    private String statusLabel(MayaTaskLogic.Badge badge) {
        switch (badge) {
            case WORKING: return getString(R.string.maya_task_status_working);
            case WAITING: return getString(R.string.maya_task_status_waiting);
            case PAUSED_OWN: return getString(R.string.maya_task_status_paused_own);
            case PAUSED_OTHER: return getString(R.string.maya_task_status_paused_other);
            case DONE: return getString(R.string.maya_task_status_done);
            case STOPPED: return getString(R.string.maya_task_status_stopped);
            case FAILED: return getString(R.string.maya_task_status_failed);
            case INTERRUPTED: return getString(R.string.maya_task_status_interrupted);
            case PLANNED: return getString(R.string.maya_task_status_planned);
            case IDLE: return getString(R.string.maya_task_status_idle);
            default: return getString(R.string.maya_task_status_unknown);
        }
    }

    private String hintFor(MayaTaskLogic.Badge badge) {
        switch (badge) {
            case WORKING: return getString(R.string.maya_watch_hint);
            case PAUSED_OWN: return getString(R.string.maya_task_note_paused_own);
            case PAUSED_OTHER: return getString(R.string.maya_task_note_paused_other);
            default: return "";
        }
    }
}
