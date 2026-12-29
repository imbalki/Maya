package app.maya;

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
}
