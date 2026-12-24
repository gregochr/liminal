package org.gregochr.liminal.session;

import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.WakeRun;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.WakeRunRepository;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Firings in the database. */
public final class JpaWakeRunStore implements WakeRunStore {

    private final WakeRunRepository runs;
    private final AlarmRepository alarms;
    private final TransactionOperations transactions;

    /**
     * Makes the store.
     *
     * @param runs the runs
     * @param alarms the alarms
     * @param transactions what runs work in one transaction
     */
    public JpaWakeRunStore(WakeRunRepository runs, AlarmRepository alarms, TransactionOperations transactions) {
        this.runs = runs;
        this.alarms = alarms;
        this.transactions = transactions;
    }

    @Override
    public boolean begin(long alarmId, long userId, Instant firedAt, Instant deadline) {
        Instant fired = stored(firedAt);
        return Boolean.TRUE.equals(transactions.execute(status -> {
            if (runs.findByAlarmIdAndFiredAt(alarmId, fired).isPresent()) {
                return false;
            }
            runs.save(WakeRun.builder().alarmId(alarmId).userId(userId).firedAt(fired).deadline(stored(deadline))
                .phase(WakeRun.Phase.STARTING).build());
            alarms.findById(alarmId).filter(alarm -> alarm.getAlarmType() == AlarmType.ONE_OFF).ifPresent(alarm -> {
                alarm.setEnabled(false);
                alarms.save(alarm);
            });
            return true;
        }));
    }

    @Override
    public void finish(long alarmId, Instant firedAt, WakeRun.Phase phase) {
        transactions.executeWithoutResult(status -> runs.findByAlarmIdAndFiredAt(alarmId, stored(firedAt))
            .filter(run -> run.getPhase() == WakeRun.Phase.STARTING).ifPresent(run -> move(run, phase)));
    }

    @Override
    public void stop(long alarmId) {
        transactions.executeWithoutResult(status -> runs.findByAlarmIdAndPhase(alarmId, WakeRun.Phase.STARTING)
            .forEach(run -> move(run, WakeRun.Phase.STOPPED)));
    }

    @Override
    public List<WakeRun> unfinished() {
        return runs.findByPhaseOrderByFiredAt(WakeRun.Phase.STARTING);
    }

    private void move(WakeRun run, WakeRun.Phase phase) {
        run.setPhase(phase);
        runs.save(run);
    }

    /** The database keeps microseconds at best; a firing must be found again by its time. */
    private static Instant stored(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MILLIS);
    }
}
