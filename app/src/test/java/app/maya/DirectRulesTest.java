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
        boolean contacts = true, complete = true, over, locked, paused, has = true;
        String chat = "c", mark = "1", words = "text Anna Example: hi", unready;
        DirectRules.Went went = DirectRules.Went.OUT;
        final Deque<DirectRules.Answer> answers = new ArrayDeque<>();
        final List<String> cards = new ArrayList<>(), out = new ArrayList<>(), notes = new ArrayList<>(),
                neverNotes = new ArrayList<>();
        /** What happens between the OK and the send. */
        Runnable meanwhile = () -> { };

        Fake says(DirectRules.Pick pick) {
            return says(pick, null);
        }

        Fake says(DirectRules.Pick pick, String own) {
            answers.add(new DirectRules.Answer(pick, own, 0));
            return this;
        }

        Fake picks(int i) {
            answers.add(new DirectRules.Answer(DirectRules.Pick.ONE, null, i));
            return this;
        }

        Runnable onCard = () -> { };

        private DirectRules.Answer next(String card) {
            cards.add(card);
            onCard.run();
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
        ContactNames.NumberNorm norm = ContactNames.PLUS_ONLY;
        public ContactNames.NumberNorm numbers() { return norm; }
        public String region() { return null; }
        public DirectRules.Answer choose(SendRules.Channel ch, List<DirectRules.Target> from) { return next("choose " + from.size()); }
        public String ready(SendRules.Channel ch) { return unready; }
        public DirectRules.Answer card(SendRules.Channel ch, DirectRules.Target t, String text, DirectRules.Went earlier) {
            return next(t.name + "/" + t.number + "/" + text + (earlier == null ? "" : "/" + earlier));
        }
        public DirectRules.Answer newWords(DirectRules.Target t, String text) { return next("new words"); }
        public boolean over() { return over; }
        public boolean locked() { return locked; }
        public boolean paused() { return paused; }
        public boolean has(DirectRules.Target t) { return has; }
        public DirectRules.Went go(SendRules.Channel ch, String number, String text, java.util.function.BooleanSupplier still) {
            meanwhile.run();
            if (!still.getAsBoolean()) return DirectRules.Went.CHANGED;
            out.add(number + "/" + text);
            return went;
        }
        public void notedAlways(SendRules.Channel ch, DirectRules.Target t, String text) {
            notes.add(DirectRules.alwaysNote(ch, DirectRules.alwaysWho(t), text));
        }
        public void notedNever(SendRules.Channel ch, DirectRules.Target t) {
            neverNotes.add(DirectRules.neverNote(ch, DirectRules.alwaysWho(t)));
        }
    }

    @Before
    public void fresh() throws Exception {
        rules = new SendRules.Store(new File(dir.newFolder(), "rules.tsv"));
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
        assertEquals("Bob Sample", find("+1 555 010 9999", null).targets.get(0).name);
    }

    @Test
    public void nobodyIsNotGuessed() throws Exception {
        assertEquals(DirectRules.NOBODY, find("Carl", null).why);
        assertTrue(text("Carl", "hi").contains("Ask the user"));
        assertTrue(phone.cards.isEmpty() && phone.out.isEmpty());
    }

    @Test
    public void lookupOneIsFoundSeveralAskAndNobodyIsNotGuessed() {
        assertTrue(DirectRules.lookup(find("Anna Example", null)).contains("one saved contact"));
        phone.people.add(person("Anna Other", ANNA2));
        String several = DirectRules.lookup(find("Anna", null));
        assertTrue(several.contains("several") && several.toLowerCase().contains("ask"));
        assertEquals(DirectRules.NOBODY, DirectRules.lookup(find("Carl", null)));
        assertFalse(several.contains(ANNA) || several.contains("Anna Other"));
    }

    @Test
    public void severalPeopleAndSeveralNumbersAreForTheUserToPick() throws Exception {
        phone.people.add(person("Anna Example", ANNA2));
        assertEquals(2, find("Anna Example", null).targets.size());
        phone.picks(1).says(DirectRules.Pick.THIS_TIME);
        text("Anna Example", "hi");
        assertEquals(Collections.singletonList(ANNA2 + "/hi"), phone.out);

        phone.people = new ArrayList<>(Collections.singletonList(person("Dora Test", ANNA, ANNA2)));
        assertEquals(2, find("Dora Test", null).targets.size());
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
    public void aNumberTheUserGaveIsAsked() throws Exception {
        phone.words = "text +1 555 010 7777: hi";
        phone.contacts = false;
        phone.says(DirectRules.Pick.THIS_TIME);
        text("+15550107777", "hi");
        assertEquals(Collections.singletonList("null/+15550107777/hi"), phone.cards);
        assertEquals(Collections.singletonList("+15550107777/hi"), phone.out);
    }

    @Test
    public void aNumberTypedAsAnAnswerCounts() throws Exception {
        memory.said("c", "1", "+1 555 010 7777");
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
    public void oneNumberFromTheContactsToTheSend() throws Exception {
        phone.people = new ArrayList<>(Arrays.asList(person("Dora Test", "(555) 010-1234", ANNA), person("Eva Short", "555 010 5678")));
        phone.norm = (raw, region) -> raw.startsWith("+") ? ContactNames.plusE164(raw) : ContactNames.plusE164("+1" + raw);
        phone.says(DirectRules.Pick.THIS_TIME).says(DirectRules.Pick.NO);
        assertTrue(text("Dora Test", "hi").startsWith("Sent."));
        assertEquals("Dora Test/" + ANNA + "/hi", phone.cards.get(0));
        assertEquals(Collections.singletonList(ANNA + "/hi"), phone.out);
        text("Eva Short", "hi");
        assertEquals("the no is for the number, however written", DirectRules.again(SMS), text("555-010-5678", "hi"));
    }

    @Test
    public void aNumberWrittenVeryDifferentlyIsTheSame() throws Exception {
        String written = "0555 15 010-123", number = "+99955550123";
        phone.norm = (raw, region) -> raw.equals(written) ? number : ContactNames.plusE164(raw);
        assertTrue(DirectRules.same(number, written, phone.norm, null));
        assertFalse(DirectRules.same(number, "+99955550124", phone.norm, null));
        phone.people.add(person("Dora Test", written));
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue(text(number, "hi").startsWith("Sent."));
        assertEquals("Dora Test/" + number + "/hi", phone.cards.get(0));
    }

    @Test
    public void anUnclearCountryIsAskedAbout() throws Exception {
        phone.people.add(person("Dora Test", "(555) 010-1234"));
        assertTrue(text("Dora Test", "hi").contains(DirectRules.NO_CODE));
        phone.words = "text 555 010 7777 hi";
        assertTrue(text("555 010 7777", "hi").contains(DirectRules.NO_CODE));
        assertTrue("a country the user didn't give", text("+15550107777", "hi").contains(DirectRules.NOT_GIVEN));
        assertTrue(phone.cards.isEmpty() && phone.out.isEmpty());
    }

    @Test
    public void aPlainNoInsteadOfNewWordsIsANo() throws Exception {
        phone.says(DirectRules.Pick.CHANGE).says(DirectRules.Pick.WORDS, "Stop");
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hi"));
        assertEquals(DirectRules.again(SMS), text("Anna Example", "hi"));
        assertTrue(phone.out.isEmpty());
    }

    @Test
    public void changedWordsNeedTheirOwnApproval() throws Exception {
        phone.says(DirectRules.Pick.CHANGE).says(DirectRules.Pick.WORDS, "hello there")
                .says(DirectRules.Pick.THIS_TIME);
        String told = text("Anna Example", "hi");
        assertTrue(told, told.startsWith("Sent, with words the user changed") && told.contains("Don't quote the text you proposed"));
        assertFalse("the new words stay on the card", told.contains("hello"));
        phone.went = DirectRules.Went.UNSURE;
        phone.says(DirectRules.Pick.THIS_TIME);
        assertFalse("its own words", text("Bob Sample", "hi").contains("changed the words"));
        phone.cards.remove(phone.cards.size() - 1);
        phone.out.remove(phone.out.size() - 1);
        assertEquals(Arrays.asList("Anna Example/" + ANNA + "/hi", "new words", "Anna Example/" + ANNA + "/hello there"), phone.cards);
        assertEquals(Collections.singletonList(ANNA + "/hello there"), phone.out);
    }

    @Test
    public void changedWordsNotApprovedAreNotSent() throws Exception {
        phone.says(DirectRules.Pick.CHANGE).says(DirectRules.Pick.WORDS, "hello there")
                .says(DirectRules.Pick.NO);
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hi"));
        assertTrue(phone.out.isEmpty());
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
        assertTrue(said.toString(), said.toString().contains("already. Wait") || said.toString().contains("unexpected card"));
    }

    @Test
    public void theSameRequestTwiceAtOnceIsOneCard() throws Exception {
        assertTrue(memory.claim("r"));
        assertFalse(memory.claim("r"));
        memory.release("r");
        assertTrue(memory.claim("r"));
    }

    @Test
    public void aRepeatSaysOnItsCardHowTheEarlierOneWent() throws Exception {
        for (DirectRules.Went w : new DirectRules.Went[]{DirectRules.Went.OUT, DirectRules.Went.FAILED, DirectRules.Went.UNSURE}) {
            fresh();
            phone.went = w;
            phone.says(DirectRules.Pick.THIS_TIME).says(DirectRules.Pick.NO);
            assertEquals(w == DirectRules.Went.OUT, text("Anna Example", "hi").startsWith("Sent"));
            phone.mark = "2"; // a new message doesn't make it forgotten
            String second = text(ANNA, "hi");
            assertTrue(phone.cards.get(1).endsWith("/hi/" + w));
            assertEquals(w == DirectRules.Went.OUT, second.contains("it was sent."));
            assertEquals(w == DirectRules.Went.FAILED, second.contains("it was not sent."));
            assertEquals(w == DirectRules.Went.UNSURE, second.contains("can't tell whether it went out"));
            assertEquals(1, phone.out.size());
        }
    }

    @Test
    public void aRequestThatWaitedBehindChangedWordsIsDropped() throws Exception {
        final java.util.concurrent.CountDownLatch shown = new java.util.concurrent.CountDownLatch(1), go = new java.util.concurrent.CountDownLatch(1);
        final List<String> said = Collections.synchronizedList(new ArrayList<>());
        phone.says(DirectRules.Pick.CHANGE).says(DirectRules.Pick.WORDS, "hello there").says(DirectRules.Pick.THIS_TIME);
        phone.onCard = () -> {
            shown.countDown();
            try {
                go.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        };
        Thread a = new Thread(() -> say(said, "Anna Example")), b = new Thread(() -> say(said, ANNA));
        a.start();
        assertTrue(shown.await(5, java.util.concurrent.TimeUnit.SECONDS));
        b.start();
        long until = System.currentTimeMillis() + 5000;
        while (b.getState() != Thread.State.WAITING && System.currentTimeMillis() < until) Thread.sleep(5);
        go.countDown();
        a.join(5000);
        b.join(5000);
        assertEquals(Collections.singletonList(ANNA + "/hello there"), phone.out);
        assertTrue(said.toString(), said.toString().contains("this request was dropped"));
    }

    private void say(List<String> said, String to) {
        try {
            said.add(text(to, "hi"));
        } catch (Exception | AssertionError e) {
            said.add(String.valueOf(e));
        }
    }

    @Test
    public void whatChangedAfterTheOkSendsNothing() throws Exception {
        List<Runnable> changes = Arrays.asList(() -> phone.over = true, () -> phone.locked = true, () -> phone.paused = true,
                () -> phone.has = false, () -> phone.mark = "2", () -> phone.mark = null,
                () -> rules.putNever(SMS, ANNA), () -> rules.putNever(SMS, "Anna Example"));
        for (int i = 0; i < changes.size(); i++) {
            fresh();
            phone.meanwhile = changes.get(i);
            phone.says(DirectRules.Pick.THIS_TIME);
            assertTrue("change " + i, text("Anna Example", "hi").contains("start again"));
            assertTrue("change " + i, phone.out.isEmpty());
        }
    }

    @Test
    public void thePartsMustBeTheApprovedWords() {
        assertTrue(DirectRules.whole(Arrays.asList("one ", "two"), "one two"));
        assertFalse(DirectRules.whole(Arrays.asList("one ", "tw0"), "one two"));
        assertFalse(DirectRules.whole(Collections.<String>emptyList(), ""));
        assertFalse(DirectRules.whole(null, "one"));
        assertTrue(DirectRules.went(SMS, DirectRules.Went.ALTERED).startsWith("Not sent:"));
        assertEquals(DirectRules.Went.OUT, DirectRules.parts(2, 2, 0, 0));
        assertEquals(DirectRules.Went.FAILED, DirectRules.parts(2, 0, 2, 0));
        assertEquals("one part went", DirectRules.Went.UNSURE, DirectRules.parts(2, 1, 1, 0));
        assertEquals("no word yet", DirectRules.Went.UNSURE, DirectRules.parts(2, 0, 1, 0));
        assertEquals(DirectRules.Went.NOT_TAKEN, DirectRules.parts(2, 0, 0, 2));
        assertEquals(DirectRules.Went.NOT_TAKEN, DirectRules.parts(2, 0, 1, 1));
        assertEquals("one part went", DirectRules.Went.UNSURE, DirectRules.parts(2, 1, 0, 1));
    }

    @Test
    public void afterANoASecondTryShowsNoCard() throws Exception {
        phone.says(DirectRules.Pick.NO);
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hi"));
        assertEquals(DirectRules.again(SMS), text("Anna Example", "hello"));
        assertEquals(DirectRules.again(SMS), text(ANNA, "hello"));
        assertEquals("only the first card", 1, phone.cards.size());
        assertFalse("another chat", memory.refused("d", "1", ANNA));
        memory.said("c", "1", "an answer to some other question");
        assertTrue(memory.refused("c", "1", ANNA));
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue("someone else may still be asked about", text("Bob Sample", "hi").startsWith("Sent."));
    }

    @Test
    public void ownWordsThatMeanNoAreANo() throws Exception {
        phone.says(DirectRules.Pick.WORDS, "no, don't send it");
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hi"));
        assertEquals(DirectRules.again(SMS), text("Anna Example", "hi"));
    }

    @Test
    public void newWordsOfTheUserOpenItAgain() throws Exception {
        phone.says(DirectRules.Pick.NO);
        text("Anna Example", "hi");
        assertTrue("which words were last isn't known now", memory.refused("c", null, ANNA));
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
        assertFalse(rules.never(CALL, "Anna Example"));
    }

    @Test
    public void aCallOnlyWhenTheTaskAsksForOne() throws Exception {
        assertEquals(SendRules.NOT_A_CALL, call("Anna Example"));
        phone.words = null;
        assertEquals("not read in time", SendRules.NOT_A_CALL, call("Anna Example"));
        phone.words = "don't call Anna Example";
        assertEquals(SendRules.NOT_A_CALL, call("Anna Example"));
        rules.putAlways(SMS, "Anna Example", ANNA);
        assertEquals(SendRules.NOT_A_CALL, call("Anna Example"));
        rules.remove(SMS, rules.all().get(0).key);
        assertTrue(phone.out.isEmpty());
        phone.words = "call Bob Sample";
        phone.says(DirectRules.Pick.NO);
        assertEquals(DirectRules.no(CALL), call("Anna Example"));
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue(call("Bob Sample").startsWith("The phone was asked"));
        assertEquals(Collections.singletonList(BOB + "/null"), phone.out);
    }

    @Test
    public void ownWordsOnTheCardGoBackAndAreNoRefusal() throws Exception {
        phone.says(DirectRules.Pick.WORDS, "make it shorter").says(DirectRules.Pick.THIS_TIME);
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
    public void aStoppedTaskSendsNothing() throws Exception {
        phone.over = true;
        assertTrue(text("Anna Example", "hi").startsWith("Not sent:"));
        assertTrue(phone.out.isEmpty());
    }

    @Test
    public void sessionsWithoutAChatShareNothing() throws Exception {
        phone.chat = phone.mark = null;
        phone.says(DirectRules.Pick.NO).says(DirectRules.Pick.THIS_TIME).says(DirectRules.Pick.NO);
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hi"));
        assertTrue(text("Anna Example", "hi").startsWith("Sent."));
        text("Anna Example", "hi");
        assertEquals("Anna Example/" + ANNA + "/hi", phone.cards.get(2));
    }

    @Test
    public void nothingToldToTheAgentHoldsTheNumberOrTheFullName() throws Exception {
        phone.says(DirectRules.Pick.THIS_TIME).says(DirectRules.Pick.THIS_TIME);
        List<String> told = new ArrayList<>(Arrays.asList(text("Anna", "secret words"), text("Anna", "secret words")));
        phone.says(DirectRules.Pick.NO);
        told.add(text("Bob", "secret words"));
        told.add(text("Bob", "secret words"));
        for (String t : told) assertFalse(t, t.contains("555") || t.contains("Example") || t.contains("Sample") || t.contains("secret"));
        String one = "Anna Example \u00b7 +1 555 010 1234";
        assertEquals("Anna Example", DirectRules.noted(MayaCards.Action.MESSAGE, Collections.singletonList(one), one));
        assertEquals("This time", DirectRules.noted(MayaCards.Action.CALL, Arrays.asList("This time", "Don't"), "This time"));
        assertEquals("\u2026", DirectRules.noted(MayaCards.Action.MESSAGE, Arrays.asList("This time", "Don't"), "secret words"));
        assertEquals("secret words", DirectRules.noted(MayaCards.Action.QUESTION, null, "secret words"));
        phone.mark = "2";
        phone.says(DirectRules.Pick.WORDS, "secret words instead");
        String back = text("Anna Example", "hi");
        assertTrue(back.contains("secret words"));
        assertFalse(DirectRules.logged(back).contains("secret"));
        assertEquals("Sent.", DirectRules.logged("Sent."));
    }

    @Test
    public void theToolsAreWhereTheyShouldBe() throws Exception {
        for (String t : new String[]{DirectPhone.TEXT, DirectPhone.CALL}) {
            assertTrue(PhoneTools.NAMES.contains(t));
            assertTrue(McpServer.INSTRUCTIONS.contains(t));
        }
        String rulesOff = TestFiles.read("src/main/java/app/maya/PhoneTools.java");
        rulesOff = rulesOff.substring(rulesOff.indexOf("NOT_IN_RULES ="), rulesOff.indexOf("private final MayaService"));
        assertTrue("not in a notification rule's run", rulesOff.contains("DirectPhone.TEXT, DirectPhone.CALL"));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        for (String list : new String[]{"WORKER_NO =", "HELPER_NO ="}) {
            String l = tools.substring(tools.indexOf(list));
            assertTrue(list, l.substring(0, l.indexOf("));")).contains("DirectPhone.TEXT, DirectPhone.CALL"));
        }
        assertFalse(TestFiles.read("src/main/java/app/maya/DirectPhone.java").contains("Log."));
    }

    @Test
    public void bothSwitchValuesForAlways() throws Exception {
        assertFalse("shipped: Always for one contact in one app", DirectRules.ASK_EVERY_MESSAGE);
        DirectRules.Target t = new DirectRules.Target("Anna Example", ANNA);
        rules.putAlways(SMS, "Anna Example", ANNA);
        assertFalse("true value: every message asks",
                DirectRules.skipByAlways(true, null, false, SMS, rules, t));
        assertTrue("false value: exact name, number and app skip a new text",
                DirectRules.skipByAlways(false, null, false, SMS, rules, t));
        assertTrue("shipped value uses Always",
                DirectRules.skipByAlways(DirectRules.ASK_EVERY_MESSAGE, null, false, SMS, rules, t));
        assertFalse("Always for texts does not cover a call",
                DirectRules.skipByAlways(false, null, false, CALL, rules, t));
        assertFalse("the same text again still asks",
                DirectRules.skipByAlways(false, DirectRules.Went.OUT, false, SMS, rules, t));
        assertFalse("changed words still ask",
                DirectRules.skipByAlways(false, null, true, SMS, rules, t));
        assertFalse("another number asks",
                DirectRules.skipByAlways(false, null, false, SMS, rules,
                        new DirectRules.Target("Anna Example", ANNA2)));
        assertFalse("the same person in another name asks",
                DirectRules.skipByAlways(false, null, false, SMS, rules,
                        new DirectRules.Target("Ann Example", ANNA)));
        assertFalse("a missing name asks",
                DirectRules.skipByAlways(false, null, false, SMS, rules, new DirectRules.Target(null, ANNA)));
        assertFalse("a missing number asks",
                DirectRules.skipByAlways(false, null, false, SMS, rules, new DirectRules.Target("Anna Example", null)));
        assertFalse("an attachment asks",
                DirectRules.skipByAlways(false, null, false, SMS, rules, t, true));

        DirectRules.Answer tap = new DirectRules.Answer(DirectRules.Pick.ALWAYS, null, 0, true);
        DirectRules.Answer spoken = new DirectRules.Answer(DirectRules.Pick.ALWAYS, null, 0, false);
        assertFalse("default does not store Always", DirectRules.keepAlwaysFromTap(true, tap, t, SMS));
        assertTrue("other value stores Always from a tap", DirectRules.keepAlwaysFromTap(false, tap, t, SMS));
        assertFalse("spoken always is this time", DirectRules.keepAlwaysFromTap(false, spoken, t, SMS));
        assertFalse(DirectRules.keepAlwaysFromTap(false, tap, new DirectRules.Target(null, ANNA), SMS));
        assertFalse("no channel is not stored", DirectRules.keepAlwaysFromTap(false, tap, t, null));

        assertTrue(DirectRules.alwaysStillOn(true, true, rules, t, SMS));
        assertTrue(DirectRules.alwaysStillOn(false, true, rules, t, SMS));
        rules.remove(SMS, "=" + ANNA);
        assertFalse("undo on Saved takes effect at once", DirectRules.alwaysStillOn(false, true, rules, t, SMS));
        assertTrue("a send that showed its card is not cancelled",
                DirectRules.alwaysStillOn(false, false, rules, t, SMS));

        java.nio.file.Files.write(new File(dir.getRoot().listFiles()[0], "rules.tsv").toPath(),
                ("v1\tSMS\tALWAYS\t" + java.net.URLEncoder.encode(SendRules.key(ANNA), "UTF-8")
                        + "\tAnna Example\n").getBytes("UTF-8"));
        SendRules.Store older = new SendRules.Store(new File(dir.getRoot().listFiles()[0], "rules.tsv"));
        assertFalse("an older Always without the exact number asks again",
                DirectRules.skipByAlways(false, null, false, SMS, older, t));
        assertFalse("pay/order/delete/security stay every-time either value",
                Guard.ordinary(Guard.Must.PAY, false, null) || Guard.ordinary(Guard.Must.DELETE, false, null)
                        || Guard.ordinary(Guard.Must.SEND, false, null) || Guard.ordinary(null, true, null)
                        || Guard.ordinary(null, false, "notification access"));
    }

    @Test
    public void alwaysIsNameNumberAndApp() throws Exception {
        DirectRules.Target t = new DirectRules.Target("Anna Example", ANNA);
        DirectRules.Answer tap = new DirectRules.Answer(DirectRules.Pick.ALWAYS, null, 0, true);
        assertFalse("shipped: Always for one contact in one app", DirectRules.ASK_EVERY_MESSAGE);
        assertFalse(DirectRules.offersAlways(true, SMS, t));
        assertTrue("other value: Always is offered when all three can be kept",
                DirectRules.offersAlways(false, SMS, t));
        assertTrue(DirectRules.offersAlways(false, CALL, t));
        assertFalse("This time only when the name is missing",
                DirectRules.offersAlways(false, SMS, new DirectRules.Target(null, ANNA)));
        assertFalse(DirectRules.offersAlways(false, SMS, new DirectRules.Target("Anna Example", null)));
        assertFalse(DirectRules.offersAlways(false, null, t));

        rules.putAlways(SMS, "Anna Example", ANNA);
        assertTrue(rules.always(SMS, "Anna Example", ANNA));
        assertFalse("Always for texts does not cover a call", rules.always(CALL, "Anna Example", ANNA));
        assertTrue(DirectRules.skipByAlways(false, null, false, SMS, rules, t));
        assertFalse(DirectRules.skipByAlways(false, null, false, CALL, rules, t));
        rules.putAlways(CALL, "Anna Example", ANNA);
        assertTrue("Always for a call covers only that call channel",
                DirectRules.skipByAlways(false, null, false, CALL, rules, t));
        assertTrue(DirectRules.skipByAlways(false, null, false, SMS, rules, t));

        String five = "v1\tSMS\tALWAYS\t" + java.net.URLEncoder.encode("=" + ANNA, "UTF-8")
                + "\t" + java.net.URLEncoder.encode("Anna Example", "UTF-8") + "\n";
        java.nio.file.Files.write(new File(dir.getRoot().listFiles()[0], "rules.tsv").toPath(),
                five.getBytes("UTF-8"));
        SendRules.Store appless = new SendRules.Store(new File(dir.getRoot().listFiles()[0], "rules.tsv"));
        assertEquals("an old Always without an app is kept", 1, appless.all().size());
        assertNull(appless.all().get(0).app);
        assertFalse("an old Always without an app asks again",
                DirectRules.skipByAlways(false, null, false, SMS, appless, t));
        assertFalse(appless.always(SMS, "Anna Example", ANNA));
        assertTrue("the owner's tap completes it", DirectRules.keepAlwaysFromTap(false, tap, t, SMS));
        appless.putAlways(SMS, "Anna Example", ANNA);
        assertEquals("completing does not leave two rows", 1, appless.all().size());
        assertEquals(SMS.name(), appless.all().get(0).app);
        assertTrue(appless.always(SMS, "Anna Example", ANNA));
        assertTrue(DirectRules.skipByAlways(false, null, false, SMS, appless, t));
        assertFalse("a group or unnamed send is not Always",
                DirectRules.skipByAlways(false, null, false, SMS, appless, new DirectRules.Target(null, ANNA)));
        assertFalse(DirectRules.skipByAlways(false, null, false, SMS, appless, t, true));

        String phone = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        String card = phone.substring(phone.indexOf("public DirectRules.Answer card("),
                phone.indexOf("static boolean asksNewWords"));
        assertTrue("Always is offered only where the three can be kept", card.contains("offersAlways"));
        String src = TestFiles.read("src/main/java/app/maya/DirectRules.java");
        assertTrue(src.contains("putAlways(ch, t.name, t.number)"));
        assertTrue(src.contains("ASK_EVERY_MESSAGE = false"));
        assertTrue("true value still in the helpers", src.contains("skipByAlways(ASK_EVERY_MESSAGE"));
        String setup = TestFiles.read("src/main/java/app/maya/SetupActivity.java");
        String sheet = setup.substring(setup.indexOf("private void contactRulesSheet"));
        assertFalse("Always on Saved/setup is this channel, not texts and calls together",
                sheet.contains("maya_contact_both"));
    }

    @Test
    public void alwaysDoesNotSkipSendingAndIsNotStored() throws Exception {
        phone.says(DirectRules.Pick.ALWAYS);
        assertTrue(text("Anna Example", "hi").startsWith("Sent."));
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue(text("Anna Example", "hello").startsWith("Sent."));
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue(text(ANNA, "later").startsWith("Sent."));
        phone.words = "call Anna Example";
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue(call("Anna Example").startsWith("The phone was asked"));
        assertEquals("every send and call is asked", 4, phone.cards.size());
        assertEquals(4, phone.out.size());
        assertTrue(new SendRules.Store(new File(dir.getRoot().listFiles()[0], "rules.tsv")).all().isEmpty());

        phone.says(DirectRules.Pick.NO);
        text("Bob Sample", "hi");
        assertEquals("someone else is asked about", 5, phone.cards.size());
    }

    @Test
    public void savedAlwaysSkipsANewTextAndNotesTheChat() throws Exception {
        rules.putAlways(SMS, "Anna Example", ANNA);
        assertTrue(text("Anna Example", "hi").startsWith("Sent."));
        assertEquals("Always skips the card for a new text", 0, phone.cards.size());
        assertEquals(Collections.singletonList(ANNA + "/hi"), phone.out);
        assertEquals(DirectRules.alwaysNote(SMS, "Anna Example", "hi"), phone.notes.get(0));
        assertTrue(phone.notes.get(0).contains("Anna Example") && phone.notes.get(0).contains("Texts")
                && phone.notes.get(0).contains("hi"));

        phone.says(DirectRules.Pick.NO);
        text("Anna Example", "hi");
        assertEquals("the very same text again still asks", 1, phone.cards.size());

        phone.people = new ArrayList<>(Collections.singletonList(person("Anna Example", ANNA2)));
        phone.says(DirectRules.Pick.NO);
        text("Anna Example", "new number");
        assertEquals(2, phone.cards.size());

        phone.people = new ArrayList<>(Collections.singletonList(person("Bob Sample", ANNA)));
        phone.mark = "2";
        phone.says(DirectRules.Pick.NO);
        text("Bob Sample", "the number is someone else's now");
        assertEquals(3, phone.cards.size());

        phone.people = new ArrayList<>(Collections.singletonList(person("Anna Example", ANNA)));
        phone.mark = "3";
        rules.remove(SMS, rules.all().get(0).key);
        phone.says(DirectRules.Pick.NEVER);
        text("Anna Example", "taken back");
        assertEquals(4, phone.cards.size());
        assertFalse(rules.always(SMS, "Anna Example", ANNA));
        assertFalse("true value still asks every time",
                DirectRules.skipByAlways(true, null, false, SMS, rules, new DirectRules.Target("Anna Example", ANNA)));
    }

    @Test
    public void neverOnTheRepeatCardEndsAlways() throws Exception {
        rules.putAlways(SMS, "Anna Example", ANNA);
        assertTrue(text("Anna Example", "hi").startsWith("Sent."));
        assertEquals(0, phone.cards.size());
        phone.says(DirectRules.Pick.NEVER);
        String told = text("Anna Example", "hi");
        assertTrue(told, told.startsWith(DirectRules.no(SMS)));
        assertTrue("the earlier Always send is named", told.contains("it was sent."));
        assertEquals(1, phone.cards.size());
        assertEquals(1, phone.out.size());
        assertFalse(rules.always(SMS, "Anna Example", ANNA));
        assertTrue(rules.never(SMS, ANNA));
        text("Anna Example", "hi");
        assertEquals("Never is remembered: no second card", 1, phone.cards.size());
    }

    @Test
    public void whatTheNetworkDidNotTakeIsSaidAndAskedAgain() throws Exception {
        rules.putAlways(SMS, "Anna Example", ANNA);
        phone.went = DirectRules.Went.NOT_TAKEN;
        String told = text("Anna Example", "hi");
        assertTrue(told, told.startsWith("Not sent: the mobile network didn't take it.") && told.contains("Don't send it again by yourself"));
        assertEquals("a send that did not go is not a chat line", 0, phone.notes.size());
        phone.went = DirectRules.Went.OUT;
        phone.says(DirectRules.Pick.THIS_TIME);
        assertTrue(text("Anna Example", "hi").startsWith("Sent."));
        assertEquals("the same text again shows a card", 1, phone.cards.size());

        assertEquals(DirectRules.Went.OUT, DirectRules.listed(2));
        assertEquals(DirectRules.Went.NOT_TAKEN, DirectRules.listed(5));
        for (Integer unknown : new Integer[]{null, 1, 3, 4, 6}) assertNull(DirectRules.listed(unknown));
    }

    @Test
    public void alwaysSendsTheWordsWithoutACard() throws Exception {
        rules.putAlways(SMS, "Anna Example", ANNA);
        assertTrue(text("Anna Example", "hi").startsWith("Sent."));
        assertEquals(0, phone.cards.size());
        assertEquals(Collections.singletonList(ANNA + "/hi"), phone.out);
        assertEquals(DirectRules.alwaysNote(SMS, "Anna Example", "hi"), phone.notes.get(0));
        assertEquals("Called Anna Example by Calls without a card.",
                DirectRules.alwaysNote(CALL, "Anna Example", null));
        String xml = TestFiles.read("src/main/res/values/strings_maya.xml");
        assertTrue(xml.contains(">Always for this contact here<"));
        assertTrue(xml.contains("Sent to %1$s by %2$s without a card: %3$s"));
        String phoneSrc = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        assertTrue(phoneSrc.contains("notedAlways") && phoneSrc.contains("maya_direct_always_sent"));
        String rulesSrc = TestFiles.read("src/main/java/app/maya/DirectRules.java");
        assertTrue(rulesSrc.contains("usedAlways && w == Went.OUT"));
        assertTrue("Saved row still names the contact and the app",
                TestFiles.read("src/main/java/app/maya/MayaSavedActivity.java")
                        .contains("savedRowLabelRes(item)"));
    }

    @Test
    public void tappingAlwaysSavesRuleAndSendsThatSameTextOnce() throws Exception {
        phone.answers.add(new DirectRules.Answer(DirectRules.Pick.ALWAYS, null, 0, true));
        String first = text("Anna Example", "first tap always");
        assertTrue("first text after tapping Always must go out, got: " + first, first.startsWith("Sent."));
        assertEquals("sent exactly once", Collections.singletonList(ANNA + "/first tap always"), phone.out);
        assertTrue("Always rule saved", rules.always(SMS, "Anna Example", ANNA));
        assertEquals("one card shown for the first text", 1, phone.cards.size());

        // Next distinct text uses the saved Always rule without a card.
        String second = text("Anna Example", "second text via always");
        assertTrue("second text goes out via Always: " + second, second.startsWith("Sent."));
        assertEquals("still only 1 card shown", 1, phone.cards.size());
        assertEquals(2, phone.out.size());
        assertEquals(1, phone.notes.size());
    }

    @Test
    public void contactSetToNeverSaysItCanBeChangedOnSaved() throws Exception {
        phone.says(DirectRules.Pick.NEVER);
        assertEquals(DirectRules.no(SMS), text("Anna Example", "hi"));
        assertEquals(1, phone.neverNotes.size());
        assertEquals("Not sent: Anna Example is set to Never. You can change this on Saved.", phone.neverNotes.get(0));
        assertFalse(phone.neverNotes.get(0).contains("\n"));

        memory = new DirectRules.Memory();
        String blockedText = text("Anna Example", "hi again");
        assertTrue(blockedText.contains("said never to text"));
        assertTrue(blockedText.contains("change that on Saved"));
        assertEquals(2, phone.neverNotes.size());
        assertEquals("Not sent: Anna Example is set to Never. You can change this on Saved.", phone.neverNotes.get(1));

        rules.putNever(CALL, ANNA);
        phone.words = "call Anna Example";
        String blockedCall = call("Anna Example");
        assertTrue(blockedCall.contains("said never to call"));
        assertTrue(blockedCall.contains("change that on Saved"));
        assertEquals("Not called: Anna Example is set to Never. You can change this on Saved.", phone.neverNotes.get(2));
        assertFalse(phone.neverNotes.get(2).contains("\n"));

        String xml = TestFiles.read("src/main/res/values/strings_maya.xml");
        assertTrue(xml.contains("maya_direct_never_text"));
        assertTrue(xml.contains("maya_direct_never_call"));
        assertTrue(xml.contains("You can change this on Saved."));
        String phoneSrc = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        assertTrue(phoneSrc.contains("notedNever") && phoneSrc.contains("maya_direct_never_text")
                && phoneSrc.contains("maya_direct_never_call"));
    }
}
