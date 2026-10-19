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
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.FrameConverter;

// Original cooperative design moved out of VideoPlayerModel; kept as the reference engine for performance comparison
// Thread safety: confined to the caller's thread (JavaFX in the player), so it shares nothing & needs no locks
// Chosen only via -Dvideoplayer.engine=single-threaded; isolated behind PlaybackEngine so the two designs never mix
public class SingleThreadedEngine<T> implements PlaybackEngine<T> {
    private final List<FrameProcessor> frameProcessors;
    private final Supplier<? extends FrameConverter<T>> converterFactory;
    private final AudioSampleConverter audioSampleConverter = new AudioSampleConverter();
    private final Queue<AudioPacket> decodedAudio = new ArrayDeque<>();

    private FFmpegFrameGrabber grabber; // This is the 3rd party video media decoder. It deals in JavaCV Frame objects.
    private FrameConverter<T> converter; // Takes Frame objects to the display type, e.g. JavaFX Image objects.
    private String mediaName;
    private double frameRate;
    private int totalVideoFrames;
    private boolean audioAvailable;
    private boolean frameProcessorsInitialised;
    private boolean endOfMedia;

    public SingleThreadedEngine(List<FrameProcessor> frameProcessors,
            Supplier<? extends FrameConverter<T>> converterFactory) {
        this.frameProcessors = frameProcessors;
        this.converterFactory = converterFactory;
    }

    @Override
    public MediaInfo open(File videoFile, long startTimestampUs) throws Exception {
        close();
        mediaName = VideoSource.mediaName(videoFile);
        converter = converterFactory.get();
        grabber = VideoSource.start(videoFile);

        MediaInfo mediaInfo = VideoSource.describe(grabber);
        frameRate = mediaInfo.frameRate();
        totalVideoFrames = grabber.getLengthInVideoFrames();
        audioAvailable = mediaInfo.hasAudio();

        if (startTimestampUs > 0) {
            grabber.setTimestamp(startTimestampUs);
        }
        return mediaInfo;
    }

    @Override
    public void seek(long timestampUs) throws Exception {
        decodedAudio.clear();
        endOfMedia = false;
        grabber.setTimestamp(timestampUs);
    }

    @Override
    public DecodedFrame<T> pollFrame() throws Exception {
        if (grabber == null || endOfMedia) {
            return null;
        }

        while (true) {
            Frame frame = audioAvailable ? grabber.grab() : grabber.grabImage();
            if (frame == null) {
                endOfMedia = true;
                return null;
            }

            long timestampUs = grabber.getTimestamp();
            if (audioAvailable && frame.samples != null) {
                queueAudio(timestampUs, frame);
            }

            if (frame.image == null) {
                continue;
            }

            if (!frameProcessorsInitialised) {
                initialiseFrameProcessors(VideoSource.videoInfo(
                        mediaName, totalVideoFrames, frame, frameRate, grabber.getPixelFormat()));
                frameProcessorsInitialised = true;
            }

            // Taken after effect set-up, where the original started its clock; earlier would delay audio by set-up time
            long clockAnchorNs = System.nanoTime();
            int frameNumber = grabber.getFrameNumber();
            processFrame(frame, new InfoFrame(frameNumber, timestampUs));
            T image = converter.convert(frame);
            return new DecodedFrame<>(image, frameNumber, timestampUs, clockAnchorNs, System.nanoTime());
        }
    }

    @Override
    public boolean isEndOfMedia() {
        return endOfMedia;
    }

    @Override
    public void drainAudio(Consumer<AudioPacket> audioSink) {
        while (!decodedAudio.isEmpty()) {
            audioSink.accept(decodedAudio.remove());
        }
    }

    @Override
    public void close() {
        decodedAudio.clear();
        frameProcessorsInitialised = false;
        endOfMedia = false;

        if (grabber != null) {
            try {
                grabber.stop();
            } catch (Exception e) {
                // The resource is being closed; there is no useful recovery action.
            }
            try {
                grabber.close();
            } catch (Exception e) {
                // The resource is being closed; there is no useful recovery action.
            }
            grabber = null;
        }

        if (converter != null) {
            converter.close();
            converter = null;
        }
    }

    // JavaCV reuses the frame's sample buffers on the next grab, so audio is copied out straight away
    private void queueAudio(long timestampUs, Frame frame) {
        byte[] samples = audioSampleConverter.copySamples(frame);
        if (samples.length > 0) {
            decodedAudio.add(new AudioPacket(timestampUs, samples));
        }
    }

    private void processFrame(Frame frame, InfoFrame info) throws Exception {
        for (FrameProcessor processor : frameProcessors) {
            processor.process(frame, info);
        }
    }

    private void initialiseFrameProcessors(InfoVideo videoInfo) throws Exception {
        for (FrameProcessor processor : frameProcessors) {
            processor.initialise(videoInfo);
        }
    }
}
