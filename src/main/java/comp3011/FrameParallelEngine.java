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
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.FrameConverter;

// Multi-threaded engine: one decoder thread feeds worker threads that each run a whole frame's effect chain
public class FrameParallelEngine<T> implements PlaybackEngine<T> {

    // -= Variables =-
    private static final long THREAD_STOP_TIMEOUT_MS = 2_000;

    private final List<FrameProcessor> frameProcessors;
    private final Supplier<? extends FrameConverter<T>> converterFactory;
    private final int workerCount;
    // Confined to the JavaFX thread; null while closed
    private PlaybackSession session;

    public FrameParallelEngine(List<FrameProcessor> frameProcessors,
            Supplier<? extends FrameConverter<T>> converterFactory, int workerCount) {
        this.frameProcessors = frameProcessors;
        this.converterFactory = converterFactory;
        this.workerCount = workerCount;
    }

    // Leaves one core for the decoder & JavaFX threads
    public static int defaultWorkerCount() {
        return Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
    }

    // Two frames per worker keeps every worker busy while the JavaFX thread holds the next one
    public static int bufferCount(int workerCount) {
        return 2 * workerCount + 2;
    }

    // -= Functions =-
    @Override
    public MediaInfo open(File videoFile, long startTimestampUs) throws Exception {
        close();
        FFmpegFrameGrabber grabber = VideoSource.start(videoFile);
        MediaInfo mediaInfo;
        try {
            mediaInfo = VideoSource.describe(grabber);
            if (startTimestampUs > 0) {
                grabber.setTimestamp(startTimestampUs);
            }
        } catch (Exception e) {
            // Not yet handed to a decoder thread, so this thread still owns & must close it
            try {
                grabber.close();
            } catch (Exception closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
        session = new PlaybackSession(grabber, VideoSource.mediaName(videoFile), mediaInfo);
        session.startThreads();
        return mediaInfo;
    }

    // Order matters: reset before posting, or a new-generation frame could be discarded as stale & never arrive
    @Override
    public void seek(long timestampUs) throws Exception {
        if (session == null) {
            return;
        }
        session.generation++;
        session.reorderBuffer.reset(session.generation);
        session.seekRequests.add(new SeekRequest(session.generation, timestampUs));
    }

    @Override
    public DecodedFrame<T> pollFrame() throws Exception {
        if (session == null) {
            return null;
        }
        session.rethrowFailure();
        ReadyFrame<T> frame = session.reorderBuffer.takeNext();
        if (frame == null) {
            return null;
        }
        session.releaseBuffer(frame.buffer());
        // Anchor = when the JavaFX thread takes the frame, so decode-ahead never delays the audio clock
        return new DecodedFrame<>(frame.image(), frame.frameNumber(), frame.timestampUs(), System.nanoTime(),
                frame.preparedAtNs());
    }

    @Override
    public boolean isEndOfMedia() {
        return session != null && session.reorderBuffer.isEndOfMedia();
    }

    @Override
    public void drainAudio(Consumer<AudioPacket> audioSink) {
        if (session == null) {
            return;
        }
        for (GenerationAudio audio = session.decodedAudio.poll(); audio != null; audio = session.decodedAudio.poll()) {
            // Audio decoded before the latest seek belongs to the old position, so it is dropped
            if (audio.generation() == session.generation) {
                audioSink.accept(audio.packet());
            }
        }
    }

    // Stops & joins every thread before returning, so a following open never shares effects w/ them
    @Override
    public void close() {
        if (session == null) {
            return;
        }
        session.stopThreads();
        session = null;
    }

    private static void copyPixels(Frame source, Frame destination) {
        ByteBuffer from = ((ByteBuffer) source.image[0]).duplicate();
        ByteBuffer to = ((ByteBuffer) destination.image[0]).duplicate();
        from.clear();
        to.clear();
        to.put(from);
    }

    // -= Session =-
    // One per open: every thread, queue & buffer of a playback session, discarded whole on close
    private final class PlaybackSession {
        // Bounded pool: a frame holds a buffer from decode until the JavaFX thread takes it
        private final BlockingQueue<Frame> freeBuffers = new ArrayBlockingQueue<>(bufferCount(workerCount));
        // Decoder to workers; never holds more items than there are buffers
        private final BlockingQueue<WorkItem> workQueue = new ArrayBlockingQueue<>(bufferCount(workerCount));
        // Decoder to JavaFX thread; stays small because decoding pauses whenever the pool runs dry
        private final Queue<GenerationAudio> decodedAudio = new ConcurrentLinkedQueue<>();
        // Workers to JavaFX thread; a monitor that releases frames in decode order
        private final ReorderBuffer<T> reorderBuffer = new ReorderBuffer<>(this::releaseBuffer);
        // JavaFX thread to decoder; the decoder obeys only the newest request
        private final BlockingQueue<SeekRequest> seekRequests = new LinkedBlockingQueue<>();
        // First failure on any engine thread, rethrown on the JavaFX thread by pollFrame
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final List<Thread> threads = new ArrayList<>();

        // Confined to the JavaFX thread: bumped by every seek to tell old frames & audio from new
        private long generation;

        // Confined to the decoder thread once startThreads hands them over
        private final FFmpegFrameGrabber grabber;
        private final AudioSampleConverter audioSampleConverter = new AudioSampleConverter();
        private final String mediaName;
        private final double frameRate;
        private final int totalVideoFrames;
        private final boolean audioAvailable;

        PlaybackSession(FFmpegFrameGrabber grabber, String mediaName, MediaInfo mediaInfo) {
            this.grabber = grabber;
            this.mediaName = mediaName;
            this.frameRate = mediaInfo.frameRate();
            this.totalVideoFrames = grabber.getLengthInVideoFrames();
            this.audioAvailable = mediaInfo.hasAudio();
        }

        // Thread.start() publishes the grabber & fields above; from then on only the decoder touches them
        void startThreads() {
            threads.add(Thread.ofPlatform().daemon().name("frame-decoder").start(this::decode));
            // Below the JavaFX & render threads, so a saturated machine still repaints every frame (Windows honours this)
            Thread.Builder workerBuilder =
                    Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("frame-worker-", 0);
            for (int index = 0; index < workerCount; index++) {
                threads.add(workerBuilder.start(this::work));
            }
        }

        // Interrupt wakes every blocked take/put; a worker mid-effect finishes its frame first
        void stopThreads() {
            threads.forEach(Thread::interrupt);
            for (Thread thread : threads) {
                try {
                    thread.join(THREAD_STOP_TIMEOUT_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (thread.isAlive()) {
                    System.err.println("WARNING: " + thread.getName() + " did not stop within "
                            + THREAD_STOP_TIMEOUT_MS + " ms");
                }
            }
        }

        // A second release of one buffer would break the bound on frames in flight, so fail loudly
        void releaseBuffer(Frame buffer) {
            if (!freeBuffers.offer(buffer)) {
                throw new IllegalStateException("Frame buffer released twice: the buffer pool is already full");
            }
        }

        void rethrowFailure() throws Exception {
            Throwable cause = failure.get();
            if (cause == null) {
                return;
            }
            if (cause instanceof Exception exception) {
                throw exception;
            }
            throw new Exception("Frame-parallel playback failed", cause);
        }

        // -= Decoder thread =-
        // Decodes in order, copying each image into a free buffer because the grabber reuses its own
        private void decode() {
            long decodeGeneration = 0;
            long sequence = 0;
            boolean effectsInitialised = false;
            SeekRequest pendingSeek = null;
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    SeekRequest seek = newestSeek(pendingSeek != null ? pendingSeek : seekRequests.poll());
                    pendingSeek = null;
                    if (seek != null) {
                        grabber.setTimestamp(seek.timestampUs());
                        decodeGeneration = seek.generation();
                        sequence = 0;
                    }
                    Frame frame = audioAvailable ? grabber.grab() : grabber.grabImage();
                    long timestampUs = grabber.getTimestamp();
                    if (frame == null) {
                        reorderBuffer.markEnd(decodeGeneration, sequence);
                        // Nothing left to decode: sleep until a seek moves back into the media or playback closes
                        pendingSeek = seekRequests.take();
                        continue;
                    }
                    if (audioAvailable && frame.samples != null) {
                        queueAudio(decodeGeneration, timestampUs, frame);
                    }
                    if (frame.image == null) {
                        continue;
                    }
                    if (!effectsInitialised) {
                        initialiseEffectsAndBuffers(frame);
                        effectsInitialised = true;
                    }
                    int frameNumber = grabber.getFrameNumber();
                    // Back-pressure: waits here while every buffer is in flight or waiting to be shown
                    Frame buffer = freeBuffers.take();
                    // A seek that arrived while waiting makes this frame stale: return the buffer & obey the seek
                    if (!seekRequests.isEmpty()) {
                        releaseBuffer(buffer);
                        continue;
                    }
                    copyPixels(frame, buffer);
                    // Cannot block: the queue holds as many items as the pool has buffers
                    workQueue.put(new WorkItem(decodeGeneration, sequence++, buffer, frameNumber, timestampUs));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            } finally {
                closeGrabber();
            }
        }

        // Rapid seeks (holding an arrow key) collapse into the last one, the only position still wanted
        private SeekRequest newestSeek(SeekRequest first) {
            SeekRequest newest = first;
            for (SeekRequest next = seekRequests.poll(); next != null; next = seekRequests.poll()) {
                newest = next;
            }
            return newest;
        }

        // Runs before any work item exists, so the work-queue hand-off publishes this set-up to workers
        private void initialiseEffectsAndBuffers(Frame firstImage) throws Exception {
            InfoVideo videoInfo = VideoSource.videoInfo(
                    mediaName, totalVideoFrames, firstImage, frameRate, grabber.getPixelFormat());
            for (FrameProcessor processor : frameProcessors) {
                processor.initialise(videoInfo);
            }
            // Clones share the decoder's stride & format, so each copy is one bulk move
            for (int index = 0; index < bufferCount(workerCount); index++) {
                freeBuffers.add(firstImage.clone());
            }
        }

        // JavaCV reuses the frame's sample buffers on the next grab, so audio is copied out straight away
        private void queueAudio(long generation, long timestampUs, Frame frame) {
            byte[] samples = audioSampleConverter.copySamples(frame);
            if (samples.length > 0) {
                decodedAudio.add(new GenerationAudio(generation, new AudioPacket(timestampUs, samples)));
            }
        }

        // Only the owning thread may touch the native decoder, so it closes it on the way out
        private void closeGrabber() {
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
        }

        // -= Worker threads =-
        // Each worker runs a whole frame through every effect, then converts it for display
        private void work() {
            FrameConverter<T> converter = converterFactory.get();
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    WorkItem item = workQueue.take();
                    // Decoded before the latest seek: skip the effects & hand the buffer straight back
                    if (!reorderBuffer.isCurrent(item.generation())) {
                        releaseBuffer(item.buffer());
                        continue;
                    }
                    InfoFrame info = new InfoFrame(item.frameNumber(), item.timestampUs());
                    for (FrameProcessor processor : frameProcessors) {
                        processor.process(item.buffer(), info);
                    }
                    // The converter copies pixels, so the image survives the buffer's reuse
                    T image = converter.convert(item.buffer());
                    reorderBuffer.offer(new ReadyFrame<>(item.generation(), item.sequence(), image, item.buffer(),
                            item.frameNumber(), item.timestampUs(), System.nanoTime()));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            } finally {
                converter.close();
            }
        }
    }

    // -= Model =-
    record WorkItem(long generation, long sequence, Frame buffer, int frameNumber, long timestampUs) {
    }

    record ReadyFrame<T>(long generation, long sequence, T image, Frame buffer, int frameNumber, long timestampUs,
            long preparedAtNs) {
    }

    record GenerationAudio(long generation, AudioPacket packet) {
    }

    record SeekRequest(long generation, long timestampUs) {
    }
}
