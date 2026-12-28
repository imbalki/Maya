package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Ordinary chat and bubble hide raw thinking and red web errors behind one plain grouped line and a tap. */
public class WebDigestTest {
    @Test
    public void plainGroupedLines() {
        assertEquals("Checked 6 shops, 3 did not open", WebDigest.line(6, 3, true));
        assertEquals("Checked 6 pages", WebDigest.line(6, 0, false));
        assertEquals("Checked 6 shops", WebDigest.line(6, 0, true));
        assertEquals("Checked 1 page", WebDigest.line(1, 0, false));
        assertEquals("Checked 1 shop", WebDigest.line(1, 0, true));
        assertEquals("Checked 3 pages, 1 did not open", WebDigest.line(3, 1, false));
        assertEquals("", WebDigest.line(0, 0, false));
    }

    @Test
    public void webChecksArePageVisitsAndSearchesNotTapsInsideAPage() {
        assertTrue(WebDigest.check(Work.WEB, "WebFetch"));
        assertTrue(WebDigest.check(Work.WEB, "browser_open"));
        assertTrue(WebDigest.check(Work.WEB, "WebSearch"));
        assertFalse(WebDigest.check(Work.WEB, "browser_click"));
        assertFalse(WebDigest.check(Work.WEB, "browser_type"));
        assertFalse(WebDigest.check(Work.WEB, "browser_scroll"));
        assertFalse(WebDigest.check(Work.WEB, "browser_read"));
        assertFalse(WebDigest.check(Work.PHONE, "open_app"));
        assertFalse(WebDigest.check(Work.WEB, null));
        assertFalse(WebDigest.check(null));
    }

    @Test
    public void thinkingAndWebErrorsAreHiddenByDefaultWithDetailBehindTap() throws Exception {
        String thought = TestFiles.read("src/main/java/app/maya/WorkUi.java");
        assertTrue("live shows a pure line", thought.contains("c.getString(R.string.hub_thinking)"));
        assertTrue("finished shows the timed line until tapped", thought.contains("ThoughtRow.label(c, msg)"));
        assertTrue("raw thought behind tap", thought.contains("if (whole && !t.isEmpty())"));
        assertTrue("web checks grouped in one plain line", thought.contains("static final class WebGroup"));
        assertTrue(thought.contains("WebDigest.line(checked, failed, shopping)"));
        String turns = TestFiles.read("src/main/java/app/maya/Turns.java");
        assertTrue(turns.contains("new WorkUi.WebGroup("));
        assertTrue("individual web rows hidden while grouped", turns.contains("wg.open"));
        String trow = TestFiles.read("src/main/java/app/maya/ThoughtRow.java");
        assertTrue("no raw thought tail while working", trow.contains("body.setVisibility(View.GONE)") && !trow.contains("LIVE_TAIL :"));
        String sessions = TestFiles.read("src/main/java/app/maya/Sessions.java");
        assertTrue("thinking is still saved", sessions.contains("mo.put(\"th\", clipThought(m.thought))"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("raw errors still have a plain form", hub.contains("addRawError"));
    }
}
