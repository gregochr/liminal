package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.quartz.SchedulerException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Business rules for a user's alarms; keeps the stored alarm and its schedule in step. */
@Service
@Slf4j
public class AlarmService {

    private final AlarmRepository alarmRepository;
    private final SchedulerService schedulerService;

    /** Creates the service with the alarm store and the scheduler. */
    public AlarmService(AlarmRepository alarmRepository, SchedulerService schedulerService) {
        this.alarmRepository = alarmRepository;
        this.schedulerService = schedulerService;
    }

    /** Lists a user's alarms. */
    public List<Alarm> getAlarmsForUser(Long userId) {
        return alarmRepository.findByUserId(userId);
    }

    /** Finds one of a user's alarms, if it exists and is theirs. */
    public Optional<Alarm> getAlarm(Long id, Long userId) {
        return alarmRepository.findByIdAndUserId(id, userId);
    }

    /**
     * Resolves an alarm the caller owns, or throws.
     *
     * <p>Every id-based operation goes through here. The scoping lives in the query, so
     * ownership cannot be skipped by forgetting a check — which is exactly how six endpoints
     * shipped without one.
     */
    private Alarm requireOwned(Long id, Long userId) {
        return alarmRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new AlarmNotFoundException(id));
    }

    /** Saves a new alarm for the user and schedules it. */
    public Alarm createAlarm(Alarm alarm, Long userId) throws SchedulerException {
        // The owner comes from the authenticated principal, never the request body. Alarm.user
        // is nullable=false, so the body had to carry a user — and could carry anyone's,
        // letting a caller create an alarm on someone else's speakers.
        User owner = new User();
        owner.setId(userId);
        alarm.setUser(owner);
        alarm.setId(null);   // a client-supplied id must not overwrite an existing row

        Alarm saved = alarmRepository.save(alarm);
        schedulerService.scheduleAlarm(saved);
        log.info("Alarm created — alarmId={}, userId={}, type={}, time={}, days={}, volume={}%→{}%, ramp={}min, "
                        + "enabled={}",
                saved.getId(), saved.getUser().getId(), LogSafe.value(saved.getAlarmType()),
                LogSafe.value(saved.getWakeTime()), LogSafe.value(saved.getDays()),
                saved.getStartVolume(), saved.getTargetVolume(),
                saved.getRampDurationMinutes(), saved.getEnabled());
        return saved;
    }

    /** Updates one of the user's alarms and reschedules it. */
    public Alarm updateAlarm(Long id, Long userId, Alarm updated) throws SchedulerException {
        Alarm existing = requireOwned(id, userId);

        log.info("Alarm updating — alarmId={}, old: type={}, time={}, days={}, volume={}%→{}%, ramp={}min, enabled={}",
                id, existing.getAlarmType(), existing.getWakeTime(), existing.getDays(),
                existing.getStartVolume(), existing.getTargetVolume(),
                existing.getRampDurationMinutes(), existing.getEnabled());

        existing.setAlarmType(updated.getAlarmType());
        existing.setDays(updated.getDays());
        existing.setDate(updated.getDate());
        existing.setWakeTime(updated.getWakeTime());
        existing.setStartVolume(updated.getStartVolume());
        existing.setTargetVolume(updated.getTargetVolume());
        existing.setRampDurationMinutes(updated.getRampDurationMinutes());
        existing.setEnabled(updated.getEnabled());

        Alarm saved = alarmRepository.save(existing);
        schedulerService.scheduleAlarm(saved);
        log.info("Alarm updated — alarmId={}, new: type={}, time={}, days={}, volume={}%→{}%, ramp={}min, enabled={}",
                saved.getId(), LogSafe.value(saved.getAlarmType()), LogSafe.value(saved.getWakeTime()),
                LogSafe.value(saved.getDays()),
                saved.getStartVolume(), saved.getTargetVolume(),
                saved.getRampDurationMinutes(), saved.getEnabled());
        return saved;
    }

    /** Deletes one of the user's alarms and unschedules it. */
    public void deleteAlarm(Long id, Long userId) throws SchedulerException {
        Alarm alarm = requireOwned(id, userId);
        schedulerService.unscheduleAlarm(id);
        alarmRepository.deleteById(id);
        log.info("Alarm deleted — alarmId={}, userId={}, type={}, time={}, days={}",
                id, userId, alarm.getAlarmType(), alarm.getWakeTime(), alarm.getDays());
    }

    /** Enables or disables one of the user's alarms, scheduling or unscheduling it to match. */
    public Alarm setEnabled(Long id, Long userId, boolean enabled) throws SchedulerException {
        Alarm alarm = requireOwned(id, userId);

        alarm.setEnabled(enabled);
        Alarm saved = alarmRepository.save(alarm);
        schedulerService.scheduleAlarm(saved);
        log.info("Alarm toggled — alarmId={}, userId={}, enabled={}, time={}, days={}",
                id, alarm.getUser().getId(), enabled, alarm.getWakeTime(), alarm.getDays());
        return saved;
    }

    /** Returns the id of the user's alarm that is ringing now, if any. */
    public Optional<Long> getActiveAlarmId(Long userId) {
        // Was global: it returned the first active alarm of ANY user, so one household member
        // saw another's alarm as their own — and the UI's Stop button then acted on it.
        return schedulerService.getActiveAlarmIdForUser(userId);
    }

    /** Snoozes the user's ringing alarm and returns when it will ring again. */
    public Instant snooze(Long id, Long userId) throws SchedulerException {
        requireOwned(id, userId);
        return schedulerService.snooze(id);
    }

    /** Cancels a snooze the user has pending on an alarm. */
    public void cancelSnooze(Long id, Long userId) throws SchedulerException {
        requireOwned(id, userId);
        schedulerService.cancelSnooze(id);
    }

    /** Stops the user's ringing alarm. */
    public void stop(Long id, Long userId) throws SchedulerException {
        requireOwned(id, userId);
        schedulerService.stop(id);
    }
}
