package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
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
 * Maya's workspace is not set up yet, shows untrusted skill text as plain text only, and asks
 * before removing any skill.
 */
public class MayaSkillsActivity extends Activity {
    private static final int REQ_PICK_SKILL = 412;
    private static final int MAX_SKILL_DISPLAY_CHARS = 8000;

    private boolean loading = true;
    private boolean loadError = false;
    private Boolean linuxInstalled = null;
    private List<Skills.Skill> skills = Collections.emptyList();
    private boolean started = false;
    private int epoch = 0;
    private int scrollY = 0;
    private AlertDialog activeDialog = null;
    private String feedback = "";
    private boolean feedbackError = false;
    private boolean busy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        loadSkills();
    }

    @Override
    protected void onStop() {
        started = false;
        epoch++;
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        dismissActiveDialog();
        super.onDestroy();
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
            });
        }, "maya-skills-load").start();
    }

    private void render() {
        captureScroll();
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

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
                listCard.addView(buildSkillRow(s, skills.get(i)), matchWrap());
            }
            content.addView(listCard);
            content.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_toggle_missing_note)));
        }

        View actionsBar = buildActionsBar(s, state);
        View root = Ui.protect(MayaLook.screen(this, s, content, actionsBar));
        setContentView(root);
        restoreScroll(root);
    }

    private View buildActionsBar(MayaLook.Style s, MayaToolsLogic.SkillsScreenState state) {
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

    private View buildSkillRow(MayaLook.Style s, final Skills.Skill skill) {
        boolean builtIn = MayaToolsLogic.isBuiltInSkill(skill.name, Skills.OWN);
        String desc = (skill.description == null || skill.description.trim().isEmpty())
                ? getString(R.string.maya_skills_no_desc) : skill.description.trim();
        String status = getString(builtIn
                ? R.string.maya_skills_status_always_on : R.string.maya_skills_status_ready);
        String origin = getString(builtIn
                ? R.string.maya_skills_origin_builtin : R.string.maya_skills_origin_workspace);
        String sub = desc + " · " + status + " · " + origin;

        int bg = builtIn ? s.p.greenBg : s.p.blueBg;
        int fg = builtIn ? s.p.green : s.p.blue;
        LinearLayout row = MayaLook.listRow(this, s, "book", bg, fg, skill.name, sub, true,
                v -> openSkillDialog(skill));
        row.setContentDescription(skill.name + ", " + sub);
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

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(Ui.protect(sv))
                .setPositiveButton(getString(R.string.maya_tools_close), null)
                .create();
        showDialog(dialog);
    }

    private void openSkillDialog(final Skills.Skill skill) {
        dismissActiveDialog();
        final MayaLook.Style s = MayaLook.style(this);
        final boolean builtIn = MayaToolsLogic.isBuiltInSkill(skill.name, Skills.OWN);
        final String origin = getString(builtIn
                ? R.string.maya_skills_origin_builtin : R.string.maya_skills_origin_workspace);
        final String status = getString(builtIn
                ? R.string.maya_skills_status_always_on : R.string.maya_skills_status_ready);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = MayaLook.column(this, 12);
        int pad = MayaLook.dp(this, 20);
        body.setPadding(pad, pad, pad, pad);
        body.setBackgroundColor(s.p.bg);

        body.addView(MayaLook.heading(this, s, skill.name, 22f));
        body.addView(MayaLook.secondary(this, s, status + " · " + origin));
        if (skill.description != null && !skill.description.trim().isEmpty()) {
            TextView descTv = plainTextView(s,
                    MayaToolsLogic.plainSkillText(skill.description, 1000), s.p.ink);
            body.addView(descTv, matchWrap());
        }

        // Plain-text safety note: external skill text is never rendered as HTML or markdown.
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_plain_note)));

        final LinearLayout textCard = MayaLook.card(this, s, 4);
        final TextView bodyTv = plainTextView(s, getString(R.string.maya_tools_checking), s.p.sub);
        textCard.addView(bodyTv, matchWrap());
        body.addView(textCard, matchWrap());

        if (MayaToolsLogic.canRemoveSkill(skill.name, Skills.OWN)) {
            body.addView(MayaLook.dangerButton(this, s, getString(R.string.maya_tools_remove),
                    v -> confirmRemoveSkill(skill)), matchWrap());
        } else {
            body.addView(MayaLook.secondary(this, s, getString(R.string.maya_skills_builtin_note)));
        }

        sv.addView(body);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(Ui.protect(sv))
                .setNegativeButton(getString(R.string.maya_tools_close), null)
                .create();
        showDialog(dialog);

        final int runEpoch = epoch;
        new Thread(() -> {
            String raw = "";
            try {
                String md = Skills.read(new File(skill.dir, "SKILL.md"));
                raw = Skills.frontMatter(md)[2];
            } catch (Exception ignored) {
                raw = "";
            }
            final String safe = MayaToolsLogic.plainSkillText(raw, MAX_SKILL_DISPLAY_CHARS);
            runOnUiThread(() -> {
                if (!started || runEpoch != epoch || activeDialog != dialog
                        || isFinishing() || isDestroyed()) return;
                if (safe.isEmpty()) {
                    bodyTv.setText(R.string.maya_skills_no_body);
                    bodyTv.setTextColor(s.p.sub);
                } else {
                    bodyTv.setText(safe);
                    bodyTv.setTextColor(s.p.ink);
                }
            });
        }, "maya-skill-read").start();
    }

    private void confirmRemoveSkill(final Skills.Skill skill) {
        if (!MayaToolsLogic.canRemoveSkill(skill.name, Skills.OWN)) return;
        dismissActiveDialog();
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.maya_skills_remove_title, skill.name))
                .setMessage(getString(R.string.maya_skills_remove_body))
                .setNegativeButton(getString(R.string.maya_tools_cancel), null)
                .setPositiveButton(getString(R.string.maya_tools_remove), (d, w) -> removeSkill(skill))
                .create();
        showDialog(dialog);
    }

    private void removeSkill(final Skills.Skill skill) {
        final int runEpoch = epoch;
        busy = true;
        render();
        new Thread(() -> {
            String err = null;
            try {
                Skills.delete(skill);
            } catch (Exception e) {
                err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final String finalErr = err;
            runOnUiThread(() -> {
                busy = false;
                if (finalErr == null) {
                    setFeedback(getString(R.string.maya_skills_removed, skill.name), false);
                } else {
                    setFeedback(getString(R.string.maya_skills_action_failed, finalErr), true);
                }
                if (!started || runEpoch != epoch || isFinishing() || isDestroyed()) return;
                loadSkills();
            });
        }, "maya-skill-remove").start();
    }

    private void pickSkillFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try {
            startActivityForResult(i, REQ_PICK_SKILL);
        } catch (Exception e) {
            setFeedback(getString(R.string.maya_skills_action_failed,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), true);
            render();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK_SKILL || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final Context app = getApplicationContext();
        busy = true;
        new Thread(() -> {
            String added = null;
            String err = null;
            try {
                added = Skills.importUri(app, uri);
            } catch (Exception e) {
                err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final String finalAdded = added;
            final String finalErr = err;
            runOnUiThread(() -> {
                busy = false;
                if (finalAdded != null) {
                    setFeedback(getString(R.string.maya_skills_added, finalAdded), false);
                } else {
                    setFeedback(getString(R.string.maya_skills_action_failed,
                            finalErr == null ? "" : finalErr), true);
                }
                if (started && !isFinishing() && !isDestroyed()) {
                    loadSkills();
                }
            });
        }, "maya-skill-import").start();
    }

    private void openWriteDialog() {
        dismissActiveDialog();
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

        sv.addView(body);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(Ui.protect(sv))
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
            final int runEpoch = epoch;
            saveBtn.setEnabled(false);
            busy = true;
            new Thread(() -> {
                String added = null;
                String err = null;
                try {
                    added = Skills.create(app, name, desc, instr);
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                final String finalAdded = added;
                final String finalErr = err;
                runOnUiThread(() -> {
                    busy = false;
                    if (!started || runEpoch != epoch || isFinishing() || isDestroyed()) return;
                    saveBtn.setEnabled(true);
                    if (finalAdded == null) {
                        status.setVisibility(View.VISIBLE);
                        status.setTextColor(s.p.red);
                        status.setText(getString(R.string.maya_skills_action_failed,
                                finalErr == null ? "" : finalErr));
                        return;
                    }
                    setFeedback(getString(R.string.maya_skills_added, finalAdded), false);
                    dismissActiveDialog();
                    loadSkills();
                });
            }, "maya-skill-create").start();
        });
        showDialog(dialog);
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
        et.setTextSize(MayaLook.scaledSize(16f, MayaLook.effectiveScale(this, s)));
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

    private String countLabel(int count) {
        if (count <= 0) return getString(R.string.maya_skills_count_none);
        if (count == 1) return getString(R.string.maya_skills_count_one);
        return getString(R.string.maya_skills_count_many, count);
    }

    private void showDialog(AlertDialog dialog) {
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) activeDialog = null;
        });
        dialog.show();
    }

    private void dismissActiveDialog() {
        AlertDialog d = activeDialog;
        activeDialog = null;
        if (d != null) {
            try {
                d.dismiss();
            } catch (Exception ignored) {
            }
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
