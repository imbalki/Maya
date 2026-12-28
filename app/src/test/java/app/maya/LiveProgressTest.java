package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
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

        // No new step: a different short line each time, never the same twice running.
        String second = p.next(Arrays.asList(previous, current));
        String third = p.next(Arrays.asList(previous, current));
        assertEquals(LiveProgress.STILL, second);
        assertNotEquals(line, second);
        assertNotEquals(second, third);
        assertEquals("Still working on it.", second);
        assertEquals("Still on it.", third);

        LiveProgress fresh = new LiveProgress();
        fresh.start(0);
        assertEquals("Still working on it.", fresh.next(Collections.<LiveProgress.Step>emptyList()));
        assertEquals("Still on it.", fresh.next(Collections.<LiveProgress.Step>emptyList()));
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
        for (String name : new String[]{"webfetch", "WEB_FETCH", "WebFetch"}) {
            LiveProgress.Step s = LiveProgress.describe("o", Work.OTHER, name, "Using " + name, "", "", "", "",
                    false, false);
            assertEquals(name, "Checked a web page", s.past);
            assertEquals(name, "looking at a web page", s.now);
        }
    }

    @Test
    public void dueOnlyWhileWorkingAndQuietWithNoCardPauseOrSpeech() {
        LiveProgress p = new LiveProgress();
        p.start(1_000);
        long due = 1_000 + LiveProgress.EVERY_MS;
        assertFalse(p.due(due - 1, true, false, false, false, true));
        assertTrue(p.due(due, true, false, false, false, true));
        assertFalse("not while idle", p.due(due, false, false, false, false, true));
        assertFalse("not while paused", p.due(due, true, true, false, false, true));
        assertFalse("not while a card waits", p.due(due, true, false, true, false, true));
        assertFalse("not while the person speaks", p.due(due, true, false, false, true, true));
        assertFalse("not while the speaker is off", p.due(due, true, false, false, false, false));

        p.spoke(due);
        assertFalse(p.due(due + LiveProgress.EVERY_MS - 1, true, false, false, false, true));
        assertTrue(p.due(due + LiveProgress.EVERY_MS, true, false, false, false, true));
        p.active(due + LiveProgress.EVERY_MS + 50);
        assertFalse(p.due(due + 2 * LiveProgress.EVERY_MS, true, false, false, false, true));
        assertTrue(p.due(due + 2 * LiveProgress.EVERY_MS + 50, true, false, false, false, true));
    }
}
