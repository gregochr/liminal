package org.gregochr.liminal.service;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.HueDevice;
import org.gregochr.liminal.model.PlaybackDevice;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class PlaybackConfigServiceTest {

    @Mock private PlaybackConfigRepository configRepository;
    @Mock private UserRepository userRepository;
    @Mock private SonosPlaybackService sonosPlaybackService;
    @Mock private SpotifyPlaybackService spotifyPlaybackService;
    @Mock private HueService hueService;

    private PlaybackConfigService service;

    @BeforeEach
    void setUp() {
        service = new PlaybackConfigService(
                configRepository, userRepository, sonosPlaybackService, spotifyPlaybackService, hueService);
    }

    // -- getConfig --

    @Test
    void getConfig_returnsExisting() {
        PlaybackConfig config = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        assertThat(service.getConfig(1L)).isSameAs(config);
    }

    @Test
    void getConfig_throwsWhenNotFound() {
        when(configRepository.findByUserId(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getConfig(99L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No PlaybackConfig found");
    }

    @Test
    void findConfig_returnsTheConfigWhenPresent() {
        PlaybackConfig config = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        assertThat(service.findConfig(1L)).containsSame(config);
    }

    @Test
    void findConfig_isEmptyNotAnErrorWhenAbsent() {
        when(configRepository.findByUserId(99L)).thenReturn(Optional.empty());

        assertThat(service.findConfig(99L)).isEmpty();
    }

    // -- updateConfig --

    @Test
    void updateConfig_mergesFields() {
        PlaybackConfig existing = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig updated = PlaybackConfig.builder()
                .wakeServiceType("SPOTIFY")
                .wakePlaylistId("playlist-new")
                .sleepServiceType("CLASSIC_FM")
                .sleepStreamId("classicfm-calm")
                .sonosDeviceIds(List.of("p1"))
                .spotifyDeviceId("echo-2")
                .build();

        PlaybackConfig result = service.updateConfig(1L, updated);

        assertThat(result.getWakeServiceType()).isEqualTo("SPOTIFY");
        assertThat(result.getWakePlaylistId()).isEqualTo("playlist-new");
        assertThat(result.getSleepServiceType()).isEqualTo("CLASSIC_FM");
        assertThat(result.getSleepStreamId()).isEqualTo("classicfm-calm");
        assertThat(result.getSpotifyDeviceId()).isEqualTo("echo-2");
    }

    @Test
    void updateConfig_persistsSleepRampMinutes() {
        PlaybackConfig existing = buildConfig();
        existing.setSleepRampMinutes(25);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig updated = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sleepServiceType("CLASSIC_FM")
                .sleepRampMinutes(10)
                .build();

        PlaybackConfig result = service.updateConfig(1L, updated);

        assertThat(result.getSleepRampMinutes()).isEqualTo(10);
    }

    @Test
    void updateConfig_preservesSleepRampMinutesWhenNull() {
        PlaybackConfig existing = buildConfig();
        existing.setSleepRampMinutes(15);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig updated = PlaybackConfig.builder()
                .wakeServiceType("CLASSIC_FM")
                .sleepServiceType("CLASSIC_FM")
                .sleepRampMinutes(null)
                .build();

        PlaybackConfig result = service.updateConfig(1L, updated);

        assertThat(result.getSleepRampMinutes()).isEqualTo(15);
    }

    // -- toggleSonos --

    @Test
    void toggleSonos_setsEnabled() {
        PlaybackConfig config = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig result = service.toggleSonos(1L, false);

        assertThat(result.isSonosEnabled()).isFalse();
    }

    // -- toggleSpotify --

    @Test
    void toggleSpotify_enablesWhenConnected() {
        PlaybackConfig config = buildConfig();
        config.setSpotifyConnected(true);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig result = service.toggleSpotify(1L, true);

        assertThat(result.isSpotifyEnabled()).isTrue();
    }

    @Test
    void toggleSpotify_throwsWhenNotConnected() {
        PlaybackConfig config = buildConfig();
        config.setSpotifyConnected(false);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        assertThatThrownBy(() -> service.toggleSpotify(1L, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OAuth not completed");
    }

    @Test
    void toggleSpotify_disablesWithoutCheckingConnected() {
        PlaybackConfig config = buildConfig();
        config.setSpotifyConnected(false);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig result = service.toggleSpotify(1L, false);

        assertThat(result.isSpotifyEnabled()).isFalse();
    }

    // -- getAvailableDevices --

    @Test
    void getAvailableDevices_combinesSonosAndSpotify() {
        PlaybackConfig config = buildConfig();
        config.setSonosEnabled(true);
        config.setSpotifyEnabled(true);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        when(sonosPlaybackService.getAvailableDevices(any())).thenReturn(List.of(
                PlaybackDevice.builder().id("s1").name("Sonos").type("SONOS").build()));
        when(spotifyPlaybackService.getAvailableDevices(any())).thenReturn(List.of(
                PlaybackDevice.builder().id("e1").name("Echo").type("SPOTIFY").build()));

        List<PlaybackDevice> devices = service.getAvailableDevices(1L);

        assertThat(devices).hasSize(2);
    }

    @Test
    void getAvailableDevices_skipsSonosWhenDisabled() {
        PlaybackConfig config = buildConfig();
        config.setSonosEnabled(false);
        config.setSpotifyEnabled(true);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        when(spotifyPlaybackService.getAvailableDevices(any())).thenReturn(List.of(
                PlaybackDevice.builder().id("e1").name("Echo").type("SPOTIFY").build()));

        List<PlaybackDevice> devices = service.getAvailableDevices(1L);

        assertThat(devices).hasSize(1);
        assertThat(devices.get(0).getType()).isEqualTo("SPOTIFY");
        verifyNoInteractions(sonosPlaybackService);
    }

    @Test
    void getAvailableDevices_skipsSpotifyWhenDisabled() {
        PlaybackConfig config = buildConfig();
        config.setSonosEnabled(true);
        config.setSpotifyEnabled(false);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        when(sonosPlaybackService.getAvailableDevices(any())).thenReturn(List.of(
                PlaybackDevice.builder().id("s1").name("Sonos").type("SONOS").build()));

        List<PlaybackDevice> devices = service.getAvailableDevices(1L);

        assertThat(devices).hasSize(1);
        assertThat(devices.get(0).getType()).isEqualTo("SONOS");
        verifyNoInteractions(spotifyPlaybackService);
    }

    @Test
    void getAvailableDevices_handlesApiFailureGracefully() {
        PlaybackConfig config = buildConfig();
        config.setSonosEnabled(true);
        config.setSpotifyEnabled(true);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        when(sonosPlaybackService.getAvailableDevices(any())).thenThrow(new RuntimeException("API down"));
        when(spotifyPlaybackService.getAvailableDevices(any())).thenReturn(List.of(
                PlaybackDevice.builder().id("e1").name("Echo").type("SPOTIFY").build()));

        List<PlaybackDevice> devices = service.getAvailableDevices(1L);

        assertThat(devices).hasSize(1);
        assertThat(devices.get(0).getType()).isEqualTo("SPOTIFY");
    }

    // -- getHouseholds --

    @Test
    void getHouseholds_loadsCredentialsAndDelegates() {
        PlaybackConfig config = buildConfig();
        config.setSonosRefreshToken("sonos-refresh-token");
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

        List<Map<String, String>> expected = List.of(Map.of("id", "hh1", "name", "Home"));
        when(sonosPlaybackService.getHouseholds(any())).thenReturn(expected);

        assertThat(service.getHouseholds(1L)).isEqualTo(expected);
        verify(sonosPlaybackService).getHouseholds(config);
    }

    // -- setHousehold --

    @Test
    void setHousehold_persistsAndUpdatesService() {
        PlaybackConfig config = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig result = service.setHousehold(1L, "hh-123", null);

        assertThat(result.getSonosHouseholdId()).isEqualTo("hh-123");
        verify(configRepository).save(config);
    }

    // -- getAvailableDevices with stored household --

    @Test
    void getAvailableDevices_setsHouseholdIdWhenStored() {
        PlaybackConfig config = buildConfig();
        config.setSonosEnabled(true);
        config.setSonosHouseholdId("hh-stored");
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(sonosPlaybackService.getAvailableDevices(any())).thenReturn(List.of());

        service.getAvailableDevices(1L);

        // Household ID is now read from config passed directly to service — no setter needed
        verify(sonosPlaybackService).getAvailableDevices(argThat(c -> "hh-stored".equals(c.getSonosHouseholdId())));
    }

    @Test
    void getAvailableDevices_doesNotSetHouseholdIdWhenNull() {
        PlaybackConfig config = buildConfig();
        config.setSonosEnabled(true);
        config.setSonosHouseholdId(null);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(sonosPlaybackService.getAvailableDevices(any())).thenReturn(List.of());

        service.getAvailableDevices(1L);

        // Config is still passed — null householdId handled inside the service
        verify(sonosPlaybackService).getAvailableDevices(argThat(c -> c.getSonosHouseholdId() == null));
    }


    // -- updateConfig: unchanged / partial payloads --

    @Test
    void updateConfig_acceptsAnIdenticalPayload() {
        // The UI PUTs the whole config on every save — an unchanged payload must be a clean no-op
        PlaybackConfig existing = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig updated = buildConfig();
        PlaybackConfig saved = service.updateConfig(1L, updated);

        assertThat(saved.getWakeServiceType()).isEqualTo("CLASSIC_FM");
        assertThat(saved.getWakeStreamId()).isEqualTo("classicfm");
        assertThat(saved.getSonosDeviceIds()).containsExactly("player-1");
    }

    @Test
    void updateConfig_keepsExistingSleepDefaultsWhenOmitted() {
        PlaybackConfig existing = buildConfig();
        existing.setSleepRampMinutes(35);
        existing.setSleepFadeCurve("LOGARITHMIC");
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig updated = PlaybackConfig.builder()
                .sleepRampMinutes(null)
                .sleepFadeCurve(null)
                .build();
        PlaybackConfig saved = service.updateConfig(1L, updated);

        assertThat(saved.getSleepRampMinutes()).isEqualTo(35);
        assertThat(saved.getSleepFadeCurve()).isEqualTo("LOGARITHMIC");
    }

    @Test
    void updateConfig_keepsExistingHueAppKeyWhenOmitted() {
        // The app key is write-only in the UI — an absent value must not wipe it
        PlaybackConfig existing = buildConfig();
        existing.setHueAppKey("existing-key");
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig saved = service.updateConfig(1L, PlaybackConfig.builder().hueAppKey(null).build());

        assertThat(saved.getHueAppKey()).isEqualTo("existing-key");
    }

    @Test
    void updateConfig_anEmptyPayloadChangesNothing() {
        // The rule, stated once across every field rather than field by field. An empty
        // payload is the worst case of the defect: previously it wiped eleven of them.
        PlaybackConfig existing = buildConfig();
        existing.setHueBridgeIp("192.168.1.50");
        existing.setHueAppKey("app-key");
        existing.setSpotifyDeviceId("echo-1");
        existing.setSleepRampMinutes(35);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig saved = service.updateConfig(1L, PlaybackConfig.builder().build());

        assertThat(saved.getWakeServiceType()).isEqualTo(existing.getWakeServiceType());
        assertThat(saved.getWakeStreamId()).isEqualTo(existing.getWakeStreamId());
        assertThat(saved.getSleepServiceType()).isEqualTo(existing.getSleepServiceType());
        assertThat(saved.getSleepStreamId()).isEqualTo(existing.getSleepStreamId());
        assertThat(saved.getSonosDeviceIds()).isEqualTo(existing.getSonosDeviceIds());
        assertThat(saved.getSpotifyDeviceId()).isEqualTo("echo-1");
        assertThat(saved.getSleepRampMinutes()).isEqualTo(35);
        assertThat(saved.getHueBridgeIp()).isEqualTo("192.168.1.50");
        assertThat(saved.getHueAppKey()).isEqualTo("app-key");
    }

    @Test
    void updateConfig_stillClearsDeviceSelectionViaAnEmptyList() {
        // The other half of the rule: null means "unchanged", but an empty list is a real
        // value. Deselecting every device must still take effect, or the fix above would
        // make device selection one-way.
        PlaybackConfig existing = buildConfig();
        existing.setSonosDeviceIds(List.of("player-1", "player-2"));
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig saved = service.updateConfig(1L,
                PlaybackConfig.builder().sonosDeviceIds(List.of()).build());

        assertThat(saved.getSonosDeviceIds()).isEmpty();
    }

    @Test
    void updateConfig_keepsHueBridgeIpWhenOmitted() {
        // Regression test for a fixed defect. hueBridgeIp used to be overwritten
        // unconditionally, so a partial-payload save — a stale Settings screen, or one whose
        // config load failed — silently cleared it and disabled Hue with no warning.
        PlaybackConfig existing = buildConfig();
        existing.setHueBridgeIp("192.168.1.50");
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig saved = service.updateConfig(1L, PlaybackConfig.builder().hueBridgeIp(null).build());

        assertThat(saved.getHueBridgeIp()).isEqualTo("192.168.1.50");
    }

    @Test
    void updateConfig_keepsWakeStreamIdWhenOmitted() {
        // Regression test for a fixed defect, and the one that mattered most: clearing
        // wakeStreamId removes the wake-up stream selection, so the next alarm has nothing to
        // play. A Settings screen that only edits Hue rooms was enough to trigger it.
        PlaybackConfig existing = buildConfig();
        existing.setWakeStreamId("classicfm-calm");
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig saved = service.updateConfig(1L, PlaybackConfig.builder().wakeStreamId(null).build());

        assertThat(saved.getWakeStreamId()).isEqualTo("classicfm-calm");
    }

    @Test
    void updateConfig_overwritesHueAppKeyWhenSupplied() {
        PlaybackConfig existing = buildConfig();
        existing.setHueAppKey("existing-key");
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig saved = service.updateConfig(1L, PlaybackConfig.builder().hueAppKey("new-key").build());

        assertThat(saved.getHueAppKey()).isEqualTo("new-key");
    }

    @Test
    void updateConfig_recordsDeviceChangeWhenOnlyIdsAreKnown() {
        PlaybackConfig existing = buildConfig();
        existing.setSonosDeviceNames(null);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig updated = PlaybackConfig.builder()
                .sonosDeviceIds(List.of("player-2"))
                .sonosDeviceNames(List.of())
                .build();
        PlaybackConfig saved = service.updateConfig(1L, updated);

        assertThat(saved.getSonosDeviceIds()).containsExactly("player-2");
    }

    @Test
    void updateConfig_omittedDeviceSelectionIsNotTreatedAsClearing() {
        // This test previously asserted the opposite — that sending null cleared the device
        // selection — because that was the behaviour before the partial-save fix. It carried
        // no characterisation marker, so it was not on the inversion list; the fix surfaced
        // it instead. Deliberately updated, not accommodated: null now means "unchanged",
        // and clearing is an empty list (see updateConfig_stillClearsDeviceSelectionViaAnEmptyList).
        PlaybackConfig existing = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig updated = PlaybackConfig.builder()
                .sonosDeviceIds(null)
                .sonosDeviceNames(null)
                .build();
        PlaybackConfig saved = service.updateConfig(1L, updated);

        assertThat(saved.getSonosDeviceIds()).isEqualTo(existing.getSonosDeviceIds());
    }

    @Test
    void updateConfig_recordsHueRoomChangeWithNames() {
        PlaybackConfig existing = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(existing));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig updated = PlaybackConfig.builder()
                .hueRoomIds(List.of("gl-1"))
                .hueRoomNames(List.of("Bedroom"))
                .build();
        PlaybackConfig saved = service.updateConfig(1L, updated);

        assertThat(saved.getHueRoomIds()).containsExactly("gl-1");
        assertThat(saved.getHueRoomNames()).containsExactly("Bedroom");
    }

    // -- toggleHue --

    @Test
    void toggleHue_enablesWhenBridgeIsConfigured() {
        PlaybackConfig config = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(hueService.isConfigured(config)).thenReturn(true);

        assertThat(service.toggleHue(1L, true).isHueEnabled()).isTrue();
    }

    @Test
    void toggleHue_rejectsEnablingBeforeTheBridgeIsConfigured() {
        PlaybackConfig config = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(hueService.isConfigured(config)).thenReturn(false);

        assertThatThrownBy(() -> service.toggleHue(1L, true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Configure Hue bridge IP and app key first");
        verify(configRepository, never()).save(any());
    }

    @Test
    void toggleHue_disablingNeverRequiresConfiguration() {
        // Switching off must always work, even if the bridge details were cleared
        PlaybackConfig config = buildConfig();
        config.setHueEnabled(true);
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThat(service.toggleHue(1L, false).isHueEnabled()).isFalse();
        verify(hueService, never()).isConfigured(any());
    }

    // -- setHousehold --

    @Test
    void setHousehold_storesIdAndName() {
        PlaybackConfig config = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig saved = service.setHousehold(1L, "hh-1", "Home");

        assertThat(saved.getSonosHouseholdId()).isEqualTo("hh-1");
        assertThat(saved.getSonosHouseholdName()).isEqualTo("Home");
    }

    @Test
    void setHousehold_acceptsAnUnnamedHousehold() {
        PlaybackConfig config = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig saved = service.setHousehold(1L, "hh-1", null);

        assertThat(saved.getSonosHouseholdId()).isEqualTo("hh-1");
        assertThat(saved.getSonosHouseholdName()).isNull();
    }

    @Test
    void setHousehold_acceptsABlankHouseholdName() {
        PlaybackConfig config = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(configRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        PlaybackConfig saved = service.setHousehold(1L, "hh-1", "   ");

        assertThat(saved.getSonosHouseholdId()).isEqualTo("hh-1");
    }

    // -- getHueRooms --

    @Test
    void getHueRooms_delegatesToHueService() {
        PlaybackConfig config = buildConfig();
        when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));
        when(hueService.getAvailableRooms(config)).thenReturn(List.of(new HueDevice("gl-1", "Bedroom")));

        assertThat(service.getHueRooms(1L)).containsExactly(new HueDevice("gl-1", "Bedroom"));
    }

    // -- Helpers --

    private PlaybackConfig buildConfig() {
        return PlaybackConfig.builder()
                .id(7L)
                .user(User.builder().id(1L).build())
                .sonosEnabled(true)
                .spotifyEnabled(false)
                .spotifyConnected(false)
                .wakeServiceType("CLASSIC_FM")
                .wakeStreamId("classicfm")
                .sonosDeviceIds(List.of("player-1"))
                .build();
    }

    // -- updateConfig: partial updates and what gets logged --

    @Test
    void updateConfig_appliesAndLogsEveryChangedField(CapturedOutput output) {
        PlaybackConfig existing = settings("old", 20, "LINEAR");
        stubUpdate(existing);

        String log = updateAndCaptureLog(settings("new", 35, "LOGARITHMIC"), output);

        assertThat(existing).usingRecursiveComparison().isEqualTo(settings("new", 35, "LOGARITHMIC"));
        assertThat(log).isEqualTo("Config updated — user=morning, changed: "
                + "wakeService old-wake-service→new-wake-service, wakeStream old-wake-stream→new-wake-stream, "
                + "wakePlaylist old-wake-list→new-wake-list, sleepService old-sleep-service→new-sleep-service, "
                + "sleepStream old-sleep-stream→new-sleep-stream, sleepPlaylist old-sleep-list→new-sleep-list, "
                + "sonosDevices [old-speaker-name]→[new-speaker-name], spotifyDevice old-spotify→new-spotify, "
                + "sleepRampMinutes 20→35, sleepFadeCurve LINEAR→LOGARITHMIC, hueBridgeIp old-bridge→new-bridge, "
                + "hueRooms [old-room-name]→[new-room-name]");
    }

    @Test
    void updateConfig_withNothingDifferentLogsNoChanges(CapturedOutput output) {
        stubUpdate(settings("same", 20, "LINEAR"));

        String log = updateAndCaptureLog(settings("same", 20, "LINEAR"), output);

        assertThat(log).isEqualTo("Config updated — user=morning, changed: no changes");
    }

    @Test
    void updateConfig_namesDevicesByIdWhenNamesAreMissingAndEmptyWhenThereAreNone(CapturedOutput output) {
        PlaybackConfig existing = PlaybackConfig.builder()
                .sonosDeviceIds(List.of("player-1")).sonosDeviceNames(List.of())
                .hueRoomIds(List.of()).hueRoomNames(null)
                .build();
        stubUpdate(existing);
        PlaybackConfig updated = new PlaybackConfig();
        updated.setSonosDeviceIds(List.of());
        updated.setSonosDeviceNames(null);
        updated.setHueRoomIds(List.of("room-9"));
        updated.setHueRoomNames(null);

        String log = updateAndCaptureLog(updated, output);

        assertThat(log).contains("sonosDevices [player-1]→[]", "hueRooms []→[room-9]");
    }

    private void stubUpdate(PlaybackConfig existing) {
        when(configRepository.findByUserId(42L)).thenReturn(Optional.of(existing));
        when(userRepository.findById(42L)).thenReturn(Optional.of(User.builder().id(42L).username("morning").build()));
        when(configRepository.save(existing)).thenReturn(existing);
    }

    /** Runs the update and returns the message of the one line it logged. */
    private String updateAndCaptureLog(PlaybackConfig updated, CapturedOutput output) {
        int before = output.getOut().length();
        service.updateConfig(42L, updated);
        List<String> lines = output.getOut().substring(before).lines()
                .filter(line -> line.contains("Config updated"))
                .toList();
        assertThat(lines).hasSize(1);
        return lines.get(0).substring(lines.get(0).indexOf("Config updated"));
    }

    private static PlaybackConfig settings(String prefix, int minutes, String curve) {
        return PlaybackConfig.builder()
                .wakeServiceType(prefix + "-wake-service")
                .wakeStreamId(prefix + "-wake-stream")
                .wakePlaylistId(prefix + "-wake-list")
                .sleepServiceType(prefix + "-sleep-service")
                .sleepStreamId(prefix + "-sleep-stream")
                .sleepPlaylistId(prefix + "-sleep-list")
                .sonosDeviceIds(List.of(prefix + "-speaker"))
                .sonosDeviceNames(List.of(prefix + "-speaker-name"))
                .spotifyDeviceId(prefix + "-spotify")
                .sleepRampMinutes(minutes)
                .sleepFadeCurve(curve)
                .hueBridgeIp(prefix + "-bridge")
                .hueAppKey(prefix + "-key")
                .hueRoomIds(List.of(prefix + "-room"))
                .hueRoomNames(List.of(prefix + "-room-name"))
                .build();
    }
}
