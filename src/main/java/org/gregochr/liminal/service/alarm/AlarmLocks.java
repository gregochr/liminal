package org.gregochr.liminal.service.alarm;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * One lock for each alarm: a firing, a snooze, a stop, a disable and a delete take turns on it, so that nothing rings
 * after it was stopped. No service is called under it.
 */
@Component
public class AlarmLocks {

    private final Map<Long, ReentrantLock> locks = new ConcurrentHashMap<>();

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
        return locks.computeIfAbsent(alarmId, id -> new ReentrantLock());
    }
}
