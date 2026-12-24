package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the Sonos client sends, and what it makes of what comes back, against a fake service. */
class HomeControlSonosTest {

    private static final String ID = "00000000-0000-4000-8000-000000000042";
    private static final String DONE = "{\"commandId\":\"" + ID + "\",\"status\":\"succeeded\"}";
    private static final Map<String, String> APPLIED = Map.of("Preference-Applied", "wait",
        "Content-Type", "application/json");
    private static final Timeouts SHORT = new Timeouts(Duration.ofSeconds(2), Duration.ofMillis(400));

    private FakeService service;
    private HomeControlSonos sonos;

    @BeforeEach
    void start() throws IOException {
        service = new FakeService();
        sonos = new HomeControlSonos(service.url());
    }

    @AfterEach
    void stop() {
        service.close();
    }

    private void done(String method, String path) {
        service.answer(method, path, 200, APPLIED, DONE);
    }

    private void assertCommandHeaders(FakeService.Sent sent) {
        assertThat(sent.header("X-Client-Id")).isEqualTo("liminal");
        assertThat(sent.header("Prefer")).isEqualTo("wait=10");
    }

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
    void membersMustBeSaid() {
        assertThatThrownBy(() -> sonos.playFavourite("lounge", "radio_one", null, 1))
            .isInstanceOf(NullPointerException.class);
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
    void aBodyThatIsNotJsonDoesNotHideTheStatus() {
        service.answer("POST", "/v1/rooms/lounge/pause", 503, "<html>");

        assertThat(sonos.pause("lounge")).isEqualTo(new CommandResult.NotApplied("status-503"));
    }

    @Test
    void aConnectionRefusedIsNotApplied() throws IOException {
        HomeControlSonos away = new HomeControlSonos(FakeService.nothingListens());

        assertThat(away.pause("lounge")).isEqualTo(new CommandResult.NotApplied("connection-refused"));
        assertThat(away.state()).isEmpty();
        assertThat(away.catalogue()).isEmpty();
        assertThat(away.command(ID)).isEqualTo(new CommandLookup.Unavailable());
    }

    @Test
    void aHangUpWithNoAnswerIsUnknown() {
        service.hangUp("POST", "/v1/rooms/lounge/pause");

        assertThat(sonos.pause("lounge")).isEqualTo(new CommandResult.Unknown("no-answer", null));
    }

    @Test
    void anAnswerThatNeverComesIsUnknownAfterTheTimeLimit() {
        service.silent("POST", "/v1/rooms/lounge/pause");
        HomeControlSonos impatient = new HomeControlSonos(service.url(), SHORT);

        CommandResult result = assertTimeoutPreemptively(Duration.ofSeconds(FakeService.PATIENCE_SECONDS),
            () -> impatient.pause("lounge"));

        assertThat(result).isEqualTo(new CommandResult.Unknown("no-answer", null));
    }

    @Test
    void theTimeLimitIsForTheWholeAnswerNotForEachReadOfIt() {
        service.drippingBody("POST", "/v1/rooms/lounge/pause", 202,
            Map.of("Location", "/v1/commands/00000000-0000-4000-8000-000000000042"));
        HomeControlSonos impatient = new HomeControlSonos(service.url(), SHORT);

        CommandResult result = assertTimeoutPreemptively(Duration.ofSeconds(FakeService.PATIENCE_SECONDS),
            () -> impatient.pause("lounge"));

        assertThat(result).isEqualTo(
            new CommandResult.Unknown("unreadable", "00000000-0000-4000-8000-000000000042"));
    }

    private static String padded(String json, int length) {
        return json + " ".repeat(length - json.length());
    }

    @Test
    void anAnswerToACommandIsReadOnlyUpToItsLimit() {
        String succeeded = "{\"status\":\"succeeded\"}";
        service.answer("POST", "/v1/rooms/lounge/pause", 200, padded(succeeded, HomeControlHttp.LARGEST_BODY));
        service.answer("POST", "/v1/rooms/lounge/unmute", 200,
            padded(succeeded, HomeControlHttp.LARGEST_BODY + 1));

        assertThat(sonos.pause("lounge")).isEqualTo(new CommandResult.Done(null));
        assertThat(sonos.unmute("lounge")).isEqualTo(new CommandResult.Unknown("unreadable", null));
    }

    @Test
    void aStateTooLargeToHoldIsNotRead() {
        service.answer("GET", "/v1/state", 200, padded("{\"resources\":{}}", HomeControlHttp.LARGEST_BODY + 1));

        assertThat(sonos.state()).isEmpty();
    }

    @Test
    void theUsualTimeLimitsAreTwoAndTwelveSeconds() {
        assertThat(Timeouts.DEFAULT).isEqualTo(new Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(12)));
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
