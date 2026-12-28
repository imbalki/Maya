package app.maya;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Maya's You screen (N4, {@code You} from the approved designs): the simple settings front page.
 * Every row shows the app's real state from MayaChats, Prefs, MayaSettings and the saved contact rules.
 * Rows whose screen is not built open the existing Buddy screen that works for them.
 * The slow reads (saved choices, the automatic counts) happen once per onStart on a worker with a
 * generation guard, and the rows say they are checking until then (review finding 9).
 */
public class MayaYouActivity extends Activity {
    private int scrollY = 0;
    private boolean started = false;
    private int generation = 0;
    /** Saved choices and the automatic count; reset to checking on every onStart (N4 second review, finding 5). */
    private final MayaYouLogic.YouSnapshot youState = new MayaYouLogic.YouSnapshot();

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
        youState.onStart();
        render();
        startSnapshot(generation);
    }

    @Override
    protected void onStop() {
        started = false;
        generation++;
        super.onStop();
    }

    /** Saved choices and the automatic count, read off the main thread once per onStart (review finding 9). */
    private void startSnapshot(final int token) {
        final List<Sessions.Session> snapshot = MayaYouUi.sessionSnapshot(this);
        new Thread(() -> {
            Integer people = null;
            try {
                people = MayaYouLogic.alwaysOkPeople(Tools.contactRules(getApplicationContext()).all());
            } catch (Exception ignored) {
            }
            Integer count = MayaYouUi.automaticOnCount(getApplicationContext(), snapshot);
            Integer fixes = null;
            try {
                MayaSavedHealthLogic.Health health = MayaCheckActivity.readHealth(getApplicationContext());
                fixes = MayaSavedHealthLogic.problemCount(
                        MayaSavedHealthLogic.screen(health.accessibility), health);
            } catch (Throwable ignored) {
            }
            final Integer peopleFinal = people, countFinal = count, fixesFinal = fixes;
            runOnUiThread(() -> {
                if (!started || token != generation || isFinishing() || isDestroyed()) return;
                youState.finished(peopleFinal, countFinal, fixesFinal);
                render();
            });
        }, "maya-you-snapshot").start();
    }

    private void render() {
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 22), padH, MayaLook.dp(this, 14));
        content.addView(MayaLook.heading(this, s, getString(R.string.maya_you_title), 30f));

        // Top status card: Maya is ready only when the live check says the service and an agent are ready.
        MayaChats.Status status = MayaChats.status(this);
        MayaYouLogic.Ready ready = status == null ? MayaYouLogic.Ready.UNKNOWN
                : MayaYouLogic.readyState(true, status.serviceOn, status.agentReady);
        String readyTitle = getString(ready == MayaYouLogic.Ready.READY ? R.string.maya_you_ready
                : ready == MayaYouLogic.Ready.NOT_READY ? R.string.maya_you_not_ready
                : R.string.maya_you_ready_unknown);
        int fixes = youState.checkFixes == null ? 0 : youState.checkFixes;
        String checkSub = fixes == 1 ? getString(R.string.maya_health_one_fix)
                : fixes > 1 ? getString(R.string.maya_health_things_to_fix, fixes)
                : getString(R.string.maya_you_check_sub);
        View checkRow = MayaLook.listRow(this, s, "shield", s.p.goldBg, s.p.ink, readyTitle,
                checkSub, true, v -> MayaYouUi.open(this, MayaCheckActivity.class));
        content.addView(MayaLook.listCard(this, s, checkRow));

        LinearLayout card = MayaLook.listCard(this, s);
        List<MayaYouLogic.YouRow> rows = MayaYouLogic.youRows(true, true, true, true, true, true, true,
                MayaSettings.advanced(this));
        boolean first = true;
        for (MayaYouLogic.YouRow row : rows) {
            if (row == MayaYouLogic.YouRow.CHECK) continue;
            if (!first) card.addView(MayaLook.divider(this, s));
            first = false;
            card.addView(youRow(s, row));
        }
        content.addView(card);

        View allSettingsRow = MayaLook.listRow(this, s, "list", s.p.blueBg, s.p.blue,
                getString(R.string.maya_you_all_settings),
                getString(R.string.maya_you_all_settings_sub), true,
                v -> MayaYouUi.open(this, SetupActivity.class));
        allSettingsRow.setContentDescription(getString(R.string.maya_you_all_settings_desc));
        content.addView(MayaLook.listCard(this, s, allSettingsRow));

        View tabBar = MayaLook.tabBar(this, s, MayaLook.TAB_YOU, this::onTab);
        View root = MayaLook.screen(this, s, content, tabBar);
        setContentView(root);
        MayaYouUi.restoreScroll(root, scrollY);
    }

    private View youRow(MayaLook.Style s, MayaYouLogic.YouRow row) {
        switch (row) {
            case BRAIN: {
                MayaYouLogic.BrainState brain = brainState();
                String sub = brain.kind == MayaYouLogic.Brain.FREE_AI ? getString(R.string.maya_you_brain_free)
                        : brain.kind == MayaYouLogic.Brain.NOT_SET_UP ? getString(R.string.maya_you_brain_not_set_up)
                        : brain.kind == MayaYouLogic.Brain.MODEL ? brain.detail
                        : getString(R.string.maya_you_brain_unknown);
                return MayaLook.listRow(this, s, "spark", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_you_brain), sub, true,
                        v -> MayaYouUi.open(this, MayaBrainActivity.class));
            }
            case HOW: {
                boolean asksFirst = MayaYouLogic.wayOfWorking(Prefs.autonomousDefault(this))
                        == MayaYouLogic.WayOfWorking.AUTONOMOUS_ASKS_FIRST;
                return MayaLook.listRow(this, s, "route", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_you_how), getString(asksFirst
                                ? R.string.maya_how_asks_first : R.string.maya_you_how_sub), true,
                        v -> MayaYouUi.open(this, MayaHowWorkActivity.class));
            }
            case VOICE: {
                String summary = MayaYouLogic.languageSummary(Prefs.voiceLangs(this));
                String sub = summary == null ? getString(R.string.maya_you_voice_unknown)
                        : summary.isEmpty() ? getString(R.string.maya_you_voice_none) : summary;
                return MayaLook.listRow(this, s, "mic", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_you_voice), sub, true,
                        v -> MayaYouUi.openSetupPage(this, "voice"));
            }
            case SAVED: {
                return MayaLook.listRow(this, s, "shield", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_you_saved), savedSentence(), true,
                        v -> MayaYouUi.open(this, MayaSavedActivity.class));
            }
            case EXTRAS: {
                List<MayaYouLogic.ExtraSummary> parts = MayaYouLogic.extrasSummary(
                        youState.automaticOn, Prefs.bubbleEnabled(this), youState.automaticChecking);
                return MayaLook.listRow(this, s, "grid", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_you_extras), extrasSummaryText(parts), true,
                        v -> MayaYouUi.open(this, MayaExtrasActivity.class));
            }
            case SHOW_HOW:
                return MayaLook.listRow(this, s, "eye", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_you_show_how), "", true, v -> openGuide());
            case ABOUT:
                return MayaLook.listRow(this, s, "info", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_you_about), "", true,
                        v -> MayaYouUi.open(this, MayaAboutActivity.class));
            case ADVANCED: {
                boolean on = MayaSettings.advanced(this);
                return MayaLook.switchRow(this, s, getString(R.string.maya_you_advanced),
                        getString(R.string.maya_you_advanced_sub), on, checked -> {
                            MayaSettings.setAdvanced(this, checked);
                            render();
                        });
            }
            case ADVANCED_TOOLS:
                return MayaLook.listRow(this, s, "term", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_adv_open_row),
                        getString(R.string.maya_adv_open_sub), true,
                        v -> MayaYouUi.open(this, MayaAdvancedActivity.class));
            default:
                return new View(this);
        }
    }

    private String savedSentence() {
        switch (MayaYouLogic.savedChoices(youState.savedChecking, youState.savedPeople)) {
            case CHECKING: return getString(R.string.maya_you_saved_checking);
            case UNKNOWN: return getString(R.string.maya_you_saved_unknown);
            case NONE: return getString(R.string.maya_you_saved_none);
            case ONE: return getString(R.string.maya_you_saved_one);
            default: return getString(R.string.maya_you_saved_many, youState.savedPeople);
        }
    }

    private MayaYouLogic.BrainState brainState() {
        String backend = Prefs.backend(this);
        boolean openCode = "opencode".equals(backend);
        boolean installed = SetupState.signedIn(this, backend);
        String effective = Models.agentDefault(backend);
        boolean blocked = OpenRouterSetup.on(this) && OpenRouterSetup.refusalFor(true, backend, effective);
        boolean ownAccount = openCode && (Prefs.opencodeAccount(this) || Prefs.opencodeGo(this));
        boolean modelEmpty = effective == null || effective.trim().isEmpty();
        boolean freeModel = !modelEmpty && Models.freeZen(effective);
        String label;
        if (modelEmpty) label = openCode ? getString(R.string.models_default) : Account.nameOf(backend);
        else label = Models.label(backend, effective);
        return MayaYouLogic.brain(installed, openCode, blocked, ownAccount, modelEmpty, freeModel, label);
    }

    private String extrasSummaryText(List<MayaYouLogic.ExtraSummary> parts) {
        if (parts.size() == 1 && parts.get(0) == MayaYouLogic.ExtraSummary.CHECKING) {
            return getString(R.string.maya_you_extras_checking);
        }
        if (parts.size() == 1 && parts.get(0) == MayaYouLogic.ExtraSummary.UNKNOWN) {
            return getString(R.string.maya_you_extras_unknown);
        }
        if (parts.size() == 1 && parts.get(0) == MayaYouLogic.ExtraSummary.NONE) {
            return getString(R.string.maya_you_extras_none);
        }
        List<String> labels = new ArrayList<>();
        for (MayaYouLogic.ExtraSummary part : parts) {
            if (part == MayaYouLogic.ExtraSummary.AUTOMATIC_TASKS) labels.add(getString(R.string.maya_you_extras_auto));
            else if (part == MayaYouLogic.ExtraSummary.BUBBLE) labels.add(getString(R.string.maya_you_extras_bubble));
        }
        StringBuilder b = new StringBuilder();
        for (String label : labels) {
            if (b.length() > 0) b.append(", ");
            b.append(label);
        }
        return b.toString();
    }

    private void openGuide() {
        startActivity(new Intent(this, OnboardingActivity.class).putExtra("again", true));
    }

    private void onTab(String tab) {
        if (MayaLook.TAB_HOME.equals(tab)) {
            Intent i = new Intent(this, MayaHomeActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(i);
            overridePendingTransition(0, 0);
            finish();
        } else if (MayaLook.TAB_ACTIVITY.equals(tab)) {
            startActivity(new Intent(this, MayaActivityActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            overridePendingTransition(0, 0);
            finish();
        }
    }
}
