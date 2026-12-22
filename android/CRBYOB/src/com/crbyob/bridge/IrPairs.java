package com.crbyob.bridge;

import java.util.concurrent.TimeUnit;

/**
 * Lockstep pairing of the left and right IR streams. Creality Scan needs the two frames of one exposure together,
 * but each IR sender takes frames from its own capture queue, which drops its oldest frame when the link is slow,
 * so on their own the two streams lose different exposures. Each sender therefore decides on a frame only after
 * the other has taken a frame at or past the same moment: both decide on the same knowledge, and a frame that
 * either queue dropped is skipped by both. The two senders never both wait: the one at the earlier frame
 * finds the other already at or past it.
 * Frames match within half a frame period: without pts_timestamps a frame's tsUs is when the phone received it,
 * and the left and right frames of one exposure arrive a few ms apart.
 */
final class IrPairs {
    /** Timestamps remembered per side. */
    static final int SEEN_MAX = 64;
    /** How long a sender waits for the other to reach the same moment before it sends alone and marks the other stalled. */
    static final long PAIR_WAIT_MS = 500;

    private static final class Side {
        /** The side has a stream running. */
        boolean active;
        /** Timestamps (tsUs) of the frames this side has taken: a ring of the last n, next is where the next goes. */
        final long[] seen = new long[SEEN_MAX];
        int n, next;
        /**
         * The other side waited PAIR_WAIT_MS for this one in vain. Not waited for again until it takes a frame, so a
         * dead camera does not hold the live one to one frame per PAIR_WAIT_MS.
         */
        boolean stalled;

        void clear() {
            n = next = 0;
            stalled = false;
        }

        void add(long tsUs) {
            seen[next] = tsUs;
            next = (next + 1) % SEEN_MAX;
            if (n < SEEN_MAX) n++;
        }

        /** Only when n > 0. */
        long newest() {
            return seen[(next + SEEN_MAX - 1) % SEEN_MAX];
        }

        boolean has(long tsUs, long tol) {
            for (int i = 0; i < n; i++) if (Math.abs(seen[i] - tsUs) <= tol) return true;
            return false;
        }
    }

    private final Side[] sides = {new Side(), new Side()};

    /** Marks side (0 IR / IR_LEFT, 1 IR_RIGHT) as streaming; call once its capture runs. */
    synchronized void join(int side) {
        set(side, true);
    }

    /** Marks side as stopped, so the other side no longer waits for it. */
    synchronized void leave(int side) {
        set(side, false);
    }

    private void set(int side, boolean active) {
        sides[side].active = active;
        sides[side].clear();
        notifyAll();
    }

    /**
     * Whether side sends the frame taken at tsUs: the other side must have the frame of that moment too. Blocks
     * until the other side has reached the moment, at most PAIR_WAIT_MS. With the other side not streaming, or
     * stalled, the frame is sent. Taking a frame clears this side's stall.
     */
    synchronized boolean admit(int side, long tsUs, int fps) throws InterruptedException {
        long tol = 1_000_000L / Math.max(fps, 1) / 2;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PAIR_WAIT_MS);
        sides[side].stalled = false;
        sides[side].add(tsUs);
        notifyAll();
        Side other = sides[1 - side];
        while (true) {
            if (!other.active || other.stalled) return true;
            if (other.n > 0 && other.newest() + tol >= tsUs) return other.has(tsUs, tol);
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                other.stalled = true;
                return true;
            }
            TimeUnit.NANOSECONDS.timedWait(this, left);
        }
    }
}
