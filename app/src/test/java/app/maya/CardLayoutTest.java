package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM tests for the single-scroller card layout rules shared by Bubble and ChatActivity.
 * (The project runs JVM unit tests without Robolectric; view geometry and scroll rules live in CardLayout.)
 */
public class CardLayoutTest {

    /** Asserts that stacked blocks in the card's single column are strictly ordered top-to-bottom without overlap. */
    private static void assertOrderedNonOverlappingStack(String label, int[][] blocks, int expectedCount) {
        assertEquals(label + ": block count", expectedCount, blocks.length);
        int prevBottom = 0;
        for (int i = 0; i < blocks.length; i++) {
            int top = blocks[i][0];
            int bottom = blocks[i][1];
            assertTrue(label + ": block " + i + " non-negative height", bottom >= top);
            assertTrue(label + ": block " + i + " does not overlap earlier block (" + top + " >= " + prevBottom + ")",
                    top >= prevBottom);
            prevBottom = bottom;
        }
    }

    /** Asserts that no two choice buttons overlap, every button has positive area, and option order 0..n-1 is kept. */
    private static void assertChoiceBoxesValid(String label, int[][] boxes, int rowWidth) {
        for (int i = 0; i < boxes.length; i++) {
            int[] a = boxes[i];
            assertTrue(label + ": choice " + i + " inside row width", a[0] >= 0 && a[2] <= rowWidth && a[2] > a[0]);
            assertTrue(label + ": choice " + i + " positive height", a[3] > a[1]);
            for (int j = i + 1; j < boxes.length; j++) {
                int[] b = boxes[j];
                boolean overlapX = a[0] < b[2] && b[0] < a[2];
                boolean overlapY = a[1] < b[3] && b[1] < a[3];
                assertFalse(label + ": choice " + i + " and choice " + j + " must never overlap",
                        overlapX && overlapY);
                assertTrue(label + ": choice " + i + " comes before choice " + j + " in reading order",
                        a[1] < b[1] || (a[1] == b[1] && a[2] <= b[0]));
            }
        }
    }

    @Test
    public void fifteenLineApproveCardScrollsAsOneColumnAndNeverHidesTextWithoutSign() {
        // 1080x2340 phone: label (54 px), 1-line vs 15-line text, and Deny/Change/Approve row (144 px).
        int labelH = 54;
        int buttonsH = 144;
        int oneLineText = 114;
        int fifteenLineText = 1260;
        int cardPad = 52;
        int panelH = 2150;
        int room = CardLayout.cardRoom(panelH, 0, 480, 21); // 1649 px after header + composer
        int state = 255; // approvals + running strip
        int cap = CardLayout.cardCap(room, state, panelH) - cardPad; // 1342 px inner window

        // 1. Short 1-line approve card first: everything fits at once, no scroll, no "More below" sign.
        int[][] shortStack = CardLayout.stack(new int[]{labelH, oneLineText, buttonsH}, 16);
        assertOrderedNonOverlappingStack("1-line approve", shortStack, 3);
        int shortContent = shortStack[2][1];
        int shortWindow = Math.min(shortContent, cap);
        assertEquals(0, CardLayout.scrollRange(shortContent, shortWindow));
        assertFalse(CardLayout.moreBelow(shortContent, shortWindow, 0));

        // 2. Replaced by a 15-line approve card in a tighter bubble window (e.g. 960 px inner cap):
        //    full 15-line text sits ABOVE Deny/Change/Approve, card starts at top (scrollY=0),
        //    Approve is below the fold so nobody can tap it without scrolling past all 15 lines,
        //    and "More below" shows until scrolled to the bottom.
        int bubbleWindow = 960;
        int[][] longStack = CardLayout.stack(new int[]{labelH, fifteenLineText, buttonsH}, 16);
        assertOrderedNonOverlappingStack("15-line approve", longStack, 3);
        int longContent = longStack[2][1]; // 54 + 16 + 1260 + 16 + 144 = 1490 px
        int approveTop = longStack[2][0];  // 1346 px
        assertTrue("15-line text pushes Approve below the initial viewport", approveTop >= bubbleWindow);
        int range = CardLayout.scrollRange(longContent, bubbleWindow);
        assertEquals(1490 - 960, range);
        assertTrue("More below sign shows at top of 15-line card", CardLayout.moreBelow(longContent, bubbleWindow, 0));

        // Tapping "More below" scrolls down step by step until Approve enters view and sign hides at bottom.
        int step = bubbleWindow * 2 / 3;
        int y1 = Math.min(range, step);
        assertFalse("one tap has not reached bottom yet -> sign only hides once at range",
                y1 < range && !CardLayout.moreBelow(longContent, bubbleWindow, y1));
        int yEnd = Math.min(range, y1 + step);
        assertEquals(range, yEnd);
        assertFalse("More below sign hides once scrolled to bottom", CardLayout.moreBelow(longContent, bubbleWindow, yEnd));
        assertTrue("Approve button row is fully visible at bottom", longStack[2][1] <= yEnd + bubbleWindow);
    }

    @Test
    public void threeLineSmsCardBeforeDuringAndAfterKeyboardNeverRepacksOrOverlaps() {
        // 5 SMS choices: "This time", "Always for this contact here", "Change", "Don't", "Never"
        int[] widths = {306, 740, 270, 222, 234};
        int rowWidth = 954, hGap = 16, vGap = 16, choiceH = 132;
        float font = 1.0f;

        // Packed ONCE when the card is built.
        int[][] rows = CardLayout.pairRows(widths, rowWidth, hGap);
        assertEquals("0|1|2,3|4", CardLayout.rowsKey(rows));
        assertEquals(4, rows.length);

        int labelH = 54, threeLineText = 310, skipRowH = 132;
        int choicesTotalH = rows.length * (choiceH + vGap);
        int[][] col = CardLayout.stack(new int[]{labelH, threeLineText, choicesTotalH, skipRowH}, 0);
        assertOrderedNonOverlappingStack("3-line SMS column", col, 4);
        int[][] boxes = CardLayout.choiceBoxes(rows, widths.length, col[2][0], rowWidth, choiceH, hGap, vGap, false);
        assertChoiceBoxesValid("3-line SMS choices", boxes, rowWidth);
        assertTrue("Skip/Type my own sits below Never", col[3][0] >= boxes[4][3]);
        int contentH = col[3][1]; // 1088 px

        // 1. BEFORE keyboard (portrait panel 2150 px, inner room 1340 px): whole card visible at once, no sign.
        int openWindow = Math.min(contentH, 1340);
        assertEquals(contentH, openWindow);
        assertFalse("before keyboard: entire 3-line SMS card fits -> no More below sign",
                CardLayout.moreBelow(contentH, openWindow, 0));

        // 2. DURING keyboard open (panel above keyboard = 1340 px, tall state lines = 520 px):
        //    width and font did NOT change -> repack is FALSE (choices are never moved!).
        assertFalse("keyboard open must never repack choices", CardLayout.repack(rowWidth, font, rowWidth, font));
        int panelKb = 1340;
        int fixedKb = 490; // header + composer
        int roomKb = CardLayout.cardRoom(panelKb, 0, fixedKb, 20); // 830 px
        int[] stateH = {400, 120, 135}; // stateScroll (shrinkable), approvals, running strip
        int[] stateM = {0, 0, 16};
        boolean[] shrink = {true, false, false};
        int initCap = CardLayout.cardCap(roomKb, 400 + 120 + 151, panelKb);
        assertTrue("card keeps at least 40% of keyboard-open panel", initCap >= panelKb * 40 / 100);
        int sRoom = CardLayout.stateRoom(roomKb, contentH + 52, initCap);
        int[] stateCaps = CardLayout.stateCaps(stateH, stateM, sRoom, shrink);
        assertEquals("running strip with Stop kept whole", 135, stateCaps[2]);
        assertEquals("approvals line kept whole", 120, stateCaps[1]);
        assertTrue("stateScroll shrank first to make room for card", stateCaps[0] < 400);
        int keptState = (stateCaps[0] > 0 ? stateCaps[0] : 0) + stateCaps[1] + stateCaps[2] + 16;
        int kbCap = CardLayout.cardCap(roomKb, keptState, panelKb);
        assertTrue("card + kept state never overflow room (composer stays whole)", kbCap + keptState <= roomKb);
        int kbWindow = Math.min(contentH, kbCap - 52);
        assertTrue("during keyboard: card scrolls and shows More below sign",
                CardLayout.moreBelow(contentH, kbWindow, 0));
        assertFalse("during keyboard: sign hides at bottom of scroll",
                CardLayout.moreBelow(contentH, kbWindow, CardLayout.scrollRange(contentH, kbWindow)));

        // 3. AFTER keyboard closes: width and font still unchanged -> repack is FALSE, zero button overlap, sign off!
        assertFalse("keyboard close must never repack choices", CardLayout.repack(rowWidth, font, rowWidth, font));
        assertChoiceBoxesValid("after keyboard close", boxes, rowWidth);
        assertFalse("after keyboard close: card fits whole again -> More below sign off",
                CardLayout.moreBelow(contentH, Math.min(contentH, 1340), 0));
    }

    @Test
    public void rotationAndFontScaleRepackAsAWholeAndLandscapeKeepsFortyPercent() {
        int[] widths1x = {306, 740, 270, 222, 234};
        int portraitW = 954, landscapeW = 2100, gap = 16, choiceH = 132;

        // Portrait -> Landscape: width changed -> repack is TRUE -> 3 rows, non-overlapping, order kept.
        assertTrue(CardLayout.repack(portraitW, 1.0f, landscapeW, 1.0f));
        int[][] landRows = CardLayout.pairRows(widths1x, landscapeW, gap);
        assertEquals("0,1|2,3|4", CardLayout.rowsKey(landRows));
        assertChoiceBoxesValid("landscape choices",
                CardLayout.choiceBoxes(landRows, widths1x.length, 0, landscapeW, choiceH, gap, gap, false), landscapeW);

        // In landscape (panel = 960 px, header + composer + padding = 534 px -> room = 426 px, 40% floor = 384 px):
        // state lines (stateScroll, helpers, approvals=120, strip=135) give up their room so the card gets >= 40%
        // and the composer never overflows off the bottom.
        int landPanel = 960;
        int landRoom = CardLayout.cardRoom(landPanel, 58, 476, 0); // 426 px
        int[] landState = {0, 0, 120, 135};
        int[] landMargins = {0, 0, 0, 16};
        boolean[] landShrink = {true, false, false, false};
        int initCap = CardLayout.cardCap(landRoom, 120 + 151, landPanel);
        assertEquals(384, initCap); // 40% of 960 px
        int cardNatural = 920;
        int sRoom = CardLayout.stateRoom(landRoom, cardNatural, initCap); // 42 px
        int[] caps = CardLayout.stateCaps(landState, landMargins, sRoom, landShrink);
        assertArrayEquals(new int[]{0, 0, 0, 0}, caps); // bars don't half-clip in 42 px; they fold cleanly to 0
        int finalCap = CardLayout.cardCap(landRoom, 0, landPanel);
        assertEquals("card takes all 426 px (>= 40%) without pushing composer off screen", 426, finalCap);
        assertTrue(CardLayout.moreBelow(cardNatural, finalCap, 0));

        // Short card in landscape (260 px): strip (135 + 16 = 151 px) STILL fits in remaining 166 px, so Stop stays!
        int shortSRoom = CardLayout.stateRoom(landRoom, 260, initCap); // 166 px
        int[] shortCaps = CardLayout.stateCaps(landState, landMargins, shortSRoom, landShrink);
        assertEquals("Approvals folds first on short landscape card", 0, shortCaps[2]);
        assertEquals("Running strip with Stop stays visible on short landscape card", 135, shortCaps[3]);

        // Landscape -> Portrait: width changed back -> repack is TRUE -> back to 4 portrait rows.
        assertTrue(CardLayout.repack(landscapeW, 1.0f, portraitW, 1.0f));
        int[][] backToPortrait = CardLayout.pairRows(widths1x, portraitW, gap);
        assertEquals("0|1|2,3|4", CardLayout.rowsKey(backToPortrait));

        // Font scale 1.0 -> 1.5 at portrait width: repack is TRUE, wider buttons unpair cleanly without overlap.
        assertTrue(CardLayout.repack(portraitW, 1.0f, portraitW, 1.5f));
        int[] widths15x = {490, 1110, 468, 340, 355}; // half of (954 - 16) = 469 -> Change(468) + Don't(340) still fit; This time(490) stays solo
        int[][] largeFontRows = CardLayout.pairRows(widths15x, portraitW, gap);
        assertChoiceBoxesValid("fontScale 1.5 choices",
                CardLayout.choiceBoxes(largeFontRows, widths15x.length, 0, portraitW, 168, gap, gap, false), portraitW);
    }

    @Test
    public void cardReplacedByCardWithOtherChoicesResetsToTopAndLeavesNoStaleRows() {
        int rowW = 954, gap = 16;

        // Card A: 5 SMS choices, scrolled to scrollY = 300.
        int[][] rowsA = CardLayout.pairRows(new int[]{306, 740, 270, 222, 234}, rowW, gap);
        assertEquals("0|1|2,3|4", CardLayout.rowsKey(rowsA));
        assertTrue(CardLayout.moreBelow(1100, 700, 300));

        // Replaced by Card B: 2 choices ("Keep these words", "Don't send"), fits in window -> starts at scrollY = 0, no sign.
        int[] widthsB = {420, 310};
        int[][] rowsB = CardLayout.pairRows(widthsB, rowW, gap);
        assertEquals("0,1", CardLayout.rowsKey(rowsB));
        int[][] boxesB = CardLayout.choiceBoxes(rowsB, widthsB.length, 240, rowW, 132, gap, gap, true);
        assertEquals(2, boxesB.length);
        assertChoiceBoxesValid("replacement 2-choice card", boxesB, rowW);
        assertFalse("short replacement card starts at top with no More below sign",
                CardLayout.moreBelow(520, 520, 0));

        // Replaced by Card C: 6 long full-width contact choices -> 6 single rows, starts at scrollY = 0, sign shown.
        int[] widthsC = {820, 860, 840, 810, 830, 850};
        int[][] rowsC = CardLayout.pairRows(widthsC, rowW, gap);
        assertEquals("0|1|2|3|4|5", CardLayout.rowsKey(rowsC));
        int[][] boxesC = CardLayout.choiceBoxes(rowsC, widthsC.length, 180, rowW, 170, gap, gap, false);
        assertEquals(6, boxesC.length);
        assertChoiceBoxesValid("replacement 6-choice card", boxesC, rowW);
        assertTrue("tall 6-choice replacement card shows More below sign at top",
                CardLayout.moreBelow(1420, 1100, 0));

        // Replaced by Card D: approve card with 0 choices -> empty choice rows.
        int[][] rowsD = CardLayout.pairRows(new int[0], rowW, gap);
        assertEquals(0, rowsD.length);
        assertEquals("", CardLayout.rowsKey(rowsD));
    }

    @Test
    public void cardShowsOnlyInItsOwnChatAndHidesOverNewChatOrLists() throws Exception {
        assertFalse("no waiting card -> hidden", CardLayout.cardVisibleInPanel(false, "chat-1", "chat-1", false));
        assertTrue("card in current chat -> shown", CardLayout.cardVisibleInPanel(true, "chat-1", "chat-1", false));
        assertFalse("New chat / All chats / Model picker open -> hidden",
                CardLayout.cardVisibleInPanel(true, "chat-1", "chat-1", true));
        assertFalse("switched to newly created chat-2 -> hidden there",
                CardLayout.cardVisibleInPanel(true, "chat-1", "chat-2", false));
        assertTrue("returning to chat-1 shows card again unanswered",
                CardLayout.cardVisibleInPanel(true, "chat-1", "chat-1", false));
        assertTrue("outside-session card (null chat) shows when not in list",
                CardLayout.cardVisibleInPanel(true, null, "chat-2", false));
        assertFalse("outside-session card hides if list is open",
                CardLayout.cardVisibleInPanel(true, null, "chat-2", true));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble gates card visibility and typed answers on cardShownHere()",
                bubble.contains("CardLayout.cardVisibleInPanel(")
                        && bubble.contains("syncCardVisibility()")
                        && bubble.contains("if ((changing || asking) && pendingConfirm != null && cardShownHere())"));
    }

    @Test
    public void bothBubbleAndFullChatShareOneScrollerHelperAndDropOldModes() throws Exception {
        String xml = TestFiles.read("src/main/res/values/strings_maya.xml");
        assertTrue("SMS card puts quoted message directly under receiver line",
                xml.contains("<string name=\"maya_direct_card\">Send a text to %1$s?\\n\u201c%2$s\u201d</string>"));
        assertTrue("More below sign exists in strings",
                xml.contains("name=\"card_more_below\">More below"));

        String layout = TestFiles.read("src/main/java/app/maya/CardLayout.java");
        assertFalse("old four-mode Plan removed from CardLayout",
                layout.contains("enum Mode") || layout.contains("class Plan") || layout.contains("SCROLL_OPTIONS"));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble uses shared CardViews.Panel, Shell and Choices",
                bubble.contains("new CardViews.Panel(")
                        && bubble.contains("new CardViews.Shell(")
                        && bubble.contains("new CardViews.Choices("));
        assertFalse("Bubble has no separate text or options scrollers",
                bubble.contains("cardTextScroll") || bubble.contains("cardOptionsScroll")
                        || bubble.contains("packOptionRows"));
        assertTrue("Bubble uses overlay WindowContext and re-layouts on config/display changes",
                bubble.contains("createWindowContext(") && bubble.contains("void onConfigurationChanged()"));

        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("ChatActivity uses shared CardViews.Panel, Shell and Choices",
                chat.contains("new CardViews.Panel(")
                        && chat.contains("new CardViews.Shell(")
                        && chat.contains("new CardViews.Choices("));
        assertFalse("ChatActivity has no separate text or options scrollers",
                chat.contains("CardLayout.plan(") || chat.contains("packOptionRows") || chat.contains("addCappedCard"));
    }

    @Test
    public void bubbleKeyboardOverlapKeepsCardAndTypingBoxAboveAnyBottomKeyboard() throws Exception {
        // 1080x2400 phone: root ends at y=2296 (above nav bar), bottom keyboard is y=1522..2400 (wmImeBottom=878).
        assertEquals("imeTop overlap is computed even without input view focus",
                774, Bubble.keyboardOverlap(0, 1522, 878, 2400, 2296, true));
        assertEquals("wmImeBottom fallback matches imeTop identically so typing never jumps",
                774, Bubble.keyboardOverlap(0, 0, 878, 2400, 2296, true));
        assertEquals("keyboard closed returns 0 so bubble returns to full size",
                0, Bubble.keyboardOverlap(0, 0, 0, 2400, 2296, true));
        assertEquals("unfocused bubble window ignores another app's keyboard",
                0, Bubble.keyboardOverlap(0, 1522, 878, 2400, 2296, false));

        int padOpen = Bubble.keyboardPadding(774, 24, 2200, 360);
        assertEquals(798, padOpen);
        assertEquals(0, Bubble.keyboardPadding(0, 24, 2200, 360));
        assertEquals(640, Bubble.keyboardPadding(900, 24, 1000, 360));
        assertEquals(1, CardLayout.cardRoom(100, 80, 40, 20));

        int panelAboveKb = 2200 - padOpen; // 1402 px
        int roomAboveKb = CardLayout.cardRoom(panelAboveKb, 0, 560, 24); // 818 px
        int capAboveKb = CardLayout.cardCap(roomAboveKb, 150, panelAboveKb);
        assertTrue(capAboveKb >= panelAboveKb * 40 / 100);
        assertTrue(CardLayout.moreBelow(980, capAboveKb, 0));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("fitKeyboard uses keyboardOverlap without gating on input.hasFocus()",
                bubble.contains("keyboardOverlap(insetIme, imeTop, wmIme,")
                        && !bubble.contains("imeTop > 0 && input != null && input.hasFocus()"));
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertTrue("MayaService updates keyboard top on both WINDOWS_CHANGED and WINDOW_STATE_CHANGED",
                !svc.contains("if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {\n            bubble.onKeyboardTop(")
                        && !svc.contains("if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {\r\n            bubble.onKeyboardTop("));
    }

    @Test
    public void countdownPausesWhileHiddenAndResumesWithRemainingTime() throws Exception {
        // 1. Visible card in bubble (or full chat) counts down normally and expires at 30 s.
        Bubble.Countdown visibleOnly = new Bubble.Countdown();
        visibleOnly.start(30, 1000L, false);
        visibleOnly.sync(true, false, 1000L);
        assertTrue(visibleOnly.active());
        assertTrue(visibleOnly.running());
        assertEquals(30_000L, visibleOnly.remainingMs(1000L));
        assertFalse(visibleOnly.expired(30_999L));
        assertTrue(visibleOnly.expired(31_000L));

        // 2. Hidden because another chat or New chat is shown -> pauses with exact remaining time (20 s),
        //    never auto-approves while hidden even past the original deadline, then resumes for the remaining 20 s.
        Bubble.Countdown cd = new Bubble.Countdown();
        cd.start(30, 1000L, false);
        cd.sync(true, false, 1000L);
        assertEquals(20_000L, cd.remainingMs(11_000L));

        // Switch to New chat or another chat at t = 11_000 ms.
        cd.sync(false, false, 11_000L);
        assertTrue(cd.active());
        assertFalse("countdown pauses while hidden", cd.running());
        assertEquals(20_000L, cd.remainingMs(11_000L));
        assertEquals("remaining time stays frozen even long past original 31_000 ms deadline",
                20_000L, cd.remainingMs(90_000L));
        assertFalse("hidden countdown never expires", cd.expired(90_000L));
        assertEquals("reported endMs stays 20 s ahead while paused", 110_000L, cd.endMs(90_000L));

        // Return to the card's chat in the bubble or full chat at t = 90_000 ms -> resumes with 20 s left.
        cd.sync(true, false, 90_000L);
        assertTrue(cd.running());
        assertEquals(20_000L, cd.remainingMs(90_000L));
        assertFalse(cd.expired(109_999L));
        assertTrue(cd.expired(110_000L));

        // 3. Arriving while hidden on an unlocked screen starts paused until visible in bubble or full chat.
        Bubble.Countdown hiddenAtStart = new Bubble.Countdown();
        hiddenAtStart.start(15, 5000L, false);
        hiddenAtStart.sync(false, false, 5000L);
        assertFalse(hiddenAtStart.running());
        assertEquals(15_000L, hiddenAtStart.remainingMs(60_000L));
        assertFalse(hiddenAtStart.expired(60_000L));
        hiddenAtStart.sync(true, false, 60_000L);
        assertTrue(hiddenAtStart.running());
        assertFalse(hiddenAtStart.expired(74_999L));
        assertTrue(hiddenAtStart.expired(75_000L));

        // 4. Started while locked keeps running for the lock-screen notification; once unlocked, hides/pauses if unseen.
        Bubble.Countdown lockCard = new Bubble.Countdown();
        lockCard.start(20, 1000L, true);
        lockCard.sync(false, true, 1000L);
        assertTrue(lockCard.running());
        lockCard.sync(false, false, 6000L); // unlocked while collapsed/hidden -> pauses with 15 s left
        assertFalse(lockCard.running());
        assertEquals(15_000L, lockCard.remainingMs(50_000L));
        lockCard.stop();
        assertFalse(lockCard.active());
        assertEquals(0L, lockCard.endMs(50_000L));

        // Wiring in Bubble.java and CardViews.java:
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble syncs countdown across card visibility, expand, enable, and hub updates",
                bubble.contains("private boolean countdownVisible()")
                        && bubble.contains("private void syncCountdown()")
                        && bubble.contains("hub.onScreen(cardChat)")
                        && bubble.contains("if (!countdown.running())"));

        String views = TestFiles.read("src/main/java/app/maya/CardViews.java");
        assertTrue("CardViews.Shell updates More below after measuring and on layout without using View.GONE",
                views.contains("syncMeasured();")
                        && views.contains("protected void onLayout(")
                        && views.contains("private void updateMore("));
    }

    @Test
    public void ownAnswerRestoresChoicesWhenEmptyKeyboardClosesOrOnOneBackWithWordsTyped() throws Exception {
        // 1. Keyboard closes with nothing typed (IME Back, keyboard hide arrow, or tap outside): choices back at once.
        assertTrue("empty own-answer restores choices on keyboard close",
                CardLayout.restoreChoicesOnKeyboardClose(true, false, true, true, false));
        assertFalse("before keyboard finishes opening (false -> false), choices stay hidden",
                CardLayout.restoreChoicesOnKeyboardClose(false, false, true, true, false));
        assertFalse("while keyboard is still open (true -> true), choices stay hidden",
                CardLayout.restoreChoicesOnKeyboardClose(true, true, true, true, false));

        // 2. With words typed, keyboard close keeps words (does not discard/reset), and one Back brings choices back
        //    without closing the bubble.
        assertFalse("with words typed, keyboard close keeps words waiting",
                CardLayout.restoreChoicesOnKeyboardClose(true, false, true, true, true));
        assertEquals("one Back after keyboard closes brings choices back without collapsing",
                CardLayout.BackAction.END_CHANGE,
                CardLayout.backAction(false, false, true, true, true));

        // 3. When Bubble handles Back directly while keyboard is open in question own-answer:
        //    both empty and typed close keyboard and bring choices back at once without closing the bubble.
        assertEquals(CardLayout.BackAction.HIDE_KEYBOARD_AND_END_CHANGE,
                CardLayout.backAction(true, false, true, true, false));
        assertEquals(CardLayout.BackAction.HIDE_KEYBOARD_AND_END_CHANGE,
                CardLayout.backAction(true, false, true, true, true));

        // 4. Approval card Change with words typed hides keyboard first so Send still sends the Change;
        //    with nothing typed it exits Change at once; after choices are back, Back collapses the bubble.
        assertEquals(CardLayout.BackAction.HIDE_KEYBOARD,
                CardLayout.backAction(true, false, true, false, true));
        assertEquals(CardLayout.BackAction.HIDE_KEYBOARD_AND_END_CHANGE,
                CardLayout.backAction(true, false, true, false, false));
        assertEquals(CardLayout.BackAction.COLLAPSE,
                CardLayout.backAction(false, false, false, true, false));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble wires keyboard close restore and CardLayout.backAction",
                bubble.contains("CardLayout.restoreChoicesOnKeyboardClose(")
                        && bubble.contains("CardLayout.backAction(")
                        && bubble.contains("syncKeyboardClosed();"));
    }

    @Test
    public void fullChatOwnAnswerRestoresChoicesOnEmptyKeyboardCloseOrOneBackWithoutLeaving() throws Exception {
        assertTrue("empty own-answer in full chat restores choices on keyboard close",
                CardLayout.restoreChoicesOnKeyboardClose(true, false, true, true, false));
        assertFalse("typed own-answer in full chat keeps words on keyboard close",
                CardLayout.restoreChoicesOnKeyboardClose(true, false, true, true, true));
        assertEquals("one Back after keyboard close brings choices back in full chat",
                CardLayout.BackAction.END_CHANGE,
                CardLayout.backAction(false, false, true, true, true));

        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("ChatActivity wires syncKeyboardClosed and Back handling to CardLayout",
                chat.contains("syncKeyboardClosed(wasUp, up);")
                        && chat.contains("CardLayout.restoreChoicesOnKeyboardClose(")
                        && chat.contains("CardLayout.backAction(")
                        && chat.contains("handleCardBack()")
                        && chat.contains("syncCardBack();"));
    }
}
