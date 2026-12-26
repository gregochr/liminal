package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The fakes are as strict as the services they stand in for. */
class FakesTest {

    private final Sim sim = new Sim();
    private FakeSonos sonos;
    private FakeHue hue;
    private HomeControlSonos sonosClient;
    private HomeControlHue hueClient;

    @BeforeEach
    void start() throws IOException {
        sonos = new FakeSonos(sim, "lounge", "bed1");
        hue = new FakeHue(sim, "rooms/lamps");
        sonosClient = new HomeControlSonos(sonos.http.url());
        hueClient = new HomeControlHue(hue.http.url());
    }

    @AfterEach
    void close() {
        sonos.close();
        hue.close();
    }

    private RampRequest ramp(Integer from, Integer mirekFrom, Integer mirekTo, Instant startAt) {
        return new RampRequest("key", "wake", from == null ? null : BigDecimal.valueOf(from), BigDecimal.valueOf(40),
            mirekFrom, mirekTo, Duration.ofMinutes(10).toMillis(), startAt, false);
    }

    @Test
    void aRampStartingInThePastNeedsWhereItStartsFrom() {
        Instant past = sim.clock.instant().minusSeconds(30);

        assertThat(sonosClient.startRamp("lounge", ramp(null, null, null, past)))
            .isNotInstanceOf(CommandResult.Done.class);
        assertThat(sonosClient.startRamp("lounge", ramp(10, null, null, past)))
            .isInstanceOf(CommandResult.Done.class);
        assertThat(hueClient.startRamp(HueGroup.parse("rooms/lamps"), ramp(null, null, null, past)))
            .isNotInstanceOf(CommandResult.Done.class);
        assertThat(hueClient.startRamp(HueGroup.parse("rooms/lamps"), ramp(10, null, 500, past)))
            .isNotInstanceOf(CommandResult.Done.class);
        assertThat(hueClient.startRamp(HueGroup.parse("rooms/lamps"), ramp(10, 222, 500, past)))
            .isInstanceOf(CommandResult.Done.class);
    }

    @Test
    void transportNeedsTheCoordinatorUnlessThePlayNamesItsMembers() {
        sonos.group("lounge", "bed1");
        sonos.room("lounge").online = false;

        assertThat(sonosClient.pause("bed1")).isNotInstanceOf(CommandResult.Done.class);
        assertThat(sonosClient.playFavourite("bed1", "radio_one", null, null))
            .isNotInstanceOf(CommandResult.Done.class);
        assertThat(sonosClient.setVolume("bed1", 20)).isInstanceOf(CommandResult.Done.class);
        assertThat(sonosClient.playFavourite("bed1", "radio_one", List.of(), null))
            .isInstanceOf(CommandResult.Done.class);
    }

    @Test
    void aMemberReportsItsCoordinatorsPlayback() {
        sonos.playing("radio_one", 30, "lounge", "bed1");
        sonos.room("lounge").online = false;
        sonos.room("bed1").playback = "STOPPED";

        assertThat(sonos.reported("rooms/bed1").playback()).isEqualTo("PLAYING");
    }

    @Test
    void aSlowCommandLandsByItselfWhetherOrNotAnybodyAsksAgain() {
        sonos.slow("/favourites/radio_one", 20);

        sonosClient.playFavourite("lounge", "radio_one", List.of(), null);
        assertThat(sonos.room("lounge").playback).isEqualTo("STOPPED");
        sim.run(Duration.ofSeconds(21));

        assertThat(sonos.room("lounge").playback).isEqualTo("PLAYING");
    }

    @Test
    void aSlowCommandKeepsItsCallOpenForTheTimeWaited() {
        sonos.slow("/favourites/radio_one", 20);
        AtomicReference<Instant> back = new AtomicReference<>();
        Instant sent = sim.clock.instant();
        sim.spawn("caller", () -> {
            sonosClient.playFavourite("lounge", "radio_one", List.of(), null);
            back.set(sim.clock.instant());
        });

        sim.run(Duration.ofSeconds(9));
        assertThat(back.get()).isNull();
        sim.run(Duration.ofSeconds(2));

        assertThat(back.get()).isEqualTo(sent.plusSeconds(10));
    }

    @Test
    void aRampMovesTheVolumeAndTheBrightness() {
        sonosClient.startRamp("lounge", ramp(10, null, null, null));
        hueClient.startRamp(HueGroup.parse("rooms/lamps"), ramp(10, null, null, null));

        sim.run(Duration.ofMinutes(5));

        assertThat(sonos.room("lounge").volume).isEqualTo(25);
        assertThat(hue.groups.get("rooms/lamps").brightness).isEqualByComparingTo("25");
    }

    @Test
    void aCancelledRampNamesTheCommandThatDidIt() {
        CommandResult.Done installed =
            (CommandResult.Done) sonosClient.startRamp("lounge", ramp(10, null, null, null));
        CommandResult.Done pause = (CommandResult.Done) sonosClient.pause("lounge");

        assertThat(sonosClient.command(installed.commandId()).toString())
            .contains("paused", pause.commandId());
    }

    @Test
    void afterARestartRoomsAreListedBeforeFavouritesAre() {
        sonos.playing("radio_one", 30, "lounge");
        sonos.restart();

        assertThat(sonos.reported("rooms/lounge").favourite()).isNull();
        sim.run(FakeSonos.FAVOURITES_LATE);
        assertThat(sonos.reported("rooms/lounge").favourite()).isEqualTo("radio_one");
    }

    @Test
    void everyCommandIsListedTheNewestFirstWithWhoSentIt() throws Exception {
        sonosClient.pause("lounge");
        sonos.other("rooms/lounge", "pause", FakeApi.JSON.createObjectNode());

        HttpResponse<String> listed = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create(sonos.http.url() + "/v1/commands?resource=rooms%2Flounge")).build(),
            HttpResponse.BodyHandlers.ofString());

        var commands = FakeApi.JSON.readTree(listed.body()).get("commands");
        assertThat(commands).extracting(command -> command.get("clientId").asString())
            .containsExactly("deck", "liminal");
    }
}
