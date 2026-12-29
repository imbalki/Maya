package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WaitingScreensTest {
    @Test
    public void thePenguinStaysOffTheFullChat() {
        assertFalse(WaitingScreens.bubbleWanted(true, false, true, false, false));
        assertFalse(WaitingScreens.bubbleWanted(true, false, true, true, true));
    }

    @Test
    public void itStaysForOtherAppsAndForACardTheChatDoesNotShow() {
        assertTrue(WaitingScreens.bubbleWanted(true, false, false, false, false));
        assertTrue(WaitingScreens.bubbleWanted(true, false, true, true, false));
    }
}
