package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ResultsHintTest {
    private static final String SHOP = "Ball A ₹599\nBall B Rs. 129\nBall C ₹1,299";

    @Test
    public void threePricesOrSeatMarksAreResults() {
        assertTrue(ResultsHint.listsResults(SHOP));
        assertTrue(ResultsHint.listsResults("AVL 148\nWL 12\nAvailable"));
        assertTrue(ResultsHint.listsResults("GNWL23/WL12 RAC 4"));
        assertFalse(ResultsHint.listsResults("Ball ₹599 ₹599 Rs 599\nDelivery ₹40"));
        assertFalse(ResultsHint.listsResults("Available offers. Unavailable. Availability"));
        assertFalse(ResultsHint.listsResults("1 2 3 4 @100,200"));
        assertFalse(ResultsHint.listsResults(null));
    }

    @Test
    public void onceASiteUntilTheNextRunOrThreeMinutes() {
        ResultsHint h = new ResultsHint();
        assertEquals(ResultsHint.HINT, h.hint("a", "shop.example", SHOP, 1_000));
        assertNull(h.hint("a", "shop.example", SHOP, 2_000));
        assertEquals(ResultsHint.HINT, h.hint("a", "other.example", SHOP, 2_000));
        assertEquals(ResultsHint.HINT, h.hint("b", "shop.example", SHOP, 2_000));
        assertEquals(ResultsHint.HINT, h.hint("a", "shop.example", SHOP, 1_000 + ResultsHint.AGAIN_MS));
        h.runStarted("a");
        assertEquals(ResultsHint.HINT, h.hint("a", "other.example", SHOP, 3_000));
        assertNull(h.hint("b", "shop.example", SHOP, 3_000));
    }
}
