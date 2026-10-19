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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// -= Tests =-
// Integration test (mvn verify): the frame-parallel player keeps real time w/ more effects than the original
class PlayerLoadComparisonIT {

    // -= Variables =-
    private static final double REAL_TIME_FPS = SyntheticClip.FRAME_RATE;
    // Same size as the trailer, so each effect costs what it costs during real playback
    private static final int WIDTH = 1920;
    private static final int HEIGHT = 800;
    private static final int FRAME_COUNT = 96;
    private static final String ONE_OF_EACH = "nsfwyvdjmbp";
    private static final int MAX_STACK_SIZE = 110;
    private static final String WORKERS_PROPERTY = "videoplayer.workers";

    @TempDir
    static Path tempDir;

    // -= Load comparison =-
    // Grows the stack until the original falls behind, then checks the new engine still keeps up there
    @Test
    void frameParallelEngineKeepsRealTimeWhereTheOriginalFallsBehind() throws Exception {
        File clip = SyntheticClip.write(tempDir, WIDTH, HEIGHT, FRAME_COUNT);
        int workers = workerCount();
        int cores = Runtime.getRuntime().availableProcessors();
        warmUp(clip, workers);

        StringBuilder table = new StringBuilder(String.format(
                "%n%dx%d, %d frames, %d cores, %d workers; real time = %.3f fps%n"
                        + "Effects  single-threaded fps  frame-parallel fps  ratio%n",
                WIDTH, HEIGHT, FRAME_COUNT, cores, workers, REAL_TIME_FPS));
        double singleThreadedFps = Double.MAX_VALUE;
        double frameParallelFps = 0;
        int stackSize = 0;
        while (singleThreadedFps >= REAL_TIME_FPS && stackSize < MAX_STACK_SIZE) {
            stackSize += ONE_OF_EACH.length();
            List<FrameProcessor> effects =
                    FrameAccuracyTest.effectStack(ONE_OF_EACH.repeat(stackSize / ONE_OF_EACH.length()));
            singleThreadedFps = framesPerSecond(new SingleThreadedEngine<>(effects, PixelChecksumConverterStub::new),
                    clip);
            frameParallelFps = framesPerSecond(
                    new FrameParallelEngine<>(effects, PixelChecksumConverterStub::new, workers), clip);
            table.append(String.format("%7d  %19.1f  %18.1f  %5.2fx%n",
                    stackSize, singleThreadedFps, frameParallelFps, frameParallelFps / singleThreadedFps));
        }
        System.out.print(table);

        assertTrue(singleThreadedFps < REAL_TIME_FPS,
                "the original kept real time even at " + MAX_STACK_SIZE + " effects, so nothing was compared" + table);
        if (cores >= 3) {
            assertTrue(frameParallelFps >= REAL_TIME_FPS, "at " + stackSize
                    + " effects the original fell behind real time and so did the frame-parallel engine" + table);
        } else {
            // One or two cores leave too little for parallel work; the new engine must not be slower
            assertTrue(frameParallelFps >= 0.9 * singleThreadedFps,
                    "the frame-parallel engine was slower than the original on " + cores + " cores" + table);
        }
    }

    // -= Helpers =-
    // Plays every frame as fast as the engine allows; wall time includes opening & effect set-up
    private static double framesPerSecond(PlaybackEngine<Long> engine, File clip) throws Exception {
        try (engine) {
            long startNs = System.nanoTime();
            int frames = PlaybackDriver.playToEnd(engine, clip).size();
            double seconds = (System.nanoTime() - startNs) / 1e9;
            assertEquals(FRAME_COUNT, frames, "every frame of the clip should play");
            return frames / seconds;
        }
    }

    // One untimed pass of each engine, so neither is billed for JIT compilation
    private static void warmUp(File clip, int workers) throws Exception {
        List<FrameProcessor> effects = FrameAccuracyTest.effectStack(ONE_OF_EACH);
        framesPerSecond(new SingleThreadedEngine<>(effects, PixelChecksumConverterStub::new), clip);
        framesPerSecond(new FrameParallelEngine<>(effects, PixelChecksumConverterStub::new, workers), clip);
    }

    // Same property as the player, so a sweep or a "can it fail" run can force any worker count
    private static int workerCount() {
        String value = System.getProperty(WORKERS_PROPERTY);
        return value == null || value.trim().equals("auto")
                ? FrameParallelEngine.defaultWorkerCount()
                : Integer.parseInt(value.trim());
    }
}
