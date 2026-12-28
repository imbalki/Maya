package app.maya;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Pure JVM tests for N11 Advanced hub destinations and Team shape/start rules. */
public class MayaAdvancedLogicTest {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    @Test
    public void buildShowsEveryApprovedTileWithAWorkingDestination() {
        assertEquals(3, MayaAdvancedLogic.GROUPS.length);
        assertEquals(11, MayaAdvancedLogic.TILES.length);
        int shown = 0;
        for (MayaAdvancedLogic.Group g : MayaAdvancedLogic.GROUPS) {
            List<MayaAdvancedLogic.Tile> tiles = MayaAdvancedLogic.tilesIn(g, MayaAdvancedLogic.BUILD);
            shown += tiles.size();
            for (MayaAdvancedLogic.Tile t : tiles) {
                MayaAdvancedLogic.Dest d = MayaAdvancedLogic.dest(t, MayaAdvancedLogic.BUILD);
                assertTrue(t.name() + " must open a screen", d.canOpen());
            }
        }
        assertEquals(11, shown);
    }

    @Test
    public void tileOrderMatchesTheApprovedGroups() {
        assertEquals(Arrays.asList(MayaAdvancedLogic.Tile.AGENTS, MayaAdvancedLogic.Tile.TEAMS,
                        MayaAdvancedLogic.Tile.OFFLINE),
                MayaAdvancedLogic.tilesIn(MayaAdvancedLogic.Group.AI, MayaAdvancedLogic.BUILD));
        assertEquals(Arrays.asList(MayaAdvancedLogic.Tile.BACKGROUND, MayaAdvancedLogic.Tile.BROWSER,
                        MayaAdvancedLogic.Tile.APP_RULES),
                MayaAdvancedLogic.tilesIn(MayaAdvancedLogic.Group.PHONE, MayaAdvancedLogic.BUILD));
        assertEquals(Arrays.asList(MayaAdvancedLogic.Tile.CONNECTED, MayaAdvancedLogic.Tile.SKILLS,
                        MayaAdvancedLogic.Tile.TERMINAL, MayaAdvancedLogic.Tile.COMPUTERS,
                        MayaAdvancedLogic.Tile.STORAGE),
                MayaAdvancedLogic.tilesIn(MayaAdvancedLogic.Group.TOOLS, MayaAdvancedLogic.BUILD));
    }

    @Test
    public void thisBuildOpensMayaScreensWhenTheyExistAndBuddyOtherwise() {
        MayaAdvancedLogic.Dest teams = MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.TEAMS, MayaAdvancedLogic.BUILD);
        assertEquals("app.maya.MayaTeamActivity", teams.activity);
        assertNull(teams.page);

        MayaAdvancedLogic.Dest agents = MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.AGENTS, MayaAdvancedLogic.BUILD);
        assertEquals("app.maya.SetupActivity", agents.activity);
        assertEquals("agents", agents.page);

        MayaAdvancedLogic.Dest browser = MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.BROWSER, MayaAdvancedLogic.BUILD);
        assertEquals("app.maya.MayaBrowserSettingsActivity", browser.activity);

        MayaAdvancedLogic.Dest connected = MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.CONNECTED, MayaAdvancedLogic.BUILD);
        assertEquals("app.maya.MayaConnectedActivity", connected.activity);

        MayaAdvancedLogic.Dest skills = MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.SKILLS, MayaAdvancedLogic.BUILD);
        assertEquals("app.maya.MayaSkillsActivity", skills.activity);

        MayaAdvancedLogic.Dest storage = MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.STORAGE, MayaAdvancedLogic.BUILD);
        assertEquals("app.maya.MayaStorageActivity", storage.activity);

        assertEquals("app.maya.OnPhoneActivity",
                MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.OFFLINE, MayaAdvancedLogic.BUILD).activity);
        assertEquals("app.maya.BackgroundActivity",
                MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.BACKGROUND, MayaAdvancedLogic.BUILD).activity);
        assertEquals("app.maya.AppPermissionsActivity",
                MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.APP_RULES, MayaAdvancedLogic.BUILD).activity);
        assertEquals("app.maya.TerminalActivity",
                MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.TERMINAL, MayaAdvancedLogic.BUILD).activity);
        assertEquals("app.maya.OtherDevicesActivity",
                MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.COMPUTERS, MayaAdvancedLogic.BUILD).activity);
    }

    @Test
    public void tileColumnsDropForLargeText() {
        assertEquals(3, MayaAdvancedLogic.tileColumns(1.0f));
        assertEquals(2, MayaAdvancedLogic.tileColumns(1.3f));
        assertEquals(1, MayaAdvancedLogic.tileColumns(2.0f));
        assertEquals(1, MayaAdvancedLogic.tileColumns(2.5f));
        assertTrue(MayaAdvancedLogic.tileColumns(0f) == 3);
    }

    @Test
    public void aTileWithNowhereToGoIsHiddenAndMissingMayaScreensOpenBuddy() {
        MayaAdvancedLogic.Screens none = new MayaAdvancedLogic.Screens(
                false, false, false, false, false, false, false, false, false, false, false);
        assertEquals("app.maya.SetupActivity",
                MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.AGENTS, none).activity);
        assertEquals("agents", MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.AGENTS, none).page);
        assertEquals("app.maya.ChatActivity",
                MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.TEAMS, none).activity);
        assertEquals("app.maya.SetupActivity",
                MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.BROWSER, none).activity);
        assertEquals("background", MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.BROWSER, none).page);
        assertEquals("app.maya.McpServersActivity",
                MayaAdvancedLogic.dest(MayaAdvancedLogic.Tile.CONNECTED, none).activity);
        int shown = 0;
        for (MayaAdvancedLogic.Group g : MayaAdvancedLogic.GROUPS) {
            shown += MayaAdvancedLogic.tilesIn(g, none).size();
        }
        assertEquals(11, shown);
        assertEquals(Collections.emptyList(), MayaAdvancedLogic.tilesIn(null, MayaAdvancedLogic.BUILD));
        assertFalse(MayaAdvancedLogic.dest(null, MayaAdvancedLogic.BUILD).canOpen());
    }

    @Test
    public void shapesMapOntoBuddyStructuresAndDoersStayOffThisScreen() {
        assertEquals(Team.LEAD, MayaAdvancedLogic.structureOf(MayaAdvancedLogic.Shape.SPLIT));
        assertEquals(Team.PIPE, MayaAdvancedLogic.structureOf(MayaAdvancedLogic.Shape.PIPE));
        assertEquals(Team.CHECK, MayaAdvancedLogic.structureOf(MayaAdvancedLogic.Shape.CHECK));
        assertEquals(MayaAdvancedLogic.Shape.SPLIT, MayaAdvancedLogic.shapeOf(Team.LEAD));
        assertEquals(MayaAdvancedLogic.Shape.PIPE, MayaAdvancedLogic.shapeOf(Team.PIPE));
        assertEquals(MayaAdvancedLogic.Shape.CHECK, MayaAdvancedLogic.shapeOf(Team.CHECK));
        assertNull(MayaAdvancedLogic.shapeOf(Team.DOERS));
        assertNull(MayaAdvancedLogic.shapeOf(""));
        assertNull(MayaAdvancedLogic.shapeOf(null));
        assertEquals(MayaAdvancedLogic.Shape.SPLIT, MayaAdvancedLogic.parseShape(null, null));
        assertEquals(MayaAdvancedLogic.Shape.PIPE, MayaAdvancedLogic.parseShape("PIPE", MayaAdvancedLogic.Shape.SPLIT));
        assertEquals(MayaAdvancedLogic.Shape.CHECK, MayaAdvancedLogic.parseShape("nope", MayaAdvancedLogic.Shape.CHECK));
    }

    @Test
    public void startNeedsAMemberAndANewChatWhenTheCurrentOneCannotTakeATeam() {
        assertFalse(MayaAdvancedLogic.startEnabled(0));
        assertTrue(MayaAdvancedLogic.startEnabled(1));
        assertEquals(R.string.maya_team_start_need_helper, MayaAdvancedLogic.startHintRes(0));
        assertEquals(0, MayaAdvancedLogic.startHintRes(1));
        assertFalse(MayaAdvancedLogic.needsNewChat(true, false, false));
        assertTrue(MayaAdvancedLogic.needsNewChat(false, false, false));
        assertTrue(MayaAdvancedLogic.needsNewChat(true, true, false));
        assertTrue(MayaAdvancedLogic.needsNewChat(true, false, true));
        assertTrue(MayaAdvancedLogic.replacePresetMembers(false));
        assertFalse(MayaAdvancedLogic.replacePresetMembers(true));
    }

    @Test
    public void teamUsesTheReusedChatsAgentAndTheDefaultForANewChat() {
        assertEquals("chat-agent", MayaAdvancedLogic.teamAgent(
                true, false, false, false, "chat-agent", "default-agent"));
        assertEquals("chat-agent", MayaAdvancedLogic.teamAgent(
                true, false, false, true, "chat-agent", "default-agent"));
        assertEquals("default-agent", MayaAdvancedLogic.teamAgent(
                true, true, false, false, "chat-agent", "default-agent"));
        assertEquals("default-agent", MayaAdvancedLogic.teamAgent(
                true, false, true, false, "chat-agent", "default-agent"));
        assertEquals("default-agent", MayaAdvancedLogic.teamAgent(
                false, false, false, false, "chat-agent", "default-agent"));
        assertEquals("chat-agent", MayaAdvancedLogic.teamAgent(
                true, false, true, true, "chat-agent", "default-agent"));
        assertEquals("fallback", MayaAdvancedLogic.teamAgent(
                true, false, false, false, "  ", "fallback"));
    }

    @Test
    public void teamStartsInChatWithProtectionAndNoSearchShortcut() throws Exception {
        String team = readSource("MayaTeamActivity.java");
        assertTrue(team.contains("new Intent(this, ChatActivity.class).putExtra(\"id\", chatId)"));
        assertTrue(team.contains("setContentView(MayaProtectedDialog.protect(root))"));
        assertTrue(team.contains("MayaProtectedDialog.show(dialog, body"));
        assertFalse(team.contains("MayaTaskActivity"));
        assertTrue(team.contains("start.setAlpha(enabled ? 1f : 0.5f)"));
        String adv = readSource("MayaAdvancedActivity.java");
        assertTrue(adv.contains("setContentView(MayaProtectedDialog.protect(root))"));
        assertFalse(adv.contains("maya_adv_search"));
        assertFalse(adv.contains("MayaLook.iconButton(this, s, \"search\""));
    }

    private static File mainDir() {
        File dir = new File("src/main");
        if (!dir.isDirectory()) dir = new File("app/src/main");
        return dir;
    }

    private static String readSource(String name) throws Exception {
        File file = new File(mainDir(), "java/app/maya/" + name);
        assertTrue("Missing source: " + file, file.isFile());
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static String readResource(String path) throws Exception {
        File file = new File(mainDir(), "res/" + path);
        assertTrue("Missing resource: " + file, file.isFile());
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void advancedAndTeamHaveNoVersionTwoItemsOrLinks() throws Exception {
        String all = (readResource("values/strings_maya_screens.xml")
                + readSource("MayaAdvancedActivity.java")
                + readSource("MayaTeamActivity.java")
                + readSource("MayaAdvancedLogic.java")).toLowerCase(java.util.Locale.ROOT);
        for (String banned : new String[]{"sarvam", "whisper", "kilo", "hey maya", "missed call",
                "play store", "offline engine", "text back"}) {
            assertFalse("Version 2 item found: " + banned, all.contains(banned));
        }
    }

    @Test
    public void advancedAndTeamWriteOnlyOnATapAndFollowMayaChoices() throws Exception {
        String adv = readSource("MayaAdvancedActivity.java");
        String team = readSource("MayaTeamActivity.java");
        assertTrue("Advanced follows the dark/look style", adv.contains("MayaLook.style(this)"));
        assertTrue("Advanced follows the dark/look style", adv.contains("MayaLook.apply(this)"));
        assertTrue("Team follows the dark/look style", team.contains("MayaLook.style(this)"));
        assertTrue("Team follows the dark/look style", team.contains("MayaLook.apply(this)"));
        for (String src : new String[]{adv, team}) {
            assertFalse("Never writes a Buddy setting on open", src.contains("MayaSettings.set"));
            assertFalse("Never writes a Buddy preference on open", src.contains("Prefs.set"));
        }
        assertFalse("Advanced never touches stored preferences", adv.contains("Prefs."));
        assertTrue("Advanced restores its scroll after rotation", adv.contains("onSaveInstanceState"));
        assertTrue("Advanced restores its scroll after rotation", adv.contains("restoreScroll(root, scrollY)"));
        assertTrue("Advanced drops to fewer tile columns at large text",
                adv.contains("MayaAdvancedLogic.tileColumns(MayaLook.effectiveScale(this, s))"));
        assertTrue("Team saves the draft across rotation", team.contains("onSaveInstanceState"));
        assertTrue("Team saves the draft across rotation",
                team.contains("out.putString(\"team\", team.json().toString())"));
        assertTrue("Team restores its scroll after rotation", team.contains("restoreScroll(root, scrollY)"));
        // Team starts from Buddy's stored current/last team and only starts on the Start tap.
        assertTrue(team.contains("return ses.team.copy();"));
        assertTrue(team.contains("return ses.lastTeam.copy();"));
        assertTrue(team.contains("hub.startTeam(ses, ready)"));
        assertTrue(team.contains("v -> startTeam()"));
    }

    @Test
    public void buddyScreensStayReachableThroughAllSettings() throws Exception {
        String you = readSource("MayaYouActivity.java");
        assertTrue("All settings opens Buddy's full settings",
                you.contains("MayaYouUi.open(this, SetupActivity.class)"));
        assertTrue(you.contains("R.string.maya_you_all_settings"));
        assertTrue("Advanced hub row opens the new hub",
                you.contains("MayaYouUi.open(this, MayaAdvancedActivity.class)"));
        assertTrue(you.contains("MayaSettings.advanced(this)"));
    }

    @Test
    public void helperRowsPutTheLeaderFirstAndRejectEmptyOrTakenNames() {
        List<MayaAdvancedLogic.MemberView> members = Arrays.asList(
                new MayaAdvancedLogic.MemberView("m1", "Finder", "Searches the shops", 0),
                new MayaAdvancedLogic.MemberView("m2", "Checker", "Checks the result", 1));
        List<MayaAdvancedLogic.HelperRow> rows = MayaAdvancedLogic.helperRows("OpenCode", "Plans and answers you", members);
        assertEquals(3, rows.size());
        assertTrue(rows.get(0).leader);
        assertEquals(Team.LEADER, rows.get(0).id);
        assertEquals("OpenCode", rows.get(0).name);
        assertEquals("Finder", rows.get(1).name);
        assertEquals("Checker", rows.get(2).name);
        assertEquals("L", MayaAdvancedLogic.initial("leader"));
        assertEquals("?", MayaAdvancedLogic.initial("  "));
        assertTrue(MayaAdvancedLogic.nameTaken("finder", "m2", members));
        assertFalse(MayaAdvancedLogic.nameTaken("Finder", "m1", members));
        assertFalse(MayaAdvancedLogic.canSaveHelper("  ", "m1", members));
        assertTrue(MayaAdvancedLogic.canSaveHelper("Scout", "m1", members));
        assertEquals("Leader", MayaAdvancedLogic.helperRows("", "", null).get(0).name);
        assertTrue(MayaAdvancedLogic.membersOf(null).isEmpty());
    }

    @Test
    public void youShowsTheAdvancedHubRowOnlyWhileTheSwitchIsOn() {
        assertFalse(MayaYouLogic.youRows(true, true, true, true, true, true, true)
                .contains(MayaYouLogic.YouRow.ADVANCED_TOOLS));
        List<MayaYouLogic.YouRow> on = MayaYouLogic.youRows(true, true, true, true, true, true, true, true);
        assertTrue(on.contains(MayaYouLogic.YouRow.ADVANCED));
        assertEquals(MayaYouLogic.YouRow.ADVANCED_TOOLS, on.get(on.size() - 1));
        assertEquals(MayaYouLogic.YouRow.ADVANCED,
                MayaYouLogic.youRows(false, false, false, false, false, false, false, false).get(1));
    }

    @Test
    public void advancedAndTeamAreInTheManifestAndNotExported() throws Exception {
        File file = new File("src/main/AndroidManifest.xml");
        if (!file.isFile()) file = new File("app/src/main/AndroidManifest.xml");
        assertTrue("AndroidManifest.xml not found", file.isFile());
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        Document doc = factory.newDocumentBuilder().parse(file);
        Map<String, String> activities = new HashMap<>();
        NodeList nodes = doc.getElementsByTagName("activity");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            activities.put(el.getAttributeNS(ANDROID, "name"), el.getAttributeNS(ANDROID, "exported"));
        }
        assertEquals("false", activities.get(".MayaAdvancedActivity"));
        assertEquals("false", activities.get(".MayaTeamActivity"));
        assertNotNull(MayaAdvancedActivity.class);
        assertNotNull(MayaTeamActivity.class);
    }
}
