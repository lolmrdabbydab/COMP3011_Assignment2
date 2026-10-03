/*
 * Created for Adelaide University COMP3011 Assignment 2.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import java.io.File;
import java.util.function.Consumer;

// Decodes, applies effects & converts frames; VideoPlayerModel keeps the clock, pacing & audio output
// T is the display type: a JavaFX Image in the player, anything cheap (e.g. a pixel hash) in headless tests
public interface PlaybackEngine<T> extends AutoCloseable {

    // -= Functions =-
    // Opens the media positioned at startTimestampUs, replacing any previous session
    MediaInfo open(File videoFile, long startTimestampUs) throws Exception;

    // Discards everything already decoded & continues from timestampUs
    void seek(long timestampUs) throws Exception;

    // Next frame in decode order, or null if none is ready yet (check isEndOfMedia to tell why)
    DecodedFrame<T> pollFrame() throws Exception;

    // True once no further frame will ever be returned before the next open/seek
    boolean isEndOfMedia();

    // Hands over the audio decoded so far, oldest first
    void drainAudio(Consumer<AudioPacket> audioSink);

    // Releases the decoder (& any threads); safe to call repeatedly or before open
    @Override
    void close();

    // -= Model =-
    record MediaInfo(
            int imageWidth,
            int imageHeight,
            double frameRate,
            int videoFrameDurationUs,
            long durationUs,
            boolean hasAudio,
            int sampleRate,
            int audioChannels) {
    }

    // clockAnchorNs starts the playback clock on a session's first frame, preparedAtNs feeds the headroom trace
    record DecodedFrame<T>(
            T image,
            int frameNumber,
            long timestampUs,
            long clockAnchorNs,
            long preparedAtNs) {
    }

    record AudioPacket(
            long timestampUs,
            byte[] samples) {
    }
}
