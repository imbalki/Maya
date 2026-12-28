package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Pure JVM tests for piece N4: every state sentence choice, count and row list, unknown states included. */
public class MayaYouLogicTest {
    @Test
    public void readyStateChoices() {
        assertEquals(MayaYouLogic.Ready.UNKNOWN, MayaYouLogic.readyState(false, true, true));
        assertEquals(MayaYouLogic.Ready.NOT_READY, MayaYouLogic.readyState(true, false, true));
        assertEquals(MayaYouLogic.Ready.NOT_READY, MayaYouLogic.readyState(true, true, false));
        assertEquals(MayaYouLogic.Ready.READY, MayaYouLogic.readyState(true, true, true));
    }

    @Test
    public void brainStateChoices() {
        assertEquals(MayaYouLogic.Brain.UNKNOWN,
                MayaYouLogic.brain(null, true, false, false, true, false, "").kind);
        assertEquals(MayaYouLogic.Brain.NOT_SET_UP,
                MayaYouLogic.brain(false, true, false, false, true, false, "").kind);
        assertEquals(MayaYouLogic.Brain.NOT_SET_UP,
                MayaYouLogic.brain(true, true, true, false, true, false, "").kind);

        MayaYouLogic.BrainState free = MayaYouLogic.brain(true, true, false, false, true, false, "");
        assertEquals(MayaYouLogic.Brain.FREE_AI, free.kind);
        assertEquals("", free.detail);
        assertEquals(MayaYouLogic.Brain.FREE_AI,
                MayaYouLogic.brain(true, true, false, false, false, true, "Big Pickle").kind);

        MayaYouLogic.BrainState model = MayaYouLogic.brain(true, true, false, true, false, false,
                "DeepSeek V4.1 Flash");
        assertEquals(MayaYouLogic.Brain.MODEL, model.kind);
        assertEquals("DeepSeek V4.1 Flash", model.detail);
        assertEquals(MayaYouLogic.Brain.MODEL,
                MayaYouLogic.brain(true, false, false, false, true, false, "Claude Code").kind);
        assertEquals(MayaYouLogic.Brain.UNKNOWN,
                MayaYouLogic.brain(true, true, false, true, false, false, "  ").kind);
    }

    @Test
    public void languageSummaryChoices() {
        assertNull(MayaYouLogic.languageSummary(null));
        assertEquals("", MayaYouLogic.languageSummary(""));
        assertEquals("English, Hindi", MayaYouLogic.languageSummary("en-IN,hi-IN"));
        assertEquals("Tamil", MayaYouLogic.languageSummary("ta-IN"));
        assertEquals("English, Hindi", MayaYouLogic.languageSummary("en-US, hi-IN, en-IN"));
        assertEquals("xx-YY", MayaYouLogic.languageSummary("xx-YY"));
    }

    @Test
    public void extrasSummaryChoices() {
        // Corrected (N4 review finding 10): Look is not an on/off feature, so it is never in the summary, and
        // nothing on gives the NONE sentence (the old test repeated the hardcoded lookKnown=TRUE of production).
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.AUTOMATIC_TASKS,
                        MayaYouLogic.ExtraSummary.BUBBLE),
                MayaYouLogic.extrasSummary(2, true, false));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.NONE),
                MayaYouLogic.extrasSummary(0, false, false));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.AUTOMATIC_TASKS),
                MayaYouLogic.extrasSummary(1, false, false));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.BUBBLE),
                MayaYouLogic.extrasSummary(0, true, false));
        // Still being read: checking; read and failed: unknown.
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.CHECKING),
                MayaYouLogic.extrasSummary(null, true, true));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.UNKNOWN),
                MayaYouLogic.extrasSummary(null, true, false));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.UNKNOWN),
                MayaYouLogic.extrasSummary(1, null, false));
    }

    @Test
    public void youSnapshotResetsBothChecksOnEveryStart() throws Exception {
        // New (N4 second review, finding 5): returning to You never shows old saved choices or automatic counts
        // as current: onStart clears both values and puts both checking flags back to true before render.
        MayaYouLogic.YouSnapshot snap = new MayaYouLogic.YouSnapshot();
        assertEquals(MayaYouLogic.SavedState.CHECKING,
                MayaYouLogic.savedChoices(snap.savedChecking, snap.savedPeople));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.CHECKING),
                MayaYouLogic.extrasSummary(snap.automaticOn, true, snap.automaticChecking));
        snap.finished(3, 4);
        assertEquals(MayaYouLogic.SavedState.MANY,
                MayaYouLogic.savedChoices(snap.savedChecking, snap.savedPeople));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.AUTOMATIC_TASKS,
                        MayaYouLogic.ExtraSummary.BUBBLE),
                MayaYouLogic.extrasSummary(snap.automaticOn, true, snap.automaticChecking));
        snap.onStart();
        assertNull(snap.savedPeople);
        assertNull(snap.automaticOn);
        assertTrue(snap.savedChecking);
        assertTrue(snap.automaticChecking);
        assertEquals(MayaYouLogic.SavedState.CHECKING,
                MayaYouLogic.savedChoices(snap.savedChecking, snap.savedPeople));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.CHECKING),
                MayaYouLogic.extrasSummary(snap.automaticOn, true, snap.automaticChecking));
        // A read that fails after the reset still shows unknown, not an old value.
        snap.finished(null, null);
        assertEquals(MayaYouLogic.SavedState.UNKNOWN,
                MayaYouLogic.savedChoices(snap.savedChecking, snap.savedPeople));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraSummary.UNKNOWN),
                MayaYouLogic.extrasSummary(snap.automaticOn, true, snap.automaticChecking));
        // The You screen calls this reset before render on every onStart.
        File src = new File("src/main/java/app/maya/MayaYouActivity.java");
        if (!src.isFile()) src = new File("app/src/main/java/app/maya/MayaYouActivity.java");
        String code = new String(Files.readAllBytes(src.toPath()), StandardCharsets.UTF_8);
        int reset = code.indexOf("youState.onStart();");
        int render = reset < 0 ? -1 : code.indexOf("render();", reset);
        assertTrue("You onStart resets the snapshot before rendering", reset >= 0 && render > reset);
    }

    @Test
    public void savedChoicesStateChoices() {
        // New (N4 review finding 9): the row says it is checking until the rules file has been read, and
        // unknown when it could not be.
        assertEquals(MayaYouLogic.SavedState.CHECKING, MayaYouLogic.savedChoices(true, null));
        assertEquals(MayaYouLogic.SavedState.CHECKING, MayaYouLogic.savedChoices(true, 2));
        assertEquals(MayaYouLogic.SavedState.UNKNOWN, MayaYouLogic.savedChoices(false, null));
        assertEquals(MayaYouLogic.SavedState.NONE, MayaYouLogic.savedChoices(false, 0));
        assertEquals(MayaYouLogic.SavedState.ONE, MayaYouLogic.savedChoices(false, 1));
        assertEquals(MayaYouLogic.SavedState.MANY, MayaYouLogic.savedChoices(false, 3));
    }

    @Test
    public void automaticCountStateChoices() {
        // New (N4 review finding 9): the count row says it is checking until the count has been read, and
        // unknown when it could not be.
        assertEquals(MayaYouLogic.CountState.CHECKING, MayaYouLogic.countState(true, null));
        assertEquals(MayaYouLogic.CountState.CHECKING, MayaYouLogic.countState(true, 5));
        assertEquals(MayaYouLogic.CountState.UNKNOWN, MayaYouLogic.countState(false, null));
        assertEquals(MayaYouLogic.CountState.OFF, MayaYouLogic.countState(false, 0));
        assertEquals(MayaYouLogic.CountState.ON, MayaYouLogic.countState(false, 5));
    }

    @Test
    public void youRowsOrderAndOmissions() {
        assertEquals(Arrays.asList(MayaYouLogic.YouRow.CHECK, MayaYouLogic.YouRow.BRAIN,
                        MayaYouLogic.YouRow.HOW, MayaYouLogic.YouRow.VOICE, MayaYouLogic.YouRow.SAVED,
                        MayaYouLogic.YouRow.EXTRAS, MayaYouLogic.YouRow.SHOW_HOW,
                        MayaYouLogic.YouRow.ABOUT, MayaYouLogic.YouRow.ADVANCED),
                MayaYouLogic.youRows(true, true, true, true, true, true, true));
        assertEquals(Arrays.asList(MayaYouLogic.YouRow.CHECK, MayaYouLogic.YouRow.ADVANCED),
                MayaYouLogic.youRows(false, false, false, false, false, false, false));
    }

    @Test
    public void extraRowsShowOnlyWorkingScreens() {
        assertEquals(Arrays.asList(MayaYouLogic.ExtraRow.AUTOMATIC_TASKS, MayaYouLogic.ExtraRow.BUBBLE,
                        MayaYouLogic.ExtraRow.LOOK),
                MayaYouLogic.extraRows(MayaYouLogic.EXTRA_SCREENS));
        assertEquals(Arrays.asList(MayaYouLogic.ExtraRow.AUTOMATIC_TASKS, MayaYouLogic.ExtraRow.BUBBLE,
                        MayaYouLogic.ExtraRow.SHORTCUTS, MayaYouLogic.ExtraRow.HOME_STYLE,
                        MayaYouLogic.ExtraRow.LOOK),
                MayaYouLogic.extraRows(new MayaYouLogic.ExtraScreens(true, true, true, true, true)));
        assertTrue(MayaYouLogic.extraRows(new MayaYouLogic.ExtraScreens(false, false, false, false, false))
                .isEmpty());
    }

    @Test
    public void automaticCountsAndUnknown() {
        assertEquals(Integer.valueOf(2), MayaYouLogic.automaticOn(2, 0, 0));
        assertEquals(Integer.valueOf(0), MayaYouLogic.automaticOn(0, 0, 0));
        assertEquals(Integer.valueOf(5), MayaYouLogic.automaticOn(1, 2, 2));
        assertNull(MayaYouLogic.automaticOn(null, 1, 1));
        assertNull(MayaYouLogic.automaticOn(1, null, 1));
        assertNull(MayaYouLogic.automaticOn(1, 1, null));

        assertEquals(MayaYouLogic.Toggle.ON, MayaYouLogic.toggle(true));
        assertEquals(MayaYouLogic.Toggle.OFF, MayaYouLogic.toggle(false));
        assertEquals(MayaYouLogic.Toggle.UNKNOWN, MayaYouLogic.toggle(null));

        assertEquals(MayaYouLogic.LookMode.FOLLOW_PHONE, MayaYouLogic.lookMode(MayaSettings.MODE_PHONE));
        assertEquals(MayaYouLogic.LookMode.LIGHT, MayaYouLogic.lookMode(MayaSettings.MODE_LIGHT));
        assertEquals(MayaYouLogic.LookMode.DARK, MayaYouLogic.lookMode(MayaSettings.MODE_DARK));
        assertEquals(MayaYouLogic.LookMode.UNKNOWN, MayaYouLogic.lookMode(null));
        assertEquals(MayaYouLogic.LookMode.UNKNOWN, MayaYouLogic.lookMode("sepia"));
    }

    @Test
    public void aboutRowsAndUpdatesStates() {
        assertEquals(Arrays.asList(MayaYouLogic.AboutRow.HELP, MayaYouLogic.AboutRow.CHECK,
                        MayaYouLogic.AboutRow.REPORT, MayaYouLogic.AboutRow.PRIVACY,
                        MayaYouLogic.AboutRow.UPDATES, MayaYouLogic.AboutRow.BACKUP,
                        MayaYouLogic.AboutRow.RESTORE, MayaYouLogic.AboutRow.LICENCES),
                MayaYouLogic.aboutRows(true));
        assertEquals(Arrays.asList(MayaYouLogic.AboutRow.HELP, MayaYouLogic.AboutRow.CHECK,
                        MayaYouLogic.AboutRow.REPORT, MayaYouLogic.AboutRow.PRIVACY,
                        MayaYouLogic.AboutRow.BACKUP, MayaYouLogic.AboutRow.RESTORE,
                        MayaYouLogic.AboutRow.LICENCES),
                MayaYouLogic.aboutRows(false));

        assertEquals(MayaYouLogic.Updates.NOT_SUPPORTED, MayaYouLogic.updatesState(false, false, true, false));
        assertEquals(MayaYouLogic.Updates.CHECKING, MayaYouLogic.updatesState(true, true, null, false));
        assertEquals(MayaYouLogic.Updates.UP_TO_DATE, MayaYouLogic.updatesState(true, false, false, false));
        assertEquals(MayaYouLogic.Updates.AVAILABLE, MayaYouLogic.updatesState(true, false, true, false));
        assertEquals(MayaYouLogic.Updates.FAILED, MayaYouLogic.updatesState(true, false, null, true));
        assertEquals(MayaYouLogic.Updates.UNKNOWN, MayaYouLogic.updatesState(true, false, null, false));
    }

    @Test
    public void howMayaWorksChoices() {
        assertFalse(MayaYouLogic.voiceGuidedWorks());
        assertTrue(MayaYouLogic.modeSelectable(MayaYouLogic.Mode.AUTONOMOUS, false));
        assertFalse(MayaYouLogic.modeSelectable(MayaYouLogic.Mode.VOICE_GUIDED, false));
        assertTrue(MayaYouLogic.modeSelectable(MayaYouLogic.Mode.VOICE_GUIDED, true));
        assertFalse(MayaYouLogic.modeSelectable(null, true));
        assertEquals(Arrays.asList(MayaYouLogic.Stop.NEW_CONTACTS, MayaYouLogic.Stop.DELETING,
                        MayaYouLogic.Stop.PUBLIC_POSTS, MayaYouLogic.Stop.PAYMENT),
                MayaYouLogic.alwaysStops());
        // New (N4 review finding 5): the screen reflects the real first-setup setting, both values.
        assertEquals(MayaYouLogic.WayOfWorking.AUTONOMOUS, MayaYouLogic.wayOfWorking(true));
        assertEquals(MayaYouLogic.WayOfWorking.AUTONOMOUS_ASKS_FIRST, MayaYouLogic.wayOfWorking(false));
        // New (N4 second review, finding 8): two plain cards; Autonomous is in use, Voice guided is not available.
        List<MayaYouLogic.ModeCard> cards = MayaYouLogic.modeCards(MayaYouLogic.voiceGuidedWorks());
        assertEquals(2, cards.size());
        assertEquals(MayaYouLogic.Mode.AUTONOMOUS, cards.get(0).mode);
        assertTrue(cards.get(0).inUse);
        assertTrue(cards.get(0).available);
        assertEquals(MayaYouLogic.Mode.VOICE_GUIDED, cards.get(1).mode);
        assertFalse(cards.get(1).inUse);
        assertFalse(cards.get(1).available);
    }

    @Test
    public void howMayaWorksCardsArePlainDisabledTextNotRadioChoices() throws Exception {
        File f = new File("src/main/res/values/strings_maya_you.xml");
        if (!f.isFile()) f = new File("app/src/main/res/values/strings_maya_you.xml");
        String xml = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        assertTrue(xml.contains(">Autonomous, in use<"));
        assertTrue(xml.contains(">Voice guided, not available yet<"));
        File src = new File("src/main/java/app/maya/MayaHowWorkActivity.java");
        if (!src.isFile()) src = new File("app/src/main/java/app/maya/MayaHowWorkActivity.java");
        String code = new String(Files.readAllBytes(src.toPath()), StandardCharsets.UTF_8);
        assertFalse(code.contains("applyRadioChoice"));
        assertFalse(code.contains("applyChoiceGroup"));
        assertTrue(code.contains("setEnabled(available)"));
    }

    @Test
    public void reportChoices() {
        assertEquals(MayaYouLogic.ReportStatus.CHECKING, MayaYouLogic.reportStatus(false, false, false));
        assertEquals(MayaYouLogic.ReportStatus.READY, MayaYouLogic.reportStatus(true, false, true));
        assertEquals(MayaYouLogic.ReportStatus.FAILED, MayaYouLogic.reportStatus(true, true, false));
        assertEquals(MayaYouLogic.ReportStatus.UNKNOWN, MayaYouLogic.reportStatus(true, false, false));
        assertFalse(MayaYouLogic.offerEmail(null));
        assertFalse(MayaYouLogic.offerEmail(""));
        assertFalse(MayaYouLogic.offerEmail("   "));
        assertTrue(MayaYouLogic.offerEmail("set"));
        assertFalse(MayaYouLogic.canCopy(null));
        assertFalse(MayaYouLogic.canCopy("  "));
        assertTrue(MayaYouLogic.canCopy("Maya 2.9.1"));
    }

    @Test
    public void privacyRowsFixedOrder() {
        assertEquals(Arrays.asList(MayaYouLogic.PrivacyRow.AI, MayaYouLogic.PrivacyRow.SPEECH,
                        MayaYouLogic.PrivacyRow.DOWNLOADS, MayaYouLogic.PrivacyRow.MAKERS,
                        MayaYouLogic.PrivacyRow.PHONE),
                MayaYouLogic.privacyRows());
    }

    @Test
    public void newChatAiChoices() {
        // Corrected (N4 review finding 3): the old aiInUse claimed one named provider for every chat; the note now
        // names only what NEW chats use. Not checked yet, or not set up: nothing is named.
        assertEquals(MayaYouLogic.AiUse.UNKNOWN,
                MayaYouLogic.newChatAi(null, true, false, false, false, false, "OpenRouter", "OpenCode",
                        MayaYouLogic.AiPlace.COMPANY).use);
        assertEquals(MayaYouLogic.AiUse.UNKNOWN,
                MayaYouLogic.newChatAi(false, true, true, false, true, false, "", "OpenCode",
                        MayaYouLogic.AiPlace.COMPANY).use);
        // The OpenRouter-only rule blocks a fresh OpenCode install: no free model promise.
        MayaYouLogic.AiInUse blocked = MayaYouLogic.newChatAi(true, true, true, false, true, false, "", "OpenCode",
                MayaYouLogic.AiPlace.COMPANY);
        assertEquals(MayaYouLogic.AiUse.UNKNOWN, blocked.use);
        assertEquals("", blocked.name);

        // A saved service named: for example OpenRouter.
        MayaYouLogic.AiInUse service = MayaYouLogic.newChatAi(true, true, false, false, false, false,
                "OpenRouter", "OpenCode", MayaYouLogic.AiPlace.COMPANY);
        assertEquals(MayaYouLogic.AiUse.SERVICE, service.use);
        assertEquals("OpenRouter", service.name);

        // A model that runs on this phone, and one on the person's own network: neither goes to a company.
        MayaYouLogic.AiInUse onPhone = MayaYouLogic.newChatAi(true, true, false, false, false, false,
                "Qwen3.5 4B", "OpenCode", MayaYouLogic.AiPlace.ON_PHONE);
        assertEquals(MayaYouLogic.AiUse.ON_PHONE, onPhone.use);
        assertEquals("Qwen3.5 4B", onPhone.name);
        MayaYouLogic.AiInUse ownServer = MayaYouLogic.newChatAi(true, true, false, false, false, false,
                "LM Studio", "OpenCode", MayaYouLogic.AiPlace.OWN_NETWORK);
        assertEquals(MayaYouLogic.AiUse.OWN_NETWORK, ownServer.use);
        assertEquals("LM Studio", ownServer.name);

        // OpenCode's free models only when that is what is set up (no blocking, no own account).
        assertEquals(MayaYouLogic.AiUse.FREE_OPENCODE,
                MayaYouLogic.newChatAi(true, true, false, false, true, false, "", "OpenCode",
                        MayaYouLogic.AiPlace.COMPANY).use);
        assertEquals(MayaYouLogic.AiUse.FREE_OPENCODE,
                MayaYouLogic.newChatAi(true, true, false, false, false, true, "", "OpenCode",
                        MayaYouLogic.AiPlace.COMPANY).use);

        // Restored (N4 second review, finding 9): ready OpenCode, no own account, non-empty non-free model, no saved
        // service, agent name OpenCode: the removed assertion with the new signature and AiPlace.COMPANY.
        MayaYouLogic.AiInUse plainOpenCode = MayaYouLogic.newChatAi(true, true, false, false, false, false, "",
                "OpenCode", MayaYouLogic.AiPlace.COMPANY);
        assertEquals(MayaYouLogic.AiUse.AGENT, plainOpenCode.use);
        assertEquals("OpenCode", plainOpenCode.name);

        // Own OpenCode account or Go key, with no model selected: OpenCode receives it and passes it on to the
        // company running the model (N4 second review, finding 3). Tested with an empty model and a selected model.
        MayaYouLogic.AiInUse ownEmpty = MayaYouLogic.newChatAi(true, true, false, true, true, false, "", "OpenCode",
                MayaYouLogic.AiPlace.COMPANY);
        assertEquals(MayaYouLogic.AiUse.OPENCODE_ACCOUNT, ownEmpty.use);
        assertEquals("OpenCode", ownEmpty.name);
        MayaYouLogic.AiInUse ownSelected = MayaYouLogic.newChatAi(true, true, false, true, false, false, "",
                "OpenCode", MayaYouLogic.AiPlace.COMPANY);
        assertEquals(MayaYouLogic.AiUse.OPENCODE_ACCOUNT, ownSelected.use);
        assertEquals("OpenCode", ownSelected.name);

        // Another agent on its own plan: its name, and the service that really receives the request.
        MayaYouLogic.AiInUse claude = MayaYouLogic.newChatAi(true, false, false, false, true, false, "", "Claude Code",
                MayaYouLogic.AiPlace.COMPANY);
        assertEquals(MayaYouLogic.AiUse.AGENT, claude.use);
        assertEquals("Claude Code", claude.name);
        assertEquals("Anthropic", claude.receiver);
        assertFalse(claude.passesOn);
        assertAgentReceiver("Codex", "OpenAI", false);
        assertAgentReceiver("Antigravity", "Google", false);
        assertAgentReceiver("Grok", "xAI", false);
        assertAgentReceiver("Copilot", "GitHub Copilot", true);
        assertAgentReceiver("Mistral Vibe", "Mistral", false);
        assertAgentReceiver("Muse Code", "Meta", false);
        // Agents whose receiver Maya cannot know: the note says less (receiver empty).
        assertAgentReceiver("OpenCode", "", false);
        assertAgentReceiver("Pi", "", false);
        assertAgentReceiver("Hermes", "", false);

        // A saved service at an address the app cannot place says less too, instead of asserting a company.
        MayaYouLogic.AiInUse unknownPlace = MayaYouLogic.newChatAi(true, true, false, false, false, false,
                "My server", "OpenCode", MayaYouLogic.AiPlace.UNKNOWN);
        assertEquals(MayaYouLogic.AiUse.UNKNOWN, unknownPlace.use);
        assertEquals("", unknownPlace.name);

        // No name: unknown.
        assertEquals(MayaYouLogic.AiUse.UNKNOWN,
                MayaYouLogic.newChatAi(true, false, false, false, true, false, "", "  ",
                        MayaYouLogic.AiPlace.COMPANY).use);
        assertEquals("", MayaYouLogic.newChatAi(true, true, false, false, true, false, "  ", "OpenCode",
                MayaYouLogic.AiPlace.COMPANY).name);
    }

    private static void assertAgentReceiver(String agent, String receiver, boolean passesOn) {
        MayaYouLogic.AiInUse ai = MayaYouLogic.newChatAi(true, false, false, false, true, false, "", agent,
                MayaYouLogic.AiPlace.COMPANY);
        assertEquals(MayaYouLogic.AiUse.AGENT, ai.use);
        assertEquals(agent, ai.name);
        assertEquals(receiver, ai.receiver);
        assertEquals(passesOn, ai.passesOn);
    }

    @Test
    public void ownOpenCodeAccountIsNamedOnlyForModelsOpenCodeRuns() {
        assertTrue(MayaYouLogic.openCodeRunsModel("opencode/some-model"));
        assertTrue(MayaYouLogic.openCodeRunsModel("opencode-go/glm-5.3"));
        for (String other : new String[]{"anthropic/claude", "ollama/qwen", "openrouter/opencode/x", "", null}) {
            assertFalse(String.valueOf(other), MayaYouLogic.openCodeRunsModel(other));
        }
        // the screen passes ownAccount false for another provider's model: no receiver is named
        MayaYouLogic.AiInUse ai = MayaYouLogic.newChatAi(true, true, false, false, false, false, "", "OpenCode",
                MayaYouLogic.AiPlace.UNKNOWN);
        assertEquals(MayaYouLogic.AiUse.AGENT, ai.use);
        assertEquals("", ai.receiver);
    }

    @Test
    public void aNameWithoutADotIsNotACompany() {
        for (String url : new String[]{"http://ollama:11434/v1", "http://my-pc:1234/v1", "http://0x7f000001/v1"}) {
            assertEquals(url, MayaYouLogic.AiPlace.UNKNOWN, MayaYouLogic.placeOfAddress("", url, false));
        }
        for (String url : new String[]{"https://openrouter.ai/api/v1", "https://api.openai.com/v1", "https://api.x.ai/v1"}) {
            assertEquals(url, MayaYouLogic.AiPlace.COMPANY, MayaYouLogic.placeOfAddress("", url, false));
        }
    }

    @Test
    public void placeOfAddressClassifiesLocalLiteralsAndLeavesOthersUnknown() throws Exception {
        // New (N4 second review, finding 10): own-network literals include IPv6 loopback, unique local and link
        // local; a literal the app cannot place returns UNKNOWN so the screen says less, never a false company.
        assertEquals(MayaYouLogic.AiPlace.ON_PHONE,
                MayaYouLogic.placeOfAddress("", "", true));
        assertEquals(MayaYouLogic.AiPlace.ON_PHONE,
                MayaYouLogic.placeOfAddress("http://127.0.0.1:11434", "", false));
        assertEquals(MayaYouLogic.AiPlace.ON_PHONE,
                MayaYouLogic.placeOfAddress("", "http://[::1]:11434/v1", false));
        assertEquals(MayaYouLogic.AiPlace.ON_PHONE,
                MayaYouLogic.placeOfAddress("http://localhost:8080", "", false));
        assertEquals(MayaYouLogic.AiPlace.ON_PHONE,
                MayaYouLogic.placeOfAddress("", "http://[::ffff:127.0.0.1]:8080", false));
        assertEquals(MayaYouLogic.AiPlace.OWN_NETWORK,
                MayaYouLogic.placeOfHost("[fe80::1]"));
        assertEquals(MayaYouLogic.AiPlace.OWN_NETWORK,
                MayaYouLogic.placeOfAddress("", "http://[fe80::1]:8080/v1", false));
        assertEquals(MayaYouLogic.AiPlace.OWN_NETWORK,
                MayaYouLogic.placeOfAddress("", "http://[fe80::1%25wlan0]:8080/v1", false));
        assertEquals(MayaYouLogic.AiPlace.OWN_NETWORK,
                MayaYouLogic.placeOfAddress("", "http://[fd12:3456::1]/v1", false));
        assertEquals(MayaYouLogic.AiPlace.OWN_NETWORK,
                MayaYouLogic.placeOfHost("fc00::1"));
        assertEquals(MayaYouLogic.AiPlace.OWN_NETWORK,
                MayaYouLogic.placeOfAddress("http://192.168.1.5:11434", "", false));
        assertEquals(MayaYouLogic.AiPlace.OWN_NETWORK,
                MayaYouLogic.placeOfAddress("http://10.0.0.2", "", false));
        assertEquals(MayaYouLogic.AiPlace.OWN_NETWORK,
                MayaYouLogic.placeOfAddress("http://172.16.0.5", "", false));
        assertEquals(MayaYouLogic.AiPlace.OWN_NETWORK,
                MayaYouLogic.placeOfAddress("http://100.64.1.2", "", false));
        assertEquals(MayaYouLogic.AiPlace.OWN_NETWORK,
                MayaYouLogic.placeOfAddress("http://printer.local", "", false));
        assertEquals(MayaYouLogic.AiPlace.COMPANY,
                MayaYouLogic.placeOfAddress("", "https://openrouter.ai/api/v1", false));
        assertEquals(MayaYouLogic.AiPlace.COMPANY,
                MayaYouLogic.placeOfAddress("https://api.openai.com", "", false));
        // Literals and names the app cannot place: says less.
        assertEquals(MayaYouLogic.AiPlace.UNKNOWN,
                MayaYouLogic.placeOfAddress("http://[::zzz]", "", false));
        assertEquals(MayaYouLogic.AiPlace.UNKNOWN,
                MayaYouLogic.placeOfAddress("http://999.1.1.1", "", false));
        assertEquals(MayaYouLogic.AiPlace.UNKNOWN,
                MayaYouLogic.placeOfAddress("https://8.8.8.8/v1", "", false));
        assertEquals(MayaYouLogic.AiPlace.UNKNOWN,
                MayaYouLogic.placeOfAddress("", "", false));
        assertEquals(MayaYouLogic.AiPlace.UNKNOWN,
                MayaYouLogic.placeOfHost("bad_host"));
        // The privacy screen's place decision is the tested logic, not its own address checks.
        File src = new File("src/main/java/app/maya/MayaPrivacyActivity.java");
        if (!src.isFile()) src = new File("app/src/main/java/app/maya/MayaPrivacyActivity.java");
        String code = new String(Files.readAllBytes(src.toPath()), StandardCharsets.UTF_8);
        assertTrue(code.contains("MayaYouLogic.placeOfAddress"));
        assertFalse(code.contains("p.local()"));
    }

    @Test
    public void notificationRulesSentenceChoices() {
        assertEquals(MayaYouLogic.AiRulesNote.HAS_RULES, MayaYouLogic.rulesNote(true));
        assertEquals(MayaYouLogic.AiRulesNote.IF_YOU_MAKE_RULES, MayaYouLogic.rulesNote(false));
    }

    @Test
    public void liveVoiceSentenceChoices() {
        // N4 review finding 2: the note says ChatGPT exactly when a live voice call goes there (CodexLive.chatGpt's own
        // condition): it was chosen and Codex is signed in. Otherwise the phone's own voice, the default.
        assertTrue(MayaYouLogic.liveVoiceUsesChatGpt("chatgpt", true));
        assertFalse(MayaYouLogic.liveVoiceUsesChatGpt("chatgpt", false));
        assertFalse(MayaYouLogic.liveVoiceUsesChatGpt("phone", true));
        assertFalse(MayaYouLogic.liveVoiceUsesChatGpt(null, true));
    }

    @Test
    public void speechFallbackSentenceChoices() {
        // New (N4 review finding 2): Voice.speak reads the reply with the phone's own voice when the cloud service
        // fails, so the note says so for exactly those services, and not for the phone's own voice.
        assertTrue(MayaYouLogic.speakFallsBack(MayaYouLogic.SpeechService.CHATGPT));
        assertTrue(MayaYouLogic.speakFallsBack(MayaYouLogic.SpeechService.ELEVENLABS));
        assertFalse(MayaYouLogic.speakFallsBack(MayaYouLogic.SpeechService.PHONE));
        assertFalse(MayaYouLogic.speakFallsBack(MayaYouLogic.SpeechService.ON_PHONE_MODEL));
        assertFalse(MayaYouLogic.speakFallsBack(MayaYouLogic.SpeechService.CLAUDE));
        assertFalse(MayaYouLogic.speakFallsBack(MayaYouLogic.SpeechService.UNKNOWN));
    }

    @Test
    public void autoNoteChoices() {
        // New (N4 review finding 3): the Auto sentence is shown only when at least one free route is ready,
        // because only then does Auto pick one and the chat shows which.
        assertTrue(MayaYouLogic.autoNoteApplies(true));
        assertFalse(MayaYouLogic.autoNoteApplies(false));
    }

    @Test
    public void speechServiceChoices() {
        // Listening: the phone's recognizer, a model on this phone, Claude or ChatGPT; language falls back to the phone.
        assertEquals(MayaYouLogic.SpeechService.PHONE,
                MayaYouLogic.listenService("phone", true, true));
        assertEquals(MayaYouLogic.SpeechService.ON_PHONE_MODEL,
                MayaYouLogic.listenService("parakeet", false, true));
        assertEquals(MayaYouLogic.SpeechService.PHONE,
                MayaYouLogic.listenService("parakeet", true, false));
        assertEquals(MayaYouLogic.SpeechService.CLAUDE,
                MayaYouLogic.listenService("claude", true, false));
        assertEquals(MayaYouLogic.SpeechService.PHONE,
                MayaYouLogic.listenService("claude", false, true));
        assertEquals(MayaYouLogic.SpeechService.CHATGPT,
                MayaYouLogic.listenService("chatgpt", false, false));
        // A service added later is unknown, never the phone's; so is a missing setting.
        assertEquals(MayaYouLogic.SpeechService.UNKNOWN, MayaYouLogic.listenService("sarvam", true, true));
        assertEquals(MayaYouLogic.SpeechService.UNKNOWN, MayaYouLogic.listenService("openrouter", true, true));
        assertEquals(MayaYouLogic.SpeechService.UNKNOWN, MayaYouLogic.listenService("", true, true));
        assertEquals(MayaYouLogic.SpeechService.UNKNOWN, MayaYouLogic.listenService(null, true, true));

        // New (N4 second review, finding 7): a chosen engine that is not signed in or not downloaded does not start
        // listening and does not fall back to the phone; the note names no receiver. Language fallback still goes
        // to the phone before the sign-in check, as Voice.listen does.
        assertEquals(MayaYouLogic.SpeechService.NEEDS_SIGN_IN,
                MayaYouLogic.listenService("claude", true, false, false, true, true));
        assertEquals(MayaYouLogic.SpeechService.CLAUDE,
                MayaYouLogic.listenService("claude", true, false, true, false, true));
        assertEquals(MayaYouLogic.SpeechService.NEEDS_SIGN_IN,
                MayaYouLogic.listenService("chatgpt", false, false, true, false, true));
        assertEquals(MayaYouLogic.SpeechService.CHATGPT,
                MayaYouLogic.listenService("chatgpt", false, false, false, true, true));
        assertEquals(MayaYouLogic.SpeechService.NEEDS_DOWNLOAD,
                MayaYouLogic.listenService("parakeet", false, true, true, true, false));
        assertEquals(MayaYouLogic.SpeechService.ON_PHONE_MODEL,
                MayaYouLogic.listenService("parakeet", false, true, false, false, true));
        assertEquals(MayaYouLogic.SpeechService.PHONE,
                MayaYouLogic.listenService("claude", false, true, false, false, false));
        assertEquals(MayaYouLogic.SpeechService.PHONE,
                MayaYouLogic.listenService("parakeet", true, false, false, false, false));
        assertEquals(MayaYouLogic.SpeechNote.LISTEN_NOT_READY,
                MayaYouLogic.speechNote(MayaYouLogic.SpeechService.NEEDS_SIGN_IN, MayaYouLogic.SpeechService.PHONE));
        assertEquals(MayaYouLogic.SpeechNote.LISTEN_NOT_READY,
                MayaYouLogic.speechNote(MayaYouLogic.SpeechService.NEEDS_DOWNLOAD,
                        MayaYouLogic.SpeechService.CHATGPT));

        // Speaking: the phone's voice, ChatGPT or ElevenLabs; signed out falls back to the phone.
        assertEquals(MayaYouLogic.SpeechService.PHONE, MayaYouLogic.speakService("phone", false, false));
        assertEquals(MayaYouLogic.SpeechService.CHATGPT, MayaYouLogic.speakService("chatgpt", true, false));
        assertEquals(MayaYouLogic.SpeechService.PHONE, MayaYouLogic.speakService("chatgpt", false, true));
        assertEquals(MayaYouLogic.SpeechService.ELEVENLABS, MayaYouLogic.speakService("elevenlabs", false, true));
        assertEquals(MayaYouLogic.SpeechService.PHONE, MayaYouLogic.speakService("elevenlabs", true, false));
        assertEquals(MayaYouLogic.SpeechService.UNKNOWN, MayaYouLogic.speakService("sarvam", true, true));
        assertEquals(MayaYouLogic.SpeechService.UNKNOWN, MayaYouLogic.speakService(null, true, true));

        // Listening and speaking may differ: one sentence when the same, two when they differ.
        assertEquals(MayaYouLogic.SpeechNote.SAME,
                MayaYouLogic.speechNote(MayaYouLogic.SpeechService.PHONE, MayaYouLogic.SpeechService.PHONE));
        assertEquals(MayaYouLogic.SpeechNote.SAME,
                MayaYouLogic.speechNote(MayaYouLogic.SpeechService.CHATGPT, MayaYouLogic.SpeechService.CHATGPT));
        assertEquals(MayaYouLogic.SpeechNote.DIFFER,
                MayaYouLogic.speechNote(MayaYouLogic.SpeechService.PHONE, MayaYouLogic.SpeechService.ELEVENLABS));
        assertEquals(MayaYouLogic.SpeechNote.DIFFER,
                MayaYouLogic.speechNote(MayaYouLogic.SpeechService.CLAUDE, MayaYouLogic.SpeechService.PHONE));
        assertEquals(MayaYouLogic.SpeechNote.SAME,
                MayaYouLogic.speechNote(MayaYouLogic.SpeechService.UNKNOWN, MayaYouLogic.SpeechService.UNKNOWN));
        assertEquals(MayaYouLogic.SpeechNote.DIFFER,
                MayaYouLogic.speechNote(MayaYouLogic.SpeechService.UNKNOWN, MayaYouLogic.SpeechService.PHONE));
    }

    @Test
    public void privacyStringsAreTrueForThisBuild() throws Exception {
        File f = new File("src/main/res/values/strings_maya_you.xml");
        if (!f.isFile()) f = new File("app/src/main/res/values/strings_maya_you.xml");
        String xml = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        // Services that cannot be chosen yet are not named.
        assertFalse("Sarvam and OpenRouter speech cannot be chosen yet", xml.contains("OpenRouter or Sarvam"));
        // The free model is not promised as the AI in use.
        assertFalse("No fixed claim that the AI is OpenCode's free one", xml.contains("OpenCode's free one"));
        // Kept until piece E2 is merged (listed in the report).
        assertTrue(xml.contains("Some free models may keep this"));
        // "the AI you choose" when the AI is unknown; the notification rule sentence; the password line.
        assertTrue(xml.contains("maya_privacy_ai_unknown"));
        assertTrue(xml.contains("maya_privacy_ai_rules_made"));
        assertTrue(xml.contains("maya_privacy_ai_rules_if"));
        // The web search service is named plainly in the AI row.
        assertTrue(xml.contains("<string name=\"maya_privacy_ai_web_search\">Web searches go to TinyFish. "
                + "It may use searches to train its AI, and it is for adults (18+).</string>"));
        // Corrected (N4 review finding 1): the old sentence "Maya never types your passwords" promised an
        // absolute that the phone_shell input path could bypass; the note now states only what the typing
        // tools themselves enforce.
        assertTrue(xml.contains("own typing stops at password fields"));
        // Corrected (N4 second review, finding 1): a key is stored only here and goes only to the service or
        // address the person set up (a typed relay address receives it too), not "only to the service it belongs to".
        assertTrue(xml.contains("Your keys and sign-ins are stored only on this phone."));
        assertTrue(xml.contains("Each key goes only to the service or address you set up for it."));
        assertFalse(xml.contains("Each one is sent only to the service it belongs to"));
        assertFalse(xml.contains("Your keys and sign-ins. Maya"));
        // An unknown speech service is named unknown.
        assertTrue(xml.contains("maya_privacy_speech_service_unknown"));
        // Corrected (N4 second review, finding 3): own OpenCode account names OpenCode and the model's company.
        assertTrue(xml.contains("<string name=\"maya_privacy_ai_goes_opencode\">"
                + "It goes to OpenCode, and the company running the model.</string>"));
        // Corrected (N4 second review, finding 7): listening not ready names no receiver.
        assertTrue(xml.contains("<string name=\"maya_privacy_speech_listen_sign_in\">"
                + "Listening is not ready until you sign in.</string>"));
        assertTrue(xml.contains("<string name=\"maya_privacy_speech_listen_download\">"
                + "Listening is not ready until the speech model is downloaded.</string>"));
        // The note uses the real readiness checks the dictation classes use.
        File privacy = new File("src/main/java/app/maya/MayaPrivacyActivity.java");
        if (!privacy.isFile()) privacy = new File("app/src/main/java/app/maya/MayaPrivacyActivity.java");
        String privacyCode = new String(Files.readAllBytes(privacy.toPath()), StandardCharsets.UTF_8);
        assertTrue(privacyCode.contains("SetupState.planSignedIn(this, \"claude\")"));
        assertTrue(privacyCode.contains("SetupState.planSignedIn(this, \"codex\")"));
        assertTrue(privacyCode.contains("Parakeet.downloaded(this)"));
        assertTrue(privacyCode.contains("R.string.maya_privacy_speech_listen_sign_in"));
        assertTrue(privacyCode.contains("R.string.maya_privacy_speech_listen_download"));
        assertTrue(privacyCode.contains("R.string.maya_privacy_ai_web_search"));
    }

    @Test
    public void backupStringsTellTheTruthAboutOwnSecretsAndWhatThePersonPut() throws Exception {
        // Corrected (N4 second review, findings 2 and 4): only Maya's own stored sign-ins and API keys stay out;
        // anything the person put in a chat, an attachment or a project is in the backup too, and Hermes's own
        // memory of a conversation is not in it while the chat in Maya is.
        File f = new File("src/main/res/values/strings_maya_you.xml");
        if (!f.isFile()) f = new File("app/src/main/res/values/strings_maya_you.xml");
        String xml = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        assertTrue(xml.contains("own stored sign-ins and API keys"));
        assertFalse(xml.contains("Not in it: sign-ins and API keys"));
        assertTrue(xml.contains("Anything you put in a chat, an attachment or a project is in the backup too, "
                + "also a password or a key."));
        assertTrue(xml.contains("maya_about_backup_warning"));
        assertTrue(xml.contains("its own memory of a conversation is not in the backup; the chat in Maya is"));
        // The dialog appends the warning as its own paragraph.
        File about = new File("src/main/java/app/maya/MayaAboutActivity.java");
        if (!about.isFile()) about = new File("app/src/main/java/app/maya/MayaAboutActivity.java");
        String code = new String(Files.readAllBytes(about.toPath()), StandardCharsets.UTF_8);
        assertTrue(code.contains("R.string.maya_about_backup_warning"));
    }

    @Test
    public void stringsFileHasNoFewerChecksAndUsesMayaName() throws Exception {
        File f = new File("src/main/res/values/strings_maya_you.xml");
        if (!f.isFile()) f = new File("app/src/main/res/values/strings_maya_you.xml");
        assertTrue("strings_maya_you.xml must exist", f.isFile());
        String xml = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        assertFalse("There is no Fewer checks", xml.toLowerCase(Locale.ROOT).contains("fewer checks"));
        assertFalse("The name is written Maya, not maya", xml.contains(">maya "));
        assertTrue(xml.contains("Maya"));
    }

    @Test
    public void savedChoicesCountPeopleAlwaysOk() {
        assertNull(MayaYouLogic.alwaysOkPeople(null));
        assertEquals(Integer.valueOf(0), MayaYouLogic.alwaysOkPeople(new ArrayList<>()));
        List<SendRules.Store.Rule> rules = Arrays.asList(
                new SendRules.Store.Rule(SendRules.Channel.SMS, SendRules.Choice.ALWAYS, "=+15550101234", "A"),
                new SendRules.Store.Rule(SendRules.Channel.SMS, SendRules.Choice.ALWAYS, "=+15550105678", "B"),
                new SendRules.Store.Rule(SendRules.Channel.CALL, SendRules.Choice.NEVER, "#3", "C"));
        assertEquals(Integer.valueOf(2), MayaYouLogic.alwaysOkPeople(rules));
    }

    @Test
    public void youTopCardKeepsTitleRuleAndCountsOpenFixesWithCheckHelper() throws Exception {
        MayaYouLogic.YouSnapshot snap = new MayaYouLogic.YouSnapshot();
        assertNull(snap.checkFixes);
        snap.finished(1, 2, 3);
        assertEquals(Integer.valueOf(3), snap.checkFixes);
        snap.onStart();
        assertNull("returning to You clears the old fix count", snap.checkFixes);

        File f = new File("src/main/java/app/maya/MayaYouActivity.java");
        if (!f.isFile()) f = new File("app/src/main/java/app/maya/MayaYouActivity.java");
        String you = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        assertTrue("You still picks the title by the ready rule",
                you.contains("R.string.maya_you_ready") && you.contains("R.string.maya_you_not_ready")
                        && you.contains("R.string.maya_you_ready_unknown"));
        assertTrue("You counts open fixes with the same helper as Check",
                you.contains("MayaSavedHealthLogic.problemCount(")
                        && you.contains("MayaSavedHealthLogic.screen(health.accessibility), health"));
        assertTrue("You shows the fix count words",
                you.contains("R.string.maya_health_one_fix")
                        && you.contains("R.string.maya_health_things_to_fix"));
        File check = new File("src/main/java/app/maya/MayaCheckActivity.java");
        if (!check.isFile()) check = new File("app/src/main/java/app/maya/MayaCheckActivity.java");
        String checkSrc = new String(Files.readAllBytes(check.toPath()), StandardCharsets.UTF_8);
        assertTrue("Check reads health through the shared reader",
                checkSrc.contains("static MayaSavedHealthLogic.Health readHealth(")
                        && checkSrc.contains("MayaSavedHealthLogic.problemCount(screen, snapshot)"));
        File strings = new File("src/main/res/values/strings_maya_screens.xml");
        if (!strings.isFile()) strings = new File("app/src/main/res/values/strings_maya_screens.xml");
        String xml = new String(Files.readAllBytes(strings.toPath()), StandardCharsets.UTF_8);
        assertTrue(xml.contains("<string name=\"maya_health_things_to_fix\">%1$d things to fix</string>"));
    }
}
