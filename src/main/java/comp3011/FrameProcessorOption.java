/*
 * Created for Adelaide University COMP3011 Assignment 2.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import java.util.Arrays;
import java.util.Optional;
import java.util.function.Supplier;

// Every command-line selectable effect: one entry drives its parsing, help line & processor creation
public enum FrameProcessorOption {

    // -= Options =-
    // TO ADD AN EFFECT: write a FrameProcessor subclass, then add one entry here (help & parsing follow)
    NUMBER('n', "number-frames", "Render the frame number onto each frame", FrameNumberer::new),
    SCRATCH('s', "scratch-frames", "Render vertical film scratches", FrameScratcher::new),
    FLICKER('f', "flicker-frames", "Randomly dim frames", FrameFlickerer::new),
    BLACK_AND_WHITE('w', "black-and-white", "Convert frames to black and white", FrameBlackAndWhiter::new),
    YELLOW('y', "yellow-frames", "Apply a warmer colour temperature", FrameYellower::new),
    VIGNETTE('v', "vignette-frames", "Darken the frame edges", FrameVignetter::new),
    DUST('d', "dust-frames", "Render dust and hair marks", FrameDuster::new),
    JITTER('j', "jitter-frames", "Randomly displace frames by a few pixels", FrameJitterer::new),
    MOTTLE('m', "mottle-frames", "Add cloudy emulsion mottling", FrameMottler::new),
    BLEED('b', "bleed-frames", "Bleed light into frames", FrameBleeder::new),
    PEPPER('p', "pepper-frames", "Pepper frames with dark spots/blotches", FramePepperer::new);

    // -= Variables =-
    private final char shortName;
    private final String longName;
    private final String description;
    private final Supplier<FrameProcessor> processorFactory;

    FrameProcessorOption(char shortName, String longName, String description,
            Supplier<FrameProcessor> processorFactory) {
        this.shortName = shortName;
        this.longName = longName;
        this.description = description;
        this.processorFactory = processorFactory;
    }

    // -= Functions =-
    public static Optional<FrameProcessorOption> fromShortName(char shortName) {
        return Arrays.stream(values()).filter(option -> option.shortName == shortName).findFirst();
    }

    // Takes the long name w/o its leading "--", e.g. "dust-frames"
    public static Optional<FrameProcessorOption> fromLongName(String longName) {
        return Arrays.stream(values()).filter(option -> option.longName.equals(longName)).findFirst();
    }

    // New instance per call: repeated options each get their own processor & deterministic seed
    public FrameProcessor createFrameProcessor() {
        return processorFactory.get();
    }

    // Pads the long name so descriptions start at column 25, matching the original Options block
    public String helpLine() {
        return String.format("  -%c, %-19s%s", shortName, "--" + longName, description);
    }
}
