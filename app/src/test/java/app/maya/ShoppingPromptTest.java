package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Shopping and look-up sit in one short prompt section: product first, two shops, read_shop_page, no Buy. */
public class ShoppingPromptTest {

    private static void sameRules(String path) throws Exception {
        String p = TestFiles.read(path);
        assertTrue(path, p.contains("Look-ups and shopping: be fast, do not wander"));
        assertTrue(path, p.contains("Shopping questions: think what kind of product"));
        assertTrue(path, p.contains("phone model and storage"));
        assertTrue(path, p.contains("Colour only if it changes the price or they are buying"));
        assertTrue(path, p.contains("take ONE quick look first"));
        assertTrue(path, p.contains("One question is one choice"));
        assertTrue(path, p.contains("never hide a second choice"));
        assertTrue(path, p.contains("size after men/women"));
        assertTrue(path, p.contains("do not ask for a brand the user did not bring up"));
        assertTrue(path, p.contains("with Kids if the shop has it"));
        assertTrue(path, p.contains("never ask about print, style or colour unless they brought it up"));
        assertTrue(path, p.contains("no more questions about that product at all"));
        assertFalse(path, p.contains("One message, at most three"));
        assertFalse(path, p.contains("combine them in one"));
        assertFalse(path, p.contains("in the same message"));
        assertTrue(path, p.contains("A clear product: start at once"));
        assertTrue(path, p.contains("delivery PIN code"));
        assertFalse(path, p.contains("mix exchange, PIN or cards"));
        assertTrue(path, p.contains("exchange \"up to\"") || p.contains("\"up to\" amount")
                || p.contains("available, up to"));
        assertTrue(path, p.contains("never subtracted") || p.contains("never subtract"));
        assertTrue(path, p.contains("also when they ask about exchange offers"));
        assertTrue(path, p.contains("named the phone and approved the check"));
        assertFalse(path, p.contains("Exchange not asked"));
        assertTrue(path, p.contains("as low as"));
        assertTrue(path, p.contains("shop's own page"));
        assertTrue(path, p.contains("sorted search pages first"));
        assertTrue(path, p.contains("exact asked version"));
        assertTrue(path, p.contains("struck-out"));
        assertTrue(path, p.contains("add-on, or similar product"));
        assertTrue(path, p.contains("another version than asked, say so"));
        assertTrue(path, p.contains("Two different prices for one product: give both with their page"));
        assertTrue(path, p.contains("show_prices"));
        assertTrue(path, p.contains("write only one or two short sentences without repeating the list"));
        assertTrue(path, p.contains("out of stock is not ranked"));
        assertTrue(path, p.contains("do not open more shops only to fill 3"));
        assertTrue(path, p.contains("never make up a link"));
        assertTrue(path, p.contains("say which and why"));
        assertTrue(path, p.contains("at most one other way"));
        assertTrue(path, p.contains("no form"));
        assertTrue(path, p.contains("phone saved in a shop's app"));
        assertTrue(path, p.contains("read_shop_page"));
        assertFalse(path, p.contains("webfetch"));
        assertTrue(path, p.contains("5 page reads"));
        assertFalse(path, p.contains("3 page reads"));
        assertTrue(path, p.contains("both ends"));
        assertTrue(path, p.contains("shops: two"));
        assertFalse(path, p.contains("5 shops"));
        assertFalse(path, p.contains("After about 3 minutes or 2 shops"));
        assertTrue(path, p.contains("first site that answers"));
        assertTrue(path, p.contains("best bank offer"));
        assertTrue(path, p.contains("No EMI") || p.contains("no EMI"));
        assertTrue(path, p.contains("screenshot is taken once"));
        assertTrue(path, p.contains("first shop's result at once"));
        assertTrue(path, p.contains("Add to cart, Apply or Submit"));
        assertTrue(path, p.contains("never open offers again through a Buy button"));
        assertTrue(path, p.contains("In the background"));
        assertTrue(path, p.contains("without apps"));
        assertTrue(path, p.contains("Exchange is available, do you want me to check it?"));
        assertTrue(path, p.contains("Same address as last time?"));
        assertTrue(path, p.contains("delivery or stock at their place"));
        assertTrue(path, p.contains("3 minutes"));
    }

    @Test
    public void systemAndLiteShareTheShoppingRules() throws Exception {
        sameRules("linux/system-prompt.md");
        sameRules("linux/lite-prompt.md");
        String sys = TestFiles.read("linux/system-prompt.md");
        assertTrue(sys.contains("Shopping: ask only the choices that change what they get or pay"));
        assertTrue(sys.contains("real options as above"));
        assertTrue(sys.contains("one choice at a time with its own buttons"));
        assertTrue(sys.contains("at most three short questions"));
        assertFalse(sys.contains("don't ask for a quick look-up"));
        assertTrue(sys.contains(SearchWatch.REMINDER));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("ask tool schema teaches one-choice-per-question rule",
                tools.contains("One question is one choice")
                        && tools.contains("size after men/women")
                        && tools.contains("do not ask for a brand the user did not bring up")
                        && tools.contains("with Kids if the shop has it")
                        && tools.contains("never ask about print, style or colour unless they brought it up")
                        && tools.contains("no more questions about that product at all"));
        assertFalse("ask tool schema dropped old one-message rule", tools.contains("One message, at most three"));
        String browser = TestFiles.read("linux/browser-prompt.md");
        assertTrue(browser.contains("3 minutes"));
        assertFalse(browser.contains("After about 3 minutes or 2 shops"));
        assertFalse(browser.contains("5 shops"));
        assertTrue(browser.contains("Two shops with results is the answer, not a reason to ask"));
        assertTrue(browser.contains("never open offers again through a Buy button"));
    }
}
