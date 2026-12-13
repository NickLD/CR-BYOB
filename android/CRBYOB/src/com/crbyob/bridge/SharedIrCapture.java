package com.crbyob.bridge;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * One UVC stream that carries both IR cameras, told apart by the first SCR byte of each frame's payload header
 * (the Sermoon S1: 0xA2 left, 0xA3 right, as libOrbbecSDK's SermoonIRFrameRawDataCallback reads them). One capture
 * runs while either camera's RTSP session does, and each session gets only its own camera's frames.
 */
final class SharedIrCapture {
    private final FrameSource cap;
    private final UsbDesc.Profile p;
    private final Map<Integer, SharedIrCapture> registry;
    private final int key;
    private final Map<Integer, Cam> cams = new HashMap<>();
    private final Thread pump;
    private volatile boolean closed;
    /** Frames of a camera no session has open (the other camera while only one streams). */
    volatile long otherFrames;

    private SharedIrCapture(FrameSource cap, UsbDesc.Profile p, Map<Integer, SharedIrCapture> registry, int key) {
        this.cap = cap;
        this.p = p;
        this.registry = registry;
        this.key = key;
        pump = new Thread(this::pumpLoop, "ir-split-" + key);
    }

    /**
     * Opens camera tag on the shared capture for node key, starting the capture (make) if none runs. Both cameras
     * must use the same mode, since it's one UVC stream.
     */
    static Cam open(Map<Integer, SharedIrCapture> registry, int key, int tag, UsbDesc.Profile p, int depth,
                    Callable<FrameSource> make) throws Exception {
        synchronized (registry) {
            SharedIrCapture s = registry.get(key);
            if (s != null && !s.p.key().equals(p.key())) {
                throw new IOException("the other IR camera on this stream runs " + s.p.key() + ", asked " + p.key());
            }
            if (s == null) {
                FrameSource c = make.call();
                try {
                    c.start();
                } catch (Exception e) {
                    c.close();
                    throw e;
                }
                s = new SharedIrCapture(c, p, registry, key);
                registry.put(key, s);
                s.pump.start();
            }
            synchronized (s) {
                if (s.cams.containsKey(tag)) throw new IOException(String.format("IR camera %02x already open", tag));
                Cam c = s.new Cam(tag, Math.max(2, depth));
                s.cams.put(tag, c);
                BLog.log("ir_split_open", "node", key, "camera", String.format("%02x", tag), "profile", p.key(),
                        "open", s.cams.size());
                return c;
            }
        }
    }

    private void pumpLoop() {
        try {
            while (!closed) {
                UvcCapture.Frame f = cap.take(500);
                if (f == null) continue;
                Cam c;
                synchronized (this) {
                    c = cams.get(f.meta);
                }
                if (c == null) {
                    otherFrames++;
                    cap.release(f);
                } else {
                    c.offer(f);
                }
            }
        } catch (InterruptedException ignored) {
        }
    }

    private void detach(Cam c) {
        synchronized (registry) {
            boolean last;
            synchronized (this) {
                cams.remove(c.tag, c);
                last = cams.isEmpty();
            }
            c.drain();
            BLog.log("ir_split_close", "node", key, "camera", String.format("%02x", c.tag), "other_frames", otherFrames,
                    "last", last);
            if (!last) return;
            registry.remove(key, this);
            closed = true;
            pump.interrupt();
            try {
                pump.join(2000);
            } catch (InterruptedException ignored) {
            }
            SessionStats.cur.uvcErrors.addAndGet(cap.uvcErrors());
            cap.close();
        }
    }

    /** One camera's view of the shared capture: its own frame queue, oldest dropped when the sender falls behind. */
    final class Cam implements FrameSource {
        final int tag;
        private final int depth;
        private final ArrayDeque<UvcCapture.Frame> q = new ArrayDeque<>();
        private long captured, drops;
        private boolean done;

        Cam(int tag, int depth) {
            this.tag = tag;
            this.depth = depth;
        }

        void offer(UvcCapture.Frame f) {
            UvcCapture.Frame old = null;
            synchronized (q) {
                if (done) {
                    old = f;
                } else {
                    captured++;
                    if (q.size() >= depth) {
                        old = q.pollFirst();
                        drops++;
                    }
                    q.addLast(f);
                    q.notifyAll();
                }
            }
            if (old != null) cap.release(old);
        }

        void drain() {
            synchronized (q) {
                done = true;
                for (UvcCapture.Frame f : q) cap.release(f);
                q.clear();
                q.notifyAll();
            }
        }

        /** Other-camera frames seen so far on the shared stream. */
        long otherFrames() { return otherFrames; }

        @Override public void start() { }

        @Override public UvcCapture.Frame take(long timeoutMs) throws InterruptedException {
            long end = System.currentTimeMillis() + timeoutMs;
            synchronized (q) {
                while (q.isEmpty()) {
                    long left = end - System.currentTimeMillis();
                    if (left <= 0 || done) return null;
                    q.wait(left);
                }
                return q.pollFirst();
            }
        }

        @Override public void release(UvcCapture.Frame f) {
            if (f != null) cap.release(f);
        }

        @Override public long framesCaptured() {
            synchronized (q) { return captured; }
        }

        @Override public long framesDroppedQueue() {
            synchronized (q) { return drops; }
        }

        /** Counted once for the shared capture when it closes. */
        @Override public long uvcErrors() { return 0; }

        @Override public void close() {
            detach(this);
        }
    }
}
