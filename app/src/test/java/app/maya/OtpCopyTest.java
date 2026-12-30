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
        List<String[]> rows = Arrays.asList(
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
        List<String[]> rows = Arrays.asList(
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
        List<String[]> rows = Arrays.asList(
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
        List<String[]> old = Arrays.asList(
                row(NOW - 11 * 60_000, "AMZN", "Your Amazon OTP is " + AMAZON + "."));
        assertTrue(OtpCopy.hits(old, NOW).isEmpty());
    }

    @Test
    public void cardNamesServiceCopyAndPaymentWithNoCodeDigits() {
        List<String[]> rows = Arrays.asList(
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
        List<String[]> rows = Arrays.asList(
                row(NOW - 30_000, "AMZN", "Your Amazon OTP is " + AMAZON + "."),
                row(NOW - 40_000, "VM-HDFCBK", "HDFC Bank OTP " + BANK + ". Paid Rs 1,250."));
        OtpCopy.Pick p = OtpCopy.pick(OtpCopy.hits(rows, NOW), "HDFC");
        assertNotNull(p.one);
        assertEquals("VM-HDFCBK", p.one.service);
        assertFalse(OtpCopy.leaksDigits(OtpCopy.cardText(p.one), BANK));
        assertFalse(OtpCopy.leaksDigits(OtpCopy.cardText(p.one), AMAZON));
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
        assertTrue(OtpCopy.HELPER.contains("can't read messages now"));
        assertTrue(OtpCopy.HELPER.toLowerCase(java.util.Locale.ROOT).contains("wireless debugging")
                || OtpCopy.HELPER.contains("Background mode"));
        assertEquals("This only runs when you ask for a code.", OtpCopy.ONLY_OWN);
        assertFalse(OtpCopy.COPIED.contains(AMAZON));
        assertFalse(OtpCopy.NOT_COPIED.contains(AMAZON));
    }

    @Test
    public void justThisTimeAnswerIsTheQuotedOption() {
        assertEquals("Just this time", OtpCopy.quoted("ANSWER: \u201cJust this time\u201d"));
        assertEquals("No", OtpCopy.quoted("ANSWER: \u201cNo\u201d"));
        assertEquals("", OtpCopy.quoted("NO ANSWER: the user closed the question."));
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
        assertTrue(phone.contains("OtpCopy.held()") && phone.contains("OtpCopy.ours("));
        assertTrue(otp.contains("EXTRA_IS_SENSITIVE"));
        assertTrue(otp.contains("CLEAR_MS"));
        assertFalse(otp.contains("type_text"));
        String system = TestFiles.read("linux/system-prompt.md");
        assertTrue(system.contains("use copy_code"));
    }

    private static String[] row(long date, String address, String body) {
        return new String[]{Long.toString(date), "1", "1", address, body};
    }
}
