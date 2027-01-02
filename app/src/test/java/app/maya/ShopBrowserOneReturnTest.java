package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Fault 8: a shop job stays in the browser between page reads and returns to Maya once, at the end. */
public class ShopBrowserOneReturnTest {
    @Test
    public void pageReadDoesNotReturnAfterEveryReadAndTheRunReturnsOnceAtItsEnd() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String browserFn = tools.substring(tools.indexOf("private ShopPage.PhoneReply readShopPageInBrowser("),
                tools.indexOf("private boolean ownerTouchedDuringShopBrowser("));
        assertFalse("no per-read return in the browser reader", browserFn.contains("returnAfterShopBrowser("));
        assertTrue("stays in Chrome between reads", browserFn.contains("Stay in the browser between page reads"));
        assertTrue("Maya returns once at job end", browserFn.contains("ChatHub.returnAfterRun"));
        // The old return helpers stay available for other paths/tests.
        assertTrue(tools.contains("private void returnAfterShopBrowser("));
        assertTrue(tools.contains("ShopPage.decideBrowserReturn("));

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java").replace("\r", "");
        assertTrue("the run end performs the one return to Maya",
                hub.contains("if (!handed) {\n            returnAfterRun(ses);"));

        // Production return rule: Chrome was left in front by Maya, so the finished run returns to Maya once.
        ReturnToChat.Run run = new ReturnToChat.Run("chat1", ReturnToChat.Surface.APP, "find a phone", 1000L, 0L, 0L);
        run.appUsed = "com.android.chrome";
        run.ownerStepApp = null;
        assertSame(run, ReturnToChat.automatic(run, true, false, false, false, false, false, false, false, false));
        ReturnToChat.movedToScreen(run);
        assertSame("after the return it is not popped again", null,
                ReturnToChat.automatic(run, true, run.hidden, false, false, false, false, false, false, false));
    }
}
