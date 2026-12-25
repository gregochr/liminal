package org.gregochr.liminal.controller;

import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.StopAnswers;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.service.alarm.AlarmNotFoundException;
import org.gregochr.liminal.service.alarm.AlarmService;
import org.gregochr.liminal.service.alarm.PendingSnooze;
import org.gregochr.liminal.session.StopOutcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class AlarmControllerTest {

    private static final long ALARM = 11L;
    private static final String ENABLED_PATH = "/api/alarms/11/enabled";
    private static final String SNOOZE_PATH = "/api/alarms/11/snooze";

    private static final String BODY = "{\"alarmType\":\"RECURRING\",\"days\":[\"MONDAY\"],"
        + "\"wakeTime\":\"07:30\",\"startVolume\":5,\"targetVolume\":30,\"rampDurationMinutes\":10}";

    private static final String WIRE = "{\"id\":11,\"alarmType\":\"RECURRING\",\"days\":[\"MONDAY\"],"
        + "\"date\":null,\"wakeTime\":\"07:30:00\",\"startVolume\":5,\"targetVolume\":30,"
        + "\"rampDurationMinutes\":10,\"enabled\":true}";

    @Mock private AlarmService alarms;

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

    private static Alarm saved() {
        return Alarm.builder().id(ALARM).alarmType(AlarmType.RECURRING).days(List.of(DayOfWeek.MONDAY))
            .wakeTime(LocalTime.of(7, 30)).startVolume(5).targetVolume(30).rampDurationMinutes(10).build();
    }

    private static boolean asSent(Alarm alarm) {
        return alarm.getAlarmType() == AlarmType.RECURRING && alarm.getDays().equals(List.of(DayOfWeek.MONDAY))
            && alarm.getWakeTime().equals(LocalTime.of(7, 30)) && alarm.getStartVolume() == 5
            && alarm.getTargetVolume() == 30 && alarm.getRampDurationMinutes() == 10;
    }

    @Test
    void listsTheSignedInUsersAlarms() throws Exception {
        when(alarms.list(Mvc.USER)).thenReturn(List.of(saved()));

        mvc.perform(get("/api/alarms")).andExpect(status().isOk())
            .andExpect(content().json("[" + WIRE + "]", JsonCompareMode.STRICT));
    }

    @Test
    void createsAnAlarmForTheSignedInUser() throws Exception {
        when(alarms.create(eq(Mvc.USER), argThat(AlarmControllerTest::asSent))).thenReturn(saved());

        mvc.perform(post("/api/alarms").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isCreated())
            .andExpect(content().json(WIRE, JsonCompareMode.STRICT));
    }

    @Test
    void changesTheAlarmNamedInThePath() throws Exception {
        when(alarms.update(eq(Mvc.USER), eq(ALARM), argThat(AlarmControllerTest::asSent))).thenReturn(saved());

        mvc.perform(put("/api/alarms/11").contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isOk())
            .andExpect(content().json(WIRE, JsonCompareMode.STRICT));
    }

    @Test
    void aVolumeOutOfRangeIsRefusedBeforeAnythingIsSaved() throws Exception {
        mvc.perform(post("/api/alarms").contentType(MediaType.APPLICATION_JSON)
                .content(BODY.replace("\"targetVolume\":30", "\"targetVolume\":101")))
            .andExpect(status().isBadRequest())
            .andExpect(content().json("{\"error\":\"Validation failed\",\"fields\":"
                + "{\"targetVolume\":\"Choose a volume to wake to from 0 to 100.\"}}", JsonCompareMode.STRICT));
        mvc.perform(put("/api/alarms/11").contentType(MediaType.APPLICATION_JSON)
                .content(BODY.replace("\"startVolume\":5", "\"startVolume\":-1")))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(alarms);
    }

    @Test
    void aBodyThatCannotBeReadIsRefused() throws Exception {
        mvc.perform(post("/api/alarms").contentType(MediaType.APPLICATION_JSON)
                .content(BODY.replace("MONDAY", "Mon")))
            .andExpect(status().isBadRequest())
            .andExpect(content().json("{\"error\":\"That request could not be read.\"}", JsonCompareMode.STRICT));
        verifyNoInteractions(alarms);
    }

    @Test
    void deletesTheAlarm() throws Exception {
        mvc.perform(delete("/api/alarms/11")).andExpect(status().isNoContent()).andExpect(content().string(""));

        verify(alarms).delete(Mvc.USER, ALARM);
    }

    @Test
    void anAlarmThatIsNotTheirsIsAnswered404() throws Exception {
        when(alarms.setEnabled(Mvc.USER, ALARM, true)).thenThrow(new AlarmNotFoundException(ALARM));

        mvc.perform(patch(ENABLED_PATH).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
            .andExpect(status().isNotFound())
            .andExpect(content().json("{\"error\":\"There is no such alarm.\"}", JsonCompareMode.STRICT));
    }

    @Test
    void switchesAnAlarmOff() throws Exception {
        when(alarms.setEnabled(Mvc.USER, ALARM, false)).thenReturn(saved());

        mvc.perform(patch(ENABLED_PATH).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(status().isOk())
            .andExpect(content().json(WIRE, JsonCompareMode.STRICT));
    }

    @Test
    void switchingWithoutSayingWhichWayIsRefused() throws Exception {
        mvc.perform(patch(ENABLED_PATH).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().json("{\"error\":\"Please check what you entered.\","
                + "\"fields\":{\"enabled\":\"This is missing.\"}}", JsonCompareMode.STRICT));
        verifyNoInteractions(alarms);
    }

    @Test
    void snoozingSaysWhenItRingsAgain() throws Exception {
        when(alarms.snooze(Mvc.USER, ALARM))
            .thenReturn(new PendingSnooze(ALARM, Instant.parse("2026-03-02T07:09:00Z")));

        mvc.perform(post(SNOOZE_PATH)).andExpect(status().isOk())
            .andExpect(content().json("{\"alarmId\":11,\"restartAt\":\"2026-03-02T07:09:00Z\"}",
                JsonCompareMode.STRICT));
    }

    @Test
    void aSnoozeThatCannotBeHadSaysWhy() throws Exception {
        when(alarms.snooze(Mvc.USER, ALARM)).thenThrow(new ConflictException("Already."),
            new UnavailableException("Starting up."));

        mvc.perform(post(SNOOZE_PATH)).andExpect(status().isConflict())
            .andExpect(content().json("{\"error\":\"Already.\"}", JsonCompareMode.STRICT));
        mvc.perform(post(SNOOZE_PATH)).andExpect(status().isServiceUnavailable())
            .andExpect(content().json("{\"error\":\"Starting up.\"}", JsonCompareMode.STRICT));
    }

    @Test
    void cancelsASnooze() throws Exception {
        mvc.perform(delete(SNOOZE_PATH)).andExpect(status().isNoContent());

        verify(alarms).cancelSnooze(Mvc.USER, ALARM);
    }

    @Test
    void stoppingSaysWhatItCameTo() throws Exception {
        when(alarms.stop(Mvc.USER, ALARM))
            .thenReturn(CompletableFuture.completedFuture(StopOutcome.OTHER_MUSIC));

        mvc.perform(post("/api/alarms/11/stop")).andExpect(status().isOk())
            .andExpect(content().json("{\"outcome\":\"OTHER_MUSIC\"}", JsonCompareMode.STRICT));
    }
}
