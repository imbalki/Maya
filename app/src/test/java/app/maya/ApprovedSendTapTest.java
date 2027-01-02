package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** MUST 2: the readable Send shortcut needs the same compose window and a fully readable, unfolded Cc/Bcc. */
public class ApprovedSendTapTest {
    private static MailFlow.Draft draft(boolean ccBccSeen, boolean hidden, String subject, String body) {
        return new MailFlow.Draft(Arrays.asList("alice@example.com"), Collections.<String>emptyList(),
                Collections.<String>emptyList(), hidden, ccBccSeen, subject, body, Boolean.FALSE,
                Collections.<String>emptyList());
    }

    @Test
    public void sendShortcutNeedsTheApprovedWindowAndReadableUnfoldedCcBcc() {
        long t = System.currentTimeMillis();
        MailFlow.Mailto m = MailFlow.parseMailto("mailto:alice@example.com?subject=Hi&body=Hello%20there");
        MailFlow.approved("c2a", "r2a", "com.google.android.gm", m, t);
        MailFlow.opened("c2a", "r2a", 20, t + 100);
        MailFlow.Draft ok = draft(true, false, "Hi", "Hello there");

        assertTrue("same window and exact readable mail goes", MailFlow.takeApprovedSendTap(
                "c2a", "r2a", "com.google.android.gm", 20, draft(true, false, "Hi", "Hello there"), t + 200));

        MailFlow.approved("c2b", "r2b", "com.google.android.gm", m, t);
        MailFlow.opened("c2b", "r2b", 21, t + 100);
        assertFalse("another compose window is never allowed", MailFlow.takeApprovedSendTap(
                "c2b", "r2b", "com.google.android.gm", 22, ok, t + 200));
        assertTrue("the real window still goes once", MailFlow.takeApprovedSendTap(
                "c2b", "r2b", "com.google.android.gm", 21, draft(true, false, "Hi", "Hello there"), t + 300));

        MailFlow.approved("c2c", "r2c", "com.google.android.gm", m, t);
        MailFlow.opened("c2c", "r2c", 23, t + 100);
        assertFalse("folded Cc/Bcc could hide an unapproved address", MailFlow.takeApprovedSendTap(
                "c2c", "r2c", "com.google.android.gm", 23, draft(false, false, "Hi", "Hello there"), t + 200));
        MailFlow.approved("c2d", "r2d", "com.google.android.gm", m, t);
        MailFlow.opened("c2d", "r2d", 24, t + 100);
        assertFalse("hidden overflow receivers are never allowed", MailFlow.takeApprovedSendTap(
                "c2d", "r2d", "com.google.android.gm", 24, draft(true, true, "Hi", "Hello there"), t + 200));
        MailFlow.approved("c2e", "r2e", "com.google.android.gm", m, t);
        MailFlow.opened("c2e", "r2e", 25, t + 100);
        assertFalse("an empty compose not opened by Maya never passes", MailFlow.takeApprovedSendTap(
                "c2e", "r2e", "com.google.android.gm", 26, draft(true, false, null, null), t + 200));
    }

    @Test
    public void guardPassesThePressedNodeWindowIdToTheSendShortcut() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("target.getWindowId(), md, System.currentTimeMillis()"));
        assertTrue(TestFiles.read("src/main/java/app/maya/MailFlow.java")
                .contains("if (!d.ccBccSeen || d.receiversHidden) return false;"));
    }
}
