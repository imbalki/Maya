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
        s.sawUrl("https://shop1.example/product");
        assertEquals(1, s.sites());
        assertTrue("one shop still reminds after 3 minutes", s.due(T0 + SearchWatch.LIMIT_MS));
        s.sawUrl("https://shop1.example/other"); // the same site again
        assertTrue("the same shop twice is still one", s.due(T0 + SearchWatch.LIMIT_MS));
        s.sawUrl("https://shop2.example/product");
        assertEquals(2, s.sites());
        assertTrue("opening two shops still reminds after 3 minutes", s.due(T0 + SearchWatch.LIMIT_MS));
        assertEquals(SearchWatch.REMINDER, s.reminder(T0 + SearchWatch.LIMIT_MS));
        s.sawUrl("https://shop3.example/product");
        s.sawUrl("https://shop4.example/product");
        s.sawUrl("https://shop5.example/product");
        assertEquals(5, s.sites());
        assertTrue("five opened sites still remind", s.due(T0 + SearchWatch.LIMIT_MS));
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
        for (String q : new String[]{"Open the train app", "Please set an alarm for my flight", "Book that train"}) {
            SearchWatch w = new SearchWatch(q, T0);
            w.sawSearch();
            assertFalse(q, w.due(T0 + SearchWatch.LIMIT_MS));
        }
        for (String q : new String[]{"Send Sam the train time", "Find soap and add to cart",
                "Find the S25 Ultra price and send a screenshot to Test Maya Friend"}) {
            SearchWatch w = new SearchWatch(q, T0);
            w.sawSearch();
            assertTrue("look-up part of a mixed job is watched: " + q, w.due(T0 + SearchWatch.LIMIT_MS));
        }
        assertTrue(new SearchWatch("Show me all the trains to Beta", T0).wantsAll());
        assertFalse(new SearchWatch("Show me trains to Beta", T0).wantsAll());
    }

    @Test
    public void onlySitesOnThePhoneCountAndPageReadsAsOneAtMost() {
        SearchWatch w = new SearchWatch("Find a train to Beta", T0);
        for (int i = 0; i < 9; i++) {
            w.pageReading("r" + i);
            w.pageResult("r" + i, true);
        }
        assertEquals("refused and failed reads are no site", 0, w.sites());
        for (int i = 0; i < 3; i++) {
            w.pageReading("ok" + i);
            w.pageResult("ok" + i, false);
        }
        w.pageResult("another-step", false);
        assertEquals("all page reads together are one", 1, w.sites());
        for (int i = 1; i <= 3; i++) w.sawUrl("https://site" + i + ".example/");
        assertEquals(4, w.sites());
        assertTrue("opened shops still remind after 3 minutes", w.due(T0 + SearchWatch.LIMIT_MS));
        w.sawUrl("https://site4.example/");
        assertEquals(5, w.sites());
        assertTrue("five opened sites still remind", w.due(T0 + SearchWatch.LIMIT_MS));
        SearchWatch noResult = new SearchWatch("Find a train to Beta", T0);
        noResult.pageReading("r");
        noResult.pageResult("x", false);
        assertEquals(0, noResult.sites());
    }

    @Test
    public void openedTwoShopsStillRemindAndStop() {
        WaitTimes none = new WaitTimes();
        SearchWatch w = searching("Find the cheapest kettle");
        w.sawUrl("https://a.example/");
        w.sawUrl("https://b.example/");
        assertFalse("opening is not a read", w.due(T0 + SearchWatch.TWO_SHOPS_MS));
        assertTrue("opened shops still remind after 3 minutes", w.due(T0 + SearchWatch.LIMIT_MS));
        assertEquals(SearchWatch.REMINDER, w.reminder(T0 + SearchWatch.LIMIT_MS));
        w.handed(T0 + SearchWatch.LIMIT_MS);
        assertTrue("firm stop still comes after the reminder", wrap(w, none, T0 + SearchWatch.LIMIT_MS + SearchWatch.AFTER_HANDED_MS));
    }

    @Test
    public void twoShopsReadFinishSoonerWithoutAskingToKeepLooking() {
        SearchWatch web = new SearchWatch("Find the cheapest kettle", T0);
        web.pageReading("a", "https://shop-a.example/k");
        web.pageResult("a", false);
        assertTrue("one shop still reminds after 3 minutes", web.due(T0 + SearchWatch.LIMIT_MS));
        web.pageReading("b", "https://shop-b.example/k");
        web.pageResult("b", false);
        assertEquals("page reads together are still one site", 1, web.sites());
        assertFalse("not at once", web.due(T0));
        assertFalse(web.due(T0 + SearchWatch.TWO_SHOPS_MS - 1));
        assertTrue(web.due(T0 + SearchWatch.TWO_SHOPS_MS));
        assertEquals(SearchWatch.TWO_SHOPS_REMINDER, web.reminder(T0 + SearchWatch.TWO_SHOPS_MS));

        SearchWatch same = new SearchWatch("Find the cheapest kettle", T0);
        same.pageReading("a", "https://shop-a.example/k");
        same.pageResult("a", false);
        same.pageReading("b", "https://shop-a.example/other");
        same.pageResult("b", false);
        assertFalse("the same shop twice is one", same.due(T0));
        assertTrue("the same shop twice still uses the 3 minute limit", same.due(T0 + SearchWatch.LIMIT_MS));
        assertEquals(SearchWatch.REMINDER, same.reminder(T0 + SearchWatch.LIMIT_MS));

        SearchWatch failed = new SearchWatch("Find the cheapest kettle", T0);
        failed.pageReading("a", "https://shop-a.example/k");
        failed.pageResult("a", true);
        failed.pageReading("b", "https://shop-b.example/k");
        failed.pageResult("b", true);
        assertTrue("failed reads are not results", failed.due(T0 + SearchWatch.LIMIT_MS));
        assertEquals(SearchWatch.REMINDER, failed.reminder(T0 + SearchWatch.LIMIT_MS));

        WaitTimes none = new WaitTimes();
        SearchWatch wrap = new SearchWatch("Find the cheapest kettle", T0);
        wrap.pageReading("a", "https://a.example/");
        wrap.pageResult("a", false);
        wrap.pageReading("b", "https://b.example/");
        wrap.pageResult("b", false);
        assertFalse(wrap.due(T0));
        wrap.handed(T0 + SearchWatch.TWO_SHOPS_MS);
        assertTrue("firm stop runs after the two-shops reminder",
                wrap(wrap, none, T0 + SearchWatch.TWO_SHOPS_MS + SearchWatch.AFTER_HANDED_MS));
    }

    @Test
    public void twoShopsReadOnThePhoneAfterOpen() {
        SearchWatch one = searching("Find the cheapest kettle");
        one.sawUrl("https://a.example/");
        one.sawUrl("https://b.example/");
        one.screenRead();
        assertFalse("one screen after two opens is one shop", one.due(T0));
        assertFalse(one.due(T0 + SearchWatch.TWO_SHOPS_MS));
        assertTrue(one.due(T0 + SearchWatch.LIMIT_MS));

        SearchWatch same = searching("Find the cheapest kettle");
        same.sawUrl("https://a.example/");
        same.screenRead();
        same.sawUrl("https://a.example/other");
        same.screenRead();
        assertFalse("the same shop twice is one", same.due(T0));
        assertFalse(same.due(T0 + SearchWatch.TWO_SHOPS_MS));
        assertTrue(same.due(T0 + SearchWatch.LIMIT_MS));

        SearchWatch two = searching("Find the cheapest kettle");
        two.sawUrl("https://a.example/");
        two.screenRead();
        two.sawUrl("https://b.example/");
        two.screenRead();
        assertFalse(two.due(T0));
        assertEquals(SearchWatch.TWO_SHOPS_REMINDER, two.reminder(T0 + SearchWatch.TWO_SHOPS_MS));
    }

    @Test
    public void answeredInTimeNeedsNoTwoShopsReminder() {
        SearchWatch w = new SearchWatch("Find the cheapest kettle", T0);
        w.pageReading("a", "https://shop-a.example/k");
        w.pageResult("a", false);
        w.pageReading("b", "https://shop-b.example/k");
        w.pageResult("b", false);
        w.answered("Shop A 10, Shop B 12.");
        assertFalse(w.due(T0 + SearchWatch.TWO_SHOPS_MS));
        assertNull(w.reminder(T0 + SearchWatch.TWO_SHOPS_MS));
        WaitTimes none = new WaitTimes();
        assertFalse(wrap(w, none, T0 + SearchWatch.TWO_SHOPS_MS + SearchWatch.AFTER_HANDED_MS));
    }

    @Test
    public void moreShopsExchangeScreenshotOrDeliveryKeepNormalLimits() {
        for (String q : new String[]{
                "Find the cheapest kettle on three shops",
                "Compare prices and check the exchange value",
                "Find the cheapest kettle and take a screenshot",
                "Find the cheapest kettle and check delivery"}) {
            SearchWatch w = new SearchWatch(q, T0);
            w.pageReading("a", "https://shop-a.example/k");
            w.pageResult("a", false);
            w.pageReading("b", "https://shop-b.example/k");
            w.pageResult("b", false);
            assertFalse(q, w.due(T0));
            assertFalse(q, w.due(T0 + SearchWatch.TWO_SHOPS_MS));
            assertTrue(q, w.due(T0 + SearchWatch.LIMIT_MS));
            assertEquals(q, SearchWatch.REMINDER, w.reminder(T0 + SearchWatch.LIMIT_MS));
        }
    }

    @Test
    public void onlyAWatchedLookUpHasItsPageReadsLimited() {
        assertEquals(5, SearchWatch.pageReads("Find a train to Beta on Friday. Do not book."));
        assertEquals(5, SearchWatch.pageReads("Find the S25 Ultra price and send a screenshot"));
        for (String q : new String[]{"Open the train app", "Find all the trains to Beta",
                "Find a train to Beta and keep looking", "Find soap and put it in my basket", "Send Sam the address",
                "Set an alarm for 7", "", null}) {
            assertEquals(q, 0, SearchWatch.pageReads(q));
        }
    }

    @Test
    public void oneWaitAndOneCollectAreShort() {
        assertEquals(10_000, Settle.waitTimeout(30_000));
        assertEquals(8_000, Settle.waitTimeout(8_000));
        assertEquals(500, Settle.waitTimeout(0));
        assertFalse(Settle.collectLate(14_999));
        assertTrue(Settle.collectLate(15_000));
    }

    private static SearchWatch searching(String q) {
        SearchWatch w = new SearchWatch(q, T0);
        w.sawSearch();
        return w;
    }

    private static boolean wrap(SearchWatch w, WaitTimes cards, long now) {
        return w.wrapUpDue(now, from -> cards.working("a", from, now));
    }

    @Test
    public void theRunIsEndedAfterTheReminderOrAMinuteAfterItWasDue() {
        WaitTimes none = new WaitTimes();
        SearchWatch handed = searching("Find a train to Beta");
        handed.handed(T0 + 200_000);
        assertFalse(wrap(handed, none, T0 + 200_000 + SearchWatch.AFTER_HANDED_MS - 1));
        assertTrue(wrap(handed, none, T0 + 200_000 + SearchWatch.AFTER_HANDED_MS));
        SearchWatch silent = searching("Find a train to Beta");
        assertFalse(wrap(silent, none, T0 + SearchWatch.LIMIT_MS + SearchWatch.AFTER_DUE_MS - 1));
        assertTrue(wrap(silent, none, T0 + SearchWatch.LIMIT_MS + SearchWatch.AFTER_DUE_MS));
    }

    @Test
    public void aWaitingCardHoldsItBack() {
        WaitTimes cards = new WaitTimes();
        SearchWatch w = searching("Find a train to Beta");
        w.handed(T0 + 200_000);
        cards.began("a", T0 + 210_000);
        cards.ended("a", T0 + 300_000);
        assertFalse(wrap(w, cards, T0 + 300_000 + 34_000));
        assertTrue(wrap(w, cards, T0 + 300_000 + 35_000));
    }

    @Test
    public void onceForARequestAndStopWins() {
        WaitTimes none = new WaitTimes();
        SearchWatch w = searching("Find a train to Beta");
        w.handed(T0);
        w.halt();
        assertFalse(wrap(w, none, T0 + 100_000));
        assertTrue(w.halting());
        assertTrue(w.takeAnswerTurn());
        assertFalse("only once", w.takeAnswerTurn());
        SearchWatch stopped = searching("Find a train to Beta");
        stopped.halt();
        stopped.userStopped();
        assertFalse(stopped.halting());
        assertFalse(stopped.takeAnswerTurn());
        SearchWatch before = searching("Find a train to Beta");
        before.handed(T0);
        before.userStopped();
        assertFalse(wrap(before, none, T0 + 100_000));
    }

    @Test
    public void neverAfterAnAnswerKeepLookingAnActionOrABasket() {
        WaitTimes none = new WaitTimes();
        for (String q : new String[]{"Open the train app", "Find soap and put it in my basket",
                "Find all the trains to Beta"}) {
            SearchWatch w = searching(q);
            w.handed(T0);
            assertFalse(q, wrap(w, none, T0 + 900_000));
        }
        SearchWatch keep = searching("Find a train to Beta");
        keep.handed(T0);
        keep.userSaid("Keep looking");
        assertFalse(wrap(keep, none, T0 + 100_000));
        SearchWatch answered = searching("Find a train to Beta");
        answered.handed(T0);
        answered.answered("The 10:00 train has 82 seats at 905.");
        assertFalse(wrap(answered, none, T0 + 100_000));
    }

    @Test
    public void theNotesGoAlongWithTheAnswerTurn() {
        assertEquals(SearchWatch.ANSWER_NOW, SearchWatch.answerPrompt(""));
        String with = SearchWatch.answerPrompt("only morning ones");
        assertTrue(with.startsWith(SearchWatch.ANSWER_NOW) && with.endsWith("only morning ones"));
    }

    @Test
    public void aShoppingPriceWithoutAShopPageGetsALineAndEveryAnswerIsSaved() {
        assertTrue(SearchWatch.hasPrice("₹1,41,999"));
        assertTrue(SearchWatch.hasPrice("Rs. 12,999"));
        assertTrue(SearchWatch.hasPrice("the printer is 12,999 at the shop"));
        assertFalse(SearchWatch.hasPrice("no number here"));
        assertTrue(SearchWatch.hasCurrencyPrice("It's ₹1,15,990 on Flipkart."));
        assertTrue(SearchWatch.hasCurrencyPrice("Rs. 12,999"));
        assertFalse("a comma number is not a currency price", SearchWatch.hasCurrencyPrice("Mumbai has 12,442,373 people."));
        assertTrue(SearchWatch.shoppingLookUp("Find the S25 Ultra price"));
        assertFalse(SearchWatch.shoppingLookUp("Look up the population of Mumbai"));
        assertFalse(SearchWatch.shoppingLookUp("Find a train to Beta"));
        assertFalse(SearchWatch.shoppingLookUp("Search for the news about the $1 billion fine"));

        SearchWatch pop = new SearchWatch("Look up the population of Mumbai", T0);
        pop.sawSearch();
        String popAns = "Mumbai has 12,442,373 people.";
        assertEquals(popAns, pop.markUnconfirmed(popAns));
        pop.answered(pop.markUnconfirmed(popAns));
        assertFalse("population answer is saved", pop.due(T0 + SearchWatch.LIMIT_MS));

        SearchWatch train = new SearchWatch("Find a train to Beta", T0);
        train.sawSearch();
        String fare = "The 10:00 train is ₹905.";
        assertEquals("train fare only from search results is marked unconfirmed",
                fare + "\n" + SearchWatch.UNCONFIRMED, train.markUnconfirmed(fare));
        train.answered(train.markUnconfirmed(fare));
        assertFalse("train answer is saved", train.due(T0 + SearchWatch.LIMIT_MS));

        SearchWatch news = new SearchWatch("Search for the news about the $1 billion fine", T0);
        news.sawSearch();
        String newsAns = "The fine is $1 billion.";
        assertEquals(newsAns, news.markUnconfirmed(newsAns));
        news.answered(news.markUnconfirmed(newsAns));
        assertFalse("news answer is saved", news.due(T0 + SearchWatch.LIMIT_MS));

        SearchWatch noSearch = new SearchWatch("How much does a 15% tip cost on ₹1,000?", T0);
        String tipAns = "A 15% tip on ₹1,000 is ₹150.";
        assertEquals("without a search or shop tools, answer is untouched", tipAns, noSearch.markUnconfirmed(tipAns));

        SearchWatch unread = new SearchWatch("Find the S25 Ultra price", T0);
        unread.sawSearch();
        String price = "It's ₹1,15,990 on Flipkart.";
        assertEquals("search-snippet price without shop tools still gets unconfirmed warning",
                price + "\n" + SearchWatch.UNCONFIRMED, unread.markUnconfirmed(price));
        unread.recordShopPage(ShopPage.Result.fail("https://www.flipkart.com/item", "flipkart.com", "HTTP 503"));
        assertEquals(price + "\n" + SearchWatch.UNCONFIRMED, unread.markUnconfirmed(price));
        unread.answered(unread.markUnconfirmed(price));
        assertFalse("priced answer is saved with the line", unread.due(T0 + SearchWatch.LIMIT_MS));

        SearchWatch shop = new SearchWatch("Find the S25 Ultra price", T0);
        shop.pageReading("a", "https://www.flipkart.com/item");
        shop.pageResult("a", false);
        assertEquals(SearchWatch.FIRST_LINE, shop.firstShopLine("Samsung S25 Ultra ₹1,41,999"));
        assertTrue(SearchWatch.FIRST_LINE.contains("Exchange: say only 'exchange available, up to X'"));
        assertTrue(SearchWatch.FIRST_LINE.contains("never subtract an 'up to' amount"));
        assertTrue(SearchWatch.FIRST_LINE.contains("show_prices"));
        assertFalse(SearchWatch.FIRST_LINE.contains("phone_show_prices"));
        assertTrue(SearchWatch.SEARCH_TEXT.contains("read_shop_page"));
        assertNull("first shop once", shop.firstShopLine("Samsung S25 Ultra ₹1,41,999"));
        String confirmed = "Flipkart has it at ₹1,41,999.";
        assertEquals("a shop was read, so the answer stands", confirmed, shop.markUnconfirmed(confirmed));
        shop.answered(shop.markUnconfirmed(confirmed));
        assertFalse("confirmed shop answer is saved", shop.due(T0 + SearchWatch.LIMIT_MS));
    }
    @org.junit.Test public void phonePriceNeedsAnOpenedPageContainingTheAnswerPrice() {
        String url = "https://example.test/item", answer = "Example offers it for ₹1,234.";
        SearchWatch search = new SearchWatch("Find the price", T0);
        search.sawSearch();
        assertEquals(answer + "\n" + SearchWatch.UNCONFIRMED, search.markUnconfirmed(answer));
        search.phoneOpen(url, false);
        search.phonePageRead(url, "Product ₹1,234");
        assertEquals(answer + "\n" + SearchWatch.UNCONFIRMED, search.markUnconfirmed(answer));
        search.phoneOpen(url, true);
        search.phonePageRead(url, "Product ₹2,345");
        assertEquals(answer + "\n" + SearchWatch.UNCONFIRMED, search.markUnconfirmed(answer));
        search.phonePageRead(url, "Product ₹1,234");
        assertEquals(answer, search.markUnconfirmed(answer));
        search.phoneOpen(url, true);
        search.phonePageRead(url, "Sign in to view prices");
        assertEquals(answer + "\n" + SearchWatch.UNCONFIRMED, search.markUnconfirmed(answer));
    }

    @org.junit.Test public void existingFoundSiteStillSuppressesUnconfirmedAfterFailedPhoneOpen() {
        SearchWatch search = new SearchWatch("Find the price", T0);
        search.pageReading("read", "https://example.test/item");
        search.pageResult("read", false);
        search.phoneOpen("https://example.test/item", false);
        String answer = "Example has ₹1,234.";
        assertEquals(answer, search.markUnconfirmed(answer));
    }

    @org.junit.Test public void phonePageReadAccumulatesUntilNextOpen() {
        SearchWatch search = new SearchWatch("Find the price", T0);
        search.sawSearch();
        String url = "https://www.example.test/rates", actual = "https://example.test/elsewhere";
        String answer = "Example has ₹1,234 and ₹2,345.";
        search.phoneOpen(url, true);
        search.phonePageRead(actual, "A ₹1,234");
        search.phonePageRead(actual, "B ₹2,345");
        assertEquals(answer, search.markUnconfirmed(answer));
        search.phoneOpen(url, true);
        search.phonePageRead(actual, "B ₹2,345");
        assertTrue(search.markUnconfirmed(answer).contains(SearchWatch.UNCONFIRMED));
    }

}
