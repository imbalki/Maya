package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** What Home's box and its Unsent line hold. */
public class UnsentTextTest {

    @Test
    public void leavingEmptiesTheBoxAndKeepsTypedWords() {
        UnsentText t = new UnsentText();
        assertEquals("", t.left("buy milk"));
        assertEquals("buy milk", t.unsent);
        t.left("");
        assertEquals("ignoring the line changes nothing", "buy milk", t.unsent);
        t.left("buy bread");
        assertEquals("newer unsent text replaces it", "buy bread", t.unsent);
    }

    @Test
    public void spokenWordsCancelledByLeavingNeverReplaceTypedOnes() {
        UnsentText t = new UnsentText();
        t.speaking("typed A");
        t.spoken("said B");
        assertEquals("not kept on disk over the typed words", "", t.keep("said B"));
        t.left("said B");
        assertEquals("typed A", t.unsent);
    }

    @Test
    public void spokenWordsAloneStillBecomeTheUnsentLine() {
        UnsentText t = new UnsentText();
        t.speaking("");
        t.spoken("first");
        t.left("first");
        assertEquals("first", t.unsent);
        t.speaking("");
        t.spoken("second");
        t.left("second");
        assertEquals("newer spoken words replace spoken ones", "second", t.unsent);
    }

    @Test
    public void continueNeverLetsSpokenWordsReplaceTypedOnes() {
        UnsentText t = new UnsentText();
        t.speaking("typed A");
        t.spoken("said B");
        assertEquals("typed A", t.resume("said B"));
        assertEquals("said B", t.unsent);
        assertEquals("said B", t.resume("typed A"));
        assertEquals("typed A", t.unsent);
        t.left("said B");
        assertEquals("typed A", t.unsent);
    }

    @Test
    public void onlyReallyLeavingCounts() {
        org.junit.Assert.assertTrue(UnsentText.leaves(false, true));
        org.junit.Assert.assertFalse("turning the screen, dark mode", UnsentText.leaves(true, true));
        org.junit.Assert.assertFalse("screen off", UnsentText.leaves(false, false));
    }

    @Test
    public void continueAndClear() {
        UnsentText t = new UnsentText();
        t.unsent = "old";
        assertEquals("old", t.resume(""));
        assertEquals("", t.unsent);
        t.unsent = "old";
        t.kind = UnsentText.Kind.TYPED;
        assertEquals("old", t.resume("new"));
        assertEquals("nothing typed is lost", "new", t.unsent);
        t.clear();
        assertEquals("", t.unsent);
        assertEquals("box", t.resume("box"));
    }

    @Test
    public void speakingNeverJoinsTypedWords() {
        UnsentText t = new UnsentText();
        t.unsent = "from before";
        t.speaking("");
        assertEquals("the line stays while speaking", "from before", t.unsent);
        assertEquals("call home", t.spoken("call home"));
        t.speaking("call home");
        assertEquals("a second try replaces the first", "play music", t.spoken("play music"));
        assertEquals("from before", t.unsent);
        t.kind = UnsentText.Kind.TYPED;
        t.speaking("typed by hand");
        assertEquals("", t.spoken(""));
        assertEquals("typed by hand", t.unsent);
    }

    @Test
    public void spokenWordsStillUnsentComeBackWhenNothingIsHeard() {
        UnsentText t = new UnsentText();
        t.speaking("");
        t.spoken("call home");
        t.speaking("call home");
        assertEquals("call home", t.spoken(""));
    }

    @Test
    public void anUntouchedSampleNeverBecomesUnsent() {
        UnsentText t = new UnsentText();
        t.suggested("");
        assertEquals("", t.keep("Play some music"));
        t.left("Play some music");
        assertEquals("", t.unsent);
        t.suggested("my words");
        assertEquals("my words\nPlay", t.keep("my words\nPlay"));
    }

    @Test
    public void wordsKeptByAnOlderVersionShowOnTheLine() {
        UnsentText t = new UnsentText();
        t.left("kept since yesterday");
        assertEquals("kept since yesterday", t.unsent);
    }

    @Test
    public void theLineShowsTheFirstWords() {
        assertEquals("short one", UnsentText.firstWords(" short\none "));
        assertEquals("remind me to water the plants\u2026",
                UnsentText.firstWords("remind me to water the plants tomorrow morning"));
    }
}
