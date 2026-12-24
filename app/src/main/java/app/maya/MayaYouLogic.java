package app.maya;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure-Java state, counts and row choices for the You and help screens (N4): You, How Maya works,
 * Extra features, About and help, Report a problem and Who gets what.
 *
 * <p>No Android imports, so the JVM tests cover every sentence choice, count and row list, unknown
 * states included. The screens map each choice to English text in {@code strings_maya_you.xml}.
 */
final class MayaYouLogic {
    private MayaYouLogic() {
    }

    // ------------------------------------------------------------------ You: readiness card

    enum Ready { READY, NOT_READY, UNKNOWN }

    /** checked false means the screen could not read Maya's status at all. */
    static Ready readyState(boolean checked, boolean serviceOn, boolean agentReady) {
        if (!checked) return Ready.UNKNOWN;
        return serviceOn && agentReady ? Ready.READY : Ready.NOT_READY;
    }

    // ------------------------------------------------------------------ You: Maya's brain

    enum Brain { FREE_AI, MODEL, NOT_SET_UP, UNKNOWN }

    static final class BrainState {
        final Brain kind;
        final String detail;

        BrainState(Brain kind, String detail) {
            this.kind = kind == null ? Brain.UNKNOWN : kind;
            this.detail = detail == null ? "" : detail.trim();
        }
    }

    /**
     * installed: the default agent is installed and ready (null: not checked yet).
     * openCode: the default agent is OpenCode.
     * openRouterBlocked: OpenRouterSetup.refusalFor(...) says an OpenCode chat may not run.
     * ownAccount: an OpenCode account or Go key is signed in.
     * modelEmpty: no model is set for the agent's default.
     * freeModel: the chosen model is one of OpenCode's free models.
     * modelLabel: how the app names the model or agent, for MODEL.
     */
    static BrainState brain(Boolean installed, boolean openCode, boolean openRouterBlocked,
                            boolean ownAccount, boolean modelEmpty, boolean freeModel, String modelLabel) {
        if (installed == null) return new BrainState(Brain.UNKNOWN, "");
        if (!installed) return new BrainState(Brain.NOT_SET_UP, "");
        if (openCode && openRouterBlocked) return new BrainState(Brain.NOT_SET_UP, "");
        if (openCode && !ownAccount && (modelEmpty || freeModel)) return new BrainState(Brain.FREE_AI, "");
        String label = modelLabel == null ? "" : modelLabel.trim();
        if (label.isEmpty()) return new BrainState(Brain.UNKNOWN, "");
        return new BrainState(Brain.MODEL, label);
    }

    // ------------------------------------------------------------------ You: voice and language

    /** "en-IN,hi-IN" → "English, Hindi"; null means unknown, "" means none set. */
    static String languageSummary(String csv) {
        if (csv == null) return null;
        List<String> labels = new ArrayList<>();
        for (String raw : csv.split(",")) {
            String tag = raw.trim();
            if (tag.isEmpty()) continue;
            String label = languageLabel(tag);
            if (!label.isEmpty() && !labels.contains(label)) labels.add(label);
        }
        return join(labels, ", ");
    }

    static String languageLabel(String tag) {
        if (tag == null || tag.trim().isEmpty()) return "";
        String t = tag.trim();
        Locale locale = Locale.forLanguageTag(t);
        String name = locale.getDisplayLanguage(Locale.ENGLISH);
        if (name == null || name.trim().isEmpty() || name.equalsIgnoreCase(locale.getLanguage())) return t;
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    // ------------------------------------------------------------------ You: saved choices

    /** Distinct contacts with an Always answer; null when the saved choices could not be read. */
    static Integer alwaysOkPeople(List<SendRules.Store.Rule> rules) {
        if (rules == null) return null;
        Set<String> keys = new HashSet<>();
        for (SendRules.Store.Rule r : rules) {
            if (r != null && r.choice == SendRules.Choice.ALWAYS) keys.add(r.key == null ? "" : r.key);
        }
        return keys.size();
    }

    // ------------------------------------------------------------------ You: extra features summary

    enum ExtraSummary { AUTOMATIC_TASKS, BUBBLE, LOOK, NONE, UNKNOWN }

    /** What the You row's second line lists: the extra features that are on. */
    static List<ExtraSummary> extrasSummary(Integer automaticOn, Boolean bubbleOn, Boolean lookKnown) {
        if (automaticOn == null || bubbleOn == null || lookKnown == null) {
            return Collections.singletonList(ExtraSummary.UNKNOWN);
        }
        List<ExtraSummary> out = new ArrayList<>();
        if (automaticOn > 0) out.add(ExtraSummary.AUTOMATIC_TASKS);
        if (bubbleOn) out.add(ExtraSummary.BUBBLE);
        if (lookKnown) out.add(ExtraSummary.LOOK);
        if (out.isEmpty()) out.add(ExtraSummary.NONE);
        return out;
    }

    // ------------------------------------------------------------------ You: rows

    enum YouRow { CHECK, BRAIN, HOW, VOICE, SAVED, EXTRAS, SHOW_HOW, ABOUT, ADVANCED }

    /** Rows whose screen exists; a row with no working screen is left out. */
    static List<YouRow> youRows(boolean brain, boolean how, boolean voice, boolean saved,
                                boolean extras, boolean showHow, boolean about) {
        List<YouRow> rows = new ArrayList<>();
        rows.add(YouRow.CHECK);
        if (brain) rows.add(YouRow.BRAIN);
        if (how) rows.add(YouRow.HOW);
        if (voice) rows.add(YouRow.VOICE);
        if (saved) rows.add(YouRow.SAVED);
        if (extras) rows.add(YouRow.EXTRAS);
        if (showHow) rows.add(YouRow.SHOW_HOW);
        if (about) rows.add(YouRow.ABOUT);
        rows.add(YouRow.ADVANCED);
        return rows;
    }

    // ------------------------------------------------------------------ Extra features

    enum ExtraRow { AUTOMATIC_TASKS, BUBBLE, SHORTCUTS, HOME_STYLE, LOOK }

    static final class ExtraScreens {
        final boolean automatic, bubble, shortcuts, homeStyle, look;

        ExtraScreens(boolean automatic, boolean bubble, boolean shortcuts, boolean homeStyle, boolean look) {
            this.automatic = automatic;
            this.bubble = bubble;
            this.shortcuts = shortcuts;
            this.homeStyle = homeStyle;
            this.look = look;
        }
    }

    /**
     * This build: Automatic tasks (Buddy's Background and automation page), Bubble and Look exist.
     * Phone shortcuts and Home style have no working screen yet, so their rows stay out.
     */
    static final ExtraScreens EXTRA_SCREENS = new ExtraScreens(true, true, false, false, true);

    static List<ExtraRow> extraRows(ExtraScreens screens) {
        List<ExtraRow> rows = new ArrayList<>();
        if (screens == null) return rows;
        if (screens.automatic) rows.add(ExtraRow.AUTOMATIC_TASKS);
        if (screens.bubble) rows.add(ExtraRow.BUBBLE);
        if (screens.shortcuts) rows.add(ExtraRow.SHORTCUTS);
        if (screens.homeStyle) rows.add(ExtraRow.HOME_STYLE);
        if (screens.look) rows.add(ExtraRow.LOOK);
        return rows;
    }

    /** Automatic tasks that are on: enabled notification rules, active schedules and saved routines. null: unknown. */
    static Integer automaticOn(Integer rulesOn, Integer plansOn, Integer routines) {
        if (rulesOn == null || plansOn == null || routines == null) return null;
        return Math.max(0, rulesOn) + Math.max(0, plansOn) + Math.max(0, routines);
    }

    enum Toggle { ON, OFF, UNKNOWN }

    static Toggle toggle(Boolean on) {
        if (on == null) return Toggle.UNKNOWN;
        return on ? Toggle.ON : Toggle.OFF;
    }

    enum LookMode { FOLLOW_PHONE, LIGHT, DARK, UNKNOWN }

    static LookMode lookMode(String savedMode) {
        if (MayaSettings.MODE_PHONE.equals(savedMode)) return LookMode.FOLLOW_PHONE;
        if (MayaSettings.MODE_LIGHT.equals(savedMode)) return LookMode.LIGHT;
        if (MayaSettings.MODE_DARK.equals(savedMode)) return LookMode.DARK;
        return LookMode.UNKNOWN;
    }

    // ------------------------------------------------------------------ About and help

    enum AboutRow { HELP, CHECK, REPORT, PRIVACY, UPDATES, BACKUP, RESTORE, LICENCES }

    static List<AboutRow> aboutRows(boolean updatesSupported) {
        List<AboutRow> rows = new ArrayList<>(Arrays.asList(AboutRow.HELP, AboutRow.CHECK,
                AboutRow.REPORT, AboutRow.PRIVACY));
        if (updatesSupported) rows.add(AboutRow.UPDATES);
        rows.add(AboutRow.BACKUP);
        rows.add(AboutRow.RESTORE);
        rows.add(AboutRow.LICENCES);
        return rows;
    }

    enum Updates { NOT_SUPPORTED, CHECKING, UP_TO_DATE, AVAILABLE, FAILED, UNKNOWN }

    /**
     * The Updates row's state. checking: a check is running now. newer: what the last check said (null: none yet).
     * failed: the last check could not reach GitHub. Never UP_TO_DATE without a check that said so.
     */
    static Updates updatesState(boolean supported, boolean checking, Boolean newer, boolean failed) {
        if (!supported) return Updates.NOT_SUPPORTED;
        if (failed) return Updates.FAILED;
        if (checking) return Updates.CHECKING;
        if (newer == null) return Updates.UNKNOWN;
        return newer ? Updates.AVAILABLE : Updates.UP_TO_DATE;
    }

    // ------------------------------------------------------------------ How Maya works

    enum Mode { AUTONOMOUS, VOICE_GUIDED }

    enum Stop { NEW_CONTACTS, DELETING, PUBLIC_POSTS, PAYMENT }

    /**
     * Voice guided (E8) is not built on this branch, and there is no ways-of-working setting in Prefs or
     * MayaSettings yet. Autonomous is the only mode that does something, so the screen does not offer a dead choice.
     */
    static boolean voiceGuidedWorks() {
        return false;
    }

    /** A mode may be chosen only when it does something. */
    static boolean modeSelectable(Mode mode, boolean voiceGuidedWorks) {
        if (mode == null) return false;
        if (mode == Mode.AUTONOMOUS) return true;
        return mode == Mode.VOICE_GUIDED && voiceGuidedWorks;
    }

    /** The one fixed list, in the approved order. There is no "Fewer checks". */
    static List<Stop> alwaysStops() {
        return Collections.unmodifiableList(Arrays.asList(Stop.NEW_CONTACTS, Stop.DELETING,
                Stop.PUBLIC_POSTS, Stop.PAYMENT));
    }

    // ------------------------------------------------------------------ Report a problem

    enum ReportStatus { CHECKING, READY, FAILED, UNKNOWN }

    static ReportStatus reportStatus(boolean done, boolean failed, boolean reportNonEmpty) {
        if (failed) return ReportStatus.FAILED;
        if (!done) return ReportStatus.CHECKING;
        return reportNonEmpty ? ReportStatus.READY : ReportStatus.UNKNOWN;
    }

    /** While the support address is empty, only Copy is offered. */
    static boolean offerEmail(String supportEmail) {
        return supportEmail != null && !supportEmail.trim().isEmpty();
    }

    static boolean canCopy(String report) {
        return report != null && !report.trim().isEmpty();
    }

    // ------------------------------------------------------------------ Who gets what

    enum PrivacyRow { AI, SPEECH, DOWNLOADS, MAKERS, PHONE }

    static List<PrivacyRow> privacyRows() {
        return Collections.unmodifiableList(Arrays.asList(PrivacyRow.AI, PrivacyRow.SPEECH,
                PrivacyRow.DOWNLOADS, PrivacyRow.MAKERS, PrivacyRow.PHONE));
    }

    private static String join(List<String> items, String sep) {
        StringBuilder b = new StringBuilder();
        for (String s : items) {
            if (b.length() > 0) b.append(sep);
            b.append(s);
        }
        return b.toString();
    }
}
