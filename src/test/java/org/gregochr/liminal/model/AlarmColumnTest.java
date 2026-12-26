package org.gregochr.liminal.model;

import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** What the database keeps of an alarm. Each save and read is its own transaction, so nothing is read from memory. */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AlarmColumnTest {

    @Autowired private AlarmRepository alarms;
    @Autowired private UserRepository users;

    @Test
    void aFractionOfASecondInAWakeTimeIsKept() {
        User user = users.save(User.builder().username("column").displayName("C").passwordHash("x").role(Role.USER)
            .build());
        LocalTime written = LocalTime.of(6, 59, 30, 750_000_000);

        Long id = alarms.save(Alarm.builder().user(user).alarmType(AlarmType.RECURRING).days(List.of(DayOfWeek.MONDAY))
            .wakeTime(written).startVolume(1).targetVolume(2).rampDurationMinutes(3).build()).getId();

        try {
            assertThat(alarms.findById(id).orElseThrow().getWakeTime()).isEqualTo(written);
        } finally {
            alarms.deleteById(id);
            users.delete(user);
        }
    }
}
