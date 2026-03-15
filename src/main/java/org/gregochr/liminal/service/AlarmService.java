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
        log.info("Created alarm {} for user {}", saved.getId(), saved.getUser().getId());
        return saved;
    }

    public Alarm updateAlarm(Long id, Alarm updated) throws SchedulerException {
        Alarm existing = alarmRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Alarm not found: " + id));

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
        log.info("Updated alarm {}", saved.getId());
        return saved;
    }

    public void deleteAlarm(Long id) throws SchedulerException {
        schedulerService.unscheduleAlarm(id);
        alarmRepository.deleteById(id);
        log.info("Deleted alarm {}", id);
    }

    public Alarm setEnabled(Long id, boolean enabled) throws SchedulerException {
        Alarm alarm = alarmRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Alarm not found: " + id));

        alarm.setEnabled(enabled);
        Alarm saved = alarmRepository.save(alarm);
        schedulerService.scheduleAlarm(saved);
        log.info("Alarm {} enabled={}", id, enabled);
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
