package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ShownWordsTest {

    private static final String START = "I want to know the opening hours of the science museum in Chennai and";
    static final String BEFORE = START + " also how much you take it cost for";
    static final String AFTER = START + " please tell me which date of the week is released crowded";
    static final String KEPT = BEFORE + " please tell me which date of the week is released crowded";

    @Test
    public void theNextPartialDropsWordsOfTheSamePart() {
        ShownWords w = new ShownWords();
        assertEquals(BEFORE, w.partial(BEFORE));
        assertEquals(START + " also how much you take it cost for please tell me",
                w.partial(START + " please tell me"));
        assertTrue(w.lost());
        assertEquals(KEPT, w.partial(AFTER));
        assertEquals(KEPT, w.result(AFTER));
        assertEquals("", w.open());
    }

    @Test
    public void theNextPartialIsAnotherPartAltogether() {
        ShownWords w = new ShownWords();
        w.partial("and also how much you take it cost for");
        w.partial("and");
        assertEquals("and also how much you take it cost for and please tell me which day",
                w.partial("and please tell me which day"));
        assertTrue(w.lost());
    }

    @Test
    public void anEmptyOrMuchShorterResultKeepsTheWordsOnce() {
        ShownWords w = new ShownWords();
        w.partial("how much does it cost");
        assertEquals("how much does it cost", w.result(""));
        assertTrue(w.lost());

        ShownWords v = new ShownWords();
        v.partial(BEFORE);
        assertEquals(BEFORE, v.result("I want to know"));
        assertTrue(v.lost());
    }

    @Test
    public void aLateFinalResultBringsTheNewerWordsWithIt() {
        String first = "and also how much does a ticket cost";
        ShownWords w = new ShownWords();
        w.partial(first);
        w.partial("please tell me which day is crowded");
        assertEquals(first + " please tell me which day is crowded", w.finalResult(first));
        assertEquals("", w.open());
        assertTrue(w.lost());

        ShownWords v = new ShownWords(); // the newer text begins with words the dropped part already had
        v.partial(BEFORE);
        v.partial(START + " please tell me");
        assertEquals(BEFORE + " please tell me", v.finalResult(BEFORE));
        assertEquals("", v.open());

        ShownWords plain = new ShownWords();
        plain.partial("turn on the");
        assertEquals("turn on the lights", plain.finalResult("turn on the lights"));
        assertFalse(plain.lost());
    }

    @Test
    public void aGrowingPartialIsNoLoss() {
        ShownWords w = new ShownWords();
        w.partial("I want to");
        w.partial("I want to know the opening");
        assertEquals("I want to know the opening hours", w.result("I want to know the opening hours"));
        assertFalse(w.lost());
    }

    @Test
    public void aRewrittenEndingPunctuationAndDigitsAreNoLoss() {
        ShownWords w = new ShownWords();
        w.partial("please book a table for to night");
        assertEquals("Please book a table for tonight.", w.result("Please book a table for tonight."));
        assertFalse(w.lost());

        ShownWords v = new ShownWords();
        v.partial("two adults and one child");
        assertEquals("2 adults and 1 child", v.result("2 adults and 1 child"));
        assertFalse(v.lost());
    }

    @Test
    public void aShortFirstPartialMayBeReplaced() {
        ShownWords w = new ShownWords();
        w.partial("I");
        assertEquals("eye drops please", w.partial("eye drops please"));
        assertFalse(w.lost());
    }

    @Test
    public void aLateResultTakesTheKeptWordsPlaceWithoutWritingThemTwice() {
        String first = "and also how much does a ticket cost";
        ShownWords w = new ShownWords();
        w.partial(first);
        w.partial("please tell me which day is crowded");
        assertEquals("And also how much does a ticket cost?", w.result("And also how much does a ticket cost?"));
        assertEquals("please tell me which day is crowded", w.open());

        ShownWords v = new ShownWords();
        v.partial(BEFORE);
        v.partial(START + " please tell me");
        String full = BEFORE + " please tell me";
        assertEquals(full, v.result(full));
        assertEquals("", v.open());
    }
}
