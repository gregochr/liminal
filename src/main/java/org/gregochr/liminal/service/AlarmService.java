package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.Alarm;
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

    public Optional<Alarm> getAlarm(Long id) {
        return alarmRepository.findById(id);
    }

    public Alarm createAlarm(Alarm alarm) throws SchedulerException {
        Alarm saved = alarmRepository.save(alarm);
        schedulerService.scheduleAlarm(saved);
        log.info("Alarm created — alarmId={}, userId={}, type={}, time={}, days={}, volume={}%→{}%, ramp={}min, enabled={}",
                saved.getId(), saved.getUser().getId(), saved.getAlarmType(), saved.getWakeTime(),
                saved.getDays(), saved.getStartVolume(), saved.getTargetVolume(),
                saved.getRampDurationMinutes(), saved.getEnabled());
        return saved;
    }

    public Alarm updateAlarm(Long id, Alarm updated) throws SchedulerException {
        Alarm existing = alarmRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Alarm not found: " + id));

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

    public void deleteAlarm(Long id) throws SchedulerException {
        Alarm alarm = alarmRepository.findById(id).orElse(null);
        schedulerService.unscheduleAlarm(id);
        alarmRepository.deleteById(id);
        if (alarm != null) {
            log.info("Alarm deleted — alarmId={}, userId={}, type={}, time={}, days={}",
                    id, alarm.getUser().getId(), alarm.getAlarmType(), alarm.getWakeTime(), alarm.getDays());
        } else {
            log.info("Alarm deleted — alarmId={}", id);
        }
    }

    public Alarm setEnabled(Long id, boolean enabled) throws SchedulerException {
        Alarm alarm = alarmRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Alarm not found: " + id));

        alarm.setEnabled(enabled);
        Alarm saved = alarmRepository.save(alarm);
        schedulerService.scheduleAlarm(saved);
        log.info("Alarm toggled — alarmId={}, userId={}, enabled={}, time={}, days={}",
                id, alarm.getUser().getId(), enabled, alarm.getWakeTime(), alarm.getDays());
        return saved;
    }

    public Optional<Long> getActiveAlarmId() {
        return schedulerService.getActiveAlarmId();
    }

    public Instant snooze(Long id) throws SchedulerException {
        alarmRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Alarm not found: " + id));
        return schedulerService.snooze(id);
    }

    public void cancelSnooze(Long id) throws SchedulerException {
        schedulerService.cancelSnooze(id);
    }

    public void stop(Long id) throws SchedulerException {
        schedulerService.stop(id);
    }
}
