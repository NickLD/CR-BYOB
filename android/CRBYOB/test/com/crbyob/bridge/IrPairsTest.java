package com.crbyob.bridge;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

/** Left and right IR frames go out only in pairs, whichever side's queue lost a frame. */
public class IrPairsTest {
    private static final int FPS = 50;
    private static final long PERIOD = 20_000;

    private static long ts(int i) {
        return 5_000_000L + i * PERIOD;
    }

    /** Timestamps of frames 0..count-1 that keep accepts, offsetUs later. */
    private static long[] frames(int count, IntPredicate keep, long offsetUs) {
        return IntStream.range(0, count).filter(keep).mapToLong(i -> ts(i) + offsetUs).toArray();
    }

    private static List<Long> list(long[] ts) {
        List<Long> out = new ArrayList<>();
        for (long t : ts) out.add(t);
        return out;
    }

    private static boolean[] sender(IrPairs pairs, int side, long[] ts, long pauseMs) throws Exception {
        boolean[] ok = new boolean[ts.length];
        for (int i = 0; i < ts.length; i++) {
            Thread.sleep(pauseMs);
            ok[i] = pairs.admit(side, ts[i], FPS);
        }
        return ok;
    }

    /** Runs the two senders on their own threads, each pausing before every call; returns each side's answers. */
    private static boolean[][] run(long[] left, long leftPauseMs, long[] right, long rightPauseMs) throws Exception {
        IrPairs pairs = new IrPairs();
        pairs.join(0);
        pairs.join(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<boolean[]> l = pool.submit(() -> sender(pairs, 0, left, leftPauseMs));
            Future<boolean[]> r = pool.submit(() -> sender(pairs, 1, right, rightPauseMs));
            return new boolean[][]{l.get(30, TimeUnit.SECONDS), r.get(30, TimeUnit.SECONDS)};
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<Long> pick(long[] ts, boolean[] ok, boolean want) {
        List<Long> out = new ArrayList<>();
        for (int i = 0; i < ts.length; i++) if (ok[i] == want) out.add(ts[i]);
        return out;
    }

    private static <T> Future<T> later(ExecutorService pool, long delayMs, Callable<T> what) {
        return pool.submit(() -> {
            Thread.sleep(delayMs);
            return what.call();
        });
    }

    @Test
    public void aSideAloneSendsEverything() throws Exception {
        IrPairs pairs = new IrPairs();
        pairs.join(0);
        for (int i = 0; i < 10; i++) assertTrue(pairs.admit(0, ts(i), FPS));
        pairs.join(1);
        pairs.leave(1);
        for (int i = 10; i < 20; i++) assertTrue(pairs.admit(0, ts(i), FPS));
    }

    @Test
    public void aLaggingSideGetsTheSameAnswers() throws Exception {
        long[] all = frames(40, i -> true, 0);
        boolean[][] ok = run(all, 2, all, 0);
        assertArrayEquals(ok[0], ok[1]);
        for (boolean b : ok[0]) assertTrue(b);
    }

    @Test
    public void aFrameOneSideLostIsSkippedByTheOther() throws Exception {
        long[] left = frames(30, i -> true, 0);
        // the right queue lost every third frame; the last frame is kept so nobody waits at the end
        long[] right = frames(30, i -> i % 3 != 1, 0);
        boolean[][] ok = run(left, 1, right, 0);
        assertEquals(list(frames(30, i -> i % 3 == 1, 0)), pick(left, ok[0], false));
        assertEquals(pick(left, ok[0], true), pick(right, ok[1], true));
        assertEquals(20, pick(right, ok[1], true).size());
    }

    @Test
    public void arrivalTimesAFewMsApartStillPair() throws Exception {
        // without scanner timestamps the right frame of an exposure reaches the phone 3 ms after the left one
        long[] left = frames(30, i -> true, 0);
        long[] right = frames(30, i -> i % 3 != 1, 3_000);
        boolean[][] ok = run(left, 1, right, 0);
        assertEquals(list(frames(30, i -> i % 3 == 1, 0)), pick(left, ok[0], false));
        assertEquals(20, pick(left, ok[0], true).size());
        assertEquals(20, pick(right, ok[1], true).size());
    }

    @Test
    public void aSilentOtherSideIsWaitedForThenIgnored() throws Exception {
        IrPairs pairs = new IrPairs();
        pairs.join(0);
        pairs.join(1);
        long t0 = System.nanoTime();
        assertTrue(pairs.admit(0, ts(0), FPS));
        long waitedMs = (System.nanoTime() - t0) / 1_000_000;
        assertTrue("waited " + waitedMs + " ms", waitedMs >= IrPairs.PAIR_WAIT_MS - 50);
        assertTrue("waited " + waitedMs + " ms", waitedMs < IrPairs.PAIR_WAIT_MS + 400);
    }

    @Test
    public void aStalledSideIsNotWaitedForUntilItTakesAFrame() throws Exception {
        IrPairs pairs = new IrPairs();
        pairs.join(0);
        pairs.join(1);
        assertTrue("the right side never took a frame", pairs.admit(0, ts(0), FPS));
        long t0 = System.nanoTime();
        for (int i = 1; i < 6; i++) assertTrue(pairs.admit(0, ts(i), FPS));
        long waitedMs = (System.nanoTime() - t0) / 1_000_000;
        assertTrue("waited " + waitedMs + " ms for a stalled side", waitedMs < IrPairs.PAIR_WAIT_MS / 2);
        // the right side takes a frame again, so the left one waits for it again
        assertTrue(pairs.admit(1, ts(5), FPS));
        t0 = System.nanoTime();
        assertTrue(pairs.admit(0, ts(6), FPS));
        waitedMs = (System.nanoTime() - t0) / 1_000_000;
        assertTrue("waited " + waitedMs + " ms", waitedMs >= IrPairs.PAIR_WAIT_MS - 50);
    }

    @Test
    public void aRestartedSideStartsAfreshAndLeavingEndsTheWait() throws Exception {
        IrPairs pairs = new IrPairs();
        ExecutorService pool = Executors.newFixedThreadPool(1);
        try {
            // the right side streams alone, then restarts: what it took before is forgotten
            pairs.join(1);
            assertTrue(pairs.admit(1, ts(10), FPS));
            pairs.leave(1);
            pairs.join(1);
            pairs.join(0);
            Future<Boolean> right = later(pool, 20, () -> pairs.admit(1, ts(11), FPS));
            assertFalse("the right side took ts(10) before its restart", pairs.admit(0, ts(10), FPS));
            right.get(5, TimeUnit.SECONDS);
            // a side waiting for its partner is released as soon as the other side leaves
            long t0 = System.nanoTime();
            Future<Boolean> leave = later(pool, 50, () -> {
                pairs.leave(1);
                return true;
            });
            assertTrue(pairs.admit(0, ts(20), FPS));
            long waitedMs = (System.nanoTime() - t0) / 1_000_000;
            leave.get(5, TimeUnit.SECONDS);
            assertTrue("waited " + waitedMs + " ms", waitedMs < IrPairs.PAIR_WAIT_MS / 2);
        } finally {
            pool.shutdownNow();
        }
    }
}
