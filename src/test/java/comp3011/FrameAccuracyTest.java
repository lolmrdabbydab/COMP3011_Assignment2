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

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import comp3011.PlaybackDriver.FrameRecord;

// -= Tests =-
// The frame-parallel engine must show exactly the frames the original single-threaded design shows, in order
class FrameAccuracyTest {

    // -= Variables =-
    private static final int FRAME_COUNT = 240;

    @TempDir
    static Path tempDir;

    private static File clip;
    private static List<FrameProcessor> effects;
    private static List<FrameRecord> singleThreadedFrames;

    // -= Reference run =-
    // 240 frames span 4 of FrameMottler's 72-frame mask segments; 22 effects = every effect twice
    @BeforeAll
    static void playClipOnTheOriginalEngine() throws Exception {
        clip = SyntheticClip.write(tempDir, 640, 360, FRAME_COUNT);
        effects = effectStack("nsfwyvdjmbpnsfwyvdjmbp");
        try (SingleThreadedEngine<Long> engine = new SingleThreadedEngine<>(effects, PixelChecksumConverterStub::new)) {
            singleThreadedFrames = PlaybackDriver.playToEnd(engine, clip);
        }
        assertEquals(FRAME_COUNT, singleThreadedFrames.size(), "the synthetic clip should decode every written frame");
    }

    // -= Frame accuracy =-
    // Same effect instances as the reference run: new instances would draw w/ different static seeds
    @ParameterizedTest
    @ValueSource(ints = {1, 4})
    void frameParallelEngineShowsEveryFrameExactlyLikeTheSingleThreadedEngine(int workers) throws Exception {
        try (FrameParallelEngine<Long> engine =
                new FrameParallelEngine<>(effects, PixelChecksumConverterStub::new, workers)) {
            assertEquals(singleThreadedFrames, PlaybackDriver.playToEnd(engine, clip));
        }
    }

    // -= Helpers =-
    static List<FrameProcessor> effectStack(String shortNames) {
        return shortNames.chars()
                .mapToObj(shortName -> FrameProcessorOption.fromShortName((char) shortName).orElseThrow())
                .map(FrameProcessorOption::createFrameProcessor)
                .toList();
    }
}
