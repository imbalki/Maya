package app.maya;

import org.junit.Test;

import static org.junit.Assert.*;

/** AG-2: OpenCode on the user's own OpenRouter model, never a silent fall back to another model. */
public class OpenRouterSetupTest {
    @Test
    public void ag2_noModel_isRefused() {
        assertTrue(OpenRouterSetup.refusalFor(true, "opencode", ""));
        assertTrue(OpenRouterSetup.refusalFor(true, "opencode", null));
    }

    @Test
    public void ag2_openRouterModel_runs() {
        assertFalse(OpenRouterSetup.refusalFor(true, "opencode", "@openrouter-1/deepseek/deepseek-v4.1-flash"));
    }

    @Test
    public void ag2_otherAgentsOrSetupOff_unchanged() {
        assertFalse(OpenRouterSetup.refusalFor(true, "claude", ""));
        assertFalse(OpenRouterSetup.refusalFor(false, "opencode", ""));
    }
}
