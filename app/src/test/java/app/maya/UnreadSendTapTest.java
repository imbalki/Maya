package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** MUST 1: an unreadable Send tap is one precise top-right tap in Maya's own mail window within one minute. */
public class UnreadSendTapTest {
    private static final String GM = "com.google.android.gm";
    private static final int W = 1080, H = 2400;
    private static final int SEND_X = 980, SEND_Y = 120;

    private static MailFlow.Mailto mail() {
        return MailFlow.parseMailto("mailto:alice@example.com?subject=Hi&body=Hello");
    }

    @Test
    public void unreadSendNeedsSendAreaFreshScreenshotMatchingPackageWindowAndMinute() {
        long t = System.currentTimeMillis();
        MailFlow.approved("u1", "r1", GM, mail(), t);
        MailFlow.opened("u1", "r1", 7, t + 100);

        assertFalse("no screenshot taken yet", MailFlow.takeUnreadSendTap("u1", "r1", GM, 7,
                SEND_X, SEND_Y, W, H, t + 200));
        MailFlow.noteScreenshot("u1", "r1", t + 150);
        assertTrue("top-right Send spot in the opened window goes", MailFlow.takeUnreadSendTap("u1", "r1", GM, 7,
                SEND_X, SEND_Y, W, H, t + 200));
        assertFalse("only one tap", MailFlow.takeUnreadSendTap("u1", "r1", GM, 7,
                SEND_X, SEND_Y, W, H, t + 300));

        MailFlow.approved("u2", "r2", GM, mail(), t);
        MailFlow.opened("u2", "r2", 8, t + 100);
        MailFlow.noteScreenshot("u2", "r2", t + 150);
        assertFalse("centre of the screen is refused", MailFlow.takeUnreadSendTap("u2", "r2", GM, 8,
                W / 2, H / 2, W, H, t + 200));
        assertFalse("top-left is refused", MailFlow.takeUnreadSendTap("u2", "r2", GM, 8,
                80, 80, W, H, t + 200));
        assertFalse("below the top Send area is refused", MailFlow.takeUnreadSendTap("u2", "r2", GM, 8,
                SEND_X, (int) (H * 0.25), W, H, t + 200));
        assertFalse("another window is refused", MailFlow.takeUnreadSendTap("u2", "r2", GM, 9,
                SEND_X, SEND_Y, W, H, t + 200));
        assertFalse("another package is refused", MailFlow.takeUnreadSendTap("u2", "r2", "com.other.mail", 8,
                SEND_X, SEND_Y, W, H, t + 200));
        assertFalse("no package is refused", MailFlow.takeUnreadSendTap("u2", "r2", null, 8,
                SEND_X, SEND_Y, W, H, t + 200));
        assertFalse("after one minute from approval is refused", MailFlow.takeUnreadSendTap("u2", "r2", GM, 8,
                SEND_X, SEND_Y, W, H, t + 60_001));

        MailFlow.approved("u3", "r3", GM, mail(), t);
        MailFlow.opened("u3", "r3", 10, t + 100);
        MailFlow.noteScreenshot("u3", "r3", t + 1_000);
        assertFalse("a stale screenshot is refused", MailFlow.takeUnreadSendTap("u3", "r3", GM, 10,
                SEND_X, SEND_Y, W, H, t + 35_000));
        MailFlow.noteScreenshot("u3", "r3", t + 36_000);
        assertTrue("fresh screenshot inside the minute goes", MailFlow.takeUnreadSendTap("u3", "r3", GM, 10,
                SEND_X, SEND_Y, W, H, t + 37_000));

        MailFlow.approved("u4", "r4", GM, mail(), t);
        MailFlow.noteScreenshot("u4", "r4", t + 50);
        MailFlow.opened("u4", "r4", 11, t + 100);
        assertFalse("a screenshot from before opening is refused", MailFlow.takeUnreadSendTap("u4", "r4", GM, 11,
                SEND_X, SEND_Y, W, H, t + 200));
    }

    @Test
    public void guardUsesTheStrictUnreadCheckAndRefusesWrongSpotsWithOneLine() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("MailFlow.takeUnreadSendTap(mailChat, mailRun, winPkg, winId,"));
        assertTrue(tools.contains("pt == null ? -1 : pt[0], pt == null ? -1 : pt[1], dm.widthPixels, dm.heightPixels"));
        assertTrue(tools.contains("return MailFlow.SEND_CANT_TAP;"));
        assertTrue(tools.contains("MailFlow.readyLine(app)"));
        assertTrue(!tools.contains("take a screenshot to find Send"));
        assertTrue(TestFiles.read("src/main/java/app/maya/MailFlow.java").contains("UNREAD_SEND_MS = 60_000L"));
    }
}
