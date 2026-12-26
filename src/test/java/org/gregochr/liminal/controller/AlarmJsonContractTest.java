package org.gregochr.liminal.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.support.ProductionObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Wire-contract tests for the alarm request body, {@link AlarmRequest}.
 *
 * <p>These exist because other alarm tests build the entity in Java —
 * {@code Alarm.builder().days(List.of(DayOfWeek.MONDAY))} — and so never crosses the
 * JSON boundary the browser actually posts across. That blind spot hid a total
 * outage of recurring alarms: the frontend sent {@code ["Mon","Tue"]}, Jackson
 * could not map those onto {@code List<DayOfWeek>}, every save 400'd, and the UI
 * discarded the error into {@code console.error}.
 *
 * <p>The day strings asserted here are the literal contents of
 * {@code frontend/src/constants.js}. If that file changes, this test must change
 * with it — that coupling is the point.
 */
class AlarmJsonContractTest {

    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        // The mapper production uses, not a lookalike: a bare Jackson 2 ObjectMapper has no
        // java.time support and throws on Alarm's LocalTime / LocalDate.
        mapper = ProductionObjectMapper.create();
    }

    /** The alarm the controller hands to the service for this body. */
    private Alarm read(String body) throws JsonProcessingException {
        return mapper.readValue(body, AlarmRequest.class).toAlarm();
    }

    @Test
    void deserialisesTheDayNamesTheFrontendSends() throws Exception {
        String body = """
                {
                  "alarmType": "RECURRING",
                  "days": ["MONDAY","TUESDAY","WEDNESDAY","THURSDAY","FRIDAY"],
                  "date": null,
                  "wakeTime": "07:30",
                  "startVolume": 10,
                  "targetVolume": 60,
                  "rampDurationMinutes": 20,
                  "enabled": true
                }
                """;

        Alarm alarm = read(body);

        assertThat(alarm.getDays()).containsExactly(
                DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY, DayOfWeek.FRIDAY);
        assertThat(alarm.getAlarmType()).isEqualTo(AlarmType.RECURRING);
        assertThat(alarm.getWakeTime()).isEqualTo(LocalTime.of(7, 30));
        assertThat(alarm.getStartVolume()).isEqualTo(10);
        assertThat(alarm.getTargetVolume()).isEqualTo(60);
        assertThat(alarm.getRampDurationMinutes()).isEqualTo(20);
        assertThat(alarm.getEnabled()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"})
    void everyDayInTheFrontendConstantIsAValidDayOfWeek(String day) throws Exception {
        Alarm alarm = read("{\"days\":[\"" + day + "\"],\"wakeTime\":\"07:00\"}");

        assertThat(alarm.getDays()).containsExactly(DayOfWeek.valueOf(day));
    }

    @Test
    void abbreviatedDayNamesAreRejected() {
        // The exact payload that was silently failing in production. Guards against
        // anyone "tidying" constants.js back to short labels.
        assertThatThrownBy(() ->
                read("{\"days\":[\"Mon\"],\"wakeTime\":\"07:00\"}"))
                .hasMessageContaining("not one of the values accepted for Enum class");
    }

    @Test
    void serialisedDaysRoundTripBackToTheSameNames() throws Exception {
        Alarm alarm = Alarm.builder()
                .alarmType(AlarmType.RECURRING)
                .days(List.of(DayOfWeek.MONDAY, DayOfWeek.SATURDAY))
                .wakeTime(LocalTime.of(7, 30))
                .startVolume(10)
                .targetVolume(60)
                .rampDurationMinutes(20)
                .build();

        String json = mapper.writeValueAsString(alarm);

        // The read path matters as much as the write path: the edit modal matches
        // the days the server returns against the same constant it posts.
        assertThat(json).contains("\"MONDAY\"").contains("\"SATURDAY\"");
        assertThat(read(json).getDays())
                .containsExactly(DayOfWeek.MONDAY, DayOfWeek.SATURDAY);
    }

    @Test
    void oneOffAlarmCarriesADateAndNoDays() throws Exception {
        String body = """
                {
                  "alarmType": "ONE_OFF",
                  "days": [],
                  "date": "2026-09-01",
                  "wakeTime": "06:15",
                  "startVolume": 5,
                  "targetVolume": 40,
                  "rampDurationMinutes": 15,
                  "enabled": true
                }
                """;

        Alarm alarm = read(body);

        assertThat(alarm.getAlarmType()).isEqualTo(AlarmType.ONE_OFF);
        assertThat(alarm.getDays()).isEmpty();
        assertThat(alarm.getDate()).isEqualTo("2026-09-01");
    }

    @Test
    void anAlarmRequestCannotSetAnOwner() throws Exception {
        // The body has no way to express an owner, so a caller cannot create an alarm on someone else's speakers
        // even if the service layer later stopped overwriting it.
        Alarm alarm = read("""
                {"alarmType":"RECURRING","days":["MONDAY"],"wakeTime":"07:30",
                 "startVolume":10,"targetVolume":60,"rampDurationMinutes":20,"enabled":true,
                 "user":{"id":9999,"username":"victim"}}
                """);

        assertThat(alarm.getUser()).isNull();
    }
}
