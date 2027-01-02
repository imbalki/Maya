package app.maya;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Point 5: quiet ends are normal in segmented live voice, and only quick empty sessions twice give it up. */
public class LiveSegmentedTest {
    @Test
    public void quietSegmentedEndIsNormalAndKeepsHeldWords() {
        LiveSession s = new LiveSession();
        assertFalse("a long healthy session ending by itself is normal", s.segmentedEnded(false, false, 5_000));
        assertFalse("a quick end with held words is not a failure", s.segmentedEnded(false, true, 500));
        assertFalse("the person's finish is not a failure", s.segmentedEnded(true, false, 500));
        assertFalse("one quick empty session is not enough", s.segmentedEnded(false, false, 500));
        assertTrue("two quick empty sessions in a row give up segmented mode", s.segmentedEnded(false, false, 500));

        LiveRunner r = new LiveRunner();
        r.reset();
        r.startRun(0);
        r.onReady(0);
        r.onPartial(500, "book a cab");
        LiveRunner.Result quiet = r.onSilent(1_000, 0, false);
        assertTrue(quiet.kind == LiveRunner.Result.Kind.HOLD);
        assertEquals("words are kept across a quiet segmented end", "book a cab", r.shown());
    }

    @Test
    public void realErrorsKeepBackoffAndGiveUpCount() {
        LiveTurns t = new LiveTurns();
        for (int i = 0; i < MicRules.FAILS; i++) {
            assertEquals("busy retry " + i, LiveTurns.After.AGAIN,
                    t.nothingHeard(TapToTalk.ERR_RECOGNIZER_BUSY, 100, i * 2_000L, true));
        }
        assertEquals("busy still gives up after the retry count", LiveTurns.After.GIVE_UP,
                t.nothingHeard(TapToTalk.ERR_RECOGNIZER_BUSY, 100, 20_000, true));

        LiveTurns backoff = new LiveTurns();
        assertEquals(LiveTurns.After.AGAIN,
                backoff.nothingHeard(TapToTalk.ERR_NETWORK, 100, 1_000, true));
        assertEquals("a real error keeps the 1 s back-off", LiveTurns.Do.NOTHING,
                backoff.next(1_500, false, false, false, "book", 100, 0, false, false, false));
        assertEquals("no back-off for a quiet end", LiveTurns.After.AGAIN,
                backoff.nothingHeard(TapToTalk.ERR_NO_MATCH, 5_000, 2_000, true));
        assertEquals(LiveTurns.Do.LISTEN,
                backoff.next(2_000, false, false, false, "", 0, 0, false, false, false));
    }

    @Test
    public void liveTalkDoesNotGiveUpSegmentedModeOnQuietOrHealthyEnds() throws Exception {
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        assertTrue("a quiet segmented error uses the same pause and transcript rules as a final",
                talk.contains("boolean silent = TapToTalk.mapError(error).state == TapToTalk.State.NOTHING_HEARD;")
                        && talk.contains("if (silent) {\n            CodexLive.log(\"run ended: silence\");\n            finishWithFinal(c, s, \"\");")
                        && talk.contains("flow.onLiveFinal(now, text, pause, quick,"));
        assertTrue("only the fallback's segmented ends and cancels count as quick empty sessions",
                talk.contains("if (seg && !fedRun && session.segmentedEnded(asked, runHadInput, ranMs)) segmentedFailed = true;")
                        && talk.contains("if (seg && !fedRun && session.segmentedEnded(asked, runHadInput, now - runAt)) segmentedFailed = true;")
                        && talk.contains("if (!fedRun && session.segmentedEnded(asked, runHadInput, now - runAt)) segmentedFailed = true;"));
        assertFalse("the old fallback that always gave up segmented mode is gone",
                talk.contains("(fallback)") && talk.contains("if (!asked) segmentedFailed = true;"));
    }
}
