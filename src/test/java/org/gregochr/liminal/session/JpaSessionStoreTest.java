package org.gregochr.liminal.session;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.SavedSession;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.SavedSessionRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class JpaSessionStoreTest {

    private static final Instant STARTED = Instant.parse("2026-12-24T07:00:00Z");

    @Autowired
    private SavedSessionRepository sessions;

    @Autowired
    private AlarmRepository alarms;

    @Autowired
    private UserRepository users;

    @Autowired
    private PlatformTransactionManager manager;

    private SessionStore store;

    private User user;

    @BeforeEach
    void makeStore() {
        store = new JpaSessionStore(sessions, alarms, manager, ZoneOffset.UTC);
        user = users.save(User.builder().username("sleeper").passwordHash("x").displayName("S")
            .role(Role.USER).build());
    }

    @AfterEach
    void clear() {
        sessions.deleteAll();
        alarms.deleteAll();
        users.deleteAll();
    }

    private Alarm alarm(AlarmType type) {
        return alarms.save(Alarm.builder().user(user).alarmType(type).wakeTime(LocalTime.of(7, 0)).startVolume(10)
            .targetVolume(40).rampDurationMinutes(20).build());
    }

    private static SavedSession record(String key, SessionKind kind, long owner) {
        return SavedSession.builder().sessionKey(key).kind(kind.name()).ownerId(owner).userId(1).rooms("lounge")
            .lights("").played("").startedAt(STARTED).endsAt(STARTED.plusSeconds(600))
            .deadline(STARTED.plusSeconds(600)).build();
    }

    @Test
    void aSessionIsAddedOnce() {
        assertThat(store.add(record("sleep-1-1", SessionKind.SLEEP, 1))).isTrue();
        assertThat(store.add(record("sleep-1-1", SessionKind.SLEEP, 1))).isFalse();
        assertThat(store.exists("sleep-1-1")).isTrue();
        assertThat(store.exists("sleep-1-2")).isFalse();
    }

    @Test
    void addingAWakeDisablesAOneOffAlarmAndNoOther() {
        Alarm once = alarm(AlarmType.ONE_OFF);
        Alarm weekly = alarm(AlarmType.RECURRING);

        store.add(record("wake-1-1", SessionKind.WAKE, once.getId()));
        store.add(record("wake-2-1", SessionKind.WAKE, weekly.getId()));

        assertThat(alarms.findById(once.getId())).get().extracting(Alarm::getEnabled).isEqualTo(false);
        assertThat(alarms.findById(weekly.getId())).get().extracting(Alarm::getEnabled).isEqualTo(true);
    }

    @Test
    void disablingWritesThatOneColumnOnly() {
        Alarm once = alarm(AlarmType.ONE_OFF);
        TransactionTemplate outer = new TransactionTemplate(manager);
        outer.executeWithoutResult(status -> {
            Alarm read = alarms.findById(once.getId()).orElseThrow();
            // Somebody else retimes it, and commits, while it is held here as it was.
            TransactionTemplate other = new TransactionTemplate(manager);
            other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            other.executeWithoutResult(inner -> alarms.findById(once.getId()).orElseThrow()
                .setWakeTime(LocalTime.of(8, 0)));
            assertThat(read.getWakeTime()).isEqualTo(LocalTime.of(7, 0));
            alarms.disableIfOfType(once.getId(), AlarmType.ONE_OFF, LocalDate.of(2100, 1, 1));
        });

        assertThat(alarms.findById(once.getId())).get().satisfies(alarm -> {
            assertThat(alarm.getWakeTime()).isEqualTo(LocalTime.of(8, 0));
            assertThat(alarm.getEnabled()).isFalse();
        });
    }

    @Test
    void itCommitsForItselfWhateverItsCallerDoes() {
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            store.add(record("sleep-1-1", SessionKind.SLEEP, 1));
            status.setRollbackOnly();
        });

        assertThat(store.exists("sleep-1-1")).isTrue();
    }

    @Test
    void theOpenAndTheLatelyEndedAreReadOldestFirst() {
        SavedSession open = record("sleep-1-2", SessionKind.SLEEP, 1);
        SavedSession late = record("sleep-1-1", SessionKind.SLEEP, 1);
        late.setStartedAt(STARTED.minusSeconds(100));
        late.setEndedAt(STARTED);
        SavedSession old = record("sleep-1-0", SessionKind.SLEEP, 1);
        old.setEndedAt(STARTED.minusSeconds(7200));
        store.add(open);
        store.add(late);
        store.add(old);
        open.setStoppedAt(STARTED);
        store.update(open);

        assertThat(store.openOrEndedSince(STARTED.minusSeconds(3600))).extracting(SavedSession::getSessionKey)
            .containsExactly("sleep-1-1", "sleep-1-2");
        assertThat(store.openOrEndedSince(STARTED.minusSeconds(3600)).get(1).getStoppedAt()).isEqualTo(STARTED);
    }
}
