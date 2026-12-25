package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Maya's Skills screen ({@code Skills} from the approved designs, piece N12).
 * Lists skills from {@link Skills} off the main thread, follows the design's empty state when
 * Maya's workspace is not set up yet, sanitizes/caps untrusted skill metadata and bodies as plain
 * text only, protects all dialogs as full windows, and delivers work finished during rotation.
 */
public class MayaSkillsActivity extends Activity {
    private static final int REQ_PICK_SKILL = 412;
    private static final String KEY_SCROLL_Y = "maya_skills_scroll_y";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final MayaToolsLogic.ResultSlot<JobResult> JOB_SLOT =
            new MayaToolsLogic.ResultSlot<>();
    private static final MayaToolsLogic.DialogOpState SKILL_READ_OP =
            new MayaToolsLogic.DialogOpState();

    private static final class JobResult {
        final String message;
        final boolean error;
        final boolean reload;
        final boolean fromWriteDialog;
        final int dialogGen;

        JobResult(String message, boolean error, boolean reload,
                  boolean fromWriteDialog, int dialogGen) {
            this.message = message;
            this.error = error;
            this.reload = reload;
            this.fromWriteDialog = fromWriteDialog;
            this.dialogGen = dialogGen;
        }
    }

    private final MayaToolsLogic.Callback<JobResult> jobListener = this::onJobCompleted;

    private boolean loading = true;
    private boolean loadError = false;
    private Boolean linuxInstalled = null;
    private List<Skills.Skill> skills = Collections.emptyList();
    private boolean started = false;
    private int epoch = 0;
    private int dialogGen = 0;
    private int scrollY = 0;
    private AlertDialog activeDialog = null;
    private String skillDialogName = null;
    private TextView writeStatusView = null;
    private Button writeSaveBtn = null;
    private TextView skillBodyView = null;
    private String feedback = "";
    private boolean feedbackError = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            scrollY = Math.max(0, savedInstanceState.getInt(KEY_SCROLL_Y, 0));
        }
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        JOB_SLOT.attach(jobListener);
        loadSkills();
        restoreSkillDialogAfterStart();
    }

    @Override
    protected void onStop() {
        started = false;
        epoch++;
        JOB_SLOT.detach(jobListener);
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        captureScroll();
        outState.putInt(KEY_SCROLL_Y, scrollY);
    }

    @Override
    protected void onDestroy() {
        dismissActiveDialog();
        super.onDestroy();
    }

    private void onJobCompleted(JobResult res) {
        if (res == null) return;
        if (res.fromWriteDialog && res.error && res.dialogGen == dialogGen
                && activeDialog != null && writeStatusView != null && writeSaveBtn != null) {
            writeSaveBtn.setEnabled(true);
            writeStatusView.setVisibility(View.VISIBLE);
            writeStatusView.setTextColor(MayaLook.style(this).p.red);
            writeStatusView.setText(res.message);
            return;
        }
        MayaToolsLogic.BannerState next = MayaToolsLogic.BannerState.apply(
                new MayaToolsLogic.BannerState(feedback, feedbackError),
                res.message, res.error, res.message != null);
        setFeedback(next.message, next.error);
        if (res.fromWriteDialog && !res.error && res.dialogGen == dialogGen && activeDialog != null) {
            dismissActiveDialog();
        }
        if (isFinishing() || isDestroyed()) return;
        if (!started) return;
        if (res.reload) loadSkills();
        else render();
    }

    private static void completeJob(JobResult res) {
        MAIN.post(() -> JOB_SLOT.complete(res));
    }

    private void loadSkills() {
        final Context app = getApplicationContext();
        final int runEpoch = ++epoch;
        loading = (linuxInstalled == null);
        loadError = false;
        render();

        new Thread(() -> {
            Boolean installed = null;
            List<Skills.Skill> list = Collections.emptyList();
            boolean failed = false;
            try {
                boolean hasLinux = Linux.installed(app);
                installed = hasLinux;
                if (hasLinux) {
                    list = new ArrayList<>(Skills.all(app));
                }
            } catch (Exception e) {
                failed = true;
            }
            final Boolean finalInstalled = installed;
            final List<Skills.Skill> finalList = list;
            final boolean finalFailed = failed;
            runOnUiThread(() -> {
                if (!started || runEpoch != epoch || isFinishing() || isDestroyed()) return;
                loading = false;
                loadError = finalFailed;
                if (!finalFailed) {
                    linuxInstalled = finalInstalled;
                    skills = finalList;
                }
                render();
                restoreSkillDialogAfterStart();
            });
        }, "maya-skills-load").start();
    }

    private void render() {
        captureScroll();
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        boolean busy = JOB_SLOT.isBusy();
        MayaToolsLogic.SkillsScreenState state = MayaToolsLogic.skillsScreenState(
                loading, loadError, linuxInstalled, skills.size());

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));

        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_skills_title),
                getString(R.string.maya_tools_back), v -> finish()));
        content.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_intro), 17f));

        if (!feedback.isEmpty()) {
            content.addView(feedbackBanner(s, feedback, feedbackError));
        }

        if (state == MayaToolsLogic.SkillsScreenState.LOADING) {
            LinearLayout card = MayaLook.card(this, s, 8);
            card.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_checking), 17f), matchWrap());
            content.addView(card);
        } else if (state == MayaToolsLogic.SkillsScreenState.ERROR) {
            LinearLayout card = MayaLook.card(this, s, 10);
            card.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_load_failed), 17f), matchWrap());
            card.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_tools_try_again),
                    v -> loadSkills()), matchWrap());
            content.addView(card);
        } else if (state == MayaToolsLogic.SkillsScreenState.NO_WORKSPACE) {
            // Empty state matching Skills.dc.html.
            content.addView(infoCard(s,
                    getString(R.string.maya_skills_workspace_title),
                    getString(R.string.maya_skills_workspace_body)));
        } else if (state == MayaToolsLogic.SkillsScreenState.EMPTY) {
            content.addView(infoCard(s,
                    getString(R.string.maya_skills_empty_title),
                    getString(R.string.maya_skills_empty_body)));
        } else {
            content.addView(MayaLook.sectionTitle(this, s, countLabel(skills.size())));
            LinearLayout listCard = MayaLook.listCard(this, s);
            for (int i = 0; i < skills.size(); i++) {
                if (i > 0) listCard.addView(MayaLook.divider(this, s));
                listCard.addView(buildSkillRow(s, skills.get(i), busy), matchWrap());
            }
            content.addView(listCard);
            content.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_toggle_missing_note)));
        }

        View actionsBar = buildActionsBar(s, state, busy);
        View root = MayaConnectedActivity.protectView(MayaLook.screen(this, s, content, actionsBar));
        setContentView(root);
        restoreScroll(root);
    }

    private View buildActionsBar(MayaLook.Style s, MayaToolsLogic.SkillsScreenState state, boolean busy) {
        if (state == MayaToolsLogic.SkillsScreenState.NO_WORKSPACE) {
            return MayaLook.actions(this, s,
                    MayaLook.mainButton(this, s, getString(R.string.maya_skills_setup_agent),
                            v -> startActivity(new Intent(this, SetupActivity.class))),
                    MayaLook.secondaryButton(this, s, getString(R.string.maya_skills_read_how),
                            "book", v -> showHowDialog()));
        }
        if (MayaToolsLogic.showSkillActions(state)) {
            boolean empty = state == MayaToolsLogic.SkillsScreenState.EMPTY;
            Button imp = empty
                    ? MayaLook.mainButton(this, s, getString(R.string.maya_skills_import),
                    "plus", v -> pickSkillFile())
                    : MayaLook.secondaryButton(this, s, getString(R.string.maya_skills_import),
                    "plus", v -> pickSkillFile());
            Button write = MayaLook.secondaryButton(this, s, getString(R.string.maya_skills_write),
                    "pencil", v -> openWriteDialog());
            imp.setEnabled(!busy);
            write.setEnabled(!busy);
            return MayaLook.actions(this, s, imp, write);
        }
        return null;
    }

    private View infoCard(MayaLook.Style s, String title, String body) {
        LinearLayout card = MayaLook.card(this, s, 10);
        LinearLayout row = MayaLook.row(this, 14);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(MayaLook.iconTile(this, "book", 48, s.p.blueBg, s.p.blue));
        LinearLayout texts = MayaLook.column(this, 4);
        TextView tvTitle = MayaLook.text(this, s, title, 18f, 700, s.p.ink);
        tvTitle.setAccessibilityHeading(true);
        texts.addView(tvTitle, matchWrap());
        texts.addView(MayaLook.secondary(this, s, body), matchWrap());
        row.addView(texts, weightWrap());
        card.addView(row, matchWrap());
        return card;
    }

    private View buildSkillRow(MayaLook.Style s, final Skills.Skill skill, boolean busy) {
        MayaToolsLogic.SkillRowSpec spec = MayaToolsLogic.skillRowSpec(
                skill.name, skill.description, Skills.OWN,
                getString(R.string.maya_skills_unnamed),
                getString(R.string.maya_skills_no_desc));
        boolean builtIn = spec.origin == MayaToolsLogic.SkillOrigin.BUILT_IN;
        String status = availabilityLabel(spec.availability);
        String origin = originLabel(spec.origin);
        String sub = spec.description + " · " + status + " · " + origin;

        int bg = builtIn ? s.p.greenBg : s.p.blueBg;
        int fg = builtIn ? s.p.green : s.p.blue;
        LinearLayout row = MayaLook.listRow(this, s, "book", bg, fg, spec.name, sub, !busy,
                busy ? null : v -> openSkillDialog(skill));
        row.setEnabled(!busy);
        row.setClickable(!busy);
        row.setAlpha(busy ? 0.6f : 1f);
        row.setContentDescription(spec.name + ", " + sub);
        return row;
    }

    private View feedbackBanner(MayaLook.Style s, String msg, boolean error) {
        LinearLayout card = MayaLook.card(this, s, 4);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(error ? s.p.redBg : s.p.greenBg);
        bg.setCornerRadius(MayaLook.dp(this, 20));
        card.setBackground(bg);
        card.addView(MayaLook.text(this, s, msg, 16f, 600, error ? s.p.red : s.p.green), matchWrap());
        card.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return card;
    }

    // ------------------------------------------------------------------ Actions

    private void showHowDialog() {
        dismissActiveDialog();
        MayaLook.Style s = MayaLook.style(this);
        ScrollView sv = new ScrollView(this);
        LinearLayout body = MayaLook.column(this, 10);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, pad, pad, pad);
        body.setBackgroundColor(s.p.bg);
        body.addView(MayaLook.heading(this, s, getString(R.string.maya_skills_how_title), 22f));
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_how_body), 17f));
        sv.addView(body);

        AlertDialog dialog = MayaDialog.builder(this, s)
                .setView(sv)
                .setPositiveButton(getString(R.string.maya_tools_close), null)
                .create();
        showProtectedDialog(dialog, sv);
    }

    private void openSkillDialog(final Skills.Skill skill) {
        openSkillDialog(skill, true);
    }

    private void openSkillDialog(final Skills.Skill skill, boolean startRead) {
        if (JOB_SLOT.isBusy()) return;
        dismissActiveDialog();
        dialogGen++;
        final MayaLook.Style s = MayaLook.style(this);
        final MayaToolsLogic.SkillRowSpec spec = MayaToolsLogic.skillRowSpec(
                skill.name, skill.description, Skills.OWN,
                getString(R.string.maya_skills_unnamed),
                getString(R.string.maya_skills_no_desc));
        final String origin = originLabel(spec.origin);
        final String status = availabilityLabel(spec.availability);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = MayaLook.column(this, 12);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, pad, pad, pad);
        body.setBackgroundColor(s.p.bg);

        body.addView(MayaLook.heading(this, s, spec.name, 22f));
        body.addView(MayaLook.secondary(this, s, status + " · " + origin));
        if (spec.hasDescription) {
            body.addView(plainTextView(s, spec.description, s.p.ink), matchWrap());
        }

        // Plain-text safety note: external skill text is never rendered as HTML/markdown or run as code.
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_plain_note)));

        final LinearLayout textCard = MayaLook.card(this, s, 4);
        final TextView bodyTv = plainTextView(s, getString(R.string.maya_tools_checking), s.p.sub);
        textCard.addView(bodyTv, matchWrap());
        body.addView(textCard, matchWrap());

        if (spec.removable) {
            body.addView(MayaLook.dangerButton(this, s, getString(R.string.maya_tools_remove),
                    v -> confirmRemoveSkill(skill)), matchWrap());
        } else {
            body.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_builtin_note)));
        }

        sv.addView(body);
        final AlertDialog dialog = MayaDialog.builder(this, s)
                .setView(sv)
                .setNegativeButton(getString(R.string.maya_tools_close), null)
                .create();
        skillDialogName = spec.name;
        showProtectedDialog(dialog, sv);
        skillBodyView = bodyTv;
        if (!startRead) {
            applySkillReadSnapshot();
            return;
        }
        final int opId = SKILL_READ_OP.start(MayaToolsLogic.DialogOpState.Kind.SKILL_READ, spec.name,
                getString(R.string.maya_tools_checking));
        applySkillReadSnapshot();
        final String tooLargeText = getString(R.string.maya_skills_too_large);
        final String noBodyText = getString(R.string.maya_skills_no_body);

        new Thread(() -> {
            final File mdFile = new File(skill.dir, "SKILL.md");
            boolean tooLarge = false;
            String raw = "";
            try {
                if (MayaToolsLogic.isSkillFileTooLarge(mdFile.length())) {
                    tooLarge = true;
                } else {
                    String md = Skills.read(mdFile);
                    raw = Skills.frontMatter(md)[2];
                }
            } catch (Exception ignored) {
                raw = "";
            }
            if (tooLarge) {
                SKILL_READ_OP.fail(opId, tooLargeText);
            } else {
                String safe = MayaToolsLogic.plainSkillText(raw, MayaToolsLogic.MAX_SKILL_BODY_CHARS);
                if (safe.isEmpty()) SKILL_READ_OP.succeed(opId, noBodyText, false);
                else SKILL_READ_OP.succeed(opId, safe, false);
            }
            MAIN.post(this::applySkillReadSnapshot);
        }, "maya-skill-read").start();
    }

    private void confirmRemoveSkill(final Skills.Skill skill) {
        if (!MayaToolsLogic.canRemoveSkill(skill.name, Skills.OWN)) return;
        dismissActiveDialog();
        String safeName = MayaToolsLogic.safeSkillName(skill.name, getString(R.string.maya_skills_unnamed));
        MayaLook.Style s = MayaLook.style(this);
        AlertDialog dialog = MayaDialog.builder(this, s)
                .setTitle(getString(R.string.maya_skills_remove_title, safeName))
                .setMessage(getString(R.string.maya_skills_remove_body))
                .setNegativeButton(getString(R.string.maya_tools_cancel), null)
                .setPositiveButton(getString(R.string.maya_tools_remove), (d, w) -> removeSkill(skill))
                .create();
        showProtectedDialog(dialog, null);
    }

    private void removeSkill(final Skills.Skill skill) {
        final Context app = getApplicationContext();
        final String safeName = MayaToolsLogic.safeSkillName(
                skill.name, app.getString(R.string.maya_skills_unnamed));
        JOB_SLOT.beginWork();
        render();
        new Thread(() -> {
            String err = null;
            try {
                Skills.delete(skill);
            } catch (Exception e) {
                err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            if (err == null) {
                completeJob(new JobResult(
                        app.getString(R.string.maya_skills_removed, safeName), false, true, false, 0));
            } else {
                completeJob(new JobResult(
                        app.getString(R.string.maya_skills_action_failed,
                                MayaToolsLogic.safeSkillDescription(err, "")), true, true, false, 0));
            }
        }, "maya-skill-remove").start();
    }

    private void pickSkillFile() {
        if (JOB_SLOT.isBusy()) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try {
            startActivityForResult(i, REQ_PICK_SKILL);
        } catch (Exception e) {
            String err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            setFeedback(getString(R.string.maya_skills_action_failed,
                    MayaToolsLogic.safeSkillDescription(err, "")), true);
            render();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK_SKILL || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final Context app = getApplicationContext();
        JOB_SLOT.beginWork();
        render();
        new Thread(() -> {
            String added = null;
            String err = null;
            try {
                added = Skills.importUri(app, uri);
            } catch (Exception e) {
                err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            if (added != null) {
                String safeAdded = MayaToolsLogic.safeSkillName(
                        added, app.getString(R.string.maya_skills_unnamed));
                completeJob(new JobResult(
                        app.getString(R.string.maya_skills_added, safeAdded), false, true, false, 0));
            } else {
                completeJob(new JobResult(
                        app.getString(R.string.maya_skills_action_failed,
                                MayaToolsLogic.safeSkillDescription(err, "")), true, true, false, 0));
            }
        }, "maya-skill-import").start();
    }

    private void openWriteDialog() {
        if (JOB_SLOT.isBusy()) return;
        dismissActiveDialog();
        final int myDialogGen = ++dialogGen;
        final MayaLook.Style s = MayaLook.style(this);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = MayaLook.column(this, 10);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, pad, pad, pad);
        body.setBackgroundColor(s.p.bg);

        body.addView(MayaLook.heading(this, s, getString(R.string.maya_skills_write_title), 22f));
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_write_intro)));

        final EditText nameInput = input(s, getString(R.string.maya_skills_name_hint), true);
        final EditText descInput = input(s, getString(R.string.maya_skills_desc_hint), false);
        final EditText instrInput = input(s, getString(R.string.maya_skills_instructions_hint), false);
        instrInput.setMinLines(5);
        instrInput.setGravity(Gravity.TOP | Gravity.START);
        body.addView(nameInput, matchWrap());
        body.addView(descInput, matchWrap());
        body.addView(instrInput, matchWrap());

        final TextView status = MayaLook.secondary(this, s, "");
        status.setVisibility(View.GONE);
        body.addView(status, matchWrap());

        final Button saveBtn = MayaLook.mainButton(this, s, getString(R.string.maya_tools_save), null);
        body.addView(saveBtn, matchWrap());

        writeStatusView = status;
        writeSaveBtn = saveBtn;

        sv.addView(body);
        final AlertDialog dialog = MayaDialog.builder(this, s)
                .setView(sv)
                .setNegativeButton(getString(R.string.maya_tools_cancel), null)
                .create();

        saveBtn.setOnClickListener(v -> {
            final String name = nameInput.getText().toString().trim();
            final String desc = descInput.getText().toString().trim();
            final String instr = instrInput.getText().toString().trim();
            if (name.isEmpty() || desc.isEmpty() || instr.isEmpty()) {
                status.setVisibility(View.VISIBLE);
                status.setTextColor(s.p.red);
                status.setText(R.string.maya_skills_need_all);
                return;
            }
            final Context app = getApplicationContext();
            saveBtn.setEnabled(false);
            JOB_SLOT.beginWork();
            render();
            new Thread(() -> {
                String added = null;
                String err = null;
                try {
                    added = Skills.create(app, name, desc, instr);
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                if (added != null) {
                    String safeAdded = MayaToolsLogic.safeSkillName(
                            added, app.getString(R.string.maya_skills_unnamed));
                    completeJob(new JobResult(
                            app.getString(R.string.maya_skills_added, safeAdded),
                            false, true, true, myDialogGen));
                } else {
                    completeJob(new JobResult(
                            app.getString(R.string.maya_skills_action_failed,
                                    MayaToolsLogic.safeSkillDescription(err, "")),
                            true, false, true, myDialogGen));
                }
            }, "maya-skill-create").start();
        });
        showProtectedDialog(dialog, sv);
    }

    // ------------------------------------------------------------------ Helpers

    /** Strictly plain text: no HTML, no markdown, no auto-linking, safe for untrusted skill text. */
    private TextView plainTextView(MayaLook.Style s, String content, int color) {
        TextView tv = MayaLook.text(this, s, content, 16f, 400, color);
        tv.setAutoLinkMask(0);
        tv.setLinksClickable(false);
        tv.setTextIsSelectable(true);
        return tv;
    }

    private EditText input(MayaLook.Style s, String hint, boolean singleLine) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(s.p.sub);
        et.setTextColor(s.p.ink);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float platformSpPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, dm);
        et.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                MayaLook.chosenTextSizePx(platformSpPx, 16f, s.scale, dm.density));
        Ui.caret(et);
        et.setSingleLine(singleLine);
        et.setMinHeight(MayaLook.dp(this, 48));
        if (!singleLine) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        } else {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        }
        et.setPadding(MayaLook.dp(this, 12), MayaLook.dp(this, 10),
                MayaLook.dp(this, 12), MayaLook.dp(this, 10));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(s.p.card);
        bg.setCornerRadius(MayaLook.dp(this, 14));
        bg.setStroke(Math.max(1, MayaLook.dp(this, 1)), s.p.line2);
        et.setBackground(bg);
        return et;
    }

    private String originLabel(MayaToolsLogic.SkillOrigin origin) {
        return getString(origin == MayaToolsLogic.SkillOrigin.BUILT_IN
                ? R.string.maya_skills_origin_builtin : R.string.maya_skills_origin_workspace);
    }

    private String availabilityLabel(MayaToolsLogic.SkillAvailability availability) {
        return getString(availability == MayaToolsLogic.SkillAvailability.ALWAYS_READY
                ? R.string.maya_skills_status_always_on : R.string.maya_skills_status_ready);
    }

    private String countLabel(int count) {
        if (count <= 0) return getString(R.string.maya_skills_count_none);
        if (count == 1) return getString(R.string.maya_skills_count_one);
        return getString(R.string.maya_skills_count_many, count);
    }

    private void showProtectedDialog(AlertDialog dialog, View body) {
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) {
                activeDialog = null;
                dialogGen++;
                skillDialogName = null;
                writeStatusView = null;
                writeSaveBtn = null;
                skillBodyView = null;
                MayaToolsLogic.DialogOpState.Snapshot snap = SKILL_READ_OP.snapshot();
                if (snap.isFinished()) SKILL_READ_OP.clear();
            }
        });
        MayaConnectedActivity.showDialogProtected(dialog, body, false);
    }

    private void dismissActiveDialog() {
        dialogGen++;
        skillDialogName = null;
        writeStatusView = null;
        writeSaveBtn = null;
        skillBodyView = null;
        AlertDialog d = activeDialog;
        activeDialog = null;
        if (d != null) {
            try {
                d.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    private void restoreSkillDialogAfterStart() {
        MayaToolsLogic.DialogOpState.Snapshot snap = SKILL_READ_OP.snapshot();
        if (snap.isIdle() || snap.kind != MayaToolsLogic.DialogOpState.Kind.SKILL_READ) return;
        if (skillBodyView != null) {
            applySkillReadSnapshot();
            return;
        }
        Skills.Skill found = null;
        for (Skills.Skill s : skills) {
            if (s != null && snap.subjectId.equals(s.name)) {
                found = s;
                break;
            }
        }
        if (found != null) openSkillDialog(found, false);
    }

    private void applySkillReadSnapshot() {
        MayaToolsLogic.DialogOpState.Snapshot snap = SKILL_READ_OP.snapshot();
        if (snap.isIdle() || skillBodyView == null) return;
        if (!snap.belongsTo(MayaToolsLogic.DialogOpState.Kind.SKILL_READ, skillDialogName)) return;
        skillBodyView.setText(snap.statusText);
        try {
            MayaLook.Style s = MayaLook.style(this);
            if (snap.phase == MayaToolsLogic.DialogOpState.Phase.FAILURE) {
                skillBodyView.setTextColor(s.p.red);
            } else if (snap.phase == MayaToolsLogic.DialogOpState.Phase.SUCCESS) {
                skillBodyView.setTextColor(s.p.ink);
            } else {
                skillBodyView.setTextColor(s.p.sub);
            }
        } catch (Exception ignored) {
        }
    }

    private void setFeedback(String msg, boolean error) {
        feedback = msg == null ? "" : msg;
        feedbackError = error;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weightWrap() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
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
