package org.gregochr.liminal.session;

import java.time.ZoneId;
import java.time.LocalDateTime;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.SavedSession;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.SavedSessionRepository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * Sessions in the database. It opens its own transactions, so that a session is committed when it says so, whoever
 * calls it.
 */
public final class JpaSessionStore implements SessionStore {

    private final SavedSessionRepository sessions;
    private final AlarmRepository alarms;
    private final TransactionTemplate transactions;
    private final ZoneId zone;

    /**
     * Makes the store.
     *
     * @param sessions the sessions
     * @param alarms the alarms
     * @param manager what runs transactions
     * @param zone the zone alarms' dates are in
     */
    public JpaSessionStore(SavedSessionRepository sessions, AlarmRepository alarms,
            PlatformTransactionManager manager, ZoneId zone) {
        this.zone = zone;
        this.sessions = sessions;
        this.alarms = alarms;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public boolean add(SavedSession session) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            if (sessions.existsById(session.getSessionKey())) {
                return false;
            }
            sessions.save(session);
            if (SessionKind.WAKE.name().equals(session.getKind())) {
                // One that has been set for later than this firing was due is left to ring then.
                LocalDateTime due = LocalDateTime.ofInstant(session.getStartedAt(), zone);
                alarms.disableIfOfType(session.getOwnerId(), AlarmType.ONE_OFF, due.toLocalDate(), due.toLocalTime());
            }
            return true;
        }));
    }

    @Override
    public void update(SavedSession session) {
        transactions.executeWithoutResult(status -> sessions.save(session));
    }

    @Override
    public boolean exists(String sessionKey) {
        return Boolean.TRUE.equals(transactions.execute(status -> sessions.existsById(sessionKey)));
    }

    @Override
    public void deleteEndedBefore(Instant before) {
        transactions.executeWithoutResult(status -> sessions.deleteEndedBefore(before));
    }

    @Override
    public List<SavedSession> openOrEndedSince(Instant since) {
        return transactions.execute(status -> sessions.findOpenOrEndedSince(since));
    }
}
