package org.gregochr.liminal.service;

import gregochr.hue.client.HueBridgeClient;
import gregochr.hue.client.HueRoom;
import org.gregochr.liminal.model.HueDevice;
import org.gregochr.liminal.model.PlaybackConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.STRICT_STUBS)
class HueServiceTest {

    @Mock
    private HueBridgeClient client;


    private HueService service;

    @BeforeEach
    void setUp() {
        service = spy(new HueService());
    }

    // -- Call bounding: a hung bridge must not stall the wake ramp --

    @Test
    void setBrightness_givesUpOnAHangingBridgeInsteadOfBlockingTheRamp() {
        PlaybackConfig config = config();
        doReturn(client).when(service).createClient(config);
        // A bridge that accepted the connection and then went silent. java.net.http has no
        // client-level read timeout, so without callWithTimeout this blocks indefinitely —
        // inside the wake ramp's volume loop.
        when(client.setBrightness(eq("gl-1"), anyInt())).thenAnswer(inv -> {
            Thread.sleep(HueService.CALL_TIMEOUT.toMillis() * 4);
            return true;
        });

        long start = System.nanoTime();
        // A timeout is a failure the breaker must see, so it surfaces as an exception — but
        // it must surface at the call timeout, not after the hung call completes.
        assertTimeoutPreemptively(HueService.CALL_TIMEOUT.multipliedBy(3),
                () -> assertThatThrownBy(() -> service.setBrightness(List.of("gl-1"), 200, config))
                        .isInstanceOf(HueCommandException.class),
                "a hung Hue call must be abandoned, not allowed to block the ramp");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(elapsedMs)
                .as("should give up at roughly the call timeout, not run to completion")
                .isLessThan(HueService.CALL_TIMEOUT.toMillis() * 3);
    }

    @Test
    void setBrightness_continuesToTheNextLightAfterOneTimesOut() {
        PlaybackConfig config = config();
        doReturn(client).when(service).createClient(config);
        when(client.setBrightness(eq("gl-slow"), anyInt())).thenAnswer(inv -> {
            Thread.sleep(HueService.CALL_TIMEOUT.toMillis() * 4);
            return true;
        });
        when(client.setBrightness(eq("gl-fast"), anyInt())).thenReturn(true);

        assertTimeoutPreemptively(HueService.CALL_TIMEOUT.multipliedBy(3),
                () -> assertThatThrownBy(() -> service.setBrightness(List.of("gl-slow", "gl-fast"), 200, config))
                        .isInstanceOfSatisfying(HueCommandException.class, e ->
                                assertThat(e.getFailedGroupedLightIds()).containsExactly("gl-slow")));

        // The bound is per light, so one unresponsive group must not starve the others.
        verify(client).setBrightness("gl-fast", 200);
    }

    // -- isConfigured --

    @Test
    void isConfigured_trueWhenBridgeIpAndAppKeyPresent() {
        assertThat(service.isConfigured(config())).isTrue();
    }

    @Test
    void isConfigured_falseWhenBridgeIpNull() {
        PlaybackConfig config = config();
        config.setHueBridgeIp(null);
        assertThat(service.isConfigured(config)).isFalse();
    }

    @Test
    void isConfigured_falseWhenBridgeIpBlank() {
        PlaybackConfig config = config();
        config.setHueBridgeIp("   ");
        assertThat(service.isConfigured(config)).isFalse();
    }

    @Test
    void isConfigured_falseWhenAppKeyNull() {
        PlaybackConfig config = config();
        config.setHueAppKey(null);
        assertThat(service.isConfigured(config)).isFalse();
    }

    @Test
    void isConfigured_falseWhenAppKeyBlank() {
        PlaybackConfig config = config();
        config.setHueAppKey("");
        assertThat(service.isConfigured(config)).isFalse();
    }

    // -- getAvailableRooms --

    @Test
    void getAvailableRooms_mapsGroupedLightIdNotRoomId() {
        // The grouped_light ID is what drives brightness — mapping the room ID here
        // would produce room pickers whose selections silently do nothing.
        doReturn(client).when(service).createClient(any());
        when(client.getRooms()).thenReturn(List.of(new HueRoom("room-1", "Bedroom", "gl-1")));

        List<HueDevice> rooms = service.getAvailableRooms(config());

        assertThat(rooms).containsExactly(new HueDevice("gl-1", "Bedroom"));
    }

    @Test
    void getAvailableRooms_returnsEmptyWhenNotConfigured() {
        PlaybackConfig config = config();
        config.setHueBridgeIp(null);

        assertThat(service.getAvailableRooms(config)).isEmpty();
        verify(service, never()).createClient(any());
    }

    @Test
    void getAvailableRooms_returnsEmptyWhenBridgeHasNoRooms() {
        doReturn(client).when(service).createClient(any());
        when(client.getRooms()).thenReturn(List.of());

        assertThat(service.getAvailableRooms(config())).isEmpty();
    }

    @Test
    void getAvailableRooms_doesNotRequireHueEnabled() {
        // Rooms must be listable before Hue is switched on, or the user can never pick one
        PlaybackConfig config = config();
        config.setHueEnabled(false);
        doReturn(client).when(service).createClient(any());
        when(client.getRooms()).thenReturn(List.of(new HueRoom("room-1", "Bedroom", "gl-1")));

        assertThat(service.getAvailableRooms(config)).hasSize(1);
    }

    // -- setBrightness --

    @Test
    void setBrightness_appliesToEveryGroupedLight() {
        doReturn(client).when(service).createClient(any());
        when(client.setBrightness("gl-1", 42)).thenReturn(true);
        when(client.setBrightness("gl-2", 42)).thenReturn(true);

        service.setBrightness(List.of("gl-1", "gl-2"), 42, config());

        verify(client).setBrightness("gl-1", 42);
        verify(client).setBrightness("gl-2", 42);
    }

    @Test
    void setBrightness_continuesAfterAFailedLight() {
        // One unreachable lamp must not strand the rest of the room mid-fade
        doReturn(client).when(service).createClient(any());
        when(client.setBrightness("gl-1", 42)).thenReturn(false);
        when(client.setBrightness("gl-2", 42)).thenReturn(true);

        assertThatThrownBy(() -> service.setBrightness(List.of("gl-1", "gl-2"), 42, config()))
                .isInstanceOfSatisfying(HueCommandException.class, e ->
                        assertThat(e.getFailedGroupedLightIds()).containsExactly("gl-1"));

        verify(client).setBrightness("gl-2", 42);
    }

    @Test
    void setBrightness_noOpWhenHueDisabled() {
        PlaybackConfig config = config();
        config.setHueEnabled(false);

        service.setBrightness(List.of("gl-1"), 42, config);

        verifyNoInteractions(client);
    }

    @Test
    void setBrightness_noOpWhenNotConfigured() {
        PlaybackConfig config = config();
        config.setHueAppKey(null);

        service.setBrightness(List.of("gl-1"), 42, config);

        verifyNoInteractions(client);
    }

    @Test
    void setBrightness_noOpWhenIdsNull() {
        service.setBrightness(null, 42, config());

        verifyNoInteractions(client);
    }

    @Test
    void setBrightness_noOpWhenIdsEmpty() {
        service.setBrightness(List.of(), 42, config());

        verifyNoInteractions(client);
    }

    // -- setOn --

    @Test
    void setOn_appliesToEveryGroupedLight() {
        doReturn(client).when(service).createClient(any());
        when(client.setOn("gl-1", true)).thenReturn(true);
        when(client.setOn("gl-2", true)).thenReturn(true);

        service.setOn(List.of("gl-1", "gl-2"), true, config());

        verify(client).setOn("gl-1", true);
        verify(client).setOn("gl-2", true);
    }

    @Test
    void setOn_offAppliesToEveryGroupedLight() {
        doReturn(client).when(service).createClient(any());
        when(client.setOn("gl-1", false)).thenReturn(true);
        when(client.setOn("gl-2", false)).thenReturn(true);

        service.setOn(List.of("gl-1", "gl-2"), false, config());

        verify(client).setOn("gl-1", false);
        verify(client).setOn("gl-2", false);
    }

    @Test
    void setOn_continuesAfterAFailedLight() {
        doReturn(client).when(service).createClient(any());
        when(client.setOn("gl-1", false)).thenReturn(false);
        when(client.setOn("gl-2", false)).thenReturn(true);

        assertThatThrownBy(() -> service.setOn(List.of("gl-1", "gl-2"), false, config()))
                .isInstanceOfSatisfying(HueCommandException.class, e ->
                        assertThat(e.getFailedGroupedLightIds()).containsExactly("gl-1"));

        verify(client).setOn("gl-2", false);
    }

    @Test
    void setOn_noOpWhenHueDisabled() {
        PlaybackConfig config = config();
        config.setHueEnabled(false);

        service.setOn(List.of("gl-1"), true, config);

        verifyNoInteractions(client);
    }

    @Test
    void setOn_noOpWhenNotConfigured() {
        PlaybackConfig config = config();
        config.setHueBridgeIp(null);

        service.setOn(List.of("gl-1"), true, config);

        verifyNoInteractions(client);
    }

    @Test
    void setOn_noOpWhenIdsEmpty() {
        service.setOn(List.of(), true, config());

        verifyNoInteractions(client);
    }

    // -- sendExternalOverride (chaos: simulates a competing app) --

    @Test
    void sendExternalOverride_sendsFullBrightCoolWhiteToEveryRoom() {
        PlaybackConfig config = config();
        config.setHueRoomIds(List.of("gl-1", "gl-2"));
        doReturn(client).when(service).createClient(any());

        service.sendExternalOverride(config);

        verify(client).setGroupLightState("gl-1", 254, 153, 10);
        verify(client).setGroupLightState("gl-2", 254, 153, 10);
    }

    @Test
    void sendExternalOverride_noOpWhenHueDisabled() {
        PlaybackConfig config = config();
        config.setHueEnabled(false);
        config.setHueRoomIds(List.of("gl-1"));

        service.sendExternalOverride(config);

        verifyNoInteractions(client);
    }

    @Test
    void sendExternalOverride_noOpWhenNotConfigured() {
        PlaybackConfig config = config();
        config.setHueAppKey(null);
        config.setHueRoomIds(List.of("gl-1"));

        service.sendExternalOverride(config);

        verifyNoInteractions(client);
    }

    @Test
    void sendExternalOverride_noOpWhenNoRoomsSelected() {
        PlaybackConfig config = config();
        config.setHueRoomIds(List.of());

        service.sendExternalOverride(config);

        verifyNoInteractions(client);
    }

    @Test
    void sendExternalOverride_noOpWhenRoomsNull() {
        PlaybackConfig config = config();
        config.setHueRoomIds(null);

        service.sendExternalOverride(config);

        verifyNoInteractions(client);
    }

    // -- Helpers --

    private PlaybackConfig config() {
        return PlaybackConfig.builder()
                .hueEnabled(true)
                .hueBridgeIp("192.168.1.50")
                .hueAppKey("app-key")
                .build();
    }
}
