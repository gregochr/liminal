package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What the Hue client sends and reads, against a fake service. */
class HomeControlHueTest {

    private static final String ID = "00000000-0000-4000-8000-000000000042";
    private static final Map<String, String> APPLIED = Map.of("Preference-Applied", "wait");
    private static final HueGroup LOUNGE = HueGroup.parse("rooms/lounge");
    private static final HueGroup GUEST = HueGroup.parse("zones/guest_room");

    private FakeService service;
    private HomeControlHue hue;

    @BeforeEach
    void start() throws IOException {
        service = new FakeService();
        hue = new HomeControlHue(service.url());
    }

    @AfterEach
    void stop() {
        service.close();
    }

    private void done(String method, String path) {
        service.answer(method, path, 200, APPLIED, "{\"commandId\":\"" + ID + "\",\"status\":\"succeeded\"}");
    }

    @Test
    void theLightIsPutWithEveryMemberGiven() throws IOException {
        done("PUT", "/v1/rooms/lounge/light");

        CommandResult result = hue.setLight(LOUNGE, new LightRequest(true, new BigDecimal("40.5"), 370, 1500));

        assertThat(result).isEqualTo(new CommandResult.Done(ID));
        assertThat(service.only().json()).isEqualTo(HomeControlHttp.JSON.readTree(
            "{\"on\":true,\"brightness\":40.5,\"mirek\":370,\"transitionMs\":1500}"));
        assertThat(service.only().header("Prefer")).isEqualTo("wait=10");
        assertThat(service.only().header("X-Client-Id")).isEqualTo("liminal");
    }

    @Test
    void theLightIsPutWithOnlyWhatIsGiven() throws IOException {
        done("PUT", "/v1/zones/guest_room/light");

        hue.setLight(GUEST, new LightRequest(null, new BigDecimal("10"), null, null));

        assertThat(service.only().body()).isEqualTo("{\"brightness\":10}");
    }

    @Test
    void offIsPosted() {
        done("POST", "/v1/rooms/lounge/off");

        assertThat(hue.off(LOUNGE)).isEqualTo(new CommandResult.Done(ID));

        assertThat(service.only().body()).isEmpty();
    }

    @Test
    void aRampGoesToItsGroup() throws IOException {
        service.answer("POST", "/v1/zones/guest_room/ramp", 202, APPLIED,
            "{\"commandId\":\"" + ID + "\",\"status\":\"running\"}");

        CommandResult result = hue.startRamp(GUEST, new RampRequest("dusk-1", "cubic", new BigDecimal("60.0"),
            BigDecimal.ZERO, null, 500, 2000, null, true));

        assertThat(result).isEqualTo(new CommandResult.Done(ID));
        assertThat(service.only().json()).isEqualTo(HomeControlHttp.JSON.readTree(
            "{\"rampKey\":\"dusk-1\",\"curve\":\"cubic\",\"from\":60.0,\"to\":0,\"mirekTo\":500,"
                + "\"durationMs\":2000,\"thenOff\":true}"));
    }

    @Test
    void aRampIsDeletedByKey() {
        service.answer("DELETE", "/v1/rooms/lounge/ramp", 404,
            "{\"type\":\"urn:home-control:problem:not-found\",\"reason\":\"no-ramp\"}");

        assertThat(hue.deleteRamp(LOUNGE, "wake-1")).isEqualTo(new CommandResult.Done(null));
        assertThat(service.only().query()).isEqualTo("rampKey=wake-1");
        assertThat(service.only().header("Prefer")).as("a deletion answers at once").isNull();
    }

    @Test
    void theCatalogueIsRead() {
        service.answer("GET", "/v1/catalogue", 200, """
            {"rooms":[{"key":"lounge","id":"0123456789abcdef","name":"Lounge","lights":["lamp"],"pinned":true}],
            "zones":[{"key":"guest_room","id":"fedcba9876543210","name":"Guest room"}],"scenes":[]}""");

        HueCatalogue catalogue = hue.catalogue().orElseThrow();

        assertThat(catalogue.rooms()).containsExactly(
            new HueCatalogue.Group("lounge", "0123456789abcdef", "Lounge", List.of("lamp"), true));
        assertThat(catalogue.zones()).containsExactly(
            new HueCatalogue.Group("guest_room", "fedcba9876543210", "Guest room", List.of(), false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"rooms\":[]}", "{\"zones\":[]}", "no"})
    void anUnusableCatalogueIsEmpty(String body) {
        service.answer("GET", "/v1/catalogue", 200, body);

        assertThat(hue.catalogue()).isEmpty();
    }

    @Test
    void stateAndCommandsAreReadAsForSonos() {
        service.answer("GET", "/v1/state", 200,
            "{\"resources\":{\"rooms/lounge\":{\"reported\":{\"on\":true,\"brightness\":40.25,\"mirek\":300}}}}");
        service.answer("GET", "/v1/commands/" + ID, 200, "{\"status\":\"running\"}");

        Reported reported = hue.state().orElseThrow().resource("rooms/lounge").orElseThrow().reported();

        assertThat(reported.on()).isTrue();
        assertThat(reported.brightness()).isEqualByComparingTo("40.25");
        assertThat(reported.mirek()).isEqualTo(300);
        assertThat(((CommandLookup.Found) hue.command(ID)).outcome().ended()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"lounge", "scenes/relax", "rooms/", "rooms/..", "rooms/Lounge", "rooms/a/b"})
    void onlyARoomOrAZoneIsAGroup(String path) {
        assertThatThrownBy(() -> HueGroup.parse(path)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aGroupKnowsItsPath() {
        assertThat(GUEST.path()).isEqualTo("zones/guest_room");
        assertThat(new HueGroup("rooms", "lounge")).isEqualTo(LOUNGE);
    }

    @Test
    void aGroupIsReadFromItsPath() {
        HueGroup group = HueGroup.parse("zones/guest_room");

        assertThat(group).isEqualTo(new HueGroup("zones", "guest_room"));
        assertThat(group.path()).isEqualTo("zones/guest_room");
        for (String path : new String[] {"", "rooms", "/lounge", "rooms/", "lights/lamp", "rooms/Lounge"}) {
            assertThatThrownBy(() -> HueGroup.parse(path)).as(path).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Not a Hue room or zone");
        }
    }
}
