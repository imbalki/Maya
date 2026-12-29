package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A look-up never presses a Buy / Pay / Order button: the tap is refused to the AI, the owner is not asked,
 * and a real purchase, an unclear request, or "ok, buy it" after a look-up still asks.
 */
public class LookUpPayTest {
    private static String src(String file) throws Exception {
        return TestFiles.read("src/main/java/app/maya/" + file);
    }

    private static int at(String s, String part) {
        int i = s.indexOf(part);
        assertTrue("missing: " + part, i >= 0);
        return i;
    }

    private static String method(String s, String signature) {
        int from = at(s, signature);
        int to = s.indexOf("\n    }", from);
        assertTrue("unclosed method: " + signature, to > from);
        return s.substring(from, to + 1);
    }

    @Test
    public void aLookUpRefusesABuyTapWithoutAsking() {
        String look = "What is the price of a kettle, and what offers are there";
        assertTrue(SearchWatch.isLookUp(look));
        assertFalse(SearchWatch.appAction(look));
        assertEquals(SearchWatch.LOOK_UP_PAY, SearchWatch.payRefusal(look));
        assertEquals("the payment rule still names the button", Guard.Must.PAY, Guard.mustLabel("Buy at 199"));
        assertEquals(SearchWatch.LOOK_UP_PAY, SearchWatch.payRefusal(look));
    }

    @Test
    public void aPurchaseAnUnclearAskAndBuyItAfterALookUpStillAsk() {
        assertNull("a real purchase still asks", SearchWatch.payRefusal("Buy the cheapest kettle"));
        assertNull("order still asks", SearchWatch.payRefusal("Order the cheapest pizza"));
        assertNull("add to a basket still asks", SearchWatch.payRefusal("Find soap and add to cart"));
        assertNull("unclear still asks", SearchWatch.payRefusal("which should I buy"));
        assertNull("a later buy is judged anew", SearchWatch.payRefusal("ok, buy it"));
        assertNull("empty is not a look-up", SearchWatch.payRefusal(""));
        assertNull(SearchWatch.payRefusal(null));
        assertEquals(Guard.Must.PAY, Guard.mustLabel("Buy now"));
        assertEquals(Guard.Must.PAY, Guard.mustLabel("Place order"));
    }

    @Test
    public void aWaitingNoteToBuyAsks() {
        String look = "What is the price of a kettle, and what offers are there";
        assertEquals(SearchWatch.LOOK_UP_PAY, SearchWatch.payRefusal(look));
        assertEquals(look, SearchWatch.withNotes(look, ""));
        assertEquals("ok, buy it", SearchWatch.withNotes("", "ok, buy it"));
        assertNull("a note typed while it works still asks",
                SearchWatch.payRefusal(SearchWatch.withNotes(look, "ok, buy it")));
        assertEquals(SearchWatch.LOOK_UP_PAY, SearchWatch.payRefusal(SearchWatch.withNotes(look, null)));
    }

    @Test
    public void lookUpPhrasesThatMentionBuyAreStillLookUpsAndCorrectionsStillAsk() {
        assertEquals(SearchWatch.LOOK_UP_PAY, SearchWatch.payRefusal("Compare kettle prices"));
        assertEquals(SearchWatch.LOOK_UP_PAY, SearchWatch.payRefusal("where to buy a kettle"));
        assertEquals(SearchWatch.LOOK_UP_PAY, SearchWatch.payRefusal("price to buy a kettle"));
        assertEquals(SearchWatch.LOOK_UP_PAY, SearchWatch.payRefusal("ticket prices from Alpha to Beta"));
        assertNull("not clearly a look-up", SearchWatch.payRefusal("Get the red one"));
        assertNull(SearchWatch.payRefusal("Book that train"));
    }

    @Test
    public void phoneAndBrowserRefuseBeforeTheyAskAndNothingIsPressed() throws Exception {
        String tools = src("Tools.java");
        String guard = method(tools, "boolean byRule, boolean otherRisk, Guard.Must must, String match, Guard.Choice ord) throws InterruptedException {");
        assertTrue("a look-up's Buy tap is refused to the AI", guard.contains("SearchWatch.payRefusal"));
        assertTrue(guard.contains("must == Guard.Must.PAY"));
        int refuse = at(guard, "SearchWatch.payRefusal");
        assertTrue("refused before an old confirm is spent", refuse < at(guard, "Guard.takeApproval"));
        assertTrue("the owner is not asked on a look-up", refuse < at(guard, "ask(summary"));
        assertTrue("the tap does not go ahead", guard.contains("if (no != null) return no"));

        String web = src("BrowserTools.java");
        String approve = method(web, "private String approve(String what, String card, String draft, boolean send, Guard.Must must) throws InterruptedException {");
        assertTrue(approve.contains("SearchWatch.payRefusal"));
        assertTrue(approve.contains("must == Guard.Must.PAY"));
        int webRefuse = at(approve, "SearchWatch.payRefusal");
        assertTrue(webRefuse < at(approve, "Guard.takeApproval"));
        assertTrue(webRefuse < at(approve, "askOnPhone") || webRefuse < at(approve, "askConfirm"));

        String hub = src("ChatHub.java");
        String request = method(hub, "String currentRequest() {");
        assertTrue("judged from the owner's latest words in this request", hub.contains("String currentRequest()"));
        assertTrue(request.contains("lastUserPrompt(s)"));
        assertTrue("waiting notes count as this request", request.contains("s.notes") && request.contains("withNotes"));
        assertTrue(guard.contains("currentRequest()") || tools.contains("currentRequest()"));
        assertTrue(approve.contains("currentRequest()"));
    }

    @Test
    public void unreadableBuyingAsksOnceAndALookUpStillRefuses() throws Exception {
        Guard.clearPaySeen();
        assertTrue(Guard.buyingUnread(null, "com.example.bank", 1_000));
        assertTrue(Guard.buyingUnread(null, "com.phonepe.app", 1_000));
        assertFalse("a game stays as today", Guard.buyingUnread(null, "com.example.game", 1_000));
        assertFalse(Guard.buyingUnread(null, "com.google.android.apps.maps", 1_000));
        assertFalse(Guard.buyingUnread(null, "com.android.chrome", 1_000));
        Guard.notePaySeen("com.shop.app", 5_000);
        assertTrue("a shop that just showed a Buy control asks",
                Guard.buyingUnread(null, "com.shop.app", 5_000 + 1_000));
        assertFalse("a different app is not that shop",
                Guard.buyingUnread(null, "com.other.shop", 5_000 + 1_000));
        assertFalse("older than a minute is not recent",
                Guard.buyingUnread(null, "com.shop.app", 5_000 + Guard.PAY_SEEN_MS + 1));
        Guard.clearPaySeen();
        assertFalse(Guard.buyingUnread(null, "com.shop.app", 6_000));

        String tools = src("Tools.java");
        String g = tools.substring(tools.indexOf("private String guard(AccessibilityNodeInfo element, AccessibilityNodeInfo hit, String windowPkg)"),
                tools.indexOf("\n    private String tapCard"));
        assertTrue(g.contains("buyingUnread"));
        int refuse = at(g, "SearchWatch.payRefusal");
        int ask = at(g, "unreadBuy");
        assertTrue("a look-up refuses instead of a card", refuse < ask);
        assertTrue(g.contains("card_unread_buy"));
        assertFalse("no Always on the unreadable buying card",
                g.substring(ask).contains("card_always") || g.substring(ask).contains("card_while_using"));
        String look = "What is the price of a kettle, and what offers are there";
        assertEquals("look-up taps add no extra buying cards", SearchWatch.LOOK_UP_PAY, SearchWatch.payRefusal(look));
    }

    @Test
    public void instructionsSayNotToOpenOffersThroughABuyButton() throws Exception {
        String line = "never open offers again through a Buy button";
        assertTrue(TestFiles.read("linux/system-prompt.md").contains(line));
        assertTrue(TestFiles.read("linux/lite-prompt.md").contains(line));
        assertTrue(SearchWatch.LOOK_UP_PAY.contains("look-up"));
        assertTrue(SearchWatch.LOOK_UP_PAY.contains("buying buttons"));
        assertTrue(SearchWatch.LOOK_UP_PAY.contains("already read"));
    }
}
