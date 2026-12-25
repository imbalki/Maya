package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Maya's Report a problem screen (N4, {@code ReportProblem} from the approved designs).
 * Uses CheckActivity's report as it is (built with CheckActivity.reportLine and reportText, so it is
 * always cleaned), shows the whole report before anything is copied or mailed, and never sends it:
 * Copy puts it on the clipboard, and Open the mail only opens the person's own email app. While the
 * support address is empty, only Copy is offered. No chats, pictures or screens are ever added.
 */
public class MayaReportActivity extends Activity {
    private int scrollY = 0;
    private boolean started = false;
    private int generation = 0;
    private MayaYouLogic.ReportStatus status = MayaYouLogic.ReportStatus.CHECKING;
    private String report = "";
    private boolean copied = false;
    private String supportEmail = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) scrollY = state.getInt("scroll_y", 0);
        supportEmail = getString(R.string.maya_report_support_email).trim();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("scroll_y", MayaYouUi.scrollY(this));
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        generation++;
        copied = false;
        report = "";
        status = MayaYouLogic.ReportStatus.CHECKING;
        render();
        startReport(generation);
    }

    @Override
    protected void onStop() {
        started = false;
        generation++;
        super.onStop();
    }

    private void startReport(final int token) {
        new Thread(() -> {
            String text = "";
            boolean failed = false;
            try {
                text = MayaReport.build(getApplicationContext());
            } catch (Throwable t) {
                failed = true;
            }
            final String built = text == null ? "" : text;
            final boolean failedFinal = failed;
            runOnUiThread(() -> {
                if (!started || token != generation || isFinishing() || isDestroyed()) return;
                report = built;
                status = MayaYouLogic.reportStatus(true, failedFinal, MayaYouLogic.canCopy(built));
                render();
            });
        }, "maya-report").start();
    }

    private void render() {
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_report_title),
                getString(R.string.maya_back), v -> finish()));

        boolean email = MayaYouLogic.offerEmail(supportEmail);
        content.addView(MayaLook.secondary(this, s,
                getString(email ? R.string.maya_report_intro_mail : R.string.maya_report_intro_copy), 17f));
        if (!email) {
            content.addView(MayaLook.secondary(this, s, getString(R.string.maya_report_copy_only), 16f));
        }

        content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_report_heading)));
        LinearLayout reportCard = MayaLook.card(this, s, 8);
        if (status == MayaYouLogic.ReportStatus.CHECKING) {
            reportCard.addView(MayaLook.secondary(this, s, getString(R.string.maya_report_checking), 17f));
        } else if (status == MayaYouLogic.ReportStatus.READY) {
            TextView text = MayaLook.text(this, s, report, 16f, 400, s.p.ink);
            text.setTextIsSelectable(true);
            text.setLineSpacing(0f, 1.25f);
            reportCard.addView(text);
        } else if (status == MayaYouLogic.ReportStatus.FAILED) {
            reportCard.addView(MayaLook.text(this, s, getString(R.string.maya_report_failed), 16f, 600, s.p.red));
        } else {
            reportCard.addView(MayaLook.text(this, s, getString(R.string.maya_report_unknown), 16f, 600, s.p.red));
        }
        content.addView(reportCard);

        LinearLayout neverRow = MayaLook.row(this, 12);
        neverRow.setGravity(Gravity.TOP);
        neverRow.addView(MayaLook.iconTile(this, "shield", 44, s.p.greenBg, s.p.green));
        LinearLayout neverTexts = MayaLook.column(this, 2);
        neverTexts.addView(MayaLook.text(this, s, getString(R.string.maya_report_never_title), 17f, 700, s.p.ink));
        neverTexts.addView(MayaLook.secondary(this, s, getString(R.string.maya_report_never_body), 16f));
        neverRow.addView(neverTexts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(MayaLook.card(this, s, 0, neverRow));

        if (copied) {
            content.addView(MayaLook.text(this, s, getString(R.string.maya_report_copied), 16f, 600, s.p.green));
        }

        boolean canCopy = status == MayaYouLogic.ReportStatus.READY && MayaYouLogic.canCopy(report);
        View actions;
        if (email) {
            Button open = MayaLook.mainButton(this, s, getString(R.string.maya_report_open_mail), v -> confirmEmail());
            open.setEnabled(canCopy);
            open.setAlpha(canCopy ? 1f : 0.4f);
            Button copy = MayaLook.secondaryButton(this, s, getString(R.string.maya_report_copy), v -> copyReport());
            copy.setEnabled(canCopy);
            copy.setAlpha(canCopy ? 1f : 0.4f);
            Button notNow = MayaLook.quietButton(this, s, getString(R.string.maya_report_not_now), v -> finish());
            actions = MayaLook.actions(this, s, open, copy, notNow);
        } else {
            Button copy = MayaLook.mainButton(this, s, getString(R.string.maya_report_copy), v -> copyReport());
            copy.setEnabled(canCopy);
            copy.setAlpha(canCopy ? 1f : 0.4f);
            Button notNow = MayaLook.quietButton(this, s, getString(R.string.maya_report_not_now), v -> finish());
            actions = MayaLook.actions(this, s, copy, notNow);
        }

        View root = MayaLook.screen(this, s, content, actions);
        setContentView(root);
        MayaYouUi.restoreScroll(root, scrollY);
    }

    private void copyReport() {
        if (status != MayaYouLogic.ReportStatus.READY || !MayaYouLogic.canCopy(report)) return;
        // Copy puts the report out of Maya's hands: the whole dialog window is protected, buttons included.
        MayaLook.Style s = MayaLook.style(this);
        AlertDialog d = MayaDialog.builder(this, s)
                .setTitle(R.string.maya_check_copy_title)
                .setMessage(report)
                .setPositiveButton(R.string.check_copy, (dlg, w) -> {
                    MayaYouUi.copy(this, getString(R.string.maya_report_clip_label), report);
                    copied = true;
                    render();
                })
                .setNegativeButton(R.string.maya_report_cancel, null)
                .create();
        MayaDialog.show(d, s);
        Ui.protect(d.getWindow().getDecorView());
    }

    private void confirmEmail() {
        if (!MayaYouLogic.offerEmail(supportEmail) || !MayaYouLogic.canCopy(report)) return;
        String shown = getString(R.string.maya_report_email_intro) + "\n\n" + report;
        // Open the mail hands the report to the email app: the whole dialog window is protected, buttons included.
        MayaLook.Style s = MayaLook.style(this);
        AlertDialog d = MayaDialog.builder(this, s)
                .setTitle(R.string.maya_report_email_title)
                .setMessage(shown)
                .setPositiveButton(R.string.maya_report_email_open, (dlg, w) -> openEmail())
                .setNegativeButton(R.string.maya_report_cancel, null)
                .create();
        MayaDialog.show(d, s);
        Ui.protect(d.getWindow().getDecorView());
    }

    private void openEmail() {
        Intent intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(supportEmail)));
        intent.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.maya_check_report_email_subject, BuildInfo.VERSION));
        intent.putExtra(Intent.EXTRA_TEXT, report);
        try {
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, R.string.maya_check_report_no_email_app, Toast.LENGTH_LONG).show();
        }
    }
}
