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

@Service
@Slf4j
public class AlarmService {

    private final AlarmRepository alarmRepository;
    private final SchedulerService schedulerService;

    public AlarmService(AlarmRepository alarmRepository, SchedulerService schedulerService) {
        this.alarmRepository = alarmRepository;
        this.schedulerService = schedulerService;
    }

    public List<Alarm> getAlarmsForUser(Long userId) {
        return alarmRepository.findByUserId(userId);
    }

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
        log.info("Alarm created — alarmId={}, userId={}, type={}, time={}, days={}, volume={}%→{}%, ramp={}min, enabled={}",
                saved.getId(), saved.getUser().getId(), saved.getAlarmType(), saved.getWakeTime(),
                saved.getDays(), saved.getStartVolume(), saved.getTargetVolume(),
                saved.getRampDurationMinutes(), saved.getEnabled());
        return saved;
    }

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
                saved.getId(), saved.getAlarmType(), saved.getWakeTime(), saved.getDays(),
                saved.getStartVolume(), saved.getTargetVolume(),
                saved.getRampDurationMinutes(), saved.getEnabled());
        return saved;
    }

    public void deleteAlarm(Long id, Long userId) throws SchedulerException {
        Alarm alarm = requireOwned(id, userId);
        schedulerService.unscheduleAlarm(id);
        alarmRepository.deleteById(id);
        log.info("Alarm deleted — alarmId={}, userId={}, type={}, time={}, days={}",
                id, userId, alarm.getAlarmType(), alarm.getWakeTime(), alarm.getDays());
    }

    public Alarm setEnabled(Long id, Long userId, boolean enabled) throws SchedulerException {
        Alarm alarm = requireOwned(id, userId);

        alarm.setEnabled(enabled);
        Alarm saved = alarmRepository.save(alarm);
        schedulerService.scheduleAlarm(saved);
        log.info("Alarm toggled — alarmId={}, userId={}, enabled={}, time={}, days={}",
                id, alarm.getUser().getId(), enabled, alarm.getWakeTime(), alarm.getDays());
        return saved;
    }

    public Optional<Long> getActiveAlarmId(Long userId) {
        // Was global: it returned the first active alarm of ANY user, so one household member
        // saw another's alarm as their own — and the UI's Stop button then acted on it.
        return schedulerService.getActiveAlarmIdForUser(userId);
    }

    public Instant snooze(Long id, Long userId) throws SchedulerException {
        requireOwned(id, userId);
        return schedulerService.snooze(id);
    }

    public void cancelSnooze(Long id, Long userId) throws SchedulerException {
        requireOwned(id, userId);
        schedulerService.cancelSnooze(id);
    }

    public void stop(Long id, Long userId) throws SchedulerException {
        requireOwned(id, userId);
        schedulerService.stop(id);
    }
}
