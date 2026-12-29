package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Voice's phone recognizer: {@link ShownWords} for the open part, {@link MicRules#join} for finished
 * segments ({@code Voice} {@code onSegmentResults} / {@code onResults}). No Android.
 */
public class VoicePathTest {

    /** Voice.onPartialResults / onSegmentResults / onResults, in that order. */
    private static final class Path {
        final ShownWords shown = new ShownWords();
        String segments = "";

        String partial(String raw) {
            String t = shown.partial(raw);
            return MicRules.join(segments, t);
        }

        String segment(String raw) {
            String t = shown.result(raw);
            if (!t.trim().isEmpty()) segments = MicRules.join(segments, t.trim());
            return MicRules.join(segments, shown.open());
        }

        String results(String raw) {
            String t = shown.finalResult(raw);
            return MicRules.join(segments, t == null ? "" : t);
        }
    }

    @Test
    public void oneTwoAndThreeSegmentsAreTheTextOnce() {
        assertEquals("hello there", heard(new String[]{"hello there"}));
        assertEquals("hello there how are you", heard(new String[]{"hello there", "how are you"}));
        assertEquals("hello there how are you on Friday",
                heard(new String[]{"hello there", "how are you", "on Friday"}));
    }

    @Test
    public void aLossInTheFirstMiddleOrLastSegmentKeepsTheWordsOnce() {
        Path first = new Path();
        first.partial("please book a table for eight people");
        first.partial("please book a table");
        first.segment("please book a table");
        first.partial("on Friday");
        assertEquals("please book a table for eight people on Friday", first.results("on Friday"));
        assertTrue(first.shown.lost());

        Path mid = new Path();
        mid.segment("please book a table");
        mid.partial("for eight people tonight");
        mid.partial("for eight");
        mid.segment("for eight");
        mid.partial("on Friday");
        assertEquals("please book a table for eight people tonight on Friday", mid.results("on Friday"));
        assertTrue(mid.shown.lost());

        Path last = new Path();
        last.segment("please book a table");
        last.partial("for eight people tonight");
        assertEquals("please book a table for eight people tonight", last.results("for eight"));
        assertTrue(last.shown.lost());
    }

    @Test
    public void twoMissingWordsStayLost() {
        Path p = new Path();
        p.partial("what is the capital of Australia");
        p.partial("what is the capital");
        assertTrue(p.shown.lost());
        assertEquals("what is the capital of Australia", p.results("what is the capital"));
        assertTrue(p.shown.lost());
    }

    @Test
    public void aLateFinalKeepsBothPartsOnce() {
        Path p = new Path();
        p.partial("and also how much does a ticket cost");
        p.partial("please tell me which day is crowded");
        assertEquals("and also how much does a ticket cost please tell me which day is crowded",
                p.results("and also how much does a ticket cost"));
        assertTrue(p.shown.lost());
    }

    @Test
    public void oneSmallFunctionWordAndNumbersAboveTwelveAreNotALoss() {
        Path and = new Path();
        and.partial("tea and coffee after dinner tonight");
        assertEquals("tea coffee after dinner tonight", and.results("tea coffee after dinner tonight"));
        assertFalse(and.shown.lost());

        Path n = new Path();
        n.partial("book a table for twenty five people");
        assertEquals("book a table for 25 people", n.results("book a table for 25 people"));
        assertFalse(n.shown.lost());
    }

    @Test
    public void voiceJoinsFinishedSegmentsThenTheLastResult() throws Exception {
        String voice = TestFiles.read("src/main/java/app/maya/Voice.java");
        int seg = voice.indexOf("segments[0] = MicRules.join(segments[0], t.trim())");
        int fin = voice.indexOf("t = shown.finalResult(t)");
        int join = voice.indexOf("t = MicRules.join(segments[0], t == null ? \"\" : t)");
        assertTrue(seg > 0 && fin > seg && join > fin);
        String shown = TestFiles.read("src/main/java/app/maya/ShownWords.java");
        int finalAt = shown.indexOf("String finalResult(String text) {");
        int end = shown.indexOf("\n    }", finalAt);
        String body = shown.substring(finalAt, end);
        assertFalse("joining finished segments stays in Voice and TapToTalk", body.contains("done"));
        assertFalse(body.contains("committed"));
    }

    private static String heard(String[] segs) {
        Path p = new Path();
        for (int i = 0; i < segs.length; i++) {
            p.partial(segs[i]);
            if (i < segs.length - 1) p.segment(segs[i]);
        }
        String out = p.results(segs[segs.length - 1]);
        assertFalse(p.shown.lost());
        return out;
    }
}
