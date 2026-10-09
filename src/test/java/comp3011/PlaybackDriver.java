/*
 * Created for Adelaide University COMP3011 Assignment 2.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

// Drives a PlaybackEngine like VideoPlayerModel does, minus the clock: poll until a frame or end of media
final class PlaybackDriver {

    // -= Variables =-
    record FrameRecord(int frameNumber, long timestampUs, long checksum) {
    }

    private static final long TIMEOUT_NS = 60_000_000_000L;

    private PlaybackDriver() {
    }

    // -= Functions =-
    // Null at end of media; a stalled engine fails the test instead of hanging the build
    static FrameRecord nextFrame(PlaybackEngine<Long> engine) throws Exception {
        long deadline = System.nanoTime() + TIMEOUT_NS;
        while (true) {
            PlaybackEngine.DecodedFrame<Long> frame = engine.pollFrame();
            if (frame != null) {
                return new FrameRecord(frame.frameNumber(), frame.timestampUs(), frame.image());
            }
            if (engine.isEndOfMedia()) {
                return null;
            }
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Engine produced no frame for 60 s: stalled or deadlocked");
            }
            Thread.sleep(1);
        }
    }

    static List<FrameRecord> playToEnd(PlaybackEngine<Long> engine, File clip) throws Exception {
        engine.open(clip, 0);
        List<FrameRecord> frames = new ArrayList<>();
        for (FrameRecord frame = nextFrame(engine); frame != null; frame = nextFrame(engine)) {
            frames.add(frame);
        }
        return frames;
    }
}
