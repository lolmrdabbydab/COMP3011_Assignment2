/*
 * Created for Adelaide University COMP3011 Assignment 2.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import org.bytedeco.javacv.Frame;

// Hands processed frames to the JavaFX thread strictly in decode order; every method holds this monitor's lock
final class ReorderBuffer<T> {

    // -= Variables =-
    // Workers finish out of order, so ready frames wait here keyed by decode sequence
    private final Map<Long, FrameParallelEngine.ReadyFrame<T>> readyFrames = new HashMap<>();
    private final Consumer<Frame> releaseBuffer;
    private long generation;
    private long nextSequence;
    // Sequence count once the decoder hits the end of the media; -1 until then
    private long endSequence = -1;

    ReorderBuffer(Consumer<Frame> releaseBuffer) {
        this.releaseBuffer = releaseBuffer;
    }

    // -= Functions =-
    // A frame from before the latest seek never reaches the screen; its buffer goes straight back
    synchronized void offer(FrameParallelEngine.ReadyFrame<T> frame) {
        if (frame.generation() != generation) {
            releaseBuffer.accept(frame.buffer());
            return;
        }
        readyFrames.put(frame.sequence(), frame);
    }

    // Non-blocking: null until the next frame in sequence is ready, so the JavaFX thread never waits
    synchronized FrameParallelEngine.ReadyFrame<T> takeNext() {
        FrameParallelEngine.ReadyFrame<T> frame = readyFrames.remove(nextSequence);
        if (frame != null) {
            nextSequence++;
        }
        return frame;
    }

    synchronized boolean isCurrent(long frameGeneration) {
        return frameGeneration == generation;
    }

    synchronized void markEnd(long endGeneration, long frameCount) {
        if (endGeneration == generation) {
            endSequence = frameCount;
        }
    }

    synchronized boolean isEndOfMedia() {
        return endSequence >= 0 && nextSequence >= endSequence;
    }

    // Starts a new generation & frees every buffer still holding a frame from before it
    synchronized void reset(long newGeneration) {
        generation = newGeneration;
        nextSequence = 0;
        endSequence = -1;
        readyFrames.values().forEach(frame -> releaseBuffer.accept(frame.buffer()));
        readyFrames.clear();
    }
}
