package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Test;

/** Taking control and handing back: the words, the one question after a quiet spell, and the stop of calls under way. */
public class HandBackTest {
    @After
    public void reset() {
        HandBack.end();
        HandBack.set(false);
    }

    @Test
    public void wordsThatHandBack() {
        for (String w : new String[]{"done", "Done.", "I'm done", "I am done", "okay I'm done", "continue", "Maya, continue please",
                "done, you can continue", "Done, Maya continue", "go on", "carry on", "I have finished", "go ahead", "हो गया", "தொடரவும்"}) {
            assertEquals(w, HandBackWords.Said.CONTINUE, HandBackWords.said(w, false));
            assertEquals(w, HandBackWords.Said.CONTINUE, HandBackWords.said(w, true));
        }
    }

    @Test
    public void wordsThatDoNot() {
        for (String w : new String[]{"I'm not done", "don't continue", "do not continue", "not done", "I'm not done yet", "never continue",
                "when I'm done", "I'm almost done", "is it done", "are you done", "done with work for today", "continue the story", "don't stop",
                "should I continue", "I will continue later", "Can I continue?", "Have you finished? Can I continue?", "", null}) {
            assertEquals(w, HandBackWords.Said.NONE, HandBackWords.said(w, false));
            assertFalse(w, HandBackWords.said(w, true) == HandBackWords.Said.CONTINUE);
        }
    }

    @Test
    public void yesAndNoOnlyAnswerTheQuestion() {
        for (String w : new String[]{"yes", "yeah", "ok", "sure"}) {
            assertEquals(w, HandBackWords.Said.NONE, HandBackWords.said(w, false));
            assertEquals(w, HandBackWords.Said.CONTINUE, HandBackWords.said(w, true));
        }
        for (String w : new String[]{"no", "not yet", "wait", "I'm not done", "no, don't continue"}) {
            assertEquals(w, HandBackWords.Said.NONE, HandBackWords.said(w, false));
            assertEquals(w, HandBackWords.Said.NOT_YET, HandBackWords.said(w, true));
        }
    }

    @Test
    public void stopAlwaysStops() {
        for (String w : new String[]{"stop", "Stop!", "Maya stop", "please stop it", "cancel"}) {
            assertEquals(w, HandBackWords.Said.STOP, HandBackWords.said(w, false));
            assertEquals(w, HandBackWords.Said.STOP, HandBackWords.said(w, true));
        }
    }

    @Test
    public void asksOnceAfterAQuietSpell() {
        HandBackQuiet q = new HandBackQuiet();
        q.taken(1_000);
        assertFalse(q.due(8_999, 0, false));
        assertFalse("a touch starts it again", q.due(9_000, 5_000, false));
        assertTrue(q.due(13_000, 5_000, false));
        assertTrue("it couldn't be shown yet", q.due(14_000, 5_000, false));
        q.asked();
        assertFalse("only once", q.due(60_000, 5_000, false));
        q.taken(70_000);
        assertTrue("once more for the next takeover", q.due(78_000, 5_000, false));
    }

    @Test
    public void neverAsksDuringACall() {
        HandBackQuiet q = new HandBackQuiet();
        q.taken(0);
        assertFalse(q.due(20_000, 0, true));
        assertFalse("the quiet spell starts after the call", q.due(27_999, 0, false));
        assertTrue(q.due(28_000, 0, false));
    }

    @Test
    public void aCallUnderWayStopsAtItsNextLookOrTouch() {
        HandBack.begin();
        HandBack.look();
        HandBack.act();
        assertTrue(HandBack.acted());
        HandBack.set(true);
        taken(HandBack::look);
        taken(HandBack::act);
        HandBack.set(false);
        taken(HandBack::act); // handed back meanwhile: what it knew is still from before
        HandBack.end();
        HandBack.look(); // no call on the real screen
        HandBack.begin();
        assertFalse(HandBack.acted());
        HandBack.act();
    }

    @Test
    public void noCallBeginsWhileThePersonHasControl() {
        HandBack.set(true);
        taken(HandBack::begin);
    }

    private static void taken(Runnable r) {
        try {
            r.run();
        } catch (HandBack.Taken t) {
            return;
        }
        fail("went on");
    }

    @Test
    public void theAnswerSaysToKeepTheChanges() {
        String s = HandBack.line("tap", false);
        assertTrue(s.contains("Keep what they changed, do not undo it, and carry on from this screen"));
        assertTrue(s.contains("\"tap\" was not done"));
        assertTrue(s.contains("not an approval"));
        assertTrue(HandBack.line("do_steps", true).contains("check on this screen before"));
        assertFalse(HandBack.waiting("tap", true).contains("Nothing was done"));
    }

    @Test
    public void everyWayToActOrLookIsGated() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java").replace("\r", "");
        String[] lines = tools.split("\n");
        int found = 0;
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            if (!l.contains(".performAction(") && !l.contains("svc.dispatchGesture(") && !l.contains("svc.performGlobalAction(")
                    && !l.contains("svc.startActivity(launch)") && !l.contains("svc.startActivity(i)")
                    && !l.contains("svc.startActivity(back)") && !l.contains("svc.takeScreenshot(")
                    && !l.contains("svc.getWindows()")) continue;
            found++;
            boolean gated = false;
            for (int k = Math.max(0, i - 4); k <= i; k++) gated |= lines[k].contains("HandBack.");
            assertTrue("line " + (i + 1) + ": " + l.trim(), gated);
        }
        assertTrue("found them", found >= 11);
        String shopBrowser = tools.substring(tools.indexOf("private ShopPage.PhoneReply readShopPageInBrowser("),
                tools.indexOf("private boolean ownerTouchedDuringShopBrowser("));
        assertTrue("browser part of read_shop_page arms and closes the HandBack gate",
                shopBrowser.contains("HandBack.begin()") && shopBrowser.contains("HandBack.end()")
                        && shopBrowser.contains("catch (HandBack.Taken"));
        assertTrue("browser part of read_shop_page checks HandBack after readScreen",
                shopBrowser.indexOf("HandBack.look()", shopBrowser.indexOf("readScreen()")) > 0);
        assertFalse("nothing may swallow the stop", tools.contains("catch (Throwable") || tools.contains("catch (Error"));
        for (String f : new String[]{"PhoneTools", "GalleryAttach"})
            assertTrue(f, TestFiles.read("src/main/java/app/maya/" + f + ".java").contains("HandBack.act()"));
        for (String f : new String[]{"StepLog", "WebPlaces"})
            assertTrue(f, TestFiles.read("src/main/java/app/maya/" + f + ".java").contains("HandBack.taken"));
    }

    @Test
    public void onlyAWholeFinalResultCounts() throws Exception {
        String ears = TestFiles.read("src/main/java/app/maya/HandBackEars.java").replace("\r", "");
        assertEquals("from onFinal alone", 2, ears.split("words\\(", -1).length - 1);
        assertFalse(ears.contains("LiveTurns.words(") || ears.contains("finishTapToTalk"));
        assertTrue(ears.contains("Voice.onDevice(c)"));
    }

    @Test
    public void aRunEndingWhilePausedClearsControlAndLetsLiveVoiceListenAgain() throws Exception {
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java").replace("\r", "");
        String ended = svc.substring(svc.indexOf("void onRunsEnded()"), svc.indexOf("void resume()"));
        assertTrue(ended.contains("CodexLive.runEnded()") && !ended.contains("muteUntilTap()"));
        assertTrue(ended.contains("void endControlOnRunEnd(boolean otherTaskWaiting)"));
        assertTrue("the bar is hidden when the pause ends", svc.substring(svc.indexOf("private void endPause()")).contains("handBackBar.hide()"));
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        assertTrue(live.contains("if (LivePause.clearOnRunEnd(taskPaused, muted, HandBack.taken())) clearPauseForRunEnd();"));
        assertTrue(live.contains("HandBackEars.stop();"));
        assertTrue(live.contains("svc.endControlOnRunEnd(otherTaskWaiting);"));
        assertTrue(live.contains("LiveTalk.resumeAfterTask();"));
        assertTrue("the task-opened app is kept for the front rule", live.contains("String taskOpened = byTaskPkg;"));
        assertTrue("another app in front uses held", live.contains("hold(true, \"task ended elsewhere\"); // the person went to another app"));
        assertTrue("tapping while held wakes live voice", live.contains("if (held) { // a tap on the bubble or live bar listens again"));
        String talk = TestFiles.read("src/main/java/app/maya/LiveTalk.java");
        assertTrue(talk.contains("turns.paused(false);"));
        String stopped = svc.substring(svc.indexOf("void stopPaused()"), svc.indexOf("private void endPause()"));
        assertTrue(stopped.contains("if (HandBack.taken()) CodexLive.end(null);"));
    }

    @Test
    public void theFreshScreenIsNotReadAfterATakeover() {
        HandBack.begin();
        HandBack.act();
        HandBack.end(); // the action is done, its fresh screen comes next
        HandBack.again();
        HandBack.look();
        HandBack.set(true); // while the screen settles
        taken(HandBack::look);
        HandBack.end();
        taken(HandBack::again);
        HandBack.set(false); // handed back at once: that screen comes with the next call, once
        HandBack.end();
        taken(HandBack::again);
        HandBack.end();
        HandBack.forget();
        HandBack.again(); // a call on a hidden screen is never held
        HandBack.look();
    }

    @Test
    public void aHandBackGivesTheScreenOnce() {
        assertFalse(FreshScreen.wanted("tap", HandBack.line("tap", false), false, true));
        assertFalse(FreshScreen.wanted("do_steps", HandBack.line("do_steps", true), false, true));
        assertFalse(FreshScreen.wanted("find", HandBack.waiting("find", true), false, true));
        assertTrue(FreshScreen.wanted("tap", "Tapped (1, 2).", false, true));
    }

    @Test
    public void aTakeoverMakesOldTapsForgotten() {
        TapMemory m = new TapMemory(HandBack.takeovers());
        assertTrue(m.since(HandBack.takeovers()));
        HandBack.set(true);
        HandBack.set(false);
        assertFalse(m.since(HandBack.takeovers()));
    }

    @Test
    public void theRestOfTheStepsDoesNotRunAndTheFreshScreenIsPartOfTheCall() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java").replace("\r", "");
        String step = tools.substring(tools.indexOf("private boolean step("));
        int held = step.indexOf("svc.awaitResume(tool)");
        assertTrue(step.indexOf("HandBack.look()") < held && step.indexOf("HandBack.look()", held) < step.indexOf("switch (action)"));
        String found = tools.substring(tools.indexOf("private String tapFound("), tools.indexOf("private String find("));
        assertEquals("before and after the wait", 2, found.split("HandBack\\.look\\(\\)", -1).length - 1);
        String fresh = tools.substring(tools.indexOf("private String freshScreen("), tools.indexOf("private boolean mayRead("));
        assertTrue(fresh.indexOf("HandBack.again()") < fresh.indexOf("settle(") && fresh.indexOf("HandBack.look()") > fresh.indexOf("readScreen(true)"));
        assertTrue(fresh.contains("catch (HandBack.Taken"));
        String memory = tools.substring(tools.indexOf("private static TapMemory memory()"), tools.indexOf("private static String tapKey("));
        assertTrue(memory.contains("HandBack.takeovers()"));
    }

    @Test
    public void oldElementIdsAreRefused() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java").replace("\r", "");
        String node = tools.substring(tools.indexOf("private AccessibilityNodeInfo node(JSONObject a)"));
        assertTrue(node.indexOf("lastNodesTaken != HandBack.takeovers()") > 0
                && node.indexOf("lastNodesTaken != HandBack.takeovers()") < node.indexOf("lastNodes.get(id)"));
    }

    @Test
    public void onlyThePersonHandsBack() throws Exception {
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java").replace("\r", "");
        String expired = svc.substring(svc.indexOf("Runnable pauseExpired"), svc.indexOf("private Tools tools;"));
        assertFalse(expired.contains("resume()"));
        String bar = TestFiles.read("src/main/java/app/maya/HandBackBar.java");
        assertEquals("Done, Yes and the words only", 1, bar.split("svc\\.resume\\(\\)", -1).length - 1);
    }
}
