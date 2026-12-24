package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Maya's TaskFailed screen ({@code TaskFailed} from the approved designs).
 * Explains in plain words why the task stopped and what to do next, with no error codes or jargon.
 * Lists only steps Buddy actually recorded.
 */
public class MayaTaskFailedActivity extends Activity {
    static final String EXTRA_CHAT_ID = MayaTaskLogic.EXTRA_CHAT_ID;

    private String chatId = "";
    private String feedback = "";
    private final MayaTaskLogic.ActionGuard guard = new MayaTaskLogic.ActionGuard();
    private final MayaChats.Listener listener = this::render;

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

    private void render() {
        MayaLook.secureScreen(this, false, false);
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        MayaChats.TaskInfo info = chatId.isEmpty() ? null : MayaChats.task(this, chatId);
        MayaLook.secureScreen(this, info != null, info != null && info.isPrivate);
        if (info == null) {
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
            return;
        }

        MayaTaskLogic.Badge badge = MayaTaskLogic.badgeFor(info.state, info.pauseKind,
                info.waitingCardCount > 0, info.paused, info.running);
        if (!MayaTaskLogic.showsFailureScreen(badge)) {
            goToTask();
            return;
        }

        MayaChats.FailureInfo fail = MayaChats.failure(this, chatId);
        MayaTaskLogic.PlainFailure plain = MayaTaskLogic.plainFailure(fail);
        boolean large = MayaLook.effectiveScale(this, s) > 1.4f;

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);

        int headingRes = plain.interrupted ? R.string.maya_failed_interrupted_title
                : plain.stoppedByUser ? R.string.maya_failed_stopped_title
                : R.string.maya_failed_title;

        LinearLayout topField = MayaLook.field(this, s);
        topField.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 20));
        TextView kicker = MayaLook.text(this, s, info.title, 17f, 600, s.p.onField);
        TextView headTv = MayaLook.heading(this, s, getString(headingRes), 30f);
        headTv.setTextColor(s.p.onField);
        if (large) {
            topField.addView(kicker);
            topField.addView(headTv);
        } else {
            LinearLayout hero = MayaLook.row(this, 10);
            hero.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout words = MayaLook.column(this, 4);
            words.addView(kicker);
            words.addView(headTv);
            hero.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            hero.addView(MayaLook.birdie(this, 104, MayaLook.POSE_OOPS));
            topField.addView(hero);
        }
        content.addView(topField);

        LinearLayout body = MayaLook.column(this, 14);
        body.setPadding(padH, MayaLook.dp(this, 4), padH, MayaLook.dp(this, 12));

        if (!feedback.isEmpty()) {
            TextView fb = MayaLook.text(this, s, feedback, 16f, 600, s.p.red);
            LinearLayout fbCard = MayaLook.card(this, s, 6, fb);
            GradientDrawable fbg = new GradientDrawable();
            fbg.setColor(s.p.redBg);
            fbg.setCornerRadius(MayaLook.dp(this, 22));
            fbCard.setBackground(fbg);
            body.addView(fbCard);
        }

        body.addView(MayaLook.card(this, s, 6,
                MayaLook.text(this, s, plain.headline, 19f, 700, s.p.ink),
                MayaLook.secondary(this, s, plain.explanation, 17f)));

        body.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_task_did_heading)));
        LinearLayout stepsCard = MayaLook.card(this, s, 10);
        if (info.stepsDone.isEmpty() && info.stepsFailed.isEmpty()) {
            stepsCard.addView(MayaLook.secondary(this, s, getString(R.string.maya_failed_no_steps)));
        } else {
            for (String step : info.stepsDone) {
                stepsCard.addView(stepRow(s, 0, step, false));
            }
            for (String failedStep : info.stepsFailed) {
                stepsCard.addView(stepRow(s, 2, getString(R.string.maya_task_failed_step, failedStep), false));
            }
        }
        body.addView(stepsCard);
        // The stop is a status line of its own, never a recorded step in the list above.
        body.addView(stepRow(s, 2, getString(R.string.maya_failed_stopped_step), true));

        content.addView(body);

        // Sticky actions bar: Try again + Done, then quiet Details link.
        String lastPrompt = MayaTaskLogic.lastUserMessage(MayaChats.transcript(this, chatId));
        MayaLook.FlowLayout pair = new MayaLook.FlowLayout(this, MayaLook.dp(this, 10));
        pair.addView(MayaLook.mainButton(this, s, getString(R.string.maya_failed_try_again), "refresh",
                v -> onTryAgain(badge, lastPrompt)));
        pair.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_failed_done), v -> finish()));

        View actions = MayaLook.actions(this, s,
                pair,
                MayaLook.quietButton(this, s, getString(R.string.maya_failed_details), v -> {
                    Intent i = new Intent(this, MayaDetailsActivity.class);
                    i.putExtra(MayaTaskLogic.EXTRA_CHAT_ID, chatId);
                    startActivity(i);
                }));

        setContentView(MayaLook.screen(this, s, content, actions));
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

    private void goToTask() {
        Intent i = new Intent(this, MayaTaskActivity.class);
        i.putExtra(MayaTaskLogic.EXTRA_CHAT_ID, chatId);
        startActivity(i);
        finish();
    }

    private void onTryAgain(MayaTaskLogic.Badge badge, String lastPrompt) {
        if (MayaTaskLogic.tryAgainAction(badge) == MayaTaskLogic.TryAgainAction.CONTINUE) {
            performContinue();
        } else {
            showTryAgainMessageBox(lastPrompt);
        }
    }

    private void performContinue() {
        if (!guard.tryAcquire()) return;
        try {
            MayaChats.SendResult res = MayaChats.continueTask(this, chatId);
            if (res.accepted) {
                feedback = "";
                goToTask();
            } else {
                feedback = MayaTaskLogic.refusalMessage(res.error,
                        getString(R.string.maya_failed_try_again_refused));
                render();
            }
        } finally {
            guard.release();
        }
    }

    /** FAILED and STOPPED never replay anything: the person edits and sends the request themselves. */
    private void showTryAgainMessageBox(String lastPrompt) {
        final EditText input = new EditText(this);
        input.setHint(getString(R.string.maya_task_add_hint));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinHeight(MayaLook.dp(this, 48));
        input.setTextSize(17f);
        int pad = MayaLook.dp(this, 16);
        input.setPadding(pad, pad, pad, pad);
        String prefill = lastPrompt == null ? "" : lastPrompt;
        input.setText(prefill);
        if (input.getText() != null) input.setSelection(input.getText().length());

        MayaLook.Style s = MayaLook.style(this);
        LinearLayout box = MayaLook.column(this, 10);
        int side = MayaLook.dp(this, 4);
        box.setPadding(side, 0, side, 0);
        box.addView(MayaLook.text(this, s, getString(R.string.maya_failed_retry_hint), 16f, 400, s.p.sub),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.maya_failed_try_again))
                .setView(box)
                .setNegativeButton(getString(R.string.maya_task_add_cancel), null)
                .setPositiveButton(getString(R.string.maya_task_add_send), null)
                .create();
        dialog.setOnShowListener(d -> {
            Button send = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            send.setOnClickListener(v -> {
                String text = input.getText() == null ? "" : input.getText().toString().trim();
                if (text.isEmpty()) {
                    input.setError(getString(R.string.maya_failed_retry_empty));
                    return;
                }
                if (!guard.tryAcquire()) return;
                try {
                    MayaChats.SendResult res = MayaChats.sendMessage(this, chatId, text);
                    if (res.accepted) {
                        feedback = "";
                        dialog.dismiss();
                        goToTask();
                    } else {
                        feedback = MayaTaskLogic.refusalMessage(res.error,
                                getString(R.string.maya_failed_try_again_refused));
                        dialog.dismiss();
                        render();
                    }
                } finally {
                    guard.release();
                }
            });
        });
        dialog.show();
    }
}
