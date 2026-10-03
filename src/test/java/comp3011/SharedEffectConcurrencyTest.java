/*
 * Created for Adelaide University COMP3011 Assignment 2.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.zip.CRC32;

import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.Frame;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

// -= Tests =-
// One effect instance reused by many threads or videos must draw only what the frame & video decide
class SharedEffectConcurrencyTest {

    // -= Variables =-
    // FrameDuster draws on every frame or on none, depending on the media name, & "movie" draws
    private static final String MEDIA_NAME = "movie";
    private static final int WIDTH = 640;
    private static final int HEIGHT = 360;
    // 300 frames span 5 of FrameMottler's 72-frame damage mask segments
    private static final int FRAME_COUNT = 300;
    private static final String PREVIOUS_MEDIA_NAME = "previous-video";
    private static final int PREVIOUS_WIDTH = 320;
    private static final int PREVIOUS_HEIGHT = 180;
    private static final double FRAME_RATE = 24.0;
    private static final int FRAME_DURATION_US = 41_667;
    private static final int THREAD_COUNT = 8;
    private static final int PARALLEL_PASSES = 3;
    private static final long JOIN_TIMEOUT_MS = 60_000;

    // -= Shared across threads =-
    // Same instance for both passes: a second instance would take a different static seed index
    @ParameterizedTest
    @EnumSource(FrameProcessorOption.class)
    void sharedInstanceDrawsTheSameFramesOnManyThreadsAsOnOne(FrameProcessorOption option) throws Exception {
        FrameProcessor effect = option.createFrameProcessor();
        effect.initialise(videoInfo(MEDIA_NAME, WIDTH, HEIGHT));

        long[] serialChecksums = processSerially(effect, WIDTH, HEIGHT, forwardOrder());
        assertTrue(changesAtLeastOneFrame(serialChecksums),
                option + " left every synthetic frame untouched, so this test would prove nothing for it");

        for (int pass = 1; pass <= PARALLEL_PASSES; pass++) {
            long[] parallelChecksums = processInParallel(effect, option, pass);
            assertEquals(List.of(), differentFrames(serialChecksums, parallelChecksums),
                    option + " drew different pixels when shared by " + THREAD_COUNT + " threads (pass " + pass + ")");
        }
    }

    // -= Shared across videos =-
    // Every re-open re-initialises the same instances, so nothing may leak in from the previous video
    @ParameterizedTest
    @EnumSource(FrameProcessorOption.class)
    void reinitialisedInstanceDrawsTheSameInAnyFrameOrder(FrameProcessorOption option) throws Exception {
        FrameProcessor effect = option.createFrameProcessor();
        effect.initialise(videoInfo(PREVIOUS_MEDIA_NAME, PREVIOUS_WIDTH, PREVIOUS_HEIGHT));
        // Ends on frame 0 so anything cached per frame range is left holding the previous video's start
        processSerially(effect, PREVIOUS_WIDTH, PREVIOUS_HEIGHT, reverseOrder());

        effect.initialise(videoInfo(MEDIA_NAME, WIDTH, HEIGHT));
        long[] forwardChecksums = processSerially(effect, WIDTH, HEIGHT, forwardOrder());
        long[] reverseChecksums = processSerially(effect, WIDTH, HEIGHT, reverseOrder());

        assertEquals(List.of(), differentFrames(reverseChecksums, forwardChecksums),
                option + " drew frames differently right after initialise for another video");
    }

    // -= Passes =-
    // Reference output: every frame in the given order on the test thread
    private long[] processSerially(FrameProcessor effect, int width, int height, int[] frameOrder) throws Exception {
        Frame workingFrame = newFrame(width, height);
        long[] checksums = new long[FRAME_COUNT];
        for (int frameNumber : frameOrder) {
            checksums[frameNumber] = processFrame(effect, workingFrame, frameNumber);
        }
        return checksums;
    }

    // Threads pull frames from a shuffled order, so neighbouring frames are processed at the same time
    private long[] processInParallel(FrameProcessor effect, FrameProcessorOption option, int pass) throws Exception {
        List<Integer> frameOrder = new ArrayList<>(IntStream.of(forwardOrder()).boxed().toList());
        Collections.shuffle(frameOrder, new Random(pass));

        long[] checksums = new long[FRAME_COUNT];
        AtomicInteger nextOrderIndex = new AtomicInteger();
        CountDownLatch startSignal = new CountDownLatch(1);
        Queue<Throwable> failures = new ConcurrentLinkedQueue<>();
        List<Thread> workers = new ArrayList<>();

        for (int workerIndex = 0; workerIndex < THREAD_COUNT; workerIndex++) {
            workers.add(Thread.ofPlatform().name(option + "-worker-" + workerIndex).start(() -> {
                Frame workingFrame = newFrame(WIDTH, HEIGHT);
                try {
                    startSignal.await();
                    for (int index = nextOrderIndex.getAndIncrement(); index < FRAME_COUNT;
                            index = nextOrderIndex.getAndIncrement()) {
                        int frameNumber = frameOrder.get(index);
                        checksums[frameNumber] = processFrame(effect, workingFrame, frameNumber);
                    }
                } catch (Throwable failure) {
                    failures.add(failure);
                }
            }));
        }

        startSignal.countDown();
        for (Thread worker : workers) {
            worker.join(JOIN_TIMEOUT_MS);
            assertFalse(worker.isAlive(), worker.getName() + " did not finish within " + JOIN_TIMEOUT_MS + " ms");
        }
        // join() gives the happens-before that makes every worker's checksum writes visible here
        assertEquals(List.of(), failures.stream().map(Throwable::toString).toList(),
                option + " threw while shared by " + THREAD_COUNT + " threads (pass " + pass + ")");
        return checksums;
    }

    // -= Frames =-
    private long processFrame(FrameProcessor effect, Frame workingFrame, int frameNumber) throws Exception {
        fillSyntheticPixels(workingFrame, frameNumber);
        effect.process(workingFrame, new InfoFrame(frameNumber, (long) frameNumber * FRAME_DURATION_US));
        return checksum(workingFrame);
    }

    private static Frame newFrame(int width, int height) {
        return new Frame(width, height, Frame.DEPTH_UBYTE, 3);
    }

    // Deterministic moving gradients that reach full brightness, so FrameBleeder's threshold (150) is crossed
    private static void fillSyntheticPixels(Frame frame, int frameNumber) {
        ByteBuffer pixels = (ByteBuffer) frame.image[0];
        int stride = frame.imageStride;
        for (int y = 0; y < frame.imageHeight; y++) {
            for (int x = 0; x < frame.imageWidth; x++) {
                int base = y * stride + x * 3;
                pixels.put(base, (byte) (x * 7 + y * 3 + frameNumber * 5));
                pixels.put(base + 1, (byte) (x * 3 + y * 11 + frameNumber * 2));
                pixels.put(base + 2, (byte) ((x ^ y) + frameNumber * 13));
            }
        }
    }

    private static long checksum(Frame frame) {
        CRC32 crc = new CRC32();
        crc.update(((ByteBuffer) frame.image[0]).duplicate().clear());
        return crc.getValue();
    }

    private static boolean changesAtLeastOneFrame(long[] processedChecksums) {
        Frame untouched = newFrame(WIDTH, HEIGHT);
        for (int frameNumber = 0; frameNumber < FRAME_COUNT; frameNumber++) {
            fillSyntheticPixels(untouched, frameNumber);
            if (checksum(untouched) != processedChecksums[frameNumber]) {
                return true;
            }
        }
        return false;
    }

    private static List<Integer> differentFrames(long[] expectedChecksums, long[] actualChecksums) {
        return IntStream.range(0, FRAME_COUNT)
                .filter(frameNumber -> expectedChecksums[frameNumber] != actualChecksums[frameNumber])
                .boxed()
                .toList();
    }

    private static int[] forwardOrder() {
        return IntStream.range(0, FRAME_COUNT).toArray();
    }

    private static int[] reverseOrder() {
        return IntStream.range(0, FRAME_COUNT).map(index -> FRAME_COUNT - 1 - index).toArray();
    }

    // Built by hand like SingleThreadedEngine does; totalVideoFrames & frameRate > 0 so no effect is a no-op
    private static InfoVideo videoInfo(String mediaName, int width, int height) {
        return new InfoVideo(
                mediaName,
                FRAME_COUNT,
                width,
                height,
                Frame.DEPTH_UBYTE,
                3,
                newFrame(width, height).imageStride,
                FRAME_RATE,
                (int) Math.round(FRAME_RATE),
                FRAME_DURATION_US,
                avutil.AV_PIX_FMT_BGR24);
    }
}
