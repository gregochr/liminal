package org.gregochr.liminal;

import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.JobListener;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.context.ConfigurableApplicationContext;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** What the scheduling tests do to, and watch in, the store and Quartz behind a running app's back. */
final class SchedulingProbe {

    private SchedulingProbe() {
    }

    /** A statement run behind the app's back. */
    static void sql(ConfigurableApplicationContext app, String statement, Object... values) {
        try (Connection connection = app.getBean(DataSource.class).getConnection();
                PreparedStatement prepared = connection.prepareStatement(statement)) {
            for (int i = 0; i < values.length; i++) {
                prepared.setObject(i + 1, values[i]);
            }
            prepared.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Counts the jobs that have run to their end. */
    static CountDownLatch executions(Scheduler quartz, int expected) throws SchedulerException {
        CountDownLatch done = new CountDownLatch(expected);
        quartz.getListenerManager().addJobListener(new JobListener() {
            @Override
            public String getName() {
                return "count";
            }

            @Override
            public void jobToBeExecuted(JobExecutionContext context) {
                // Only the end is counted.
            }

            @Override
            public void jobExecutionVetoed(JobExecutionContext context) {
                // Nothing vetoes.
            }

            @Override
            public void jobWasExecuted(JobExecutionContext context,
                    JobExecutionException failure) {
                done.countDown();
            }
        }, GroupMatcher.anyJobGroup());
        return done;
    }

    /** Recovery is set up as Quartz starts, so once nothing is fired or waiting to recover, it has all run. */
    static void awaitNoneUnderWay(ConfigurableApplicationContext app) throws SQLException {
        String underWay = "SELECT (SELECT COUNT(*) FROM QRTZ_FIRED_TRIGGERS) + "
            + "(SELECT COUNT(*) FROM QRTZ_TRIGGERS WHERE TRIGGER_GROUP = 'RECOVERING_JOBS')";
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        try (Connection connection = app.getBean(DataSource.class).getConnection();
                PreparedStatement count = connection.prepareStatement(underWay)) {
            while (count(count) > 0) {
                assertThat(System.nanoTime()).isLessThan(until);
                Thread.onSpinWait();
            }
        }
    }

    private static int count(PreparedStatement count) throws SQLException {
        try (ResultSet result = count.executeQuery()) {
            result.next();
            return result.getInt(1);
        }
    }
}
