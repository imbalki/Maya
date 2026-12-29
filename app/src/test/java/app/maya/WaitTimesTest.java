package app.maya;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class WaitTimesTest {
    @Test
    public void everyWaitOfATurnIsLeftOut() {
        WaitTimes w = new WaitTimes();
        w.began("a", 2_000);
        w.ended("a", 5_000);
        w.began("a", 6_000);
        w.ended("a", 10_000);
        assertEquals(5_000, w.working("a", 1_000, 13_000));
        assertEquals(12_000, w.working("b", 1_000, 13_000)); // another chat's cards don't count
    }

    @Test
    public void theClockStandsWhileACardIsStillUp() {
        WaitTimes w = new WaitTimes();
        w.began("a", 4_000);
        assertEquals(3_000, w.working("a", 1_000, 9_000));
        assertEquals(3_000, w.working("a", 1_000, 90_000));
    }

    @Test
    public void aWaitBeforeThisTurnDoesNotCount() {
        WaitTimes w = new WaitTimes();
        w.began("a", 1_000);
        w.ended("a", 5_000);
        assertEquals(2_000, w.working("a", 6_000, 8_000));
    }
}
