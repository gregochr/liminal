package org.gregochr.liminal.service.alarm;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.repository.AlarmRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.concurrent.Executors;

/**
 * Switches off a one-off that has had its firing, also one stopped or given up before it was saved. One that cannot be
 * switched off is remembered, so that the schedule check tries again and does not ring it a second time.
 */
@Component
@Slf4j
public class OneOffs {

    private final AlarmRepository alarms;
    private final AlarmTimes times;
    private final FiringLedger ledger;
    private final TransactionTemplate transactions;
    private final StoreBound store;

    /** Makes it. */
    public OneOffs(AlarmRepository alarms, AlarmTimes times, FiringLedger ledger, PlatformTransactionManager manager,
            StoreBound store) {
        this.alarms = alarms;
        this.times = times;
        this.ledger = ledger;
        this.transactions = new TransactionTemplate(manager);
        this.store = store;
    }

    /**
     * Switches the alarm off if it is a one-off that is not due later than the firing was.
     *
     * @return whether that is settled
     */
    boolean retire(long alarmId, Instant due) {
        Boolean settled = Contained.call(Executors.callable(() -> {
            LocalDateTime rang = LocalDateTime.ofInstant(due, times.zone());
            store.run(() -> transactions.executeWithoutResult(status -> alarms.findById(alarmId)
                .filter(alarm -> alarm.getAlarmType() == AlarmType.ONE_OFF)
                .filter(alarm -> !times.oneOffDue(alarm).isAfter(due))
                .ifPresent(alarm -> alarms.disableIfOfType(alarm.getId(), AlarmType.ONE_OFF,
                    rang.toLocalDate(), rang.toLocalTime()))));
            ledger.paid(alarmId);
        }, Boolean.TRUE), log, "A one-off alarm could not be switched off — alarmId=" + alarmId);
        if (settled == null) {
            ledger.owe(alarmId, due);
        }
        return settled != null;
    }
}
