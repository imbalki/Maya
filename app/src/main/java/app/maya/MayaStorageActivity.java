package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Maya's Files and storage screen (N13: {@code Storage.dc.html}).
 * Measures real sizes off the main thread ("Checking…" until known, never sample numbers).
 * "Free up space" deletes only what Buddy's own code marks safe to remove: download caches
 * ({@link Storage#clearCaches}), /tmp files older than 1 day ({@link Storage#clearTmp}), and
 * pictures and step history of chats that are not running ({@link Storage#deleteSteps}).
 * Task history is its own item and is NOT ticked by default. Chats, chat attachments, keys,
 * saved choices, browser sign-ins, offline models, backups and user files are never part of
 * "Free up space".
 */
public class MayaStorageActivity extends Activity {
    private static final ExecutorService MEASURER = Executors.newSingleThreadExecutor();
    private static final ExecutorService CLEARER = Executors.newSingleThreadExecutor();
    private static volatile boolean clearing;
    private static WeakReference<MayaStorageActivity> liveRef = new WeakReference<>(null);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable renderTick = new Runnable() {
        @Override
        public void run() {
            renderPosted = false;
            if (started) render();
        }
    };

    private ChatHub hub;
    private FilePlaces.Tally stop = new FilePlaces.Tally();
    private int gen;
    private boolean started;
    private boolean renderPosted;
    private boolean confirmPreparing;
    private MayaStorageLogic.Snapshot snap = new MayaStorageLogic.Snapshot();
    private MayaStorageLogic.CleanResult lastResult;
    private String uiMessage = "";
    private AlertDialog confirmDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        hub = ChatHub.get(this);
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        liveRef = new WeakReference<>(this);
        if (!clearing) startMeasure();
        else render();
    }

    @Override
    protected void onStop() {
        started = false;
        confirmPreparing = false;
        stop.stop = true;
        main.removeCallbacks(renderTick);
        renderPosted = false;
        dismissConfirm();
        if (liveRef.get() == this) liveRef.clear();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        confirmPreparing = false;
        stop.stop = true;
        main.removeCallbacks(renderTick);
        dismissConfirm();
        if (liveRef.get() == this) liveRef.clear();
        super.onDestroy();
    }

    private void dismissConfirm() {
        AlertDialog d = confirmDialog;
        confirmDialog = null;
        if (d != null && d.isShowing()) d.dismiss();
    }

    private static void remeasureLive() {
        MayaStorageActivity a = liveRef.get();
        if (a != null && a.started && !a.isFinishing() && !a.isDestroyed()) {
            a.startMeasure();
        }
    }

    // ------------------------------------------------------------------ measuring (off main thread)

    private void startMeasure() {
        stop.stop = true;
        final FilePlaces.Tally st = stop = new FilePlaces.Tally();
        final int g = ++gen;
        final Context app = getApplicationContext();
        final boolean linux = Linux.installed(app);
        final List<Storage.Chat> chatSnap = Storage.snapshot(hub);

        MayaStorageLogic.Snapshot next = new MayaStorageLogic.Snapshot();
        next.linuxInstalled = linux;
        next.measuring = true;
        snap = next;
        render();

        MEASURER.execute(() -> {
            if (st.stop) return;
            final long total = Storage.total(app);
            final long free = Storage.free(app);
            postUpdate(g, () -> {
                snap.totalBytes = total;
                snap.freeBytes = free;
                snap.totalFailed = total < 0L;
            }, false);

            LinkedHashMap<String, File[]> parts = Storage.sharedParts(app);
            long agentsSum = 0L;
            boolean sawAgents = false;
            for (Map.Entry<String, File[]> entry : parts.entrySet()) {
                if (st.stop) return;
                long bytes = measureFiles(entry.getValue(), st);
                final String k = entry.getKey();
                final long b = bytes;
                if (k.startsWith("agent:")) {
                    agentsSum += b;
                    sawAgents = true;
                } else {
                    postUpdate(g, () -> applyShared(k, b), false);
                }
            }
            if (st.stop) return;
            if (sawAgents || linux) {
                final long totalAgents = agentsSum;
                postUpdate(g, () -> snap.agents = totalAgents, false);
            }

            // Measure chats (counted() excludes steps/records/workspace) plus Android attachments once.
            long chatBytes = 0L;
            Storage.Records rec = linux ? new Storage.Records(app, st) : null;
            for (Storage.Chat ch : chatSnap) {
                if (st.stop) return;
                Storage.Parts p = Storage.measure(app, ch, rec, st, false);
                chatBytes += Math.max(0L, p.counted());
            }
            if (st.stop) return;
            File attachmentsDir = new File(app.getFilesDir(), "attachments");
            chatBytes += Storage.size(attachmentsDir, st);
            final long finalChatBytes = chatBytes;
            postUpdate(g, () -> snap.chats = finalChatBytes, false);

            long backupBytes = 0L;
            for (StorageActivity.BackupFile bf : StorageActivity.backups(app)) {
                backupBytes += Math.max(0L, bf.size);
            }
            if (st.stop) return;
            final long finalBackupBytes = backupBytes;
            postUpdate(g, () -> {
                snap.backups = finalBackupBytes;
                snap.measuring = false;
            }, true);
        });
    }

    private static long measureFiles(File[] files, FilePlaces.Tally st) {
        if (files == null) return 0L;
        long bytes = 0L;
        for (File f : files) {
            if (st != null && st.stop) return bytes;
            bytes += Storage.size(f, st);
        }
        return bytes;
    }

    private void applyShared(String key, long bytes) {
        switch (key) {
            case "models": snap.models = bytes; break;
            case "projects": snap.projects = bytes; break;
            case "steps": snap.steps = bytes; break;
            case "caches": snap.caches = bytes; break;
            case "tmp": snap.tmp = bytes; break;
            case "browser": snap.browser = bytes; break;
            default: break;
        }
    }

    private void postUpdate(int g, Runnable change, boolean immediate) {
        main.post(() -> {
            if (!started || g != gen || isFinishing() || isDestroyed()) return;
            change.run();
            if (immediate) {
                main.removeCallbacks(renderTick);
                renderPosted = false;
                render();
            } else if (!renderPosted) {
                renderPosted = true;
                main.postDelayed(renderTick, 250L);
            }
        });
    }

    // ------------------------------------------------------------------ rendering

    private void render() {
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        boolean busy = clearing || Storage.busy(hub);
        boolean remoteBusy = !busy && Storage.remoteBusy();
        MayaStorageLogic.CleanPlan plan = MayaStorageLogic.planCleanup(snap, busy, remoteBusy);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 24), padH, MayaLook.dp(this, 24));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_storage_title),
                getString(R.string.maya_back), v -> finish()));

        // Summary line + bars card
        LinearLayout barsCard = MayaLook.card(this, s, 14);
        String summary;
        if (snap.totalBytes >= 0L) {
            summary = getString(R.string.maya_storage_used_summary, MayaStorageLogic.formatBytes(snap.totalBytes));
        } else if (snap.measuring) {
            summary = getString(R.string.maya_storage_checking);
        } else {
            summary = getString(R.string.maya_storage_used_measured,
                    MayaStorageLogic.formatBytes(snap.measuredKnownSum()));
        }
        TextView sumTv = MayaLook.text(this, s, summary, 18f, 700, s.p.ink);
        barsCard.addView(sumTv);
        if (snap.freeBytes >= 0L) {
            barsCard.addView(MayaLook.secondary(this, s,
                    getString(R.string.maya_storage_free_on_phone, MayaStorageLogic.formatBytes(snap.freeBytes))));
        }
        if (snap.totalFailed && !snap.measuring) {
            barsCard.addView(MayaLook.secondary(this, s, getString(R.string.maya_storage_measure_failed)));
        }

        List<MayaStorageLogic.BarRow> rows = MayaStorageLogic.buildBars(snap);
        for (MayaStorageLogic.BarRow br : rows) {
            barsCard.addView(barRowView(s, br));
        }
        if (!snap.linuxInstalled && !snap.measuring) {
            barsCard.addView(MayaLook.secondary(this, s, getString(R.string.maya_storage_no_linux_note)));
        }
        content.addView(barsCard);

        // Result banner (after cleanup or error)
        if (lastResult != null || !uiMessage.isEmpty()) {
            String msg = !uiMessage.isEmpty() ? uiMessage : formatResult(lastResult);
            boolean err = lastResult != null && (lastResult.kind == MayaStorageLogic.OutcomeKind.FAILED
                    || lastResult.kind == MayaStorageLogic.OutcomeKind.PARTIAL_FAILURE
                    || lastResult.kind == MayaStorageLogic.OutcomeKind.PARTIAL_SKIPPED
                    || lastResult.kind == MayaStorageLogic.OutcomeKind.SKIPPED_BUSY);
            LinearLayout banner = MayaLook.card(this, s, 6,
                    MayaLook.text(this, s, msg, 16f, 600, err ? s.p.red : s.p.ink));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(err ? s.p.redBg : s.p.goldBg);
            bg.setCornerRadius(MayaLook.dp(this, 22));
            banner.setBackground(bg);
            content.addView(banner);
        }

        // Free up space button + honest status line when disabled or checking
        String btnLabel = clearing ? getString(R.string.maya_storage_clearing)
                : confirmPreparing ? getString(R.string.maya_storage_confirm_checking)
                : getString(R.string.maya_storage_free_up);
        Button cleanBtn = MayaLook.secondaryButton(this, s, btnLabel, v -> prepareConfirm(s));
        boolean enabled = MayaStorageLogic.isButtonEnabled(snap.measuring, clearing || confirmPreparing, plan);
        cleanBtn.setEnabled(enabled);
        cleanBtn.setAlpha(enabled ? 1f : 0.55f);
        content.addView(cleanBtn);

        if (!enabled && !clearing && !confirmPreparing) {
            String why;
            if (snap.measuring) why = getString(R.string.maya_storage_free_up_checking);
            else if (busy) why = getString(R.string.maya_storage_free_up_busy);
            else if (remoteBusy) why = getString(R.string.maya_storage_free_up_busy_remote);
            else why = getString(R.string.maya_storage_free_up_none);
            content.addView(MayaLook.secondary(this, s, why));
        }

        // Files section (only rows with working targets)
        content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_storage_files_heading)));
        LinearLayout filesCard = MayaLook.listCard(this, s);
        List<MayaStorageLogic.FileRow> fileRows = MayaStorageLogic.fileRows(snap.linuxInstalled);
        for (int i = 0; i < fileRows.size(); i++) {
            if (i > 0) filesCard.addView(MayaLook.divider(this, s));
            final MayaStorageLogic.FileRow fr = fileRows.get(i);
            filesCard.addView(fileRowView(s, fr));
        }
        content.addView(filesCard);

        View root = MayaLook.screen(this, s, content, null);
        // Same protection as Buddy's StorageActivity: agents must never tap "Free up space".
        setContentView(MayaProtectedDialog.protect(root));
    }

    private View barRowView(MayaLook.Style s, MayaStorageLogic.BarRow br) {
        String label = labelFor(br.key);
        String sizeText = MayaStorageLogic.sizeLabel(br.bytes, snap.measuring,
                getString(R.string.maya_storage_checking), getString(R.string.maya_storage_unknown));

        LinearLayout box = MayaLook.column(this, 6);
        LinearLayout line = MayaLook.row(this, 12);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView nameTv = MayaLook.text(this, s, label, 17f, 600, s.p.ink);
        line.addView(nameTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView valTv = MayaLook.secondary(this, s, sizeText, 16f);
        line.addView(valTv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        box.addView(line);

        // Progress track (10dp high, matching Storage.dc.html)
        FrameLayout track = new FrameLayout(this);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(s.p.chip);
        trackBg.setCornerRadius(MayaLook.dp(this, 5));
        track.setBackground(trackBg);
        track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int trackH = MayaLook.dp(this, 10);
        if (br.percent > 0) {
            final int pct = br.percent;
            View fill = new View(this) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    int parentW = ((View) getParent()).getMeasuredWidth();
                    if (parentW <= 0) parentW = MeasureSpec.getSize(widthMeasureSpec);
                    int fillW = Math.max(trackH, Math.round(parentW * (pct / 100f)));
                    setMeasuredDimension(Math.min(parentW, fillW), trackH);
                }
            };
            GradientDrawable fillBg = new GradientDrawable();
            fillBg.setColor(s.p.blue);
            fillBg.setCornerRadius(MayaLook.dp(this, 5));
            fill.setBackground(fillBg);
            fill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            track.addView(fill, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, trackH, Gravity.START));
        }
        box.addView(track, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, trackH));
        box.setContentDescription(getString(R.string.maya_storage_bar_desc, label, sizeText));
        box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return box;
    }

    private View fileRowView(MayaLook.Style s, MayaStorageLogic.FileRow fr) {
        switch (fr) {
            case ALL_FILES:
                return MayaLook.listRow(this, s, "disk",
                        getString(R.string.maya_storage_row_all_files),
                        getString(R.string.maya_storage_row_all_files_sub),
                        true, v -> openActivity(FilesActivity.class));
            case OFFLINE_MODELS:
                return MayaLook.listRow(this, s, "spark",
                        getString(R.string.maya_storage_row_models),
                        getString(R.string.maya_storage_row_models_sub),
                        true, v -> openActivity(OnPhoneActivity.class));
            case BACKUPS:
            default:
                return MayaLook.listRow(this, s, "file",
                        getString(R.string.maya_storage_row_backups),
                        getString(R.string.maya_storage_row_backups_sub),
                        true, v -> openActivity(BackupActivity.class));
        }
    }

    private void openActivity(Class<? extends Activity> cls) {
        try {
            startActivity(new Intent(this, cls));
        } catch (ActivityNotFoundException e) {
            uiMessage = getString(R.string.maya_storage_open_failed);
            render();
        }
    }

    // ------------------------------------------------------------------ cleanup confirmation and run

    /** Remeasures cleanable items right before opening the confirmation dialog. */
    private void prepareConfirm(MayaLook.Style s) {
        if (clearing || confirmPreparing) return;
        confirmPreparing = true;
        render();

        final Context app = getApplicationContext();
        final boolean linux = Linux.installed(app);
        MEASURER.execute(() -> {
            Map<String, File[]> parts = Storage.sharedParts(app);
            final long freshCaches = linux ? measureFiles(parts.get("caches"), null) : 0L;
            final long freshTmp = linux ? measureFiles(parts.get("tmp"), null) : 0L;
            final long freshSteps = measureFiles(parts.get("steps"), null);
            final boolean busy = clearing || Storage.busyNow(app, false);
            final boolean remoteBusy = !busy && Storage.busyNow(app, true);
            main.post(() -> {
                confirmPreparing = false;
                if (!started || isFinishing() || isDestroyed() || clearing) return;
                snap.linuxInstalled = linux;
                snap.caches = freshCaches;
                snap.tmp = freshTmp;
                snap.steps = freshSteps;
                MayaStorageLogic.CleanPlan freshPlan = MayaStorageLogic.planCleanup(snap, busy, remoteBusy);
                render();
                if (!freshPlan.canRun()) {
                    uiMessage = busy ? getString(R.string.maya_storage_free_up_busy)
                            : remoteBusy ? getString(R.string.maya_storage_free_up_busy_remote)
                            : getString(R.string.maya_storage_free_up_none);
                    lastResult = null;
                    render();
                    return;
                }
                showConfirm(s, freshPlan);
            });
        });
    }

    private void showConfirm(MayaLook.Style s, MayaStorageLogic.CleanPlan plan) {
        if (clearing || !plan.canRun()) return;
        dismissConfirm();

        final Set<MayaStorageLogic.CleanKey> selected = new LinkedHashSet<>(MayaStorageLogic.defaultSelection(plan));

        LinearLayout body = MayaLook.column(this, 10);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, MayaLook.dp(this, 12), pad, MayaLook.dp(this, 8));

        final TextView totalTv = MayaLook.text(this, s, "", 17f, 700, s.p.ink);
        body.addView(totalTv);

        body.addView(MayaLook.text(this, s, getString(R.string.maya_storage_confirm_goes_heading),
                16f, 700, s.p.ink));

        final AlertDialog[] dialogHolder = new AlertDialog[1];
        final Runnable updateSelectionUi = () -> {
            long total = MayaStorageLogic.selectedTotal(plan, selected);
            boolean any = !selected.isEmpty();
            totalTv.setText(any
                    ? getString(R.string.maya_storage_confirm_total, MayaStorageLogic.formatBytes(total))
                    : getString(R.string.maya_storage_confirm_total_none));
            AlertDialog d = dialogHolder[0];
            if (d != null) {
                Button pos = d.getButton(AlertDialog.BUTTON_POSITIVE);
                if (pos != null) {
                    pos.setEnabled(any);
                    pos.setAlpha(any ? 1f : 0.5f);
                }
            }
        };

        for (MayaStorageLogic.CleanItem item : plan.items) {
            CheckBox cb = new CheckBox(this);
            cb.setText(cleanItemLine(item));
            DisplayMetrics dm = getResources().getDisplayMetrics();
            float platformSpPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, dm);
            cb.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                    MayaLook.chosenTextSizePx(platformSpPx, 16f, s.scale, dm.density));
            cb.setTextColor(s.p.ink);
            cb.setButtonTintList(ColorStateList.valueOf(s.p.blue));
            cb.setMinimumHeight(MayaLook.dp(this, 48));
            cb.setPadding(MayaLook.dp(this, 8), MayaLook.dp(this, 8), MayaLook.dp(this, 4), MayaLook.dp(this, 8));
            cb.setChecked(selected.contains(item.key));
            cb.setOnCheckedChangeListener((btn, isChecked) -> {
                if (isChecked) selected.add(item.key);
                else selected.remove(item.key);
                updateSelectionUi.run();
            });
            body.addView(cb);
        }

        if (!plan.skippedBusy.isEmpty()) {
            String skippedNames = joinCleanNames(plan.skippedBusy);
            body.addView(MayaLook.secondary(this, s,
                    getString(R.string.maya_storage_confirm_skipped_busy, skippedNames)));
        }

        body.addView(MayaLook.text(this, s, getString(R.string.maya_storage_confirm_stays_heading),
                16f, 700, s.p.ink));
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_storage_confirm_stays_body)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(body);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.maya_storage_confirm_title)
                .setView(scroll)
                .setNegativeButton(R.string.maya_storage_cancel, null)
                .setPositiveButton(R.string.maya_storage_confirm_action, (d, which) -> {
                    List<MayaStorageLogic.CleanKey> chosen = new ArrayList<>();
                    for (MayaStorageLogic.CleanItem item : MayaStorageLogic.selectedItems(plan, selected)) {
                        chosen.add(item.key);
                    }
                    runCleanup(chosen);
                })
                .create();
        dialogHolder[0] = dialog;
        confirmDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (confirmDialog == dialog) confirmDialog = null;
        });
        // Protect dialog window root, scrollable body, checkboxes, and sibling positive/negative buttons.
        MayaProtectedDialog.show(dialog, scroll, false, updateSelectionUi);
    }

    private void runCleanup(List<MayaStorageLogic.CleanKey> chosenKeys) {
        if (clearing || chosenKeys == null || chosenKeys.isEmpty()) return;
        clearing = true;
        stop.stop = true;
        lastResult = null;
        uiMessage = "";
        render();

        final Context app = getApplicationContext();
        final List<MayaStorageLogic.CleanKey> keys = new ArrayList<>(chosenKeys);
        CLEARER.execute(() -> {
            long totalFreed = 0L;
            List<String> failures = new ArrayList<>();
            List<String> busySkipped = new ArrayList<>();
            Map<String, File[]> parts = Storage.sharedParts(app);

            for (MayaStorageLogic.CleanKey key : keys) {
                String keyStr = keyString(key);
                if (!MayaStorageLogic.isSafeToClean(keyStr)) continue;
                String name = cleanName(app, key);
                boolean isTmp = key == MayaStorageLogic.CleanKey.TMP;
                File[] files = parts.get(keyStr);
                boolean failedThisItem = false;

                if (key == MayaStorageLogic.CleanKey.CACHES || isTmp) {
                    if (Storage.busyNow(app, isTmp)) {
                        busySkipped.add(name);
                        continue;
                    }
                    long before = measureFiles(files, null);
                    String err;
                    try {
                        err = isTmp ? Storage.clearTmp(app) : Storage.clearCaches(app);
                    } catch (Exception e) {
                        err = FilePlaces.why(e);
                    }
                    if (err != null) {
                        failures.add(name + " (" + err + ")");
                    }
                    long after = measureFiles(files, null);
                    totalFreed += MayaStorageLogic.freedDelta(before, after);
                } else {
                    Set<String> working = Storage.runningNow(app);
                    if (working == null) {
                        busySkipped.add(name);
                        continue;
                    }
                    long before = measureFiles(files, null);
                    try {
                        Storage.deleteSteps(app, working);
                    } catch (Exception e) {
                        failedThisItem = true;
                        failures.add(name + " (" + FilePlaces.why(e) + ")");
                    }
                    long after = measureFiles(files, null);
                    totalFreed += MayaStorageLogic.freedDelta(before, after);

                    if (!failedThisItem) {
                        File stepsRoot = new File(app.getFilesDir(), "steps");
                        if (stepsRoot.exists()) {
                            String[] afterDirs = stepsRoot.list();
                            if (afterDirs == null) {
                                failures.add(name);
                            } else {
                                Set<String> protectedIds = new LinkedHashSet<>(working);
                                Set<String> stillRunning = Storage.runningNow(app);
                                if (stillRunning != null) protectedIds.addAll(stillRunning);
                                if (MayaStorageLogic.countLeftoverStepDirs(afterDirs, protectedIds) > 0) {
                                    failures.add(name);
                                }
                            }
                        }
                    }
                }
            }

            final MayaStorageLogic.CleanResult result = MayaStorageLogic.summarizeCleanup(
                    keys.size(), totalFreed, failures, busySkipped);
            main.post(() -> {
                clearing = false;
                MayaStorageActivity live = liveRef.get();
                if (live != null && !live.isFinishing() && !live.isDestroyed()) {
                    live.lastResult = result;
                    live.uiMessage = "";
                    live.render();
                    remeasureLive();
                }
            });
        });
    }

    private String cleanItemLine(MayaStorageLogic.CleanItem item) {
        String size = MayaStorageLogic.formatBytes(item.bytes);
        switch (item.key) {
            case CACHES: return getString(R.string.maya_storage_confirm_item_caches, size);
            case TMP: return getString(R.string.maya_storage_confirm_item_tmp, size);
            case STEPS:
            default: return getString(R.string.maya_storage_confirm_item_steps, size);
        }
    }

    private static String keyString(MayaStorageLogic.CleanKey k) {
        switch (k) {
            case CACHES: return "caches";
            case TMP: return "tmp";
            case STEPS:
            default: return "steps";
        }
    }

    private static String cleanName(Context c, MayaStorageLogic.CleanKey k) {
        switch (k) {
            case CACHES: return c.getString(R.string.maya_storage_part_caches);
            case TMP: return c.getString(R.string.maya_storage_part_tmp);
            case STEPS:
            default: return c.getString(R.string.maya_storage_part_steps);
        }
    }

    private String joinCleanNames(Set<MayaStorageLogic.CleanKey> set) {
        StringBuilder sb = new StringBuilder();
        for (MayaStorageLogic.CleanKey k : set) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(cleanName(this, k));
        }
        return sb.toString();
    }

    private String formatResult(MayaStorageLogic.CleanResult r) {
        if (r == null) return "";
        String freed = MayaStorageLogic.formatBytes(r.freedBytes);
        switch (r.kind) {
            case FREED:
                return getString(R.string.maya_storage_result_freed, freed);
            case FREED_ZERO:
                return getString(R.string.maya_storage_result_freed_zero);
            case PARTIAL_SKIPPED:
                return getString(R.string.maya_storage_result_partial_skipped, freed, join(r.busySkipped));
            case PARTIAL_FAILURE:
                if (!r.busySkipped.isEmpty()) {
                    return getString(R.string.maya_storage_result_partial_both,
                            freed, join(r.failures), join(r.busySkipped));
                }
                return getString(R.string.maya_storage_result_partial, freed, join(r.failures));
            case SKIPPED_BUSY:
                return getString(R.string.maya_storage_result_busy, join(r.busySkipped));
            case FAILED:
            default:
                return getString(R.string.maya_storage_result_failed, join(r.failures));
        }
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(s);
        }
        return sb.toString();
    }

    private String labelFor(MayaStorageLogic.PartKey key) {
        switch (key) {
            case MODELS: return getString(R.string.maya_storage_part_models);
            case PROJECTS: return getString(R.string.maya_storage_part_projects);
            case CHATS: return getString(R.string.maya_storage_part_chats);
            case STEPS: return getString(R.string.maya_storage_part_steps);
            case CACHES: return getString(R.string.maya_storage_part_caches);
            case TMP: return getString(R.string.maya_storage_part_tmp);
            case BROWSER: return getString(R.string.maya_storage_part_browser);
            case AGENTS: return getString(R.string.maya_storage_part_agents);
            case BACKUPS: return getString(R.string.maya_storage_part_backups);
            case REST:
            default: return getString(R.string.maya_storage_part_rest);
        }
    }
}
