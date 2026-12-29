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
}
