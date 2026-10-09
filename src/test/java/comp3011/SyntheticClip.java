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
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Path;

import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.FFmpegFrameRecorder;
import org.bytedeco.javacv.Frame;

// Writes a short test video w/ sound at test time, so no copyrighted media lives in the repo
final class SyntheticClip {

    // -= Variables =-
    static final double FRAME_RATE = 24000.0 / 1001.0;
    private static final int SAMPLE_RATE = 44_100;
    private static final int CHANNELS = 2;

    private SyntheticClip() {
    }

    // -= Functions =-
    // Named movie.mp4 because FrameDuster draws on every frame for the media name "movie"
    static File write(Path directory, int width, int height, int frameCount) throws Exception {
        File file = directory.resolve("movie.mp4").toFile();
        int samplesPerFrame = (int) Math.round(SAMPLE_RATE / FRAME_RATE);
        try (FFmpegFrameRecorder recorder = new FFmpegFrameRecorder(file, width, height, CHANNELS)) {
            recorder.setFormat("mp4");
            recorder.setVideoCodec(avcodec.AV_CODEC_ID_MPEG4);
            recorder.setPixelFormat(avutil.AV_PIX_FMT_YUV420P);
            recorder.setFrameRate(FRAME_RATE);
            recorder.setVideoQuality(2);
            recorder.setAudioCodec(avcodec.AV_CODEC_ID_AAC);
            recorder.setSampleRate(SAMPLE_RATE);
            recorder.start();
            Frame image = new Frame(width, height, Frame.DEPTH_UBYTE, 3);
            for (int frameNumber = 0; frameNumber < frameCount; frameNumber++) {
                fillPixels(image, frameNumber);
                recorder.record(image, avutil.AV_PIX_FMT_BGR24);
                recorder.recordSamples(SAMPLE_RATE, CHANNELS, tone(frameNumber, samplesPerFrame));
            }
        }
        return file;
    }

    // Deterministic moving gradients that reach full brightness, so FrameBleeder's threshold (150) is crossed
    static void fillPixels(Frame frame, int frameNumber) {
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

    // A steady 440 Hz tone in both channels, continuous across frames
    private static ShortBuffer tone(int frameNumber, int samplesPerFrame) {
        ShortBuffer samples = ShortBuffer.allocate(samplesPerFrame * CHANNELS);
        for (int index = 0; index < samplesPerFrame; index++) {
            long sample = (long) frameNumber * samplesPerFrame + index;
            short value = (short) (Math.sin(2 * Math.PI * 440 * sample / SAMPLE_RATE) * 8000);
            samples.put(value).put(value);
        }
        return samples.flip();
    }
}
