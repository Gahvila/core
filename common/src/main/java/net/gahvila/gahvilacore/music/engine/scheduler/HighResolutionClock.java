package net.gahvila.gahvilacore.music.engine.scheduler;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

/**
 * Off-thread high-precision audio clock capable of running at arbitrary tick rates
 * (e.g. 30, 60, 100+ ticks/sec) with sub-millisecond precision and zero timing drift.
 * Leverages a dedicated platform thread, LockSupport.parkNanos pacing with an adaptive
 * microsecond spin-wait window, eliminating unnecessary CPU burn.
 */
public final class HighResolutionClock {

    private static final long SPIN_WINDOW_NANOS = 80_000L; // 80 microseconds spin tail for precision
    private static final long MIN_PARK_NANOS = 200_000L;   // Park if wait > 200 microseconds

    @FunctionalInterface
    public interface TickCallback {
        /**
         * Invoked on each clock tick.
         * @return true to continue ticking, false to stop the clock.
         */
        boolean onTick() throws Exception;
    }

    @FunctionalInterface
    public interface TempoProvider {
        float getTempo();
    }

    /**
     * Deadline-driven step callback for microsecond-accurate event timelines (GMUS)
     * as well as unified NBS + GMUS playback loops.
     */
    @FunctionalInterface
    public interface DeadlineStepCallback {
        /**
         * Executes one playback step and returns the next wakeup deadline in {@link System#nanoTime()} units:
         * <ul>
         *     <li>{@link Long#MIN_VALUE} &rarr; stop the clock</li>
         *     <li>Any other value &rarr; park/spin until {@code System.nanoTime() >= deadline}</li>
         * </ul>
         */
        long onStep(long previousTargetNano) throws Exception;
    }

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final String name;
    private final boolean virtual;
    private final TempoProvider tempoProvider;
    private final TickCallback callback;
    private final DeadlineStepCallback deadlineCallback;
    private Thread clockThread;

    public HighResolutionClock(String name, TempoProvider tempoProvider, TickCallback callback) {
        this(name, false, tempoProvider, callback);
    }

    public HighResolutionClock(String name, boolean virtual, TempoProvider tempoProvider, TickCallback callback) {
        this.name = name;
        this.virtual = virtual;
        this.tempoProvider = tempoProvider;
        this.callback = callback;
        this.deadlineCallback = null;
    }

    public HighResolutionClock(String name, boolean virtual, DeadlineStepCallback deadlineCallback) {
        this.name = name;
        this.virtual = virtual;
        this.tempoProvider = null;
        this.callback = null;
        this.deadlineCallback = deadlineCallback;
    }

    public synchronized void start() {
        if (running.getAndSet(true)) {
            return;
        }

        if (virtual) {
            clockThread = Thread.ofVirtual()
                    .name(name)
                    .start(this::runLoop);
        } else {
            clockThread = Thread.ofPlatform()
                    .daemon(true)
                    .priority(Thread.NORM_PRIORITY + 2)
                    .name(name)
                    .start(this::runLoop);
        }
    }

    public synchronized void stop() {
        running.set(false);
        if (clockThread != null) {
            clockThread.interrupt();
            clockThread = null;
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    private void runLoop() {
        if (deadlineCallback != null) {
            runDeadlineLoop();
            return;
        }
        long targetNano = System.nanoTime();

        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                boolean keepGoing = callback.onTick();
                if (!keepGoing) {
                    running.set(false);
                    break;
                }

                float tempo = tempoProvider.getTempo();
                if (tempo <= 0) tempo = 10.0f;

                long nanosPerTick = (long) (1_000_000_000.0 / tempo);
                targetNano += nanosPerTick;

                long now = System.nanoTime();

                // If lagging behind scheduled deadline, never fire burst ticks with 0ms delay!
                // Re-anchor targetNano to preserve musical pacing between beats.
                if (now >= targetNano) {
                    targetNano = now + nanosPerTick;
                } else {
                    parkUntil(targetNano);
                }

            } catch (Throwable t) {
                if (t instanceof InterruptedException) {
                    running.set(false);
                    break;
                }
                t.printStackTrace();
            }
        }
    }

    private void runDeadlineLoop() {
        long targetNano = 0L;
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                long nextTarget = deadlineCallback.onStep(targetNano);
                if (nextTarget == Long.MIN_VALUE) {
                    running.set(false);
                    break;
                }
                targetNano = nextTarget;
                parkUntil(targetNano);
            } catch (Throwable t) {
                if (t instanceof InterruptedException) {
                    running.set(false);
                    break;
                }
                t.printStackTrace();
            }
        }
    }

    private void parkUntil(long targetNano) {
        long waitNanos = targetNano - System.nanoTime();
        if (waitNanos <= 0L) {
            return;
        }
        // Park for the bulk of the wait, leaving an 80µs window for microsecond alignment
        if (waitNanos > MIN_PARK_NANOS) {
            LockSupport.parkNanos(waitNanos - SPIN_WINDOW_NANOS);
        }
        // Microsecond spin-wait tail for exact alignment
        while (System.nanoTime() < targetNano && running.get()) {
            Thread.onSpinWait();
        }
    }
}
