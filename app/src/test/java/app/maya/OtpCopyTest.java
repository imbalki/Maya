package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.After;
import org.junit.Test;

/** Copy-only one-time codes from SMS. All codes here are made up. */
public class OtpCopyTest {
    private static final String AMAZON = "482917";
    private static final String BANK = "739120";
    private static final long NOW = 1_800_000_000_000L;

    @After
    public void forgetClip() {
        OtpCopy.forgetClip();
    }

    @Test
    public void newestCodeOfTheLastTenMinutes() {
        List<String[]> rows = rows(
                row(NOW - 60_000, "AMZN", "Your Amazon OTP is " + AMAZON + ". Do not share."),
                row(NOW - 11 * 60_000, "AMZN", "Your Amazon OTP is 222222. Do not share."));
        List<OtpCopy.Hit> hits = OtpCopy.hits(rows, NOW);
        assertEquals(1, hits.size());
        OtpCopy.Pick p = OtpCopy.pick(hits, "");
        assertNotNull(p.one);
        assertNull(p.which);
        assertEquals("AMZN", p.one.service);
        assertFalse(OtpCopy.leaksDigits(OtpCopy.cardText(p.one), AMAZON));
        assertFalse(OtpCopy.leaksDigits(OtpCopy.cardText(p.one), "111111"));
        assertFalse(OtpCopy.leaksDigits(OtpCopy.cardText(p.one), "222222"));
    }

    @Test
    public void twoCodesAskWhichNamingSendersNoDigits() {
        List<String[]> rows = rows(
                row(NOW - 30_000, "AMZN", "Your Amazon OTP is " + AMAZON + "."),
                row(NOW - 40_000, "VM-HDFCBK", "HDFC Bank OTP " + BANK + ". Paid Rs 1,250."));
        List<OtpCopy.Hit> hits = OtpCopy.hits(rows, NOW);
        OtpCopy.Pick p = OtpCopy.pick(hits, "");
        assertNull(p.one);
        assertEquals(2, p.which.size());
        List<String> labels = OtpCopy.optionLabels(p.which);
        assertEquals(Arrays.asList("AMZN", "VM-HDFCBK"), labels);
        String q = OtpCopy.whichQuestion(labels);
        assertTrue(q.contains("AMZN") && q.contains("VM-HDFCBK"));
        assertFalse(OtpCopy.leaksDigits(q, AMAZON));
        assertFalse(OtpCopy.leaksDigits(q, BANK));
        assertFalse(OtpCopy.leaksDigits(String.valueOf(labels), AMAZON));
    }

    @Test
    public void unclearSenderAsksWhich() {
        List<String[]> rows = rows(
                row(NOW - 10_000, "+911234567890", "Use " + AMAZON + " to sign in."),
                row(NOW - 20_000, "AMZN", "Your Amazon OTP is " + AMAZON + "."));
        OtpCopy.Pick p = OtpCopy.pick(OtpCopy.hits(rows, NOW), "");
        assertNull("same code from two senders is unclear", p.one);
        assertNotNull(p.which);
        List<String> labels = OtpCopy.optionLabels(p.which);
        assertTrue(labels.contains("a number"));
        assertTrue(labels.contains("AMZN"));
        assertFalse(OtpCopy.leaksDigits(OtpCopy.whichQuestion(labels), AMAZON));
        assertFalse(OtpCopy.leaksDigits(OtpCopy.whichQuestion(labels), "911234567890"));
    }

    @Test
    public void noneMentionsAndroidCanHoldBack() {
        assertEquals(OtpCopy.NONE, OtpCopy.NONE);
        assertTrue(OtpCopy.NONE.contains("Android can hold back"));
        assertTrue(OtpCopy.NONE.contains("No code in the last 10 minutes"));
        OtpCopy.Pick p = OtpCopy.pick(OtpCopy.hits(new ArrayList<String[]>(), NOW), "");
        assertNull(p.one);
        assertTrue(p.which == null || p.which.isEmpty());
        List<String[]> old = rows(
                row(NOW - 11 * 60_000, "AMZN", "Your Amazon OTP is " + AMAZON + "."));
        assertTrue(OtpCopy.hits(old, NOW).isEmpty());
    }

    @Test
    public void cardNamesServiceCopyAndPaymentWithNoCodeDigits() {
        List<String[]> rows = rows(
                row(NOW - 5_000, "VM-HDFCBK", "OTP " + BANK + " for your payment of Rs 1,250. Do not share."));
        OtpCopy.Hit h = OtpCopy.pick(OtpCopy.hits(rows, NOW), "").one;
        assertNotNull(h);
        String card = OtpCopy.cardText(h);
        assertTrue(card.contains("VM-HDFCBK"));
        assertTrue(card.contains("copy to the clipboard"));
        assertTrue(card.contains("Payment of"));
        assertTrue(card.contains("Rs 1,250") || card.contains("1,250"));
        assertFalse(OtpCopy.leaksDigits(card, BANK));
    }

    @Test
    public void fromPicksTheNamedSender() {
        List<String[]> rows = rows(
                row(NOW - 30_000, "AMZN", "Your Amazon OTP is " + AMAZON + "."),
                row(NOW - 40_000, "VM-HDFCBK", "HDFC Bank OTP " + BANK + ". Paid Rs 1,250."));
        OtpCopy.Pick p = OtpCopy.pick(OtpCopy.hits(rows, NOW), "HDFC");
        assertNotNull(p.one);
        assertEquals("VM-HDFCBK", p.one.service);
        assertFalse(OtpCopy.leaksDigits(OtpCopy.cardText(p.one), BANK));
        assertFalse(OtpCopy.leaksDigits(OtpCopy.cardText(p.one), AMAZON));
    }

    @Test
    public void namedServiceWithNoMatchAsksWhichNamingSenders() {
        List<String[]> rows = rows(
                row(NOW - 30_000, "AMZN", "Your Amazon OTP is " + AMAZON + "."),
                row(NOW - 40_000, "VM-HDFCBK", "HDFC Bank OTP " + BANK + ". Paid Rs 1,250."));
        OtpCopy.Pick p = OtpCopy.pick(OtpCopy.hits(rows, NOW), "PayPal");
        assertNull("no silent fallback to all codes", p.one);
        assertNotNull(p.which);
        assertEquals(2, p.which.size());
        List<String> labels = OtpCopy.optionLabels(p.which);
        assertEquals(Arrays.asList("AMZN", "VM-HDFCBK"), labels);
        String q = OtpCopy.whichQuestion(labels);
        assertTrue(q.contains("AMZN") && q.contains("VM-HDFCBK"));
        assertFalse(OtpCopy.leaksDigits(q, AMAZON));
        assertFalse(OtpCopy.leaksDigits(q, BANK));
        OtpCopy.Pick one = OtpCopy.pick(OtpCopy.hits(rows(
                row(NOW - 10_000, "AMZN", "Your Amazon OTP is " + AMAZON + ".")), NOW), "PayPal");
        assertNull(one.one);
        assertEquals(1, one.which.size());
        assertEquals("AMZN", one.which.get(0).service);
    }

    @Test
    public void senderLabelStripsDigits() {
        assertEquals("AMZN", OtpCopy.senderLabel("AMZN"));
        assertEquals("VM-HDFCBK", OtpCopy.senderLabel("VM-HDFCBK"));
        assertEquals("a number", OtpCopy.senderLabel("+911234567890"));
        assertEquals("a number", OtpCopy.senderLabel("575757"));
        assertEquals("a message", OtpCopy.senderLabel(""));
        assertFalse(OtpCopy.senderLabel("+911234567890").matches(".*\\d.*"));
    }

    @Test
    public void hideDoesNotLeaveTheMadeUpCode() {
        String body = "Never share " + BANK + " with anyone";
        assertEquals("Never share [code hidden] with anyone", OtpCopy.hide(body));
        assertEquals("Never share [code hidden] with anyone", PhoneTools.hideCodes(body, false));
        assertEquals(body, PhoneTools.hideCodes(body, true));
        assertEquals(AMAZON, OtpCopy.firstCode("Your Amazon OTP is " + AMAZON + ". Wait, " + BANK));
        assertEquals(AMAZON, OtpCopy.firstCode("Your Amazon OTP is " + AMAZON + "."));
    }

    @Test
    public void clipboardIdentityRefusesTheCodeWithoutTheDigits() {
        OtpCopy.rememberClip(AMAZON);
        assertTrue(OtpCopy.held());
        assertTrue(OtpCopy.ours(AMAZON));
        assertFalse(OtpCopy.ours("111111"));
        assertFalse(OtpCopy.REFUSE_CLIP.contains(AMAZON));
        assertFalse(OtpCopy.digest(AMAZON).contains(AMAZON));
        OtpCopy.forgetClip();
        assertFalse(OtpCopy.held());
        assertFalse(OtpCopy.ours(AMAZON));
    }

    @Test
    public void helperAndOwnGatesAreOneLineWithoutDigits() {
        assertFalse(OtpCopy.HELPER.contains("\n"));
        assertFalse(OtpCopy.SETUP.contains("\n"));
        assertFalse(OtpCopy.NONE.contains("\n"));
        assertTrue(OtpCopy.HELPER.contains("can't read messages now"));
        assertTrue(OtpCopy.HELPER.toLowerCase(java.util.Locale.ROOT).contains("wireless debugging"));
        assertFalse(OtpCopy.HELPER.contains("Background mode"));
        assertTrue(OtpCopy.SETUP.contains("Background mode"));
        assertFalse(OtpCopy.SETUP.contains("Wireless"));
        assertFalse(OtpCopy.SETUP.contains("No code"));
        assertFalse(OtpCopy.NONE.equals(OtpCopy.SETUP));
        assertFalse(OtpCopy.NONE.equals(OtpCopy.HELPER));
        assertEquals("This only runs when you ask for a code.", OtpCopy.ONLY_OWN);
        assertFalse(OtpCopy.COPIED.contains(AMAZON));
        assertFalse(OtpCopy.NOT_COPIED.contains(AMAZON));
    }

    @Test
    public void leaveItIsOneLineTheOwnerCanPasteWithNoDigits() {
        assertFalse(OtpCopy.LEAVE_IT.contains("\n"));
        assertTrue(OtpCopy.LEAVE_IT.contains("owner can paste"));
        assertFalse(OtpCopy.LEAVE_IT.contains(AMAZON));
        assertFalse(OtpCopy.LEAVE_IT.contains(BANK));
        assertEquals(OtpCopy.LEAVE_IT, OtpCopy.REFUSE_CLIP);
        OtpCopy.rememberClip(AMAZON);
        assertEquals(OtpCopy.LEAVE_IT, OtpCopy.refuseHeld());
        assertEquals(OtpCopy.LEAVE_IT, OtpCopy.refuseText(AMAZON));
        assertNull(OtpCopy.refuseText("hello"));
        assertNull(OtpCopy.refuseText(BANK));
        OtpCopy.forgetClip();
        assertNull(OtpCopy.refuseHeld());
        assertNull(OtpCopy.refuseText(AMAZON));
    }

    @Test
    public void pasteMenuMatchesPasteLabelsOnly() {
        assertTrue(OtpCopy.pasteMenu("Paste"));
        assertTrue(OtpCopy.pasteMenu("paste as plain text"));
        assertTrue(OtpCopy.pasteMenu("Paste without formatting"));
        assertTrue(OtpCopy.pasteMenu("com.android.systemui|Paste"));
        assertFalse(OtpCopy.pasteMenu("Send"));
        assertFalse(OtpCopy.pasteMenu("toothpaste"));
        assertFalse(OtpCopy.pasteMenu(""));
        assertFalse(OtpCopy.pasteMenu(null));
    }

    @Test
    public void shellReadsClipMatchesInputAndClipboard() {
        assertTrue(OtpCopy.shellReadsClip("dumpsys clipboard"));
        assertTrue(OtpCopy.shellReadsClip("cmd clipboard"));
        assertTrue(OtpCopy.shellReadsClip("input keyevent KEYCODE_PASTE"));
        assertTrue(OtpCopy.shellReadsClip("input keyevent 279"));
        assertTrue(OtpCopy.shellReadsClip("input keycombination 113 50"));
        assertTrue(OtpCopy.shellReadsClip("input keyevent --longpress 279"));
        assertTrue(OtpCopy.shellReadsClip("INPUT text hello"));
        assertTrue(OtpCopy.shellReadsClip("sh -c 'input keyevent --longpress 279'"));
        assertFalse(OtpCopy.shellReadsClip("ls /sdcard"));
        assertFalse(OtpCopy.shellReadsClip("echo 279"));
        assertFalse(OtpCopy.shellReadsClip("dumpsys input"));
        assertFalse(OtpCopy.shellReadsClip(""));
        assertFalse(OtpCopy.shellReadsClip(null));
    }

    @Test
    public void stillSameClearsOnlyTheSameCode() {
        OtpCopy.rememberClip(AMAZON);
        assertFalse(OtpCopy.stillSame(null));
        assertTrue(OtpCopy.held());
        assertTrue(OtpCopy.stillSame(AMAZON));
        assertTrue(OtpCopy.held());
        assertFalse(OtpCopy.stillSame("hello"));
        assertFalse(OtpCopy.held());
        OtpCopy.rememberClip(BANK);
        assertFalse(OtpCopy.stillSame(""));
        assertFalse(OtpCopy.held());
        assertFalse(OtpCopy.stillSame(AMAZON));
    }

    @Test
    public void ownGateCapturesCallerBeforeARealThreadHop() throws Exception {
        McpServer.CALLER_CHAT.set("chat-live");
        McpServer.CALLER_RUN.set("run-live");
        try {
            OtpCopy.Caller before = OtpCopy.takeCaller(null);
            assertEquals("chat-live", before.chat);
            assertEquals("run-live", before.run);
            java.util.concurrent.atomic.AtomicReference<OtpCopy.Caller> inside = new java.util.concurrent.atomic.AtomicReference<>();
            java.util.concurrent.atomic.AtomicReference<OtpCopy.Caller> captured = new java.util.concurrent.atomic.AtomicReference<>();
            Thread t = new Thread(() -> {
                inside.set(OtpCopy.takeCaller(null));
                captured.set(before);
            });
            t.start();
            t.join(3000);
            assertNotNull(inside.get());
            assertNull("CALLER_CHAT is empty after the hop", inside.get().chat);
            assertNull("CALLER_RUN is empty after the hop", inside.get().run);
            assertEquals("chat-live", captured.get().chat);
            assertEquals("run-live", captured.get().run);
            assertEquals(OtpCopy.ONLY_OWN, OtpCopy.ownCheck(before, new String[]{null, null}));
            assertNull(OtpCopy.ownCheck(before, new String[]{"copy the Amazon code", "1:1"}));
            String otp = TestFiles.read("src/main/java/app/maya/OtpCopy.java");
            String gate = otp.substring(otp.indexOf("private static String ownGate"), otp.indexOf("private static Hit askWhich"));
            int take = gate.indexOf("takeCaller(");
            int hop = gate.indexOf("runOnMain");
            assertTrue("ownGate captures caller before runOnMain", take >= 0 && take < hop);
            assertTrue(take >= 0 && gate.indexOf("CALLER_CHAT.get()") < 0 && gate.indexOf("ToolSwitch.caller") < 0);
        } finally {
            McpServer.CALLER_CHAT.remove();
            McpServer.CALLER_RUN.remove();
        }
    }

    @Test
    public void sendSettingsPictureMediaCaptureCallerBeforeHop() throws Exception {
        String send = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        int fields = send.indexOf("CALLER_CHAT.get(), run = McpServer.CALLER_RUN.get()");
        assertTrue(fields >= 0);
        String own = send.substring(send.indexOf("private static String[] own("), send.indexOf("static String heard("));
        assertTrue(own.contains("ownWords(chat)"));
        assertTrue(own.indexOf("CALLER_CHAT.get()") < 0);
        assertTrue(own.indexOf("ToolSwitch.caller") < 0);
        String pic = TestFiles.read("src/main/java/app/maya/GalleryAttach.java");
        String run = pic.substring(pic.indexOf("static String run("), pic.indexOf("private static String sendKept"));
        int chat = run.indexOf("CALLER_CHAT.get()");
        int hop = run.indexOf("runOnMain");
        assertTrue(chat >= 0 && hop > chat);
        assertTrue(run.substring(hop).indexOf("CALLER_CHAT.get()") < 0);
        assertTrue(run.substring(hop).indexOf("ToolSwitch.caller") < 0);
        String phone = TestFiles.read("src/main/java/app/maya/PhoneTools.java");
        String media = phone.substring(phone.indexOf("private String media("), phone.indexOf("private String nowPlaying("));
        assertTrue(media.indexOf("runOnMain") < 0);
        assertTrue(media.indexOf("CALLER_CHAT.get()") < 0);
        assertTrue(media.indexOf("ToolSwitch.caller") < 0);
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String review = tools.substring(tools.indexOf("private String review("), tools.indexOf("private String unreadBuy("));
        int rChat = review.indexOf("final String chat = McpServer.CALLER_CHAT.get()");
        int rHop = review.lastIndexOf("runOnMain");
        assertTrue(rChat >= 0 && rHop > rChat);
        assertTrue(review.substring(rHop).indexOf("CALLER_CHAT.get()") < 0);
    }

    @Test
    public void justThisTimeAnswerIsTheQuotedOption() {
        assertEquals("Just this time", OtpCopy.quoted("ANSWER: \u201cJust this time\u201d"));
        assertEquals("No", OtpCopy.quoted("ANSWER: \u201cNo\u201d"));
        assertEquals("", OtpCopy.quoted("NO ANSWER: the user closed the question."));
        assertEquals("", OtpCopy.quoted(AskRules.SKIPPED_NO_FALLBACK));
        assertEquals("", OtpCopy.quoted(AskRules.SKIPPED_SHOPPING));
        assertEquals("", OtpCopy.quoted(AskRules.SKIPPED_STOP));
        assertEquals("", OtpCopy.quoted(AskRules.skippedReply("Just this time")));
    }

    @Test
    public void theToolIsWiredAndNeverLogs() throws Exception {
        assertEquals("copy_code", OtpCopy.NAME);
        assertTrue(PhoneTools.NAMES.contains(OtpCopy.NAME));
        assertTrue(McpServer.INSTRUCTIONS.contains("copy_code"));
        assertTrue(McpServer.INSTRUCTIONS.contains("never type one yourself"));
        String phone = TestFiles.read("src/main/java/app/maya/PhoneTools.java");
        String rules = phone.substring(phone.indexOf("NOT_IN_RULES ="), phone.indexOf("private final MayaService"));
        assertTrue(rules.contains("OtpCopy.NAME"));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        for (String list : new String[]{"WORKER_NO =", "HELPER_NO ="}) {
            String l = tools.substring(tools.indexOf(list));
            assertTrue(list, l.substring(0, l.indexOf("));")).contains("OtpCopy.NAME"));
        }
        String sw = TestFiles.read("src/main/java/app/maya/ToolSwitch.java");
        String groups = sw.substring(sw.indexOf("GROUPS ="), sw.indexOf("private ToolSwitch"));
        assertTrue(groups.contains("OtpCopy.NAME"));
        String off = sw.substring(sw.indexOf("DEFAULT_OFF"), sw.indexOf("NEEDS_HELPER"));
        assertFalse(off.contains("OtpCopy.NAME"));
        String otp = TestFiles.read("src/main/java/app/maya/OtpCopy.java");
        assertFalse(otp.contains("Log."));
        assertFalse(otp.contains("android.permission.READ_SMS"));
        assertFalse(phone.contains("android.permission.READ_SMS"));
        assertTrue(phone.contains("OtpCopy.refuseHeld()") && phone.contains("OtpCopy.refuseText("));
        assertTrue(otp.contains("EXTRA_IS_SENSITIVE"));
        assertTrue(otp.contains("CLEAR_MS"));
        assertTrue(otp.contains("stillSame"));
        assertTrue(otp.contains("return SETUP"));
        assertFalse(otp.contains("type_text"));
        String system = TestFiles.read("linux/system-prompt.md");
        assertTrue(system.contains("use copy_code"));
        eachWayRefusesTheHeldClip(tools, phone, otp);
    }

    /** Each Maya paste or clipboard-read path refuses that clip with LEAVE_IT. */
    private static void eachWayRefusesTheHeldClip(String tools, String phone, String otp) throws Exception {
        String typeText = tools.substring(tools.indexOf("private String typeText"), tools.indexOf("private static String box("));
        assertTrue("type_text", typeText.contains("OtpCopy.refuseText"));
        String paste = tools.substring(tools.indexOf("private boolean paste("), tools.indexOf("private AccessibilityNodeInfo findFocusedInput"));
        assertTrue("paste action", paste.contains("OtpCopy.held()"));
        String tapPoint = tools.substring(tools.indexOf("private String tapPoint("), tools.indexOf("private static final class Aim"));
        assertTrue("long-press menu / tap Paste", tapPoint.contains("OtpCopy.pasteMenu"));
        String tapElement = tools.substring(tools.indexOf("private String tapElement("), tools.indexOf("private static String press(TapPlan.Way"));
        assertTrue("tap Paste element", tapElement.contains("OtpCopy.pasteMenu"));
        String press = tools.substring(tools.indexOf("private String press(String button)"), tools.indexOf("private List<ResolveInfo> launchables"));
        assertTrue("key press", press.contains("OtpCopy.pasteMenu"));
        String shell = tools.substring(tools.indexOf("private String phoneShell("), tools.indexOf("int secs = Math.max"));
        assertTrue("shell", shell.contains("OtpCopy.shellReadsClip"));
        String clipRead = phone.substring(phone.indexOf("private String clipboardRead"), phone.indexOf("private String clipboardWrite"));
        assertTrue("clipboard tool read", clipRead.contains("OtpCopy.refuseHeld()") && clipRead.contains("OtpCopy.refuseText("));
        String clipWrite = phone.substring(phone.indexOf("private String clipboardWrite"), phone.indexOf("private String setAlarm"));
        assertTrue("clipboard tool write", clipWrite.contains("OtpCopy.refuseHeld()"));
        String browser = TestFiles.read("src/main/java/app/maya/BrowserTools.java");
        String browserType = browser.substring(browser.indexOf("private String type("), browser.indexOf("private String scroll("));
        assertTrue("browser type", browserType.contains("OtpCopy.refuseText"));
        String browserClick = browser.substring(browser.indexOf("private String click("), browser.indexOf("private String type("));
        assertTrue("browser click Paste", browserClick.contains("OtpCopy.pasteMenu"));
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        String pasteClip = bubble.substring(bubble.indexOf("private void pasteClip()"), bubble.indexOf("private void pasteImages"));
        assertTrue("bubble paste", pasteClip.contains("OtpCopy.held()") && pasteClip.contains("OtpCopy.LEAVE_IT"));
        String term = TestFiles.read("src/main/java/app/maya/TerminalActivity.java");
        String termPaste = term.substring(term.indexOf("private void paste()"), term.indexOf("private void menu()"));
        assertTrue("terminal paste", termPaste.contains("OtpCopy.held()") && termPaste.contains("OtpCopy.LEAVE_IT"));
        assertTrue(otp.contains("LEAVE_IT"));
        assertFalse(OtpCopy.LEAVE_IT.contains(AMAZON));
    }

    private static String[] row(long date, String address, String body) {
        return new String[]{Long.toString(date), "1", "1", address, body};
    }

    // String[]... so one row is List<String[]>, not List<String>.
    private static List<String[]> rows(String[]... r) {
        return Arrays.asList(r);
    }
}
