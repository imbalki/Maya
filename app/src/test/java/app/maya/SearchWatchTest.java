package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Shopping and look-up searches: one reminder after about 3 minutes or 5 different sites, never a cut-off. */
public class SearchWatchTest {
    private static final long T0 = 10_000;

    @Test
    public void remindsOnceAfterThreeMinutesOrFiveSitesWithoutAnAnswer() {
        SearchWatch w = new SearchWatch("Find the cheapest price for a printer", T0);
        w.sawSearch();
        assertFalse("not before 3 minutes", w.due(T0 + SearchWatch.LIMIT_MS - 1));
        assertTrue(w.due(T0 + SearchWatch.LIMIT_MS));
        assertEquals(SearchWatch.REMINDER, w.reminder(T0 + SearchWatch.LIMIT_MS));
        w.reminderDelivered();
        assertFalse("only once in a request", w.due(T0 + SearchWatch.LIMIT_MS + 60_000));

        SearchWatch s = new SearchWatch("Compare prices for headphones", T0);
        for (int i = 1; i <= 4; i++) {
            s.sawUrl("https://shop" + i + ".example/product");
            assertFalse("only " + i + " sites", s.due(T0 + 1_000));
        }
        s.sawUrl("https://shop1.example/other"); // the same site again
        assertFalse(s.due(T0 + 1_000));
        s.sawUrl("https://shop5.example/product");
        assertEquals(5, s.sites());
        assertTrue("the 5th different site", s.due(T0 + 1_000));
    }

    @Test
    public void anAnswerOrKeepLookingStopsIt() {
        SearchWatch w = new SearchWatch("Look up the price of a tablet", T0);
        w.sawSearch();
        w.answered("The cheapest tablet is 12,999 at Example Store.");
        assertFalse("it gave an answer", w.due(T0 + SearchWatch.LIMIT_MS));

        SearchWatch remark = new SearchWatch("Find the cheapest price for a printer", T0);
        remark.sawSearch();
        remark.answered("Let me check a few shops.");
        assertTrue("a short remark about checking next is not an answer", remark.due(T0 + SearchWatch.LIMIT_MS));
        remark.answered("I'll check the top 5 shops next.");
        assertTrue("a plan with a number is still not an answer", remark.due(T0 + SearchWatch.LIMIT_MS));

        SearchWatch shortPrice = new SearchWatch("Find the cheapest price for a printer", T0);
        shortPrice.sawSearch();
        shortPrice.answered("It costs 4,999 at Example Shop.");
        assertFalse("a short real answer with a price counts", shortPrice.due(T0 + SearchWatch.LIMIT_MS));

        SearchWatch longAnswer = new SearchWatch("Find the cheapest price for a printer", T0);
        longAnswer.sawSearch();
        longAnswer.answered("Example Shop has the printer you asked about in stock today, and the page says "
                + "it can be delivered to most nearby areas within a couple of days, with a choice of pickup too.");
        assertFalse("a long answer counts even without a number", longAnswer.due(T0 + SearchWatch.LIMIT_MS));

        SearchWatch k = new SearchWatch("Search for a cheap kettle", T0);
        k.sawSearch();
        k.userSaid("keep looking");
        assertFalse("the user said to keep looking", k.due(T0 + SearchWatch.LIMIT_MS));
        assertNull(k.reminder(T0 + SearchWatch.LIMIT_MS));

        SearchWatch asked = new SearchWatch("keep looking for a better price", T0);
        asked.sawSearch();
        assertFalse("asked to keep looking from the start", asked.due(T0 + SearchWatch.LIMIT_MS));
    }

    @Test
    public void appActionsLongOrCompleteSearchesAndNoSearchYetDoNotRemind() {
        for (String q : new String[]{"Send Sam the address", "Reply to the message from Alex", "Open the calculator",
                "Set an alarm for 7", "Call the shop", "Add bread to the cart and checkout"}) {
            SearchWatch w = new SearchWatch(q, T0);
            w.sawSearch();
            w.sawUrl("https://shop.example/a");
            assertFalse(q, w.due(T0 + SearchWatch.LIMIT_MS));
        }
        for (String q : new String[]{"Find the best phone and compare every shop", "Do a complete search of all stores",
                "Take your time and make a thorough list of prices", "Research the cheapest laptop in detail"}) {
            SearchWatch w = new SearchWatch(q, T0);
            w.sawSearch();
            w.sawUrl("https://shop.example/a");
            assertFalse(q, w.due(T0 + SearchWatch.LIMIT_MS + 60_000));
        }
        SearchWatch notStarted = new SearchWatch("Find the cheapest price for a printer", T0);
        assertFalse("app actions before any lookup do not count", notStarted.due(T0 + SearchWatch.LIMIT_MS));
        notStarted.sawSearch();
        assertTrue(notStarted.due(T0 + SearchWatch.LIMIT_MS));
    }

    @Test
    public void onlyRealDifferentSitesCount() {
        assertEquals("shop.example", SearchWatch.site("https://www.shop.example:8443/path?x=1"));
        assertEquals("shop.example", SearchWatch.site("HTTPS://M.Shop.Example/a"));
        assertEquals("shop.example", SearchWatch.site("shop.example/page"));
        assertEquals("", SearchWatch.site("mailto:someone@example.com"));
        assertEquals("", SearchWatch.site("tel:123"));
        assertEquals("", SearchWatch.site("geo:0,0?q=shop"));
        assertEquals("", SearchWatch.site("market://details?id=x"));
        assertEquals("", SearchWatch.site("https://www.google.com/search?q=price"));
        assertEquals("", SearchWatch.site("https://duckduckgo.com/?q=price"));
        assertEquals("", SearchWatch.site("https://192.168.1.1/private"));
        assertEquals("", SearchWatch.site(""));
        assertEquals("", SearchWatch.site(null));
        SearchWatch w = new SearchWatch("Compare prices", T0);
        w.sawUrl("https://www.google.com/search?q=price");
        assertFalse("search engine pages are not shops", w.due(T0 + 1_000));
        w.sawUrl("mailto:shop@example.com");
        assertFalse(w.due(T0 + 1_000));
    }

    @Test
    public void whatIsNotToBeDoneAndTravelLookUpsAreStillWatched() {
        for (String q : new String[]{"Find a train from Alpha to Beta on Friday, 1 passenger. Show me the trains with "
                + "seats that day so I can pick one. Do not book and do not sign in.",
                "Book a flight to Beta on Friday", "Show me buses with open seats", "Hotel availability for this set of dates",
                "Compare prices of kettles, don't order anything", "Find the price of a lamp without signing in or paying"}) {
            SearchWatch w = new SearchWatch(q, T0);
            w.sawSearch();
            assertTrue(q, w.due(T0 + SearchWatch.LIMIT_MS));
        }
        for (String q : new String[]{"Open the train app", "Please set an alarm for my flight", "Book that train",
                "Send Sam the train time", "Find soap and add to cart", "Order the cheapest pizza"}) {
            SearchWatch w = new SearchWatch(q, T0);
            w.sawSearch();
            assertFalse(q, w.due(T0 + SearchWatch.LIMIT_MS));
        }
        assertTrue(new SearchWatch("Show me all the trains to Beta", T0).wantsAll());
        assertFalse(new SearchWatch("Show me trains to Beta", T0).wantsAll());
    }

    @Test
    public void oneWaitAndOneCollectAreShort() {
        assertEquals(10_000, Settle.waitTimeout(30_000));
        assertEquals(8_000, Settle.waitTimeout(8_000));
        assertEquals(500, Settle.waitTimeout(0));
        assertFalse(Settle.collectLate(14_999));
        assertTrue(Settle.collectLate(15_000));
    }
}
