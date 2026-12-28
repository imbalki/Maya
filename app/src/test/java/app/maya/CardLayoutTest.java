package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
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
        // landscape, 200% text: a short window, a tall composer, a nav bar
        int room = CardLayout.cardRoom(720, 48, 220, 16);
        assertEquals(436, room);
        assertTrue("card leaves the message box above the nav bar", room + 220 + 16 <= 720 - 48);
        int[] lim = CardLayout.fit(room, 9000, new int[]{110, 110, 110});
        assertTrue(lim[0] + lim[1] <= room);
        assertEquals(1, CardLayout.cardRoom(100, 80, 40, 20));
    }
}
