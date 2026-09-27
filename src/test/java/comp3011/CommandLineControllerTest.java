/*
 * Created for Adelaide University COMP3011 Assignment 2.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import static comp3011.FrameProcessorOption.BLACK_AND_WHITE;
import static comp3011.FrameProcessorOption.BLEED;
import static comp3011.FrameProcessorOption.DUST;
import static comp3011.FrameProcessorOption.FLICKER;
import static comp3011.FrameProcessorOption.JITTER;
import static comp3011.FrameProcessorOption.MOTTLE;
import static comp3011.FrameProcessorOption.NUMBER;
import static comp3011.FrameProcessorOption.PEPPER;
import static comp3011.FrameProcessorOption.SCRATCH;
import static comp3011.FrameProcessorOption.VIGNETTE;
import static comp3011.FrameProcessorOption.YELLOW;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// -= Tests =-
// Regression tests for the command-line spec in the Assignment 2 brief (Specification Part 1)
class CommandLineControllerTest {

    // -= Variables =-
    @TempDir
    Path tempDir;

    private String videoPath;

    // Parser checks the video file exists, so every test gets a real (empty) one
    @BeforeEach
    void createVideoFile() throws IOException {
        videoPath = Files.createFile(tempDir.resolve("movie.mp4")).toString();
    }

    private CommandLineController parse(String... args) {
        return new CommandLineController(args);
    }

    // -= Help text =-
    // Expected text copied from the brief; descriptions align at column 25 like the original Options block
    @Test
    void helpTextMatchesTheBriefExactly() {
        List<String> expected = List.of(
                "Usage: VideoPlayer [options] [video-file]",
                "",
                "Options:",
                "  -h, --help         Show this help message",
                "  -a, --audio        Play audio",
                "  -x, --maximise     Open the player maximised",
                "  -1, --monitor-1    Open the player on display 1",
                "  -2, --monitor-2    Open the player on display 2",
                "",
                "Frame processors:",
                "  -n, --number-frames    Render the frame number onto each frame",
                "  -s, --scratch-frames   Render vertical film scratches",
                "  -f, --flicker-frames   Randomly dim frames",
                "  -w, --black-and-white  Convert frames to black and white",
                "  -y, --yellow-frames    Apply a warmer colour temperature",
                "  -v, --vignette-frames  Darken the frame edges",
                "  -d, --dust-frames      Render dust and hair marks",
                "  -j, --jitter-frames    Randomly displace frames by a few pixels",
                "  -m, --mottle-frames    Add cloudy emulsion mottling",
                "  -b, --bleed-frames     Bleed light into frames",
                "  -p, --pepper-frames    Pepper frames with dark spots/blotches",
                "",
                "Frame processors are applied in command-line order and may be repeated.",
                "Example: -nssnfwyvdjmbp numbers, scratches twice, numbers again, flickers,",
                "converts, warms, vignettes, dusts, jitters, mottles, bleeds, then peppers.");

        assertEquals(expected, CommandLineController.helpLines());
    }

    // -= Effect parsing =-
    // The brief's four equivalent commands must all yield the same ordered effect list
    @Test
    void briefEquivalentCommandsProduceTheSameEffects() {
        List<FrameProcessorOption> expected = List.of(JITTER, FLICKER, DUST, DUST, NUMBER);

        assertEquals(expected, parse("--jitter-frames", "--flicker-frames", "--dust-frames", "--dust-frames",
                "--number-frames", videoPath).getFrameProcessorOptions());
        assertEquals(expected, parse("-j", "-f", "-d", "-d", "-n", videoPath).getFrameProcessorOptions());
        assertEquals(expected, parse("-jfddn", videoPath).getFrameProcessorOptions());
        assertEquals(expected, parse("-jf", "--dust-frames", "-d", "--number-frames", videoPath)
                .getFrameProcessorOptions());
    }

    // The help text's own stacked example keeps command-line order & repeats
    @Test
    void helpExampleStackKeepsOrderAndRepeats() {
        CommandLineController commandLine = parse("-nssnfwyvdjmbp", videoPath);

        assertEquals(List.of(NUMBER, SCRATCH, SCRATCH, NUMBER, FLICKER, BLACK_AND_WHITE, YELLOW, VIGNETTE, DUST,
                JITTER, MOTTLE, BLEED, PEPPER), commandLine.getFrameProcessorOptions());
        assertTrue(commandLine.shouldLaunchApplication());
    }

    // Effect letters stack w/ the original launch flags & long options in any order
    @Test
    void effectOptionsMixWithLaunchOptions() {
        CommandLineController commandLine = parse("-ajf", "-x", "--monitor-2", "--bleed-frames", videoPath);

        assertTrue(commandLine.isAudioRequested());
        assertTrue(commandLine.isMaximiseRequested());
        assertEquals(2, commandLine.getDisplayId());
        assertEquals(List.of(JITTER, FLICKER, BLEED), commandLine.getFrameProcessorOptions());
        assertNull(commandLine.getErrorMessage());
    }

    // No effect options -> plain playback, exactly like the original player
    @Test
    void noEffectOptionsMeansNoEffects() {
        CommandLineController commandLine = parse("-a", videoPath);

        assertEquals(List.of(), commandLine.getFrameProcessorOptions());
        assertTrue(commandLine.shouldLaunchApplication());
    }

    // -= Errors =-
    // One bad letter inside a stack rejects the whole argument w/ the original message format
    @Test
    void unknownStackedLetterIsRejected() {
        CommandLineController commandLine = parse("-nq", videoPath);

        assertEquals("Unknown option: -nq", commandLine.getErrorMessage());
        assertFalse(commandLine.shouldLaunchApplication());
        assertEquals(1, commandLine.getExitCode());
    }

    @Test
    void unknownLongOptionIsRejected() {
        CommandLineController commandLine = parse("--sepia-frames", videoPath);

        assertEquals("Unknown option: --sepia-frames", commandLine.getErrorMessage());
        assertFalse(commandLine.shouldLaunchApplication());
    }

    // -= Processor creation =-
    // Each option builds its own effect class, and repeats build separate instances
    @Test
    void everyOptionCreatesANewProcessorOfItsOwnClass() {
        assertInstanceOf(FrameNumberer.class, NUMBER.createFrameProcessor());
        assertInstanceOf(FrameScratcher.class, SCRATCH.createFrameProcessor());
        assertInstanceOf(FrameFlickerer.class, FLICKER.createFrameProcessor());
        assertInstanceOf(FrameBlackAndWhiter.class, BLACK_AND_WHITE.createFrameProcessor());
        assertInstanceOf(FrameYellower.class, YELLOW.createFrameProcessor());
        assertInstanceOf(FrameVignetter.class, VIGNETTE.createFrameProcessor());
        assertInstanceOf(FrameDuster.class, DUST.createFrameProcessor());
        assertInstanceOf(FrameJitterer.class, JITTER.createFrameProcessor());
        assertInstanceOf(FrameMottler.class, MOTTLE.createFrameProcessor());
        assertInstanceOf(FrameBleeder.class, BLEED.createFrameProcessor());
        assertInstanceOf(FramePepperer.class, PEPPER.createFrameProcessor());
        assertNotSame(DUST.createFrameProcessor(), DUST.createFrameProcessor());
    }
}
