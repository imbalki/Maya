package app.maya;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * E2: replaces the old OpenRouter-only rule. OpenCode no longer requires OpenRouter on first run,
 * but MUST always be given an explicit model name (never empty) regardless of OpenRouter setup.
 */
public class OpenRouterSetupTest {
    @Test
    public void opencodeWithoutModelIsAlwaysRefused() {
        assertTrue(OpenRouterSetup.refusalFor(true, "opencode", ""));
        assertTrue(OpenRouterSetup.refusalFor(false, "opencode", ""));
        assertTrue(OpenRouterSetup.refusalFor(true, "opencode", null));
        assertTrue(OpenRouterSetup.refusalFor(false, "opencode", "   "));
        assertTrue(OpenRouterSetup.refusalFor(true, "opencode", "@openrouter-1/"));
    }

    @Test
    public void opencodeWithExplicitFreeOrUserModelRuns() {
        assertFalse(OpenRouterSetup.refusalFor(false, "opencode", "opencode/deepseek-v4.1-flash-free"));
        assertFalse(OpenRouterSetup.refusalFor(true, "opencode", "@openrouter-1/deepseek/deepseek-v4.1-flash"));
        assertFalse(OpenRouterSetup.refusalFor(false, "opencode", "@openrouter-1/deepseek/deepseek-v4.1-flash"));
    }

    @Test
    public void otherAgentsUnchanged() {
        assertFalse(OpenRouterSetup.refusalFor(true, "claude", ""));
        assertFalse(OpenRouterSetup.refusalFor(false, "claude", ""));
        assertFalse(OpenRouterSetup.refusalFor(false, "codex", ""));
    }
}
