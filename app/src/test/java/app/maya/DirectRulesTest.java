package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** A text or a call Maya makes itself: who it goes to, the card, and going out once. All people and numbers are made up. */
public class DirectRulesTest {
    private static final SendRules.Channel SMS = SendRules.Channel.SMS, CALL = SendRules.Channel.CALL;
    private static final String ANNA = "+15550101234", ANNA2 = "+15550105678", BOB = "+15550109999";

    @Rule
    public TemporaryFolder dir = new TemporaryFolder();
    private SendRules.Store rules;
    private DirectRules.Memory memory;
    private Fake phone;

    private static ContactNames.Person person(String name, String... numbers) {
        return new ContactNames.Person(name, Arrays.asList(numbers));
    }

    /** Answers the cards from a list; a card with no answer left is a card nobody expected. */
    private static final class Fake implements DirectRules.Phone {
        List<ContactNames.Person> people = new ArrayList<>(Arrays.asList(person("Anna Example", ANNA), person("Bob Sample", BOB)));
        boolean contacts = true, complete = true, over;
        String chat = "c", mark = "1", words = "text Anna Example: hi", unready;
        DirectRules.Went went = DirectRules.Went.OUT;
        final Deque<DirectRules.Answer> answers = new ArrayDeque<>();
        final List<String> cards = new ArrayList<>(), out = new ArrayList<>();
        long now;

        Fake says(DirectRules.Pick pick) {
            return says(pick, null, CardAnswer.Origin.TAP);
        }

        Fake says(DirectRules.Pick pick, String own, CardAnswer.Origin origin) {
            answers.add(new DirectRules.Answer(pick, own, 0, origin));
            return this;
        }

        Fake picks(int i) {
            answers.add(new DirectRules.Answer(DirectRules.Pick.ONE, null, i, CardAnswer.Origin.TAP));
            return this;
        }

        private DirectRules.Answer next(String card) {
            cards.add(card);
            if (answers.isEmpty()) throw new AssertionError("unexpected card: " + card);
            return answers.remove();
        }

        public String chat() { return chat; }
        public String mark() { return mark; }
        public String taskWords() { return words; }
        public String ownWords() { return words; }
        public ContactNames.Read contacts(boolean ask) {
            return !contacts ? null : complete ? ContactNames.Read.of(people) : ContactNames.Read.incomplete(people);
        }
        public ContactNames.NumberNorm numbers() { return ContactNames.PLUS_ONLY; }
        public String region() { return null; }
        public DirectRules.Answer choose(SendRules.Channel ch, List<DirectRules.Target> from) { return next("choose " + from.size()); }
        public String ready(SendRules.Channel ch) { return unready; }
        public DirectRules.Answer card(SendRules.Channel ch, DirectRules.Target t, String text) {
            return next(t.name + "/" + t.number + "/" + text + (t.sure ? "" : "/once"));
        }
        public DirectRules.Answer always(SendRules.Channel ch, DirectRules.Target t) { return next("always " + t.number); }
        public DirectRules.Answer newWords(DirectRules.Target t, String text) { return next("new words"); }
        public boolean over() { return over; }
        public DirectRules.Went go(SendRules.Channel ch, String number, String text) {
            out.add(number + "/" + text);
            return went;
        }
        public long now() { return now; }
    }

    @Before
    public void fresh() throws Exception {
        rules = new SendRules.Store(new File(dir.getRoot(), "rules.tsv"));
        memory = new DirectRules.Memory();
        phone = new Fake();
    }

    private String text(String to, String words) throws Exception {
        return DirectRules.run(phone, rules, memory, SMS, to, words);
    }

    private String call(String to) throws Exception {
        return DirectRules.run(phone, rules, memory, CALL, to, null);
    }

    private DirectRules.Found find(String to, String own) {
        return DirectRules.find(to, ContactNames.Read.of(phone.people), own, ContactNames.PLUS_ONLY, null);
    }

    @Test
    public void oneContactIsFoundByNameAndByNumber() {
        DirectRules.Target t = find("anna example", null).targets.get(0);
        assertEquals(ANNA, t.number);
        assertTrue(t.sure && t.only);
        assertEquals("Bob Sample", find("+1 555 010 9999", null).targets.get(0).name);
    }

    @Test
    public void nobodyIsNotGuessed() throws Exception {
        assertEquals(DirectRules.NOBODY, find("Carl", null).why);
        assertTrue(text("Carl", "hi").contains("Ask the user"));
        assertTrue(phone.cards.isEmpty() && phone.out.isEmpty());
    }

    @Test
    public void aPartOfANameOnlyGoesThisTime() throws Exception {
        rules.put(SMS, ANNA, SendRules.Choice.ALWAYS);
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue(text("Anna", "hi").startsWith("Sent."));
        assertEquals(Collections.singletonList("Anna Example/" + ANNA + "/hi/once"), phone.cards);
    }

    @Test
    public void severalPeopleAndSeveralNumbersAreForTheUserToPick() throws Exception {
        phone.people.add(person("Anna Example", ANNA2));
        assertEquals(2, find("Anna Example", null).targets.size());
        assertFalse("two of one name: nothing may be saved", find("Anna Example", null).targets.get(0).sure);
        phone.picks(1).says(DirectRules.Pick.THIS_TIME);
        text("Anna Example", "hi");
        assertEquals(Collections.singletonList(ANNA2 + "/hi"), phone.out);

        phone.people = new ArrayList<>(Collections.singletonList(person("Dora Test", ANNA, ANNA2)));
        assertEquals(2, find("Dora Test", null).targets.size());
        assertTrue(find("Dora Test", null).targets.get(0).sure);
        assertFalse(find("Dora Test", null).targets.get(0).only);
    }

    @Test
    public void thePersonSavedTwiceWithOneNumberIsOne() {
        phone.people.add(person("Anna Example", "+1 (555) 010-1234"));
        assertEquals(1, find("Anna Example", null).targets.size());
    }

    @Test
    public void closingTheChoiceIsANo() throws Exception {
        phone.people.add(person("Anna Example", ANNA2));
        phone.says(DirectRules.Pick.NO);
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hi"));
        assertEquals(DirectRules.again(SMS), text(ANNA2, "hi"));
        assertTrue(phone.out.isEmpty());
    }

    @Test
    public void aNumberFromNowhereIsRefused() throws Exception {
        assertTrue(text("+15550107777", "hi").contains(DirectRules.NOT_GIVEN));
        phone.words = "text +1 555 010 7778 hi";
        assertTrue("another number than the user gave", text("+15550107777", "hi").contains(DirectRules.NOT_GIVEN));
        phone.words = null; // (the words can't be read)
        assertTrue(text("+15550107777", "hi").contains(DirectRules.NOT_GIVEN));
        assertTrue(phone.cards.isEmpty() && phone.out.isEmpty());
    }

    @Test
    public void aNumberTheUserGaveIsAskedWithoutAlways() throws Exception {
        phone.words = "text +1 555 010 7777: hi";
        phone.contacts = false;
        phone.says(DirectRules.Pick.THIS_TIME);
        text("+15550107777", "hi");
        assertEquals(Collections.singletonList("null/+1 555 010 7777/hi/once"), phone.cards);
        assertEquals(Collections.singletonList("+15550107777/hi"), phone.out);
    }

    @Test
    public void aNumberTypedAsAnAnswerCounts() throws Exception {
        memory.said("c", "1", "+1 555 010 7777", 0);
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue(text("+15550107777", "hi").startsWith("Sent."));
    }

    @Test
    public void contactsThatCannotBeReadSendNothing() throws Exception {
        phone.contacts = false;
        assertTrue(text("Anna Example", "hi").contains(DirectRules.NO_ACCESS));
        phone.contacts = true;
        phone.complete = false;
        assertTrue(text("Anna Example", "hi").contains(DirectRules.UNREAD));
        assertTrue(phone.cards.isEmpty() && phone.out.isEmpty());
    }

    @Test
    public void changedWordsNeedTheirOwnApproval() throws Exception {
        phone.says(DirectRules.Pick.CHANGE).says(DirectRules.Pick.WORDS, "hello there", CardAnswer.Origin.TYPED)
                .says(DirectRules.Pick.THIS_TIME);
        text("Anna Example", "hi");
        assertEquals(Arrays.asList("Anna Example/" + ANNA + "/hi", "new words", "Anna Example/" + ANNA + "/hello there"), phone.cards);
        assertEquals(Collections.singletonList(ANNA + "/hello there"), phone.out);
    }

    @Test
    public void changedWordsNotApprovedAreNotSent() throws Exception {
        phone.says(DirectRules.Pick.CHANGE).says(DirectRules.Pick.WORDS, "hello there", CardAnswer.Origin.TYPED)
                .says(DirectRules.Pick.NO);
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hi"));
        assertTrue(phone.out.isEmpty());
    }

    @Test
    public void anApprovalSendsOnce() throws Exception {
        assertTrue(memory.claim("c", "1", SMS, 0, ANNA, "hi"));
        assertFalse("a double tap", memory.claim("c", "1", SMS, 0, ANNA, "hi"));
        assertTrue("other words are another approval", memory.claim("c", "1", SMS, 0, ANNA, "hello"));
    }

    @Test
    public void twoCallsAtOnceSendOnce() throws Exception {
        phone.says(DirectRules.Pick.THIS_TIME);
        final List<String> said = Collections.synchronizedList(new ArrayList<>());
        Runnable one = () -> {
            try {
                said.add(text("Anna Example", "hi"));
            } catch (Exception | AssertionError e) {
                said.add(String.valueOf(e));
            }
        };
        Thread a = new Thread(one), b = new Thread(one);
        a.start();
        b.start();
        a.join(5000);
        b.join(5000);
        assertEquals(1, phone.out.size());
        assertTrue(said.toString(), said.contains(DirectRules.ALREADY));
    }

    @Test
    public void whatFailedOrIsUnsureIsNotRepeated() throws Exception {
        for (DirectRules.Went w : new DirectRules.Went[]{DirectRules.Went.FAILED, DirectRules.Went.UNSURE}) {
            fresh();
            phone.went = w;
            phone.says(DirectRules.Pick.THIS_TIME);
            assertFalse(text("Anna Example", "hi").startsWith("Sent"));
            assertEquals(DirectRules.ALREADY, text("Anna Example", "hi"));
            assertEquals(1, phone.out.size());
        }
        assertEquals(DirectRules.Went.OUT, DirectRules.parts(2, 2, 0));
        assertEquals(DirectRules.Went.FAILED, DirectRules.parts(2, 0, 2));
        assertEquals("one part went", DirectRules.Went.UNSURE, DirectRules.parts(2, 1, 1));
        assertEquals("no word yet", DirectRules.Went.UNSURE, DirectRules.parts(2, 0, 1));
        assertEquals("no word yet", DirectRules.Went.UNSURE, DirectRules.parts(1, 0, 0));
    }

    @Test
    public void afterANoASecondTryShowsNoCard() throws Exception {
        phone.says(DirectRules.Pick.NO);
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hi"));
        assertEquals(DirectRules.again(SMS), text("Anna Example", "hello"));
        assertEquals(DirectRules.again(SMS), text(ANNA, "hello"));
        assertEquals("only the first card", 1, phone.cards.size());
        // the Messages app's Send, by the title on its screen, or with no title at all
        assertTrue(memory.refused("c", "1", SMS, 0, "Anna Example"));
        assertTrue(memory.refused("c", "1", SMS, 0, "+1 555 010 1234"));
        assertTrue(memory.refused("c", "1", SMS, 0, null, null));
        assertFalse(memory.refused("c", "1", SMS, 0, "Bob Sample"));
        assertFalse("a call is another question", memory.refused("c", "1", CALL, 0, "Anna Example"));
        assertFalse("another chat", memory.refused("d", "1", SMS, 0, "Anna Example"));
    }

    @Test
    public void aNoToSomeoneUnknownCoversEveryone() {
        memory.no("c", "1", SMS, 0, null, null);
        assertTrue(memory.refused("c", "1", SMS, 0, "Anna Example"));
        assertFalse(memory.refused("c", "1", CALL, 0, "Anna Example"));
    }

    @Test
    public void newWordsOfTheUserOpenItAgain() throws Exception {
        phone.says(DirectRules.Pick.NO);
        text("Anna Example", "hi");
        assertTrue("which words were last isn't known now", memory.refused("c", null, SMS, 0, "Anna Example"));
        phone.mark = "2";
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue(text("Anna Example", "hi").startsWith("Sent."));
    }

    @Test
    public void neverRefusesWithoutACard() throws Exception {
        phone.says(DirectRules.Pick.NEVER);
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hi"));
        memory = new DirectRules.Memory();
        assertTrue(text("Anna Example", "hi").contains("said never to text"));
        assertTrue(text(ANNA, "hi").contains("said never to text"));
        assertEquals(1, phone.cards.size());
        assertTrue(phone.out.isEmpty());
        assertNull(rules.get(CALL, "Anna Example"));
    }

    @Test
    public void alwaysTakesTwoTapsAndIsForThatNumberOnly() throws Exception {
        phone.people = new ArrayList<>(Collections.singletonList(person("Dora Test", ANNA, ANNA2)));
        phone.picks(0).says(DirectRules.Pick.ALWAYS).says(DirectRules.Pick.ALWAYS);
        assertTrue(text("Dora Test", "hi").startsWith("Sent."));
        assertTrue("no card for that number", text(ANNA, "two").startsWith("Sent."));
        assertEquals(3, phone.cards.size());
        phone.says(DirectRules.Pick.NO);
        assertEquals("the other number asks", DirectRules.no(SMS), text(ANNA2, "three"));
        assertEquals(2, phone.out.size());
    }

    @Test
    public void aSpokenAlwaysSavesAndSendsNothing() throws Exception {
        phone.says(DirectRules.Pick.ALWAYS, null, CardAnswer.Origin.SPOKEN);
        assertTrue(text("Anna Example", "hi").startsWith("Not sent:"));
        phone.says(DirectRules.Pick.ALWAYS).says(DirectRules.Pick.ALWAYS, null, CardAnswer.Origin.SPOKEN);
        assertTrue(text("Anna Example", "hi").startsWith("Not sent:"));
        assertTrue(rules.all().isEmpty() && phone.out.isEmpty());
    }

    @Test
    public void anAlwaysSavedForTheNameCountsOnlyWithOneNumber() throws Exception {
        rules.put(SMS, "Anna Example", SendRules.Choice.ALWAYS);
        assertTrue(text("Anna Example", "hi").startsWith("Sent."));
        phone.people = new ArrayList<>(Collections.singletonList(person("Anna Example", ANNA, ANNA2)));
        phone.picks(1).says(DirectRules.Pick.NO);
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hello"));
    }

    @Test
    public void aCallOnlyWhenTheTaskAsksForOne() throws Exception {
        assertEquals(SendRules.NOT_A_CALL, call("Anna Example"));
        rules.put(CALL, "Anna Example", SendRules.Choice.ALWAYS);
        assertEquals(SendRules.NOT_A_CALL, call("Anna Example"));
        assertTrue(phone.out.isEmpty());
        phone.words = "call Bob Sample";
        phone.says(DirectRules.Pick.NO);
        assertEquals("an Always doesn't count for a call to someone else", DirectRules.no(CALL), call("Anna Example"));
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue(call("Bob Sample").startsWith("The phone was asked"));
        assertEquals(Collections.singletonList(BOB + "/null"), phone.out);
    }

    @Test
    public void ownWordsOnTheCardGoBackAndAreNoRefusal() throws Exception {
        phone.says(DirectRules.Pick.WORDS, "make it shorter", CardAnswer.Origin.TYPED).says(DirectRules.Pick.THIS_TIME);
        assertTrue(text("Anna Example", "hi there").contains("make it shorter"));
        assertTrue(text("Anna Example", "hi").startsWith("Sent."));
    }

    @Test
    public void withoutPermissionNothingGoesAndNothingIsAskedTwice() throws Exception {
        phone.unready = "no permission";
        assertTrue(text("Anna Example", "hi").startsWith("Not sent:"));
        phone.unready = null;
        assertEquals(DirectRules.again(SMS), text("Anna Example", "hi"));
        assertTrue(phone.cards.isEmpty() && phone.out.isEmpty());
    }

    @Test
    public void aStoppedTaskSendsNothingAfterTheCard() throws Exception {
        rules.put(SMS, ANNA, SendRules.Choice.ALWAYS);
        phone.over = true;
        assertTrue(text("Anna Example", "hi").startsWith("Not sent:"));
        assertTrue(phone.out.isEmpty());
    }

    @Test
    public void outsideMayaANoFadesInTime() {
        memory.no(null, null, SMS, 0, "Anna Example");
        assertTrue(memory.refused(null, null, SMS, 1000, "Anna Example"));
        assertFalse(memory.refused(null, null, SMS, DirectRules.OUTSIDE_MS + 1, "Anna Example"));
    }

    @Test
    public void nothingToldToTheAgentHoldsTheNumberOrTheFullName() throws Exception {
        phone.says(DirectRules.Pick.THIS_TIME);
        List<String> told = new ArrayList<>(Arrays.asList(text("Anna", "secret words"), text("Anna", "secret words")));
        phone.says(DirectRules.Pick.NO);
        told.add(text("Bob", "secret words"));
        told.add(text("Bob", "secret words"));
        for (String t : told) assertFalse(t, t.contains("555") || t.contains("Example") || t.contains("Sample") || t.contains("secret"));
        assertEquals("Anna Example", DirectRules.noted(MayaCards.Action.MESSAGE, "Anna Example \u00b7 +1 555 010 1234"));
        assertEquals("This time", DirectRules.noted(MayaCards.Action.CALL, "This time"));
    }

    @Test
    public void theToolsAreWhereTheyShouldBe() throws Exception {
        for (String t : new String[]{DirectPhone.TEXT, DirectPhone.CALL}) {
            assertTrue(PhoneTools.NAMES.contains(t));
            assertTrue(McpServer.INSTRUCTIONS.contains(t));
        }
        String rulesOff = NamelessSpotTest.read("src/main/java/app/maya/PhoneTools.java");
        rulesOff = rulesOff.substring(rulesOff.indexOf("NOT_IN_RULES ="), rulesOff.indexOf("private final MayaService"));
        assertTrue("not in a notification rule's run", rulesOff.contains("DirectPhone.TEXT, DirectPhone.CALL"));
        String tools = NamelessSpotTest.read("src/main/java/app/maya/Tools.java");
        for (String list : new String[]{"WORKER_NO =", "HELPER_NO ="}) {
            String l = tools.substring(tools.indexOf(list));
            assertTrue(list, l.substring(0, l.indexOf("));")).contains("DirectPhone.TEXT, DirectPhone.CALL"));
        }
        assertTrue("the Messages app's Send too", tools.contains("if (DirectPhone.refused(svc, ch, who, resolved)) return DirectRules.again(ch);"));
        assertFalse(NamelessSpotTest.read("src/main/java/app/maya/DirectPhone.java").contains("Log."));
    }
}
