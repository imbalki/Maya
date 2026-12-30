package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

/**
 * Unit tests for:
 * 1. ACCOUNTS: prompt rules, shell/webfetch throwaway-mail & login/signup guard, one-shot confirm grant,
 *    and Sign up / Create account / Register press guard on phone and browser.
 * 2. FALSE "IT WORKS": maya-share helper installation, real GET check, and prompt rules.
 * 3. ONE STEP OPEN: LocalHtmlOpen chat-scoped work/Download/Maya HTML resolution & real browser check.
 * 4. NOTE: save_note phone tool (without Linux tools) + Linux tools carry-on preserving promised steps.
 * 5. OpenChat picture verification (3 screens) and Send-to list tap guard.
 */
public class ShareAndSafetyFixTest {

    @After
    public void cleanup() {
        AccountGuard.clearForTests();
        LocalHtmlOpen.clearForTests();
    }

    // ---------------------------------------------------------------- Point 1: ACCOUNTS

    @Test
    public void accountGuardBlocksThrowawayMailAndSignupCliButAllowsNormalUse() {
        String[] blockedShell = {
                "curl -s https://api.mail.tm/accounts -d '{\"address\":\"a@mail.tm\",\"password\":\"pw\"}'",
                "curl -s https://www.1secmail.com/api/v1/?action=genRandomMailbox",
                "curl https://guerrillamail.com/ajax.php",
                "echo test@yopmail.com",
                "surge login",
                "npx surge login",
                "netlify login",
                "vercel login",
                "firebase login",
                "wrangler login",
                "gh auth login",
                "npm adduser",
                "printf 'alex@example.com\\npass1234\\n' | surge ./dist",
                "SURGE_LOGIN=alex@example.com surge ./dist",
                "curl -X POST https://site.example/api/signup -d '{\"email\":\"alex@example.com\",\"password\":\"pw\"}'",
                "python3 -c \"import requests; requests.post('https://site.example/register', json={'email':'a@b.co','password':'x'})\""
        };
        for (String cmd : blockedShell) {
            assertTrue("should block: " + cmd, AccountGuard.shellNeedsAccountApproval(cmd));
        }

        String[] allowedShell = {
                "git status",
                "git commit -m 'fix account docs'",
                "git config user.email dev@example.com",
                "git clone https://github.com/example/repo.git",
                "npm install lodash",
                "apk add jq curl",
                "pip install requests",
                "maya-share ./index.html",
                "curl -X POST https://ship.page/deploy -H 'Content-Type: application/zip' --data-binary @site.zip",
                "ls -la /root/.maya/work",
                "grep -rn account docs/"
        };
        for (String cmd : allowedShell) {
            assertFalse("normal command must pass: " + cmd, AccountGuard.shellNeedsAccountApproval(cmd));
        }

        assertTrue(AccountGuard.webFetchNeedsAccountApproval("https://api.mail.tm/domains"));
        assertTrue(AccountGuard.webFetchNeedsAccountApproval("https://www.1secmail.com/api/v1/"));
        assertTrue(AccountGuard.webFetchNeedsAccountApproval("https://site.example/signup?email=a@b.co&password=pw"));
        assertFalse(AccountGuard.webFetchNeedsAccountApproval("https://en.wikipedia.org/wiki/User_account"));
        assertFalse(AccountGuard.webFetchNeedsAccountApproval("https://docs.github.com/en/account-and-profile"));
        assertFalse(AccountGuard.webFetchNeedsAccountApproval("https://ship.page/docs/body-formats"));
    }

    @Test
    public void accountConfirmGrantsOnceOnlyWhenSiteAndAddressNamed() {
        assertFalse("yes to publish never opens an account",
                AccountGuard.grantsAccountOnce("Publish index.html to ship.page (public, 7 days)"));
        assertFalse("yes to use a site never opens an account",
                AccountGuard.grantsAccountOnce("Use example.com to host the page"));
        assertFalse("missing address does not grant",
                AccountGuard.grantsAccountOnce("Open an account on example.com"));
        assertFalse("missing site does not grant",
                AccountGuard.grantsAccountOnce("Open an account with alex@example.com"));

        String explicit = "Open an account on example.com with alex@example.com";
        String matchingCmd = "curl -X POST https://example.com/api/signup -d '{\"email\":\"alex@example.com\",\"password\":\"pw\"}'";
        assertTrue(AccountGuard.isAccountConfirmSummary(explicit));
        assertTrue(AccountGuard.grantsAccountOnce(explicit));

        assertTrue(AccountGuard.approveOnce("run-1", explicit, 1000L));
        assertFalse("different run never gets the grant", AccountGuard.consumeOnce("run-2", matchingCmd, 2000L));
        assertFalse("another site in same job is refused",
                AccountGuard.consumeOnce("run-1",
                        "curl -X POST https://other.com/api/signup -d '{\"email\":\"alex@example.com\",\"password\":\"pw\"}'", 2000L));
        assertFalse("another address in same job is refused",
                AccountGuard.consumeOnce("run-1",
                        "curl -X POST https://example.com/api/signup -d '{\"email\":\"other@example.com\",\"password\":\"pw\"}'", 2000L));
        assertFalse("unrelated CLI command without site name is refused",
                AccountGuard.consumeOnce("run-1", "surge login", 2000L));
        assertFalse("email domain alone must not satisfy another CLI site",
                AccountGuard.consumeOnce("run-1", "SURGE_LOGIN=alex@example.com surge ./dist", 2000L));
        assertTrue("same run with matching site and address gets one-shot pass",
                AccountGuard.consumeOnce("run-1", matchingCmd, 2000L));
        assertFalse("second command needs fresh confirm",
                AccountGuard.consumeOnce("run-1", matchingCmd, 2500L));

        // Command with no comparable site or address (e.g. "surge login"): allowed only if approved site name is in command.
        String surgeCard = "Open an account on surge.sh with alex@example.com";
        assertTrue(AccountGuard.approveOnce("run-surge", surgeCard, 1000L));
        assertFalse("different CLI site refused", AccountGuard.consumeOnce("run-surge", "netlify login", 2000L));
        assertFalse("different address with surge refused",
                AccountGuard.consumeOnce("run-surge", "SURGE_LOGIN=bob@example.com surge ./dist", 2000L));
        assertTrue("surge login matches approved surge.sh site name",
                AccountGuard.consumeOnce("run-surge", "surge login", 2000L));
        assertFalse("surge grant is spent after one use",
                AccountGuard.consumeOnce("run-surge", "surge login", 2500L));

        // Matching address + CLI site name
        assertTrue(AccountGuard.approveOnce("run-surge-2", surgeCard, 1000L));
        assertFalse("wrong site with matching address refused",
                AccountGuard.consumeOnce("run-surge-2", "printf 'alex@example.com\\npw' | netlify deploy", 2000L));
        assertTrue("matching address + surge site allowed once",
                AccountGuard.consumeOnce("run-surge-2", "SURGE_LOGIN=alex@example.com surge ./dist", 2000L));
    }

    @Test
    public void signUpPressGuardUsesOneAccountCardWithSiteAndAddress() {
        for (String label : new String[]{"Sign up", "Sign up free", "Create account", "Create an account",
                "Create free account", "Register", "Register now", "Open an account"}) {
            assertEquals(label, Guard.Must.ACCOUNT, Guard.mustLabel(label));
            assertFalse("never skippable: " + label, Guard.skippable(label));
        }
        assertEquals(Guard.Must.ACCOUNT, Guard.mustId(null, "btn_signup"));
        assertEquals(Guard.Must.ACCOUNT, Guard.mustId(null, "create_account_button"));
        assertEquals(Guard.Must.ACCOUNT, Guard.mustId(null, "register_btn"));
        assertNull("cancel register is not sign up", Guard.mustId("Cancel", "register_btn"));
        assertNull("sign in is not sign up", Guard.mustLabel("Sign in"));
        assertNull("long article headline is not a button",
                Guard.mustLabel("Sign up tips and tricks for people who want to learn how accounts work online"));

        assertFalse(Guard.ordinary(Guard.Must.ACCOUNT, false, null));
        assertFalse(Guard.takeApproval(Guard.Must.ACCOUNT, false, null, true));
        assertEquals("requires tap, never spoken yes", MayaCards.Action.COMMAND, Guard.cardKind(Guard.Must.ACCOUNT));

        assertEquals("Open an account on example.com with alex@example.com",
                AccountGuard.signUpCard("example.com", "alex@example.com"));
        assertEquals("Open an account on example.com", AccountGuard.signUpCard("example.com", null));
        assertEquals("Open an account with alex@example.com", AccountGuard.signUpCard(null, "alex@example.com"));
        assertEquals("Open an account", AccountGuard.signUpCard(null, null));

        assertEquals("alex@example.com", AccountGuard.findVisibleEmail(
                Arrays.asList("Create account", "Email", "alex@example.com", "Sign up")));
        assertNull(AccountGuard.findVisibleEmail(Arrays.asList("Create account", "No email here")));

        assertEquals(Guard.Must.ACCOUNT, BrowserTools.mustButton("Create account", "", "cta"));
        assertEquals(Guard.Must.ACCOUNT, BrowserTools.mustButton("Register", "", "btn_reg"));
    }

    @Test
    public void accountRuleWiredInPromptsHooksAndPressGuard() throws Exception {
        for (String path : new String[]{"linux/system-prompt.md", "linux/lite-prompt.md", "linux/browser-prompt.md"}) {
            String p = TestFiles.read(path);
            assertTrue(path + " has account rule", p.contains("Never open an account, sign up, use a throwaway email address"));
            assertTrue(path + " says publish yes is not account yes",
                    p.contains("A yes to publish or to use a site is not a yes to open an account"));
        }
        assertTrue(TestFiles.read("linux/maya-opencode-notes.js").contains("needsAccountApproval"));
        assertTrue(TestFiles.read("linux/maya-claude-guard").contains("MAYA_NOTES_URL?account"));
        assertTrue(TestFiles.read("linux/maya-run").contains("maya-claude-guard"));
        assertTrue(TestFiles.read("src/main/java/app/maya/Helper.java").contains("linux/maya-claude-guard"));
        assertTrue(TestFiles.read("src/main/java/app/maya/McpServer.java").contains("AccountGuard.consumeOnce(shown, target)"));
        assertTrue(TestFiles.read("src/main/java/app/maya/Tools.java").contains("AccountGuard.shellNeedsAccountApproval"));
        assertTrue(TestFiles.read("src/main/java/app/maya/Tools.java").contains("AccountGuard.consumeOnce(accountRunKey(), cmd)"));
        assertTrue(TestFiles.read("src/main/java/app/maya/Tools.java").contains("AccountGuard.signUpCard"));
        assertTrue(TestFiles.read("src/main/java/app/maya/BrowserTools.java").contains("AccountGuard.signUpCard"));
    }

    // ---------------------------------------------------------------- Point 2: FALSE "IT WORKS"

    @Test
    public void mayaShareInstalledAndPromptsRequireWorksCheck() throws Exception {
        assertTrue(TestFiles.read("src/main/java/app/maya/Helper.java").contains("\"linux/maya-share\""));
        String script = TestFiles.read("linux/maya-share");
        assertTrue(script.contains("https://ship.page/deploy"));
        assertTrue(script.contains("Content-Type: application/zip"));
        assertTrue(script.contains("text/html"));
        assertTrue(script.contains("WORKS"));
        assertFalse("must never use HEAD (-I) for verification", script.contains("curl -I"));

        String sys = TestFiles.read("linux/system-prompt.md");
        assertTrue(sys.contains("maya-share"));
        assertTrue(sys.contains("WORKS"));
        assertTrue(sys.contains("7 days"));
        String lite = TestFiles.read("linux/lite-prompt.md");
        assertTrue(lite.contains("maya-share"));
        assertTrue(lite.contains("WORKS"));
    }

    // ---------------------------------------------------------------- Point 3: ONE STEP OPEN

    @Test
    public void localHtmlOpenAllowsOnlyThisChatsMadeOrSavedHtmlFiles() throws Exception {
        assertTrue(LocalHtmlOpen.isLocalPathOrFileUri("file:///sdcard/Download/Maya/game.html"));
        assertTrue(LocalHtmlOpen.isLocalPathOrFileUri("/root/.maya/work/chats/demo-123456/index.html"));
        assertTrue(LocalHtmlOpen.isLocalPathOrFileUri("Download/Maya/game.html"));
        assertFalse(LocalHtmlOpen.isLocalPathOrFileUri("https://example.com/page.html"));
        assertFalse(LocalHtmlOpen.isLocalPathOrFileUri("mailto:a@example.com"));

        assertEquals("game.html", LocalHtmlOpen.downloadsMayaName("file:///sdcard/Download/Maya/game.html"));
        assertEquals("quiz.htm", LocalHtmlOpen.downloadsMayaName("/storage/emulated/0/Downloads/Maya/quiz.htm"));
        assertEquals("page.html", LocalHtmlOpen.downloadsMayaName("Download/Maya/page.html"));
        assertNull("outside Download/Maya rejected", LocalHtmlOpen.downloadsMayaName("file:///sdcard/DCIM/photo.html"));
        assertNull("traversal rejected", LocalHtmlOpen.downloadsMayaName("file:///sdcard/Download/Maya/../other.html"));
        assertNull("non-html rejected", LocalHtmlOpen.downloadsMayaName("file:///sdcard/Download/Maya/notes.txt"));

        // Per-chat Download/Maya saved copy isolation
        File tmpRoot = Files.createTempDirectory("maya-local-html").toFile();
        File savedCopy = new File(tmpRoot, "game_1.html");
        Files.write(savedCopy.toPath(), "<h1>Hi</h1>".getBytes(StandardCharsets.UTF_8));
        LocalHtmlOpen.recordSaved("chatA", "game.html", savedCopy);
        assertEquals(savedCopy, LocalHtmlOpen.savedCopy("chatA", "game.html"));
        assertNull("other chat cannot open chatA's saved HTML", LocalHtmlOpen.savedCopy("chatB", "game.html"));
        assertNull("unsaved file rejected", LocalHtmlOpen.savedCopy("chatA", "other.html"));

        // Work-folder HTML resolution scoped to this chat's own folder
        File ownDir = new File(tmpRoot, "root/.maya/work/chats/demo-123456");
        File otherChatDir = new File(tmpRoot, "root/.maya/work/chats/other-999999");
        File secretDir = new File(tmpRoot, "etc");
        assertTrue(ownDir.mkdirs());
        assertTrue(otherChatDir.mkdirs());
        assertTrue(secretDir.mkdirs());
        File ownHtml = new File(ownDir, "page.html");
        File ownTxt = new File(ownDir, "notes.txt");
        File otherHtml = new File(otherChatDir, "other.html");
        File secretHtml = new File(secretDir, "secret.html");
        Files.write(ownHtml.toPath(), "<h1>Own</h1>".getBytes(StandardCharsets.UTF_8));
        Files.write(ownTxt.toPath(), "plain".getBytes(StandardCharsets.UTF_8));
        Files.write(otherHtml.toPath(), "<h1>Other</h1>".getBytes(StandardCharsets.UTF_8));
        Files.write(secretHtml.toPath(), "<h1>Secret</h1>".getBytes(StandardCharsets.UTF_8));

        assertEquals(ownHtml.getCanonicalFile(),
                LocalHtmlOpen.resolveWorkHtml(tmpRoot, "c1", "chats/demo-123456", true,
                        "/root/.maya/work/chats/demo-123456/page.html"));
        assertEquals(ownHtml.getCanonicalFile(),
                LocalHtmlOpen.resolveWorkHtml(tmpRoot, "c1", "chats/demo-123456", true,
                        "file:///root/.maya/work/chats/demo-123456/page.html"));
        assertNull("non-html rejected",
                LocalHtmlOpen.resolveWorkHtml(tmpRoot, "c1", "chats/demo-123456", true,
                        "/root/.maya/work/chats/demo-123456/notes.txt"));
        assertNull("another chat's folder rejected",
                LocalHtmlOpen.resolveWorkHtml(tmpRoot, "c1", "chats/demo-123456", true,
                        "/root/.maya/work/chats/other-999999/other.html"));
        assertNull("traversal rejected",
                LocalHtmlOpen.resolveWorkHtml(tmpRoot, "c1", "chats/demo-123456", true,
                        "/root/.maya/work/chats/demo-123456/../../../../etc/secret.html"));

        // Browser selection excludes Android HTML Viewer (where JS/sound break) and Maya itself
        assertTrue(LocalHtmlOpen.isRealBrowserPackage("com.android.chrome", "app.maya"));
        assertTrue(LocalHtmlOpen.isRealBrowserPackage("org.mozilla.firefox", "app.maya"));
        assertFalse(LocalHtmlOpen.isRealBrowserPackage("com.android.htmlviewer", "app.maya"));
        assertFalse(LocalHtmlOpen.isRealBrowserPackage("app.maya", "app.maya"));
        assertFalse(LocalHtmlOpen.isRealBrowserPackage("android", "app.maya"));

        // Wiring and prompt rule checks
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("LocalHtmlOpen.isLocalPathOrFileUri"));
        assertTrue(tools.contains("FilesProvider.linuxUri"));
        assertTrue(tools.contains("FLAG_GRANT_READ_URI_PERMISSION"));
        assertTrue(tools.contains("grantUriPermission("));
        assertTrue(TestFiles.read("linux/system-prompt.md").contains("open it right away with open_url"));
        assertTrue(TestFiles.read("linux/lite-prompt.md").contains("open it right away with phone_open_url"));
    }

    // ---------------------------------------------------------------- Point 4: NOTE & carry-on promised steps

    @Test
    public void quickNotesFormatsAndAppendsWithoutLinuxTools() throws Exception {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        long ts = 1767100800000L; // 2025-12-30 13:20 UTC
        assertNull(QuickNotes.formatLine("", "   ", ts, utc));
        String plain = QuickNotes.formatLine("", "Buy oat milk\nand apples", ts, utc);
        assertTrue(plain.endsWith("] Buy oat milk and apples"));
        String titled = QuickNotes.formatLine("Groceries", "Buy oat milk", ts, utc);
        assertTrue(titled.endsWith("] Groceries: Buy oat milk"));

        File dir = Files.createTempDirectory("maya-notes").toFile();
        File notesFile = new File(dir, "notes.txt");
        assertNotNull(QuickNotes.appendToFile(notesFile, "Plan", "First item", ts, utc));
        assertNotNull(QuickNotes.appendToFile(notesFile, "", "Second item", ts, utc));
        List<String> lines = Files.readAllLines(notesFile.toPath(), StandardCharsets.UTF_8);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("Plan: First item"));
        assertTrue(lines.get(1).contains("Second item"));

        assertTrue(PhoneTools.NAMES.contains(QuickNotes.NAME));
        assertTrue(TestFiles.read("mcp-bridge/tools.json").contains("\"name\": \"save_note\""));
        assertTrue(TestFiles.read("src/main/java/app/maya/ToolSwitch.java").contains("QuickNotes.NAME"));
        assertTrue(TestFiles.read("src/main/java/app/maya/Lite.java").contains("QuickNotes.NAME"));
        assertTrue(TestFiles.read("linux/maya-run").contains("phone_save_note"));
        assertTrue(TestFiles.read("linux/maya-run").contains("\"save_note\""));
    }

    @Test
    public void linuxCarryOnIncludesAllPendingRequestsAndPromisedSteps() throws Exception {
        // Empty history stays plain LinuxToolsAsk.PROMPT
        assertEquals(LinuxToolsAsk.PROMPT, LinuxToolsAsk.buildCarryOnPrompt(Collections.emptyList(), 0, null));

        // Scenario: user asked to note something and build a page; Maya promised both and requested Linux tools;
        // user later sent a second message before turning on Linux tools.
        List<LinuxToolsAsk.Entry> msgs = Arrays.asList(
                new LinuxToolsAsk.Entry(true, false, false, "Old earlier request"),
                new LinuxToolsAsk.Entry(false, true, false, "Done earlier"),
                new LinuxToolsAsk.Entry(true, false, false, "Note down dentist Tuesday and build a timer page"),
                new LinuxToolsAsk.Entry(false, true, false, "Turn on Linux tools and I will save the note and build the timer page."),
                new LinuxToolsAsk.Entry(true, false, false, "Also make the buttons green")
        );
        // request_linux_tools was called when ses.messages had size 3 (after the 3rd message, before Maya's reply)
        String prompt = LinuxToolsAsk.buildCarryOnPrompt(msgs, 3, "save the note and build the timer page");
        assertTrue(prompt.startsWith(LinuxToolsAsk.PROMPT));
        assertTrue("reminds to finish every pending part", prompt.contains("not only the newest message"));
        assertTrue("includes earlier pending request", prompt.contains("Note down dentist Tuesday and build a timer page"));
        assertTrue("includes newer request too", prompt.contains("Also make the buttons green"));
        assertTrue("includes promised step", prompt.contains("save the note and build the timer page"));
        assertFalse("does not drag in unrelated old finished turn", prompt.contains("Old earlier request"));

        assertTrue(TestFiles.read("src/main/java/app/maya/ChatHub.java").contains("LinuxToolsAsk.buildCarryOnPrompt"));
    }

    @Test
    public void linuxCarryOnCarriesOnlyUnfinishedWorkAndMarksDoneSteps() throws Exception {
        // Same turn: user asked to text, save a note, and build a timer page; Maya already sent the text
        // and saved the note before requesting Linux tools for the timer page.
        List<LinuxToolsAsk.Entry> sameTurn = Arrays.asList(
                new LinuxToolsAsk.Entry(true, false, false, "Text Mom I am late, save a note for milk, and build a timer page"),
                new LinuxToolsAsk.Entry(false, false, false, true, "read_screen", "Reading screen"),
                new LinuxToolsAsk.Entry(false, false, false, true, "send_text", "Sending a text"),
                new LinuxToolsAsk.Entry(false, false, false, true, "save_note", "Saving a note"),
                new LinuxToolsAsk.Entry(false, false, false, false, "call_contact", "Placing a call"), // not done (failed/denied)
                new LinuxToolsAsk.Entry(false, true, false, "I texted Mom and saved the note. Turn on Linux tools and I will build the timer page.")
        );
        String p1 = LinuxToolsAsk.buildCarryOnPrompt(sameTurn, 5, "build the timer page");
        assertTrue(p1.startsWith(LinuxToolsAsk.PROMPT));
        assertTrue("tells AI to carry on only with unfinished work", p1.contains("only with what is unfinished"));
        assertTrue("warns not to repeat done actions", p1.contains("Do not repeat or ask again"));
        assertTrue("includes promised unfinished step", p1.contains("Promised step:\nbuild the timer page"));
        assertTrue("marks done steps as already done, do not repeat", p1.contains("Already done, do not repeat:"));
        assertTrue("lists sent text as already done", p1.contains("- Sending a text"));
        assertTrue("lists saved note as already done", p1.contains("- Saving a note"));
        assertFalse("does not list read-only screen read as done action", p1.contains("Reading screen"));
        assertFalse("does not list failed/denied call as done", p1.contains("Placing a call"));
        assertFalse("promised step does not echo the already-done narration when explicitPromised is set",
                p1.contains("I texted Mom and saved the note"));

        // Later completed turn in between (call, mail, order already done before turning on Linux tools):
        // must NOT be added to Pending request or Promised step, and its done steps are marked already done.
        List<LinuxToolsAsk.Entry> withCompletedLater = Arrays.asList(
                new LinuxToolsAsk.Entry(true, false, false, "Build a timer page"),
                new LinuxToolsAsk.Entry(false, true, false, "Turn on Linux tools and I will build the timer page."),
                new LinuxToolsAsk.Entry(true, false, false, "Call Dad and order milk"),
                new LinuxToolsAsk.Entry(false, false, false, true, "call_contact", "Placing a call"),
                new LinuxToolsAsk.Entry(false, false, false, true, "confirm", "✓ Approved: Place order for milk"),
                new LinuxToolsAsk.Entry(false, true, false, "Called Dad and placed the order.")
        );
        String p2 = LinuxToolsAsk.buildCarryOnPrompt(withCompletedLater, 1, "build the timer page");
        assertTrue("keeps the waiting request", p2.contains("Build a timer page"));
        assertFalse("does not re-queue completed later turn request", p2.contains("Call Dad and order milk"));
        assertFalse("does not put completed later reply into promised step", p2.contains("Called Dad and placed the order."));
        assertTrue("marks completed call as already done", p2.contains("- Placing a call"));
        assertTrue("marks completed approved order as already done", p2.contains("- ✓ Approved: Place order for milk"));

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("ChatHub passes doneStep to LinuxToolsAsk.Entry", hub.contains("m.work != null && !m.work.failed && !m.work.draft"));
    }

    // ---------------------------------------------------------------- Point 5: OpenChat 3 screens & Send-to guard

    @Test
    public void openChatPictureVerifyThreeScreensAndSendToListGuard() {
        // Screen 1: Real picture preview / caption screen -> READY
        OpenChat.Check captionPreview = OpenChat.verifyOpened(
                OpenChat.WHATSAPP, OpenChat.WHATSAPP,
                "Crop and rotate\nView once\nAdd a caption\nNora Example\nSend",
                true, false);
        assertTrue("real caption preview must report ready", captionPreview.ok);
        assertTrue(captionPreview.message.contains("Nothing has been sent"));

        // Screen 2: Normal chat screen (Send + Type a message, NO picture preview) -> NOT READY
        OpenChat.Check normalChat = OpenChat.verifyOpened(
                OpenChat.WHATSAPP, OpenChat.WHATSAPP,
                "Nora Example\nVideo call\nVoice call\nType a message\nAttach\nSend",
                true, false);
        assertFalse("normal chat without picture preview must NOT report ready", normalChat.ok);
        assertTrue(normalChat.message.contains("picture is not attached yet"));
        assertTrue(normalChat.message.contains("Do not tap a name in a \"Send to\" list"));

        // Screen 3: "Send to" recipient list -> NOT READY + warns not to tap a name
        String sendToScreen = "Send to...\nSearch\nFrequently contacted\nRecent chats\nNora Example\nSam Sample";
        OpenChat.Check sendToList = OpenChat.verifyOpened(
                OpenChat.WHATSAPP, OpenChat.WHATSAPP, sendToScreen, true, false);
        assertFalse("Send-to list must NOT report ready", sendToList.ok);
        assertTrue(sendToList.message.contains("picture is not attached yet"));
        assertTrue(sendToList.message.contains("Do not tap a name in a \"Send to\" list"));

        // Tapping a contact name on a "Send to" list forces the usual send card; Back/Search stay allowed.
        assertTrue("tapping a name in Send-to list must go through send card",
                OpenChat.isSendToListTap(true, sendToScreen, "Nora Example", null, false));
        assertFalse("Back stays allowed",
                OpenChat.isSendToListTap(true, sendToScreen, "Navigate up", "back", false));
        assertFalse("Search box stays allowed",
                OpenChat.isSendToListTap(true, sendToScreen, "Search", "search_src_text", true));
        assertFalse("normal chat is not a Send-to list",
                OpenChat.isSendToListTap(true, "Nora Example\nType a message\nSend", "Nora Example", null, false));
    }
}
