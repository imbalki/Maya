package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Maya's About and help screen (N4, {@code About} from the approved designs).
 * Updates are checked through {@link Updates} off the main thread and never say "Up to date" without a
 * check that said so. Back up and restore use Buddy's {@link BackupActivity}; the backup's contents are
 * explained in plain words before it is saved, and restoring asks before replacing anything. Licences
 * keep Buddy's credit. The name is written Maya.
 */
public class MayaAboutActivity extends Activity {
    private int scrollY = 0;
    private boolean started = false;
    private int generation = 0;
    private MayaYouLogic.Updates updates = MayaYouLogic.Updates.UNKNOWN;
    private String availableVersion = "";
    private String feedback = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) scrollY = state.getInt("scroll_y", 0);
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
        feedback = "";
        updates = updatesSupported() ? MayaYouLogic.Updates.CHECKING : MayaYouLogic.Updates.NOT_SUPPORTED;
        render();
        startUpdatesCheck(generation);
    }

    @Override
    protected void onStop() {
        started = false;
        generation++;
        super.onStop();
    }

    private boolean updatesSupported() {
        return !Flavor.FDROID;
    }

    private void startUpdatesCheck(final int token) {
        if (!updatesSupported()) return;
        new Thread(() -> {
            try {
                Updates.Release release = Updates.latest();
                final boolean newer = release.newer();
                final String version = release.version == null ? "" : release.version;
                runOnUiThread(() -> {
                    if (!started || token != generation || isFinishing() || isDestroyed()) return;
                    availableVersion = version;
                    updates = MayaYouLogic.updatesState(true, false, newer, false);
                    render();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!started || token != generation || isFinishing() || isDestroyed()) return;
                    updates = MayaYouLogic.updatesState(true, false, null, true);
                    render();
                });
            }
        }, "maya-updates").start();
    }

    private void render() {
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_about_title),
                getString(R.string.maya_back), v -> finish()));

        LinearLayout first = MayaLook.listCard(this, s);
        LinearLayout second = MayaLook.listCard(this, s);
        boolean firstEmpty = true, secondEmpty = true;
        List<MayaYouLogic.AboutRow> rows = MayaYouLogic.aboutRows(updatesSupported());
        for (MayaYouLogic.AboutRow row : rows) {
            View view = aboutRow(s, row);
            if (row == MayaYouLogic.AboutRow.HELP || row == MayaYouLogic.AboutRow.CHECK
                    || row == MayaYouLogic.AboutRow.REPORT || row == MayaYouLogic.AboutRow.PRIVACY) {
                if (!firstEmpty) first.addView(MayaLook.divider(this, s));
                first.addView(view);
                firstEmpty = false;
            } else {
                if (!secondEmpty) second.addView(MayaLook.divider(this, s));
                second.addView(view);
                secondEmpty = false;
            }
        }
        if (!firstEmpty) content.addView(first);
        if (!secondEmpty) content.addView(second);

        if (!feedback.isEmpty()) {
            content.addView(MayaLook.text(this, s, feedback, 16f, 600, s.p.red));
        }

        TextView version = MayaLook.secondary(this, s,
                getString(R.string.maya_about_version, BuildInfo.VERSION, getPackageName()), 16f);
        version.setGravity(Gravity.CENTER);
        content.addView(version);

        View root = MayaLook.screen(this, s, content, null);
        setContentView(root);
        MayaYouUi.restoreScroll(root, scrollY);
    }

    private View aboutRow(MayaLook.Style s, MayaYouLogic.AboutRow row) {
        switch (row) {
            case HELP:
                return MayaLook.listRow(this, s, "book", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_about_help), getString(R.string.maya_about_help_sub), true,
                        v -> openHelp());
            case CHECK:
                return MayaLook.listRow(this, s, "check", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_about_check), getString(R.string.maya_about_check_sub), true,
                        v -> MayaYouUi.open(this, MayaCheckActivity.class));
            case REPORT:
                return MayaLook.listRow(this, s, "flag", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_about_report), "", true,
                        v -> MayaYouUi.open(this, MayaReportActivity.class));
            case PRIVACY:
                return MayaLook.listRow(this, s, "shield", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_about_privacy), getString(R.string.maya_about_privacy_sub), true,
                        v -> MayaYouUi.open(this, MayaPrivacyActivity.class));
            case UPDATES:
                return MayaLook.listRow(this, s, "refresh", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_about_updates), updatesSentence(), true,
                        v -> Updates.showSheet(this));
            case BACKUP:
                return MayaLook.listRow(this, s, "file", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_about_backup), getString(R.string.maya_about_backup_sub), true,
                        v -> confirmBackup());
            case RESTORE:
                return MayaLook.listRow(this, s, "file", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_about_restore), "", true,
                        v -> startActivity(new Intent(this, BackupActivity.class).putExtra("pick", true)));
            case LICENCES:
            default:
                return MayaLook.listRow(this, s, "info", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_about_licences), getString(R.string.maya_about_licences_sub), true,
                        v -> showLicences());
        }
    }

    private String updatesSentence() {
        switch (updates) {
            case CHECKING: return getString(R.string.maya_about_updates_checking);
            case UP_TO_DATE: return getString(R.string.maya_about_updates_up_to_date);
            case AVAILABLE: return getString(R.string.maya_about_updates_available, availableVersion);
            case FAILED: return getString(R.string.maya_about_updates_failed);
            case UNKNOWN: return getString(R.string.maya_about_updates_unknown);
            default: return "";
        }
    }

    private void openHelp() {
        if (!MayaYouUi.openUrl(this, SetupActivity.GUIDE_URL)) {
            feedback = getString(R.string.maya_about_help_failed);
            render();
        }
    }

    private void confirmBackup() {
        // The Continue button starts a backup: the whole dialog window is protected, buttons included,
        // because Ui.protect on the content alone would not cover them.
        MayaLook.Style s = MayaLook.style(this);
        AlertDialog d = MayaDialog.builder(this, s)
                .setTitle(R.string.maya_about_backup_title)
                .setMessage(getString(R.string.maya_about_backup_what) + "\n\n"
                        + getString(R.string.maya_about_backup_warning))
                .setPositiveButton(R.string.maya_about_backup_continue,
                        (dlg, w) -> MayaYouUi.open(this, BackupActivity.class))
                .setNegativeButton(R.string.maya_about_cancel, null)
                .create();
        MayaDialog.show(d, s);
        Ui.protect(d.getWindow().getDecorView());
    }

    private void showLicences() {
        final int token = generation;
        new Thread(() -> {
            final String text = MayaYouUi.licencesText(getApplicationContext());
            runOnUiThread(() -> {
                if (!started || token != generation || isFinishing() || isDestroyed()) return;
                MayaLook.Style s = MayaLook.style(this);
                TextView tv = MayaLook.text(this, s, text, 16f, 400, s.p.ink);
                tv.setTextIsSelectable(true);
                tv.setLineSpacing(0f, 1.2f);
                int pad = MayaLook.dp(this, 16);
                tv.setPadding(pad, pad, pad, pad);
                ScrollView sv = new ScrollView(this);
                sv.setBackgroundColor(s.p.card);
                sv.addView(tv);
                AlertDialog d = MayaDialog.builder(this, s)
                        .setTitle(R.string.maya_about_licences_title)
                        .setView(sv)
                        .setPositiveButton(R.string.maya_done, null)
                        .create();
                MayaDialog.show(d, s);
            });
        }, "maya-licences").start();
    }
}
