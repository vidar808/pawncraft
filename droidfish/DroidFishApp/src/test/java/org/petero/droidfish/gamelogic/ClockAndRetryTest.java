package org.petero.droidfish.gamelogic;

import org.junit.Test;
import static org.junit.Assert.*;

import org.petero.droidfish.engine.DroidComputerPlayer.EloData;

public class ClockAndRetryTest {

    @Test
    public void gameClockIsMonotonicAndPositive() throws InterruptedException {
        long t0 = GameClock.now();
        assertTrue("0 is used as a 'long ago' sentinel", t0 > 1000000);
        Thread.sleep(20);
        long t1 = GameClock.now();
        assertTrue(t1 - t0 >= 15);
    }

    @Test
    public void retryBudgetBacksOffAndLimits() {
        RetryBudget b = new RetryBudget(3, 120000, 1000);
        for (int n = 0; n < 3; n++) {
            RetryBudget.Attempt a = b.schedule(n * 10);
            assertEquals(n + 1, a.number);
            assertEquals(1000 << n, a.delayMs);
            assertTrue(b.start(a, n * 10));
        }
        assertNull(b.schedule(30));
        assertNull(b.schedule(120000));           // Oldest entry still inside window
        assertEquals(4000, b.schedule(120001).delayMs);
    }

    @Test public void onlyTheCurrentRetryCanSpendOneAttempt() {
        RetryBudget b = new RetryBudget(3, 120000, 1000);
        RetryBudget.Attempt cancelled = b.schedule(0);
        b.cancel();
        assertFalse(b.start(cancelled, 1000));
        RetryBudget.Attempt stale = b.schedule(1100);
        RetryBudget.Attempt current = b.schedule(1200);
        assertEquals(1, current.number);
        assertFalse(b.start(stale, 2100));
        assertTrue(b.start(current, 2200));
        assertFalse(b.start(current, 2200));
        assertEquals(2, b.schedule(2201).number);
    }

    @Test
    public void clampEloToEngineRange() {
        EloData d = new EloData();
        d.minElo = 800;
        d.maxElo = 2800;
        assertEquals(800, DroidChessController.clampElo(d, 500));
        assertEquals(2800, DroidChessController.clampElo(d, 3190));
        assertEquals(1500, DroidChessController.clampElo(d, 1500));
        assertEquals(Integer.MAX_VALUE, DroidChessController.clampElo(d, Integer.MAX_VALUE));
        EloData none = new EloData(); // Engine without UCI_Elo
        assertEquals(2000, DroidChessController.clampElo(none, 2000));
    }

    @Test
    public void timeControlUnaffectedByWallClock() {
        // TimeControl only sees the timestamps it is given; callers pass
        // GameClock.now(), so a wall-clock change cannot alter chess time.
        TimeControl tc = new TimeControl();
        TimeControlData tcd = new TimeControlData();
        tcd.setTimeControl(60000, 0, 0);
        tc.setTimeControl(tcd);
        tc.setCurrentMove(1, true, 60000, 60000);
        long t = GameClock.now();
        tc.startTimer(t);
        assertEquals(60000 - 1500, tc.getRemainingTime(true, t + 1500));
    }
}
