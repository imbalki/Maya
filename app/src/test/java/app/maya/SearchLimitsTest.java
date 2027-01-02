package app.maya;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Fault 5: web questions stop after 6 look-ups, shops stop after 15 steps / a wall / the same failure twice. */
public class SearchLimitsTest {
    private static final String SHOP_A = "https://www.shopone.example/atlas/p/itm1";
    private static final String SHOP_B = "https://www.shoptwo.example/atlas/p/itm2";
    private static final long NOW = 10_000;

    @Test
    public void webQuestionAllowsSixLookUpsThenAnswersWithUncertainty() throws Exception {
        SearchWatch w = new SearchWatch("Find the opening hours of the city museum", NOW);
        String[] distinct = {"museum entry fee", "city art gallery cost", "parking hours downtown",
                "bus route map", "weather tomorrow rain", "train timetable station"};
        for (String q : distinct) {
            assertNull(q, w.beforeTool("websearch", new JSONObject().put("query", q)));
        }
        assertEquals(6, w.lookUpCount());
        String stopped = w.beforeTool("websearch", new JSONObject().put("query", "airport shuttle fare"));
        assertNotNull(stopped);
        assertTrue(stopped, stopped.contains("6 look-ups"));
        assertTrue(stopped, stopped.contains("not certain"));
        assertTrue("a seventh look-up ends the searching run", w.wrapUpDue(NOW + 1, from -> 0));
    }

    @Test
    public void aSearchThatOnlyChangesAWordOrTwoIsNotRepeated() throws Exception {
        assertTrue(SearchWatch.similarSearch("museum ticket price", "museum ticket price delhi"));
        assertTrue(SearchWatch.similarSearch("coconut water order online", "coconut water online order"));
        assertFalse(SearchWatch.similarSearch("museum ticket price", "coconut water price"));
        assertFalse(SearchWatch.similarSearch("coconut water order", "train ticket price"));

        SearchWatch w = new SearchWatch("Find the opening hours of the city museum", NOW);
        assertNull(w.beforeTool("websearch", new JSONObject().put("query", "museum ticket price")));
        String repeat = w.beforeTool("websearch", new JSONObject().put("query", "museum ticket price delhi"));
        assertNotNull(repeat);
        assertTrue(repeat, repeat.contains("only changes a word or two"));
        assertNull("a genuinely different search still goes",
                w.beforeTool("websearch", new JSONObject().put("query", "airport shuttle fare")));
    }

    @Test
    public void aShopStopsAfterFifteenStepsAndOtherShopsGoOn() throws Exception {
        SearchWatch w = new SearchWatch("Find the price of Atlas Phone", NOW, true);
        JSONObject a = new JSONObject().put("url", SHOP_A);
        for (int i = 0; i < 15; i++) {
            assertNull("step " + (i + 1), w.beforeTool("read_shop_page", a));
        }
        String stop = w.beforeTool("read_shop_page", a);
        assertNotNull(stop);
        assertTrue(stop, stop.contains("15 steps"));
        assertTrue(stop, stop.contains("next shop"));
        assertTrue(w.shopParked(SHOP_A));
        assertEquals(15, w.stepsForShop(SHOP_A));
        assertNull("the next shop is not blocked", w.beforeTool("read_shop_page", new JSONObject().put("url", SHOP_B)));
        assertNull("a URL-less tap in another app is never blocked by a parked shop",
                w.beforeTool("tap", new JSONObject()));
        assertNull("asking the user is never blocked, even with the shop in front",
                w.beforeTool("phone_ask", new JSONObject(), "shopone.example"));
        String tapStop = w.beforeTool("tap", new JSONObject(), "shopone.example");
        assertNotNull("taps in the stopped shop app in front are refused", tapStop);
        assertTrue(tapStop, tapStop.contains("next shop"));
        assertNull("taps in WhatsApp are not blocked by the parked shop",
                w.beforeTool("tap", new JSONObject(), ""));
    }

    @Test
    public void shopStepsAreNotChargedOrBlockedForOtherPhoneCalls() throws Exception {
        SearchWatch w = new SearchWatch("Find the price of Atlas Phone", NOW, true);
        JSONObject a = new JSONObject().put("url", SHOP_A);
        for (int i = 0; i < 15; i++) w.beforeTool("read_shop_page", a);
        assertNotNull(w.beforeTool("read_shop_page", a));
        for (int i = 0; i < 5; i++) {
            assertNull("WhatsApp tap " + i, w.beforeTool("tap", new JSONObject()));
            assertNull("message typing " + i, w.beforeTool("type_text", new JSONObject()));
            assertNull("screen read " + i, w.beforeTool("read_screen", new JSONObject()));
            assertNull("ask " + i, w.beforeTool("phone_ask", new JSONObject(), "shopone.example"));
        }
        assertNull("another shop's URL still goes",
                w.beforeTool("read_shop_page", new JSONObject().put("url", SHOP_B)));
    }

    @Test
    public void aWallOrTheSameFailureTwiceStopsThatShopWithOneLine() throws Exception {
        SearchWatch wall = new SearchWatch("Find the price of Atlas Phone", NOW, true);
        ShopPage.Result signIn = ShopPage.Result.fail(SHOP_A, "shopone.example", "sign-in required",
                ShopPage.FailureKind.BROWSER_FAILED);
        String line = wall.noteShopResult(signIn, SHOP_A);
        assertNotNull(line);
        assertTrue(line, line.contains("Stop trying"));
        assertTrue(line, line.contains("next shop"));
        assertTrue(wall.shopParked(SHOP_A));
        assertNotNull(wall.parkedShopReply(SHOP_A));
        assertNull(wall.parkedShopReply(SHOP_B));
        assertTrue("a later step on the stopped shop is refused", wall.beforeTool("open_url",
                new JSONObject().put("url", SHOP_A)) != null);

        SearchWatch twice = new SearchWatch("Find the price of Atlas Phone", NOW, true);
        ShopPage.Result timeout = ShopPage.Result.fail(SHOP_B, "shoptwo.example", "timed out",
                ShopPage.FailureKind.BROWSER_FAILED);
        assertNull("first failure does not stop the shop", twice.noteShopResult(timeout, SHOP_B));
        assertFalse(twice.shopParked(SHOP_B));
        String second = twice.noteShopResult(timeout, SHOP_B);
        assertNotNull("the same failure twice stops the shop", second);
        assertTrue(twice.shopParked(SHOP_B));

        SearchWatch location = new SearchWatch("Find the price of Atlas Phone", NOW, true);
        ShopPage.Result loc = ShopPage.Result.fail(SHOP_A, "shopone.example", "page could not be loaded",
                ShopPage.FailureKind.BROWSER_FAILED);
        ShopPage.Result locWall = new ShopPage.Result(false, SHOP_A, SHOP_A, "shopone.example", "Could not be read (shopone.example): set your delivery location",
                "Set delivery location to see prices", "page could not be loaded", ShopPage.FailureKind.BROWSER_FAILED);
        assertNotNull("a location wall stops the shop at once", location.noteShopResult(locWall, SHOP_A));
        assertTrue(location.shopParked(SHOP_A));
        assertNull(location.noteShopResult(loc, SHOP_B));
        assertFalse("one ordinary failure is not a wall", location.shopParked(SHOP_B));
    }
}

