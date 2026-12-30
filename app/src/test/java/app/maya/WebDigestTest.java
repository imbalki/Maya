package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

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
    public void countsUniqueOpenedSitesAndOnlySearches() {
        WebDigest.Step search = new WebDigest.Step("WebSearch", "", "Searching the web", "Searched the web for x",
                false, false);
        assertEquals("Only searches show one plain line", "Searched the web",
                WebDigest.line(WebDigest.tally(Collections.singletonList(search)), false));

        WebDigest.Step a = new WebDigest.Step("browser_open", "https://www.example.org/a", "", "", false, false);
        WebDigest.Step aAgain = new WebDigest.Step("WebFetch", "https://example.org/b", "", "", false, false);
        WebDigest.Step b = new WebDigest.Step("WebFetch", "https://shop.example/x", "", "", true, false);
        WebDigest.Tally mixed = WebDigest.tally(Arrays.asList(search, a, aAgain, b));
        assertEquals("a search is not a shop and the same site twice is one", "Checked 2 shops, 1 did not open",
                WebDigest.line(mixed, true));
        assertEquals("Checked 2 pages, 1 did not open", WebDigest.line(mixed, false));

        WebDigest.Step retried = new WebDigest.Step("WebFetch", "https://shop.example/y", "", "", false, false);
        assertEquals("a retry that opened is not failed", "Checked 2 shops",
                WebDigest.line(WebDigest.tally(Arrays.asList(a, b, retried)), true));
    }

    @Test
    public void runningLastStepShowsPlainWordsThenTheCountAgain() {
        WebDigest.Step running = new WebDigest.Step("browser_open", "https://www.example.org/a",
                "Opening example.org", "Opened example.org", false, true);
        assertEquals("Looking at Example", WebDigest.line(WebDigest.tally(Collections.singletonList(running)), true));
        WebDigest.Step done = new WebDigest.Step("browser_open", "https://www.example.org/a",
                "Opening example.org", "Opened example.org", false, false);
        assertEquals("Checked 1 shop", WebDigest.line(WebDigest.tally(Collections.singletonList(done)), true));
        WebDigest.Step searching = new WebDigest.Step("websearch", "", "Searching", "Searched", false, true);
        assertEquals("Searching the web", WebDigest.line(WebDigest.tally(Collections.singletonList(searching)), false));
    }

    @Test
    public void webChecksArePageVisitsAndSearchesNotTapsInsideAPage() throws Exception {
        assertTrue(WebDigest.check(Work.WEB, "WebFetch"));
        assertTrue(WebDigest.check(Work.WEB, "browser_open"));
        assertTrue(WebDigest.check(Work.WEB, "read_shop_page"));
        assertTrue(WebDigest.check(Work.OTHER, "read_shop_page"));
        assertTrue(WebDigest.check(Work.WEB, "WebSearch"));
        assertFalse(WebDigest.check(Work.WEB, "browser_click"));
        assertFalse(WebDigest.check(Work.WEB, "browser_type"));
        assertFalse(WebDigest.check(Work.WEB, "browser_scroll"));
        assertFalse(WebDigest.check(Work.WEB, "browser_read"));
        assertFalse(WebDigest.check(Work.PHONE, "open_app"));
        assertFalse(WebDigest.check(Work.WEB, null));
        assertFalse(WebDigest.check(null));
        // Old OpenCode chats saved these as kind OTHER with a past line ("Using webfetch").
        for (String t : new String[]{"websearch", "WEB_SEARCH", "WebFetch", "web_fetch"}) {
            assertTrue(t, WebDigest.check(Work.OTHER, t));
            assertTrue(t, WebDigest.check(Work.SEARCH, t));
        }
        assertTrue(WebDigest.search("WEBSEARCH") && WebDigest.search("web_search"));
        assertFalse(WebDigest.search("webfetch"));
        Work old = Work.fromJson(new org.json.JSONObject("{\"k\":6,\"t\":\"webfetch\",\"p\":\"Using webfetch\","
                + "\"s\":\"StatusCode: non 2xx status code (403 GET https://example.com/x)\",\"f\":true}"));
        assertTrue("saved old webfetch is a grouped web check, not a red error", WebDigest.check(old));
        WebDigest.Tally tally = WebDigest.tally(Collections.singletonList(WebDigest.step(old, old.failed)));
        assertEquals("Checked 1 page, 1 did not open", WebDigest.line(tally, false));
    }

    @Test
    public void thinkingAndWebErrorsAreHiddenByDefaultWithDetailBehindTap() throws Exception {
        String thought = TestFiles.read("src/main/java/app/maya/WorkUi.java");
        assertTrue("live shows a pure line", thought.contains("c.getString(R.string.hub_thinking)"));
        assertTrue("finished shows the timed line until tapped", thought.contains("ThoughtRow.label(c, msg)"));
        assertTrue("raw thought behind tap", thought.contains("if (whole && !t.isEmpty())"));
        assertTrue("web checks grouped in one plain line", thought.contains("static final class WebGroup"));
        assertTrue(thought.contains("WebDigest.line(tally, shopping)"));
        String turns = TestFiles.read("src/main/java/app/maya/Turns.java");
        assertTrue(turns.contains("new WorkUi.WebGroup("));
        assertTrue("individual web rows hidden while grouped", turns.contains("wg.open"));
        assertTrue("thoughts and note lines between web checks stay in the group", turns.contains("inWebRun"));
        assertTrue("thoughts inside the group go behind its tap", turns.contains("instanceof WorkUi.Thought"));
        assertTrue("the group sync takes the tally", turns.contains("wg.sync(tally, shopping)"));
        assertTrue("folded header uses the same web tally", thought.contains("WebDigest.line(WebDigest.tally(web), shopping)"));
        assertTrue("folded header keeps steps when there are no web checks", thought.contains("many = took.isEmpty() ? \"\" : n;"));
        assertTrue("folded header passes the current shopping state", turns.contains("WorkUi.done(c, all, open"));
        assertTrue("folded header line wraps at large text", thought.contains("t.setSingleLine(false)") && thought.contains("t.setMaxLines(Integer.MAX_VALUE)"));
        String trow = TestFiles.read("src/main/java/app/maya/ThoughtRow.java");
        assertTrue("no raw thought tail while working", trow.contains("body.setVisibility(View.GONE)") && !trow.contains("LIVE_TAIL :"));
        String sessions = TestFiles.read("src/main/java/app/maya/Sessions.java");
        assertTrue("thinking is still saved", sessions.contains("mo.put(\"th\", clipThought(m.thought))"));
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("raw errors still have a plain form", hub.contains("addRawError"));
    }
}
