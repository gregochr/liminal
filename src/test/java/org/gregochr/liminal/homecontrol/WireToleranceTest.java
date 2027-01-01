package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What is made of a service's answer that is not what was expected, and the exact bytes sent to a service: both as
 * they were before the JSON library changed. Nothing a service sends may throw.
 */
class WireToleranceTest {

    private static ResourceState state(String json) {
        return WireReader.resource(WireReader.body(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))));
    }

    @ParameterizedTest
    @CsvSource(quoteCharacter = '`', value = {
        "5,5", "5.9,5", "`\"5000\"`,5000", "`\"abc\"`,0", "true,0", "false,0", "null,0", "{},0", "[],0",
        "1e300,0", "99999999999999999999999,0"})
    void aRampsDurationIsWhatCanBeMadeOfIt(String written, long read) {
        assertThat(state("{\"ramp\":{\"durationMs\":" + written + "}}").ramp().durationMs()).isEqualTo(read);
    }

    @Test
    void aMemberOfTheWrongKindReadsAsAbsent() {
        ResourceState read = state("{\"reported\":{\"online\":\"true\",\"gone\":\"true\",\"playback\":5,"
            + "\"members\":\"x\",\"volume\":5.0,\"muted\":1,\"brightness\":\"5\",\"mirek\":99999999999},"
            + "\"pendingCommandId\":{},\"ramp\":[]}");

        assertThat(read).isEqualTo(new ResourceState(new Reported(null, false, null, null, null, null, null, null,
            null, null, null, null), null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"[\"online\",\"playback\",\"volume\"]", "[]", "null"})
    void whatAServiceSaysItDoesNotKnowChangesNothingThatIsRead(String unknown) {
        String reported = "\"online\":true,\"playback\":\"PLAYING\",\"volume\":7";

        assertThat(state("{\"reported\":{" + reported + ",\"unknown\":" + unknown + "}}"))
            .isEqualTo(state("{\"reported\":{" + reported + "}}"));
    }

    @Test
    void numbersKeepTheirValueAndListsKeepOnlyTheirText() {
        Reported reported = state("{\"reported\":{\"brightness\":50.00,\"volume\":7,"
            + "\"members\":[\"a\",1,null,\"b\"],\"playback\":\"first\",\"playback\":\"second\"}}").reported();

        assertThat(reported.brightness()).isEqualTo(new BigDecimal("50.0"));
        assertThat(reported.volume()).isEqualTo(7);
        assertThat(reported.members()).containsExactly("a", "b");
        assertThat(reported.playback()).isEqualTo("second");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"pendingCommandId\":\"p\"} trailing", "{\"pendingCommandId\":\"p\"}{}"})
    void whatFollowsTheAnswerIsNotRead(String json) {
        assertThat(state(json).pendingCommandId()).isEqualTo("p");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "nonsense", "{\"pendingCommandId\":", "{\"a\":NaN}", "[1]", "5", "\"s\"", "null"})
    void anAnswerThatIsNoObjectReadsAsNothing(String json) {
        assertThat(state(json).pendingCommandId()).isNull();
        assertThat(state(json).ramp()).isNull();
    }

    private static EventMirror mirror() {
        return new EventMirror(new HomeControlListener() { });
    }

    private static String snapshot(String seq) {
        return "{\"type\":\"snapshot\",\"epoch\":\"e\",\"seq\":" + seq + ",\"data\":{\"resources\":{}}}";
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "99999999999999999999999", "18446744073709551617"})
    void aWholeSequenceNumberOfAnySizeIsTaken(String seq) {
        assertThat(mirror().apply("e-1", snapshot(seq), true, () -> { })).isTrue();
    }

    @Test
    void anEventWithSomethingAfterItIsStillRead() {
        assertThat(mirror().apply("e-1", snapshot("1") + " x", true, () -> { })).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "{", "{\"type\":\"snapshot\",\"epoch\":\"e\",\"seq\":1.0}",
        "{\"type\":\"snapshot\",\"epoch\":\"e\",\"seq\":\"1\"}", "{\"type\":5,\"epoch\":\"e\",\"seq\":1}"})
    void anEventThatCannotBeTrustedIsNot(String data) {
        assertThat(mirror().apply("e-1", data, true, () -> { })).isFalse();
    }

    private static final RampRequest RAMP = new RampRequest("k", "linear", new BigDecimal("50.00"),
        new BigDecimal("1E+2"), 1, 2, 3, Instant.parse("2026-03-02T07:00:00Z"), true);

    @Test
    void whatIsSentToAServiceIsTheSameBytes() throws IOException {
        try (FakeService service = new FakeService()) {
            service.fallback((request, exchange) -> FakeService.respond(exchange, 200, Map.of(), "{}"));
            HomeControlSonos sonos = new HomeControlSonos(service.url());
            HomeControlHue hue = new HomeControlHue(service.url());

            sonos.playFavourite("atrium", "birdsong", List.of("gallery", "é\"\n"), 5);
            sonos.playFavourite("atrium", "birdsong", null, null);
            sonos.setVolume("atrium", 7);
            sonos.pause("atrium");
            hue.setLight(HueGroup.parse("rooms/atrium"),
                new LightRequest(true, new BigDecimal("12.50"), 200, 400));
            hue.startRamp(HueGroup.parse("zones/z"), RAMP);

            assertThat(service.requests()).extracting(FakeService.Sent::body).containsExactly(
                "{\"members\":[\"gallery\",\"é\\\"\\n\"],\"volume\":5}",
                "{}",
                "{\"volume\":7}",
                "",
                "{\"on\":true,\"brightness\":12.50,\"mirek\":200,\"transitionMs\":400}",
                "{\"rampKey\":\"k\",\"curve\":\"linear\",\"from\":50.00,\"to\":1E+2,\"mirekFrom\":1,\"mirekTo\":2,"
                    + "\"durationMs\":3,\"startAt\":\"2026-03-02T07:00:00.000Z\",\"thenOff\":true}");
            assertThat(service.requests()).extracting(sent -> sent.header("Content-Type")).containsExactly(
                "application/json", "application/json", "application/json", null, "application/json",
                "application/json");
            assertThat(service.requests()).extracting(sent -> sent.header("Transfer-Encoding"))
                .containsOnlyNulls();
        }
    }
}
