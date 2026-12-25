package org.gregochr.liminal.controller;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.service.StopAnswers;
import org.gregochr.liminal.service.alarm.AlarmService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What the create and change requests make of each kind of body, and what is refused before the service. */
@ExtendWith(MockitoExtension.class)
class AlarmBodyTest {

    private static final long ALARM = 11L;

    private static final String FIELDS = "\"alarmType\":\"ONE_OFF\",\"days\":[\"MONDAY\"],\"date\":\"2027-03-01\","
        + "\"wakeTime\":\"07:30\",\"startVolume\":5,\"targetVolume\":30,\"rampDurationMinutes\":10";

    private static final String BODY = "{" + FIELDS + "}";

    @Mock private AlarmService alarms;
    @Captor private ArgumentCaptor<Alarm> sent;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mvc.signIn();
        mvc = Mvc.of(new AlarmController(alarms, new StopAnswers()));
    }

    @AfterEach
    void signOut() {
        Mvc.signOut();
    }

    private ResultActions create(String body) throws Exception {
        return mvc.perform(post("/api/alarms").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions change(String body) throws Exception {
        return mvc.perform(put("/api/alarms/11").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Alarm created(String body) throws Exception {
        create(body).andExpect(status().isCreated());
        verify(alarms).create(eq(Mvc.USER), sent.capture());
        return sent.getValue();
    }

    @Test
    void everyChoiceReachesTheService() throws Exception {
        change("{" + FIELDS + ",\"enabled\":false}").andExpect(status().isOk());

        verify(alarms).update(eq(Mvc.USER), eq(ALARM), sent.capture());
        assertThat(sent.getValue()).usingRecursiveComparison().isEqualTo(Alarm.builder()
            .alarmType(AlarmType.ONE_OFF).days(List.of(DayOfWeek.MONDAY)).date(LocalDate.of(2027, 3, 1))
            .wakeTime(LocalTime.of(7, 30)).startVolume(5).targetVolume(30).rampDurationMinutes(10).enabled(false)
            .build());
    }

    @Test
    void anAlarmThatDoesNotSayIsOn() throws Exception {
        assertThat(created(BODY).getEnabled()).isTrue();
    }

    @Test
    void anAlarmWithANullForOnIsNotTakenAsOff() throws Exception {
        assertThat(created("{" + FIELDS + ",\"enabled\":null}").getEnabled()).isNotEqualTo(Boolean.FALSE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "\"id\":99",
        "\"id\":null",
        "\"user\":{\"id\":9999,\"username\":\"victim\"}",
        "\"user\":\"junk\"",
        "\"stoppedAt\":\"2026-01-01T00:00:00Z\"",
        "\"stoppedAt\":\"junk\"",
        "\"somethingElse\":[1,2]"})
    void whatIsNotAPersonsToChooseIsIgnored(String extra) throws Exception {
        Alarm alarm = created("{" + FIELDS + "," + extra + "}");

        assertThat(alarm.getUser()).isNull();
        assertThat(alarm.getStoppedAt()).isNull();
        assertThat(alarm.getStartVolume()).isEqualTo(5);
    }

    @Test
    void whatIsNotThereIsLeftForTheServiceToRefuse() throws Exception {
        Alarm alarm = created("{\"wakeTime\":\"07:30\",\"startVolume\":5,\"targetVolume\":30,"
            + "\"rampDurationMinutes\":10}");

        assertThat(alarm.getAlarmType()).isNull();
        assertThat(alarm.getDays()).isNull();
        assertThat(alarm.getDate()).isNull();
    }

    @Test
    void theEndsOfTheRangesAreTaken() throws Exception {
        Alarm alarm = created("{\"wakeTime\":\"07:30\",\"startVolume\":0,\"targetVolume\":100,"
            + "\"rampDurationMinutes\":240}");

        assertThat(alarm.getStartVolume()).isZero();
        assertThat(alarm.getTargetVolume()).isEqualTo(100);
        assertThat(alarm.getRampDurationMinutes()).isEqualTo(240);
    }

    @Test
    void numbersSentAsTextOrWithAFractionAreTaken() throws Exception {
        Alarm alarm = created("{\"wakeTime\":\"07:30\",\"startVolume\":\"5\",\"targetVolume\":30.9,"
            + "\"rampDurationMinutes\":1}");

        assertThat(alarm.getStartVolume()).isEqualTo(5);
        assertThat(alarm.getTargetVolume()).isEqualTo(30);
        assertThat(alarm.getRampDurationMinutes()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "\"startVolume\":5 | \"startVolume\":-1 | startVolume | Choose a starting volume from 0 to 100.",
        "\"startVolume\":5 | \"startVolume\":101 | startVolume | Choose a starting volume from 0 to 100.",
        "\"startVolume\":5 | \"startVolume\":null | startVolume | Choose a starting volume.",
        "\"targetVolume\":30 | \"targetVolume\":-1 | targetVolume | Choose a volume to wake to from 0 to 100.",
        "\"targetVolume\":30 | \"targetVolume\":101 | targetVolume | Choose a volume to wake to from 0 to 100.",
        "\"targetVolume\":30 | \"targetVolume\":null | targetVolume | Choose a volume to wake to.",
        "\"rampDurationMinutes\":10 | \"rampDurationMinutes\":0 | rampDurationMinutes "
            + "| Choose how long the music takes to rise from 1 to 240 minutes.",
        "\"rampDurationMinutes\":10 | \"rampDurationMinutes\":241 | rampDurationMinutes "
            + "| Choose how long the music takes to rise from 1 to 240 minutes.",
        "\"rampDurationMinutes\":10 | \"rampDurationMinutes\":null | rampDurationMinutes "
            + "| Choose how long the music takes to rise.",
        "\"wakeTime\":\"07:30\" | \"wakeTime\":null | wakeTime | Choose a time."})
    void aFieldThatWillNotDoIsNamed(String good, String bad, String field, String sentence) throws Exception {
        String answer = "{\"error\":\"Validation failed\",\"fields\":{\"" + field + "\":\"" + sentence + "\"}}";

        create(BODY.replace(good, bad)).andExpect(status().isBadRequest())
            .andExpect(content().json(answer, JsonCompareMode.STRICT));
        change(BODY.replace(good, bad)).andExpect(status().isBadRequest())
            .andExpect(content().json(answer, JsonCompareMode.STRICT));
        verifyNoInteractions(alarms);
    }

    @Test
    void anEmptyAlarmIsToldEverythingItNeeds() throws Exception {
        create("{}").andExpect(status().isBadRequest())
            .andExpect(content().json("{\"error\":\"Validation failed\",\"fields\":{"
                + "\"wakeTime\":\"Choose a time.\",\"startVolume\":\"Choose a starting volume.\","
                + "\"targetVolume\":\"Choose a volume to wake to.\","
                + "\"rampDurationMinutes\":\"Choose how long the music takes to rise.\"}}", JsonCompareMode.STRICT));
        verifyNoInteractions(alarms);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"alarmType\":\"WEEKLY\"}",
        "{\"days\":[\"Mon\"]}",
        "{\"date\":\"tomorrow\"}",
        "{\"wakeTime\":\"7am\"}",
        "{\"startVolume\":\"loud\"}",
        "{\"enabled\":\"perhaps\"}",
        "{\"id\":\"eleven\"}",
        "[]",
        "null",
        ""})
    void aBodyThatCannotBeReadIsRefused(String body) throws Exception {
        String answer = "{\"error\":\"That request could not be read.\"}";

        create(body).andExpect(status().isBadRequest()).andExpect(content().json(answer, JsonCompareMode.STRICT));
        change(body).andExpect(status().isBadRequest()).andExpect(content().json(answer, JsonCompareMode.STRICT));
        verifyNoInteractions(alarms);
    }
}
