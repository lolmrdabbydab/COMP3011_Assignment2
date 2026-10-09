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

import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.FrameGrabber;

// Opens & describes media the same way for every engine, so all engines decode identical frames
final class VideoSource {

    private VideoSource() {
    }

    // -= Functions =-
    // Colour images & 16-bit samples: the formats every effect & the audio player expect
    static FFmpegFrameGrabber start(File videoFile) throws Exception {
        FFmpegFrameGrabber grabber = new FFmpegFrameGrabber(videoFile);
        grabber.setImageMode(FrameGrabber.ImageMode.COLOR);
        grabber.setSampleMode(FrameGrabber.SampleMode.SHORT);
        grabber.start();
        return grabber;
    }

    static PlaybackEngine.MediaInfo describe(FFmpegFrameGrabber grabber) {
        double frameRate = grabber.getFrameRate();
        return new PlaybackEngine.MediaInfo(
                grabber.getImageWidth(),
                grabber.getImageHeight(),
                frameRate,
                frameDurationUs(frameRate),
                grabber.getLengthInTime(),
                grabber.hasAudio(),
                grabber.getSampleRate(),
                grabber.getAudioChannels());
    }

    static int frameDurationUs(double frameRate) {
        return frameRate > 0
                ? (int) Math.round(1_000_000.0 / frameRate)
                : 0;
    }

    // Built from the first decoded image, whose depth, channels & stride the effects must match
    static InfoVideo videoInfo(String mediaName, int totalVideoFrames, Frame firstImage, double frameRate,
            int pixelFormat) {
        return new InfoVideo(
                mediaName,
                totalVideoFrames,
                firstImage.imageWidth,
                firstImage.imageHeight,
                firstImage.imageDepth,
                firstImage.imageChannels,
                firstImage.imageStride,
                frameRate,
                (int) Math.round(frameRate),
                frameDurationUs(frameRate),
                pixelFormat);
    }

    // The file name w/o extension seeds every effect, so it must be identical for every engine
    static String mediaName(File file) {
        String fileName = file.getName();
        int extensionStart = fileName.lastIndexOf('.');
        if (extensionStart <= 0) {
            return fileName;
        }
        return fileName.substring(0, extensionStart);
    }
}
