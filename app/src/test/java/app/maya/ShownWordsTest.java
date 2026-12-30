package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ShownWordsTest {

    static final String START = "I want to know the opening hours of the science museum in Chennai and";
    static final String BEFORE = START + " also how much you take it cost for";
    static final String AFTER = START + " please tell me which date of the week is released crowded";

    @Test
    public void theNextPartialDropsWordsOfTheSamePart() {
        ShownWords w = new ShownWords();
        assertEquals(BEFORE, w.partial(BEFORE));
        assertEquals(START + " also how much you take it cost for please tell me",
                w.partial(START + " please tell me"));
        assertTrue(w.lost());
        assertFalse(ShownWords.isLoss(BEFORE, AFTER));
        assertEquals(AFTER, w.partial(AFTER));
        assertFalse("a later rewrite of the held words is the same rule as isLoss", w.lost());
        assertEquals(AFTER, w.result(AFTER));
        assertEquals("", w.open());
    }

    @Test
    public void theNextPartialIsAnotherPartAltogether() {
        ShownWords w = new ShownWords();
        w.partial("and also how much you take it cost for");
        w.partial("and");
        assertEquals("and also how much you take it cost for and please tell me which day",
                w.partial("and please tell me which day"));
        assertTrue(w.lost());
    }

    @Test
    public void anEmptyOrMuchShorterResultKeepsTheWordsOnce() {
        ShownWords w = new ShownWords();
        w.partial("how much does it cost");
        assertEquals("how much does it cost", w.result(""));
        assertTrue(w.lost());

        ShownWords v = new ShownWords();
        v.partial(BEFORE);
        assertEquals(BEFORE, v.result("I want to know"));
        assertTrue(v.lost());
    }

    @Test
    public void aLateFinalResultBringsTheNewerWordsWithIt() {
        String first = "and also how much does a ticket cost";
        ShownWords w = new ShownWords();
        w.partial(first);
        w.partial("please tell me which day is crowded");
        assertEquals(first + " please tell me which day is crowded", w.finalResult(first));
        assertEquals("", w.open());
        assertTrue(w.lost());

        ShownWords v = new ShownWords(); // the newer text begins with words the dropped part already had
        v.partial(BEFORE);
        v.partial(START + " please tell me");
        assertEquals(BEFORE + " please tell me", v.finalResult(BEFORE));
        assertEquals("", v.open());

        ShownWords plain = new ShownWords();
        plain.partial("turn on the");
        assertEquals("turn on the lights", plain.finalResult("turn on the lights"));
        assertFalse(plain.lost());
    }

    @Test
    public void aGrowingPartialIsNoLoss() {
        ShownWords w = new ShownWords();
        w.partial("I want to");
        w.partial("I want to know the opening");
        assertEquals("I want to know the opening hours", w.result("I want to know the opening hours"));
        assertFalse(w.lost());
    }

    @Test
    public void aRewrittenEndingPunctuationAndDigitsAreNoLoss() {
        ShownWords w = new ShownWords();
        w.partial("please book a table for to night");
        assertEquals("Please book a table for tonight.", w.result("Please book a table for tonight."));
        assertFalse(w.lost());

        ShownWords v = new ShownWords();
        v.partial("two adults and one child");
        assertEquals("2 adults and 1 child", v.result("2 adults and 1 child"));
        assertFalse(v.lost());
    }

    @Test
    public void aShortFirstPartialMayBeReplaced() {
        ShownWords w = new ShownWords();
        w.partial("I");
        assertEquals("eye drops please", w.partial("eye drops please"));
        assertFalse(w.lost());
    }

    @Test
    public void aLateResultTakesTheKeptWordsPlaceWithoutWritingThemTwice() {
        String first = "and also how much does a ticket cost";
        ShownWords w = new ShownWords();
        w.partial(first);
        w.partial("please tell me which day is crowded");
        assertEquals("And also how much does a ticket cost?", w.result("And also how much does a ticket cost?"));
        assertEquals("please tell me which day is crowded", w.open());

        ShownWords v = new ShownWords();
        v.partial(BEFORE);
        v.partial(START + " please tell me");
        String full = BEFORE + " please tell me";
        assertEquals(full, v.result(full));
        assertEquals("", v.open());
    }

    @Test
    public void aShorterFinalThatDropsShownWordsIsALoss() {
        String ten = "I want to know the opening hours of the science museum";
        String six = "I want to know the opening hours";
        assertTrue("10 shown, 6 in the final: the rest were gone", ShownWords.isLoss(ten, six));
        ShownWords w = new ShownWords();
        assertEquals(ten, w.partial(ten));
        assertEquals(ten, w.finalResult(six));
        assertTrue(w.lost());
        assertEquals("", w.open());
    }

    @Test
    public void aGoneEndingAMiddleGapOrOneMeaningfulWordIsALoss() {
        assertTrue(ShownWords.isLoss("meet at the station tomorrow", "meet at the tomorrow"));
        assertTrue(ShownWords.isLoss("please do not cancel", "please cancel"));
        assertTrue(ShownWords.isLoss("book a table for eight people", "book a table for people"));
        assertTrue(ShownWords.isLoss("the science museum in Chennai", "the science museum"));
        ShownWords mid = new ShownWords();
        mid.partial("meet at the station tomorrow");
        assertEquals("meet at the station tomorrow", mid.result("meet at the tomorrow"));
        assertTrue(mid.lost());
    }

    @Test
    public void realCorrectionsAreNotALoss() {
        assertFalse(ShownWords.isLoss("please book a table for seven", "please book a table for eight"));
        assertFalse(ShownWords.isLoss("um please book a table", "please book a table"));
        assertFalse(ShownWords.isLoss("book the table", "book a table"));
        assertFalse(ShownWords.isLoss("please please book a table", "please book a table"));
        assertFalse(ShownWords.isLoss("please book a table for to night", "Please book a table for tonight."));
        assertFalse(ShownWords.isLoss("two adults and one child", "2 adults and 1 child"));
        assertFalse(ShownWords.isLoss("still", "still speaking"));
        assertFalse(ShownWords.isLoss("turn on the lights", "turn on the lights"));
        assertFalse(ShownWords.isLoss("please get ice cream", "please get I scream"));
        assertFalse(ShownWords.isLoss("please book a table for tea", "please book a table forty"));
        assertFalse(ShownWords.isLoss("open the new deli nearby", "open the New Delhi nearby"));
        assertFalse(ShownWords.isLoss("please pick up the kids", "please pickup the kids"));
        assertFalse(ShownWords.isLoss("please get icecream", "please get ice cream"));
        assertFalse(ShownWords.isLoss("book a table for twenty two people", "book a table for 22 people"));
        assertFalse(ShownWords.isLoss("打开客厅的灯", "打开厨房的灯"));
        assertFalse(ShownWords.isLoss(
                "I want to know the opening hours of the science museum in Chennai and also how much a ticket costs",
                "I want to know the opening hours of the science museum in Chennai and also how much a ticket costs"));
        assertFalse(ShownWords.isLoss(
                "meet them outside after the science museum opening hours tonight",
                "see you near after the science museum opening hours tonight"));
        assertFalse(ShownWords.isLoss(
                "meet them outside soon after the science museum opening hours tonight",
                "see you near now after the science museum opening hours tonight"));
        assertFalse(ShownWords.isLoss(
                "I want to book a table for eight people tonight",
                "I want to reserve seats at eight people tonight"));
        assertFalse(ShownWords.isLoss(
                "I want to book a table for eight people tonight soon",
                "I want to reserve seats at seven people tonight soon"));
        assertFalse(ShownWords.isLoss(
                "I want to book a table for eight people tonight",
                "I want to book a table for this Saturday morning"));
        assertFalse(ShownWords.isLoss(
                "I want to book a table for eight people tonight soon",
                "I want to book a table for this Saturday morning instead"));
    }

    @Test
    public void aSegmentMissingFromTheFinalIsTheCallersToJoin() {
        ShownWords w = new ShownWords();
        w.partial("please book a table for eight");
        assertEquals("please book a table for eight", w.result("please book a table for eight"));
        w.partial("on Friday");
        assertEquals("on Friday", w.finalResult("on Friday"));
        assertFalse(w.lost());
        assertEquals("", w.open());
    }

    @Test
    public void twoMissingWordsAreStillALossAndDoNotComeBackByThemselves() {
        String all = "what is the capital of Australia";
        String cut = "what is the capital";
        assertTrue(ShownWords.isLoss(all, cut));
        ShownWords w = new ShownWords();
        assertEquals(all, w.partial(all));
        assertEquals(all, w.partial(cut));
        assertTrue(w.lost());
        assertEquals(all, w.partial(cut));
        assertTrue("Australia is still missing", w.lost());
        assertEquals(all, w.finalResult(cut));
        assertTrue(w.lost());
        assertEquals("", w.open());
    }

    @Test
    public void rewrittenPartialsShowTheRequestOnce() {
        String[][] steps = {
                {"please get ice cream", "please get I scream"},
                {"ice cream is on the list", "I scream is on the list"},
                {"please get ice cream now", "please get I scream now"},
                {"please book a table for tea", "please book a table forty"},
                {"please pick up the kids", "please pickup the kids"},
                {"please get icecream", "please get ice cream"},
                {"meet me at noon", "see me at noon"},
                {"book a table for eight people", "book a seat for eight people"},
                {"please book a table for seven", "please book a table for eight"},
                {"book a table for twenty two people", "book a table for 22 people"},
                {"open the new deli nearby", "open the New Delhi nearby"},
                {"打开客厅的灯", "打开厨房的灯"},
        };
        assertEquals("twelve good requests with corrections", 12, steps.length);
        for (String[] pair : steps) {
            ShownWords w = new ShownWords();
            assertEquals(pair[0], w.partial(pair[0]));
            assertEquals(pair[1], w.finalResult(pair[1]));
            assertFalse("shown twice or held as a loss: " + pair[0] + " → " + pair[1], w.lost());
            assertEquals("", w.open());
        }
    }

    @Test
    public void aWholeFinalWithARewriteShowsTheTextOnce() {
        ShownWords w = new ShownWords();
        w.partial("please get ice cream");
        assertEquals("please get ice cream", w.result("please get ice cream"));
        assertEquals("please get I scream", w.finalResult("please get I scream"));
        assertFalse(w.lost());
        assertEquals("", w.open());
    }

    @Test
    public void droppedWordsThatComeBackAreNoLoss() {
        String all = "please book a table for eight people";
        ShownWords w = new ShownWords();
        assertEquals(all, w.partial(all));
        w.partial("please book a table");
        assertTrue(w.lost());
        assertEquals(all, w.partial(all));
        assertFalse(w.lost());
        assertEquals(all, w.finalResult(all));
        assertFalse(w.lost());
        assertEquals("", w.open());
    }

    @Test
    public void threeAndFourWordRewritesInALongerSentenceAreShownOnce() {
        String[][] steps = {
                {"meet them outside after the science museum opening hours tonight",
                        "see you near after the science museum opening hours tonight"},
                {"meet them outside soon after the science museum opening hours tonight",
                        "see you near now after the science museum opening hours tonight"},
                {"I want to book a table for eight people tonight",
                        "I want to reserve seats at eight people tonight"},
                {"I want to book a table for eight people tonight soon",
                        "I want to reserve seats at seven people tonight soon"},
                {"I want to book a table for eight people tonight",
                        "I want to book a table for this Saturday morning"},
                {"I want to book a table for eight people tonight soon",
                        "I want to book a table for this Saturday morning instead"},
        };
        assertEquals(6, steps.length);
        for (String[] pair : steps) {
            assertTrue(pair[0], pair[0].trim().split("\\s+").length >= 9);
            ShownWords w = new ShownWords();
            assertEquals(pair[0], w.partial(pair[0]));
            assertEquals(pair[1], w.finalResult(pair[1]));
            assertFalse("shown twice or held as a loss: " + pair[0] + " → " + pair[1], w.lost());
            assertEquals("", w.open());
        }
    }

    @Test
    public void aCompletelyNewPartIsKept() {
        String first = "meet them outside after the science museum opening hours tonight";
        String next = "how much does a ticket cost for Friday morning there";
        assertTrue(ShownWords.isLoss(first, next));
        ShownWords w = new ShownWords();
        assertEquals(first, w.partial(first));
        assertEquals(first + " " + next, w.partial(next));
        assertTrue(w.lost());
        assertEquals(first + " " + next, w.finalResult(next));
        assertTrue(w.lost());
    }

    @Test
    public void oneSmallFunctionWordGoneDoesNotHold() {
        assertFalse(ShownWords.isLoss("tea and coffee after dinner tonight", "tea coffee after dinner tonight"));
        assertFalse(ShownWords.isLoss("book a table for eight people tonight", "book a table eight people tonight"));
        assertFalse(ShownWords.isLoss("the lights are on after dinner tonight", "the lights on after dinner tonight"));
        assertFalse(ShownWords.isLoss("I want to know the opening hours tonight", "I want know the opening hours tonight"));
        assertFalse(ShownWords.isLoss("please go home after dinner tonight soon", "please home after dinner tonight soon"));
        assertFalse(ShownWords.isLoss("please turn up the heat after dinner tonight", "please turn the heat after dinner tonight"));
        ShownWords and = new ShownWords();
        and.partial("tea and coffee after dinner tonight");
        assertEquals("tea coffee after dinner tonight", and.finalResult("tea coffee after dinner tonight"));
        assertFalse(and.lost());
        ShownWords to = new ShownWords();
        to.partial("I want to know the opening hours tonight");
        assertEquals("I want know the opening hours tonight", to.finalResult("I want know the opening hours tonight"));
        assertFalse(to.lost());
    }

    @Test
    public void numbersAboveTwelveAsWordsOrDigitsAreNoLoss() {
        assertFalse(ShownWords.isLoss("book a table for twenty five people", "book a table for 25 people"));
        assertFalse(ShownWords.isLoss("book a table for 25 people", "book a table for twenty five people"));
        assertFalse(ShownWords.isLoss("meet at two thousand and twenty six", "meet at 2026"));
        assertFalse(ShownWords.isLoss("one hundred twenty five seats tonight", "125 seats tonight"));
        ShownWords n = new ShownWords();
        n.partial("book a table for twenty five people");
        assertEquals("book a table for 25 people", n.finalResult("book a table for 25 people"));
        assertFalse(n.lost());
        ShownWords year = new ShownWords();
        year.partial("meet at two thousand and twenty six");
        assertEquals("meet at 2026", year.finalResult("meet at 2026"));
        assertFalse(year.lost());
    }

    @Test
    public void orAndTwoLetterNamesAreALossWhenGone() {
        assertTrue(ShownWords.isLoss("tea or coffee", "tea coffee"));
        assertTrue(ShownWords.isLoss("call Al now please", "call now please"));
        assertTrue(ShownWords.isLoss("take vitamin C tablets tonight", "take vitamin tablets tonight"));
        assertTrue(ShownWords.isLoss("use plan B tonight please", "use plan tonight please"));
        assertFalse(ShownWords.isLoss("still", "still speaking"));
        assertTrue("still against nothing is a loss", ShownWords.isLoss("still", ""));
        ShownWords or = new ShownWords();
        or.partial("tea or coffee");
        assertEquals("tea or coffee", or.finalResult("tea coffee"));
        assertTrue(or.lost());
        ShownWords name = new ShownWords();
        name.partial("call Al now please");
        assertEquals("call Al now please", name.finalResult("call now please"));
        assertTrue(name.lost());
    }

    @Test
    public void aNumberAfterAndIsALossUnlessTheAndFollowsAScaleWord() {
        assertTrue(ShownWords.isLoss("buy two and three", "buy two"));
        assertFalse(ShownWords.isLoss("two hundred and five seats", "205 seats"));
        assertFalse(ShownWords.isLoss("two million and five seats", "2000005 seats"));
        assertFalse(ShownWords.isLoss("two billion and one seats", "2000000001 seats"));
        ShownWords n = new ShownWords();
        n.partial("buy two and three");
        assertEquals("buy two and three", n.finalResult("buy two"));
        assertTrue(n.lost());
    }

    @Test
    public void meaningfulHasNoLengthTestAndAndFoldsOnlyAfterAScaleWord() throws Exception {
        String src = TestFiles.read("src/main/java/app/maya/ShownWords.java");
        int from = src.indexOf("private static boolean meaningful(String w) {");
        int to = src.indexOf("\n    private static boolean numberish", from);
        assertTrue(from >= 0 && to > from);
        String meaningful = src.substring(from, to);
        assertFalse(meaningful.contains(">= 3"));
        assertTrue(meaningful.contains("FILLER.contains(w)") && meaningful.contains("SMALL.contains(w)"));
        int foldFrom = src.indexOf("private static List<String> numberFold(List<String> in) {");
        int foldTo = src.indexOf("\n    private static void markLcs", foldFrom);
        assertTrue(foldFrom >= 0 && foldTo > foldFrom);
        String fold = src.substring(foldFrom, foldTo);
        assertTrue(src.contains("\"hundred\"") && src.contains("\"thousand\"") && src.contains("\"lakh\"")
                && src.contains("\"crore\"") && src.contains("\"million\"") && src.contains("\"billion\""));
        int scale = src.indexOf("SCALE = new HashSet");
        assertTrue(src.substring(scale, src.indexOf(";", scale)).contains("million")
                && src.substring(scale, src.indexOf(";", scale)).contains("billion"));
        assertTrue(fold.contains("SCALE") && fold.contains("\"and\""));
        assertFalse("SMALL must not treat or as a small function word",
                src.contains("\"or\"") && src.substring(src.indexOf("SMALL"), src.indexOf("NUMBER_WORDS")).contains("\"or\""));
    }

    @Test
    public void noAndNtGoneWithNothingAreALoss() {
        assertTrue(ShownWords.isLoss("please say no", "please say"));
        assertTrue(ShownWords.isLoss("please do n't cancel", "please do cancel"));
        ShownWords no = new ShownWords();
        no.partial("please say no");
        assertEquals("please say no", no.finalResult("please say"));
        assertTrue(no.lost());
        ShownWords nt = new ShownWords();
        nt.partial("please do n't cancel");
        assertEquals("please do n't cancel", nt.finalResult("please do cancel"));
        assertTrue(nt.lost());
    }

    @Test
    public void languagesWithoutLatinLettersStillKeepGoneWords() {
        String he = "אני רוצה לדעת שעות הפתיחה של המוזיאון";
        String heShort = "אני רוצה לדעת שעות הפתיחה";
        assertTrue(ShownWords.isLoss(he, heShort));
        ShownWords hebrew = new ShownWords();
        hebrew.partial(he);
        assertEquals(he, hebrew.finalResult(heShort));
        assertTrue(hebrew.lost());

        String zh = "打开客厅的灯";
        String zhShort = "打开灯";
        assertTrue(ShownWords.isLoss(zh, zhShort));
        ShownWords chinese = new ShownWords();
        chinese.partial(zh);
        assertEquals(zh, chinese.finalResult(zhShort));
        assertTrue(chinese.lost());
        assertFalse(ShownWords.isLoss(zh, zh));
    }

    @Test
    public void smallWordInReplacedStretchCountsAsGone() {
        // Live case: "which day of the week" -> "which date"
        assertTrue(ShownWords.isLoss("which day of the week", "which date"));
        // At the start
        String startBefore = "which day of the week is the science museum least crowded";
        String startAfter = "which date is the science museum least crowded";
        assertTrue(ShownWords.isLoss(startBefore, startAfter));
        assertTrue(ShownWords.isLoss(
                "day of the week is least crowded at the science museum",
                "date is least crowded at the science museum"));
        ShownWords atStart = new ShownWords();
        assertEquals(startBefore, atStart.partial(startBefore));
        assertTrue(atStart.finalResult(startAfter).startsWith(startBefore));
        assertTrue(atStart.lost());
        assertEquals("", atStart.open());

        // In the middle
        String midBefore = "please tell me which day of the week is least crowded";
        String midAfter = "please tell me which date is least crowded";
        assertTrue(ShownWords.isLoss(midBefore, midAfter));
        ShownWords inMiddle = new ShownWords();
        assertEquals(midBefore, inMiddle.partial(midBefore));
        assertTrue(inMiddle.finalResult(midAfter).startsWith(midBefore));
        assertTrue(inMiddle.lost());
        assertEquals("", inMiddle.open());

        // At the end
        String endBefore = "please tell me which day of the week";
        String endAfter = "please tell me which date";
        assertTrue(ShownWords.isLoss(endBefore, endAfter));
        assertTrue(ShownWords.isLoss("please tell me which day of the week is", endAfter));
        ShownWords atEnd = new ShownWords();
        assertEquals(endBefore, atEnd.partial(endBefore));
        assertTrue(atEnd.finalResult(endAfter).startsWith(endBefore));
        assertTrue(atEnd.lost());
        assertEquals("", atEnd.open());
    }

    @Test
    public void shortRewritesAndNumberFormsAreStillNotALoss() {
        assertFalse(ShownWords.isLoss("twenty five", "25"));
        assertFalse(ShownWords.isLoss("five hundred rupees", "500 rupees"));
        assertFalse(ShownWords.isLoss("send five hundred rupees tomorrow", "send 500 rupees tomorrow"));
        assertFalse(ShownWords.isLoss("going to", "gonna"));
        assertFalse(ShownWords.isLoss("I am going to call later", "I am gonna call later"));
        assertFalse(ShownWords.isLoss(
                "meet them outside after the science museum opening hours tonight",
                "see you after the science museum opening hours tonight"));
        assertFalse(ShownWords.isLoss(
                "please tell me the day of the week for the museum",
                "please tell me which date for the museum"));
        ShownWords gonna = new ShownWords();
        gonna.partial("I am going to call later");
        assertEquals("I am gonna call later", gonna.finalResult("I am gonna call later"));
        assertFalse(gonna.lost());
        ShownWords rupees = new ShownWords();
        rupees.partial("send five hundred rupees tomorrow");
        assertEquals("send 500 rupees tomorrow", rupees.finalResult("send 500 rupees tomorrow"));
        assertFalse(rupees.lost());
    }
}
