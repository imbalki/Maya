package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Finding a person searches the saved contacts first, not Contacts or a chat app. Several matches: ask. */
public class ContactsSearchTest {

    @Test
    public void theToolSearchesSavedContactsAndNeverOpensAnApp() throws Exception {
        String phone = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        assertTrue(phone.contains("static final String") && phone.contains("SEARCH = \"contacts_search\""));
        int list = phone.indexOf("static void list(");
        String spec = phone.substring(list, phone.indexOf("\n    }", list));
        assertTrue(spec.contains("contacts_search") || spec.contains("SEARCH"));
        assertTrue(spec.contains("saved contacts") || spec.contains("never") && spec.contains("Contacts"));
        String tools = TestFiles.read("src/main/java/app/maya/PhoneTools.java");
        assertTrue(tools.contains("DirectPhone.SEARCH"));
        assertTrue(tools.contains("contacts_search") || tools.contains("DirectPhone.SEARCH"));
    }

    @Test
    public void thePromptSearchesSavedContactsFirstAndAsksWhenSeveral() throws Exception {
        String told = McpServer.INSTRUCTIONS;
        assertTrue(told.contains("contacts_search"));
        assertTrue(told.contains("saved contacts"));
        String system = TestFiles.read("linux/system-prompt.md");
        assertTrue(system.contains("contacts_search"));
        assertTrue(system.contains("saved contacts"));
        assertTrue(system.contains("Several matches") || system.contains("several matches"));
        assertTrue(system.contains("unapproved"));
    }

    @Test
    public void lookupNeverHandsANumberOrPhoneBookNameToTheAgent() {
        DirectRules.Found one = DirectRules.find("Anna Example",
                ContactNames.Read.of(java.util.Collections.singletonList(
                        new ContactNames.Person("Anna Example", java.util.Collections.singletonList("+15550101234")))),
                null, ContactNames.PLUS_ONLY, null);
        String s = DirectRules.lookup(one);
        assertFalse(s.contains("+15550101234"));
        assertFalse(s.contains("Anna Example"));
        assertTrue(s.contains("one saved contact") || s.contains("send_text"));

        DirectRules.Found several = DirectRules.find("Anna",
                ContactNames.Read.of(java.util.Arrays.asList(
                        new ContactNames.Person("Anna Example", java.util.Collections.singletonList("+15550101234")),
                        new ContactNames.Person("Anna Other", java.util.Collections.singletonList("+15550105678")))),
                null, ContactNames.PLUS_ONLY, null);
        String many = DirectRules.lookup(several);
        assertTrue(many.contains("several") && many.toLowerCase().contains("ask"));
        assertFalse(many.contains("+1555"));
        assertFalse(many.contains("Anna"));
    }

    @Test
    public void unsavedNumberSaysNotInContactsAndPageScrapedNameAsks() {
        ContactNames.Read book = ContactNames.Read.of(java.util.Arrays.asList(
                new ContactNames.Person("Anna Example", java.util.Arrays.asList("+15550101234", "+15550109999")),
                new ContactNames.Person("Bob Sample", java.util.Collections.singletonList("+15550105678"))));

        // Blocker 1: unsaved owner-typed number must say "not in contacts", never "one saved contact matches"
        String unsaved = DirectRules.search("+15559998888", book, "check +15559998888", ContactNames.PLUS_ONLY, null);
        assertTrue(unsaved.toLowerCase().contains("not in contacts"));
        assertFalse(unsaved.contains("one saved contact"));
        // Also via lookup(find(...))
        DirectRules.Found foundUnsaved = DirectRules.find("+15559998888", book, "check +15559998888", ContactNames.PLUS_ONLY, null);
        assertTrue(DirectRules.lookup(foundUnsaved).toLowerCase().contains("not in contacts"));

        // Blocker 2: name scraped from a web page (not in owner's own words) must refuse and ask
        String scraped = DirectRules.search("Anna Example", book, "find the cheapest shoes on Flipkart", ContactNames.PLUS_ONLY, null);
        assertEquals(DirectRules.NAME_NOT_GIVEN, scraped);
        assertTrue(scraped.toLowerCase().contains("ask"));
        assertFalse(scraped.contains("one saved contact"));
        // Substring inside another word ("banana") does not count as naming "Anna"
        assertEquals(DirectRules.NAME_NOT_GIVEN,
                DirectRules.search("Anna", book, "buy banana bread", ContactNames.PLUS_ONLY, null));

        // Two phone numbers of one saved person count as ONE person when owner named them
        String twoNumsOnePerson = DirectRules.search("Anna Example", book, "message Anna Example.", ContactNames.PLUS_ONLY, null);
        assertEquals(DirectRules.FOUND_ONE, twoNumsOnePerson);

        // Name given in an answer on a card (joined into ownWords via MEMORY.words) works
        DirectRules.Memory mem = new DirectRules.Memory();
        mem.said("c1", "m1", "Bob Sample");
        String fromCard = DirectRules.search("Bob Sample", book, mem.words("c1", "m1", "find him"), ContactNames.PLUS_ONLY, null);
        assertEquals(DirectRules.FOUND_ONE, fromCard);
    }

    @Test
    public void registeredForLiteToolSwitchHelpersLockedAndPrompts() throws Exception {
        String phone = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        int s = phone.indexOf("static String search(");
        assertTrue(s >= 0);
        String searchBody = phone.substring(s, phone.indexOf("\n    }", s));
        assertTrue("refuses over lock screen", searchBody.contains("Triggers.locked("));
        assertTrue("uses MEMORY.words for card answers", searchBody.contains("DirectRules.MEMORY.words("));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int wn = tools.indexOf("WORKER_NO =");
        int hn = tools.indexOf("HELPER_NO =");
        assertTrue(tools.substring(wn, hn).contains("DirectPhone.SEARCH"));
        assertTrue(tools.substring(hn, hn + 600).contains("DirectPhone.SEARCH"));

        String sw = TestFiles.read("src/main/java/app/maya/ToolSwitch.java");
        assertTrue(sw.contains("DirectPhone.SEARCH"));

        String lite = TestFiles.read("src/main/java/app/maya/Lite.java");
        assertTrue(lite.contains("DirectPhone.SEARCH"));

        String litePrompt = TestFiles.read("linux/lite-prompt.md");
        assertTrue(litePrompt.contains("phone_contacts_search"));

        String sysPrompt = TestFiles.read("linux/system-prompt.md");
        assertFalse("find rule must not tell agent to use find for a contact",
                sysPrompt.contains("(an option, a setting, a contact)"));
        assertTrue(sysPrompt.contains("never guess or use a name from a page"));
    }
}
