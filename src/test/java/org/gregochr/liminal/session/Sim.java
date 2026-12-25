package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.MutableClock;
import org.gregochr.liminal.homecontrol.Pause;
import org.gregochr.liminal.homecontrol.StopSignal;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Threads and waits on virtual time. Only one of the engine's threads runs at a time, and the clock moves only when
 * all of them are waiting, so a run is the same every time.
 */
final class Sim implements Pause, Spawner {

    private static final int PATIENCE_SECONDS = 30;

    private static final class Task {

        private final Semaphore go = new Semaphore(0);
        private final Semaphore parked = new Semaphore(0);
        private String name;
        private Instant wakeAt;
        private StopSignal signal;
        private boolean running;
        private boolean finished;
    }

    final MutableClock clock = new MutableClock();

    /** Told each time the clock moves: what the fake services have that is due lands by itself. */
    private final List<Runnable> due = new CopyOnWriteArrayList<>();
    private volatile Task running;

    private final ThreadLocal<Task> current = new ThreadLocal<>();
    private final List<Task> tasks = new ArrayList<>();
    private final List<Throwable> failures = new ArrayList<>();

    private volatile String eager;

    /**
     * Runs a thread whose name holds this to its first wait before spawn returns, as a real one may:
     * without it, nothing spawned runs until the spawner has finished.
     */
    void eager(String part) {
        eager = part;
    }

    @Override
    public void spawn(String name, Runnable work) {
        Task task = new Task();
        task.name = name;
        task.wakeAt = clock.instant();
        synchronized (this) {
            tasks.add(task);
        }
        Thread.ofPlatform().daemon().name("sim " + name).start(() -> {
            task.go.acquireUninterruptibly();
            current.set(task);
            try {
                work.run();
            } catch (RuntimeException | Error e) {
                synchronized (this) {
                    failures.add(e);
                }
            } finally {
                task.finished = true;
                task.parked.release();
            }
        });
        String now = eager;
        if (now != null && name.contains(now)) {
            resume(task);
        }
    }

    @Override
    public void await(StopSignal stop, Duration delay) {
        if (stop.stopped()) {
            return;
        }
        Task task = current.get();
        if (task == null) {
            drive(stop, clock.instant().plus(delay));
            return;
        }
        task.wakeAt = clock.instant().plus(delay);
        task.signal = stop;
        task.parked.release();
        task.go.acquireUninterruptibly();
    }

    /** A wait by the test's own thread: the engine's threads run until it is over. */
    private void drive(StopSignal stop, Instant until) {
        Task next = next(until);
        while (!stop.stopped() && next != null) {
            advanceTo(due(next));
            resume(next);
            next = next(until);
        }
        if (!stop.stopped()) {
            advanceTo(until);
        }
    }

    void onAdvance(Runnable work) {
        due.add(work);
    }

    /**
     * For a fake service answering a call: the call stays on the wire for this long while virtual time goes on. The
     * thread that made it is the one running; a call made by no thread of this clock's is not held.
     */
    void hold(Duration delay) {
        Task task = running;
        if (task == null) {
            return;
        }
        task.wakeAt = clock.instant().plus(delay);
        task.signal = null;
        task.parked.release();
        task.go.acquireUninterruptibly();
    }

    /** Runs the threads for this long of virtual time. */
    void run(Duration span) {
        Instant until = clock.instant().plus(span);
        Task next = next(until);
        while (next != null) {
            advanceTo(due(next));
            resume(next);
            next = next(until);
        }
        advanceTo(until);
    }

    /** Runs whatever is due now, leaving a thread that is in the middle of a call where it is. */
    void runNow() {
        run(Duration.ZERO);
    }

    synchronized List<Throwable> failures() {
        return List.copyOf(failures);
    }

    /** The names of the threads that have not finished. */
    synchronized List<String> alive() {
        return tasks.stream().filter(task -> !task.finished).map(task -> task.name).toList();
    }

    private void advanceTo(Instant when) {
        if (when.isAfter(clock.instant())) {
            clock.advance(Duration.between(clock.instant(), when));
        }
        due.forEach(Runnable::run);
    }

    private Instant due(Task task) {
        return task.signal != null && task.signal.stopped() ? clock.instant() : task.wakeAt;
    }

    private synchronized Task next(Instant until) {
        return tasks.stream().filter(task -> !task.finished && !task.running && !due(task).isAfter(until))
            .min(Comparator.comparing(this::due)).orElse(null);
    }

    private void resume(Task task) {
        Task outer = running;
        running = task;
        task.running = true;
        task.go.release();
        try {
            if (!task.parked.tryAcquire(PATIENCE_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("The thread " + task.name + " neither waited nor finished");
            }
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        task.running = false;
        running = outer;
    }
}
