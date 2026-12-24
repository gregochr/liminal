package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.service.alarm.ScheduleCheck;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.live.Followers;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executor;

/**
 * Starts and ends the app's work in order. Once it is ready: saved sessions are taken up, the services are followed,
 * the schedules are checked, and only then does Quartz start. At shutdown Quartz stops first, then the engine, then
 * the followers. A step that fails is logged and does not keep the later ones from running.
 */
@Component
@Slf4j
public class Startup {

    static final Duration CHECK_AGAIN = Duration.ofSeconds(15);
    static final Duration CHECK_EVERY = Duration.ofMinutes(2);

    private final Engine engine;
    private final Followers followers;
    private final ScheduleCheck check;
    private final Scheduler quartz;
    private final TaskScheduler later;
    private final Clock clock;
    private final HomeControlSonos sonos;
    private final HomeControlHue hue;
    private final Executor executor;
    private final ApplicationExit exit;
    private volatile boolean closing;
    private volatile boolean failed;

    /** Makes it. */
    public Startup(Engine engine, Followers followers, ScheduleCheck check, Scheduler quartz,
            TaskScheduler taskScheduler, Clock clock, HomeControlSonos sonos, HomeControlHue hue,
            Executor backgroundExecutor, ApplicationExit exit) {
        this.engine = engine;
        this.followers = followers;
        this.check = check;
        this.quartz = quartz;
        this.later = taskScheduler;
        this.clock = clock;
        this.sonos = sonos;
        this.hue = hue;
        this.executor = backgroundExecutor;
        this.exit = exit;
    }

    /** Starts everything. */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        step("take up saved sessions", engine::resume);
        step("follow the services", followers::start);
        checkSchedules();
        startQuartz();
        executor.execute(this::report);
    }

    private static void step(String what, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.error("Could not {}", what, e);
        }
    }

    /** Checks now, and again later: soon after a failure, and every few minutes while all is well. */
    private void checkSchedules() {
        if (closing) {
            return;
        }
        Duration wait = CHECK_EVERY;
        try {
            check.run();
            failed = false;
        } catch (RuntimeException e) {
            wait = CHECK_AGAIN;
            if (!failed) {
                log.error("The alarm schedules could not be checked; it is tried again", e);
            }
            failed = true;
        }
        later.schedule(this::checkSchedules, clock.instant().plus(wait));
    }

    /**
     * Without Quartz no alarm rings, and starting it a second time in one process would skip its recovery and lose
     * firings, so the app ends and is started again.
     */
    private void startQuartz() {
        try {
            quartz.start();
        } catch (SchedulerException | RuntimeException e) {
            log.error("Quartz could not start, so no alarm would ring: liminal is stopping to be started again", e);
            exit.fail();
        }
    }

    private void report() {
        log.info("sonos-service {} at start-up", sonos.state().isPresent() ? "answered" : "did NOT answer");
        log.info("hue-service {} at start-up", hue.state().isPresent() ? "answered" : "did NOT answer");
    }

    /** Ends everything, sending nothing to the speakers: deploying liminal does not stop the music. */
    @EventListener(ContextClosedEvent.class)
    public void stop() {
        closing = true;
        step("stop Quartz", () -> {
            try {
                quartz.standby();
            } catch (SchedulerException e) {
                throw new IllegalStateException(e);
            }
        });
        step("end the sessions", engine::shutdown);
        step("stop following the services", followers::close);
    }
}
