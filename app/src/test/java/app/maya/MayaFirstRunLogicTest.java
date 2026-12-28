package app.maya;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.*;

public class MayaFirstRunLogicTest {
    private static File repoFile(String relative) {
        File direct = new File(relative);
        if (direct.isFile()) return direct;
        return new File("app/" + relative);
    }

    private static String read(String relative) throws Exception {
        File file = repoFile(relative);
        assertTrue(relative + " not found from " + new File(".").getAbsolutePath(), file.isFile());
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test public void oldGuideResumesAtUsefulStep() {
        assertEquals(MayaFirstRunLogic.HELLO, MayaFirstRunLogic.migrate(0));
        assertEquals(MayaFirstRunLogic.BRAIN, MayaFirstRunLogic.migrate(1));
        assertEquals(MayaFirstRunLogic.ACCESS, MayaFirstRunLogic.migrate(2));
        assertEquals(MayaFirstRunLogic.KEEP, MayaFirstRunLogic.migrate(3));
        assertEquals(MayaFirstRunLogic.STYLE, MayaFirstRunLogic.migrate(5));
        assertEquals(MayaFirstRunLogic.FIRST, MayaFirstRunLogic.clamp(100));
    }

    @Test public void downloadNeedsWifiUntilMobileDataIsChosen() {
        assertFalse(MayaFirstRunLogic.mayDownload(false, false));
        assertTrue(MayaFirstRunLogic.mayDownload(true, false));
        assertTrue(MayaFirstRunLogic.mayDownload(false, true));
    }

    @Test public void autoInstallWaitsForStartFreeAndNetwork() {
        assertFalse("no download before Start free, even on Wi-Fi",
                MayaFirstRunLogic.mayAutoInstall(false, false, false, false, true, false));
        assertTrue(MayaFirstRunLogic.mayAutoInstall(true, false, false, false, true, false));
        assertFalse("already installed", MayaFirstRunLogic.mayAutoInstall(true, true, false, false, true, false));
        assertFalse("already busy", MayaFirstRunLogic.mayAutoInstall(true, false, true, false, true, false));
        assertFalse("previous error waits for Try again",
                MayaFirstRunLogic.mayAutoInstall(true, false, false, true, true, false));
        assertFalse("no Wi-Fi without mobile-data choice",
                MayaFirstRunLogic.mayAutoInstall(true, false, false, false, false, false));
        assertTrue("mobile data chosen",
                MayaFirstRunLogic.mayAutoInstall(true, false, false, false, false, true));
    }

    @Test public void firstTaskTextKeepsTypedAndClearedWords() {
        assertEquals("Hello", MayaFirstRunLogic.firstTaskText("Hello", "Play old songs on YouTube"));
        assertEquals("", MayaFirstRunLogic.firstTaskText("", "Play old songs on YouTube"));
        assertEquals("Play old songs on YouTube", MayaFirstRunLogic.firstTaskText(null, "Play old songs on YouTube"));
    }

    @Test public void firstTaskActionWaitsUntilChatIsReady() {
        assertEquals(MayaFirstRunLogic.FirstTaskAction.IGNORE,
                MayaFirstRunLogic.firstTaskAction(true, true));
        assertEquals(MayaFirstRunLogic.FirstTaskAction.IGNORE,
                MayaFirstRunLogic.firstTaskAction(true, false));
        assertEquals(MayaFirstRunLogic.FirstTaskAction.WAIT,
                MayaFirstRunLogic.firstTaskAction(false, false));
        assertEquals(MayaFirstRunLogic.FirstTaskAction.OPEN,
                MayaFirstRunLogic.firstTaskAction(false, true));
    }

    @Test public void firstRunGateSkipsUpdatedInstallAndOpensForNewInstall() {
        assertEquals(MayaFirstRunLogic.FirstRunGate.SKIP,
                MayaFirstRunLogic.firstRunGate(true, 0));
        assertEquals(MayaFirstRunLogic.FirstRunGate.SKIP,
                MayaFirstRunLogic.firstRunGate(true, 7));
        assertEquals(MayaFirstRunLogic.FirstRunGate.MARK_ONBOARDED,
                MayaFirstRunLogic.firstRunGate(false, 3));
        assertEquals(MayaFirstRunLogic.FirstRunGate.MARK_ONBOARDED,
                MayaFirstRunLogic.firstRunGate(false, 7));
        assertEquals(MayaFirstRunLogic.FirstRunGate.OPEN,
                MayaFirstRunLogic.firstRunGate(false, 0));
        assertEquals(MayaFirstRunLogic.FirstRunGate.OPEN,
                MayaFirstRunLogic.firstRunGate(false, 2));
    }

    @Test public void opencodeDefaultsKeepExistingUserSetup() {
        assertTrue("fresh install gets OpenCode defaults",
                MayaFirstRunLogic.useOpencodeDefaults(false, false, "", ""));
        assertTrue("unset values default to OpenCode",
                MayaFirstRunLogic.useOpencodeDefaults(false, false, null, null));
        assertTrue("already OpenCode defaults stay OpenCode",
                MayaFirstRunLogic.useOpencodeDefaults(false, false, "opencode", "opencode"));
        assertFalse("already signed-in user keeps their setup",
                MayaFirstRunLogic.useOpencodeDefaults(true, false, "", ""));
        assertFalse("user with a default model keeps it",
                MayaFirstRunLogic.useOpencodeDefaults(false, true, "", ""));
        assertFalse("configured agent choice is kept",
                MayaFirstRunLogic.useOpencodeDefaults(false, false, "codex", "opencode"));
        assertFalse("configured backend choice is kept",
                MayaFirstRunLogic.useOpencodeDefaults(false, false, "opencode", "codex"));
    }

    @Test public void downloadSharesBrainProgressNumber() {
        assertEquals(2, MayaFirstRunLogic.progress(MayaFirstRunLogic.BRAIN));
        assertEquals(2, MayaFirstRunLogic.progress(MayaFirstRunLogic.DOWNLOAD));
        assertEquals(6, MayaFirstRunLogic.progress(MayaFirstRunLogic.FIRST));
    }

    @Test public void languagesAreCombinedAndNeverEmpty() {
        assertEquals("en-IN,hi-IN", MayaFirstRunLogic.languages(true, true, false));
        assertEquals("ta-IN", MayaFirstRunLogic.languages(false, false, true));
        assertEquals("en-IN", MayaFirstRunLogic.languages(false, false, false));
    }

    @Test public void unknownHomeStyleFallsBackToTalk() {
        assertEquals("talk", MayaFirstRunLogic.homeStyle("something else"));
        assertEquals("cards", MayaFirstRunLogic.homeStyle("cards"));
    }

    @Test public void firstRunStringsAndScreensFollowApprovedDesign() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        File stringsFile = repoFile("src/main/res/values/strings_maya_screens.xml");
        Document doc = factory.newDocumentBuilder().parse(stringsFile);
        Map<String, String> strings = new HashMap<>();
        NodeList nodes = doc.getElementsByTagName("string");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            strings.put(el.getAttribute("name"), el.getTextContent());
        }

        Pattern ref = Pattern.compile("R\\.string\\.([a-z0-9_]+)");
        Set<String> missing = new HashSet<>();
        for (String path : new String[]{
                "src/main/java/app/maya/MayaFirstRunActivity.java",
                "src/main/java/app/maya/MayaFirstRunLogic.java"
        }) {
            String src = read(path);
            Matcher m = ref.matcher(src);
            while (m.find()) {
                String name = m.group(1);
                if (!strings.containsKey(name)) missing.add(name);
            }
        }
        assertTrue("Missing strings in strings_maya_screens.xml: " + missing, missing.isEmpty());

        // First-run privacy names the free AI and the web search service, with its training and age terms.
        assertTrue(strings.get("maya_first_privacy").contains("Web searches go to TinyFish. "
                + "It may use searches to train its AI, and it is for adults (18+)."));

        // W6First copy and composer.
        assertEquals("Play old songs on YouTube", strings.get("maya_first_suggest_list"));
        assertTrue(strings.get("maya_first_suggest_message").contains("Tell Amma"));
        String note = strings.get("maya_first_send_note");
        assertTrue(note != null && note.contains("Tap the arrow to send"));
        assertFalse(note.contains("open the task"));
        assertEquals("Send", strings.get("maya_first_send"));
        assertTrue(strings.get("maya_first_task_wait_title") != null
                && !strings.get("maya_first_task_wait_title").trim().isEmpty());
        assertTrue(strings.get("maya_first_task_wait_setup") != null
                && !strings.get("maya_first_task_wait_setup").trim().isEmpty());

        String firstRun = read("src/main/java/app/maya/MayaFirstRunActivity.java");
        String home = read("src/main/java/app/maya/MayaHomeActivity.java");
        String download = read("src/main/java/app/maya/MayaFirstRunDownload.java");
        String look = read("src/main/java/app/maya/MayaLook.java");

        // Item 1/2: install only after Start free; resume is not blocked by onboarding.
        assertTrue(firstRun.contains("putBoolean(MayaFirstRunDownload.STARTED_FREE_KEY, true)"));
        assertTrue(firstRun.contains("MayaFirstRunDownload.maybeResume(this, mobileData)"));
        assertTrue(download.contains("boolean startedFree = p.getBoolean(STARTED_FREE_KEY, false)"));
        assertTrue(download.contains("MayaFirstRunLogic.mayAutoInstall(startedFree"));
        assertFalse(download.contains("Prefs.onboarded"));
        assertTrue(home.contains("MayaFirstRunDownload.maybeResume(this"));

        // Item 4: shared styled text box on both screens, never a raw EditText.
        assertTrue(look.contains("static EditText input("));
        assertTrue(look.contains("static EditText bareInput("));
        assertTrue(firstRun.contains("MayaLook.bareInput("));
        assertFalse(firstRun.contains("new EditText("));
        assertTrue(home.contains("MayaLook.input(this, look"));
        assertFalse(home.contains("new EditText("));

        // Item 5: rotation/recreation saves typed words, languages, step and request flags.
        assertTrue(firstRun.contains("onSaveInstanceState(Bundle state)"));
        for (String key : new String[]{"STATE_STEP", "STATE_WORDS", "STATE_EN", "STATE_HI", "STATE_TA",
                "STATE_MOBILE", "STATE_ACCESS", "STATE_BATTERY", "STATE_STYLE"}) {
            assertTrue("Missing saved-state key " + key, firstRun.contains(key));
        }
        assertTrue(firstRun.contains("MayaFirstRunLogic.firstTaskText(firstWords"));

        // Item 6: no progress header at FIRST; composer pill with inline send arrow.
        int headerGate = firstRun.indexOf("if (step != MayaFirstRunLogic.FIRST)");
        int progressRef = firstRun.indexOf("R.string.maya_first_progress");
        assertTrue(headerGate >= 0 && progressRef > headerGate);
        assertTrue(firstRun.contains("MayaLook.roundIconButton(this, s, \"send\""));
        assertTrue(firstRun.contains("MayaLook.pill(this, s.p.card, s.p.line2, 30)"));

        // Item 7/10: Maya dialog styling, readiness check, then the same send path as Home.
        assertFalse(firstRun.contains("new AlertDialog.Builder("));
        assertFalse(firstRun.contains("new android.app.AlertDialog.Builder("));
        assertTrue(firstRun.contains("MayaDialog.builder(this, s)"));
        assertTrue(firstRun.contains("MayaChats.homeDraft(this)"));
        assertTrue(firstRun.contains("MayaFirstRunLogic.firstTaskAction("));
        int ready = firstRun.indexOf("MayaChats.homeDraft(this)");
        int send = firstRun.indexOf("MayaChats.sendRequest(this, text)");
        assertTrue("First task sends after the readiness check", ready >= 0 && send > ready);
        assertTrue(firstRun.contains("MayaChats.SendResult result = MayaChats.sendRequest(this, text)"));
        assertFalse("First task no longer opens a draft chat without sending",
                firstRun.contains("chat.putExtra(\"draft\", text)"));
        assertTrue("First task lands on the new Home",
                firstRun.contains("new Intent(this, MayaHomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)"));

        // Own account cancels the free download flag before opening connections.
        int clearFlag = firstRun.indexOf("putBoolean(MayaFirstRunDownload.STARTED_FREE_KEY, false)");
        int ownAccount = firstRun.indexOf("R.string.maya_first_own_account");
        int addConnection = firstRun.indexOf("AddConnectionActivity.class", ownAccount < 0 ? 0 : ownAccount);
        assertTrue("Own account clears the free-download flag", clearFlag >= 0 && ownAccount >= 0
                && clearFlag > ownAccount && addConnection > clearFlag);
        assertTrue(home.contains("MayaFirstRunLogic.firstRunGate(Prefs.onboarded(this), new SetupState(this).count())"));
    }
}
