package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Fault 5: after approval Gmail is left in front for the user to tap Send; Maya never taps or says sent. */
public class MailReadyFlowTest {
    @Test
    public void finalLineSaysReadyInTheMailAppAndNoSendTapIsMade() throws Exception {
        assertEquals("Your mail is ready in Gmail. Tap Send.", MailFlow.readyLine("Gmail"));
        assertEquals("Your mail is ready in the mail app. Tap Send.", MailFlow.readyLine(null));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int open = tools.indexOf("private String openMail(String url)");
        int end = tools.indexOf("/** Read one phone browser page", open);
        String body = tools.substring(open, end);
        assertTrue(body.contains("MailFlow.readyLine(app)"));
        assertTrue(body.contains("Never say the mail was sent"));
        assertFalse("no automatic send tap or screenshot instructions", body.contains("Tap Send now"));
        assertFalse(body.contains("take a screenshot to find Send"));
        assertFalse("approved Send allowance is not armed for the new info flow", body.contains("MailFlow.approved("));
        assertFalse(body.contains("MailFlow.opened("));
        assertTrue("leaves the app in front, not returning over it",
                body.contains("ReturnToChat.movedToScreen(destination)") && body.contains("destination.ownerStepApp = pkg"));
        assertTrue(tools.contains("do not take a screenshot"));
        assertTrue(McpServer.INSTRUCTIONS.contains("never tap Send"));
        assertTrue(McpServer.INSTRUCTIONS.contains("never say the mail was sent"));
        assertTrue(McpServer.INSTRUCTIONS.contains("Your mail is ready in Gmail. Tap Send."));
        assertTrue(TestFiles.read("linux/system-prompt.md").contains("never tap Send"));
        assertTrue(TestFiles.read("linux/lite-prompt.md").contains("never say the mail was sent"));
    }

    @Test
    public void returnToChatDoesNotPopOverTheMailAppLeftOpen() {
        ReturnToChat.Run run = new ReturnToChat.Run("chat1", ReturnToChat.Surface.PANEL, "send a mail", 1000L, 0L, 0L);
        ReturnToChat.movedToScreen(run);
        assertTrue(run.hidden);
        assertNull(ReturnToChat.automatic(run, true, run.hidden, false, false, false, false, false, false, false));

        ReturnToChat.Run untouched = new ReturnToChat.Run("chat1", ReturnToChat.Surface.PANEL, "send a mail", 1000L, 0L, 0L);
        assertFalse(untouched.hidden);
        assertTrue(ReturnToChat.automatic(untouched, false, false, false, false, false, false, false, false, false) == untouched);
    }
}
