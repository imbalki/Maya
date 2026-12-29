package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** C8: ask for missing booking, shopping and travel details in one short round before starting. */
public class AskFirstTest {
    @Test
    public void promptAsksOnceBeforeOpeningAPageOrApp() throws Exception {
        String p = TestFiles.read("linux/system-prompt.md");
        assertTrue(p.contains("ONE short round before opening any app or page"));
        assertTrue(p.contains("Film tickets: how many, which date, which cinema, what time"));
        assertTrue(p.contains("Travel: date, one way or return, how many people"));
        assertTrue(p.contains("Shopping: only the product itself when it is unclear (model, size, storage, colour if it changes the price)"));
        assertTrue(p.contains("a named product with those already said starts at once"));
        assertTrue(p.contains("Ask only what is missing, use what was already said"));
        assertTrue(p.contains("offer sensible choices to tap"));
        assertFalse(p.contains("don't ask for a quick look-up"));
        assertTrue(p.contains("one question with combined choices"));
    }
}
