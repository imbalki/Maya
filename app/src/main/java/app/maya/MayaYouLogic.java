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
        /** Open items from Maya's check (same helper as the check screen); null until read or if unknown. */
        Integer checkFixes;

        void onStart() {
            savedPeople = null;
            savedChecking = true;
            automaticOn = null;
            automaticChecking = true;
            checkFixes = null;
        }

        void finished(Integer people, Integer count) {
            finished(people, count, null);
        }

        void finished(Integer people, Integer count, Integer fixes) {
            savedPeople = people;
            savedChecking = false;
            automaticOn = count;
            automaticChecking = false;
            checkFixes = fixes;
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

    enum YouRow { CHECK, BRAIN, HOW, VOICE, SAVED, EXTRAS, SHOW_HOW, ABOUT, ADVANCED, ADVANCED_TOOLS }

    /** Rows whose screen exists; a row with no working screen is left out. */
    static List<YouRow> youRows(boolean brain, boolean how, boolean voice, boolean saved,
                                boolean extras, boolean showHow, boolean about) {
        return youRows(brain, how, voice, saved, extras, showHow, about, false);
    }

    /**
     * advancedTools: the Advanced hub (N11) is shown only while the Advanced switch is on, so everyday
     * You stays simple until the person asks for developer tools.
     */
    static List<YouRow> youRows(boolean brain, boolean how, boolean voice, boolean saved,
                                boolean extras, boolean showHow, boolean about, boolean advancedTools) {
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
        if (advancedTools) rows.add(YouRow.ADVANCED_TOOLS);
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

    enum AiUse { SERVICE, AGENT, OPENCODE_ACCOUNT, FREE_OPENCODE, ON_PHONE, OWN_NETWORK, UNKNOWN }

    /** Where a saved service's model runs, as the app can see it from the service's address (Providers). */
    enum AiPlace { ON_PHONE, OWN_NETWORK, COMPANY, UNKNOWN }

    static final class AiInUse {
        final AiUse use;
        /** The service's, agent's or model's name ("" unless SERVICE, AGENT, OPENCODE_ACCOUNT, ON_PHONE or OWN_NETWORK). */
        final String name;
        /** For AGENT: the service that really receives the request, or "" when the app cannot know it. */
        final String receiver;
        /** For AGENT: the receiver passes the request on to the company running the model. */
        final boolean passesOn;

        AiInUse(AiUse use, String name) {
            this(use, name, "", false);
        }

        AiInUse(AiUse use, String name, String receiver, boolean passesOn) {
            this.use = use == null ? AiUse.UNKNOWN : use;
            this.name = name == null ? "" : name.trim();
            this.receiver = receiver == null ? "" : receiver.trim();
            this.passesOn = passesOn;
        }
    }

    /**
     * What a new chat uses, by name (SERVICE for a saved service like OpenRouter, AGENT for the agent itself, with
     * its real receiver when known, OPENCODE_ACCOUNT for a person's own OpenCode account or Go key, FREE_OPENCODE for
     * OpenCode's free models only when that is what is set up, ON_PHONE for a model that runs on this phone,
     * OWN_NETWORK for one on the person's own network), or UNKNOWN so the note names nothing. A saved service at a
     * place the app cannot establish is UNKNOWN too. AGENT with an empty receiver is an agent whose receiver the app
     * cannot know, so the screen says less. The note says nothing about a chat already on the way: every chat has its
     * own choice (including Auto's), so only new chats are described.
     *
     * ready: the default agent is installed and ready (null: not checked yet).
     * openCode: the default agent is OpenCode.
     * openRouterBlocked: OpenRouterSetup.refusalFor(...) says an OpenCode chat may not run now.
     * ownAccount: an OpenCode account or Go key is signed in, and the default model is empty or one OpenCode
     * itself runs (openCodeRunsModel).
     * modelEmpty: no default model is set for the agent.
     * freeModel: the agent's default model is one of OpenCode's free models.
     * serviceName: the saved service the default model comes from (null or blank: the agent's own).
     * place: where that service's model runs (MayaYouLogic.placeOfAddress and the address).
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
            if (place == AiPlace.COMPANY) return new AiInUse(AiUse.SERVICE, service);
            return new AiInUse(AiUse.UNKNOWN, "");
        }
        if (openCode && !ownAccount && (modelEmpty || freeModel)) return new AiInUse(AiUse.FREE_OPENCODE, "");
        String agent = agentName == null ? "" : agentName.trim();
        if (openCode && ownAccount) {
            // Own account or Go key: OpenCode runs the chat and passes the request to the model's company.
            return new AiInUse(AiUse.OPENCODE_ACCOUNT, agent.isEmpty() ? "OpenCode" : agent);
        }
        if (agent.isEmpty()) return new AiInUse(AiUse.UNKNOWN, "");
        String receiver = agentReceiver(agent);
        return new AiInUse(AiUse.AGENT, agent, receiver, agentPassesOn(agent));
    }

    /**
     * True for a model OpenCode itself runs (opencode/..., opencode-go/...). Any other id, such as anthropic/... or
     * ollama/..., belongs to a provider the person connected in OpenCode, and OpenCode sends to it directly.
     */
    static boolean openCodeRunsModel(String model) {
        String m = model == null ? "" : model.trim().toLowerCase(Locale.ROOT);
        return m.startsWith("opencode/") || m.startsWith("opencode-go/");
    }

    /**
     * The service that really receives an agent's own request, from each agent's run function in linux/maya-run
     * (saved services are handled before this, as SERVICE): Claude Code -> Anthropic, Codex -> OpenAI,
     * Antigravity -> Google, Grok -> xAI, Copilot -> GitHub Copilot (which passes on to the model's company),
     * Mistral Vibe -> Mistral, Muse Code -> Meta. Pi and Hermes have no receiver of their own here (Pi uses
     * providers connected in its screen; Hermes uses the plan or providers connected there), and OpenCode without
     * its own account uses whatever provider is connected there, so the app cannot know: "" and the screen says less.
     */
    private static String agentReceiver(String agentName) {
        switch (agentName) {
            case "Claude Code": return "Anthropic";
            case "Codex": return "OpenAI";
            case "Antigravity": return "Google";
            case "Grok": return "xAI";
            case "Copilot": return "GitHub Copilot";
            case "Mistral Vibe": return "Mistral";
            case "Muse Code": return "Meta";
            default: return "";
        }
    }

    /** GitHub Copilot is a service that passes requests on to the company running the chosen model. */
    private static boolean agentPassesOn(String agentName) {
        return "Copilot".equals(agentName);
    }

    /**
     * Where a saved service's model runs, from its addresses (p.anthropic and p.openai; the OpenAI-style address
     * is used when present, as Providers.host does). onPhoneProvider: the provider is OnPhone.ID.
     */
    static AiPlace placeOfAddress(String anthropicUrl, String openaiUrl, boolean onPhoneProvider) {
        if (onPhoneProvider) return AiPlace.ON_PHONE;
        String url = openaiUrl == null ? "" : openaiUrl.trim();
        if (url.isEmpty()) url = anthropicUrl == null ? "" : anthropicUrl.trim();
        if (url.isEmpty()) return AiPlace.UNKNOWN;
        return placeOfHost(hostOf(url));
    }

    /** One host spelling out the place: localhost/loopback is this phone, a local address own network, else company or unknown. */
    static AiPlace placeOfHost(String rawHost) {
        if (rawHost == null) return AiPlace.UNKNOWN;
        String h = rawHost.trim().toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]") && h.length() > 2) h = h.substring(1, h.length() - 1);
        int zone = h.indexOf('%'); // link-local zone id (fe80::1%eth0)
        if (zone >= 0) h = h.substring(0, zone);
        if (h.isEmpty()) return AiPlace.UNKNOWN;
        if (h.equals("localhost") || h.endsWith(".localhost")) return AiPlace.ON_PHONE;
        if (h.endsWith(".local")) return AiPlace.OWN_NETWORK;
        boolean hasColon = h.indexOf(':') >= 0;
        boolean looksV4 = h.matches("^[0-9.]+$");
        if (hasColon || looksV4) {
            byte[] addr = parseLiteral(h, hasColon);
            return addr == null ? AiPlace.UNKNOWN : classifyAddress(addr);
        }
        // a name without a dot (ollama, my-pc) is a computer on some private network, never known to be a company
        if (!h.matches("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")) {
            return AiPlace.UNKNOWN;
        }
        return AiPlace.COMPANY;
    }

    /** The host part of a URL or address, with IPv6 brackets and any port removed; "" if it has none. */
    private static String hostOf(String url) {
        String s = url.trim();
        int scheme = s.indexOf("://");
        int start = scheme >= 0 ? scheme + 3 : 0;
        int end = s.length();
        for (int i = start; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '/' || ch == '?' || ch == '#') {
                end = i;
                break;
            }
        }
        String authority = s.substring(start, end);
        int at = authority.lastIndexOf('@');
        if (at >= 0) authority = authority.substring(at + 1);
        if (authority.isEmpty()) return "";
        if (authority.charAt(0) == '[') {
            int close = authority.indexOf(']');
            if (close < 0) return "";
            String rest = authority.substring(close + 1);
            if (!rest.isEmpty() && !rest.startsWith(":")) return "";
            return authority.substring(1, close).toLowerCase(Locale.ROOT);
        }
        int first = authority.indexOf(':'), last = authority.lastIndexOf(':');
        if (first >= 0 && first == last) {
            String port = authority.substring(first + 1);
            if (port.isEmpty() || port.matches("\\d+")) authority = authority.substring(0, first);
        }
        String h = authority.toLowerCase(Locale.ROOT);
        while (h.endsWith(".") && h.length() > 1) h = h.substring(0, h.length() - 1);
        return h;
    }

    /** Parses an IPv4 or IPv6 literal; null when malformed. Never resolves a name. */
    private static byte[] parseLiteral(String h, boolean ipv6) {
        return ipv6 ? parseIpv6(h) : parseIpv4(h);
    }

    private static byte[] parseIpv4(String h) {
        if (!h.matches("^\\d{1,3}(\\.\\d{1,3}){3}$")) return null;
        String[] parts = h.split("\\.");
        byte[] out = new byte[4];
        for (int i = 0; i < 4; i++) {
            int n;
            try {
                n = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                return null;
            }
            if (n < 0 || n > 255) return null;
            out[i] = (byte) n;
        }
        return out;
    }

    /** Pure IPv6 literal parser (no DNS lookup), supporting "::" compression and an IPv4 tail. */
    private static byte[] parseIpv6(String s) {
        if (s == null || s.isEmpty() || s.indexOf(':') < 0) return null;
        if (!s.matches("^[0-9a-f:.]+$")) return null;
        String ip = s;
        int lastColon = ip.lastIndexOf(':');
        if (ip.indexOf('.', lastColon) >= 0) {
            String tail = ip.substring(lastColon + 1);
            byte[] v4 = parseIpv4(tail);
            if (v4 == null) return null;
            int hi = ((v4[0] & 0xff) << 8) | (v4[1] & 0xff);
            int lo = ((v4[2] & 0xff) << 8) | (v4[3] & 0xff);
            ip = ip.substring(0, lastColon) + ":" + Integer.toHexString(hi) + ":"
                    + Integer.toHexString(lo);
        }
        int dc = ip.indexOf("::");
        if (dc >= 0 && ip.indexOf("::", dc + 1) >= 0) return null;
        int[] groups = new int[8];
        int count = 0;
        if (dc < 0) {
            String[] parts = ip.split(":", -1);
            if (parts.length != 8) return null;
            for (String p : parts) {
                int g = hexGroup(p);
                if (g < 0) return null;
                groups[count++] = g;
            }
        } else {
            String left = ip.substring(0, dc);
            String right = ip.substring(dc + 2);
            int leftCount = 0;
            if (!left.isEmpty()) {
                for (String p : left.split(":", -1)) {
                    int g = hexGroup(p);
                    if (g < 0) return null;
                    if (leftCount >= 7) return null;
                    groups[leftCount++] = g;
                }
            }
            int rightCount = 0;
            if (!right.isEmpty()) {
                String[] parts = right.split(":", -1);
                rightCount = parts.length;
                if (leftCount + rightCount > 7) return null;
                int at = 8 - rightCount;
                for (String p : parts) {
                    int g = hexGroup(p);
                    if (g < 0) return null;
                    groups[at++] = g;
                }
            }
            count = 8;
        }
        if (count != 8) return null;
        byte[] out = new byte[16];
        for (int i = 0; i < 8; i++) {
            out[i * 2] = (byte) ((groups[i] >> 8) & 0xff);
            out[i * 2 + 1] = (byte) (groups[i] & 0xff);
        }
        return out;
    }

    /** One 1-4 digit hex IPv6 group, or -1 when empty, too long or not hex. */
    private static int hexGroup(String p) {
        if (p == null || p.isEmpty() || p.length() > 4) return -1;
        int v = 0;
        for (int i = 0; i < p.length(); i++) {
            char ch = p.charAt(i);
            int d;
            if (ch >= '0' && ch <= '9') d = ch - '0';
            else if (ch >= 'a' && ch <= 'f') d = ch - 'a' + 10;
            else return -1;
            v = (v << 4) | d;
        }
        return v;
    }

    private static AiPlace classifyAddress(byte[] a) {
        if (a.length == 4) {
            int b0 = a[0] & 0xff, b1 = a[1] & 0xff;
            if (b0 == 127) return AiPlace.ON_PHONE;
            if (b0 == 10 || (b0 == 172 && b1 >= 16 && b1 <= 31) || (b0 == 192 && b1 == 168)
                    || (b0 == 169 && b1 == 254) || (b0 == 100 && b1 >= 64 && b1 <= 127)) {
                return AiPlace.OWN_NETWORK;
            }
            return AiPlace.UNKNOWN;
        }
        if (a.length == 16) {
            boolean loopback = true;
            for (int i = 0; i < 15; i++) {
                if (a[i] != 0) {
                    loopback = false;
                    break;
                }
            }
            if (loopback && a[15] == 1) return AiPlace.ON_PHONE;
            int first = a[0] & 0xff, second = a[1] & 0xff;
            if ((first & 0xfe) == 0xfc) return AiPlace.OWN_NETWORK; // fc00::/7 unique local
            if (first == 0xfe && (second & 0xc0) == 0x80) return AiPlace.OWN_NETWORK; // fe80::/10 link local
            if (first == 0xfe && (second & 0xc0) == 0xc0) return AiPlace.OWN_NETWORK; // fec0::/10 site local
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                if (a[i] != 0) {
                    mapped = false;
                    break;
                }
            }
            if (mapped && (a[10] & 0xff) == 0xff && (a[11] & 0xff) == 0xff) {
                return classifyAddress(new byte[]{a[12], a[13], a[14], a[15]});
            }
            return AiPlace.UNKNOWN;
        }
        return AiPlace.UNKNOWN;
    }

    enum AiRulesNote { HAS_RULES, IF_YOU_MAKE_RULES }

    /** Notification messages reach the AI only while a rule is switched on. */
    static AiRulesNote rulesNote(boolean hasOnRules) {
        return hasOnRules ? AiRulesNote.HAS_RULES : AiRulesNote.IF_YOU_MAKE_RULES;
    }

    /**
     * Which live-voice sentence is shown: ChatGPT's when live voice goes through it (chosen, with Codex signed in: the
     * condition CodexLive itself uses), whatever the ordinary voice and speech settings say; else the phone's own.
     */
    static boolean liveVoiceUsesChatGpt(String liveVoice, boolean codexPlanSignedIn) {
        return LiveTurns.chatGpt(liveVoice, codexPlanSignedIn);
    }

    /** The cloud services that read replies fall back to the phone's own voice when they fail (Voice.speak does). */
    static boolean speakFallsBack(SpeechService speak) {
        return speak == SpeechService.CHATGPT || speak == SpeechService.ELEVENLABS || speak == SpeechService.GRACE;
    }

    /** The Auto sentence is shown only when at least one free route is ready to be picked. */
    static boolean autoNoteApplies(boolean anyRouteReady) {
        return anyRouteReady;
    }

    // ------------------------------------------------------------------ Who gets what: your speech service

    enum SpeechService { PHONE, ON_PHONE_MODEL, CLAUDE, CHATGPT, ELEVENLABS, NEEDS_SIGN_IN, NEEDS_DOWNLOAD, UNKNOWN, GRACE }

    /**
     * Preserved for callers that only know the engine and language: treats sign-in as done and the speech model as
     * downloaded, so existing language-fallback coverage stays intact. The privacy note passes the real checks.
     */
    static SpeechService listenService(String voiceEngine, boolean claudeLangSupported, boolean parakeetLangSupported) {
        return listenService(voiceEngine, claudeLangSupported, parakeetLangSupported, true, true, true);
    }

    /**
     * Who hears your voice when you talk to Maya, from Prefs.voiceEngine and the real readiness checks Voice and
     * the dictation classes use.
     * claudeLangSupported / parakeetLangSupported: the chosen language is one that engine hears; when it is not,
     * Voice.listen uses the phone's own recognizer. claudeSignedIn / chatgptSignedIn: SetupState.planSignedIn for
     * "claude" / "codex" (the checks ClaudeDictation.listen and CodexDictation.listen make). parakeetDownloaded:
     * Parakeet.downloaded. When a chosen cloud engine is signed out or the speech model is not downloaded, listening
     * does not start and does not fall back to the phone: the state names no receiver. An unrecognised service is
     * UNKNOWN, never the phone's.
     */
    static SpeechService listenService(String voiceEngine, boolean claudeLangSupported, boolean parakeetLangSupported,
                                       boolean claudeSignedIn, boolean chatgptSignedIn, boolean parakeetDownloaded) {
        if (voiceEngine == null) return SpeechService.UNKNOWN;
        String e = voiceEngine.trim();
        if ("phone".equals(e)) return SpeechService.PHONE;
        if ("parakeet".equals(e)) {
            if (!parakeetLangSupported) return SpeechService.PHONE;
            return parakeetDownloaded ? SpeechService.ON_PHONE_MODEL : SpeechService.NEEDS_DOWNLOAD;
        }
        if ("claude".equals(e)) {
            if (!claudeLangSupported) return SpeechService.PHONE;
            return claudeSignedIn ? SpeechService.CLAUDE : SpeechService.NEEDS_SIGN_IN;
        }
        if ("chatgpt".equals(e)) return chatgptSignedIn ? SpeechService.CHATGPT : SpeechService.NEEDS_SIGN_IN;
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
        if ("grace".equals(e)) return SpeechService.GRACE;
        if ("chatgpt".equals(e)) return chatgptSignedIn ? SpeechService.CHATGPT : SpeechService.PHONE;
        if ("elevenlabs".equals(e)) return elevenlabsSignedIn ? SpeechService.ELEVENLABS : SpeechService.PHONE;
        return SpeechService.UNKNOWN;
    }

    enum SpeechNote { SAME, DIFFER, LISTEN_NOT_READY }

    /** Listening and speaking may differ, so the note has a one-service, two-service and not-ready sentence. */
    static SpeechNote speechNote(SpeechService listen, SpeechService speak) {
        SpeechService l = listen == null ? SpeechService.UNKNOWN : listen;
        SpeechService s = speak == null ? SpeechService.UNKNOWN : speak;
        if (l == SpeechService.NEEDS_SIGN_IN || l == SpeechService.NEEDS_DOWNLOAD) return SpeechNote.LISTEN_NOT_READY;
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
