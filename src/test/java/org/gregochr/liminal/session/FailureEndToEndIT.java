package org.gregochr.liminal.session;

import com.fasterxml.jackson.databind.JsonNode;
import org.gregochr.liminal.service.engine.EngineNews;
import org.gregochr.liminal.service.push.NotificationService;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

/** The whole app when home-control, the database or a browser lets it down. */
class FailureEndToEndIT extends EndToEndBase {

    @Test
    void homeControlDownWhenTheAlarmFallsDueIsPushedAndToldToTheScreens() throws Exception {
        long userId = home.signedUpWithRooms();
        NotificationService pushes = app.bean(NotificationService.class);
        EndToEndStream events = client.listen();
        long alarm = home.daily();
        sonos.down = true;
        hue.down = true;

        home.trigger(alarm);
        awaitFiring();
        sim.run(Duration.ofMinutes(11));

        verify(pushes, Mockito.timeout(EndToEndClient.SECONDS * 1000)).alert(userId, "Wake-up still trying",
            "There is no wake-up music yet. liminal is still trying.");
        verify(pushes, Mockito.timeout(EndToEndClient.SECONDS * 1000)).alert(userId, "Wake-up failed",
            "liminal could not play your wake-up music.");
        JsonNode failed = events.await("wake:failed", data -> true);
        assertThat(failed.get("alarmId").asLong()).isEqualTo(alarm);
        assertThat(failed.get("reason").asText()).isEqualTo("liminal could not play your wake-up music.");
    }

    @Test
    void stopStillWorksWhileTheDatabaseIsDownAndTheAlarmRings() throws Exception {
        home.signedUpWithRooms();
        long alarm = home.daily();
        ring(alarm);
        app.databaseDown(true);

        assertThat(stop(alarmPath(alarm, "stop"))).isEqualTo(STOPPING);

        assertSilent();
    }

    @Test
    void aBrowserThatNeverReadsHoldsNothingUp() throws Exception {
        long userId = home.signedUpWithRooms();
        long alarm = home.daily();
        String ticket = client.call("POST", "/api/events/ticket", null, 200).get("ticket").asText();
        try (Socket deaf = new Socket()) {
            deaf.setReceiveBufferSize(1024);
            deaf.connect(new InetSocketAddress("127.0.0.1", app.port()));
            deaf.getOutputStream().write(("GET /api/events?ticket=" + ticket
                + " HTTP/1.1\r\nHost: 127.0.0.1\r\nAccept: text/event-stream\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            deaf.getOutputStream().flush();
            // Its answer has started, so it is one of the browsers: from here it reads nothing more.
            assertThat(deaf.getInputStream().read()).isEqualTo('H');
            String much = "x".repeat(65_536);
            for (int i = 0; i < 500; i++) {
                app.bean(EngineNews.class).sleepFailed(userId, much);
            }

            EndToEndStream events = client.listen();
            ring(alarm);

            assertThat(playing(LOUNGE)).isTrue();
            events.await("state", data -> "RUNNING".equals(data.at("/wakes/0/phase").asText()));
            assertThat(stop(alarmPath(alarm, "stop"))).isEqualTo(STOPPING);
            assertSilent();
        }
    }
}
