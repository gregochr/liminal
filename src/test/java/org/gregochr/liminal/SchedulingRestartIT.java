package org.gregochr.liminal;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.service.UserService;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.alarm.AlarmService;
import org.gregochr.liminal.support.FakeEngine;
import org.gregochr.liminal.support.FakeEngineConfig;
import org.junit.jupiter.api.Test;
import org.quartz.JobExecutionContext;
import org.quartz.JobKey;
import org.quartz.JobListener;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** The whole app over the real Quartz JDBC store on H2: what survives a restart, and what is rung after one. */
class SchedulingRestartIT {

    private static ConfigurableApplicationContext start(String database) {
        return new SpringApplicationBuilder(LiminalApplication.class, FakeEngineConfig.class)
            .profiles("test")
            .run("--server.port=0", "--liminal.timezone=UTC",
                "--spring.datasource.url=jdbc:h2:mem:" + database + ";DB_CLOSE_DELAY=-1",
                "--spring.jpa.hibernate.ddl-auto=update",
                "--home-control.sonos-url=http://127.0.0.1:1", "--home-control.hue-url=http://127.0.0.1:1");
    }

    private static Alarm daily(LocalTime at) {
        return Alarm.builder().alarmType(AlarmType.RECURRING).days(List.of(DayOfWeek.values())).wakeTime(at)
            .startVolume(5).targetVolume(30).rampDurationMinutes(10).enabled(true).build();
    }

    private static long user(ConfigurableApplicationContext app) {
        return app.getBean(UserService.class)
            .register("u" + UUID.randomUUID().toString().substring(0, 8), "A", "a-long-password").getId();
    }

    private static FakeEngine.Firing nextFiring(ConfigurableApplicationContext app) throws InterruptedException {
        FakeEngine.Firing firing = app.getBean(FakeEngine.class).firings.poll(20, TimeUnit.SECONDS);
        assertThat(firing).isNotNull();
        return firing;
    }

    /** Counts the jobs that have run to their end. */
    private static CountDownLatch executions(Scheduler quartz, int expected) throws SchedulerException {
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
                    org.quartz.JobExecutionException failure) {
                done.countDown();
            }
        }, GroupMatcher.anyJobGroup());
        return done;
    }

    @Test
    void afterDaysAwayOnlyTheLastMissedFiringIsRungWithTheTimeItWasDue() throws Exception {
        try (ConfigurableApplicationContext app = start("missed-" + UUID.randomUUID())) {
            Instant due = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MINUTES);
            long userId = user(app);
            long id = app.getBean(AlarmService.class)
                .create(userId, daily(LocalTime.ofInstant(due, ZoneOffset.UTC))).getId();
            Scheduler quartz = app.getBean(Scheduler.class);
            quartz.standby();
            TriggerKey key = TriggerKey.triggerKey("trigger-" + id, "alarms");
            Trigger trigger = quartz.getTrigger(key);
            quartz.rescheduleJob(key, trigger.getTriggerBuilder()
                .startAt(Date.from(due.minus(Duration.ofDays(2)).minusSeconds(60))).build());
            CountDownLatch ran = executions(quartz, 3);

            quartz.start();

            assertThat(ran.await(20, TimeUnit.SECONDS)).isTrue();
            assertThat(app.getBean(FakeEngine.class).firings).singleElement().satisfies(firing -> {
                assertThat(firing.alarmId()).isEqualTo(id);
                assertThat(firing.userId()).isEqualTo(userId);
                assertThat(firing.due()).isEqualTo(due);
            });

            app.getBean(FakeEngine.class).firings.clear();
            Instant snoozed = due.plusSeconds(60);
            app.getBean(AlarmSchedule.class).snooze(id, userId, snoozed);

            assertThat(nextFiring(app).due()).isEqualTo(snoozed);
        }
    }

    @Test
    void aFiringCutShortByARestartIsFiredAgainWithTheSameDueTime() throws Exception {
        String database = "recover-" + UUID.randomUUID();
        FakeEngine.Firing cutShort;
        long id;
        try (ConfigurableApplicationContext first = start(database)) {
            first.getBean(FakeEngine.class).settleAtOnce = false;
            id = first.getBean(AlarmService.class)
                .create(user(first), daily(LocalTime.now(ZoneOffset.UTC).plusHours(12))).getId();
            first.getBean(Scheduler.class).triggerJob(JobKey.jobKey("alarm-" + id, "alarms"));
            cutShort = nextFiring(first);
        }

        try (ConfigurableApplicationContext second = start(database)) {
            FakeEngine.Firing again = nextFiring(second);

            assertThat(again.alarmId()).isEqualTo(id);
            assertThat(again.due()).isEqualTo(cutShort.due());
        }
    }
}
