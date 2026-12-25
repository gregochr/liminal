package org.gregochr.liminal.session;

import com.fasterxml.jackson.databind.JsonNode;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.engine.EngineSession;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Alarms ringing, being snoozed and being stopped, through the whole app. */
class EndToEndIT extends EndToEndBase {

    @Test
    void anAlarmFallsDuePlaysAndRaisesTheLightsAndStopSilencesIt() throws Exception {
        long userId = home.signedUpWithRooms();
        EndToEndStream events = client.listen();
        long alarm = home.dueOneOff(userId);
        awaitFiring();
        seconds(30);

        assertThat(playing(LOUNGE)).isTrue();
        assertThat(playing(BED)).isTrue();
        assertThat(hue.ramps).containsKey(LAMPS);
        JsonNode state = events.await("state", data -> "RUNNING".equals(data.at("/wakes/0/phase").asText()));
        assertThat(state.at("/wakes/0/alarmId").asLong()).isEqualTo(alarm);
        assertThat(state.at("/wakes/0/targetVolume").asInt()).isEqualTo(40);

        assertThat(stop(alarmPath(alarm, "stop"))).isEqualTo(STOPPING);

        assertSilent();
        events.await("state", data -> data.get("wakes").isEmpty());
    }

    @Test
    void aOneOffIsSwitchedOffOnceItHasRung() throws Exception {
        long userId = home.signedUpWithRooms();
        long alarm = home.dueOneOff(userId);
        awaitFiring();
        seconds(30);

        assertThat(app.bean(AlarmRepository.class).findById(alarm).orElseThrow().getEnabled()).isFalse();
        assertThat(playing(LOUNGE)).isTrue();
    }

    @Test
    void aSnoozedAlarmRingsAgainAndStopSilencesIt() throws Exception {
        home.signedUpWithRooms();
        long alarm = home.daily();
        ring(alarm);

        spawned.clear();
        CompletableFuture<HttpResponse<String>> snoozed = client.post(alarmPath(alarm, "snooze"));
        assertThat(snoozed.get(EndToEndClient.SECONDS, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        seconds(20);
        assertSilent();

        // The snooze falls due: its trigger is brought forward to a time of its own.
        home.rescheduleSnooze(alarm, Instant.now().minusSeconds(30));
        awaitFiring();
        seconds(30);
        assertThat(playing(LOUNGE)).isTrue();

        assertThat(stop(alarmPath(alarm, "stop"))).isEqualTo(STOPPING);
        assertSilent();
    }

    @Test
    void twoAlarmsAtTheSameMinuteRingAsOneWakeAndOneStopSilencesIt() throws Exception {
        long userId = home.signedUpWithRooms();
        long first = home.dueOneOff(userId);
        awaitFiring();
        long second = home.dueOneOff(userId);
        awaitFiring();
        seconds(30);

        assertThat(playing(LOUNGE)).isTrue();
        List<EngineSession> live = sessions().stream().filter(session -> session.phase().live()).toList();
        assertThat(live).hasSize(1);
        assertThat(live.getFirst().alarmId()).isIn(first, second);

        assertThat(stop(alarmPath(live.getFirst().alarmId(), "stop"))).isEqualTo(STOPPING);
        assertSilent();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void stopAndDisableAgainstAFiringJustBeginningLeaveSilence(boolean disable) throws Exception {
        home.signedUpWithRooms();
        long alarm = home.daily();
        home.trigger(alarm);
        awaitFiring();
        assertThat(phases()).containsExactly(SessionPhase.STARTING);

        if (disable) {
            client.call("PATCH", alarmPath(alarm, "enabled"), "{\"enabled\":false}", 200);
        } else {
            assertThat(client.call("POST", alarmPath(alarm, "stop"), null, 200).get("outcome").asText())
                .isEqualTo(STOPPING);
        }
        seconds(60);

        assertThat(plays()).isZero();
        assertThat(sessions()).isEmpty();
        assertSilent();
    }

    @Test
    void aNewWakeOfAnAlarmWhoseOldOneIsStillStoppingIsNotPausedByIt() throws Exception {
        home.signedUpWithRooms();
        long alarm = home.daily();
        ring(alarm);
        // Snoozed while the speakers cannot be reached: the old wake's stop is still going when it rings again.
        online(false, LOUNGE, BED);
        client.call("POST", alarmPath(alarm, "snooze"), null, 200);
        seconds(10);
        assertThat(phases()).containsExactly(SessionPhase.STOPPING);

        spawned.clear();
        home.rescheduleSnooze(alarm, Instant.now().minusSeconds(30));
        awaitFiring();
        online(true, LOUNGE, BED);
        seconds(90);

        assertThat(playing(LOUNGE)).isTrue();
        assertThat(sessions()).extracting(EngineSession::phase).contains(SessionPhase.RUNNING);
    }

    @Test
    void aWakeThatHasEndedWithItsMusicPlayingCanStillBeStopped() throws Exception {
        home.signedUpWithRooms();
        EndToEndStream events = client.listen();
        long alarm = home.daily();
        ring(alarm);
        sim.run(Duration.ofMinutes(31));
        events.await("state", data -> "ENDED".equals(data.at("/wakes/0/phase").asText()));
        assertThat(playing(LOUNGE)).isTrue();

        assertThat(stop(alarmPath(alarm, "stop"))).isEqualTo(STOPPING);

        assertThat(playing(LOUNGE)).isFalse();
        events.await("state", data -> data.get("wakes").isEmpty());
    }
}
