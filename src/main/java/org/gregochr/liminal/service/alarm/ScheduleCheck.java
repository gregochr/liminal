package org.gregochr.liminal.service.alarm;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Makes the schedule agree with the alarms: every enabled alarm has a right schedule, and jobs without an enabled
 * alarm go, except a pending snooze of an alarm that still exists.
 */
@Component
@Slf4j
public class ScheduleCheck {

    private final AlarmRepository alarms;
    private final AlarmSchedule schedule;
    private final AlarmLocks locks;

    /** Makes it. */
    public ScheduleCheck(AlarmRepository alarms, AlarmSchedule schedule, AlarmLocks locks) {
        this.alarms = alarms;
        this.schedule = schedule;
        this.locks = locks;
    }

    /** Checks everything; one alarm that fails does not keep the others from being checked. */
    public void run() {
        Set<Long> ids = new HashSet<>(schedule.alarmIds());
        alarms.findEnabledWithDays().forEach(alarm -> ids.add(alarm.getId()));
        int failed = 0;
        for (long id : ids) {
            try {
                locks.run(id, () -> check(id));
            } catch (RuntimeException e) {
                failed++;
                log.error("An alarm's schedule could not be checked — alarmId={}", id, e);
            }
        }
        if (failed > 0) {
            throw new IllegalStateException(failed + " alarm schedules could not be checked");
        }
        log.info("Alarm schedules checked — alarms={}", ids.size());
    }

    private void check(long id) {
        Optional<Alarm> alarm = alarms.findById(id);
        alarm.filter(found -> Boolean.TRUE.equals(found.getEnabled()))
            .ifPresentOrElse(schedule::repair, () -> schedule.removeAlarm(id));
        if (alarm.isPresent()) {
            schedule.repairSnooze(id);
        } else {
            schedule.cancelSnooze(id);
        }
    }
}
