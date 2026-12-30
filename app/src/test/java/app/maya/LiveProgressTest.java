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
    public void dueWaitsFifteenSecondsThenThirtySecondsAndOnlyOnRealStageChange() {
        LiveProgress p = new LiveProgress();
        p.start(1_000);
        assertFalse("no step yet", p.due(20_000, true, false, false, false, true, ""));
        // Short jobs (under 15 s) stay quiet before the answer.
        assertFalse("silent at 0 s", p.due(1_000, true, false, false, false, true, "app:notes"));
        assertFalse("silent at 14.9 s", p.due(15_999, true, false, false, false, true, "app:notes"));
        assertTrue("first line at 15 s", p.due(16_000, true, false, false, false, true, "app:notes"));
        assertFalse("not while idle", p.due(16_000, false, false, false, false, true, "app:notes"));
        assertFalse("not while paused", p.due(16_000, true, true, false, false, true, "app:notes"));
        assertFalse("not while a card waits", p.due(16_000, true, false, true, false, true, "app:notes"));
        assertFalse("not while the person speaks", p.due(16_000, true, false, false, true, true, "app:notes"));
        assertFalse("not while the speaker is off", p.due(16_000, true, false, false, false, false, "app:notes"));

        LiveProgress.Step s1 = LiveProgress.describe("1", Work.PHONE, "open_app", "Opened Notes", "",
                "", "", "Opened Notes (com.example.notes)", true, false);
        assertEquals("Looking at Notes.", p.next(Collections.singletonList(s1), 16_000));

        // Same stage finishing ("Checked Notes" after "Looking at Notes") never repeats, even after 30 s.
        LiveProgress.Step s1Done = LiveProgress.describe("2", Work.PHONE, "open_app", "Opened Notes", "",
                "", "", "Opened Notes (com.example.notes)", false, false);
        assertFalse("same stage stays silent", p.due(60_000, true, false, false, false, true, s1Done.stage));
        assertEquals("", p.next(Arrays.asList(s1, s1Done), 60_000));

        // New stage waits at least 30 s after the previous spoken line.
        LiveProgress.Step s2 = LiveProgress.describe("3", Work.WEB, "open_url", "", "", "",
                "https://www.books.test/item", "", true, false);
        assertFalse("within 30 s gap", p.due(45_999, true, false, false, false, true, s2.stage));
        assertTrue("new stage at 30 s gap", p.due(46_000, true, false, false, false, true, s2.stage));
        assertEquals("Looking at Books.", p.next(Arrays.asList(s1Done, s2), 46_000));

        // A new job resets timers and stages.
        p.idle(50_000);
        assertFalse("new job quiet under 15 s", p.due(64_000, true, false, false, false, true, s1.stage));
        assertTrue("new job speaks at 15 s", p.due(65_000, true, false, false, false, true, s1.stage));
    }

    @Test
    public void genericPhoneAndScreenStepsAreNeverSpoken() {
        assertNull("read_screen never spoken", LiveProgress.describe("1", Work.PHONE, "read_screen",
                "Read the screen", "Reading the screen", "", "", "", false, false));
        assertNull("screenshot never spoken", LiveProgress.describe("2", Work.PHONE, "screenshot",
                "Took a screenshot", "Taking a screenshot", "", "", "", false, false));
        assertNull("tap never spoken as Checked on the phone", LiveProgress.describe("3", Work.PHONE, "tap",
                "Tapped Send", "Tapping Send", "", "", "", false, false));
        assertNull("type_text never spoken", LiveProgress.describe("4", Work.PHONE, "type_text",
                "Typed text", "Typing", "", "", "", false, false));
        assertNull("scroll never spoken", LiveProgress.describe("5", Work.PHONE, "scroll",
                "Scrolled down", "Scrolling", "", "", "", false, false));
        assertNull("open_app with unknown name never spoken", LiveProgress.describe("6", Work.PHONE, "open_app",
                "", "", "", "", "", false, false));

        // Two different tools with the same meaning ("web" / "search") share a stage and never repeat.
        LiveProgress.Step w1 = LiveProgress.describe("w1", Work.WEB, "WebFetch", "", "", "", "", "", false, false);
        LiveProgress.Step w2 = LiveProgress.describe("w2", Work.WEB, "browser_read", "", "", "", "", "", false, false);
        assertEquals(w1.stage, w2.stage);
        LiveProgress p = new LiveProgress();
        p.start(0);
        assertEquals("Checked a web page.", p.next(Collections.singletonList(w1), 20_000));
        assertEquals("", p.next(Arrays.asList(w1, w2), 60_000));
    }
}
