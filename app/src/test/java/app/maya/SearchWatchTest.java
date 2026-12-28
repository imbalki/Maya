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
        w.answered();
        assertFalse("it gave an answer", w.due(T0 + SearchWatch.LIMIT_MS));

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
}
