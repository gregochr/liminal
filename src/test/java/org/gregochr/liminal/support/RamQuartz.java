package org.gregochr.liminal.support;

import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.impl.DirectSchedulerFactory;
import org.quartz.simpl.RAMJobStore;
import org.quartz.simpl.SimpleThreadPool;

import java.util.concurrent.atomic.AtomicInteger;

/** A scheduler in memory that is never started, so that nothing fires while a test looks at it. */
public final class RamQuartz {

    private static final AtomicInteger NUMBER = new AtomicInteger();

    private RamQuartz() {
    }

    public static Scheduler create() {
        String name = "test-" + NUMBER.incrementAndGet();
        try {
            SimpleThreadPool pool = new SimpleThreadPool(1, Thread.NORM_PRIORITY);
            pool.setMakeThreadsDaemons(true);
            DirectSchedulerFactory factory = DirectSchedulerFactory.getInstance();
            factory.createScheduler(name, name, pool, new RAMJobStore());
            return factory.getScheduler(name);
        } catch (SchedulerException e) {
            throw new IllegalStateException(e);
        }
    }
}
