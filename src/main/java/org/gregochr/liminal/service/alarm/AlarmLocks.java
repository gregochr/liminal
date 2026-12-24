package org.gregochr.liminal.service.alarm;

import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * The lock an alarm's firing, snooze, stop, disable and delete take turns on, so that nothing rings after it was
 * stopped. No service is called under it. A fixed number are shared out among the alarms, so that asking for ids that
 * do not exist costs nothing; nobody ever holds two.
 */
@Component
public class AlarmLocks {

    static final int STRIPES = 64;

    private final ReentrantLock[] locks = new ReentrantLock[STRIPES];

    /** Makes them. */
    public AlarmLocks() {
        Arrays.setAll(locks, index -> new ReentrantLock());
    }

    /** Does the work holding the alarm's lock. */
    public <T> T with(long alarmId, Supplier<T> work) {
        ReentrantLock lock = lock(alarmId);
        lock.lock();
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }

    /** Does the work holding the alarm's lock. */
    public void run(long alarmId, Runnable work) {
        with(alarmId, () -> {
            work.run();
            return null;
        });
    }

    ReentrantLock lock(long alarmId) {
        return locks[Math.floorMod(Long.hashCode(alarmId), STRIPES)];
    }
}
