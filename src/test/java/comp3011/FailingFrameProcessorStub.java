/*
 * Created for Adelaide University COMP3011 Assignment 2.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import org.bytedeco.javacv.Frame;

// Throws on one chosen frame, so tests can watch a worker's failure travel to the polling thread
final class FailingFrameProcessorStub extends FrameProcessor {

    // -= Variables =-
    static final String MESSAGE = "FailingFrameProcessorStub failed on purpose";

    private final int failingFrameNumber;

    FailingFrameProcessorStub(int failingFrameNumber) {
        this.failingFrameNumber = failingFrameNumber;
    }

    // -= Functions =-
    @Override
    public void process(Frame frame, InfoFrame info) throws Exception {
        if (info.frameNumber() == failingFrameNumber) {
            throw new Exception(MESSAGE);
        }
    }
}
