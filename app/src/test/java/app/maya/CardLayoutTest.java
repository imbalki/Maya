package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The card's text and answers share the room: a long question scrolls and never pushes the answers out. */
public class CardLayoutTest {
    @Test
    public void shortTextAndFewAnswersTakeTheirNaturalHeight() {
        int[] lim = CardLayout.fit(400, 80, new int[]{60, 60});
        assertEquals(80, lim[0]);
        assertEquals(120, lim[1]);
    }

    @Test
    public void longQuestionGetsAWindowAndAllAnswersStayVisible() {
        int[] lim = CardLayout.fit(400, 5000, new int[]{60, 60, 60, 60});
        assertEquals(400 - 240, lim[0]);
        assertEquals(240, lim[1]);
    }

    @Test
    public void manyAnswersScrollAndFirstTwoAlwaysStayInView() {
        int[] opt = new int[12];
        for (int i = 0; i < opt.length; i++) opt[i] = 60;
        for (int room : new int[]{300, 400, 500}) {
            int[] lim = CardLayout.fit(room, 9000, opt);
            assertTrue("first two answers fit at " + room, lim[1] >= 120);
            assertTrue("question keeps some room at " + room, lim[0] > 0);
            assertTrue("never taller than the room at " + room, lim[0] + lim[1] <= room);
        }
    }

    @Test
    public void largeTextTwiceSizeStillKeepsTwoAnswers() {
        int[] opt = {110, 110, 110, 110, 110};
        int[] lim = CardLayout.fit(520, 2400, opt);
        assertTrue(lim[1] >= 220);
        assertEquals(520, lim[0] + lim[1]);
    }

    @Test
    public void approvalCardTextTakesTheRoomUpToItsFullHeight() {
        assertEquals(120, CardLayout.fit(400, 120, new int[0])[0]);
        assertEquals(400, CardLayout.fit(400, 5000, new int[0])[0]);
    }

    @Test
    public void tinyRoomNeverOverflows() {
        int[] lim = CardLayout.fit(100, 900, new int[]{70, 70, 70});
        assertTrue(lim[0] >= 1);
        assertTrue(lim[1] >= 1);
        assertTrue(lim[0] + lim[1] <= 100);
    }

    @Test
    public void cardAndMessageBoxFitAboveTheNavigationBar() {
        // sideways, 200% text: short window, status+nav padding, bars above, a tall email draft
        int window = 720;
        int padding = 24 + 48; // status + navigation bar
        int barsAbove = 72 + 1 + 48 + 40; // top bar, divider, approvals line, working strip
        int draft = 220; // long email draft in the message box
        int taken = barsAbove + draft;
        int other = 16; // card margins
        int room = CardLayout.cardRoom(window, padding, taken, other);
        assertEquals(window - padding - taken - other, room);
        assertTrue("card plus bars, draft and padding stay in the window",
                room + taken + other + padding <= window);
        int[] lim = CardLayout.fit(room, 9000, new int[]{110, 110, 110});
        assertTrue(lim[0] + lim[1] <= room);
        assertEquals(1, CardLayout.cardRoom(100, 80, 40, 20));
        int tight = CardLayout.cardRoom(400, 72, 280, 16); // 32 px left
        int shortest = 48 + 24 + 110; // header + shortest text + buttons
        assertTrue("whole card scrolls when even the shortest text cannot fit",
                CardLayout.wholeCardScrolls(tight, shortest));
        assertTrue("message box stays whole", tight + 280 + 16 + 72 <= 400);
        assertFalse(CardLayout.wholeCardScrolls(400, 200));
    }

    @org.junit.Test
    public void aLongQuestionIsCutBetweenLines() {
        org.junit.Assert.assertEquals(66, CardLayout.wholeLines(75, 6, 20));
        org.junit.Assert.assertEquals(15, CardLayout.wholeLines(15, 6, 20)); // not even one line: as it is
    }

    // --------------------------------------------------------- text-first layout (real phone sizes)

    /** Asserts the core card invariant: message is fully visible or whole card scrolls, never a hidden cut. */
    private static void assertNeverHiddenCut(String label, CardLayout.Plan p, int room, int fixed,
                                             int textFull, int[] singleHeights, int moreH) {
        if (p.wholeCardScrolls) {
            assertEquals(label + ": whole-card scroll shows full text first", CardLayout.UNBOUNDED, p.textMax);
            assertEquals(label + ": whole-card mode always has a More below sign", true, p.moreBelow);
            assertEquals(label + ": mode is WHOLE_CARD", CardLayout.Mode.WHOLE_CARD, p.mode);
            if (singleHeights != null && singleHeights.length > 0) {
                assertEquals(label + ": whole-card scroll keeps all options unbounded inside one scroller",
                        CardLayout.UNBOUNDED, p.optionsMax);
            }
            return;
        }
        // Not whole-card scrolling: the entire message text must be visible without scrolling.
        assertEquals(label + ": message text must get its full height without scrolling", textFull, p.textMax);
        int used = fixed + p.textMax + p.optionsMax + (p.moreBelow ? moreH : 0);
        assertTrue(label + ": fits within card room (" + used + " <= " + room + ")", used <= room);
        if (p.mode == CardLayout.Mode.SCROLL_OPTIONS) {
            assertTrue(label + ": scrolling choices must show More below sign", p.moreBelow);
            int[] rowH = CardLayout.rowHeights(p.rows, singleHeights);
            int two = CardLayout.firstTwoHeight(p.rows, rowH);
            assertTrue(label + ": at least first two choices stay visible (" + p.optionsMax + " >= " + two + ")",
                    p.optionsMax >= two);
        } else {
            assertFalse(label + ": nothing cut means no More below sign", p.moreBelow);
        }
    }

    @Test
    public void fitGivesTextItsFullHeightFirstWhenFirstTwoChoicesFit() {
        // 5 choices of 162 px each (810 px total) + 3-line message (324 px) in 750 px budget:
        // text gets all 324 px, choices scroll in 426 px (>= 324 px for first two choices).
        int[] choices = {162, 162, 162, 162, 162};
        int[] lim = CardLayout.fit(750, 324, choices);
        assertEquals(324, lim[0]);
        assertEquals(426, lim[1]);
        assertTrue(lim[1] >= choices[0] + choices[1]);
    }

    @Test
    public void pairRowsPacksAdjacentShortChoicesWithoutReordering() {
        // SMS choices: "This time", "Always for this contact here", "Change", "Don't", "Never"
        int[] widths = {306, 740, 270, 222, 234};
        int[][] portrait = CardLayout.pairRows(widths, 912, 18); // half = 447
        assertEquals(4, portrait.length);
        assertEquals(1, portrait[0].length);
        assertEquals(0, portrait[0][0]);
        assertEquals(1, portrait[1].length);
        assertEquals(1, portrait[1][0]);
        assertEquals(2, portrait[2].length);
        assertEquals(2, portrait[2][0]);
        assertEquals(3, portrait[2][1]);
        assertEquals(1, portrait[3].length);
        assertEquals(4, portrait[3][0]);

        // Landscape width (half = 1041): all 5 choices fit in half-width -> 3 rows.
        int[][] landscape = CardLayout.pairRows(widths, 2100, 18);
        assertEquals(3, landscape.length);
        assertEquals(2, landscape[0].length);
        assertEquals(2, landscape[1].length);
        assertEquals(1, landscape[2].length);
    }

    @Test
    public void smsCardNormalPhonePortraitOneThreeAndTwelveLines() {
        // 1080x2400 phone at 3x density, font scale 1.0.
        // 5 SMS choices + Skip/Type own bottom row (in fixed chrome).
        int[] heights = {162, 162, 162, 162, 162};
        int[] widths = {306, 740, 270, 222, 234};
        int rowWidth = 912, gap = 18, fixed = 366, moreH = 72;
        int lineH = 66, textPad = 60;
        int oneLine = textPad + 2 * lineH;     // receiver + 1-line message = 192 px
        int threeLines = textPad + 4 * lineH;  // receiver + 3-line message = 324 px
        int twelveLines = textPad + 13 * lineH; // receiver + 12-line message = 918 px

        // Full chat room (~1548 px) and tighter bubble / live-voice room (~1120 px and ~960 px).
        int fullRoom = CardLayout.cardRoom(2400, 216, 576, 60); // 1548 px
        int bubbleRoom = 1260; // e.g. compact bubble with live voice bar (budget 894 px)
        int tightBubbleRoom = 960;

        // Full chat: 1-line and 3-line fit completely without scrolling; 12-line scrolls whole card.
        CardLayout.Plan p1 = CardLayout.plan(fullRoom, fixed, oneLine, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.FIT, p1.mode);
        assertNeverHiddenCut("normal full 1-line", p1, fullRoom, fixed, oneLine, heights, moreH);

        CardLayout.Plan p3 = CardLayout.plan(fullRoom, fixed, threeLines, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.FIT, p3.mode);
        assertNeverHiddenCut("normal full 3-line", p3, fullRoom, fixed, threeLines, heights, moreH);

        CardLayout.Plan p12 = CardLayout.plan(fullRoom, fixed, twelveLines, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.WHOLE_CARD, p12.mode);
        assertNeverHiddenCut("normal full 12-line", p12, fullRoom, fixed, twelveLines, heights, moreH);

        // Compact bubble (1260 px): 1-line pairs short choices to fit without scrolling; 3-line keeps full text
        // and scrolls paired choices with More below sign; 12-line scrolls whole card as one.
        CardLayout.Plan b1 = CardLayout.plan(bubbleRoom, fixed, oneLine, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.PAIRED_FIT, b1.mode);
        assertTrue(b1.paired);
        assertNeverHiddenCut("normal bubble 1-line", b1, bubbleRoom, fixed, oneLine, heights, moreH);

        CardLayout.Plan b3 = CardLayout.plan(bubbleRoom, fixed, threeLines, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.SCROLL_OPTIONS, b3.mode);
        assertEquals(threeLines, b3.textMax);
        assertTrue(b3.moreBelow);
        assertNeverHiddenCut("normal bubble 3-line", b3, bubbleRoom, fixed, threeLines, heights, moreH);

        CardLayout.Plan b12 = CardLayout.plan(bubbleRoom, fixed, twelveLines, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.WHOLE_CARD, b12.mode);
        assertNeverHiddenCut("normal bubble 12-line", b12, bubbleRoom, fixed, twelveLines, heights, moreH);

        // Very tight bubble (960 px): 3-line message + first two choices + sign would not fit -> whole card scrolls.
        CardLayout.Plan t3 = CardLayout.plan(tightBubbleRoom, fixed, threeLines, heights, widths, rowWidth, gap, moreH);
        assertNeverHiddenCut("tight bubble 3-line", t3, tightBubbleRoom, fixed, threeLines, heights, moreH);
    }

    @Test
    public void smsCardFontScale13OneThreeAndTwelveLines() {
        // 1080x2400 phone at 3x density, font scale 1.3 (larger text, taller choices and chrome).
        int[] heights = {186, 186, 186, 186, 186};
        int[] widths = {398, 962, 351, 289, 304};
        int rowWidth = 912, gap = 18, fixed = 430, moreH = 88;
        int lineH = 86, textPad = 60;
        int oneLine = textPad + 2 * lineH;      // 232 px
        int threeLines = textPad + 4 * lineH;   // 404 px
        int twelveLines = textPad + 13 * lineH; // 1178 px

        int fullRoom = CardLayout.cardRoom(2400, 216, 640, 60); // 1484 px
        int bubbleRoom = 1140; // budget 710 px: 1-line (232 + 372 two + 88 sign = 692) scrolls options with sign

        for (int room : new int[]{fullRoom, bubbleRoom}) {
            CardLayout.Plan p1 = CardLayout.plan(room, fixed, oneLine, heights, widths, rowWidth, gap, moreH);
            assertNeverHiddenCut("scale 1.3 room=" + room + " 1-line", p1, room, fixed, oneLine, heights, moreH);
            assertFalse("1-line message fits without whole-card scroll at room " + room, p1.wholeCardScrolls);

            CardLayout.Plan p3 = CardLayout.plan(room, fixed, threeLines, heights, widths, rowWidth, gap, moreH);
            assertNeverHiddenCut("scale 1.3 room=" + room + " 3-line", p3, room, fixed, threeLines, heights, moreH);

            CardLayout.Plan p12 = CardLayout.plan(room, fixed, twelveLines, heights, widths, rowWidth, gap, moreH);
            assertEquals("12-line message at scale 1.3 scrolls whole card", CardLayout.Mode.WHOLE_CARD, p12.mode);
            assertNeverHiddenCut("scale 1.3 room=" + room + " 12-line", p12, room, fixed, twelveLines, heights, moreH);
        }

        // At fullRoom (1484 px, budget 1054 px): 1-line (232 + 744 paired = 976) fits paired;
        // 3-line (404 + 372 two + 88 sign = 864) shows full message and scrolls choices with sign.
        CardLayout.Plan full1 = CardLayout.plan(fullRoom, fixed, oneLine, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.PAIRED_FIT, full1.mode);
        CardLayout.Plan full3 = CardLayout.plan(fullRoom, fixed, threeLines, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.SCROLL_OPTIONS, full3.mode);
        assertEquals(threeLines, full3.textMax);
        assertTrue(full3.moreBelow);
    }

    @Test
    public void smsCardLandscapeOneThreeAndTwelveLines() {
        // 2400x1080 phone in landscape (short screen, wide card: all 5 choices pair into 3 rows).
        int[] heights = {162, 162, 162, 162, 162};
        int[] widths = {306, 740, 270, 222, 234};
        int rowWidth = 2100, gap = 18, fixed = 330, moreH = 72;
        int lineH = 66, textPad = 60;
        int oneLine = textPad + 2 * lineH;      // 192 px
        int threeLines = textPad + 4 * lineH;   // 324 px
        int twelveLines = textPad + 13 * lineH; // 918 px

        // Phone landscape room (~516 px): whole card scrolls as one, text first, paired choices + Skip under it.
        int phoneLandRoom = CardLayout.cardRoom(1080, 144, 380, 40); // 516 px
        for (int textH : new int[]{oneLine, threeLines, twelveLines}) {
            CardLayout.Plan p = CardLayout.plan(phoneLandRoom, fixed, textH, heights, widths, rowWidth, gap, moreH);
            assertEquals(CardLayout.Mode.WHOLE_CARD, p.mode);
            assertTrue("landscape pairs short choices to reduce scroll", p.paired);
            assertNeverHiddenCut("phone landscape text=" + textH, p, phoneLandRoom, fixed, textH, heights, moreH);
        }

        // Taller landscape room (e.g. tablet or card-only overlay, 1020 px):
        // 1-line (192 + 486 paired = 678 <= 690) fits paired without scrolling;
        // 3-line (324 + 162 first two paired + 72 sign = 558 <= 690) keeps full message and scrolls choices with sign;
        // 12-line scrolls whole card as one with sign.
        int wideRoom = 1020;
        CardLayout.Plan w1 = CardLayout.plan(wideRoom, fixed, oneLine, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.PAIRED_FIT, w1.mode);
        assertNeverHiddenCut("wide landscape 1-line", w1, wideRoom, fixed, oneLine, heights, moreH);

        CardLayout.Plan w3 = CardLayout.plan(wideRoom, fixed, threeLines, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.SCROLL_OPTIONS, w3.mode);
        assertEquals(threeLines, w3.textMax);
        assertNeverHiddenCut("wide landscape 3-line", w3, wideRoom, fixed, threeLines, heights, moreH);

        CardLayout.Plan w12 = CardLayout.plan(wideRoom, fixed, twelveLines, heights, widths, rowWidth, gap, moreH);
        assertEquals(CardLayout.Mode.WHOLE_CARD, w12.mode);
        assertNeverHiddenCut("wide landscape 12-line", w12, wideRoom, fixed, twelveLines, heights, moreH);
    }

    @Test
    public void confirmCardWithoutChoicesShowsFullTextOrWholeCardScrollsWithSign() {
        // WhatsApp / mail / share / pay / delete confirm card (Deny, Change, Approve buttons, no choices list).
        int room = 900, fixed = 320, moreH = 72;
        CardLayout.Plan shortCard = CardLayout.plan(room, fixed, 260, null, null, 912, 18, moreH);
        assertEquals(CardLayout.Mode.FIT, shortCard.mode);
        assertFalse(shortCard.moreBelow);
        assertNeverHiddenCut("confirm short", shortCard, room, fixed, 260, null, moreH);

        CardLayout.Plan longCard = CardLayout.plan(room, fixed, 820, null, null, 912, 18, moreH);
        assertEquals(CardLayout.Mode.WHOLE_CARD, longCard.mode);
        assertTrue(longCard.wholeCardScrolls);
        assertTrue(longCard.moreBelow);
        assertNeverHiddenCut("confirm long", longCard, room, fixed, 820, null, moreH);
    }

    @Test
    public void smsCardStringHasNoBlankGapAndBothScreensWireTextFirstPlan() throws Exception {
        String xml = TestFiles.read("src/main/res/values/strings_maya.xml");
        assertTrue("SMS card puts quoted message directly under receiver line",
                xml.contains("<string name=\"maya_direct_card\">Send a text to %1$s?\\n\u201c%2$s\u201d</string>"));
        assertFalse("SMS card has no blank-line gap before message",
                xml.contains("Send a text to %1$s?\\n\\n"));
        assertTrue("More below sign exists in strings",
                xml.contains("name=\"card_more_below\">More below"));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble uses CardLayout.plan", bubble.contains("CardLayout.plan("));
        assertTrue("Bubble pairs choices via CardViews", bubble.contains("CardViews.packOptionRows("));
        assertTrue("Bubble wires More below signs", bubble.contains("CardViews.moreBelowView(")
                && bubble.contains("CardViews.syncMoreSign("));

        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("ChatActivity uses CardLayout.plan", chat.contains("CardLayout.plan("));
        assertTrue("ChatActivity pairs choices via CardViews", chat.contains("CardViews.packOptionRows("));
        assertTrue("ChatActivity wires More below signs", chat.contains("CardViews.moreBelowView(")
                && chat.contains("CardViews.syncMoreSign("));
        assertTrue("ChatActivity accounts for liveBar in cardRoom", chat.contains("c == liveBar"));
    }

    @Test
    public void bubbleKeyboardOverlapKeepsCardAndTypingBoxAboveAnyBottomKeyboard() throws Exception {
        // 1080x2400 phone: root ends at y=2296 (above nav bar), bottom keyboard is y=1522..2400 (wmImeBottom=878).
        // WindowInsets ime bottom stays 0 on TYPE_ACCESSIBILITY_OVERLAY with SOFT_INPUT_ADJUST_NOTHING.
        assertEquals("imeTop overlap is computed even without input view focus",
                774, Bubble.keyboardOverlap(0, 1522, 878, 2400, 2296, true));
        assertEquals("wmImeBottom fallback matches imeTop identically so typing never jumps",
                774, Bubble.keyboardOverlap(0, 0, 878, 2400, 2296, true));
        assertEquals("keyboard closed returns 0 so bubble returns to full size",
                0, Bubble.keyboardOverlap(0, 0, 0, 2400, 2296, true));
        assertEquals("unfocused bubble window ignores another app's keyboard",
                0, Bubble.keyboardOverlap(0, 1522, 878, 2400, 2296, false));

        // Padding keeps card & composer above keyboard (including tall card-only overlays) and resets to 0 on close.
        int padOpen = Bubble.keyboardPadding(774, 24, 2200, 360);
        assertEquals(798, padOpen);
        assertEquals(0, Bubble.keyboardPadding(0, 24, 2200, 360));
        // Even on a very short window, minKeep stays visible.
        assertEquals(640, Bubble.keyboardPadding(900, 24, 1000, 360));

        // With the keyboard open over a bubble card, cardRoom shrinks by padOpen and whole-card scroll engages
        // with the "More below" sign when needed, keeping the typing box and card buttons reachable above it.
        int panelAboveKb = 2200 - padOpen; // 1402 px
        int composerAndHeader = 560;
        int roomAboveKb = CardLayout.cardRoom(panelAboveKb, 0, composerAndHeader, 24);
        assertEquals(818, roomAboveKb);
        CardLayout.Plan cardPlan = CardLayout.plan(roomAboveKb, 360, 620, null, null, 912, 18, 72);
        assertEquals(CardLayout.Mode.WHOLE_CARD, cardPlan.mode);
        assertTrue(cardPlan.wholeCardScrolls);
        assertTrue(cardPlan.moreBelow);
        assertNeverHiddenCut("bubble card above keyboard", cardPlan, roomAboveKb, 360, 620, null, 72);

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("fitKeyboard uses keyboardOverlap without gating on input.hasFocus()",
                bubble.contains("keyboardOverlap(insetIme, imeTop, wmIme,")
                        && !bubble.contains("imeTop > 0 && input != null && input.hasFocus()"));
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertTrue("MayaService updates keyboard top on both WINDOWS_CHANGED and WINDOW_STATE_CHANGED",
                !svc.contains("if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {\n            bubble.onKeyboardTop(")
                        && !svc.contains("if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {\r\n            bubble.onKeyboardTop("));
    }
}
