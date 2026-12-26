package org.gregochr.liminal.session;

import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.LocalTime;
import java.time.ZoneId;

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
    void addingASleepDisablesNoAlarmWhoseNumberItsOwnerHappensToHave() {
        Alarm once = alarm(AlarmType.ONE_OFF);

        store.add(record("sleep-1-1", SessionKind.SLEEP, once.getId()));

        assertThat(alarms.findById(once.getId())).get().extracting(Alarm::getEnabled).isEqualTo(true);
    }

    @Test
    void aOneOffDatedAfterTheFiringIsLeftToRing() {
        Alarm later = alarm(AlarmType.ONE_OFF);
        later.setDate(LocalDate.ofInstant(STARTED, ZoneOffset.UTC).plusDays(1));
        alarms.save(later);
        Alarm today = alarm(AlarmType.ONE_OFF);
        today.setDate(LocalDate.ofInstant(STARTED, ZoneOffset.UTC));
        alarms.save(today);

        store.add(record("wake-1-1", SessionKind.WAKE, later.getId()));
        store.add(record("wake-2-1", SessionKind.WAKE, today.getId()));

        assertThat(alarms.findById(later.getId())).get().extracting(Alarm::getEnabled).isEqualTo(true);
        assertThat(alarms.findById(today.getId())).get().extracting(Alarm::getEnabled).isEqualTo(false);
    }

    @Test
    void aOneOffSetForLaterTheSameDayIsLeftToRingWhenASnoozeOfItRings() {
        Alarm later = alarm(AlarmType.ONE_OFF);
        later.setDate(LocalDate.ofInstant(STARTED, ZoneOffset.UTC));
        later.setWakeTime(LocalTime.of(7, 30));
        alarms.save(later);
        SavedSession snoozed = record("wake-1-1", SessionKind.WAKE, later.getId());
        snoozed.setStartedAt(STARTED.plusSeconds(540));

        store.add(snoozed);

        assertThat(alarms.findById(later.getId())).get().extracting(Alarm::getEnabled).isEqualTo(true);
    }

    @Test
    void theTimeOfAOneOffIsReadInTheConfiguredZone() {
        // 07:00 UTC is 08:00 in Paris: the alarm of 07:30 there has had its time.
        Alarm once = alarm(AlarmType.ONE_OFF);
        once.setDate(LocalDate.ofInstant(STARTED, ZoneOffset.UTC));
        once.setWakeTime(LocalTime.of(7, 30));
        alarms.save(once);

        new JpaSessionStore(sessions, alarms, manager, ZoneId.of("Europe/Paris"))
            .add(record("wake-1-1", SessionKind.WAKE, once.getId()));

        assertThat(alarms.findById(once.getId())).get().extracting(Alarm::getEnabled).isEqualTo(false);
    }

    @Test
    void theSaveAndTheDisablingAreOneTransaction() {
        AlarmRepository failing = mock(AlarmRepository.class);
        when(failing.disableIfOfType(7L, AlarmType.ONE_OFF, LocalDate.ofInstant(STARTED, ZoneOffset.UTC),
            LocalTime.of(7, 0))).thenThrow(new IllegalStateException("database down"));
        SessionStore broken = new JpaSessionStore(sessions, failing, manager, ZoneOffset.UTC);

        assertThatThrownBy(() -> broken.add(record("wake-7-1", SessionKind.WAKE, 7))).hasMessage("database down");
        assertThat(sessions.existsById("wake-7-1")).isFalse();
    }

    @Test
    void sessionsEndedLongAgoAreDeletedAndNoOther() {
        SavedSession old = record("sleep-1-1", SessionKind.SLEEP, 1);
        old.setEndedAt(STARTED);
        store.add(old);
        store.add(record("sleep-1-2", SessionKind.SLEEP, 1));

        store.deleteEndedBefore(STARTED.plusSeconds(1));

        assertThat(store.exists("sleep-1-1")).isFalse();
        assertThat(store.exists("sleep-1-2")).isTrue();
    }

    @Test
    void whatEachPartCameToIsKept() {
        SavedSession kept = record("wake-1-1", SessionKind.WAKE, 1);
        kept.setOver("music,hue:rooms/lamps");
        kept.setLosses(2);
        kept.setSoundedAt(STARTED);
        kept.setLostAt(STARTED.plusSeconds(1));
        kept.setLanded("sonos:lounge");
        kept.setStopLights(true);
        kept.setLeftOver("sonos:bed1=sleep-4-1");
        kept.setFades("sonos:lounge;12");

        store.add(kept);

        assertThat(store.openOrEndedSince(STARTED)).singleElement().satisfies(read -> {
            assertThat(read.getOver()).isEqualTo("music,hue:rooms/lamps");
            assertThat(read.getLosses()).isEqualTo(2);
            assertThat(read.getSoundedAt()).isEqualTo(STARTED);
            assertThat(read.getLostAt()).isEqualTo(STARTED.plusSeconds(1));
            assertThat(read.getLanded()).isEqualTo("sonos:lounge");
            assertThat(read.isStopLights()).isTrue();
            assertThat(read.getLeftOver()).isEqualTo("sonos:bed1=sleep-4-1");
            assertThat(read.getFades()).isEqualTo("sonos:lounge;12");
        });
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
            alarms.disableIfOfType(once.getId(), AlarmType.ONE_OFF, LocalDate.of(2100, 1, 1), LocalTime.MIDNIGHT);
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
