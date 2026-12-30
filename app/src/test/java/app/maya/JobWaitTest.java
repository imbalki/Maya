package app.maya;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Spoken or typed words during a job: none vanish; a short list; change vs new job. */
public class JobWaitTest {

    @Test
    public void aChangeToThisJobIsToldFromANewJobAndUnclearAsks() {
        assertEquals(JobWait.Kind.CHANGE, JobWait.kind("stop looking"));
        assertEquals(JobWait.Kind.CHANGE, JobWait.kind("cancel that"));
        assertEquals(JobWait.Kind.CHANGE, JobWait.kind("get the blue one instead"));
        assertEquals(JobWait.Kind.CHANGE, JobWait.kind("actually the cheaper one"));
        assertEquals(JobWait.Kind.CHANGE, JobWait.kind("never mind this shop"));
        assertEquals(JobWait.Kind.NEW, JobWait.kind("after that buy milk"));
        assertEquals(JobWait.Kind.NEW, JobWait.kind("when you're done call mom"));
        assertEquals(JobWait.Kind.NEW, JobWait.kind("a new job: book a taxi"));
        assertEquals(JobWait.Kind.ASK, JobWait.kind("buy milk"));
        assertEquals(JobWait.Kind.ASK, JobWait.kind("also buy milk"));
        assertEquals(JobWait.Kind.ASK, JobWait.kind("stop after that"));
        assertTrue(JobWait.now("stop looking"));
        assertTrue(JobWait.now("buy milk"));
        assertFalse(JobWait.now("after that buy milk"));
    }

    @Test
    public void waitingLineIsAShortListInOrder() {
        assertEquals("Waiting: 1. buy milk 2. call mom",
                JobWait.waitingLine(Arrays.asList("buy milk", "call mom")));
        assertEquals("", JobWait.waitingLine(Arrays.asList()));
        assertEquals("Do these next, in order:\n1. buy milk\n2. call mom",
                JobWait.nextJob(Arrays.asList("buy milk", "call mom")));
    }

    @Test
    public void wrapMarksAChangeAndAsksWhenUnclear() {
        assertTrue(JobWait.wrap("stop looking").startsWith("a change to this job:"));
        assertTrue(JobWait.wrap("buy milk").startsWith("ask:"));
        assertTrue(JobWait.wrap("buy milk").contains("a change to this job")
                && JobWait.wrap("buy milk").contains("a new job"));
        assertEquals("after that buy milk", JobWait.wrap("after that buy milk"));
    }

    @Test
    public void takeNowLeavesANewJobOnTheList() {
        List<String> notes = new ArrayList<>(Arrays.asList(
                "stop looking", "after that buy milk", "call mom"));
        List<String> now = JobWait.takeNow(notes);
        assertEquals(Arrays.asList("a change to this job: stop looking",
                "ask: is this a change to this job, or a new job to do after? call mom"), now);
        assertEquals(Arrays.asList("after that buy milk"), notes);
    }

    @Test
    public void chatHandsOnlyAChangeNowAndKeepsANewJobForAfter() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue("takeNotes leaves a new job", hub.contains("JobWait.takeNow(") || hub.contains("JobWait.now("));
        assertTrue("handNotes leaves a new job", count(hub, "JobWait.") >= 2);
        assertTrue("noteLine says what is waiting", hub.contains("JobWait.waitingLine("));
        assertTrue("after the job, a new job is sent in order", hub.contains("JobWait.nextJob("));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("a change to this job"));
        assertTrue(tools.contains("a new job"));
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        int q = live.indexOf("voice words began before the question: not an answer");
        assertTrue(q >= 0);
        assertTrue("voice words that are not an answer still keep",
                live.substring(q, q + 200).contains("keep(s, words)"));
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        int cut = bubble.indexOf("if (Voice.takeInterrupted()) { // (cut off: kept in the box, not added)");
        assertTrue(cut >= 0);
        String dict = bubble.substring(cut, cut + 500);
        assertTrue("interrupted words still go to the running chat", dict.contains("addNote("));
    }

    private static int count(String s, String needle) {
        int n = 0;
        for (int i = s.indexOf(needle); i >= 0; i = s.indexOf(needle, i + needle.length())) n++;
        return n;
    }
}
