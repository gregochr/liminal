package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** What the Sonos client sends and reads. */
class HomeControlSonosTest extends SonosFixture {

    @Test
    void aFavouritePlaysOnTheRoomAloneWithAnEmptyMemberList() throws IOException {
        done("POST", "/v1/rooms/lounge/favourites/radio_one");

        CommandResult result = sonos.playFavourite("lounge", "radio_one", List.of(), null);

        assertThat(result).isEqualTo(new CommandResult.Done(ID));
        FakeService.Sent sent = service.only();
        assertCommandHeaders(sent);
        assertThat(sent.header("Content-Type")).isEqualTo("application/json");
        assertThat(sent.json()).isEqualTo(HomeControlHttp.JSON.readTree("{\"members\":[]}"));
    }

    @Test
    void aFavouritePlaysOnMembersAtAVolume() throws IOException {
        done("POST", "/v1/rooms/lounge/favourites/radio_one");

        sonos.playFavourite("lounge", "radio_one", List.of("bed1", "study"), 12);

        assertThat(service.only().json())
            .isEqualTo(HomeControlHttp.JSON.readTree("{\"members\":[\"bed1\",\"study\"],\"volume\":12}"));
    }

    @Test
    void membersLeftUnsaidKeepTheGrouping() throws IOException {
        done("POST", "/v1/rooms/lounge/favourites/radio_one");

        sonos.playFavourite("lounge", "radio_one", null, null);

        assertThat(service.only().json()).isEqualTo(HomeControlHttp.JSON.readTree("{}"));
    }

    @Test
    void pauseAndUnmutePostNoBody() {
        done("POST", "/v1/rooms/lounge/pause");
        done("POST", "/v1/rooms/lounge/unmute");

        assertThat(sonos.pause("lounge")).isEqualTo(new CommandResult.Done(ID));
        assertThat(sonos.unmute("lounge")).isEqualTo(new CommandResult.Done(ID));

        assertThat(service.requests()).extracting(FakeService.Sent::path)
            .containsExactly("/v1/rooms/lounge/pause", "/v1/rooms/lounge/unmute");
        service.requests().forEach(sent -> {
            assertCommandHeaders(sent);
            assertThat(sent.body()).isEmpty();
        });
    }

    @Test
    void theListingSaysWhoSentWhatAndWhen() {
        service.fallback((sent, exchange) -> FakeService.respond(exchange, 200,
            Map.of("Content-Type", "application/json"),
            """
            {"commands":[{"command":"pause","clientId":"deck","status":"succeeded","finishedAt":"2026-12-14T22:00:05Z"},
             {"command":"play","enqueuedAt":"2026-12-14T22:00:00Z"},
             {"command":"ramp","clientId":"deck"}]}"""));

        assertThat(sonos.commands("lounge")).hasValue(List.of(
            new ListedCommand("pause", "deck", "succeeded", Instant.parse("2026-12-14T22:00:05Z")),
            new ListedCommand("play", null, null, Instant.parse("2026-12-14T22:00:00Z"))));
        assertThat(service.only().path()).isEqualTo("/v1/commands");
        assertThat(service.only().query()).isEqualTo("resource=rooms%2Flounge");
    }

    @Test
    void aListingThatCannotBeReadSaysNothing() {
        service.fallback((sent, exchange) -> FakeService.respond(exchange, 503, Map.of(), ""));
        assertThat(sonos.commands("lounge")).isEmpty();

        service.fallback((sent, exchange) -> FakeService.respond(exchange, 200, Map.of(), "{}"));
        assertThat(sonos.commands("lounge")).isEmpty();

        service.fallback((sent, exchange) -> exchange.close());
        assertThat(sonos.commands("lounge")).isEmpty();
        assertThat(sonos.commands("not a key")).isEmpty();
    }

    @Test
    void theVolumeIsPut() throws IOException {
        done("PUT", "/v1/rooms/lounge/volume");

        assertThat(sonos.setVolume("lounge", 25)).isEqualTo(new CommandResult.Done(ID));

        assertThat(service.only().json()).isEqualTo(HomeControlHttp.JSON.readTree("{\"volume\":25}"));
        assertCommandHeaders(service.only());
    }

    @Test
    void aRampIsPostedWithOnlyWhatItSays() throws IOException {
        service.answer("POST", "/v1/rooms/lounge/ramp", 202, APPLIED,
            "{\"commandId\":\"" + ID + "\",\"status\":\"running\"}");
        RampRequest ramp = new RampRequest("sleep-1", "logarithmic", null, BigDecimal.ZERO, null, null, 1_800_000,
            null, false);

        assertThat(sonos.startRamp("lounge", ramp)).isEqualTo(new CommandResult.Done(ID));

        assertThat(service.only().json()).isEqualTo(HomeControlHttp.JSON.readTree(
            "{\"rampKey\":\"sleep-1\",\"curve\":\"logarithmic\",\"to\":0,\"durationMs\":1800000}"));
        assertCommandHeaders(service.only());
    }

    @Test
    void aRampPostCarriesEveryMemberItHasWithMillisecondInstants() throws IOException {
        service.answer("POST", "/v1/rooms/lounge/ramp", 202, APPLIED,
            "{\"commandId\":\"" + ID + "\",\"status\":\"running\"}");
        RampRequest ramp = new RampRequest("wake-1", "wake", new BigDecimal("10"), new BigDecimal("40"), 222, 500,
            60_000, Instant.parse("2026-12-14T22:00:00Z"), true);

        sonos.startRamp("lounge", ramp);

        assertThat(service.only().body()).isEqualTo("{\"rampKey\":\"wake-1\",\"curve\":\"wake\",\"from\":10,"
            + "\"to\":40,\"mirekFrom\":222,\"mirekTo\":500,\"durationMs\":60000,"
            + "\"startAt\":\"2026-12-14T22:00:00.000Z\",\"thenOff\":true}");
    }

    @Test
    void aKeyThatCannotBeAKeyIsNeverSent() {
        CommandResult refused = new CommandResult.Refused("invalid-key", null);
        RampRequest ramp = new RampRequest("k", "linear", null, BigDecimal.ONE, null, null, 1000, null, false);

        assertThat(sonos.pause("..")).isEqualTo(refused);
        assertThat(sonos.pause(null)).isEqualTo(refused);
        assertThat(sonos.unmute("Lounge")).isEqualTo(refused);
        assertThat(sonos.setVolume("a/b", 1)).isEqualTo(refused);
        assertThat(sonos.playFavourite("lounge", "../pause", List.of(), null)).isEqualTo(refused);
        assertThat(sonos.playFavourite("..", "radio_one", List.of(), null)).isEqualTo(refused);
        assertThat(sonos.startRamp("..", ramp)).isEqualTo(refused);
        assertThat(service.requests()).isEmpty();
    }

    @Test
    void aProblemAnswerIsMapped() {
        service.answer("POST", "/v1/rooms/lounge/pause", 503, Map.of("Content-Type", "application/problem+json"),
            "{\"type\":\"urn:home-control:problem:device-offline\"}");

        assertThat(sonos.pause("lounge")).isEqualTo(new CommandResult.NotApplied("device-offline"));
    }

    @Test
    void theCatalogueIsRead() {
        service.answer("GET", "/v1/catalogue", 200, """
            {"rooms":[{"key":"lounge","id":"0123456789abcdef","name":"Lounge","volumeCap":60,"pinned":true},
            {"key":"bed1","id":"0123456789abcde0","name":"Bed 1"}],
            "favourites":[{"key":"radio_one","id":"fedcba9876543210","name":"Radio One","type":"radio",
            "playable":true,"pinned":true},{"key":"list_one","type":"playlist","playable":false}]}""");

        SonosCatalogue catalogue = sonos.catalogue().orElseThrow();

        assertThat(catalogue.rooms()).containsExactly(
            new SonosCatalogue.Room("lounge", "0123456789abcdef", "Lounge", 60, true),
            new SonosCatalogue.Room("bed1", "0123456789abcde0", "Bed 1", null, false));
        assertThat(catalogue.favourites()).containsExactly(
            new SonosCatalogue.Favourite("radio_one", "fedcba9876543210", "Radio One", "radio", true, true),
            new SonosCatalogue.Favourite("list_one", null, null, "playlist", false, false));
    }

    @Test
    void anUnusableCatalogueIsEmpty() {
        service.answer("GET", "/v1/catalogue", 200, "{\"rooms\":[]}");
        assertThat(sonos.catalogue()).isEmpty();
        service.answer("GET", "/v1/catalogue", 200, "{\"favourites\":[]}");
        assertThat(sonos.catalogue()).isEmpty();
        service.answer("GET", "/v1/catalogue", 503, "{\"rooms\":[],\"favourites\":[]}");
        assertThat(sonos.catalogue()).isEmpty();
        service.answer("GET", "/v1/catalogue", 200, "not json");
        assertThat(sonos.catalogue()).isEmpty();
    }

    @Test
    void theStateIsReadWithEveryMemberLiminalUses() {
        service.answer("GET", "/v1/state", 200, """
            {"service":"sonos","resources":{"household/home":{"reported":{"online":true},"desired":null,
            "pendingCommandId":null,"ramp":null},
            "rooms/lounge":{"reported":{"online":true,"playback":"PLAYING","members":["lounge","bed1"],
            "coordinator":"lounge","favourite":"radio_one","volume":20,"muted":false,"fixedVolume":false},
            "pendingCommandId":"00000000-0000-4000-8000-000000000001",
            "ramp":{"commandId":"00000000-0000-4000-8000-000000000042","rampKey":"sleep-1","curve":"logarithmic",
            "from":40,"to":0,"mirekFrom":null,"mirekTo":null,"durationMs":1800000,
            "startAt":"2026-12-14T22:00:00.000Z","endAt":"2026-12-14T22:30:00.000Z","thenOff":true,
            "state":"running","failures":2,
            "lastProblem":{"type":"urn:home-control:problem:device-timeout","failedStep":"ramp/end"}}},
            "rooms/gone":{"reported":{"online":false,"gone":true},"ramp":null}}}""");

        ServiceState state = sonos.state().orElseThrow();

        ResourceState lounge = state.resource("rooms/lounge").orElseThrow();
        assertThat(lounge.reported()).isEqualTo(new Reported(true, false, "PLAYING", List.of("lounge", "bed1"),
            "lounge", "radio_one", 20, false, false, null, null, null));
        assertThat(lounge.reported().members()).containsExactly("lounge", "bed1");
        assertThat(lounge.pendingCommandId()).isEqualTo("00000000-0000-4000-8000-000000000001");
        assertThat(lounge.ramp()).isEqualTo(new RampMember(ID, "sleep-1", "logarithmic", new BigDecimal("40"),
            BigDecimal.ZERO, null, null, 1_800_000, Instant.parse("2026-12-14T22:00:00Z"),
            Instant.parse("2026-12-14T22:30:00Z"), true, "running", 2,
            "urn:home-control:problem:device-timeout", "ramp/end"));
        assertThat(state.resource("rooms/gone").orElseThrow().reported().gone()).isTrue();
        assertThat(state.resource("household/home").orElseThrow().ramp()).isNull();
        assertThat(state.resource("rooms/other")).isEmpty();
        assertThat(service.only().header("X-Client-Id")).isEqualTo("liminal");
    }

    @Test
    void membersOfTheWrongShapeReadAsAbsent() {
        service.answer("GET", "/v1/state", 200, """
            {"resources":{"rooms/lounge":{"reported":{"online":"yes","playback":3,"members":["lounge",4],
            "volume":2.5,"muted":null,"brightness":"x"},"pendingCommandId":7,
            "ramp":{"startAt":"nonsense","failures":null}},
            "rooms/bed1":{"reported":{"members":"lounge","volume":99999999999}}}}""");

        ServiceState state = sonos.state().orElseThrow();

        ResourceState lounge = state.resource("rooms/lounge").orElseThrow();
        assertThat(lounge.reported()).isEqualTo(
            new Reported(null, false, null, List.of("lounge"), null, null, null, null, null, null, null, null));
        assertThat(lounge.pendingCommandId()).isNull();
        assertThat(lounge.ramp().startAt()).isNull();
        assertThat(lounge.ramp().endAt()).isNull();
        assertThat(lounge.ramp().failures()).isZero();
        assertThat(state.resource("rooms/bed1").orElseThrow().reported().members()).isNull();
        assertThat(state.resource("rooms/bed1").orElseThrow().reported().volume()).isNull();
    }

    @Test
    void anUnusableStateIsEmpty() {
        service.answer("GET", "/v1/state", 200, "{\"service\":\"sonos\"}");
        assertThat(sonos.state()).isEmpty();
        service.answer("GET", "/v1/state", 500, "{\"resources\":{}}");
        assertThat(sonos.state()).isEmpty();
    }

    @Test
    void aCommandIsReadByItsId() {
        service.answer("GET", "/v1/commands/" + ID, 200, """
            {"commandId":"00000000-0000-4000-8000-000000000042","command":"ramp","status":"cancelled",
            "cancelReason":"paused","byCommandId":"00000000-0000-4000-8000-000000000043","clientId":"liminal",
            "finishedAt":"2026-12-14T22:35:00.000Z"}""");

        assertThat(sonos.command(ID)).isEqualTo(new CommandLookup.Found(new CommandOutcome(ID, "ramp", "cancelled",
            "paused", "00000000-0000-4000-8000-000000000043", "liminal", null, null, null,
            Instant.parse("2026-12-14T22:35:00Z"))));
        assertThat(service.only().header("Prefer")).isNull();
    }

    @Test
    void aFailedCommandCarriesItsProblem() {
        service.answer("GET", "/v1/commands/" + ID, 200, """
            {"status":"failed","problem":{"type":"urn:home-control:problem:conflict","reason":"group-changed",
            "failedStep":"play"}}""");

        CommandOutcome outcome = ((CommandLookup.Found) sonos.command(ID)).outcome();

        assertThat(outcome.problemType()).isEqualTo("urn:home-control:problem:conflict");
        assertThat(outcome.problemReason()).isEqualTo("group-changed");
        assertThat(outcome.failedStep()).isEqualTo("play");
    }

    @Test
    void aCommandTheServiceForgotIsNotFound() {
        service.answer("GET", "/v1/commands/" + ID, 404, "{\"type\":\"urn:home-control:problem:not-found\"}");

        assertThat(sonos.command(ID)).isEqualTo(new CommandLookup.NotFound());
    }

    @Test
    void anUnusableCommandReadIsUnavailable() {
        service.answer("GET", "/v1/commands/" + ID, 200, "{}");
        assertThat(sonos.command(ID)).isEqualTo(new CommandLookup.Unavailable());
        service.answer("GET", "/v1/commands/" + ID, 500, "{\"status\":\"failed\"}");
        assertThat(sonos.command(ID)).isEqualTo(new CommandLookup.Unavailable());
    }

    @Test
    void anIdThatIsNotACommandIdIsNeverSent() {
        assertThat(sonos.command("../state")).isEqualTo(new CommandLookup.NotFound());
        assertThat(sonos.command(null)).isEqualTo(new CommandLookup.NotFound());
        assertThat(service.requests()).isEmpty();
    }
}
