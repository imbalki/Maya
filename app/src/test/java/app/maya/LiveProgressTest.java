package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** JVM tests for Live voice's progress lines: when due, safe everyday words, and never the same line twice. */
public class LiveProgressTest {
    @Test
    public void progressLineComesFromSafeStepWordsAndNeverRepeats() {
        LiveProgress.Step previous = LiveProgress.describe("1", Work.WEB, "WebFetch",
                "Opened https://www.example.org/a?q=secret", "", "", "https://www.example.org/a?q=secret",
                "", false, false);
        LiveProgress.Step current = LiveProgress.describe("2", Work.WEB, "open_url",
                "", "", "", "https://www.books.test/search?q=secret", "", true, false);
        assertEquals("Checked Example", previous.past);
        assertEquals("looking at Books", current.now);

        LiveProgress p = new LiveProgress();
        p.start(0);
        String line = p.next(Arrays.asList(previous, current));
        assertEquals("Checked Example, now looking at Books.", line);
        assertFalse(line.contains("http"));
        assertFalse(line.contains("www"));
        assertFalse(line.contains("/"));
        assertFalse(line.contains("?"));
        assertFalse(line.contains("="));
        assertFalse(line.contains("secret"));

        // No new step: stay silent. No filler about still working.
        assertEquals("", p.next(Arrays.asList(previous, current)));
        assertEquals("", p.next(Arrays.asList(previous, current)));
        LiveProgress fresh = new LiveProgress();
        fresh.start(0);
        assertEquals("", fresh.next(Collections.<LiveProgress.Step>emptyList()));
        assertEquals("", fresh.next(Collections.<LiveProgress.Step>emptyList()));
    }

    @Test
    public void describeNeverSpeaksQueriesErrorsAddressesOrPersonalDetails() {
        // A search says only that it searched; its query is never spoken.
        LiveProgress.Step search = LiveProgress.describe("s", Work.WEB, "WebSearch",
                "Searched the web for “secret query”", "Searching for secret query", "", "", "", true, false);
        assertEquals("searching the web", search.now);
        assertFalse(search.past.contains("secret"));
        assertFalse(search.now.contains("secret"));

        // Failed steps (error text) are left out.
        assertNull(LiveProgress.describe("e", Work.WEB, "WebFetch", "Opened bad.example", "Error 500", "", "",
                "boom status 500", false, true));

        // Site words have no dots or links, even from a long address with a query.
        assertEquals("Example", LiveProgress.siteName("https://www.example.org:443/path?token=abc"));
        assertEquals("Example", LiveProgress.siteName("Opened https://app.example.co.uk/inbox"));
        assertEquals("", LiveProgress.siteName("https://192.168.1.1/private"));

        // App names stay short, and anything address-like, number-like or error-like falls back.
        assertEquals("Notes", LiveProgress.appName("Opened Notes", "", "Opened Notes (com.example.notes)"));
        assertEquals("", LiveProgress.appName("", "https://private.test/a?q=x", ""));
        assertEquals("", LiveProgress.appName("", "Call 555 0100", ""));
        assertEquals("", LiveProgress.appName("", "Error: status 403", ""));
        LiveProgress.Step app = LiveProgress.describe("a", Work.PHONE, "open_app", "Opened Notes", "",
                "https://private.test/a?q=x", "", "Opened Notes (com.example.notes)", true, false);
        assertEquals("Checked Notes", app.past);
        assertEquals("looking at Notes", app.now);

        // Old saved OpenCode steps: kind OTHER with lower-case or snake-case web tool names, in any case.
        for (String name : new String[]{"websearch", "WEB_SEARCH", "WebSearch"}) {
            LiveProgress.Step s = LiveProgress.describe("o", Work.OTHER, name, "Using " + name, "", "", "", "",
                    false, false);
            assertEquals(name, "Checked search results", s.past);
            assertEquals(name, "searching the web", s.now);
        }
        for (String name : new String[]{"webfetch", "WEB_FETCH", "WebFetch", "read_shop_page"}) {
            LiveProgress.Step s = LiveProgress.describe("o", Work.OTHER, name, "Using " + name, "", "", "", "",
                    false, false);
            assertEquals(name, "Checked a web page", s.past);
            assertEquals(name, "looking at a web page", s.now);
        }
    }

    @Test
    public void dueOnlyOnANewStepWhileWorkingAndQuiet() {
        LiveProgress p = new LiveProgress();
        p.start(1_000);
        assertFalse("no step yet", p.due(1_000, true, false, false, false, true, ""));
        assertTrue("first result", p.due(1_000, true, false, false, false, true, "1|web"));
        assertFalse("not while idle", p.due(1_000, false, false, false, false, true, "1|web"));
        assertFalse("not while paused", p.due(1_000, true, true, false, false, true, "1|web"));
        assertFalse("not while a card waits", p.due(1_000, true, false, true, false, true, "1|web"));
        assertFalse("not while the person speaks", p.due(1_000, true, false, false, true, true, "1|web"));
        assertFalse("not while the speaker is off", p.due(1_000, true, false, false, false, false, "1|web"));
        p.next(Collections.singletonList(new LiveProgress.Step("1|web", "Checked Example", "looking at Example", false)));
        assertFalse("same step stays silent", p.due(40_000, true, false, false, false, true, "1|web"));
        assertTrue("a new step is a change for the owner",
                p.due(40_000, true, false, false, false, true, "2|open"));
    }
}
