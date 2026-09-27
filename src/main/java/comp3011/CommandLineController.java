/*
 * Starter code supplied for Adelaide University COMP3011 Assignment 2.
 * Students are free to modify this file for assessment purposes.
 * 
 * Authors:
 *   1. Simon Ratcliffe, in collaboration with GPT-5.6 Terra
 *   2. Thai Le, a1919965
 *
 * Copyright 2026 Simon Ratcliffe
 */
package comp3011;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Created in the VideoPlayerApp's main function to receive and parse the video player's command-line arguments.
 *
 * <p>
 * Extracts the video file, supported launch options and the ordered frame processor
 * options (see {@link FrameProcessorOption}), reports invalid input
 * or help text, and exposes the resulting launch configuration via methods to the
 * {@link VideoPlayerApp}.
 * </p>
 */
public class CommandLineController {
    private final String[] args;
    // Ordered as typed, repeats kept; the model builds one processor per entry
    private final List<FrameProcessorOption> frameProcessorOptions = new ArrayList<>();

    private boolean helpRequested;
    private boolean audioRequested;
    private boolean maximiseRequested;
    private Integer displayId;
    private File videoFile;
    private String errorMessage;

    public CommandLineController(String[] args) {
        this.args = args.clone();
        parse();
        if (errorMessage != null) {
            System.out.println(errorMessage);
        }
        if (helpRequested) {
            printHelp();
        }
    }

    public File getVideoFile() {
        return videoFile;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public int getExitCode() {
        return errorMessage == null ? 0 : 1;
    }

    public Integer getDisplayId() {
        return displayId;
    }

    public boolean isAudioRequested() {
        return audioRequested;
    }

    public boolean isMaximiseRequested() {
        return maximiseRequested;
    }

    public boolean shouldLaunchApplication() {
        return errorMessage == null && videoFile != null;
    }

    public List<FrameProcessorOption> getFrameProcessorOptions() {
        return List.copyOf(frameProcessorOptions);
    }

    private void parse() {
        List<String> videoFiles = new ArrayList<>();
        for (String arg : args) {
            if (!arg.startsWith("-")) {
                videoFiles.add(arg);
            } else if (!parseOption(arg)) {
                errorMessage = "Unknown option: " + arg;
            }
        }

        if (videoFiles.size() > 1) {
            errorMessage = "Usage: VideoPlayer [options] [video-file]";
        } else if (videoFiles.size() == 1) {
            videoFile = new File(videoFiles.get(0));
            if (!videoFile.isFile()) {
                errorMessage = "File not found: " + videoFile.getPath();
                videoFile = null;
            }
        } else {
            if (!helpRequested) {
                errorMessage = "No video file specified.";
            }
        }
    }

    // "--name" is one long option; "-abc" is stacked short options, each letter applied in order
    private boolean parseOption(String arg) {
        if (arg.startsWith("--")) {
            return applyLongOption(arg.substring(2));
        }
        if (arg.length() == 1) {
            return false;
        }
        for (char shortName : arg.substring(1).toCharArray()) {
            if (!applyShortOption(shortName)) {
                return false;
            }
        }
        return true;
    }

    private boolean applyShortOption(char shortName) {
        switch (shortName) {
            case 'h' -> helpRequested = true;
            case 'a' -> audioRequested = true;
            case 'x' -> maximiseRequested = true;
            case '1' -> setDisplayId(1);
            case '2' -> setDisplayId(2);
            default -> {
                return addFrameProcessorOption(FrameProcessorOption.fromShortName(shortName));
            }
        }
        return true;
    }

    private boolean applyLongOption(String longName) {
        switch (longName) {
            case "help" -> helpRequested = true;
            case "audio" -> audioRequested = true;
            case "maximise" -> maximiseRequested = true;
            case "monitor-1" -> setDisplayId(1);
            case "monitor-2" -> setDisplayId(2);
            default -> {
                return addFrameProcessorOption(FrameProcessorOption.fromLongName(longName));
            }
        }
        return true;
    }

    // Anything not a launch flag must be a known effect, otherwise the option is rejected
    private boolean addFrameProcessorOption(Optional<FrameProcessorOption> option) {
        option.ifPresent(frameProcessorOptions::add);
        return option.isPresent();
    }

    private void setDisplayId(int displayId) {
        if (this.displayId != null && this.displayId != displayId) {
            errorMessage = "Only one display option can be used";
            return;
        }
        this.displayId = displayId;
    }

    private void printHelp() {
        helpLines().forEach(System.out::println);
    }

    // Lines kept separate from printing so the regression test can compare them to the brief
    static List<String> helpLines() {
        List<String> lines = new ArrayList<>(List.of(
                "Usage: VideoPlayer [options] [video-file]",
                "",
                "Options:",
                "  -h, --help         Show this help message",
                "  -a, --audio        Play audio",
                "  -x, --maximise     Open the player maximised",
                "  -1, --monitor-1    Open the player on display 1",
                "  -2, --monitor-2    Open the player on display 2",
                "",
                "Frame processors:"));
        for (FrameProcessorOption option : FrameProcessorOption.values()) {
            lines.add(option.helpLine());
        }
        lines.addAll(List.of(
                "",
                "Frame processors are applied in command-line order and may be repeated.",
                "Example: -nssnfwyvdjmbp numbers, scratches twice, numbers again, flickers,",
                "converts, warms, vignettes, dusts, jitters, mottles, bleeds, then peppers."));
        return lines;
    }
}
