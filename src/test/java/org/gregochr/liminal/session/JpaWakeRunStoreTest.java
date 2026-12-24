package org.gregochr.liminal.session;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.model.WakeRun;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.repository.WakeRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class JpaWakeRunStoreTest {

    private static final Instant FIRED = Instant.parse("2026-12-14T07:00:00.123456789Z");

    @Autowired
    private WakeRunRepository runs;

    @Autowired
    private AlarmRepository alarms;

    @Autowired
    private UserRepository users;

    @Autowired
    private PlatformTransactionManager transactions;

    private JpaWakeRunStore store;

    @BeforeEach
    void clear() {
        runs.deleteAll();
        alarms.deleteAll();
        users.deleteAll();
        store = new JpaWakeRunStore(runs, alarms, new TransactionTemplate(transactions));
    }

    private Alarm alarm(AlarmType type) {
        User user = users.save(User.builder().username("sleeper").passwordHash("x").displayName("S")
            .role(Role.USER).build());
        return alarms.save(Alarm.builder().user(user).alarmType(type).wakeTime(LocalTime.of(7, 0)).startVolume(10)
            .targetVolume(40).rampDurationMinutes(20).build());
    }

    @ParameterizedTest
    @EnumSource(AlarmType.class)
    void beginningSavesTheRunAndDisablesOnlyAOneOff(AlarmType type) {
        Alarm alarm = alarm(type);

        assertThat(store.begin(alarm.getId(), 3, FIRED, FIRED.plusSeconds(600))).isTrue();

        assertThat(alarms.findById(alarm.getId()).orElseThrow().getEnabled()).isEqualTo(type != AlarmType.ONE_OFF);
        assertThat(store.unfinished()).singleElement().satisfies(run -> {
            assertThat(run.getAlarmId()).isEqualTo(alarm.getId());
            assertThat(run.getUserId()).isEqualTo(3);
            assertThat(run.getFiredAt()).isEqualTo(Instant.parse("2026-12-14T07:00:00.123Z"));
            assertThat(run.getDeadline()).isEqualTo(Instant.parse("2026-12-14T07:10:00.123Z"));
        });
    }

    @Test
    void aOneOffThatCannotBeDisabledLeavesNoRunSaved() {
        AlarmRepository failing = mock(AlarmRepository.class);
        Alarm oneOff = Alarm.builder().alarmType(AlarmType.ONE_OFF).build();
        when(failing.findById(99L)).thenReturn(Optional.of(oneOff));
        when(failing.save(oneOff)).thenThrow(new IllegalStateException("cannot save"));
        JpaWakeRunStore half = new JpaWakeRunStore(runs, failing, new TransactionTemplate(transactions));

        assertThatThrownBy(() -> half.begin(99, 3, FIRED, FIRED)).hasMessage("cannot save");

        assertThat(runs.count()).isZero();
    }

    @Test
    void aFiringIsBegunOnce() {
        store.begin(99, 3, FIRED, FIRED);

        assertThat(store.begin(99, 3, FIRED, FIRED)).isFalse();
        assertThat(runs.count()).isEqualTo(1);
    }

    @Test
    void onlyAStartingRunMovesOn() {
        store.begin(99, 3, FIRED, FIRED);

        store.finish(99, FIRED, WakeRun.Phase.RUNNING);
        store.finish(99, FIRED, WakeRun.Phase.FAILED);

        assertThat(runs.findAll()).singleElement().extracting(WakeRun::getPhase).isEqualTo(WakeRun.Phase.RUNNING);
        assertThat(store.unfinished()).isEmpty();
    }

    @Test
    void stoppingMarksOnlyThatAlarmsStartingRuns() {
        store.begin(99, 3, FIRED, FIRED);
        store.begin(100, 3, FIRED, FIRED);

        store.stop(99);

        assertThat(store.unfinished()).singleElement().extracting(WakeRun::getAlarmId).isEqualTo(100L);
    }

    @Test
    void theUnfinishedComeOldestFirst() {
        store.begin(100, 3, FIRED.plusSeconds(60), FIRED);
        store.begin(99, 3, FIRED, FIRED);

        assertThat(store.unfinished()).extracting(WakeRun::getAlarmId).containsExactly(99L, 100L);
    }
}
