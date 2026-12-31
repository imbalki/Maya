package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM tests for Fault 3 (price check storage ask):
 * - Price look-ups and buying for a phone, tablet or laptop model without storage trigger the ask-storage instruction
 *   ONCE at the first shop search or page read.
 * - Never asks when storage was already given, never for accessories or non-storage products, never for broad category
 *   requests without a model, never twice, never after the AI already asked, and never for ordinary web questions.
 */
public class StorageAskTest {
    private static final long T0 = 10_000L;

    @Test
    public void asksOnceForPhoneTabletAndLaptopModelsWithoutStorage() {
        String[] shouldAsk = {
                "What is the price of Pixel 9 on Shop A and Shop B?",
                "Compare prices of Galaxy S25 Ultra on Shop A and Shop B",
                "How much does iPhone 16 Pro cost on Shop A?",
                "Find the cheapest iPad Air on Shop A and Shop B",
                "What is the price of MacBook Air M3 on Shop A and Shop B?",
                "What is the price of ThinkPad X1 on Shop A?",
                "What is the price of Nova X10 phone on Shop A and Shop B?",
                "Compare prices of KitePad M8 tablet on Shop A and Shop B",
                "Find the price of ApexBook 14 laptop on Shop A",
                "Buy OnePlus 13 on Shop A"
        };
        for (String q : shouldAsk) {
            assertTrue("should ask storage: " + q, SearchWatch.needsStorageAsk(q));
            SearchWatch w = new SearchWatch(q, T0);
            String first = w.takeStorageHint();
            assertEquals("first search/read gets storage instruction: " + q, SearchWatch.STORAGE_ASK_HINT, first);
            assertNull("never asks twice: " + q, w.takeStorageHint());
        }
    }

    @Test
    public void neverAsksWhenStorageWasAlreadyGiven() {
        String[] given = {
                "What is the price of Pixel 9 256GB on Shop A and Shop B?",
                "What is the price of Galaxy S25 Ultra 512 GB on Shop A?",
                "How much is MacBook Air M3 1 TB on Shop A and Shop B?",
                "What is the price of OnePlus 13 12/256 on Shop A?",
                "Compare prices of iPhone 16 128 GB on Shop A and Shop B",
                "What is the price of Nova X10 phone any storage on Shop A?",
                "What is the price of Pixel 9 base variant on Shop A?",
                "Find the cheapest iPad Pro 256GB"
        };
        for (String q : given) {
            assertFalse("storage already given: " + q, SearchWatch.needsStorageAsk(q));
            SearchWatch w = new SearchWatch(q, T0);
            assertNull("no hint when storage given: " + q, w.takeStorageHint());
        }
    }

    @Test
    public void neverAsksForAccessoriesOtherProductsBroadRequestsTravelOrOrdinaryWebQuestions() {
        String[] neverAsk = {
                // Ordinary web questions (no price/shop/buy intent)
                "What is the battery life of Pixel 9?",
                "When did iPhone 16 Pro launch?",
                "Compare Pixel 9 and Galaxy S25 camera specs",
                "How to reset MacBook Air M3?",
                // Accessories
                "What is the price of an iPhone 16 case on Shop A?",
                "Compare prices of MacBook Air charger on Shop A and Shop B",
                "Find the cheapest Galaxy S25 screen protector",
                "Price of iPad Air keyboard cover on Shop A",
                // Products without storage sizes
                "What is the price of a kettle on Shop A and Shop B?",
                "Compare prices of a fridge on Shop A and Shop B",
                "Find the cheapest printer",
                "Find prices for a 2 TB SSD",
                // Broad category asks with no model
                "What is the price of a cheap phone under 20000?",
                "Find the best 5G phone on Shop A",
                "Compare prices of laptops under 50000",
                // Travel
                "Find the price of a flight from Alpha to Beta",
                "How much is a train ticket to Beta?"
        };
        for (String q : neverAsk) {
            assertFalse("must not ask storage: " + q, SearchWatch.needsStorageAsk(q));
            SearchWatch w = new SearchWatch(q, T0);
            assertNull("no storage hint: " + q, w.takeStorageHint());
        }
    }

    @Test
    public void neverAsksAfterAiAlreadyAskedOrUserAddedStorageOrShopChoiceFollowUp() {
        // AI followed the prompt and called ask before searching -> no interruption on first search.
        SearchWatch askedFirst = new SearchWatch("What is the price of Pixel 9 on Shop A and Shop B?", T0);
        assertNull("first shopping ask allowed", askedFirst.claimPreSearchAsk(false));
        assertNull("no storage hint after AI already asked", askedFirst.takeStorageHint());
        assertNull("second shopping ask allowed", askedFirst.claimPreSearchAsk(false));
        assertNull("third shopping ask allowed", askedFirst.claimPreSearchAsk(false));
        assertNotNull("fourth shopping ask refused", askedFirst.claimPreSearchAsk(false));

        // AI tried searching first -> gets instruction once -> then calls ask (still allowed) -> search runs.
        SearchWatch nudged = new SearchWatch("What is the price of Pixel 9 on Shop A and Shop B?", T0);
        assertEquals(SearchWatch.STORAGE_ASK_HINT, nudged.takeStorageHint());
        assertNull("allowed to call ask after receiving hint", nudged.claimPreSearchAsk(false));
        assertNull("subsequent search runs without second hint", nudged.takeStorageHint());
        assertNull("second shopping ask allowed", nudged.claimPreSearchAsk(false));
        assertNull("third shopping ask allowed", nudged.claimPreSearchAsk(false));
        assertNotNull("fourth shopping ask blocked", nudged.claimPreSearchAsk(false));

        // User adds storage in a note before first search -> no ask needed.
        SearchWatch noted = new SearchWatch("What is the price of Pixel 9 on Shop A?", T0);
        noted.userSaid("256 GB");
        assertNull(noted.takeStorageHint());

        // Shop-choice follow-up ("Check Shop A in the browser") never re-asks storage.
        SearchWatch followUp = new SearchWatch("What is the price of Pixel 9 on Shop A?", T0, true);
        assertNull(followUp.takeStorageHint());
    }

    @Test
    public void wiredIntoPromptsToolsMcpAndOpenCodePlugin() throws Exception {
        for (String path : new String[]{"linux/system-prompt.md", "linux/lite-prompt.md"}) {
            String p = TestFiles.read(path);
            assertTrue(path, p.contains("price look-ups as well as buying"));
            assertTrue(path, p.contains("phone, tablet or laptop whose storage was not named"));
            assertTrue(path, p.contains("say which size each price is for"));
        }
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("takeStorageHint("));
        assertTrue(tools.contains("price look-up or buying a phone, tablet or laptop"));

        String browserTools = TestFiles.read("src/main/java/app/maya/BrowserTools.java");
        assertTrue(browserTools.contains("takeStorageHint("));

        String mcp = TestFiles.read("src/main/java/app/maya/McpServer.java");
        assertTrue(mcp.contains("\"storage\".equals(query)") && mcp.contains("takeStorageHint(chat)"));

        String js = TestFiles.read("linux/maya-opencode-notes.js");
        assertTrue(js.contains("shouldCheckStorage") && js.contains("checkStorageBeforeSearch")
                && js.contains("+ \"storage\""));
    }

    @Test
    public void bareUsualStorageCountsInRequestAndAnswerWhileModelNumbersDoNot() {
        for (String q : new String[]{
                "What is the price of Pixel 9 256 on Shop A?",
                "What is the price of iPad 10 64 on Shop A?",
                "Find the cheapest iPhone 16 128 on Shop A and Shop B",
                "Compare prices of MacBook Air M3 512 on Shop A and Shop B",
                "How much is MacBook Air M3 1 TB on Shop A?",
                "What is the price of OnePlus 13 12/256 on Shop A?"
        }) {
            assertFalse("bare or explicit storage in request skips ask: " + q, SearchWatch.needsStorageAsk(q));
        }

        for (String q : new String[]{
                "What is the price of iPad 10 on Shop A?",
                "What is the price of Pixel 9 on Shop A?",
                "What is the price of V2 512x phone on Shop A?",
                "What is the price of Moto G64 on Shop A?",
                "What is the price of ThinkPad V2-512 laptop on Shop A?"
        }) {
            assertTrue("model number or non-separate token still asks storage: " + q, SearchWatch.needsStorageAsk(q));
        }

        for (String answer : new String[]{"256", "64", "128", "512", "1 TB", "12/256"}) {
            SearchWatch w = new SearchWatch("What is the price of Pixel 9 on Shop A?", T0);
            w.userSaid(answer);
            assertNull("bare/usual storage answer clears storage ask: " + answer, w.takeStorageHint());
        }
        SearchWatch nonSizeAnswer = new SearchWatch("What is the price of Pixel 9 on Shop A?", T0);
        nonSizeAnswer.userSaid("V2 512x");
        assertEquals(SearchWatch.STORAGE_ASK_HINT, nonSizeAnswer.takeStorageHint());
    }
}
