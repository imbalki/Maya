package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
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
 * Tests for v2 one-time codes (including all review fixes):
 * 1. Direct fill-in (single field, split boxes, target re-check, zero digit leaks in read_screen/step pictures/live frames)
 * 2. Explicit code fields only (never chat/comment/search/compose/promo/coupon/PIN-code/ZIP; never messaging/mail apps)
 * 3. Positive whole-name match to real app/package or URL host + bank/payment copy-only (English, Hindi, Tamil)
 * 4. Screen-scoped post-fill hiding that ends when the screen leaves or after 10 minutes (Calculator/prices untouched)
 * 5. Scam warning (meeting/order/promo codes ignored unless recent notification; DirectRules.Phone default checks recent codes)
 * 6. Own-words gate, bare-code kept screenshots + exact-moment private check, unreadable clipboard never cleared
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

    // ------------------------------------------------------------------ 1. Fill-in, split boxes & all picture paths blocked

    @Test
    public void fillIntentExplicitCodeFieldAndAutofillHintSelection() {
        assertTrue(OtpRules.asksToFill("fill in the code"));
        assertTrue(OtpRules.asksToFill("use the verification code"));
        assertTrue(OtpRules.asksToFill("put the OTP in"));
        assertTrue(OtpRules.asksToFill("enter the 6-digit code"));
        assertFalse(OtpRules.asksToFill("copy the Amazon code"));
        assertFalse(OtpRules.asksToFill("just copy the code to clipboard"));
        assertFalse(OtpRules.asksToFill("copy the code, don't fill it"));
        assertFalse(OtpRules.asksToFill("summarize this page"));

        // Recognised by hint/id
        List<OtpRules.Box> editables = Arrays.asList(
                box(0, "com.example:id/search", "Search", null, 0, 0, 900, 100, -1, false, false),
                box(1, "com.example:id/otp_input", "Enter verification code", null, 50, 300, 850, 420, 6, true, false));
        List<OtpRules.Box> picked = OtpRules.selectCodeBoxes(editables, "Enter verification code", 6);
        assertEquals(1, picked.size());
        assertEquals(1, picked.get(0).index);

        // Recognised by autofill hint or label even without hint text
        OtpRules.Box byAutofill = new OtpRules.Box(0, null, "android.widget.EditText", null, null, null, "one-time-code",
                null, 50, 300, 850, 420, 6, true, false, true, true, true, true, false);
        assertEquals(1, OtpRules.selectCodeBoxes(Collections.singletonList(byAutofill), "", 6).size());

        OtpRules.Box byLabel = new OtpRules.Box(0, null, "android.widget.EditText", null, null, "Verification code", null,
                null, 50, 300, 850, 420, 6, true, false, true, true, true, false, false);
        assertEquals(1, OtpRules.selectCodeBoxes(Collections.singletonList(byLabel), "", 6).size());

        // Plain password field without OTP label is never chosen
        List<OtpRules.Box> pwOnly = Collections.singletonList(
                box(0, "com.example:id/password", "Password", null, 50, 300, 850, 420, -1, true, true));
        assertTrue(OtpRules.selectCodeBoxes(pwOnly, "Sign in to Example", 6).isEmpty());
    }

    @Test
    public void chatCommentSearchComposePromoCouponPinZipFieldsNeverChosenAndNoMessagingFill() {
        // Dropping "screen says code" fallback: a chat screen showing "enter the verification code" MUST NOT pick chat box
        OtpRules.Box chatBox = box(0, "com.chat:id/entry", "Type a message", null, 50, 1800, 850, 1920, -1, true, false);
        assertTrue(OtpRules.selectCodeBoxes(Collections.singletonList(chatBox), "Please enter the verification code", 6).isEmpty());

        OtpRules.Box unlabelled = box(0, "com.chat:id/input", null, null, 50, 1800, 850, 1920, -1, true, false);
        assertTrue("unlabelled box must not be picked just because screen text says code",
                OtpRules.selectCodeBoxes(Collections.singletonList(unlabelled), "Enter the verification code", 6).isEmpty());

        OtpRules.Box multiLine = new OtpRules.Box(0, "com.app:id/otp_note", "android.widget.EditText",
                "Verification code", null, null, null, null, 50, 300, 850, 700, -1, true, false, true, true, true, false, true);
        assertTrue("multiline compose box must not be picked",
                OtpRules.selectCodeBoxes(Collections.singletonList(multiLine), "Enter verification code", 6).isEmpty());

        // Point 2 & Point 6: message, comment, search, compose, promo, coupon, PIN-code, ZIP fields are never code fields
        for (String badHint : new String[]{
                "Type a message", "Write a comment", "Search", "Compose email",
                "Enter promo code", "Coupon code", "Delivery PIN code", "ZIP code", "Postal code", "Meeting code"
        }) {
            OtpRules.Box bad = box(0, null, badHint, null, 50, 300, 850, 420, -1, true, false);
            assertTrue("must reject field: " + badHint,
                    OtpRules.selectCodeBoxes(Collections.singletonList(bad), "Enter verification code", 6).isEmpty());
        }

        // Messaging and mail apps never fill at all
        OtpRules.Box codeBox = box(0, "id/otp", "OTP", null, 50, 300, 850, 420, 6, true, false);
        for (String pkg : new String[]{"com.whatsapp", "com.google.android.apps.messaging", "com.google.android.gm", "org.telegram.messenger"}) {
            OtpRules.FillTarget t = new OtpRules.FillTarget(pkg, "Chat", null, "Verify", "", false, true, 1,
                    Collections.singletonList(codeBox));
            assertEquals(OtpRules.REASON_MESSAGING_APP,
                    OtpRules.copyOnlyReason(t, "Chat", "Your Chat verification code is " + CODE, false, false));
        }
        OtpRules.FillTarget flagged = new OtpRules.FillTarget("com.custom.smsapp", "CustomApp", null, "Verify", "",
                false, true, 1, Collections.singletonList(codeBox));
        assertEquals(OtpRules.REASON_MESSAGING_APP,
                OtpRules.copyOnlyReason(flagged, "CustomApp", "Your CustomApp verification code is " + CODE, false, true));
    }

    @Test
    public void splitBoxesOrderedLeftToRightAndPrefixedCodesNormalized() {
        List<OtpRules.Box> split = Arrays.asList(
                box(2, "id/d3", null, "Digit 3", 320, 400, 420, 520, 1, false, false),
                box(0, "id/d1", null, "Digit 1", 80, 400, 180, 520, 1, true, false),
                box(5, "id/d6", null, "Digit 6", 680, 400, 780, 520, 1, false, false),
                box(1, "id/d2", null, "Digit 2", 200, 400, 300, 520, 1, false, false),
                box(4, "id/d5", null, "Digit 5", 560, 400, 660, 520, 1, false, false),
                box(3, "id/d4", null, "Digit 4", 440, 400, 540, 520, 1, false, false));
        List<OtpRules.Box> picked = OtpRules.selectCodeBoxes(split, "", 6);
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

        OtpRules.Box b1 = box(0, "id/otp", "OTP", null, 50, 300, 850, 420, 6, true, false);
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
    public void stepPicturesAndLiveFramesAreAllBlockedWhileFilledCodeIsOnScreen() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int stepAt = tools.indexOf("final boolean otpBlockShot = otpScreenshotBlocked();");
        assertTrue("Tools checks otpScreenshotBlocked before StepLog", stepAt >= 0);
        String stepSlice = tools.substring(stepAt, tools.indexOf("if (fresh != null)", stepAt));
        assertTrue("StepLog.record uses NOWHERE when otpBlockShot", stepSlice.contains("otpBlockShot || UNSEEN.contains(name) ? StepLog.NOWHERE"));
        assertTrue("StepLog.look skipped when otpBlockShot", stepSlice.contains("else if (!otpBlockShot)"));

        String stepLog = TestFiles.read("src/main/java/app/maya/StepLog.java");
        assertTrue("StepLog.record guards shot", stepLog.contains("!Tools.otpBlocksPicture(svc, chat, display)"));
        String lookFn = stepLog.substring(stepLog.indexOf("static void look("), stepLog.indexOf("private static void given("));
        assertTrue("StepLog.look guards picture", lookFn.contains("Tools.otpBlocksPicture("));
        String shootFn = stepLog.substring(stepLog.indexOf("private static void shoot("));
        assertTrue("StepLog.shoot checks before and on capture",
                shootFn.indexOf("Tools.otpBlocksPicture(") >= 0
                        && shootFn.lastIndexOf("Tools.otpBlocksPicture(") > shootFn.indexOf("onSuccess("));

        String bg = TestFiles.read("src/main/java/app/maya/Background.java");
        String frameFn = bg.substring(bg.indexOf("static byte[] frame("), bg.indexOf("static boolean gesture("));
        assertTrue("Background.frame blocks live frames via unified picture gate", frameFn.contains("Tools.otpBlocksPicture("));

        String web = TestFiles.read("src/main/java/app/maya/WebPlaces.java");
        assertTrue("WebPlaces blocks live remote phone/background frames", web.contains("Tools.otpBlocksPicture("));
    }

    // ------------------------------------------------------------------ 4. Scoped post-fill hiding & automatic end

    @Test
    public void postFillHidingIsScopedToFilledAppAndScreenAndEndsWhenScreenLeaves() {
        OtpRules.FilledState appFill = new OtpRules.FilledState("com.example.app", 7, null, "482 917", "482917", true, NOW);

        // Hidden on the filled app & window
        assertEquals("Code: [code hidden]", OtpRules.redactForScreen("Code: 482917", "com.example.app", 7, null, appFill, NOW + 1000));
        assertEquals("Code: [code hidden]", OtpRules.redactForScreen("Code: 482 917", "com.example.app", 7, null, appFill, NOW + 1000));
        assertEquals("Code: [code hidden]", OtpRules.redactForScreen("Code: 482-917", "com.example.app", 7, null, appFill, NOW + 1000));
        assertTrue("split box single digit hidden on filled app & window",
                OtpRules.shouldHideNodeText("com.example.app", 7, null, true, "4", appFill, NOW + 1000));

        // Calculator or price with same digits in another app is UNTOUCHED; another window of the SAME app hides rather than leak
        assertEquals("482917", OtpRules.redactForScreen("482917", "com.android.calculator2", 99, null, appFill, NOW + 1000));
        assertEquals("Rs 482917", OtpRules.redactForScreen("Rs 482917", "com.shop.other", 12, null, appFill, NOW + 1000));
        assertEquals("[code hidden]", OtpRules.redactForScreen("482917", "com.example.app", 8, null, appFill, NOW + 1000));
        assertFalse("unrelated app single digit untouched",
                OtpRules.shouldHideNodeText("com.android.calculator2", 99, null, true, "4", appFill, NOW + 1000));

        // Browser fill is scoped to that exact site host (and fails closed when URL bar is hidden)
        OtpRules.FilledState webFill = new OtpRules.FilledState("com.android.chrome", 5, "example.com", CODE, CODE, false, NOW);
        assertEquals("[code hidden]", OtpRules.redactForScreen(CODE, "com.android.chrome", 5, "example.com", webFill, NOW + 1000));
        assertEquals("[code hidden]", OtpRules.redactForScreen(CODE, "com.android.chrome", 5, null, webFill, NOW + 1000));
        assertEquals(CODE, OtpRules.redactForScreen(CODE, "com.android.chrome", 5, "other.example", webFill, NOW + 1000));

        // Ends ONLY when positively known gone: page without field/code, another site, window closed, or 10 minutes
        assertFalse("still active while filled boxes visible",
                OtpRules.shouldEndFill("com.example.app", 7, null, true,
                        Collections.singletonList("Verify"), Arrays.asList("4", "8"), appFill, NOW + 1000));
        assertFalse("stays active if filled app is temporarily unreadable",
                OtpRules.shouldEndFill("com.example.app", 7, null, false,
                        Collections.emptyList(), Collections.emptyList(), appFill, NOW + 1000));
        assertFalse("another app in front does NOT end the fill",
                OtpRules.shouldEndFill("com.android.calculator2", 99, null, true,
                        Collections.singletonList("482917"), Collections.emptyList(), appFill, NOW + 1000));
        assertFalse("Calculator screenshot is NOT blocked when filled window is not on screen",
                OtpRules.shouldBlockScreenshot("com.android.calculator2", 99, null, true,
                        Collections.singletonList("482917"), Collections.emptyList(), appFill, NOW + 1000));
        assertTrue("ends when filled app moved past OTP screen",
                OtpRules.shouldEndFill("com.example.app", 7, null, true,
                        Collections.singletonList("Welcome back"), Collections.emptyList(), appFill, NOW + 1000));
        assertTrue("ends when Chrome navigates to another site",
                OtpRules.shouldEndFill("com.android.chrome", 5, "other.example", true,
                        Collections.singletonList("Home"), Collections.emptyList(), webFill, NOW + 1000));
        assertTrue("ends when window is closed",
                OtpRules.shouldEndFill("com.example.app", 7, null, false,
                        Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), true, appFill, NOW + 1000));
        assertTrue("ends after 10 minutes",
                OtpRules.shouldEndFill("com.example.app", 7, null, true,
                        Collections.singletonList(CODE), Collections.singletonList("4"), appFill, NOW + OtpCopy.WINDOW_MS + 1));

        // OtpCopy.shouldBlockScreenshot expires active fill state automatically once screen positively leaves
        long now = System.currentTimeMillis();
        OtpCopy.rememberFilled("com.example.app", 7, null, CODE, CODE, false, now);
        assertTrue(OtpCopy.hasActiveFill());
        assertTrue(OtpCopy.shouldBlockScreenshot("com.example.app", 7, null, true,
                Collections.singletonList(CODE), Collections.singletonList(CODE)));
        assertFalse(OtpCopy.shouldBlockScreenshot("com.example.app", 7, null, true,
                Collections.singletonList("Signed in"), Collections.emptyList()));
        assertFalse("fill state cleared once screen left", OtpCopy.hasActiveFill());
    }

    @Test
    public void browserHidingFailsClosedWhenAddressBarIsHidden() {
        OtpRules.Box otpBox = box(0, "id/otp", "Enter code", null, 50, 300, 850, 420, 6, true, false);
        OtpCopy.rememberFilled(0, 5, "com.android.chrome", "example.com",
                Collections.singletonList(otpBox), CODE, CODE, true, NOW);

        // URL bar hidden by scrolling / fullscreen -> site is null: must still hide code, split digits, masked reveal & toasts
        assertEquals("Code: [code hidden]",
                OtpCopy.scrubRead("Code: " + CODE, 0, 5, "com.android.chrome", null, false, NOW + 500));
        assertEquals("[code hidden]",
                OtpCopy.scrubRead("4", 0, 5, "com.android.chrome", null, true, NOW + 500));
        assertEquals("[code hidden]",
                OtpCopy.scrubRead("•••••7", 0, 5, "com.android.chrome", null, true, NOW + 500));
        assertEquals("Toast [code hidden]",
                OtpCopy.scrubRead("Toast " + CODE, 0, -1, "com.android.chrome", null, false, NOW + 500));

        OtpRules.WindowSnap hiddenBarSnap = new OtpRules.WindowSnap(5, "com.android.chrome", null, true,
                Collections.singletonList("Verify"), Collections.emptyList(), Collections.singletonList(otpBox));
        assertTrue("hidden URL bar must not end fill or allow screenshot",
                OtpCopy.blocksDisplayPicture(0, Collections.singletonList(hiddenBarSnap), NOW + 500));
        assertTrue(OtpCopy.hasActiveFillOnDisplay(0, NOW + 500));

        // Navigating to a known different site ends the fill
        OtpRules.WindowSnap otherSiteSnap = new OtpRules.WindowSnap(5, "com.android.chrome", "other.example", true,
                Collections.singletonList("Welcome"), Collections.emptyList(), Collections.singletonList(otpBox));
        assertFalse(OtpCopy.blocksDisplayPicture(0, Collections.singletonList(otherSiteSnap), NOW + 1000));
        assertFalse(OtpCopy.hasActiveFillOnDisplay(0, NOW + 1000));
    }

    @Test
    public void perDisplayAndWindowFillsProtectParallelScreensWithoutCrossClearing() {
        String codeA = "482917", codeB = "739120", codeWeb = "615243";
        OtpRules.Box boxA = box(0, "com.alpha:id/otp", "OTP", null, 40, 300, 800, 420, 6, true, false);
        OtpRules.Box boxB = box(0, "com.beta:id/otp", "OTP", null, 40, 300, 800, 420, 6, true, false);
        OtpRules.Box boxW = box(0, "id/otp", "OTP", null, 40, 300, 800, 420, 6, true, false);

        OtpCopy.rememberFilled(2, 10, "com.alpha.app", null, Collections.singletonList(boxA), codeA, codeA, false, NOW);
        OtpCopy.rememberFilled(3, 20, "com.beta.app", null, Collections.singletonList(boxB), codeB, codeB, false, NOW);
        OtpCopy.rememberFilled(0, 5, "com.android.chrome", "example.com", Collections.singletonList(boxW), codeWeb, codeWeb, false, NOW);

        // Foreground phone opens Calculator fullscreen: allowed & untouched, and does NOT clear display 0, 2 or 3
        OtpRules.WindowSnap calcSnap = new OtpRules.WindowSnap(99, "com.android.calculator2", null, true,
                Arrays.asList(codeA, codeB, codeWeb), Collections.emptyList(), Collections.emptyList());
        assertFalse("Calculator screenshot allowed when filled window is not on display 0",
                OtpCopy.blocksDisplayPicture(0, Collections.singletonList(calcSnap), NOW + 500));
        assertEquals(codeWeb, OtpCopy.scrubRead(codeWeb, 0, 99, "com.android.calculator2", null, false, NOW + 500));
        assertTrue("display 0 fill stays active behind Calculator", OtpCopy.hasActiveFillOnDisplay(0, NOW + 500));
        assertTrue("display 2 fill untouched by foreground check", OtpCopy.hasActiveFillOnDisplay(2, NOW + 500));
        assertTrue("display 3 fill untouched by foreground check", OtpCopy.hasActiveFillOnDisplay(3, NOW + 500));

        // Split-screen on display 0 (Chrome window 5 + Calculator window 99): picture blocked, Chrome scrubbed, Calculator untouched
        OtpRules.WindowSnap webSnap = new OtpRules.WindowSnap(5, "com.android.chrome", null, true,
                Collections.singletonList("Verify"), Collections.emptyList(), Collections.singletonList(boxW));
        assertTrue("split-screen with filled window blocks display screenshot",
                OtpCopy.blocksDisplayPicture(0, Arrays.asList(calcSnap, webSnap), NOW + 600));
        assertEquals("[code hidden]", OtpCopy.scrubRead(codeWeb, 0, 5, "com.android.chrome", null, false, NOW + 600));
        assertEquals(codeWeb, OtpCopy.scrubRead(codeWeb, 0, 99, "com.android.calculator2", null, false, NOW + 600));

        // Background display 2 and display 3 operate independently
        OtpRules.WindowSnap snapA = new OtpRules.WindowSnap(10, "com.alpha.app", null, true,
                Collections.singletonList("Enter code"), Collections.emptyList(), Collections.singletonList(boxA));
        OtpRules.WindowSnap snapB = new OtpRules.WindowSnap(20, "com.beta.app", null, true,
                Collections.singletonList("Enter code"), Collections.emptyList(), Collections.singletonList(boxB));
        assertTrue(OtpCopy.blocksDisplayPicture(2, Collections.singletonList(snapA), NOW + 700));
        assertTrue(OtpCopy.blocksDisplayPicture(3, Collections.singletonList(snapB), NOW + 700));
        assertEquals("[code hidden]", OtpCopy.scrubRead(codeA, 2, 10, "com.alpha.app", null, false, NOW + 700));
        assertEquals(codeA, OtpCopy.scrubRead(codeA, 3, 20, "com.beta.app", null, false, NOW + 700));
        assertEquals("[code hidden]", OtpCopy.scrubRead(codeB, 3, 20, "com.beta.app", null, false, NOW + 700));

        // Closing display 2 clears only display 2; closing window 20 on display 3 clears only display 3
        OtpCopy.forgetDisplay(2);
        assertFalse(OtpCopy.hasActiveFillOnDisplay(2, NOW + 800));
        assertTrue(OtpCopy.hasActiveFillOnDisplay(3, NOW + 800));
        OtpRules.WindowSnap betaAfterClose = new OtpRules.WindowSnap(21, "com.beta.app", null, true,
                Collections.singletonList("Home"), Collections.emptyList(), Collections.emptyList());
        assertFalse(OtpCopy.blocksDisplayPicture(3, Collections.singletonList(betaAfterClose), NOW + 800));
        assertFalse("closed OTP window on display 3 ended", OtpCopy.hasActiveFillOnDisplay(3, NOW + 800));
        assertTrue("display 0 fill still active", OtpCopy.hasActiveFillOnDisplay(0, NOW + 800));
    }

    @Test
    public void silentCodeWidgetReportingNoTextCountsAsShowingCode() {
        // Custom single-box OTP widget that accepts ACTION_SET_TEXT (editable=true) but reports no text (text=null),
        // even if it disables itself while verifying
        OtpRules.Box silentWidget = new OtpRules.Box(0, "com.example:id/pin_view", "com.example.PinView",
                "Enter OTP", null, null, null, null, 50, 300, 850, 420, 6, false, false, true, false, true, false, false);
        OtpCopy.rememberFilled(0, 7, "com.example.app", null,
                Collections.singletonList(silentWidget), CODE, CODE, false, NOW);

        OtpRules.WindowSnap stillOnOtpPage = new OtpRules.WindowSnap(7, "com.example.app", null, true,
                Arrays.asList("Verify your account", "Continue"), Collections.emptyList(),
                Collections.singletonList(silentWidget));
        assertTrue("silent code widget reporting no text must block screenshots",
                OtpCopy.blocksDisplayPicture(0, Collections.singletonList(stillOnOtpPage), NOW + 500));
        assertTrue("silent code widget must not prematurely end fill", OtpCopy.hasActiveFillOnDisplay(0, NOW + 500));

        // 6-box silent split widget reporting no text also blocks screenshots
        List<OtpRules.Box> silentSplit = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            silentSplit.add(box(i, null, null, null, 60 + i * 120, 400, 150 + i * 120, 520, 1, i == 5, false));
        }
        OtpCopy.rememberFilled(2, 11, "com.split.app", null, silentSplit, CODE, CODE, true, NOW);
        OtpRules.WindowSnap splitSnap = new OtpRules.WindowSnap(11, "com.split.app", null, true,
                Collections.singletonList("Enter 6-digit code"), Collections.emptyList(), silentSplit);
        assertTrue("silent split boxes reporting no text must block pictures",
                OtpCopy.blocksDisplayPicture(2, Collections.singletonList(splitSnap), NOW + 500));
        assertTrue(OtpCopy.hasActiveFillOnDisplay(2, NOW + 500));

        // Once the window moves to a readable page without that widget (e.g. search bar on Home), fill ends
        OtpRules.Box searchBox = box(0, "com.example:id/search", "Search", null, 40, 80, 900, 180, -1, false, false);
        OtpRules.WindowSnap homeSnap = new OtpRules.WindowSnap(7, "com.example.app", null, true,
                Collections.singletonList("Welcome back"), Collections.emptyList(), Collections.singletonList(searchBox));
        assertFalse(OtpCopy.blocksDisplayPicture(0, Collections.singletonList(homeSnap), NOW + 1000));
        assertFalse(OtpCopy.hasActiveFillOnDisplay(0, NOW + 1000));
    }

    @Test
    public void newWindowIdOnSameDisplayAndSplitScreenInAndOutKeepHidingAndLeaveOtherAppUntouched() {
        List<OtpRules.Box> splitBoxes = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            splitBoxes.add(box(i, "com.example:id/d" + i, null, "Digit " + (i + 1),
                    60 + i * 120, 400, 150 + i * 120, 520, 1, i == 0, false));
        }
        OtpCopy.rememberFilled(0, 5, "com.example.app", null, splitBoxes, "482 917", CODE, true, NOW);
        assertTrue(OtpCopy.hasFillKey(0, 5));

        // 1. Rotate phone on display 0: window id changes 5 -> 12 while digits still show.
        // Reads hide immediately even before a picture check runs, and blocksDisplayPicture moves key 0:5 -> 0:12.
        assertEquals("Code: [code hidden]",
                OtpCopy.scrubRead("Code: " + CODE, 0, 12, "com.example.app", null, false, NOW + 100));
        assertEquals("[code hidden]",
                OtpCopy.scrubRead("482-917", 0, 12, "com.example.app", null, false, NOW + 100));
        assertEquals("[code hidden]",
                OtpCopy.scrubRead("4", 0, 12, "com.example.app", null, true, NOW + 100));

        OtpRules.WindowSnap rotated = new OtpRules.WindowSnap(12, "com.example.app", null, true,
                Collections.singletonList("Verify"), Arrays.asList("4", "8"), splitBoxes);
        assertTrue(OtpCopy.blocksDisplayPicture(0, Collections.singletonList(rotated), NOW + 200));
        assertFalse("stale window key removed", OtpCopy.hasFillKey(0, 5));
        assertTrue("fill key moved to rotated window id", OtpCopy.hasFillKey(0, 12));

        // 2. Enter split screen: window id changes 12 -> 14 alongside a second window 15 of the same app AND Calculator 99.
        // Two windows of the same app hide in both; Calculator and another shop app stay untouched.
        assertEquals("[code hidden]", OtpCopy.scrubRead(CODE, 0, 14, "com.example.app", null, false, NOW + 300));
        assertEquals("[code hidden]", OtpCopy.scrubRead("9", 0, 14, "com.example.app", null, true, NOW + 300));
        assertEquals("[code hidden]", OtpCopy.scrubRead(CODE, 0, 15, "com.example.app", null, false, NOW + 300));
        assertEquals("[code hidden]", OtpCopy.scrubRead("9", 0, 15, "com.example.app", null, true, NOW + 300));
        assertEquals(CODE, OtpCopy.scrubRead(CODE, 0, 99, "com.android.calculator2", null, false, NOW + 300));
        assertEquals("4", OtpCopy.scrubRead("4", 0, 99, "com.android.calculator2", null, true, NOW + 300));
        assertEquals("Rs " + CODE, OtpCopy.scrubRead("Rs " + CODE, 0, 88, "com.shop.other", null, false, NOW + 300));

        OtpRules.WindowSnap appSecondaryClean = new OtpRules.WindowSnap(15, "com.example.app", null, true,
                Collections.singletonList("Help header"), Collections.emptyList(), Collections.emptyList());
        OtpRules.WindowSnap appSplitOtp = new OtpRules.WindowSnap(14, "com.example.app", null, true,
                Collections.singletonList("Verify"), Arrays.asList("4", "8"), splitBoxes);
        OtpRules.WindowSnap calcSplit = new OtpRules.WindowSnap(99, "com.android.calculator2", null, true,
                Collections.singletonList(CODE), Collections.emptyList(), Collections.emptyList());
        assertTrue(OtpCopy.blocksDisplayPicture(0, Arrays.asList(calcSplit, appSecondaryClean, appSplitOtp), NOW + 350));
        assertFalse(OtpCopy.hasFillKey(0, 12));
        assertTrue("fill key moved to split-screen OTP window id", OtpCopy.hasFillKey(0, 14));

        // 3. Leave split screen: window id changes 14 -> 22; still hidden and key moves 0:14 -> 0:22.
        assertEquals("[code hidden]", OtpCopy.scrubRead(CODE, 0, 22, "com.example.app", null, false, NOW + 450));
        assertEquals("[code hidden]", OtpCopy.scrubRead("7", 0, 22, "com.example.app", null, true, NOW + 450));
        OtpRules.WindowSnap fullAgain = new OtpRules.WindowSnap(22, "com.example.app", null, true,
                Collections.singletonList("Verify"), Collections.emptyList(), splitBoxes);
        assertTrue(OtpCopy.blocksDisplayPicture(0, Collections.singletonList(fullAgain), NOW + 500));
        assertFalse(OtpCopy.hasFillKey(0, 14));
        assertTrue(OtpCopy.hasFillKey(0, 22));

        // 4. Protection ends once window 22 moves to a readable page without the field or code.
        OtpRules.WindowSnap signedIn = new OtpRules.WindowSnap(22, "com.example.app", null, true,
                Collections.singletonList("Signed in"), Collections.emptyList(), Collections.emptyList());
        assertFalse(OtpCopy.blocksDisplayPicture(0, Collections.singletonList(signedIn), NOW + 600));
        assertFalse(OtpCopy.hasActiveFillOnDisplay(0, NOW + 600));
        assertEquals(CODE, OtpCopy.scrubRead(CODE, 0, 22, "com.example.app", null, false, NOW + 600));
    }

    @Test
    public void moveToMainDisplayWithTwoAppWindowsKeepsBoxKeysAndEndsOnCloseFieldGoneOrTimeout() throws Exception {
        // Custom box whose post-fill verifying state sets editable=false and text=null: only preserved boxKeys match it.
        OtpRules.Box atFill = new OtpRules.Box(0, "com.example:id/step_entry", "com.example.PinEntry",
                null, null, null, null, null, 50, 300, 850, 420, 6, true, false, true, true, true, false, false);
        OtpRules.Box postFillVerifying = new OtpRules.Box(0, "com.example:id/step_entry", "com.example.PinEntry",
                null, null, null, null, null, 50, 300, 850, 420, 6, false, false, false, false, true, false, false);

        OtpCopy.rememberFilled(2, 10, "com.example.app", null,
                Collections.singletonList(atFill), "482 917", CODE, false, NOW);
        OtpCopy.moveDisplay(2, 0);
        assertFalse(OtpCopy.hasActiveFillOnDisplay(2, NOW + 100));
        assertTrue(OtpCopy.hasActiveFillOnDisplay(0, NOW + 100));

        // Another clean window (30) of com.example.app is listed BEFORE the OTP window (31), plus Calculator (99).
        OtpRules.WindowSnap appFirstClean = new OtpRules.WindowSnap(30, "com.example.app", null, true,
                Collections.singletonList("Account"), Collections.emptyList(), Collections.emptyList());
        OtpRules.WindowSnap appSecondOtp = new OtpRules.WindowSnap(31, "com.example.app", null, true,
                Collections.singletonList("Checking"), Collections.emptyList(), Collections.singletonList(postFillVerifying));
        OtpRules.WindowSnap otherApp = new OtpRules.WindowSnap(99, "com.android.calculator2", null, true,
                Collections.singletonList(CODE), Collections.emptyList(), Collections.emptyList());

        assertTrue("must keep boxKeys and check every window of the app before ending",
                OtpCopy.blocksDisplayPicture(0, Arrays.asList(appFirstClean, appSecondOtp, otherApp), NOW + 200));
        assertTrue(OtpCopy.hasActiveFillOnDisplay(0, NOW + 200));
        assertTrue("migrates moved fill key to the live OTP window id", OtpCopy.hasFillKey(0, 31));
        assertEquals("[code hidden]", OtpCopy.scrubRead(CODE, 0, 30, "com.example.app", null, false, NOW + 200));
        assertEquals("[code hidden]", OtpCopy.scrubRead(CODE, 0, 31, "com.example.app", null, false, NOW + 200));
        assertEquals(CODE, OtpCopy.scrubRead(CODE, 0, 99, "com.android.calculator2", null, false, NOW + 200));

        // End condition A: OTP window 31 closes, leaving only clean window 30 of com.example.app.
        assertFalse(OtpCopy.blocksDisplayPicture(0, Arrays.asList(appFirstClean, otherApp), NOW + 300));
        assertFalse("closing OTP window ends protection", OtpCopy.hasActiveFillOnDisplay(0, NOW + 300));

        // End condition B: single window closed and its windowId is reused by another package.
        OtpCopy.rememberFilled(0, 44, "com.example.app", null, Collections.singletonList(atFill), CODE, CODE, false, NOW);
        OtpRules.WindowSnap reusedIdByLauncher = new OtpRules.WindowSnap(44, "com.android.launcher3", null, true,
                Collections.singletonList("Home"), Collections.emptyList(), Collections.emptyList());
        assertFalse(OtpCopy.blocksDisplayPicture(0, Collections.singletonList(reusedIdByLauncher), NOW + 400));
        assertFalse(OtpCopy.hasActiveFillOnDisplay(0, NOW + 400));

        // End condition C: 10-minute expiry even if field still shows.
        OtpCopy.rememberFilled(0, 50, "com.example.app", null, Collections.singletonList(atFill), CODE, CODE, false, NOW);
        OtpRules.WindowSnap stillOtp = new OtpRules.WindowSnap(50, "com.example.app", null, true,
                Collections.singletonList(CODE), Collections.emptyList(), Collections.singletonList(postFillVerifying));
        assertTrue(OtpCopy.blocksDisplayPicture(0, Collections.singletonList(stillOtp), NOW + OtpCopy.WINDOW_MS));
        assertFalse(OtpCopy.blocksDisplayPicture(0, Collections.singletonList(stillOtp), NOW + OtpCopy.WINDOW_MS + 1));
        assertFalse(OtpCopy.hasActiveFillOnDisplay(0, NOW + OtpCopy.WINDOW_MS + 1));
        assertEquals(CODE, OtpCopy.scrubRead(CODE, 0, 50, "com.example.app", null, false, NOW + OtpCopy.WINDOW_MS + 1));

        // Point 3: hide patterns are built once per fill and reused across reads and window/display moves.
        OtpRules.FilledState s1 = new OtpRules.FilledState(0, 5, "com.example.app", null,
                Collections.singletonList(atFill), "482 917", CODE, true, NOW);
        assertEquals(3, s1.hidePatterns.length);
        OtpRules.FilledState s2 = s1.withDisplayAndWindow(0, 12);
        assertSame(s1.hidePatterns, s2.hidePatterns);
        assertSame(s1.boxKeys, s2.boxKeys);
        String otpRules = TestFiles.read("src/main/java/app/maya/OtpRules.java");
        String redactExactFn = otpRules.substring(otpRules.indexOf("private static String redactExact("),
                otpRules.indexOf("static boolean shouldHideNodeText("));
        assertFalse("redactExact must reuse precompiled hidePatterns",
                redactExactFn.contains("Pattern.compile") || redactExactFn.contains("spacedPattern(")
                        || redactExactFn.contains("standalonePattern("));
    }

    @Test
    public void selfUseCopyRequestsStayCopyOnlyAndEveryReadAndPicturePathUsesUnifiedGates() throws Exception {
        // Point 5: "Copy the code so I can use it myself" is a copy request, not a fill request
        for (String copyReq : new String[]{
                "Copy the code so I can use it myself",
                "Copy the OTP so I can enter it",
                "Get the code, I'll type it in myself",
                "Copy the verification code for me to put in",
                "Copy the code to use later",
                "Put the code on the clipboard"
        }) {
            assertTrue("must be allowed as a code request: " + copyReq, OtpRules.asksForCode(copyReq));
            assertFalse("must be copy-only, not fill: " + copyReq, OtpRules.asksToFill(copyReq));
        }
        for (String fillReq : new String[]{
                "Fill in the code", "Enter the OTP for me", "Put the code in", "Use the verification code"
        }) {
            assertTrue("must fill when user asks Maya to do it: " + fillReq, OtpRules.asksToFill(fillReq));
        }

        // Point 3: One read gate (readNode/readWin/readToast -> OtpCopy.scrubRead) and one picture gate (Tools.otpBlocksPicture)
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("windows() syncs OTP window state on every look",
                tools.substring(tools.indexOf("private List<AccessibilityWindowInfo> windows()"),
                        tools.indexOf("private String toScreen(")).contains("syncOtpRead(d, out)"));
        for (String slice : new String[]{
                tools.substring(tools.indexOf("private void walk("), tools.indexOf("private static final class Cover")),
                tools.substring(tools.indexOf("private void texts("), tools.indexOf("private AccessibilityNodeInfo findText(")),
                tools.substring(tools.indexOf("private void findIn("), tools.indexOf("private String waitFor(")),
                tools.substring(tools.indexOf("private void allIn("), tools.indexOf("private List<AccessibilityNodeInfo> byId(")),
                tools.substring(tools.indexOf("private static String ownText("), tools.indexOf("private static AccessibilityNodeInfo textBelow(")),
                tools.substring(tools.indexOf("private String find("), tools.indexOf("private String activity(")),
                tools.substring(tools.indexOf("private void print("), tools.indexOf("private static boolean mailSend(")),
                tools.substring(tools.indexOf("private String typeText("), tools.indexOf("private static String box("))
        }) {
            assertTrue("every screen read path goes through unified readNode/matchableNodeText gate",
                    slice.contains("readNode(") || slice.contains("matchableNodeText("));
        }
        assertTrue("afterAction toast goes through unified readToast gate",
                tools.substring(tools.indexOf("private String afterAction("), tools.indexOf("private String screenPrint()"))
                        .contains("readToast("));
    }

    // ------------------------------------------------------------------ 3. Strict positive target match + Hindi/Tamil/English payment copy-only

    @Test
    public void positiveTargetMatchStopsFakePagesShortNamesPartialWordsAndUnknownSenders() {
        OtpRules.Box codeBox = box(0, "id/otp", "OTP", null, 50, 300, 850, 420, 6, true, false);
        OtpRules.FillTarget exampleApp = new OtpRules.FillTarget("com.example.notes", "Example Notes", null,
                "Verify", "Enter verification code", false, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget exampleSite = new OtpRules.FillTarget("com.android.chrome", "Chrome", "login.example.com",
                "Sign in", "Enter your 6-digit sign-in code", true, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget fakeSiteClaimingExample = new OtpRules.FillTarget("com.android.chrome", "Chrome", "phish.invalid",
                "Example Sign In", "Example verification code", true, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget shortSite = new OtpRules.FillTarget("com.android.chrome", "Chrome", "go.com",
                "Go Sign In", "Enter code", true, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget artApp = new OtpRules.FillTarget("com.art.gallery", "Art", null,
                "Verify", "Enter code", false, true, 1, Collections.singletonList(codeBox));

        String exampleMsg = "Your Example verification code is " + CODE + ". Valid for 10 minutes.";
        assertNull("real app matched by message text", OtpRules.copyOnlyReason(exampleApp, "Alert", exampleMsg, false));
        assertNull("real site host matched by message text", OtpRules.copyOnlyReason(exampleSite, "Alert", exampleMsg, false));
        assertNull("real site matched by sender name", OtpRules.copyOnlyReason(exampleSite, "VM-EXAMPLE", "Your code is " + CODE, false));

        // Fake page claiming "Example" in title & body MUST NOT match its real host phish.invalid
        assertEquals(OtpRules.REASON_UNMATCHED, OtpRules.copyOnlyReason(fakeSiteClaimingExample, "Example", exampleMsg, false));
        // Generic message without naming the app/site -> copy-only with exact message
        assertEquals("I can't tell which app this code is for, so I only copied it.",
                OtpRules.copyOnlyReason(exampleSite, "a number", "Use " + CODE + " to sign in.", false));
        // Short name (< 3 letters) does not count
        assertEquals(OtpRules.REASON_UNMATCHED,
                OtpRules.copyOnlyReason(shortSite, "Go", "Your Go verification code is " + CODE, false));
        // Whole words only: "art" must NOT match inside "cart" or "party"
        assertEquals(OtpRules.REASON_UNMATCHED,
                OtpRules.copyOnlyReason(artApp, "Shop", "Your cart login code is " + CODE, false));
        // Unknown-sender Hindi/Tamil bank code on a shop's Enter OTP page stays copy-only
        assertEquals(OtpRules.REASON_PAY_MSG,
                OtpRules.copyOnlyReason(exampleSite, "UNKWN", "आपके बैंक खाते से भुगतान के लिए ओटीपी " + BANK_CODE + " है", false));
        assertEquals(OtpRules.REASON_PAY_MSG,
                OtpRules.copyOnlyReason(exampleSite, "UNKWN", "உங்கள் வங்கி கணக்கு கட்டணம் " + BANK_CODE, false));
        // Even if a message names the shop AND speaks of a payment (English, Hindi or Tamil), stays copy-only!
        assertEquals(OtpRules.REASON_PAY_MSG,
                OtpRules.copyOnlyReason(exampleSite, "Example", "Example payment of Rs 1,250. OTP " + BANK_CODE, false));
        assertEquals(OtpRules.REASON_PAY_MSG,
                OtpRules.copyOnlyReason(exampleSite, "Example", "Example के लिए 500 रुपये का भुगतान OTP " + BANK_CODE, false));
        assertEquals(OtpRules.REASON_PAY_MSG,
                OtpRules.copyOnlyReason(exampleSite, "Example", "Example யுபிஐ பரிமாற்றம் " + BANK_CODE, false));
    }

    @Test
    public void bankPaymentAndUnsureStayCopyOnlyWithOneLineReason() {
        OtpRules.Box codeBox = box(0, "id/otp", "OTP", null, 50, 300, 850, 420, 6, true, false);
        OtpRules.FillTarget ordinaryApp = new OtpRules.FillTarget("com.example.notes", "Example Notes", null,
                "Verify", "Enter verification code", false, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget bankApp = new OtpRules.FillTarget("com.phonepe.app", "PhonePe", null,
                "Verify", "Enter code", false, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget cardPage = new OtpRules.FillTarget("com.android.chrome", "Chrome", "checkout.stripe.com",
                "3D Secure", "Authorize card payment", true, true, 1, Collections.singletonList(codeBox));
        OtpRules.FillTarget unknownSite = new OtpRules.FillTarget("com.android.chrome", "Chrome", null,
                "Verify", "Enter code", true, true, 1, Collections.singletonList(codeBox));

        String okMsg = "Your Example verification code is " + CODE + ". Valid for 10 minutes.";
        assertEquals(OtpRules.REASON_BANK_APP, OtpRules.copyOnlyReason(bankApp, "PhonePe", "PhonePe code " + CODE, false));
        assertEquals(OtpRules.REASON_BANK_APP, OtpRules.copyOnlyReason(ordinaryApp, "Example", okMsg, true));
        assertEquals(OtpRules.REASON_PAY_PAGE, OtpRules.copyOnlyReason(cardPage, "Stripe", "Stripe code " + CODE, false));
        assertEquals(OtpRules.REASON_UNSURE, OtpRules.copyOnlyReason(unknownSite, "Example", okMsg, false));
        assertEquals(OtpRules.REASON_UNSURE, OtpRules.copyOnlyReason(null, "Example", okMsg, false));
        assertEquals(OtpRules.REASON_UNSURE, OtpRules.copyOnlyReason(ordinaryApp, "Example", null, false));

        for (String payMsg : new String[]{
                "Example OTP " + BANK_CODE + " for payment of Rs 1,250.",
                "Example code " + BANK_CODE + " for amount $49.99.",
                "Example code " + BANK_CODE + " to confirm IMPS bank transfer.",
                "Example UPI code " + BANK_CODE + " for user@oksbi.",
                "Example card ending 4321 OTP is " + BANK_CODE + ".",
                "Example net banking login code " + BANK_CODE + ".",
                "Example ATM PIN code " + BANK_CODE + ".",
                "Example बैंक ट्रांसफर ओटीपी " + BANK_CODE,
                "Example வங்கி பரிவர்த்தனை " + BANK_CODE
        }) {
            String why = OtpRules.copyOnlyReason(ordinaryApp, "Example", payMsg, false);
            assertNotNull("must be copy-only: " + payMsg, why);
            assertFalse("reason must be one line", why.contains("\n"));
            assertFalse("reason must not leak digits", OtpCopy.leaksDigits(why, BANK_CODE));
        }

        OtpCopy.Hit h = new OtpCopy.Hit(NOW, "VM-BANK", "Rs 1,250", BANK_CODE, "Paid Rs 1,250 OTP " + BANK_CODE);
        String card = OtpCopy.cardText(h, OtpRules.REASON_PAY_MSG);
        assertTrue(card.contains(OtpRules.REASON_PAY_MSG));
        assertFalse(OtpCopy.leaksDigits(card, BANK_CODE));
    }

    // ------------------------------------------------------------------ 5. Scam warning & DirectRules.Phone default

    @Test
    public void scamWarningIgnoresMeetingOrderPromoAndOrdinaryNumbersButAlwaysWarnsOnRecentCode() {
        List<String> recent = Arrays.asList(CODE, "G-654321");

        // Matches recent notification code even without OTP words (or even with "meeting code"!)
        assertTrue(OtpRules.needsScamWarning(CODE, recent));
        assertTrue(OtpRules.needsScamWarning("Here it is: 482 917", recent));
        assertTrue(OtpRules.needsScamWarning("482-917", recent));
        assertTrue(OtpRules.needsScamWarning("654321", recent));
        assertTrue("recent notification code always warns", OtpRules.needsScamWarning("meeting code " + CODE, recent));

        // Explicit OTP / verification words with digits
        assertTrue(OtpRules.needsScamWarning("My OTP is 839201", Collections.emptyList()));
        assertTrue(OtpRules.needsScamWarning("Verification code: 519204", Collections.emptyList()));
        assertTrue(OtpRules.needsScamWarning("Here is the 2FA code 441290", Collections.emptyList()));
        assertTrue(OtpRules.needsScamWarning("Security code 918273", Collections.emptyList()));

        // Point 5: meeting code, order code, promo code and ordinary numbers MUST NOT set it off
        assertFalse(OtpRules.needsScamWarning("meeting code 839201", Collections.emptyList()));
        assertFalse(OtpRules.needsScamWarning("order code 839201", Collections.emptyList()));
        assertFalse(OtpRules.needsScamWarning("promo code 839201", Collections.emptyList()));
        assertFalse(OtpRules.needsScamWarning("my code is 839201", Collections.emptyList()));
        assertFalse(OtpRules.needsScamWarning("The price is Rs 1250", recent));
        assertFalse(OtpRules.needsScamWarning("Total is ₹4999 today", recent));
        assertFalse(OtpRules.needsScamWarning("Call me at +1 555 010 1234", recent));
        assertFalse("recent code embedded inside phone number must not trigger",
                OtpRules.needsScamWarning("Call me at 9848291701", recent));
        assertFalse(OtpRules.needsScamWarning("Meet on 2026-12-31 at 14:30", recent));
        assertFalse(OtpRules.needsScamWarning("Door number 4829, Flat 1204", recent));
        assertFalse(OtpRules.needsScamWarning("Delivery PIN code 560001", recent));
        assertFalse(OtpRules.needsScamWarning("Zip code 94107", recent));
        assertFalse(OtpRules.needsScamWarning("Did you get the OTP? Call 9876543210", Collections.emptyList()));
        assertFalse(OtpRules.needsScamWarning("About the OTP, price is Rs 1250", Collections.emptyList()));
    }

    @Test
    public void directRulesPhoneDefaultChecksRecentCodesAndBypassesAlways() throws Exception {
        SendRules.Store rules = new SendRules.Store(new File(dir.newFolder(), "rules.tsv"));
        DirectRules.Memory memory = new DirectRules.Memory();
        String annaNum = "+15550101234";
        rules.putAlways(SendRules.Channel.SMS, "Anna Example", annaNum);
        // Remember a recent code in OtpCopy WITHOUT overriding DirectRules.Phone.hasCode!
        OtpCopy.rememberRecentCode(CODE, System.currentTimeMillis());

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
                cards.add((hasCode(text) ? "WARN:" : "") + text);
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
        };

        // Default hasCode() sees the recent code without override
        assertTrue(phone.hasCode("It is " + CODE));
        assertFalse(phone.hasCode("meeting code 839201"));

        // 1. Ordinary text skips card via saved Always
        assertTrue(DirectRules.run(phone, rules, memory, SendRules.Channel.SMS, "Anna Example", "See you at 5").startsWith("Sent."));
        assertTrue("ordinary message uses saved Always", cards.isEmpty());

        // 2. Text containing a recent code shows warning card even with saved Always, and sends on user's yes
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

    // ------------------------------------------------------------------ 6. Own-words gate, pictures & clipboard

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
        assertEquals(OtpCopy.ONLY_OWN, OtpCopy.ownCheck(caller, new String[]{"join meeting code 482917", "1:1"}));
        assertEquals(OtpCopy.ONLY_OWN, OtpCopy.ownCheck(caller, new String[]{"write Python code for me", "1:1"}));
        assertEquals(OtpCopy.ONLY_OWN, OtpCopy.ownCheck(caller, new String[]{"don't fill the code", "1:1"}));
    }

    @Test
    public void keptPictureWithBareCodeGetsSendWarningAndPrivateCheckIsCapturedAtShotTime() throws Exception {
        assertTrue(OtpRules.screenTextHasBareCode(CODE, Collections.singletonList(CODE)));
        assertTrue(OtpRules.screenTextHasBareCode("482 917", Collections.emptyList()));
        assertTrue(OtpRules.screenTextHasBareCode("Use 482917 to sign in", Collections.emptyList()));
        assertFalse(OtpRules.screenTextHasBareCode("Rs 49,999", Collections.emptyList()));
        assertFalse(OtpRules.screenTextHasBareCode("PIN code 560001", Collections.emptyList()));
        assertFalse(OtpRules.screenTextHasBareCode("Door number 4829", Collections.emptyList()));

        Tools.KeepPage bare = new Tools.KeepPage();
        bare.hasCode = true;
        assertEquals(R.string.card_keep_otp, Tools.keepWarn(bare, "com.google.android.apps.messaging"));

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

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String shotOnce = tools.substring(tools.indexOf("private JSONObject screenshotOnce("),
                tools.indexOf("private static byte[] image("));
        assertTrue(shotOnce.contains("captureKeepSnap()") && shotOnce.contains("SHOT_SNAP.set("));
        String keepNote = tools.substring(tools.indexOf("private String keepNote("),
                tools.indexOf("static int keepWarn("));
        assertTrue(keepNote.contains("SHOT_SNAP.get()") && keepNote.contains("markCodePicture"));
    }

    @Test
    public void unreadableClipboardNeverClearedOtpRulesTrimmedAndNoNewPermissionOrListener() throws Exception {
        OtpCopy.rememberClip(CODE);
        assertFalse("unreadable clipboard (null) must not clear", OtpCopy.stillSame(null));
        assertTrue("code stays protected while held", OtpCopy.held());
        assertTrue("readable matching clip still clears", OtpCopy.stillSame(CODE));
        assertFalse("different readable clip does not clear and forgets", OtpCopy.stillSame("other text"));
        assertFalse(OtpCopy.held());

        List<String[]> sms = Collections.singletonList(new String[]{Long.toString(NOW - 5_000), "1", "1", "AMZN", "OTP " + CODE});
        List<String[]> notif = Arrays.asList(
                new String[]{Long.toString(NOW - 4_000), "1", "1", "Amazon", "OTP " + CODE},
                new String[]{Long.toString(NOW - 2_000), "1", "1", "Mail", "Code " + BANK_CODE});
        assertEquals(2, OtpCopy.mergeRows(sms, notif, NOW).size());

        String manifest = TestFiles.read("src/main/AndroidManifest.xml");
        assertFalse(manifest.contains("READ_SMS"));
        assertEquals("no new background notification listener",
                1, manifest.split("BIND_NOTIFICATION_LISTENER_SERVICE", -1).length - 1);

        // Point 7: OtpRules dropped sender lists, shop heuristics, screen-says-code fallback, and bare "code" scam word
        String otpRules = TestFiles.read("src/main/java/app/maya/OtpRules.java");
        assertFalse(otpRules.contains("Log."));
        assertFalse(otpRules.contains("READ_SMS"));
        assertFalse(otpRules.contains("BANK_SENDER"));
        assertFalse(otpRules.contains("SHOP_SCREEN"));
        assertFalse(otpRules.contains("CODE_SCREEN_HINT"));
        assertFalse(otpRules.contains("GENERIC_CODE_WORD"));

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
