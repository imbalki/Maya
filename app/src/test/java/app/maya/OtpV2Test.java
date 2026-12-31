package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Tests for v2 one-time codes:
 * 1. Direct fill-in (single field, split boxes, target re-check, zero digit leaks afterwards)
 * 2. Bank and payment codes stay copy-only with a one-line reason
 * 3. Scam warning on outgoing texts/messages (including saved Always; warn-and-ask; ordinary numbers ignored)
 * 4. copy_code and fill only when the user's own words ask for a code
 * 5. Kept code screenshots without "OTP" words + exact-moment private-screen check
 * 6. Do not clear the clipboard when it cannot be read
 * All names, numbers and codes here are made up.
 */
public class OtpV2Test {
    private static final String CODE = "482917";
    private static final String BANK_CODE = "739120";
    private static final long NOW = 1_800_000_000_000L;

    @Rule
    public TemporaryFolder dir = new TemporaryFolder();

    @After
    public void cleanup() {
        OtpCopy.forgetClip();
        OtpCopy.forgetFilled();
        OtpCopy.forgetRecentCodes();
        OtpCopy.forgetCodePictures();
    }

    // ------------------------------------------------------------------ 1. Fill-in & split boxes & zero leaks

    @Test
    public void fillIntentAndSingleCodeFieldSelection() {
        assertTrue(OtpRules.asksToFill("fill in the code"));
        assertTrue(OtpRules.asksToFill("use the verification code"));
        assertTrue(OtpRules.asksToFill("put the OTP in"));
        assertTrue(OtpRules.asksToFill("enter the 6-digit code"));
        assertFalse(OtpRules.asksToFill("copy the Amazon code"));
        assertFalse(OtpRules.asksToFill("just copy the code to clipboard"));
        assertFalse(OtpRules.asksToFill("copy the code, don't fill it"));
        assertFalse(OtpRules.asksToFill("summarize this page"));

        List<OtpRules.Box> editables = Arrays.asList(
                box(0, "com.example:id/search", "Search", null, 0, 0, 900, 100, -1, false, false),
                box(1, "com.example:id/otp_input", "Enter verification code", null, 50, 300, 850, 420, 6, true, false));
        List<OtpRules.Box> picked = OtpRules.selectCodeBoxes(editables, "Enter verification code", 6);
        assertEquals(1, picked.size());
        assertEquals(1, picked.get(0).index);

        // Plain password field without OTP label is never chosen as a code field
        List<OtpRules.Box> pwOnly = Collections.singletonList(
                box(0, "com.example:id/password", "Password", null, 50, 300, 850, 420, -1, true, true));
        assertTrue(OtpRules.selectCodeBoxes(pwOnly, "Sign in to Example", 6).isEmpty());
    }

    @Test
    public void splitBoxesOrderedLeftToRightAndPrefixedCodesNormalized() {
        // Out-of-order horizontally aligned 6 split boxes
        List<OtpRules.Box> split = Arrays.asList(
                box(2, "id/d3", null, "Digit 3", 320, 400, 420, 520, 1, false, false),
                box(0, "id/d1", null, "Digit 1", 80, 400, 180, 520, 1, true, false),
                box(5, "id/d6", null, "Digit 6", 680, 400, 780, 520, 1, false, false),
                box(1, "id/d2", null, "Digit 2", 200, 400, 300, 520, 1, false, false),
                box(4, "id/d5", null, "Digit 5", 560, 400, 660, 520, 1, false, false),
                box(3, "id/d4", null, "Digit 4", 440, 400, 540, 520, 1, false, false));
        List<OtpRules.Box> picked = OtpRules.selectCodeBoxes(split, "Enter the 6-digit code", 6);
        assertEquals(6, picked.size());
        for (int i = 0; i < 6; i++) assertEquals(i, picked.get(i).index);

        assertEquals("482917", OtpRules.codeCharsForBoxes("482 917", 6, true, ""));
        assertEquals("482917", OtpRules.codeCharsForBoxes("482-917", 6, true, ""));
        assertEquals("482913", OtpRules.codeCharsForBoxes("G-482913", 6, true, ""));
        assertEquals("482913", OtpRules.codeCharsForBoxes("G-482913", 1, false, "Enter G- code"));
        assertNull("box count mismatch must not guess", OtpRules.codeCharsForBoxes("482917", 4, true, ""));
    }

    @Test
    public void fillCardNamesSenderAndDestWithoutDigitsAndReverifiesTarget() {
        String card = OtpRules.fillCardText("Fill in the code from %1$s into %2$s?", "ExampleAuth", "example.com");
        assertTrue(card.contains("ExampleAuth"));
        assertTrue(card.contains("example.com"));
        assertFalse(OtpCopy.leaksDigits(card, CODE));

        OtpRules.Box b1 = box(0, "id/code", "Code", null, 50, 300, 850, 420, 6, true, false);
        OtpRules.FillTarget before = new OtpRules.FillTarget("com.android.chrome", "Chrome", "example.com",
                "Verify", "Enter code", true, true, 7, Collections.singletonList(b1));
        OtpRules.FillTarget same = new OtpRules.FillTarget("com.android.chrome", "Chrome", "example.com",
                "Verify", "Enter code", true, true, 7, Collections.singletonList(b1));
        OtpRules.FillTarget otherSite = new OtpRules.FillTarget("com.android.chrome", "Chrome", "other.example",
                "Verify", "Enter code", true, true, 7, Collections.singletonList(b1));
        OtpRules.FillTarget otherApp = new OtpRules.FillTarget("com.other.app", "Other", null,
                "Verify", "Enter code", false, true, 7, Collections.singletonList(b1));
        OtpRules.Box bOther = box(0, "id/email", "Email", null, 50, 300, 850, 420, -1, true, false);
        OtpRules.FillTarget otherField = new OtpRules.FillTarget("com.android.chrome", "Chrome", "example.com",
                "Verify", "Enter code", true, true, 7, Collections.singletonList(bOther));

        assertTrue(before.sameTarget(same));
        assertFalse("different site must abort typing", before.sameTarget(otherSite));
        assertFalse("different app must abort typing", before.sameTarget(otherApp));
        assertFalse("different field must abort typing", before.sameTarget(otherField));
        assertEquals("example.com", OtpRules.siteHost("https://www.example.com/verify?step=2"));
        assertNull(OtpRules.siteHost("chrome://settings"));
    }

    @Test
    public void postFillRedactsScreenReadingsSplitBoxesAndBlocksPictures() {
        OtpCopy.rememberFilled("com.example.app", "482 917", "482917", true, NOW);
        OtpRules.FilledState st = new OtpRules.FilledState("com.example.app", "482 917", "482917", true, NOW);

        assertEquals("Code: [code hidden]", OtpRules.redact("Code: 482917", st, NOW + 1000));
        assertEquals("Code: [code hidden]", OtpRules.redact("Code: 482 917", st, NOW + 1000));
        assertEquals("Code: [code hidden]", OtpRules.redact("Code: 482-917", st, NOW + 1000));
        assertEquals("Code: [code hidden]", OtpRules.redact("Code: 4 8 2 9 1 7", st, NOW + 1000));
        assertTrue("split box single digit hidden in filled app",
                OtpRules.shouldHideNodeText("com.example.app", true, "4", st, NOW + 1000));
        assertFalse("unrelated app single digit not hidden",
                OtpRules.shouldHideNodeText("com.other.app", true, "4", st, NOW + 1000));

        assertTrue("screenshot blocked while filled split boxes visible",
                OtpRules.shouldBlockScreenshot("com.example.app", true,
                        Collections.singletonList("Verify"), Arrays.asList("4", "8"), st, NOW + 1000));
        assertTrue("screenshot blocked if tree unreadable on filled app",
                OtpRules.shouldBlockScreenshot("com.example.app", false,
                        Collections.emptyList(), Collections.emptyList(), st, NOW + 1000));
        assertFalse("screenshot allowed once app moved past code screen",
                OtpRules.shouldBlockScreenshot("com.example.app", true,
                        Collections.singletonList("Welcome back"), Collections.emptyList(), st, NOW + 1000));
        assertFalse("screenshot allowed in another app",
                OtpRules.shouldBlockScreenshot("com.other.app", true,
                        Collections.singletonList("482917"), Collections.singletonList("4"), st, NOW + 1000));
    }

    // ------------------------------------------------------------------ 2. Bank and payment codes stay copy-only

    @Test
    public void bankPaymentAndUnsureStayCopyOnlyWithOneLineReason() {
        OtpRules.Box codeBox = box(0, "id/otp", "OTP", null, 50, 300, 850, 420, 6, true, false);
        OtpRules.FillTarget ordinaryApp = new OtpRules.FillTarget("com.example.notes", "Example Notes", null,
                "Verify", "Enter verification code", false, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget ordinarySite = new OtpRules.FillTarget("com.android.chrome", "Chrome", "example.com",
                "Sign in", "Enter your 6-digit sign-in code", true, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget bankApp = new OtpRules.FillTarget("com.phonepe.app", "PhonePe", null,
                "Verify", "Enter code", false, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget cardPage = new OtpRules.FillTarget("com.android.chrome", "Chrome", "checkout.stripe.com",
                "3D Secure", "Authorize card payment", true, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget unknownSite = new OtpRules.FillTarget("com.android.chrome", "Chrome", null,
                "Verify", "Enter code", true, true, 1, Collections.singletonList(codeBox));

        String okMsg = "Your Example verification code is " + CODE + ". Valid for 10 minutes.";
        assertNull(OtpRules.copyOnlyReason(ordinaryApp, "Example", okMsg, false));
        assertNull(OtpRules.copyOnlyReason(ordinarySite, "Example", okMsg, false));

        assertEquals(OtpRules.REASON_BANK_APP, OtpRules.copyOnlyReason(bankApp, "Example", okMsg, false));
        assertEquals(OtpRules.REASON_BANK_APP, OtpRules.copyOnlyReason(ordinaryApp, "Example", okMsg, true));
        assertEquals(OtpRules.REASON_PAY_PAGE, OtpRules.copyOnlyReason(cardPage, "Example", okMsg, false));
        assertEquals(OtpRules.REASON_UNSURE, OtpRules.copyOnlyReason(unknownSite, "Example", okMsg, false));
        assertEquals(OtpRules.REASON_UNSURE, OtpRules.copyOnlyReason(null, "Example", okMsg, false));
        assertEquals(OtpRules.REASON_UNSURE, OtpRules.copyOnlyReason(ordinaryApp, "Example", null, false));

        for (String payMsg : new String[]{
                "OTP " + BANK_CODE + " for payment of Rs 1,250 at Store.",
                "Use " + BANK_CODE + " for amount $49.99.",
                "Code " + BANK_CODE + " to confirm IMPS bank transfer.",
                "UPI code " + BANK_CODE + " for user@oksbi.",
                "Card ending 4321 OTP is " + BANK_CODE + ".",
                "Net banking login code " + BANK_CODE + ".",
                "Set your ATM PIN with code " + BANK_CODE + "."
        }) {
            String why = OtpRules.copyOnlyReason(ordinaryApp, "Alert", payMsg, false);
            assertNotNull("must be copy-only: " + payMsg, why);
            assertFalse("reason must be one line", why.contains("\n"));
            assertFalse("reason must not leak digits", OtpCopy.leaksDigits(why, BANK_CODE));
        }

        OtpCopy.Hit h = new OtpCopy.Hit(NOW, "VM-BANK", "Rs 1,250", BANK_CODE, "Paid Rs 1,250 OTP " + BANK_CODE);
        String card = OtpCopy.cardText(h, OtpRules.REASON_PAY_MSG);
        assertTrue(card.contains(OtpRules.REASON_PAY_MSG));
        assertFalse(OtpCopy.leaksDigits(card, BANK_CODE));
    }

    // ------------------------------------------------------------------ 3. Scam warning & saved Always

    @Test
    public void scamWarningTriggersOnCodesAndIgnoresOrdinaryNumbers() {
        List<String> recent = Arrays.asList(CODE, "G-654321");

        // Matches recent notification code even without OTP words
        assertTrue(OtpRules.needsScamWarning(CODE, recent));
        assertTrue(OtpRules.needsScamWarning("Here it is: 482 917", recent));
        assertTrue(OtpRules.needsScamWarning("482-917", recent));
        assertTrue(OtpRules.needsScamWarning("654321", recent));

        // OTP / verification words with digits (no recent notification needed)
        assertTrue(OtpRules.needsScamWarning("My OTP is 839201", Collections.emptyList()));
        assertTrue(OtpRules.needsScamWarning("Verification code: 519204", Collections.emptyList()));
        assertTrue(OtpRules.needsScamWarning("Here is the 2FA code 441290", Collections.emptyList()));
        assertTrue(OtpRules.needsScamWarning("Security code 918273", Collections.emptyList()));

        // Ordinary numbers MUST NOT trigger scam warning
        assertFalse(OtpRules.needsScamWarning("The price is Rs 1250", recent));
        assertFalse(OtpRules.needsScamWarning("Total is ₹4999 today", recent));
        assertFalse(OtpRules.needsScamWarning("Call me at +1 555 010 1234", recent));
        assertFalse("recent code embedded inside phone number must not trigger",
                OtpRules.needsScamWarning("Call me at 9848291701", recent));
        assertFalse(OtpRules.needsScamWarning("Meet on 2026-12-31 at 14:30", recent));
        assertFalse(OtpRules.needsScamWarning("Door number 4829, Flat 1204", recent));
        assertFalse(OtpRules.needsScamWarning("Delivery PIN code 560001", recent));
        assertFalse(OtpRules.needsScamWarning("Zip code 94107", recent));
        assertFalse(OtpRules.needsScamWarning("Promo code SAVE2025", recent));
        assertFalse(OtpRules.needsScamWarning("Did you get the OTP? Call 9876543210", Collections.emptyList()));
        assertFalse(OtpRules.needsScamWarning("About the OTP, price is Rs 1250", Collections.emptyList()));
    }

    @Test
    public void savedAlwaysStillShowsCardForCodeAndSendsOnYes() throws Exception {
        SendRules.Store rules = new SendRules.Store(new File(dir.newFolder(), "rules.tsv"));
        DirectRules.Memory memory = new DirectRules.Memory();
        String annaNum = "+15550101234";
        rules.putAlways(SendRules.Channel.SMS, "Anna Example", annaNum);

        List<String> cards = new ArrayList<>();
        List<String> sent = new ArrayList<>();
        Deque<DirectRules.Answer> answers = new ArrayDeque<>();
        DirectRules.Phone phone = new DirectRules.Phone() {
            public String chat() { return "c"; }
            public String mark() { return "1"; }
            public String taskWords() { return "text Anna Example"; }
            public String ownWords() { return "text Anna Example"; }
            public ContactNames.Read contacts(boolean ask) {
                return ContactNames.Read.of(Collections.singletonList(
                        new ContactNames.Person("Anna Example", Collections.singletonList(annaNum))));
            }
            public ContactNames.NumberNorm numbers() { return ContactNames.PLUS_ONLY; }
            public String region() { return null; }
            public DirectRules.Answer choose(SendRules.Channel ch, List<DirectRules.Target> from) {
                return new DirectRules.Answer(DirectRules.Pick.NO, null, -1);
            }
            public String ready(SendRules.Channel ch) { return null; }
            public DirectRules.Answer card(SendRules.Channel ch, DirectRules.Target t, String text, DirectRules.Went earlier) {
                String warn = OtpRules.needsScamWarning(text, Collections.singletonList(CODE)) ? "WARN:" : "";
                cards.add(warn + text);
                return answers.remove();
            }
            public DirectRules.Answer newWords(DirectRules.Target t, String text) {
                return new DirectRules.Answer(DirectRules.Pick.NO, null, -1);
            }
            public boolean over() { return false; }
            public boolean locked() { return false; }
            public boolean paused() { return false; }
            public boolean has(DirectRules.Target t) { return true; }
            public DirectRules.Went go(SendRules.Channel ch, String number, String text, java.util.function.BooleanSupplier still) {
                sent.add(text);
                return DirectRules.Went.OUT;
            }
            public void notedAlways(SendRules.Channel ch, DirectRules.Target t, String text) { }
            @Override
            public boolean hasCode(String text) {
                return OtpRules.needsScamWarning(text, Collections.singletonList(CODE));
            }
        };

        // 1. Ordinary text skips card via saved Always
        assertTrue(DirectRules.run(phone, rules, memory, SendRules.Channel.SMS, "Anna Example", "See you at 5").startsWith("Sent."));
        assertTrue("ordinary message uses saved Always", cards.isEmpty());

        // 2. Text containing a recent OTP shows the warning card even with saved Always, and sends on user's yes
        answers.add(new DirectRules.Answer(DirectRules.Pick.THIS_TIME, null, 0, true));
        assertTrue(DirectRules.run(phone, rules, memory, SendRules.Channel.SMS, "Anna Example", "It is " + CODE).startsWith("Sent."));
        assertEquals(1, cards.size());
        assertTrue(cards.get(0).startsWith("WARN:"));
        assertEquals(Arrays.asList("See you at 5", "It is " + CODE), sent);

        // 3. Warning copy in strings.xml is plain English and placed first
        String xml = TestFiles.read("src/main/res/values/strings.xml");
        assertTrue(xml.contains("name=\"card_otp_scam_warning\""));
        assertTrue(xml.contains("Nobody genuine asks for it"));
        assertTrue(xml.contains("take over your account"));
        String combined = OtpRules.withScamWarning("Warning first.", "WhatsApp\nTo: Sam\n\"482917\"");
        assertTrue(combined.startsWith("Warning first.\n\nWhatsApp"));
    }

    // ------------------------------------------------------------------ 4. Own-words gate

    @Test
    public void copyCodeAndFillOnlyRunWhenUserOwnWordsAskForACode() {
        OtpCopy.Caller caller = new OtpCopy.Caller("chat1", "run1", null);
        assertNull(OtpCopy.ownCheck(caller, new String[]{"copy the Amazon code", "1:1"}));
        assertNull(OtpCopy.ownCheck(caller, new String[]{"fill in the verification code", "1:1"}));
        assertNull(OtpCopy.ownCheck(caller, new String[]{"use my OTP", "1:1"}));

        assertEquals(OtpCopy.ONLY_OWN, OtpCopy.ownCheck(caller, new String[]{"summarize this page", "1:1"}));
        assertEquals(OtpCopy.ONLY_OWN, OtpCopy.ownCheck(caller, new String[]{"sign in to Example", "1:1"}));
        assertEquals(OtpCopy.ONLY_OWN, OtpCopy.ownCheck(caller, new String[]{"enter delivery PIN code 560001", "1:1"}));
        assertEquals(OtpCopy.ONLY_OWN, OtpCopy.ownCheck(caller, new String[]{"apply promo code SAVE20", "1:1"}));
        assertEquals(OtpCopy.ONLY_OWN, OtpCopy.ownCheck(caller, new String[]{"write Python code for me", "1:1"}));
        assertEquals(OtpCopy.ONLY_OWN, OtpCopy.ownCheck(caller, new String[]{"don't fill the code", "1:1"}));
    }

    // ------------------------------------------------------------------ 5. Pictures: bare code & exact-moment check

    @Test
    public void keptPictureWithBareCodeGetsSendWarningAndPrivateCheckIsCapturedAtShotTime() throws Exception {
        // Bare code without "OTP" word
        assertTrue(OtpRules.screenTextHasBareCode(CODE, "Messages\n" + CODE, Collections.singletonList(CODE)));
        assertTrue(OtpRules.screenTextHasBareCode("482 917", "Messages\n482 917", Collections.emptyList()));
        assertTrue(OtpRules.screenTextHasBareCode("Use 482917 to sign in", "Example\nUse 482917 to sign in", Collections.emptyList()));
        assertFalse(OtpRules.screenTextHasBareCode("Rs 49,999", "Add to cart\nRs 49,999", Collections.emptyList()));
        assertFalse(OtpRules.screenTextHasBareCode("560001", "Add to cart\nPIN code for delivery\n560001", Collections.emptyList()));
        assertFalse(OtpRules.screenTextHasBareCode("Door number 4829", "Address\nDoor number 4829", Collections.emptyList()));

        // KeepPage.hasCode triggers OTP keep warning even without otpOrCard words
        Tools.KeepPage bare = new Tools.KeepPage();
        bare.hasCode = true;
        assertEquals(R.string.card_keep_otp, Tools.keepWarn(bare, "com.google.android.apps.messaging"));

        // Exact-moment KeepSnap merge preserves private screen even if later screen switched to Chrome
        Tools.KeepPage privateAtShot = new Tools.KeepPage();
        privateAtShot.hasCode = true;
        Tools.KeepSnap atShot = new Tools.KeepSnap(privateAtShot, "com.google.android.apps.messaging");
        Tools.KeepSnap laterChrome = new Tools.KeepSnap(new Tools.KeepPage(), "com.android.chrome");
        Tools.KeepSnap merged = Tools.mergeKeepSnap(atShot, laterChrome);
        assertTrue("code at shot moment must not be lost on later screen", merged.page.hasCode);
        assertTrue("app switch during shot marks unreadable", merged.page.unreadable);
        assertEquals(Tools.KeepHow.NEVER,
                Tools.keepHow(merged.pkg, merged.page.password, merged.page.otpOrCard || merged.page.hasCode,
                        merged.page.capped, merged.page.unreadable));

        // Kept code picture tracked across open_chat / attach_picture / share -> sendCard warning
        String chat = "c99";
        String picName = "Maya_20261231_080000.jpg";
        OtpCopy.markCodePicture(chat, picName);
        assertTrue(OtpCopy.isCodePicture(chat, picName));
        assertTrue(OtpCopy.isCodePicture(chat, "/root/.maya/sessions/" + chat + "/files/" + picName));
        OtpCopy.notePendingCodePicture(chat, "com.whatsapp", picName);
        assertTrue(OtpCopy.hasPendingCodePicture(chat, "com.whatsapp", null, true, Boolean.TRUE));
        assertFalse(OtpCopy.hasPendingCodePicture(chat, "com.other.app", null, true, Boolean.TRUE));
        OtpCopy.clearPendingCodePicture(chat);
        assertFalse(OtpCopy.hasPendingCodePicture(chat, "com.whatsapp", null, true, Boolean.TRUE));

        // Source checks: captureKeepSnap runs inside screenshotOnce / background and SHOT_SNAP is used by keepNote & showInChat
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String shotOnce = tools.substring(tools.indexOf("private JSONObject screenshotOnce("),
                tools.indexOf("private static byte[] image("));
        assertTrue(shotOnce.contains("captureKeepSnap()") && shotOnce.contains("SHOT_SNAP.set("));
        String keepNote = tools.substring(tools.indexOf("private String keepNote("),
                tools.indexOf("static int keepWarn("));
        assertTrue(keepNote.contains("SHOT_SNAP.get()") && keepNote.contains("markCodePicture"));
    }

    // ------------------------------------------------------------------ 6. Unreadable clipboard & limits

    @Test
    public void unreadableClipboardIsNeverClearedAndNoNewPermissionOrListenerAdded() throws Exception {
        OtpCopy.rememberClip(CODE);
        assertFalse("unreadable clipboard (null) must not clear", OtpCopy.stillSame(null));
        assertTrue("code stays protected while held", OtpCopy.held());
        assertTrue("readable matching clip still clears", OtpCopy.stillSame(CODE));
        assertFalse("different readable clip does not clear and forgets", OtpCopy.stillSame("other text"));
        assertFalse(OtpCopy.held());

        // Merge deduplicates identical notification + SMS code within 60s
        List<String[]> sms = Collections.singletonList(new String[]{Long.toString(NOW - 5_000), "1", "1", "AMZN", "OTP " + CODE});
        List<String[]> notif = Arrays.asList(
                new String[]{Long.toString(NOW - 4_000), "1", "1", "Amazon", "OTP " + CODE},
                new String[]{Long.toString(NOW - 2_000), "1", "1", "Mail", "Code " + BANK_CODE});
        List<String[]> merged = OtpCopy.mergeRows(sms, notif, NOW);
        assertEquals(2, merged.size());

        // Limits: no READ_SMS, no new NotificationListenerService, no Log calls in OtpRules/OtpCopy
        String manifest = TestFiles.read("src/main/AndroidManifest.xml");
        assertFalse(manifest.contains("READ_SMS"));
        int listeners = manifest.split("BIND_NOTIFICATION_LISTENER_SERVICE", -1).length - 1;
        assertEquals("no new background notification listener", 1, listeners);
        String otpRules = TestFiles.read("src/main/java/app/maya/OtpRules.java");
        assertFalse(otpRules.contains("Log."));
        assertFalse(otpRules.contains("READ_SMS"));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String fillDirect = tools.substring(tools.indexOf("private String fillOtpDirect("));
        assertTrue("re-checks target right before typing", fillDirect.contains("before.sameTarget("));
        assertFalse("never presses IME enter or Verify as part of fill", fillDirect.contains("ACTION_IME_ENTER"));
        assertFalse("never writes filled code to clipboard", fillDirect.contains("setPrimaryClip"));
    }

    private static OtpRules.Box box(int index, String viewId, String hint, String desc,
                                    int left, int top, int right, int bottom, int maxLen,
                                    boolean focused, boolean password) {
        return new OtpRules.Box(index, viewId, "android.widget.EditText", hint, desc, null,
                left, top, right, bottom, maxLen, focused, password, true, true, true, false);
    }
}
