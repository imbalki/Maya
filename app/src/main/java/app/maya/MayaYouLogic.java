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

    enum SavedState { CHECKING, UNKNOWN, NONE, ONE, MANY }

    /**
     * The You screen's slow-read state: saved choices and the automatic count. onStart() clears both values and
     * sets both checking flags true before the screen renders, so a return to the screen never shows old values as
     * current (N4 second review, finding 5); finished() stores the worker's result.
     */
    static final class YouSnapshot {
        Integer savedPeople;
        boolean savedChecking = true;
        Integer automaticOn;
        boolean automaticChecking = true;

        void onStart() {
            savedPeople = null;
            savedChecking = true;
            automaticOn = null;
            automaticChecking = true;
        }

        void finished(Integer people, Integer count) {
            savedPeople = people;
            savedChecking = false;
            automaticOn = count;
            automaticChecking = false;
        }
    }

    /** The saved choices row: checking while the rules file is being read, unknown when it could not be read. */
    static SavedState savedChoices(boolean checking, Integer people) {
        if (checking) return SavedState.CHECKING;
        if (people == null) return SavedState.UNKNOWN;
        if (people <= 0) return SavedState.NONE;
        return people == 1 ? SavedState.ONE : SavedState.MANY;
    }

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

    enum ExtraSummary { AUTOMATIC_TASKS, BUBBLE, NONE, UNKNOWN, CHECKING }

    /**
     * What the You row's second line lists: the extra features that are on. Look is not an on/off feature (it is a
     * look mode), so it is never in the summary. checking: the automatic count is still being read; unknown when the
     * count could not be read.
     */
    static List<ExtraSummary> extrasSummary(Integer automaticOn, Boolean bubbleOn, boolean checking) {
        if (checking) return Collections.singletonList(ExtraSummary.CHECKING);
        if (automaticOn == null || bubbleOn == null) {
            return Collections.singletonList(ExtraSummary.UNKNOWN);
        }
        List<ExtraSummary> out = new ArrayList<>();
        if (automaticOn > 0) out.add(ExtraSummary.AUTOMATIC_TASKS);
        if (bubbleOn) out.add(ExtraSummary.BUBBLE);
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

    enum CountState { CHECKING, UNKNOWN, OFF, ON }

    /** A counted row (for example Automatic tasks): checking while the count is being read, unknown when it could not be. */
    static CountState countState(boolean checking, Integer count) {
        if (checking) return CountState.CHECKING;
        if (count == null) return CountState.UNKNOWN;
        return count > 0 ? CountState.ON : CountState.OFF;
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

    enum WayOfWorking { AUTONOMOUS, AUTONOMOUS_ASKS_FIRST }

    /**
     * The way Maya works, from the real first-setup setting (Prefs.autonomousDefault): Autonomous runs on its own,
     * and when it was turned down, new apps start with asking first.
     */
    static WayOfWorking wayOfWorking(boolean autonomousDefault) {
        return autonomousDefault ? WayOfWorking.AUTONOMOUS : WayOfWorking.AUTONOMOUS_ASKS_FIRST;
    }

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

    /** One How Maya works card: plain text, with its state in the title, and Voice guided disabled. */
    static final class ModeCard {
        final Mode mode;
        final boolean inUse;
        final boolean available;

        ModeCard(Mode mode, boolean inUse, boolean available) {
            this.mode = mode;
            this.inUse = inUse;
            this.available = available;
        }
    }

    /** The two cards in the approved order. Autonomous is in use; Voice guided is not available until it works. */
    static List<ModeCard> modeCards(boolean voiceGuidedWorks) {
        return Collections.unmodifiableList(Arrays.asList(
                new ModeCard(Mode.AUTONOMOUS, true, true),
                new ModeCard(Mode.VOICE_GUIDED, false, modeSelectable(Mode.VOICE_GUIDED, voiceGuidedWorks))));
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

    // ------------------------------------------------------------------ Who gets what: the AI in use

    enum AiUse { SERVICE, AGENT, FREE_OPENCODE, ON_PHONE, OWN_NETWORK, UNKNOWN }

    /** Where a saved service's model runs, as the app can see it from the service's address (Providers). */
    enum AiPlace { ON_PHONE, OWN_NETWORK, COMPANY }

    static final class AiInUse {
        final AiUse use;
        /** The service's, agent's or model's name ("" unless SERVICE, AGENT, ON_PHONE or OWN_NETWORK). */
        final String name;

        AiInUse(AiUse use, String name) {
            this.use = use == null ? AiUse.UNKNOWN : use;
            this.name = name == null ? "" : name.trim();
        }
    }

    /**
     * What a new chat uses, by name (SERVICE for a saved service like OpenRouter, AGENT for the agent itself,
     * FREE_OPENCODE for OpenCode's free models only when that is what is set up, ON_PHONE for a model that runs on
     * this phone, OWN_NETWORK for one on the person's own network), or UNKNOWN so the note names nothing. The note
     * says nothing about a chat already on the way: every chat has its own choice (including Auto's), so only new
     * chats are described.
     *
     * ready: the default agent is installed and ready (null: not checked yet).
     * openCode: the default agent is OpenCode.
     * openRouterBlocked: OpenRouterSetup.refusalFor(...) says an OpenCode chat may not run now.
     * ownAccount: an OpenCode account or Go key is signed in.
     * modelEmpty: no default model is set for the agent.
     * freeModel: the agent's default model is one of OpenCode's free models.
     * serviceName: the saved service the default model comes from (null or blank: the agent's own).
     * place: where that service's model runs (Providers.of and the address).
     * agentName: how the app names the agent (Account.nameOf).
     */
    static AiInUse newChatAi(Boolean ready, boolean openCode, boolean openRouterBlocked, boolean ownAccount,
                             boolean modelEmpty, boolean freeModel, String serviceName, String agentName,
                             AiPlace place) {
        if (ready == null || !ready) return new AiInUse(AiUse.UNKNOWN, "");
        if (openCode && openRouterBlocked) return new AiInUse(AiUse.UNKNOWN, "");
        String service = serviceName == null ? "" : serviceName.trim();
        if (!service.isEmpty()) {
            if (place == AiPlace.ON_PHONE) return new AiInUse(AiUse.ON_PHONE, service);
            if (place == AiPlace.OWN_NETWORK) return new AiInUse(AiUse.OWN_NETWORK, service);
            return new AiInUse(AiUse.SERVICE, service);
        }
        if (openCode && !ownAccount && (modelEmpty || freeModel)) return new AiInUse(AiUse.FREE_OPENCODE, "");
        String agent = agentName == null ? "" : agentName.trim();
        if (agent.isEmpty()) return new AiInUse(AiUse.UNKNOWN, "");
        return new AiInUse(AiUse.AGENT, agent);
    }

    enum AiRulesNote { HAS_RULES, IF_YOU_MAKE_RULES }

    /** Notification messages reach the AI only while a rule is switched on. */
    static AiRulesNote rulesNote(boolean hasOnRules) {
        return hasOnRules ? AiRulesNote.HAS_RULES : AiRulesNote.IF_YOU_MAKE_RULES;
    }

    /**
     * Whether the live-voice sentence is shown: live voice can be used in any agent's chat when Codex is signed in
     * (the condition CodexLive.available itself uses), whatever the ordinary voice and speech settings say.
     */
    static boolean liveVoicePossible(boolean codexPlanSignedIn) {
        return codexPlanSignedIn;
    }

    /** The cloud services that read replies fall back to the phone's own voice when they fail (Voice.speak does). */
    static boolean speakFallsBack(SpeechService speak) {
        return speak == SpeechService.CHATGPT || speak == SpeechService.ELEVENLABS;
    }

    /** The Auto sentence is shown only when at least one free route is ready to be picked. */
    static boolean autoNoteApplies(boolean anyRouteReady) {
        return anyRouteReady;
    }

    // ------------------------------------------------------------------ Who gets what: your speech service

    enum SpeechService { PHONE, ON_PHONE_MODEL, CLAUDE, CHATGPT, ELEVENLABS, UNKNOWN }

    /**
     * Who hears your voice when you talk to Maya, from Prefs.voiceEngine.
     * claudeLangSupported / parakeetLangSupported: the chosen language is one that engine hears; when it is not,
     * Voice.listen uses the phone's own recognizer. An unrecognised service is UNKNOWN, never the phone's.
     */
    static SpeechService listenService(String voiceEngine, boolean claudeLangSupported, boolean parakeetLangSupported) {
        if (voiceEngine == null) return SpeechService.UNKNOWN;
        String e = voiceEngine.trim();
        if ("phone".equals(e)) return SpeechService.PHONE;
        if ("parakeet".equals(e)) return parakeetLangSupported ? SpeechService.ON_PHONE_MODEL : SpeechService.PHONE;
        if ("claude".equals(e)) return claudeLangSupported ? SpeechService.CLAUDE : SpeechService.PHONE;
        if ("chatgpt".equals(e)) return SpeechService.CHATGPT;
        return SpeechService.UNKNOWN;
    }

    /**
     * Who reads Maya's replies aloud, from Prefs.speechEngine. When ChatGPT or ElevenLabs is not signed in,
     * Voice.speak reads the reply in the phone's own voice instead. An unrecognised service is UNKNOWN, never the phone's.
     */
    static SpeechService speakService(String speechEngine, boolean chatgptSignedIn, boolean elevenlabsSignedIn) {
        if (speechEngine == null) return SpeechService.UNKNOWN;
        String e = speechEngine.trim();
        if ("phone".equals(e)) return SpeechService.PHONE;
        if ("chatgpt".equals(e)) return chatgptSignedIn ? SpeechService.CHATGPT : SpeechService.PHONE;
        if ("elevenlabs".equals(e)) return elevenlabsSignedIn ? SpeechService.ELEVENLABS : SpeechService.PHONE;
        return SpeechService.UNKNOWN;
    }

    enum SpeechNote { SAME, DIFFER }

    /** Listening and speaking may differ, so the note has a one-service and a two-service sentence. */
    static SpeechNote speechNote(SpeechService listen, SpeechService speak) {
        SpeechService l = listen == null ? SpeechService.UNKNOWN : listen;
        SpeechService s = speak == null ? SpeechService.UNKNOWN : speak;
        return l == s ? SpeechNote.SAME : SpeechNote.DIFFER;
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
