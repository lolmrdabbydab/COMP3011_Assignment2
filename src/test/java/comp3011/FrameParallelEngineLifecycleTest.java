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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import comp3011.PlaybackDriver.FrameRecord;

// -= Tests =-
// Seeking, failures, shutdown & back-pressure of the frame-parallel engine, through its public interface
class FrameParallelEngineLifecycleTest {

    // -= Variables =-
    private static final int WORKERS = 4;
    private static final int FRAMES_PER_SEEK = 10;
    private static final int FAILING_FRAME = 5;
    // Forward, back, repeated & back to the start, each landing mid-playback
    private static final long[] SEEK_TARGETS_US = {
            3_000_000, 1_000_000, 1_000_000, 8_000_000, 0, 5_500_000, 2_000_000, 9_000_000, 4_000_000, 4_100_000,
            6_000_000, 500_000, 7_000_000, 7_000_000, 0};

    @TempDir
    static Path tempDir;

    private static File clip;
    private static List<FrameProcessor> effects;

    @BeforeAll
    static void writeClip() throws Exception {
        clip = SyntheticClip.write(tempDir, 640, 360, 240);
        effects = FrameAccuracyTest.effectStack("nsfwyvdjmbpnsfwyvdjmbp");
    }

    // -= Seek =-
    // Every seek must show exactly what the original shows from that position, never an older frame
    @Test
    void seekShowsTheSameFramesAsTheSingleThreadedEngine() throws Exception {
        List<List<FrameRecord>> singleThreaded =
                framesAfterEachSeek(new SingleThreadedEngine<>(effects, PixelChecksumConverterStub::new));
        List<List<FrameRecord>> frameParallel = framesAfterEachSeek(newEngine(effects));

        assertEquals(singleThreaded, frameParallel);
    }

    // Undrained audio decoded ahead of a seek belongs to the old position, so it must be dropped
    @Test
    void audioFromBeforeASeekIsNeverHandedOut() throws Exception {
        try (FrameParallelEngine<Long> engine = newEngine(effects)) {
            engine.open(clip, 0);
            for (int index = 0; index < 24; index++) {
                PlaybackDriver.nextFrame(engine);
            }
            engine.seek(8_000_000);
            PlaybackDriver.nextFrame(engine);

            List<Long> audioTimestampsUs = new ArrayList<>();
            engine.drainAudio(packet -> audioTimestampsUs.add(packet.timestampUs()));

            assertFalse(audioTimestampsUs.isEmpty(), "no audio was decoded after the seek");
            assertEquals(List.of(), audioTimestampsUs.stream().filter(timestampUs -> timestampUs < 7_000_000).toList(),
                    "audio from before the seek was handed out");
        }
    }

    // -= Failures =-
    // A worker's exception must surface where the model can show it, not die silently w/ the thread
    @Test
    void effectFailureReachesThePoller() throws Exception {
        try (FrameParallelEngine<Long> engine = newEngine(List.of(new FailingFrameProcessorStub(FAILING_FRAME)))) {
            engine.open(clip, 0);

            Exception failure = assertThrows(Exception.class, () -> {
                while (PlaybackDriver.nextFrame(engine) != null) {
                    Thread.onSpinWait();
                }
            });

            assertEquals(FailingFrameProcessorStub.MESSAGE, failure.getMessage());
        }
        assertEquals(List.of(), liveEngineThreads());
    }

    // -= Shutdown =-
    // Re-opening (restart after finish) & closing twice (window close) must never leave threads behind
    @Test
    void closeStopsEveryEngineThread() throws Exception {
        FrameParallelEngine<Long> engine = newEngine(effects);
        engine.close();
        for (int cycle = 0; cycle < 10; cycle++) {
            engine.open(clip, cycle * 500_000L);
            for (int index = 0; index < 5; index++) {
                PlaybackDriver.nextFrame(engine);
            }
            engine.close();
            engine.close();

            assertEquals(List.of(), liveEngineThreads(), "engine threads still alive after close, cycle " + cycle);
        }
    }

    // -= Back-pressure =-
    // While paused nobody polls; decoding must stop at the buffer pool instead of filling memory
    @Test
    void decodeAheadStopsWhenNobodyPolls() throws Exception {
        try (FrameParallelEngine<Long> engine = newEngine(effects)) {
            engine.open(clip, 0);
            Thread.sleep(1_000);

            int framesReadyAtOnce = 0;
            while (engine.pollFrame() != null) {
                framesReadyAtOnce++;
            }

            assertTrue(framesReadyAtOnce > 0, "nothing was decoded ahead during the pause");
            assertTrue(framesReadyAtOnce <= FrameParallelEngine.bufferCount(WORKERS),
                    framesReadyAtOnce + " frames were decoded ahead of a poller that never came");
        }
    }

    // -= Helpers =-
    private static FrameParallelEngine<Long> newEngine(List<FrameProcessor> frameProcessors) {
        return new FrameParallelEngine<>(frameProcessors, PixelChecksumConverterStub::new, WORKERS);
    }

    // Seeks mid-playback, keeping the first frames shown after each seek
    private static List<List<FrameRecord>> framesAfterEachSeek(PlaybackEngine<Long> engine) throws Exception {
        try (engine) {
            engine.open(clip, 0);
            PlaybackDriver.nextFrame(engine);
            List<List<FrameRecord>> framesPerSeek = new ArrayList<>();
            for (long targetUs : SEEK_TARGETS_US) {
                engine.seek(targetUs);
                List<FrameRecord> frames = new ArrayList<>();
                for (int index = 0; index < FRAMES_PER_SEEK; index++) {
                    FrameRecord frame = PlaybackDriver.nextFrame(engine);
                    if (frame == null) {
                        break;
                    }
                    frames.add(frame);
                }
                framesPerSeek.add(frames);
            }
            return framesPerSeek;
        }
    }

    private static List<String> liveEngineThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(Thread::isAlive)
                .map(Thread::getName)
                .filter(name -> name.startsWith("frame-"))
                .toList();
    }
}
