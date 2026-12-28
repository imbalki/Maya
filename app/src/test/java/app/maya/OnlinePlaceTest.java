package app.maya;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** No place named: ask which one. No hunting for saved sign-ins. */
public class OnlinePlaceTest {
    @Test
    public void thePromptSaysToAskAndNotToHunt() throws Exception {
        String p = TestFiles.read("linux/system-prompt.md");
        assertTrue(p.contains("call ask with two or three named places and \"Don't upload\""));
        assertTrue(p.contains("Never look for saved sign-ins, keys or tokens"));
    }
}
