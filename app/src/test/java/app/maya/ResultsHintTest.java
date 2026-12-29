package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ResultsHintTest {
    private static final String SHOP = "Ball A ₹599\nBall B Rs. 129\nBall C ₹1,299";
    private static final String WAITLIST = "[1] Button \"Best Available\" @90,200 {click}\n"
            + "[2] TextView \"SL ₹345 WL 47\"\n[3] TextView \"3A ₹905 WL 35\"\n[4] TextView \"GNWL23/WL12 RAC 4\"";
    private static final String SEATS = "[1] Button \"Best Available\" @90,200 {click}\n"
            + "[2] TextView \"3A ₹905 AVL 82\"\n[3] TextView \"2A ₹1,300 AVL 290\"\n[4] TextView \"SL WL 3\"";

    @Test
    public void onlyAFreeSeatWithANumberCounts() {
        for (String s : new String[]{"AVL 82", "AVAILABLE-0042", "Available 12", "CURR_AVBL 5", "AVL148"})
            assertEquals(s, 1, ResultsHint.freeSeats("TextView \"SL " + s + "\" @10,20").size());
        for (String s : new String[]{"WL 47", "RAC 12", "Alternate Seat", "Few Seats", "Available\" @540,300",
                "Best Available", "AVL 0", "AVAILABLE-0000", "Not available 2", "Unavailable 3"})
            assertTrue(s, ResultsHint.freeSeats(s).isEmpty());
        assertTrue(ResultsHint.waitingList(WAITLIST));
        assertFalse(ResultsHint.waitingList(SEATS));
        assertFalse(ResultsHint.waitingList("WL 4\nWL 5"));
    }

    @Test
    public void aShopsAvailableIsNoFreeSeat() {
        for (String s : new String[]{"Available 3 colours", "available 24 hours", "Available 5 offers"}) {
            String screen = "[1] TextView \"" + s + "\" @540,300";
            assertTrue(s, ResultsHint.freeSeats(screen).isEmpty());
            ResultsHint h = new ResultsHint();
            assertNull(s, h.hint("a", "shop.example", screen, false, 1_000));
            assertNull(s, h.hint("a", "shop.example", screen, false, 2_000));
            assertNull(s, h.hint("a", "shop.example", screen, false, 3_000));
        }
        for (String s : new String[]{"\"Available 12\" @540,300", "Available 12", "Available 12 seats", "Available 2 Berths.",
                "Available 7, Tatkal"})
            assertFalse(s, ResultsHint.freeSeats(s).isEmpty());
    }

    @Test
    public void aWaitingListScreenAsksForTheFilterAndKeepsTheSeatsHint() {
        ResultsHint h = new ResultsHint();
        assertEquals(ResultsHint.WAITING, h.hint("a", "rail.example", WAITLIST, false, 1_000));
        assertNull(h.hint("a", "rail.example", WAITLIST, false, 2_000));
        String seats = h.hint("a", "rail.example", SEATS, false, 3_000);
        assertTrue(seats, seats.startsWith("Seats are free on this page: AVL 82, AVL 290."));
        assertTrue(seats.contains("date and route asked") && seats.contains("If this is a look-up"));
    }

    @Test
    public void goingOnIsToldToStopFromTheSecondScreenUntilTheNextRun() {
        ResultsHint h = new ResultsHint();
        h.hint("a", "rail.example", SEATS, false, 1_000);
        assertNull(h.hint("a", "rail.example", SEATS, false, 2_000));
        assertEquals(ResultsHint.FIRM, h.hint("a", "rail.example", "Train details", false, 3_000));
        assertEquals(ResultsHint.FIRM, h.hint("a", "other.example", SHOP, false, 1_000 + 2 * ResultsHint.AGAIN_MS));
        h.runStarted("a");
        assertEquals(ResultsHint.HINT, h.hint("a", "rail.example", SHOP, false, 4_000));
    }

    @Test
    public void aComparisonIsNotToldToStopAndAnUnknownRunForgets() {
        ResultsHint h = new ResultsHint();
        h.hint("a", "rail.example", SEATS, true, 1_000);
        assertNull(h.hint("a", "rail.example", SEATS, true, 2_000));
        assertNull(h.hint("a", "rail.example", SEATS, true, 3_000));
        h.hint(null, "rail.example", SEATS, false, 1_000);
        h.hint(null, "rail.example", SEATS, false, 2_000);
        assertNull(h.hint(null, "rail.example", "Train details", false, 1_000 + ResultsHint.AGAIN_MS));
        assertTrue(SearchWatch.asksToCompare("Compare kettle prices across shops"));
        assertFalse(SearchWatch.asksToCompare("Find a train to Beta"));
    }

    @Test
    public void pricesAreAsBeforeAndNeverRepeatedFirmly() {
        ResultsHint h = new ResultsHint();
        assertEquals(ResultsHint.HINT, h.hint("a", "shop.example", SHOP, false, 1_000));
        assertNull(h.hint("a", "shop.example", SHOP, false, 2_000));
        assertNull(h.hint("a", "shop.example", SHOP, false, 3_000));
        assertEquals(ResultsHint.HINT, h.hint("a", "other.example", SHOP, false, 3_000));
        assertEquals(ResultsHint.HINT, h.hint("a", "shop.example", SHOP, false, 1_000 + ResultsHint.AGAIN_MS));
        assertFalse(ResultsHint.listsPrices("Ball ₹599 ₹599 Rs 599\nDelivery ₹40"));
        assertNull(h.hint("b", "shop.example", "1 2 3 4 @100,200", false, 1_000));
    }
}
