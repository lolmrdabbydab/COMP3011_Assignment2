# COMP3011 Assignment 2 - Java Local Project

For more information on this code and how to get started, see https://learn.adelaide.edu.au/courses/30747/assignments/94505

## Design correctness

`VideoPlayerModel` keeps everything the user sees and hears on the JavaFX application thread. That covers the
playback clock, pacing, display, audio output and every command (keys, buttons, seek, pause, mute). Decoding, effects
and image conversion sit behind the `PlaybackEngine` interface. `FrameParallelEngine` is the multi-threaded design
explained below, using one worker per available processor minus one by default. `SingleThreadedEngine` keeps the
original design isolated behind the same interface, and the two engines share no state.

## Threads

The JavaFX application thread runs the model. It never blocks, because each animation pulse only writes due audio, shows
the due frame and polls the engine for the next one. One `frame-decoder` thread per open owns the FFmpeg grabber and
decodes in order. The `frame-worker` threads each run one whole frame through every effect and convert it to a JavaFX
image, and run at minimum priority so the JavaFX threads always win a fully loaded processor. `close` interrupts every
engine thread and joins each for up to 2 s, and the decoder closes the grabber itself.

## Shared state and its guards

| State | Shared by | Guard |
|---|---|---|
| free buffer pool (`freeBuffers`) | the decoder takes buffers, and the JavaFX thread and workers return them | `ArrayBlockingQueue` sized `bufferCount = 2 × workers + 2`, and returning a buffer to a full pool throws because a double release is a bug |
| work queue (`workQueue`) | decoder → workers | `ArrayBlockingQueue` with the same capacity, so `put` never waits |
| ready frames, sequence cursor, generation, end marker (`ReorderBuffer`) | workers offer frames, the decoder marks the end, the JavaFX thread takes and resets | a monitor where every method is `synchronized` on the one object and none of them blocks |
| seek requests (`seekRequests`) | JavaFX thread → decoder | `LinkedBlockingQueue`, and the decoder obeys only the newest |
| decoded audio (`decodedAudio`) | decoder → JavaFX thread | `ConcurrentLinkedQueue`, with each packet carrying its generation |
| first failure (`failure`) | any engine thread → JavaFX thread | `AtomicReference`, where the first failure wins |
| grabber, audio sample converter, decode sequence | decoder only | thread confinement |
| current session and generation | JavaFX thread only | thread confinement |
| model state (clock, prepared frame, pending audio, flags) | JavaFX thread only | thread confinement (both engines are driven from it) |
| each pixel buffer (`Frame`) | one owner at a time, passing decoder → worker → JavaFX thread → pool | ownership moves only through the thread-safe structures above, and each hand-off gives a happens-before edge |
| effect instances | every worker at once, with the decoder initialising them | see below |

**Effects are shared, not copied.** Six effect classes take their random seed from the order in which they were
created, so each effect is built once, in command-line order, and every worker uses the same instances. That is safe
because `initialise` runs on the decoder before the first frame is handed to any worker (the work queue publishes it)
and never while workers run (`close` joins them first). Inside `process` each effect writes only to:
- local variables (8 of the 11 effects)
- a per-thread scratch buffer (`FrameJitterer` and `FrameBleeder`, via `ThreadLocal`)
- per-call block scales plus an immutable cache published through a `volatile` field (`FrameMottler`)

## Why it is correct

**Bounded memory.** At most `bufferCount` frames exist between decoding and display, because every frame holds a pool
buffer until the JavaFX thread takes it. Pausing simply stops the polling, the pool empties and the decoder waits.

**Every frame, in order, once.** The decoder numbers frames 0, 1, 2 … in decode order. Workers finish in any order,
but the reorder buffer hands out only the next number, so the screen shows exactly the original sequence. The output
is identical to the single-threaded engine's (see `FrameAccuracyTest`).

**Nothing stale after a seek.** A seek, on the JavaFX thread, first increments the generation, then resets the
reorder buffer (returning every ready buffer), and only then posts the request to the decoder. Workers skip items from
an old generation and old audio packets are dropped. The order matters, because posting first could let a
new-generation frame arrive before the reset and be discarded as stale, leaving the screen waiting forever for frame 0.

**No deadlock.** The decoder waits only for a free buffer (or a seek, once the media has ended), workers wait only
for work, the JavaFX thread never waits, and no thread waits while holding a lock. The frame the JavaFX thread wants
next received its buffer before any later frame did, so it is always either queued or in a worker. Both of those
progress without waiting on anyone, so it always arrives. `close` interrupts every wait.

**Timing and sound.** The playback clock starts when the JavaFX thread takes a generation's first frame, so decoding
ahead never shifts when frames are due or delays the sound. Audio is decoded ahead too. While muted it is kept and
dropped only as it falls due, so unmuting resumes instantly at the right position.

**Failures are loud.** The first exception on any engine thread is stored and rethrown by the next `pollFrame`, so the
model's normal error path shows it (`Error: …`) and stops playback. No thread dies silently.
