package app.maya;

import android.view.accessibility.AccessibilityNodeInfo;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests covering both directions for v2-join review points 1, 4, 5, 6, 7b, 7c and 8b.
 * All names, addresses and codes here are made up.
 */
public class V2JoinReviewFixesTest {
    private static final String GMS = "com.google.android.gms";
    private static final String ACCT = "sam.taylor@example.com";
    private static final String CODE = "482917";
    private static final long NOW = 1_800_000_000_000L;

    @After
    public void cleanup() {
        SignInGuard.clearForTests();
        AccountGuard.clearForTests();
        OtpCopy.forgetClip();
        OtpCopy.forgetFilled();
        OtpCopy.forgetRecentCodes();
        OtpCopy.forgetCodePictures();
    }

    private static final class StubNode extends AccessibilityNodeInfo {
        String pkg;
        String cls = "android.view.View";
        String viewId;
        String text;
        String desc;
        String hint;
        int windowId = 7;
        boolean visible = true;
        boolean enabled = true;
        boolean editable;
        boolean password;
        boolean clickable;
        boolean showingHint;
        StubNode parent;
        final List<StubNode> children = new ArrayList<>();

        StubNode add(StubNode child) {
            child.parent = this;
            if (child.pkg == null) child.pkg = this.pkg;
            child.windowId = this.windowId;
            children.add(child);
            return this;
        }

        @Override public CharSequence getPackageName() { return pkg; }
        @Override public CharSequence getClassName() { return cls; }
        @Override public String getViewIdResourceName() { return viewId; }
        @Override public CharSequence getText() { return text; }
        @Override public CharSequence getContentDescription() { return desc; }
        @Override public CharSequence getHintText() { return hint; }
        @Override public int getWindowId() { return windowId; }
        @Override public boolean isVisibleToUser() { return visible; }
        @Override public boolean isEnabled() { return enabled; }
        @Override public boolean isEditable() { return editable; }
        @Override public boolean isPassword() { return password; }
        @Override public boolean isClickable() { return clickable; }
        @Override public boolean isShowingHintText() { return showingHint; }
        @Override public AccessibilityNodeInfo getParent() { return parent; }
        @Override public int getChildCount() { return children.size(); }
        @Override public AccessibilityNodeInfo getChild(int index) { return children.get(index); }
    }

    private static OtpRules.Box box(int index, String viewId, String hint, String desc,
                                    int left, int top, int right, int bottom, int maxLen,
                                    boolean focused) {
        return new OtpRules.Box(index, viewId, "android.widget.EditText", hint, desc, null,
                left, top, right, bottom, maxLen, focused, false, true, true, true, false);
    }

    // ------------------------------------------------------------------ Point 1

    @Test
    public void point1KeptLoadsOffLockAndSurvivesConcurrentAccessAndBubbleReadsTraysOnMain() throws Exception {
        CountDownLatch inDiskRead = new CountDownLatch(1);
        CountDownLatch releaseDiskRead = new CountDownLatch(1);
        Map<String, String> diskData = new HashMap<>();
        diskData.put("c1", "old-disk");
        diskData.put("c2", "deleted-disk");
        diskData.put("c3", "only-disk");

        ChatActivity.Kept.Store blockingStore = new ChatActivity.Kept.Store() {
            @Override
            public Map<String, String> loadAll() {
                inDiskRead.countDown();
                try {
                    releaseDiskRead.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new HashMap<>(diskData);
            }
            @Override public void remove(String id) {}
            @Override public void write(Map<String, String> batch) {}
            @Override public void scheduleFlush(Runnable flush) {}
            @Override public void cancelFlush(Runnable flush) {}
        };

        ChatActivity.Kept kept = new ChatActivity.Kept(blockingStore);
        AtomicReference<Map<String, String>> bgSnap = new AtomicReference<>();
        Thread bg = new Thread(() -> bgSnap.set(kept.snapshot()));
        bg.start();
        assertTrue("background thread reached disk read", inDiskRead.await(5, TimeUnit.SECONDS));

        // While disk read is blocked on the background thread, main-thread put/get/remove must NOT block on any lock.
        kept.put("c1", "typed-now");
        assertEquals("put/get complete immediately while disk read is in progress", "typed-now", kept.get("c1"));
        kept.remove("c2");
        assertNull("removed draft stays null while disk read is in progress", kept.get("c2"));

        releaseDiskRead.countDown();
        bg.join(5000);
        assertFalse("background snapshot finished", bg.isAlive());
        assertEquals("newer in-memory write is not overwritten by disk load", "typed-now", kept.get("c1"));
        assertNull("removed key is not resurrected by disk load", kept.get("c2"));
        assertEquals("disk-only key loaded", "only-disk", kept.get("c3"));
        assertEquals("typed-now", bgSnap.get().get("c1"));
        assertNull(bgSnap.get().get("c2"));
        assertEquals("only-disk", bgSnap.get().get("c3"));

        // Concurrent readers and writers must never throw ConcurrentModificationException.
        ChatActivity.Kept.Store memStore = new ChatActivity.Kept.Store() {
            @Override public Map<String, String> loadAll() { return Collections.singletonMap("seed", "hello"); }
            @Override public void remove(String id) {}
            @Override public void write(Map<String, String> batch) {}
            @Override public void scheduleFlush(Runnable flush) {}
            @Override public void cancelFlush(Runnable flush) {}
        };
        ChatActivity.Kept shared = new ChatActivity.Kept(memStore);
        AtomicReference<Throwable> err = new AtomicReference<>();
        Thread writer = new Thread(() -> {
            try {
                for (int i = 0; i < 1500; i++) {
                    String k = "chat-" + (i % 25);
                    if (i % 3 == 0) shared.remove(k);
                    else shared.put(k, "draft-" + i);
                    if (i % 20 == 0) shared.flush();
                }
            } catch (Throwable t) {
                err.compareAndSet(null, t);
            }
        });
        Thread reader = new Thread(() -> {
            try {
                for (int i = 0; i < 1500; i++) {
                    Map<String, String> snap = shared.snapshot();
                    for (Map.Entry<String, String> e : snap.entrySet()) {
                        if (e.getKey() == null) throw new AssertionError("null key");
                    }
                    Set<String> ks = shared.keySet();
                    for (String k : ks) {
                        if (k == null) throw new AssertionError("null keySet entry");
                    }
                }
            } catch (Throwable t) {
                err.compareAndSet(null, t);
            }
        });
        writer.start();
        reader.start();
        writer.join(10_000);
        reader.join(10_000);
        assertNull("no concurrent modification or race failure", err.get());

        // Bubble.checkBackground loads texts off main thread and reads PENDING_FILES/LINUX_CHIPS on main thread.
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        String bgMethod = bubble.substring(bubble.indexOf("private void checkBackground(boolean now)"),
                bubble.indexOf("private void paintBackgroundChip()"));
        int runOnMain = bgMethod.indexOf("svc.runOnMain(");
        assertTrue(bgMethod.indexOf("ChatActivity.keptDraftTexts()") > 0
                && bgMethod.indexOf("ChatActivity.keptDraftTexts()") < runOnMain);
        assertTrue(bgMethod.indexOf("ChatActivity.keptDrafts(texts)") > runOnMain);
        assertFalse("Bubble must never call keptDrafts() off main thread", bgMethod.contains("ChatActivity.keptDrafts()"));
    }

    // ------------------------------------------------------------------ Point 4

    @Test
    public void point4GoogleTwoStepOffersFillOnlyOnRealGoogleHostsAndGmsAndKeepsFlowAlive() {
        OtpRules.Box otpBox = box(0, "id/totpPin", "Enter code", null, 50, 300, 850, 420, 6, true);
        String googleSms = "G-482913 is your Google verification code.";

        // Positive: real google.* hosts and com.google.android.gms allow direct fill with scam warning intact.
        for (String host : new String[]{"accounts.google.com", "google.com", "accounts.google.co.in",
                "google.co.uk", "google.de"}) {
            OtpRules.FillTarget t = new OtpRules.FillTarget("com.android.chrome", "Chrome", host,
                    "2-Step Verification", "Enter the code G-", true, true, 1, Collections.singletonList(otpBox));
            assertTrue("real google host yields google target name: " + host, OtpRules.targetNames(t).contains("google"));
            assertNull("real google host offers direct fill: " + host,
                    OtpRules.copyOnlyReason(t, "Google", googleSms, false));
        }
        OtpRules.FillTarget gmsTarget = new OtpRules.FillTarget(GMS, "Google Play services", null,
                "2-Step Verification", "Enter the code G-", false, true, 2, Collections.singletonList(otpBox));
        assertTrue("GMS yields google target name", OtpRules.targetNames(gmsTarget).contains("google"));
        assertNull("GMS offers direct fill", OtpRules.copyOnlyReason(gmsTarget, "Google", googleSms, false));
        assertEquals("482913", OtpRules.codeCharsForBoxes("G-482913", 1, false, "Enter the code G-"));
        assertTrue("Google 2FA code still triggers scam warning if forwarded",
                OtpRules.needsScamWarning("Code is 482913", Collections.singletonList("G-482913")));

        // Negative: pages merely saying "Google", look-alike hosts, non-GMS apps, and payment messages stay copy-only.
        for (String badHost : new String[]{"phish.invalid", "google.evil.com", "accounts.google.com.evil.com",
                "google.invalid", "notgoogle.com"}) {
            OtpRules.FillTarget fake = new OtpRules.FillTarget("com.android.chrome", "Chrome", badHost,
                    "Google 2-Step Verification", "Enter your Google verification code", true, true, 1,
                    Collections.singletonList(otpBox));
            assertFalse("fake host must not yield google: " + badHost, OtpRules.targetNames(fake).contains("google"));
            assertEquals("fake host stays copy-only: " + badHost, OtpRules.REASON_UNMATCHED,
                    OtpRules.copyOnlyReason(fake, "Google", googleSms, false));
        }
        for (String badPkg : new String[]{"com.evil.google", "com.phish.clone"}) {
            OtpRules.FillTarget fakeApp = new OtpRules.FillTarget(badPkg, "Google", null,
                    "Google 2-Step Verification", "Enter code", false, true, 3, Collections.singletonList(otpBox));
            assertFalse("non-GMS app must not yield google: " + badPkg, OtpRules.targetNames(fakeApp).contains("google"));
            assertEquals("non-GMS app stays copy-only: " + badPkg, OtpRules.REASON_UNMATCHED,
                    OtpRules.copyOnlyReason(fakeApp, "Google", googleSms, false));
        }
        OtpRules.FillTarget realGoogle = new OtpRules.FillTarget("com.android.chrome", "Chrome", "accounts.google.com",
                "2-Step Verification", "Enter the code", true, true, 1, Collections.singletonList(otpBox));
        assertEquals("payment message stays copy-only even on Google", OtpRules.REASON_PAY_MSG,
                OtpRules.copyOnlyReason(realGoogle, "Google", "Google payment of Rs 500. OTP 739120", false));

        // Sign-in flow stays alive on Google's 2FA page, and tapping the OTP box shows NO sign-in card.
        SignInGuard.Press startBtn = SignInGuard.Press.tap(
                "com.android.chrome", "Chrome", "https://shop.example.com/login",
                "Continue with Google", "google_btn", "https://accounts.google.com/o/oauth2/v2/auth",
                "Continue with Google", Arrays.asList("ShopZone", "Continue with Google"), false);
        SignInGuard.Analysis aStart = SignInGuard.evaluate("run-g2fa", "Check orders on ShopZone", false, startBtn, 1000L);
        assertEquals(SignInGuard.Decision.ASK_SIGN_IN, aStart.decision);
        SignInGuard.recordApprovedPress("run-g2fa", aStart, null, 1000L);
        assertTrue(SignInGuard.consumeFlowStep("run-g2fa", aStart.realKey, true, false, ACCT,
                Collections.singletonList(ACCT), Collections.<String>emptyList(), false, false, 1500L));

        List<String> twoStepTexts = Arrays.asList("2-Step Verification", ACCT, "Enter the code", "G-", "Next");
        SignInGuard.afterPress("run-g2fa", "com.android.chrome",
                "https://accounts.google.com/v3/signin/challenge/totp", twoStepTexts, 2000L);
        assertTrue("sign-in flow stays alive on Google 2FA page", SignInGuard.hasActiveFlow("run-g2fa", 2000L));

        // Tapping the OTP text box on Google's page asks NO sign-in card and does NOT kill the flow.
        SignInGuard.Press otpBoxTap = new SignInGuard.Press(
                false, false, false, "com.android.chrome", "Chrome",
                "https://accounts.google.com/v3/signin/challenge/totp", "Enter code", "totpPin", "", "ed:totpPin",
                "", twoStepTexts, false, false, true, false, false, false, false);
        assertEquals("no sign-in card when tapping OTP box on Google 2FA page", SignInGuard.Decision.NONE,
                SignInGuard.evaluate("run-g2fa", "Check orders on ShopZone", false, otpBoxTap, 2500L).decision);
        assertTrue("flow stays alive after tapping OTP box", SignInGuard.hasActiveFlow("run-g2fa", 2500L));

        // Same for native GMS 2FA screen.
        SignInGuard.afterPress("run-g2fa", GMS, null, twoStepTexts, 2600L);
        assertTrue("flow stays alive on GMS 2FA screen", SignInGuard.hasActiveFlow("run-g2fa", 2600L));
        SignInGuard.Press gmsBoxTap = new SignInGuard.Press(
                false, false, false, GMS, "Google Play services", null,
                "Enter code", "totpPin", "", "ed:totpPin", "", twoStepTexts,
                false, false, true, false, false, false, false);
        assertEquals(SignInGuard.Decision.NONE,
                SignInGuard.evaluate("run-g2fa", "Check orders on ShopZone", false, gmsBoxTap, 2700L).decision);

        // Following basic consent screen still uses the surviving flow with no second sign-in card.
        List<String> basicConsent = Arrays.asList("ShopZone wants to access your Google Account", ACCT,
                "Google will share your name, email address, and profile picture with ShopZone.", "Continue");
        SignInGuard.Press consentTap = SignInGuard.Press.tap(
                "com.android.chrome", "Chrome", "https://accounts.google.com/o/oauth2/v2/auth/consent",
                "Continue", "approve", "", "Continue", basicConsent, false);
        assertEquals("surviving flow still covers basic consent", SignInGuard.Decision.ALLOW_GRANTED,
                SignInGuard.evaluate("run-g2fa", "Check orders on ShopZone", false, consentTap, 3000L).decision);

        // Negative: leaving Google for a non-auth non-consent page still clears the flow; fake host is not authSurface.
        SignInGuard.afterPress("run-g2fa", "com.android.chrome", "https://shop.example.com/orders",
                Arrays.asList("ShopZone", "Your orders"), 3500L);
        assertFalse("leaving Google clears flow", SignInGuard.hasActiveFlow("run-g2fa", 3500L));
        assertFalse("look-alike accounts.google.com.evil.com is never an auth surface",
                SignInGuard.isAuthSurface("com.android.chrome", "https://accounts.google.com.evil.com/signin"));
        assertTrue("real accounts.google.co.in is an auth surface",
                SignInGuard.isAuthSurface("com.android.chrome", "https://accounts.google.co.in/signin"));
    }

    // ------------------------------------------------------------------ Point 5

    @Test
    public void point5EmailsCutOffEmailsAndFilledDigitsNeverReachBubbleWorkOrBrowserEcho() throws Exception {
        // Full and cut-off emails rejected everywhere.
        String clipped = "Continue with Google: sam.taylor@example…";
        String clippedAt = "Continue with Google: sam.taylor@";
        for (String bad : new String[]{ACCT, clipped, clippedAt, "sam.taylor@ex"}) {
            assertNull("safeProgressLabel rejects: " + bad, SignInGuard.safeProgressLabel(bad));
            assertNull("Work.safeTouchedLabel rejects: " + bad, Work.safeTouchedLabel(bad));
            assertNull("BrowserTools.safeEchoLabel rejects: " + bad, BrowserTools.safeEchoLabel(bad));
        }

        // Ordinary labels and @mentions still pass.
        for (String ok : new String[]{"Continue with Google", "Next", "Reply to @alex", "Search"}) {
            assertEquals(ok, SignInGuard.safeProgressLabel(ok));
            assertEquals(ok, Work.safeTouchedLabel(ok));
            assertEquals(ok, BrowserTools.safeEchoLabel(ok));
        }

        // Guard.buttonLabel never reads an editable child's filled digit or masked value (or a password value).
        StubNode wrapper = new StubNode();
        wrapper.pkg = "com.example.app";
        wrapper.clickable = true;
        StubNode digitEdit = new StubNode();
        digitEdit.editable = true;
        digitEdit.text = "4";
        wrapper.add(digitEdit);
        assertNull("clickable wrapper over filled editable split box does not read digit", Guard.buttonLabel(wrapper));

        StubNode maskedWrap = new StubNode();
        maskedWrap.pkg = "com.example.app";
        maskedWrap.clickable = true;
        StubNode maskedEdit = new StubNode();
        maskedEdit.editable = true;
        maskedEdit.text = "••••17";
        maskedWrap.add(maskedEdit);
        assertNull("clickable wrapper over masked editable OTP child does not read value", Guard.buttonLabel(maskedWrap));

        StubNode hintEdit = new StubNode();
        hintEdit.pkg = "com.example.app";
        hintEdit.editable = true;
        hintEdit.text = CODE;
        hintEdit.hint = "Enter code";
        assertEquals("editable field exposes hint, not typed value", "Enter code", Guard.buttonLabel(hintEdit));

        // Even a non-editable text child displaying a filled split digit ("4") or masked tail ("••••17") is hidden
        // from the bubble line and Work.past while the OTP fill is active on that window.
        long now = System.currentTimeMillis();
        OtpCopy.rememberFilled(0, 7, "com.example.app", null, Collections.<OtpRules.Box>emptyList(),
                CODE, CODE, true, now);

        StubNode textWrap = new StubNode();
        textWrap.pkg = "com.example.app";
        textWrap.windowId = 7;
        textWrap.clickable = true;
        StubNode digitText = new StubNode();
        digitText.text = "4";
        textWrap.add(digitText);
        assertNull("bubble tap label hides split digit on wrapper", Tools.safeProgressTapLabel(textWrap, "4"));
        assertNull("bubble tap label hides masked OTP on wrapper", Tools.safeProgressTapLabel(textWrap, "••••17"));
        assertNull("bubble tap label hides full code", Tools.safeProgressTapLabel(textWrap, CODE));
        assertEquals("Tools.touched hides split digit on wrapper", "", Tools.touched(textWrap));
        assertNull("Work.safeTouchedLabel hides filled code", Work.safeTouchedLabel("Code " + CODE));
        assertNull("BrowserTools.safeEchoLabel hides filled code", BrowserTools.safeEchoLabel(CODE));

        StubNode emailRow = new StubNode();
        emailRow.pkg = "com.example.app";
        emailRow.windowId = 7;
        emailRow.clickable = true;
        StubNode emailChild = new StubNode();
        emailChild.text = "Continue with Google: " + ACCT;
        emailRow.add(emailChild);
        assertEquals("Tools.touched hides email row from Work.past", "", Tools.touched(emailRow));

        // Positive direction: unrelated app (Calculator) keeps "4", and normal "Next" button on OTP screen keeps "Next".
        StubNode calcBtn = new StubNode();
        calcBtn.pkg = "com.android.calculator2";
        calcBtn.windowId = 99;
        calcBtn.clickable = true;
        calcBtn.text = "4";
        assertEquals("Calculator digit untouched", "4", Tools.safeProgressTapLabel(calcBtn, "4"));
        assertEquals("Calculator touched untouched", "4", Tools.touched(calcBtn));

        StubNode nextBtn = new StubNode();
        nextBtn.pkg = "com.example.app";
        nextBtn.windowId = 7;
        nextBtn.clickable = true;
        nextBtn.text = "Next";
        assertEquals("Next button on OTP screen stays visible", "Next", Tools.safeProgressTapLabel(nextBtn, "Next"));
        assertEquals("Next button touched stays visible", "Next", Tools.touched(nextBtn));

        // BrowserTools click echo uses sanitized showLabel rather than raw label.
        String bt = TestFiles.read("src/main/java/app/maya/BrowserTools.java");
        String clickFn = bt.substring(bt.indexOf("private String click("), bt.indexOf("private static boolean lostClick("));
        assertTrue("browser click echoes showLabel", clickFn.contains("showLabel == null ? \"\" : \" “\" + showLabel"));
        assertFalse("browser click must not echo raw label", clickFn.contains("label.isEmpty() ? \"\" : \" “\" + label"));
    }

    // ------------------------------------------------------------------ Point 6

    @Test
    public void point6PromptsMatchMcpServerAndThrowawaySubmitUsesOneCard() throws Exception {
        String sys = TestFiles.read("linux/system-prompt.md");
        String lite = TestFiles.read("linux/lite-prompt.md");
        String browser = TestFiles.read("linux/browser-prompt.md");

        assertFalse("system-prompt no longer hands codes over via ask+highlight", sys.contains("a password or code"));
        assertTrue("system-prompt clarifies shopping quick look on booking/travel line",
                sys.contains("for shopping, take one quick look first if not sure what options exist"));
        assertTrue("system-prompt aligns account rule with Maya's own card",
                sys.contains("do not call confirm before it"));
        assertFalse("system-prompt no longer contradicts Continue with Google on unexpected login",
                sys.contains("something unexpected appears (a login screen,"));

        assertTrue("lite-prompt matches McpServer on pay/delete/settings",
                lite.contains("Do not call phone_confirm before a pay, delete or settings press"));
        assertFalse("lite-prompt no longer asks confirm before buying/paying/deleting/settings",
                lite.contains("(posting, sending, buying, paying, deleting, changing a setting)"));
        assertTrue("lite-prompt aligns account rule with Maya's own card",
                lite.contains("do not call phone_confirm before it"));

        assertTrue("browser-prompt matches McpServer on pay/delete/settings",
                browser.contains("do not call confirm before a pay, delete or settings press"));
        assertFalse("browser-prompt no longer asks confirm before buying/paying/deleting",
                browser.contains("confirm before posting, sending, buying, paying or deleting"));
        assertTrue("browser-prompt aligns account rule with Maya's own card",
                browser.contains("do not call confirm before it"));

        // Throwaway address typed + submit = ONE card (one-shot, bound to run, site and address).
        SignInGuard.recordThrowawayGrant("run-tw", "shop.example.com", "temp@mail.tm", 1000L);
        SignInGuard.Press submitSame = SignInGuard.Press.submit(
                "browser", "shop.example.com", "https://shop.example.com/signup",
                "email", "Sign up", "temp@mail.tm", Arrays.asList("ShopZone", "Create account"), false, false, false);
        assertEquals("approved throwaway type covers submit on same site and address",
                SignInGuard.Decision.ALLOW_GRANTED,
                SignInGuard.evaluate("run-tw", "Open ShopZone", false, submitSame, 1500L).decision);

        // Negative directions: different site, different address, different run, or expired still ask.
        SignInGuard.Press otherSite = SignInGuard.Press.submit(
                "browser", "other.example.com", "https://other.example.com/signup",
                "email", "Sign up", "temp@mail.tm", Arrays.asList("Other", "Create account"), false, false, false);
        assertEquals(SignInGuard.Decision.ASK_THROWAWAY,
                SignInGuard.evaluate("run-tw", "Open Other", false, otherSite, 1500L).decision);

        SignInGuard.Press otherAddr = SignInGuard.Press.submit(
                "browser", "shop.example.com", "https://shop.example.com/signup",
                "email", "Sign up", "second@mail.tm", Arrays.asList("ShopZone", "Create account"), false, false, false);
        assertEquals(SignInGuard.Decision.ASK_THROWAWAY,
                SignInGuard.evaluate("run-tw", "Open ShopZone", false, otherAddr, 1500L).decision);

        assertEquals("different run still asks", SignInGuard.Decision.ASK_THROWAWAY,
                SignInGuard.evaluate("run-other", "Open ShopZone", false, submitSame, 1500L).decision);
        assertEquals("expired throwaway grant still asks", SignInGuard.Decision.ASK_THROWAWAY,
                SignInGuard.evaluate("run-tw", "Open ShopZone", false, submitSame, 1000L + SignInGuard.GRANT_MS).decision);

        // Strictly one-shot: consuming once causes a second submit to ask again.
        SignInGuard.recordThrowawayGrant("run-tw-once", "shop.example.com", "temp@mail.tm", 2000L);
        assertTrue(SignInGuard.consumeThrowawayGrant("run-tw-once", "shop.example.com", "temp@mail.tm", 2100L));
        assertFalse(SignInGuard.consumeThrowawayGrant("run-tw-once", "shop.example.com", "temp@mail.tm", 2200L));
        assertEquals(SignInGuard.Decision.ASK_THROWAWAY,
                SignInGuard.evaluate("run-tw-once", "Open ShopZone", false, submitSame, 2200L).decision);

        // Unknown site ("this site") never records a grant.
        SignInGuard.recordThrowawayGrant("run-tw-unk", "this site", "temp@mail.tm", 3000L);
        assertFalse(SignInGuard.hasThrowawayGrant("run-tw-unk", "shop.example.com", "temp@mail.tm", 3100L));
    }

    // ------------------------------------------------------------------ Points 7b & 7c

    @Test
    public void point7bUnfocusedMultipleCodeBoxesStayCopyOnlyAndSplitRowNeedsLabelOrMaxOne() {
        // Two unfocused explicit OTP fields -> empty (copy-only, never pick explicit.get(0)).
        List<OtpRules.Box> twoUnfocused = Arrays.asList(
                box(0, "id/otp_primary", "First verification code", null, 50, 200, 850, 320, 6, false),
                box(1, "id/otp_secondary", "Second verification code", null, 50, 380, 850, 500, 6, false));
        assertTrue("multiple unfocused OTP fields stay copy-only",
                OtpRules.selectCodeBoxes(twoUnfocused, "Enter codes", 6).isEmpty());

        // Positive: when one of the multiple OTP fields IS focused, pick that exact focused field.
        List<OtpRules.Box> secondFocused = Arrays.asList(
                box(0, "id/otp_primary", "First verification code", null, 50, 200, 850, 320, 6, false),
                box(1, "id/otp_secondary", "Second verification code", null, 50, 380, 850, 500, 6, true));
        List<OtpRules.Box> picked = OtpRules.selectCodeBoxes(secondFocused, "Enter codes", 6);
        assertEquals(1, picked.size());
        assertEquals(1, picked.get(0).index);

        // Positive: a single unfocused OTP field is still picked.
        assertEquals(1, OtpRules.selectCodeBoxes(Collections.singletonList(twoUnfocused.get(0)), "", 6).size());

        // Split row: 6 narrow unlabelled multi-char boxes (maxLen != 1) must NOT be picked even if count == codeLength.
        List<OtpRules.Box> unlabelledGrid = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            unlabelledGrid.add(box(i, "id/cell_" + i, null, null, 60 + i * 120, 400, 150 + i * 120, 500, -1, i == 0));
        }
        assertTrue("unlabelled narrow row with maxLen != 1 must not be picked",
                OtpRules.selectCodeBoxes(unlabelledGrid, "", 6).isEmpty());

        // Positive A: 6 narrow unlabelled boxes with maxLen == 1 ARE picked.
        List<OtpRules.Box> maxOneRow = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            maxOneRow.add(box(i, null, null, null, 60 + i * 120, 400, 150 + i * 120, 500, 1, i == 0));
        }
        assertEquals(6, OtpRules.selectCodeBoxes(maxOneRow, "", 6).size());

        // Positive B: 6 narrow boxes with maxLen == -1 but a code label ARE picked.
        List<OtpRules.Box> labelledRow = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            labelledRow.add(box(i, null, null, "Digit " + (i + 1), 60 + i * 120, 400, 150 + i * 120, 500, -1, i == 0));
        }
        assertEquals(6, OtpRules.selectCodeBoxes(labelledRow, "", 6).size());
    }

    @Test
    public void point7cSecondCopyCodeForSameCodeAndBoxInOneJobDoesNotFillAgain() throws Exception {
        OtpRules.Box otpBox = box(0, "com.example:id/otp", "Enter verification code", null, 50, 300, 850, 420, 6, true);
        OtpRules.Box otherBox = box(0, "com.example:id/otp_backup", "Backup verification code", null, 50, 500, 850, 620, 6, true);
        OtpRules.FillTarget target = new OtpRules.FillTarget("com.example.app", "Example", null,
                "Verify", "Enter verification code", false, true, 7, Collections.singletonList(otpBox));
        OtpRules.FillTarget otherBoxTarget = new OtpRules.FillTarget("com.example.app", "Example", null,
                "Verify", "Enter verification code", false, true, 7, Collections.singletonList(otherBox));

        long now = System.currentTimeMillis();
        OtpCopy.rememberFilled(0, 7, "com.example.app", null, target.boxes, CODE, CODE, false, now,
                target.boxesSignature(), "job-1");

        // Same job, same code, same box -> alreadyFilled returns true AND fillOrCopy skips card and fillDirect.
        assertTrue("same job + code + box skips re-fill", OtpCopy.alreadyFilled("job-1", 0, target, CODE, now + 1000));
        AtomicInteger fillCalls = new AtomicInteger();
        OtpCopy.FillDriver driver = new OtpCopy.FillDriver() {
            @Override public OtpRules.FillTarget readTarget(int codeLen) { return target; }
            @Override public boolean isMoneyApp(String pkg) { return false; }
            @Override public boolean isMessagingApp(String pkg) { return false; }
            @Override public int displayId() { return 0; }
            @Override public String fillDirect(OtpRules.FillTarget before, String rawCode, String toType,
                                               String sender, String body) {
                fillCalls.incrementAndGet();
                return "Filled";
            }
        };
        OtpCopy.Hit hit = new OtpCopy.Hit(now, "Example", null, CODE, "Your Example verification code is " + CODE);
        String secondRes = OtpCopy.fillOrCopy(null, driver, hit, "job-1");
        assertEquals(OtpCopy.ALREADY_FILLED, secondRes);
        assertEquals("must not fill again", 0, fillCalls.get());
        assertFalse("response must not leak code digits", OtpCopy.leaksDigits(secondRes, CODE));

        // Negative directions: different code, different box, different job, different display, or expired still fills.
        assertFalse("new code in same job is not skipped", OtpCopy.alreadyFilled("job-1", 0, target, "991122", now + 1000));
        assertFalse("different box in same job is not skipped", OtpCopy.alreadyFilled("job-1", 0, otherBoxTarget, CODE, now + 1000));
        assertFalse("same code & box in a new job is not skipped", OtpCopy.alreadyFilled("job-2", 0, target, CODE, now + 1000));
        assertFalse("different display is not skipped", OtpCopy.alreadyFilled("job-1", 2, target, CODE, now + 1000));
        assertFalse("expired fill is not skipped",
                OtpCopy.alreadyFilled("job-1", 0, target, CODE, now + OtpCopy.WINDOW_MS + 1));
    }

    // ------------------------------------------------------------------ Point 8b

    @Test
    public void point8bTakeScreenshotRunsOnBackgroundExecutor() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String shotOnce = tools.substring(tools.indexOf("private JSONObject screenshotOnce("),
                tools.indexOf("private static byte[] image("));
        assertTrue("takeScreenshot uses SHOT_EXECUTOR", shotOnce.contains("svc.takeScreenshot(Display.DEFAULT_DISPLAY, SHOT_EXECUTOR,"));
        assertFalse("takeScreenshot must not run captureKeepSnap on getMainExecutor", shotOnce.contains("getMainExecutor()"));
    }

    // ------------------------------------------------------------------ Phone test Point A

    @Test
    public void pointAFullChatOwnAnswerDocksBoxAndSendAboveKeyboardAndKeepsDraftOnBack() throws Exception {
        // 1080x2340, density 450 (2.8125 px/dp), font scale 1.3, keyboard open -> availH ~ 1220 px.
        int availH = 1220, pad = 100, header = 174, cardMargins = 24, cardChrome = 90;
        int room = CardLayout.cardRoom(availH, pad, header, cardMargins); // 922 px with composer pill hidden
        int longQuestion = 1050;
        int stateH = 360;

        // Side-by-side Send row (175 px) and stacked Send row at fontScale 1.3 (338 px), input growing 2 -> 6 -> 10 lines.
        for (int rowH : new int[]{175, 338}) {
            int inputChrome = 24, minInputH = 150;
            int maxInputH = CardLayout.inputMaxHeight(room, cardChrome, rowH, inputChrome, minInputH);
            assertTrue("bounded input + Send row + chrome fit in room above keyboard",
                    cardChrome + maxInputH + rowH + inputChrome <= room);

            for (int rawInputH : new int[]{225, 420, 560, 840}) {
                int inputH = Math.min(rawInputH, maxInputH);
                int dockedH = inputH + rowH + inputChrome;
                int baseCap = CardLayout.cardCap(room, stateH, availH);
                int cap = CardLayout.dockedCardFloor(room, baseCap, cardChrome, dockedH);
                int qCap = CardLayout.questionCap(cap, cardChrome, dockedH);
                assertTrue("question cap is never negative", qCap >= 0);
                assertTrue("entire card (question + answer box + Send) fits above keyboard",
                        cardChrome + qCap + dockedH <= room);
                assertTrue("answer box and Send row always fit inside card cap",
                        cardChrome + dockedH <= cap);
                if (qCap == 0) {
                    assertFalse("collapsed question never shows More below",
                            CardLayout.moreBelow(longQuestion, qCap, 0));
                }
            }
        }

        // Wiring in ChatActivity, CardViews, and Bubble untouched.
        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        String askChange = chat.substring(
                chat.indexOf("private void askChange(LinearLayout card, LinearLayout btns, boolean answering"),
                chat.indexOf("private void syncPillForCardInput()"));
        assertTrue("replyBox docked directly on card below Shell, not inside Shell.body",
                askChange.contains("card.addView(replyBox,") && askChange.contains("rootPanel.setDockedInput(replyBox, what, row)"));
        assertTrue("hides unused chat composer pill while typing card answer",
                askChange.contains("syncPillForCardInput()"));
        assertTrue("keeps cursor line in view as typed text grows",
                askChange.contains("what.bringPointIntoView("));
        assertTrue("Back once keeps typed draft without auto-reopening input",
                askChange.contains("savedCardDraft = new CardAnswer.Draft(cardId, typed, what.getSelectionEnd())")
                        && askChange.contains("savedCardDraftOpen = false;"));

        String views = TestFiles.read("src/main/java/app/maya/CardViews.java");
        assertTrue("Panel reserves docked input + Send row and shrinks question via CardLayout",
                views.contains("CardLayout.inputMaxHeight(")
                        && views.contains("CardLayout.dockedCardFloor(")
                        && views.contains("CardLayout.questionCap("));
        assertTrue("Shell collapses cleanly to 0 height when questionCap is 0",
                views.contains("if (most == 0)") && views.contains("MeasureSpec.EXACTLY"));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertFalse("Bubble left untouched for Point A", bubble.contains("setDockedInput"));
    }

    // ------------------------------------------------------------------ Phone test Point B

    @Test
    public void pointBBubbleDoesNotAutoExpandOverFullChatWhenOtherChatWaits() throws Exception {
        // Two chats waiting; user answers Chat 1 inside Chat 1's full chat -> Chat 2's card becomes current.
        // Bubble must NOT open over Chat 1's full chat while bubble is closed (whether bubbleHideInApp is on or off).
        assertFalse("do not expand over full chat when hidingInMaya=false",
                WaitingScreens.autoExpandCard(true, false, false, false, true, false));
        assertFalse("do not expand over full chat when hidingInMaya=true",
                WaitingScreens.autoExpandCard(true, false, true, false, true, false));

        // Other chat's waiting card stays reachable on the small helper sign (without the wide pill).
        assertTrue("small helper sign remains wanted for other chat's waiting card",
                WaitingScreens.bubbleWanted(true, false, true, true, false));
        assertTrue("wide pill stays hidden inside Maya so only the small sign shows",
                WaitingScreens.hideCollapsedPillInMaya(true, false, true, false, false, false));

        // Positive directions (unchanged): from another app or when already inside the open bubble, expand still runs.
        assertTrue("from another app, bubble still opens for waiting card",
                WaitingScreens.autoExpandCard(true, false, false, false, false, false));
        assertTrue("from inside the open bubble itself, next waiting card still stays open",
                WaitingScreens.autoExpandCard(true, false, false, false, true, true));
        assertFalse("own chat on screen never opens bubble",
                WaitingScreens.autoExpandCard(true, true, false, false, true, false));
        assertFalse("Maya screen listing the card (Home/Chats/Activity) never opens bubble",
                WaitingScreens.autoExpandCard(true, false, true, true, false, false));
        assertFalse("hands-on card (open=false) never opens bubble",
                WaitingScreens.autoExpandCard(false, false, false, false, false, false));

        // Wiring in Bubble.java: showCard and setLocked both use WaitingScreens.autoExpandCard with ChatActivity check.
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        String showCard = bubble.substring(bubble.indexOf("private void showCard(Card card)"),
                bubble.indexOf("private void paintShownCard("));
        assertTrue("showCard gates expand() with WaitingScreens.autoExpandCard and full-chat check",
                showCard.contains("WaitingScreens.autoExpandCard(")
                        && showCard.contains("Screen.current() instanceof ChatActivity"));
        String setLocked = bubble.substring(bubble.indexOf("void setLocked(boolean on)"),
                bubble.indexOf("private boolean openUnlocked;"));
        assertTrue("setLocked gates unlock expand() with WaitingScreens.autoExpandCard",
                setLocked.contains("WaitingScreens.autoExpandCard(")
                        && setLocked.contains("Screen.current() instanceof ChatActivity"));
    }
}
