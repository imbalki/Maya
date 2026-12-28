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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MayaHomeLogicTest {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    private static File repoFile(String relative) {
        File direct = new File(relative);
        if (direct.isFile()) return direct;
        return new File("app/" + relative);
    }

    private static Document parseXml(String relative) throws Exception {
        File file = repoFile(relative);
        assertTrue(relative + " not found from " + new File(".").getAbsolutePath(), file.isFile());
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(file);
    }

    @Test
    public void styleFallsBackToTalkForUnknownValues() {
        assertEquals(MayaHomeLogic.Style.TALK, MayaHomeLogic.style(null));
        assertEquals(MayaHomeLogic.Style.TALK, MayaHomeLogic.style("unknown"));
        assertEquals(MayaHomeLogic.Style.TALK, MayaHomeLogic.style("talk"));
        assertEquals(MayaHomeLogic.Style.CHAT, MayaHomeLogic.style("chat"));
        assertEquals(MayaHomeLogic.Style.CARDS, MayaHomeLogic.style("cards"));
    }

    @Test
    public void availabilityFollowsPriorityOrder() {
        assertEquals(MayaHomeLogic.Availability.OFFLINE,
                MayaHomeLogic.availability(false, false, false, false, true));
        assertEquals(MayaHomeLogic.Availability.NO_BRAIN,
                MayaHomeLogic.availability(false, true, false, false, true));
        assertEquals(MayaHomeLogic.Availability.NO_BRAIN,
                MayaHomeLogic.availability(true, false, false, true, false));
        assertEquals(MayaHomeLogic.Availability.NO_ACCESS,
                MayaHomeLogic.availability(true, false, true, false, true));
        assertEquals(MayaHomeLogic.Availability.FREE_BUSY,
                MayaHomeLogic.availability(true, false, true, true, true));
        assertEquals(MayaHomeLogic.Availability.READY,
                MayaHomeLogic.availability(true, false, true, true, false));
        assertEquals(MayaHomeLogic.Availability.READY,
                MayaHomeLogic.availability(false, true, true, true, false));
    }

    @Test
    public void sendEnabledOnlyWhenReadyOrFreeBusyWithNonBlankDraft() {
        assertFalse(MayaHomeLogic.canSend(MayaHomeLogic.Availability.READY, null));
        assertFalse(MayaHomeLogic.canSend(MayaHomeLogic.Availability.READY, "   "));
        assertTrue(MayaHomeLogic.canSend(MayaHomeLogic.Availability.READY, "Open settings"));
        assertTrue(MayaHomeLogic.canSend(MayaHomeLogic.Availability.FREE_BUSY, "Try again"));
        assertFalse(MayaHomeLogic.canSend(MayaHomeLogic.Availability.OFFLINE, "Hello"));
        assertFalse(MayaHomeLogic.canSend(MayaHomeLogic.Availability.NO_BRAIN, "Hello"));
        assertFalse(MayaHomeLogic.canSend(MayaHomeLogic.Availability.NO_ACCESS, "Hello"));
    }

    @Test
    public void dictatedDraftPreservesExistingTextAndSpacing() {
        assertEquals("Existing", MayaHomeLogic.dictatedDraft("Existing", null));
        assertEquals("Existing", MayaHomeLogic.dictatedDraft("Existing", "   "));
        assertEquals("Hello", MayaHomeLogic.dictatedDraft("", "Hello"));
        assertEquals("Hello", MayaHomeLogic.dictatedDraft("   ", "Hello"));
        assertEquals("Dear friend call me", MayaHomeLogic.dictatedDraft("Dear friend", "call me"));
        assertEquals("Dear friend call me", MayaHomeLogic.dictatedDraft("Dear friend ", "call me"));
    }

    @Test
    public void greetingMatchesTimeOfDay() {
        assertEquals(MayaHomeLogic.Greeting.MORNING, MayaHomeLogic.greeting(0));
        assertEquals(MayaHomeLogic.Greeting.MORNING, MayaHomeLogic.greeting(11));
        assertEquals(MayaHomeLogic.Greeting.AFTERNOON, MayaHomeLogic.greeting(12));
        assertEquals(MayaHomeLogic.Greeting.AFTERNOON, MayaHomeLogic.greeting(17));
        assertEquals(MayaHomeLogic.Greeting.EVENING, MayaHomeLogic.greeting(18));
        assertEquals(MayaHomeLogic.Greeting.EVENING, MayaHomeLogic.greeting(23));
    }

    @Test
    public void columnsAdaptForLargeTextAndNarrowScreens() {
        assertFalse(MayaHomeLogic.compact(1.0f, 411));
        assertTrue(MayaHomeLogic.compact(1.6f, 411));
        assertTrue(MayaHomeLogic.compact(2.0f, 411));
        assertTrue(MayaHomeLogic.compact(1.0f, 320));
        assertEquals(2, MayaHomeLogic.cardColumns(1.0f, 411));
        assertEquals(1, MayaHomeLogic.cardColumns(2.0f, 411));
        assertEquals(1, MayaHomeLogic.cardColumns(1.0f, 320));
        assertEquals(4, MayaHomeLogic.addColumns(1.0f, 411));
        assertEquals(2, MayaHomeLogic.addColumns(2.0f, 411));
        assertEquals(2, MayaHomeLogic.addColumns(1.0f, 320));
    }

    @Test
    public void sheetMaxHeightIsCappedAt88Percent() {
        assertEquals(0, MayaHomeLogic.sheetMaxHeightPx(0));
        assertEquals(0, MayaHomeLogic.sheetMaxHeightPx(-100));
        assertEquals(880, MayaHomeLogic.sheetMaxHeightPx(1000));
    }

    @Test
    public void draftRoutingAndTargetValidation() {
        assertTrue(MayaHomeLogic.isValidTarget(true, false, false));
        assertFalse(MayaHomeLogic.isValidTarget(false, false, false));
        assertFalse(MayaHomeLogic.isValidTarget(true, true, false));
        assertFalse(MayaHomeLogic.isValidTarget(true, false, true));

        assertEquals("draft", MayaHomeLogic.pickDraftTarget("draft", "visible", true));
        assertEquals("visible", MayaHomeLogic.pickDraftTarget("draft", "visible", false));
        assertEquals("visible", MayaHomeLogic.pickDraftTarget(null, "visible", true));

        assertEquals("draft", MayaHomeLogic.attachmentTarget("draft", "visible", false));
        assertEquals("visible", MayaHomeLogic.attachmentTarget(null, "visible", false));
        assertNull(MayaHomeLogic.attachmentTarget("draft", "visible", true));

        assertTrue(MayaHomeLogic.shouldChooseCurrentChat(MayaHomeLogic.Style.CHAT, "", null));
        assertFalse(MayaHomeLogic.shouldChooseCurrentChat(MayaHomeLogic.Style.CHAT, "Hi", null));
        assertFalse(MayaHomeLogic.shouldChooseCurrentChat(MayaHomeLogic.Style.CHAT, "", "c1"));
        assertFalse(MayaHomeLogic.shouldChooseCurrentChat(MayaHomeLogic.Style.TALK, "", null));

        assertTrue(MayaHomeLogic.shouldClearDraftAfterHandoff(true, "Hello"));
        assertFalse(MayaHomeLogic.shouldClearDraftAfterHandoff(false, "Hello"));
        assertFalse(MayaHomeLogic.shouldClearDraftAfterHandoff(true, ""));
    }

    @Test
    public void micSettingsRedirectClearsWhenPermissionGranted() {
        assertTrue(MayaHomeLogic.shouldResetSettingsAction(true, true));
        assertFalse(MayaHomeLogic.shouldResetSettingsAction(false, true));
        assertFalse(MayaHomeLogic.shouldResetSettingsAction(true, false));
    }

    @Test
    public void appendSuggestionNeverDropsExistingText() {
        assertEquals("Play music", MayaHomeLogic.appendSuggestion("", "Play music"));
        assertEquals("Play music", MayaHomeLogic.appendSuggestion(null, "Play music"));
        assertEquals("First\nSecond", MayaHomeLogic.appendSuggestion("First", "Second"));
        assertEquals("First", MayaHomeLogic.appendSuggestion("First", ""));
    }

    @Test
    public void voicePermissionWaitPreservesBeforeSpeechUntilSessionEnds() {
        // Permission wait emits READY before listening starts: keep the words typed before the tap.
        assertFalse(MayaHomeLogic.shouldClearBeforeSpeech(null, TapToTalk.State.READY));
        assertFalse(MayaHomeLogic.shouldClearBeforeSpeech(TapToTalk.State.READY, TapToTalk.State.READY));
        assertFalse(MayaHomeLogic.voiceCanDictate(null, TapToTalk.State.READY));
        // A real session starts: keep until it finishes.
        assertFalse(MayaHomeLogic.shouldClearBeforeSpeech(TapToTalk.State.READY, TapToTalk.State.LISTENING));
        assertFalse(MayaHomeLogic.shouldClearBeforeSpeech(TapToTalk.State.LISTENING, TapToTalk.State.HEARD));
        assertFalse(MayaHomeLogic.shouldClearBeforeSpeech(TapToTalk.State.HEARD, TapToTalk.State.WORKING));
        assertTrue(MayaHomeLogic.voiceCanDictate(TapToTalk.State.READY, TapToTalk.State.LISTENING));
        assertTrue(MayaHomeLogic.voiceCanDictate(TapToTalk.State.WORKING, TapToTalk.State.READY));
        // Finishing a started session, cancelling or failing clears it.
        assertTrue(MayaHomeLogic.shouldClearBeforeSpeech(TapToTalk.State.WORKING, TapToTalk.State.READY));
        assertTrue(MayaHomeLogic.shouldClearBeforeSpeech(TapToTalk.State.LISTENING, TapToTalk.State.READY));
        assertTrue(MayaHomeLogic.shouldClearBeforeSpeech(TapToTalk.State.READY, TapToTalk.State.MIC_DENIED));
        assertTrue(MayaHomeLogic.shouldClearBeforeSpeech(TapToTalk.State.READY, TapToTalk.State.ERROR));
        assertTrue(MayaHomeLogic.shouldClearBeforeSpeech(TapToTalk.State.LISTENING, null));
        assertFalse(MayaHomeLogic.voiceCanDictate(TapToTalk.State.READY, TapToTalk.State.MIC_DENIED));
    }

    @Test
    public void newChatWithDraftHandsOffOnlyTiedWords() {
        assertNull(MayaHomeLogic.newChatDraftTarget(null, "c1", "c2", true));
        assertNull(MayaHomeLogic.newChatDraftTarget("", "c1", "c2", true));
        assertEquals("c1", MayaHomeLogic.newChatDraftTarget("Hi", "c1", "c2", true));
        assertEquals("c2", MayaHomeLogic.newChatDraftTarget("Hi", null, "c2", true));
        assertNull(MayaHomeLogic.newChatDraftTarget("Hi", "c1", "c2", false));
        assertNull(MayaHomeLogic.newChatDraftTarget("Hi", null, null, true));
    }

    @Test
    public void homeMarksViewingOnlyForChatStyleWhileResumed() {
        assertEquals("c1", MayaHomeLogic.viewedChat(MayaHomeLogic.Style.CHAT, "c1", true));
        assertNull(MayaHomeLogic.viewedChat(MayaHomeLogic.Style.CHAT, "c1", false));
        assertNull(MayaHomeLogic.viewedChat(MayaHomeLogic.Style.TALK, "c1", true));
        assertNull(MayaHomeLogic.viewedChat(MayaHomeLogic.Style.CARDS, "c1", true));
        assertNull(MayaHomeLogic.viewedChat(MayaHomeLogic.Style.CHAT, null, true));
        assertNull(MayaHomeLogic.viewedChat(MayaHomeLogic.Style.CHAT, "", true));
    }

    @Test
    public void homeSourceGuardsForVoiceDraftViewingAndInstallResume() throws Exception {
        String home = new String(Files.readAllBytes(
                repoFile("src/main/java/app/maya/MayaHomeActivity.java").toPath()), StandardCharsets.UTF_8);
        int start = home.indexOf("private void handleIntent(Intent intent)");
        int end = home.indexOf("protected void onResume()", start);
        assertTrue(start >= 0 && end > start);
        String handle = home.substring(start, end);
        assertFalse("New chat must not redirect to the chat management list",
                handle.contains("MayaChatListActivity"));
        assertTrue(handle.contains("MayaHomeLogic.newChatDraftTarget("));
        assertTrue(handle.contains("MayaChats.keepDraftForChat("));

        assertTrue(home.contains("MayaChats.setViewing(this, viewingId, true)"));
        assertTrue(home.contains("MayaChats.setViewing(this, viewingId, false)"));
        assertTrue(home.contains("MayaHomeLogic.viewedChat("));
        assertTrue(home.contains("MayaHomeLogic.shouldClearBeforeSpeech("));
        assertTrue(home.contains("MayaHomeLogic.voiceCanDictate("));
        assertTrue(home.contains("MayaFirstRunDownload.maybeResume(this"));
        assertTrue(home.contains("MayaLook.input(this, look"));
        assertFalse(home.contains("new EditText("));
    }

    @Test
    public void homeStringsExistAndAddMenuMatchesOwnerDecision() throws Exception {
        Document doc = parseXml("src/main/res/values/strings_maya_screens.xml");
        Map<String, String> strings = new HashMap<>();
        NodeList nodes = doc.getElementsByTagName("string");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            strings.put(el.getAttribute("name"), el.getTextContent());
        }

        Pattern ref = Pattern.compile("R\\.string\\.([a-z0-9_]+)");
        Set<String> missing = new HashSet<>();
        for (String path : new String[]{
                "src/main/java/app/maya/MayaHomeActivity.java",
                "src/main/java/app/maya/MayaHomeLogic.java"
        }) {
            String src = new String(Files.readAllBytes(repoFile(path).toPath()), StandardCharsets.UTF_8);
            Matcher m = ref.matcher(src);
            while (m.find()) {
                String name = m.group(1);
                if (!strings.containsKey(name)) missing.add(name);
            }
        }
        assertTrue("Missing strings in strings_maya_screens.xml: " + missing, missing.isEmpty());

        String doScreenSub = strings.get("maya_home_do_screen_sub");
        assertTrue(doScreenSub != null && !doScreenSub.trim().isEmpty());
        String lower = doScreenSub.toLowerCase();
        assertFalse(lower.contains("points, you tap"));
        assertFalse(lower.contains("maya points"));
    }

    @Test
    public void allChatsEntryExistsOnActivityTabAndHomeMenu() throws Exception {
        Document doc = parseXml("src/main/res/values/strings_maya_screens.xml");
        Map<String, String> strings = new HashMap<>();
        NodeList nodes = doc.getElementsByTagName("string");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            strings.put(el.getAttribute("name"), el.getTextContent());
        }
        assertEquals("All chats", strings.get("maya_home_all_chats"));
        assertEquals("Open, search or delete old chats", strings.get("maya_all_chats_sub"));

        String activity = new String(Files.readAllBytes(
                repoFile("src/main/java/app/maya/MayaActivityActivity.java").toPath()), StandardCharsets.UTF_8);
        assertTrue(activity.contains("R.string.maya_home_all_chats"));
        assertTrue(activity.contains("R.string.maya_all_chats_sub"));
        assertTrue(activity.contains("MayaChatListActivity.class"));
        int footerStart = activity.indexOf("private View buildLiveSessionsFooter()");
        int allCard = activity.indexOf("private View buildAllChatsCard()", footerStart);
        assertTrue(footerStart >= 0 && allCard > footerStart);
        String footer = activity.substring(footerStart, allCard);
        int footerChats = footer.indexOf("buildAllChatsCard()");
        int footerLive = footer.indexOf("buildLiveSessionsCard()");
        assertTrue("All chats sits above Live sessions in the Activity footer",
                footerChats >= 0 && footerLive > footerChats);
        int emptyStart = activity.indexOf("private View buildEmptyView()");
        int emptyEnd = activity.indexOf("private View buildLiveSessionsFooter()", emptyStart);
        assertTrue(emptyStart >= 0 && emptyEnd > emptyStart);
        String empty = activity.substring(emptyStart, emptyEnd);
        int emptyChats = empty.indexOf("buildAllChatsCard()");
        int emptyLive = empty.indexOf("buildLiveSessionsCard()");
        assertTrue("All chats sits above Live sessions when Activity is empty",
                emptyChats >= 0 && emptyLive > emptyChats);

        String home = new String(Files.readAllBytes(
                repoFile("src/main/java/app/maya/MayaHomeActivity.java").toPath()), StandardCharsets.UTF_8);
        int stylesStart = home.indexOf("private void showStyles()");
        int stylesEnd = home.indexOf("private void showAdd()", stylesStart);
        assertTrue(stylesStart >= 0 && stylesEnd > stylesStart);
        String styles = home.substring(stylesStart, stylesEnd);
        int lastStyleRow = styles.indexOf("content.addView(row);");
        int menuChats = styles.indexOf("MayaChatListActivity.class");
        assertTrue("All chats row follows the three styles in the Home menu",
                lastStyleRow >= 0 && menuChats > lastStyleRow);
        assertTrue(styles.contains("R.string.maya_home_all_chats"));
        assertTrue(styles.contains("R.string.maya_all_chats_sub"));
    }

    @Test
    public void launcherAndOldLinksLandOnMayaHome() throws Exception {
        Document doc = parseXml("src/main/AndroidManifest.xml");
        Element mainAlias = null;
        Element onboardingAlias = null;
        NodeList aliases = doc.getElementsByTagName("activity-alias");
        for (int i = 0; i < aliases.getLength(); i++) {
            Element alias = (Element) aliases.item(i);
            String name = alias.getAttributeNS(ANDROID, "name");
            if (".MainActivity".equals(name)) mainAlias = alias;
            if (".OnboardingActivity".equals(name)) onboardingAlias = alias;
        }
        assertNotNull(".MainActivity launcher alias missing", mainAlias);
        assertEquals(".MayaHomeActivity", mainAlias.getAttributeNS(ANDROID, "targetActivity"));
        assertEquals("true", mainAlias.getAttributeNS(ANDROID, "exported"));
        boolean launcherAction = false, launcherCategory = false, shortcuts = false;
        NodeList children = mainAlias.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (!(children.item(i) instanceof Element)) continue;
            Element child = (Element) children.item(i);
            if ("meta-data".equals(child.getTagName())
                    && "android.app.shortcuts".equals(child.getAttributeNS(ANDROID, "name"))) {
                shortcuts = true;
            }
            if (!"intent-filter".equals(child.getTagName())) continue;
            NodeList filter = child.getChildNodes();
            for (int j = 0; j < filter.getLength(); j++) {
                if (!(filter.item(j) instanceof Element)) continue;
                Element el = (Element) filter.item(j);
                if ("action".equals(el.getTagName())
                        && "android.intent.action.MAIN".equals(el.getAttributeNS(ANDROID, "name"))) {
                    launcherAction = true;
                }
                if ("category".equals(el.getTagName())
                        && "android.intent.category.LAUNCHER".equals(el.getAttributeNS(ANDROID, "name"))) {
                    launcherCategory = true;
                }
            }
        }
        assertTrue("Launcher alias needs MAIN", launcherAction);
        assertTrue("Launcher alias needs LAUNCHER", launcherCategory);
        assertTrue("Launcher alias keeps shortcuts metadata", shortcuts);

        assertNotNull(".OnboardingActivity alias missing", onboardingAlias);
        assertEquals(".MayaFirstRunActivity", onboardingAlias.getAttributeNS(ANDROID, "targetActivity"));

        File dir = new File("src/main/java/app/maya");
        if (!dir.isDirectory()) dir = new File("app/src/main/java/app/maya");
        File[] files = dir.listFiles((d, name) -> name.endsWith(".java"));
        assertNotNull("Java source directory missing", files);
        for (File file : files) {
            String src = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            assertFalse(file.getName() + " still launches the old MainActivity",
                    src.contains("MainActivity.class"));
        }
        for (String file : new String[]{"AssistActivity.java", "Backup.java", "Bubble.java",
                "ControlIndicator.java", "HiddenNotice.java", "MayaActivityActivity.java",
                "MayaFirstRunActivity.java", "MayaYouActivity.java", "OnboardingActivity.java",
                "ShareActivity.java", "ShortcutActivity.java", "Triggers.java", "Updates.java", "Ui.java"}) {
            String src = new String(Files.readAllBytes(repoFile("src/main/java/app/maya/" + file).toPath()),
                    StandardCharsets.UTF_8);
            assertTrue(file + " should open MayaHomeActivity", src.contains("MayaHomeActivity"));
        }

        String home = new String(Files.readAllBytes(
                repoFile("src/main/java/app/maya/MayaHomeActivity.java").toPath()), StandardCharsets.UTF_8);
        int start = home.indexOf("private void handleIntent(Intent intent)");
        int end = home.indexOf("@Override protected void onResume()", start);
        assertTrue(start >= 0 && end > start);
        String handle = home.substring(start, end);
        assertTrue(handle.contains("intent.getBooleanExtra(\"newChat\", false)"));
        assertTrue(handle.contains("intent.getBooleanExtra(\"askMic\", false)"));
        assertTrue(handle.contains("intent.getBooleanExtra(\"update\", false)"));
        assertTrue(handle.contains("MainActivity.reopenLeftChat(this, intent)"));
        assertTrue(home.contains("if (Prefs.onboarded(this)) handleIntent(intent)"));
        assertTrue(home.contains("MayaFirstRunLogic.firstRunGate(Prefs.onboarded(this), new SetupState(this).count())"));

        String firstRun = new String(Files.readAllBytes(
                repoFile("src/main/java/app/maya/MayaFirstRunActivity.java").toPath()), StandardCharsets.UTF_8);
        assertTrue(firstRun.contains("getIntent().getBooleanExtra(\"again\", false)"));
        assertTrue(firstRun.contains("step = MayaFirstRunLogic.BRAIN"));
    }

    @Test
    public void manifestRoutesLauncherAliasToMayaHome() throws Exception {
        Document doc = parseXml("src/main/AndroidManifest.xml");
        Set<String> activities = new HashSet<>();
        NodeList activityNodes = doc.getElementsByTagName("activity");
        for (int i = 0; i < activityNodes.getLength(); i++) {
            activities.add(((Element) activityNodes.item(i)).getAttributeNS(ANDROID, "name"));
        }
        assertTrue(activities.contains(".MayaHomeActivity"));
        assertTrue(activities.contains(".MayaChatListActivity"));

        boolean foundAlias = false;
        NodeList aliases = doc.getElementsByTagName("activity-alias");
        for (int i = 0; i < aliases.getLength(); i++) {
            Element alias = (Element) aliases.item(i);
            if (!".MainActivity".equals(alias.getAttributeNS(ANDROID, "name"))) continue;
            foundAlias = true;
            assertEquals(".MayaHomeActivity", alias.getAttributeNS(ANDROID, "targetActivity"));
            assertEquals("true", alias.getAttributeNS(ANDROID, "exported"));
        }
        assertTrue(".MainActivity alias missing", foundAlias);
    }

    @Test
    public void homeShowsWhatCameOfTheLastRequest() {
        MayaChats.EntryKind u = MayaChats.EntryKind.USER, m = MayaChats.EntryKind.MAYA, st = MayaChats.EntryKind.STEP,
                n = MayaChats.EntryKind.NOTE, e = MayaChats.EntryKind.ERROR;
        assertEquals(3, MayaHomeLogic.answerIndex(java.util.Arrays.asList(u, m, u, m), java.util.Arrays.asList("a", "old", "b", "391"), false));
        assertEquals("not the answer to an earlier one", -1, MayaHomeLogic.answerIndex(java.util.Arrays.asList(u, m, u), java.util.Arrays.asList("a", "old", "b"), false));
        assertEquals("steps and empty lines are passed over", 1, MayaHomeLogic.answerIndex(java.util.Arrays.asList(u, m, st, m), java.util.Arrays.asList("a", "Done", "tap", " "), false));
        assertEquals("why it didn't work", 2, MayaHomeLogic.answerIndex(java.util.Arrays.asList(u, n, n), java.util.Arrays.asList("a", "Checking", "Try again"), false));
        assertEquals(1, MayaHomeLogic.answerIndex(java.util.Arrays.asList(u, e), java.util.Arrays.asList("a", "No internet"), false));
        assertEquals("cut off", 1, MayaHomeLogic.answerIndex(java.util.Arrays.asList(u, st), java.util.Arrays.asList("a", "Android closed Maya"), false));
        assertEquals("still working", -1, MayaHomeLogic.answerIndex(java.util.Arrays.asList(u, st), java.util.Arrays.asList("a", "tap"), true));
        assertEquals(-1, MayaHomeLogic.answerIndex(java.util.Collections.<MayaChats.EntryKind>emptyList(), java.util.Collections.<String>emptyList(), false));
        assertEquals("a live voice ended note does not replace the last real answer", 1,
                MayaHomeLogic.answerIndex(java.util.Arrays.asList(u, m, n),
                        java.util.Arrays.asList("a", "Done", "Live voice ended."), false));
        assertEquals("live voice notes are skipped when no real answer exists", -1,
                MayaHomeLogic.answerIndex(java.util.Arrays.asList(u, n),
                        java.util.Arrays.asList("a", "Live voice is on. Talk: Maya hears you."), false));
    }

    @Test
    public void answerCardShowsPlainReadableTextWithoutRawMarks() throws Exception {
        assertEquals("Here is bold and OpenRouter.",
                MayaHomeLogic.plainAnswer("Here is **bold** and [OpenRouter](https://openrouter.ai)."));
        assertEquals("Title\nA \u00b7 B\n1 \u00b7 2",
                MayaHomeLogic.plainAnswer("## Title\n| A | B |\n|---|---|\n| 1 | 2 |"));
        assertEquals("Use code and a link name.",
                MayaHomeLogic.plainAnswer("Use `code` and a [link name](https://example.com)."));
        assertEquals("Italic work.", MayaHomeLogic.plainAnswer("Italic *work*."));
        assertEquals("", MayaHomeLogic.plainAnswer(null));
        assertFalse(MayaHomeLogic.isLiveVoiceNote("Done"));
        assertTrue(MayaHomeLogic.isLiveVoiceNote("Live voice ended: the screen went off"));
        String home = new String(Files.readAllBytes(
                repoFile("src/main/java/app/maya/MayaHomeActivity.java").toPath()), StandardCharsets.UTF_8);
        assertTrue("Home uses the plain helper on the answer card",
                home.contains("MayaHomeLogic.plainAnswer(answer.text)"));
        assertTrue("Home turns off the focused-root highlight",
                home.contains("root.setDefaultFocusHighlightEnabled(false)"));
    }
}
