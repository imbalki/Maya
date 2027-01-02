package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Maya's Task screen ({@code Task} from the approved designs).
 * Shows truthful live status from {@link MayaChats} only: no invented future steps, never shows Done
 * for waiting/paused/stopped/failed/interrupted/unknown, holds the whole phone on Pause, and only
 * offers Resume when this screen's own pause ({@link MayaChats.PauseKind#OWN}) is active.
 */
public class MayaTaskActivity extends Activity {
    static final String EXTRA_CHAT_ID = MayaTaskLogic.EXTRA_CHAT_ID;
    private static final String KEY_DIALOG_OPEN = "maya_task_dialog_open";
    private static final String KEY_DRAFT = "maya_task_draft";

    private String chatId = "";
    private String laterId = "";
    private Schedules.Later plannedReminder;
    private String feedback = "";
    private boolean feedbackError = false;
    private int scrollY = 0;
    private boolean chatKnown = false;
    private boolean knownPrivate = true;
    private final MayaTaskLogic.DialogDraft draft = new MayaTaskLogic.DialogDraft();
    private AlertDialog activeDialog = null;
    private final MayaTaskLogic.ActionGuard guard = new MayaTaskLogic.ActionGuard();
    private final MayaChats.Listener listener = this::render;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        chatId = MayaTaskLogic.resolveChatId(
                getIntent() == null ? null : getIntent().getStringExtra(MayaTaskLogic.EXTRA_CHAT_ID),
                getIntent() == null ? null : getIntent().getStringExtra(MayaTaskLogic.LEGACY_EXTRA_ID));
        String lid = getIntent() == null ? null : getIntent().getStringExtra(MayaTaskLogic.EXTRA_LATER_ID);
        laterId = lid == null ? "" : lid.trim();
        if (savedInstanceState != null) {
            draft.restore(savedInstanceState.getBoolean(KEY_DIALOG_OPEN, false),
                    savedInstanceState.getString(KEY_DRAFT, null));
        }
        MayaLook.secureScreen(this, false, false);
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(KEY_DIALOG_OPEN, draft.isOpen());
        String savedDraft = draft.savedText(chatKnown, knownPrivate);
        if (savedDraft != null) outState.putString(KEY_DRAFT, savedDraft);
    }

    @Override
    protected void onDestroy() {
        if (isFinishing()) {
            if (activeDialog != null) {
                activeDialog.dismiss();
                activeDialog = null;
            }
            clearDialogState(true);
        }
        super.onDestroy();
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

    private void render() {
        captureScroll();
        MayaLook.secureScreen(this, false, false);
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        MayaChats.TaskInfo info = chatId.isEmpty() ? null : MayaChats.task(this, chatId);
        plannedReminder = info != null && !laterId.isEmpty() ? Schedules.laterById(this, chatId, laterId) : null;
        if (info != null && plannedReminder != null) info = MayaChats.plannedLater(info, plannedReminder);
        chatKnown = info != null;
        knownPrivate = !chatKnown || info.isPrivate;
        MayaLook.secureScreen(this, chatKnown, knownPrivate);
        MayaLook.secureDialog(activeDialog, chatKnown, knownPrivate);
        if (info == null) {
            closeDialogIfOpen();
            renderMissing(s);
            return;
        }
        updatePrivateDraftForCurrentState();

        MayaTaskLogic.TaskButtons btns = MayaTaskLogic.buttonsFor(info);
        boolean large = MayaLook.effectiveScale(this, s) > 1.4f;

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);

        // Top colour field: back button, task title, Birdie pose, and truthful headline.
        LinearLayout topField = MayaLook.field(this, s);
        topField.setPadding(padH, MayaLook.dp(this, 16), padH, MayaLook.dp(this, 20));
        LinearLayout topRow = MayaLook.row(this, 0);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        View back = MayaLook.iconButton(this, s, "back", getString(R.string.maya_back), 48, s.p.onField,
                v -> finish());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MayaLook.dp(this, 48), MayaLook.dp(this, 48));
        blp.setMarginStart(MayaLook.dp(this, -12));
        topRow.addView(back, blp);
        TextView titleTv = MayaLook.text(this, s, info.title.isEmpty() ? getString(R.string.maya_task_doing_heading) : info.title,
                17f, 600, s.p.onField);
        topRow.addView(titleTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        topField.addView(topRow);

        String headline = headlineFor(info, btns.badge);
        TextView headTv = MayaLook.heading(this, s, headline, 27f);
        headTv.setTextColor(s.p.onField);
        if (large) {
            topField.addView(headTv);
        } else {
            LinearLayout hero = MayaLook.row(this, 14);
            hero.setGravity(Gravity.CENTER_VERTICAL);
            hero.addView(MayaLook.birdie(this, 108, MayaTaskLogic.birdiePoseFor(btns.badge)));
            hero.addView(headTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            topField.addView(hero);
        }
        content.addView(topField);

        // Middle body.
        LinearLayout body = MayaLook.column(this, 14);
        body.setPadding(padH, MayaLook.dp(this, 4), padH, MayaLook.dp(this, 12));

        // Feedback banner from Pause / Resume / Stop / Add instruction.
        if (!feedback.isEmpty()) {
            TextView fb = MayaLook.text(this, s, feedback, 16f, 600, feedbackError ? s.p.red : s.p.ink);
            LinearLayout fbCard = MayaLook.card(this, s, 6, fb);
            android.graphics.drawable.GradientDrawable fbg = new android.graphics.drawable.GradientDrawable();
            fbg.setColor(feedbackError ? s.p.redBg : s.p.goldBg);
            fbg.setCornerRadius(MayaLook.dp(this, 22));
            fbCard.setBackground(fbg);
            body.addView(fbCard);
        }

        // Waiting card notice (open-only, never answered here).
        if (btns.showOpenWaitingCard) {
            TextView wt = MayaLook.text(this, s, getString(R.string.maya_task_waiting_banner_title), 18f, 700, s.p.ink);
            TextView wb = MayaLook.secondary(this, s, getString(R.string.maya_task_waiting_banner_body));
            Button openBtn = MayaLook.mainButton(this, s, getString(R.string.maya_task_waiting_open),
                    v -> openWaitingCard());
            LinearLayout waitCard = MayaLook.card(this, s, 10, wt, wb, openBtn);
            body.addView(waitCard);
        }

        if (plannedReminder != null) {
            TextView pw = MayaLook.text(this, s, getString(R.string.maya_task_planned_when,
                    Schedules.when(this, plannedReminder.at)), 18f, 700, s.p.ink);
            TextView pb = MayaLook.secondary(this, s, plannedReminder.text);
            body.addView(MayaLook.card(this, s, 10, pw, pb));
        }

        // Only real steps Buddy knows: stepsDone + currentStep. Never invent future steps.
        boolean active = btns.badge == MayaTaskLogic.Badge.WORKING || btns.badge == MayaTaskLogic.Badge.WAITING
                || btns.badge == MayaTaskLogic.Badge.PAUSED_OWN || btns.badge == MayaTaskLogic.Badge.PAUSED_OTHER;
        body.addView(MayaLook.sectionTitle(this, s, getString(active
                ? R.string.maya_task_doing_heading : R.string.maya_task_did_heading)));

        LinearLayout stepsCard = MayaLook.card(this, s, 10);
        for (String doneStep : info.stepsDone) {
            stepsCard.addView(stepRow(s, 0, doneStep, false));
        }
        for (String failedStep : info.stepsFailed) {
            stepsCard.addView(stepRow(s, 2, getString(R.string.maya_task_failed_step, failedStep), false));
        }
        if (active && !info.currentStep.isEmpty()) {
            stepsCard.addView(stepRow(s, 1, info.currentStep, true));
        } else if (info.stepsDone.isEmpty() && info.stepsFailed.isEmpty()) {
            stepsCard.addView(MayaLook.secondary(this, s, getString(R.string.maya_task_no_steps_yet)));
        }
        body.addView(stepsCard);

        // Quick action tiles: Watch, Add (when active), Details. Wrap neatly at 200%.
        MayaLook.FlowLayout tiles = new MayaLook.FlowLayout(this, MayaLook.dp(this, 10));
        if (btns.showWatch) {
            tiles.addView(MayaLook.actionTile(this, s, "eye", getString(R.string.maya_task_tile_watch),
                    v -> openScreen(MayaWatchActivity.class)));
        }
        if (btns.showAddInstruction) {
            tiles.addView(MayaLook.actionTile(this, s, "chat", getString(R.string.maya_task_tile_add),
                    v -> showAddInstructionDialog(s, "")));
        }
        if (btns.showDetails) {
            tiles.addView(MayaLook.actionTile(this, s, "list", getString(R.string.maya_task_tile_details),
                    v -> openScreen(MayaDetailsActivity.class)));
        }
        body.addView(tiles);

        // Honest note about phone use and global pause ownership.
        String note = noteFor(btns.badge);
        if (!note.isEmpty()) {
            TextView noteTv = MayaLook.secondary(this, s, note, 17f);
            noteTv.setGravity(Gravity.CENTER);
            body.addView(noteTv);
        }

        content.addView(body);

        // Sticky bottom actions bar.
        View actionsBar = buildActionsBar(s, btns);
        View root = MayaLook.screen(this, s, content, actionsBar);
        setContentView(root);
        restoreScroll(root);
        maybeReopenDialog(s);
    }

    private View buildActionsBar(MayaLook.Style s, MayaTaskLogic.TaskButtons btns) {
        LinearLayout bar = MayaLook.actions(this, s);
        MayaLook.FlowLayout pair = new MayaLook.FlowLayout(this, MayaLook.dp(this, 10));

        if (btns.pauseAction == MayaTaskLogic.PauseAction.PAUSE) {
            pair.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_task_pause), "pause",
                    v -> performPause()));
        } else if (btns.pauseAction == MayaTaskLogic.PauseAction.RESUME) {
            pair.addView(MayaLook.mainButton(this, s, getString(R.string.maya_task_resume), "play",
                    v -> performResume()));
        }

        if (btns.showStop) {
            pair.addView(MayaLook.dangerButton(this, s, getString(R.string.maya_task_stop),
                    v -> performStop()));
        }

        if (btns.showContinue) {
            pair.addView(MayaLook.mainButton(this, s, getString(R.string.maya_task_continue), "refresh",
                    v -> performContinue()));
            pair.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_task_tile_details),
                    v -> openScreen(MayaDetailsActivity.class)));
        } else if (btns.showSeeWhy) {
            pair.addView(MayaLook.mainButton(this, s, getString(R.string.maya_task_why_stopped),
                    v -> openScreen(MayaTaskFailedActivity.class)));
            pair.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_task_tile_details),
                    v -> openScreen(MayaDetailsActivity.class)));
        } else if (btns.showSeeConversation) {
            pair.addView(MayaLook.mainButton(this, s, getString(R.string.maya_task_see_chat), "chat",
                    v -> startActivity(new Intent(this, ChatActivity.class).putExtra("id", chatId))));
            pair.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_task_tile_details),
                    v -> openScreen(MayaDetailsActivity.class)));
        } else if (btns.showCancelPlanned) {
            if (plannedReminder != null) {
                pair.addView(MayaLook.dangerButton(this, s, getString(R.string.maya_task_cancel_reminder),
                        v -> performCancelPlanned()));
            }
        }

        if (pair.getChildCount() > 0) {
            bar.addView(pair);
            return bar;
        }
        return null;
    }

    private View stepRow(MayaLook.Style s, int circleKind, String text, boolean bold) {
        LinearLayout r = MayaLook.row(this, 14);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(MayaLook.dp(this, 44));
        r.addView(MayaLook.stepCircle(this, s, circleKind));
        TextView tv = MayaLook.text(this, s, text, 18f, bold ? 700 : 500, s.p.ink);
        r.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return r;
    }

    private void renderMissing(MayaLook.Style s) {
        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_task_missing_title),
                getString(R.string.maya_back), v -> finish()));
        content.addView(MayaLook.card(this, s,
                MayaLook.birdie(this, 96, MayaLook.POSE_OOPS),
                MayaLook.secondary(this, s, getString(R.string.maya_task_missing_body), 17f)));
        View actions = MayaLook.actions(this, s,
                MayaLook.mainButton(this, s, getString(R.string.maya_back), v -> finish()));
        setContentView(MayaLook.screen(this, s, content, actions));
    }

    private void performPause() {
        if (!guard.tryAcquire()) return;
        try {
            boolean ok = MayaChats.pause(this);
            setFeedback(getString(ok ? R.string.maya_task_paused_feedback : R.string.maya_task_pause_refused), !ok);
        } finally {
            guard.release();
        }
        render();
    }

    private void performResume() {
        if (!guard.tryAcquire()) return;
        try {
            boolean ok = MayaChats.resume(this);
            setFeedback(getString(ok ? R.string.maya_task_resumed_feedback : R.string.maya_task_resume_refused), !ok);
        } finally {
            guard.release();
        }
        render();
    }

    private void performStop() {
        if (!guard.tryAcquire()) return;
        try {
            boolean ok = MayaChats.stop(this, chatId);
            setFeedback(getString(ok ? R.string.maya_task_stopped_feedback : R.string.maya_task_stop_refused), !ok);
        } finally {
            guard.release();
        }
        render();
    }

    private void performContinue() {
        if (!guard.tryAcquire()) return;
        try {
            MayaChats.SendResult res = MayaChats.continueTask(this, chatId);
            if (res.accepted) {
                setFeedback("", false);
            } else {
                setFeedback(MayaTaskLogic.refusalMessage(res.error,
                        getString(R.string.maya_task_continue_refused)), true);
            }
        } finally {
            guard.release();
        }
        render();
    }

    private void performCancelPlanned() {
        if (!guard.tryAcquire()) return;
        try {
            boolean ok = !laterId.isEmpty() && Schedules.cancelLaterById(this, chatId, laterId);
            setFeedback(getString(ok ? R.string.maya_task_reminder_cancelled
                    : R.string.maya_task_reminder_cancel_none), !ok);
        } finally {
            guard.release();
        }
        render();
    }

    /** This task's screen shows its own waiting card banner, so the bubble need not cover it for that card. */
    boolean showsWaitingFor(Sessions.Session cardChat) {
        return cardChat != null && !chatId.isEmpty() && chatId.equals(cardChat.id);
    }

    String taskChatId() {
        return chatId;
    }

    private void openWaitingCard() {
        if (!guard.tryAcquire()) return;
        try {
            List<MayaChats.WaitingCard> cards = MayaChats.waitingCards(this);
            MayaChats.WaitingCard target = null;
            for (MayaChats.WaitingCard c : cards) {
                if (c != null && chatId.equals(c.chatId) && c.canOpenInBubble) {
                    target = c;
                    break;
                }
            }
            if (target == null || !MayaChats.openWaitingCard(this, target)) {
                setFeedback(getString(R.string.maya_task_waiting_open_failed), true);
            } else {
                setFeedback("", false);
            }
        } finally {
            guard.release();
        }
        render();
    }

    private String draftKey() {
        return MayaTaskLogic.draftMemoryKey(MayaTaskLogic.DRAFT_SCREEN_TASK, chatId);
    }

    private void clearDialogState(boolean removePrivateMemory) {
        draft.clear(draftKey(), removePrivateMemory);
    }

    private void closeDialogIfOpen() {
        AlertDialog dialog = activeDialog;
        activeDialog = null;
        if (dialog != null) dialog.dismiss();
        clearDialogState(true);
    }

    private void updatePrivateDraftForCurrentState() {
        draft.sync(draftKey(), chatKnown, knownPrivate, activeDialog != null);
    }

    private void maybeReopenDialog(MayaLook.Style s) {
        if (activeDialog != null || !draft.shouldReopen(chatKnown)) return;
        showAddInstructionDialog(s, draft.takeReopenText(draftKey(), chatKnown, knownPrivate, ""));
    }

    private void showAddInstructionDialog(MayaLook.Style s, String initialText) {
        if (activeDialog != null) return;
        final EditText input = new EditText(this);
        input.setHint(getString(R.string.maya_task_add_hint));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinHeight(MayaLook.dp(this, 48));
        input.setTextSize(17f);
        int pad = MayaLook.dp(this, 16);
        input.setPadding(pad, pad, pad, pad);

        input.setTextColor(s.p.ink);
        input.setHintTextColor(s.p.sub);

        final String key = draftKey();
        final AlertDialog dialog = MayaDialog.builder(this, s)
                .setTitle(getString(R.string.maya_task_add_title))
                .setView(input)
                .setNegativeButton(getString(R.string.maya_task_add_cancel), null)
                .setPositiveButton(getString(R.string.maya_task_add_send), null)
                .create();
        activeDialog = dialog;
        input.setText(draft.openDialog(initialText, key, chatKnown, knownPrivate));
        if (input.getText() != null) input.setSelection(input.getText().length());
        CodexLive.watchPersonBox(input);
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                draft.type(s == null ? "" : s.toString(), key, chatKnown, knownPrivate,
                        activeDialog == dialog);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        dialog.setOnShowListener(d -> {
            MayaDialog.apply(dialog, s);
            Button send = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            send.setOnClickListener(v -> {
                CodexLive.stopSpeech();
                String text = input.getText() == null ? "" : input.getText().toString().trim();
                if (text.isEmpty()) {
                    input.setError(getString(R.string.maya_task_add_empty));
                    return;
                }
                if (!guard.tryAcquire()) return;
                try {
                    MayaChats.SendResult res = MayaChats.addInstruction(this, chatId, text);
                    if (res.accepted) {
                        setFeedback(getString(R.string.maya_task_add_sent), false);
                    } else {
                        setFeedback(MayaTaskLogic.refusalMessage(res.error,
                                getString(R.string.maya_task_add_refused)), true);
                    }
                } finally {
                    guard.release();
                }
                dialog.dismiss();
                render();
            });
        });
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) activeDialog = null;
            if (isChangingConfigurations()) return;
            clearDialogState(true);
        });
        MayaLook.secureDialog(dialog, chatKnown, knownPrivate);
        dialog.show();
        MayaDialog.apply(dialog, s);
    }

    private void openScreen(Class<? extends Activity> cls) {
        Intent i = new Intent(this, cls);
        i.putExtra(MayaTaskLogic.EXTRA_CHAT_ID, chatId);
        startActivity(i);
    }

    private String headlineFor(MayaChats.TaskInfo info, MayaTaskLogic.Badge badge) {
        if (badge == MayaTaskLogic.Badge.WORKING && !info.currentStep.isEmpty()) {
            return info.currentStep;
        }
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

    private String noteFor(MayaTaskLogic.Badge badge) {
        switch (badge) {
            case WORKING: return getString(R.string.maya_task_note_phone_free);
            case PAUSED_OWN: return getString(R.string.maya_task_note_paused_own);
            case PAUSED_OTHER: return getString(R.string.maya_task_note_paused_other);
            default: return "";
        }
    }

    private void setFeedback(String message, boolean error) {
        feedback = message == null ? "" : message;
        feedbackError = error;
    }

    private void captureScroll() {
        View decor = getWindow() == null ? null : getWindow().getDecorView();
        ScrollView sv = findFirstScroll(decor);
        if (sv != null) scrollY = sv.getScrollY();
    }

    private void restoreScroll(View root) {
        final int y = scrollY;
        if (y <= 0) return;
        final ScrollView sv = findFirstScroll(root);
        if (sv != null) sv.post(() -> sv.scrollTo(0, y));
    }

    private static ScrollView findFirstScroll(View v) {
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
}
