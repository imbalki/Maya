package app.maya;

import org.junit.After;
import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit tests for the four join-faa26257 fixes:
 * 1. Landscape keyboard open: IME_FLAG_NO_EXTRACT_UI/NO_FULLSCREEN on all 4 composers + header collapse & composer sizing.
 * 2. Bubble draft persistence for new and existing chats across Back, X, and app switch; never keeping codes or passwords.
 * 3. Scam warning line on OTP fill card and bank/payment copy card (one card still, never two, no digits).
 * 4. Waiting question card in landscape at font scale 1.3: first row of answers visible without scrolling, question may shrink.
 */
public class JoinFixesTest {
    private static final String CODE = "482917";
    private static final String BANK_CODE = "739120";
    private static final long NOW = 1_800_000_000_000L;

    @After
    public void cleanup() {
        OtpCopy.forgetClip();
        OtpCopy.forgetFilled();
        OtpCopy.forgetRecentCodes();
    }

    // ------------------------------------------------------------------ 1. Landscape keyboard open (all 4 boxes)

    @Test
    public void point1AllFourBoxesDisableFullscreenExtractAndFitAboveLandscapeKeyboard() throws Exception {
        // Landscape 2400x1080 with keyboard open: ~325 px above keyboard.
        int landAvail = 325;
        int chatHeaderAndApprovals = 330;
        int chatComposer = 260;

        // Without collapsing header, header + composer overflow landscape keyboard window.
        assertTrue("header + composer overflow tight landscape keyboard window",
                CardLayout.shouldCollapseHeader(landAvail, chatHeaderAndApprovals + chatComposer));
        // Portrait (1400 px above keyboard) does not collapse header.
        assertFalse("portrait keyboard window keeps header",
                CardLayout.shouldCollapseHeader(1400, chatHeaderAndApprovals + chatComposer));

        // Multi-line composer input bounds itself so Send row stays visible above keyboard, never clipping a single line.
        int composerChrome = 150;
        int minInput = 115;
        int maxIn = CardLayout.composerInputMaxHeight(landAvail, composerChrome, minInput);
        assertEquals(175, maxIn);
        assertTrue("bounded input + chrome fit inside landscape window", maxIn + composerChrome <= landAvail);
        assertEquals("composerInputMaxHeight never clips below one full line",
                minInput, CardLayout.composerInputMaxHeight(240, 175, minInput));

        // When typing in Bubble's composer above a landscape keyboard with a waiting card up, collapse empty card strip.
        assertTrue("tight room below one readable card line folds card while typing in composer",
                CardLayout.shouldCollapseCardForComposer(80, 55, 94));
        assertFalse("ample landscape room (keyboard closed) keeps card visible",
                CardLayout.shouldCollapseCardForComposer(470, 55, 94));

        // Card own-answer docked box collapses header in tight landscape so box + Send fit above keyboard.
        int tightRoom = CardLayout.cardRoom(landAvail, 0, 231, 24); // 70 px with header present
        assertTrue("docked own-answer box collapses header when room is 70 px",
                CardLayout.shouldCollapseHeaderForDockedInput(tightRoom, 52, 126, 136, 20));
        int openRoom = CardLayout.cardRoom(landAvail, 0, 0, 24); // 301 px after header collapses
        int dockedMax = CardLayout.inputMaxHeight(openRoom, 52, 136, 20, 90);
        assertTrue("docked box + Send row fit cleanly after header collapses",
                52 + dockedMax + 136 + 20 <= openRoom);

        // Home screen actions bar allows composer room in tight landscape instead of clipping at 46% (150 px).
        assertEquals("landscape keyboard Home gets full room up to minRoom", 325, MayaLook.actionsCap(325, 578));
        assertEquals("portrait Home keeps 46% cap unchanged", Math.round(2200 * 0.46f), MayaLook.actionsCap(2200, 578));

        // Source wiring: all 4 input boxes set IME_FLAG_NO_EXTRACT_UI | IME_FLAG_NO_FULLSCREEN.
        String look = TestFiles.read("src/main/java/app/maya/MayaLook.java");
        String inputBase = look.substring(look.indexOf("private static EditText inputBase("),
                look.indexOf("static int actionsCap("));
        assertTrue("Home input disables fullscreen extract UI",
                inputBase.contains("IME_FLAG_NO_EXTRACT_UI") && inputBase.contains("IME_FLAG_NO_FULLSCREEN"));
        assertTrue("MayaLook.screen uses actionsCap", look.contains("actionsCap(hSize,"));

        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        String askChange = chat.substring(
                chat.indexOf("private void askChange(LinearLayout card, LinearLayout btns, boolean answering"),
                chat.indexOf("private void syncPillForCardInput()"));
        assertTrue("Card own-answer input disables fullscreen extract UI",
                askChange.contains("IME_FLAG_NO_EXTRACT_UI") && askChange.contains("IME_FLAG_NO_FULLSCREEN"));
        assertTrue("ChatActivity registers header and composer on CardViews.Panel",
                chat.contains("root.setHeader(") && chat.contains("root.setComposer(pill, input)"));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble input disables fullscreen extract UI",
                bubble.contains("IME_FLAG_NO_EXTRACT_UI") && bubble.contains("IME_FLAG_NO_FULLSCREEN"));
        assertTrue("Bubble registers header and composer on CardViews.Panel",
                bubble.contains("panel.setHeader(") && bubble.contains("panel.setComposer(composer, input)"));
    }

    // ------------------------------------------------------------------ 2. Bubble drafts & never keeping codes/passwords

    @Test
    public void point2BubbleSharesKeptDraftStoreAndNeverKeepsCodesOrPasswords() throws Exception {
        // Sensitive drafts (recent/filled/held codes and password values) are rejected; normal drafts are kept.
        assertTrue("recent notification code is never kept as draft",
                OtpRules.isSensitiveDraft(CODE, Collections.singletonList(CODE)));
        assertTrue("recent code inside text is never kept as draft",
                OtpRules.isSensitiveDraft("Use " + CODE + " to login", Collections.singletonList(CODE)));
        assertTrue("OTP wording with digits is never kept as draft",
                OtpRules.isSensitiveDraft("My verification code is 591024", Collections.<String>emptyList()));
        assertTrue("explicit password value is never kept as draft",
                OtpRules.isSensitiveDraft("my password is hunter2", Collections.<String>emptyList()));
        assertTrue("password colon value is never kept as draft",
                OtpRules.isSensitiveDraft("password: S3cr3t!", Collections.<String>emptyList()));
        assertTrue("UPI PIN value is never kept as draft",
                OtpRules.isSensitiveDraft("upi pin 4321", Collections.<String>emptyList()));

        // Held clipboard code and active filled code are never kept even without notification list.
        OtpCopy.rememberClip(CODE);
        assertTrue("clipboard OTP code is rejected by OtpCopy.isSensitiveDraft",
                OtpCopy.isSensitiveDraft(null, CODE));
        OtpCopy.forgetClip();
        OtpCopy.rememberFilled("com.example.shopkart", 7, null, CODE, CODE, false, System.currentTimeMillis());
        assertTrue("actively filled OTP code is rejected by OtpCopy.isSensitiveDraft",
                OtpCopy.isSensitiveDraft(null, "code " + CODE));

        // Normal drafts (and ordinary password-help/troubleshooting requests with no secret value) ARE kept.
        assertFalse("normal bubble draft is kept",
                OtpRules.isSensitiveDraft("draft only line", Collections.<String>emptyList()));
        assertFalse("password reset help without secret is kept",
                OtpRules.isSensitiveDraft("help me reset my password for Gmail", Collections.<String>emptyList()));
        assertFalse("api key troubleshooting with 'is not' is kept",
                OtpRules.isSensitiveDraft("my api key is not working", Collections.<String>emptyList()));
        assertFalse("password status with 'is wrong' is kept",
                OtpRules.isSensitiveDraft("the password is wrong", Collections.<String>emptyList()));
        assertFalse("password with '= wrong' or ': check' is kept",
                OtpRules.isSensitiveDraft("password = wrong", Collections.<String>emptyList())
                        || OtpRules.isSensitiveDraft("api key: check", Collections.<String>emptyList()));
        assertTrue("explicit password value after 'is' is still dropped",
                OtpRules.isSensitiveDraft("password is hunter2x", Collections.<String>emptyList()));
        assertFalse("ordinary meeting number is kept",
                OtpRules.isSensitiveDraft("meeting code 839201", Collections.<String>emptyList()));

        // Kept store persists ordinary draft across reload and clears on remove.
        Map<String, String> disk = new HashMap<>();
        ChatActivity.Kept.Store mem = new ChatActivity.Kept.Store() {
            @Override public Map<String, String> loadAll() { return new HashMap<>(disk); }
            @Override public void remove(String id) { disk.remove(id); }
            @Override public void write(Map<String, String> batch) {
                for (Map.Entry<String, String> e : batch.entrySet()) {
                    if (e.getValue() == null) disk.remove(e.getKey());
                    else disk.put(e.getKey(), e.getValue());
                }
            }
            @Override public void scheduleFlush(Runnable flush) {}
            @Override public void cancelFlush(Runnable flush) {}
        };
        ChatActivity.Kept k1 = new ChatActivity.Kept(mem);
        k1.put("new-chat-1", "draft only line");
        k1.flush();
        assertEquals("draft only line", disk.get("new-chat-1"));
        ChatActivity.Kept k2 = new ChatActivity.Kept(mem);
        assertEquals("reopened chat restores kept draft", "draft only line", k2.get("new-chat-1"));
        k2.remove("new-chat-1");
        assertNull("cleared draft removed from memory and disk", k2.get("new-chat-1"));
        assertFalse(disk.containsKey("new-chat-1"));

        // Source wiring: Bubble saves on typing, collapse (Back/X/outside/launcher), chat switch, and app switch.
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble saves draft on text change", bubble.contains("ChatActivity.saveKeptDraft(sessions.current.id,"));
        assertTrue("Bubble flushes draft on collapse", bubble.contains("flushCurrentDraft();"));
        assertTrue("Bubble restores kept draft on chat open/switch", bubble.contains("restoreDraftFor("));
        assertTrue("Bubble clears kept draft on send", bubble.contains("ChatActivity.clearKeptDraft(ses.id);"));
        assertTrue("Bubble skips draft saving while answering a card", bubble.contains("inCardAnswerMode()"));

        // Off-main-thread disk filter drops SMS/sensitive codes while keeping normal drafts; main thread passes null svc.
        Map<String, String> batch = new HashMap<>();
        batch.put("c-otp", "Use " + CODE);
        batch.put("c-ok", "normal draft text");
        Map<String, String> filtered = ChatActivity.Kept.filterForDisk(batch, s -> s.contains(CODE));
        assertNull("sensitive code must not reach disk", filtered.get("c-otp"));
        assertEquals("normal draft must be preserved", "normal draft text", filtered.get("c-ok"));

        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("saveKeptDraft uses null svc on main thread",
                chat.contains("OtpCopy.isSensitiveDraft(null, text)"));
        assertTrue("onSaveInstanceState uses null svc on main thread",
                chat.contains("OtpCopy.isSensitiveDraft(null, typed)"));
        assertTrue("Kept defaultStore filters off main thread before disk write",
                chat.contains("io.execute(") && chat.contains("Kept.filterForDisk(batch"));
        assertTrue("Bubble openInApp uses null svc on main thread",
                bubble.contains("OtpCopy.isSensitiveDraft(null, raw)"));

        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertTrue("MayaService flushes bubble draft when another app opens",
                svc.contains("bubble.flushCurrentDraft();"));
    }

    // ------------------------------------------------------------------ 3. Scam warnings on fill & bank/payment copy cards

    @Test
    public void point3FillCardAndBankCopyCardShowPlainScamWarningOnOneCardWithoutDigits() throws Exception {
        // Fill card includes plain scam warning on the same single card and never leaks digits.
        String fillCard = OtpRules.fillCardText("Fill in the code from %1$s into %2$s?", "ShopKart", "ShopKart");
        assertTrue("fill card names sender and target", fillCard.contains("Fill in the code from ShopKart into ShopKart?"));
        assertTrue("fill card includes scam warning line",
                fillCard.contains("Only say yes if you asked for this code. Maya never sends it to anyone."));
        assertFalse("fill card never leaks digits", OtpCopy.leaksDigits(fillCard, CODE));
        assertEquals("two lines total on one card", 2, fillCard.split("\n").length);

        // Bank/payment copy card includes scam warning both with copy-only reason and on direct copy.
        OtpCopy.Hit bankHit = new OtpCopy.Hit(NOW, "PayFast Bank", "Rs 1,250", BANK_CODE,
                "Rs 1,250 debited. Verification code " + BANK_CODE);
        String bankWithReason = OtpCopy.cardText(bankHit, OtpRules.REASON_PAY_MSG);
        assertTrue("bank copy card keeps copy-only reason", bankWithReason.contains(OtpRules.REASON_PAY_MSG));
        assertTrue("bank copy card includes scam warning",
                bankWithReason.contains("Never share this code with anyone who calls or messages you."));
        assertFalse("bank copy card never leaks digits", OtpCopy.leaksDigits(bankWithReason, BANK_CODE));

        String bankDirectCopy = OtpCopy.cardText(bankHit);
        assertTrue("direct bank copy card also includes scam warning",
                bankDirectCopy.contains("Never share this code with anyone who calls or messages you."));
        assertFalse(OtpCopy.leaksDigits(bankDirectCopy, BANK_CODE));

        // Bank app / payment page copy-only reason also triggers bank warning even on generic sender.
        OtpCopy.Hit genericHit = new OtpCopy.Hit(NOW, "Example", null, BANK_CODE, "Your code is " + BANK_CODE);
        assertTrue("bank app reason adds bank copy warning",
                OtpCopy.cardText(genericHit, OtpRules.REASON_BANK_APP).contains(OtpRules.BANK_COPY_SCAM_WARNING));
        assertTrue("payment page reason adds bank copy warning",
                OtpCopy.cardText(genericHit, OtpRules.REASON_PAY_PAGE).contains(OtpRules.BANK_COPY_SCAM_WARNING));

        // Ordinary non-bank copy card does NOT add bank warning.
        OtpCopy.Hit shopHit = new OtpCopy.Hit(NOW, "ShopKart", null, CODE, "Your ShopKart code is " + CODE);
        String shopCopy = OtpCopy.cardText(shopHit, OtpRules.REASON_NO_FIELD);
        assertFalse("ordinary non-bank copy omits bank-specific warning",
                shopCopy.contains(OtpRules.BANK_COPY_SCAM_WARNING));

        // Strings and single-card wiring in OtpCopy.
        String xml = TestFiles.read("src/main/res/values/strings.xml");
        assertTrue(xml.contains("name=\"card_otp_fill_warning\""));
        assertTrue(xml.contains("name=\"card_otp_bank_copy_warning\""));
        String otpCopy = TestFiles.read("src/main/java/app/maya/OtpCopy.java");
        String fillFn = otpCopy.substring(otpCopy.indexOf("static String fillOrCopy("),
                otpCopy.indexOf("private static String copyWithReason("));
        assertEquals("fillOrCopy asks at most one card", 1, count(fillFn, "svc.askQuestion("));
        assertTrue("fillOrCopy passes fill scam warning string", fillFn.contains("R.string.card_otp_fill_warning"));
        String copyFn = otpCopy.substring(otpCopy.indexOf("private static String copyAfterCard("),
                otpCopy.indexOf("private static String putClip("));
        assertEquals("copyAfterCard asks exactly one card", 1, count(copyFn, "svc.askQuestion("));
        assertTrue("copyAfterCard passes bank copy scam warning string", copyFn.contains("R.string.card_otp_bank_copy_warning"));
    }

    // ------------------------------------------------------------------ 4. Waiting card in landscape at font 1.3

    @Test
    public void point4WaitingCardInLandscapeAtFont13ShowsFirstAnswerRowWithoutScrolling() throws Exception {
        // Exact landscape 2400x1080 font 1.3 measurements from b2_45_card_13_landscape.png:
        // card inner window = 276 px, More below strip = 63 px, label = 44 px, first answer row (One | Two) = 115 px.
        int fullWindow = 276;
        int moreH = 63;
        int contentH = 480; // label + question + One/Two + Skip/Type my own
        int scrollWin = CardLayout.scrollWindow(fullWindow, contentH, moreH);
        assertEquals("More below sits below scroller (zero overlap over buttons)", 213, scrollWin);

        // Question shrinks so label + shrunk question + first answer row all fit inside scrollWin (213 px).
        int labelH = 44;
        int firstRowH = 115;
        int minQuestionH = 48;
        int qCap = CardLayout.questionMaxHeight(scrollWin, labelH, firstRowH, minQuestionH);
        assertEquals(54, qCap);
        assertTrue("label + shrunk question + first answer row fit above More below without scrolling",
                labelH + qCap + firstRowH <= scrollWin);
        assertEquals("at least 1 question line always stays visible", 1, CardLayout.questionMaxLines(qCap, 16, 40));
        assertTrue("More below still shows for remaining rows (Skip / Type my own answer)",
                CardLayout.moreBelow(contentH, scrollWin, 0));

        // When first answer row wraps tall (e.g. 2 lines = 175 px at font 1.3), header collapses so room expands.
        int minNeeded = labelH + minQuestionH + 175 + moreH; // 330 px
        assertTrue("tall 2-line first row triggers header collapse when room is 328 px",
                CardLayout.shouldCollapseHeaderForCard(328, 52, minNeeded));
        assertFalse("portrait room (1300 px) never collapses header",
                CardLayout.shouldCollapseHeaderForCard(1300, 52, minNeeded));

        // Source wiring: Shell reserves non-overlapping More below and shrinks question only on question cards.
        String views = TestFiles.read("src/main/java/app/maya/CardViews.java");
        assertTrue("Shell uses CardLayout.scrollWindow and questionMaxHeight",
                views.contains("CardLayout.scrollWindow(") && views.contains("CardLayout.questionMaxHeight("));
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble wires question parts on cardShell", bubble.contains("cardShell.setQuestionParts("));
        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("ChatActivity wires question parts on question shell", chat.contains("shell.setQuestionParts("));
    }

    private static int count(String s, String sub) {
        int n = 0, idx = 0;
        while ((idx = s.indexOf(sub, idx)) >= 0) {
            n++;
            idx += sub.length();
        }
        return n;
    }
}
