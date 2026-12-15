package org.gregochr.liminal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/** A user's playback settings: wake and sleep sources, devices and the Hue lights to brighten. */
@Entity
@Table(name = "playback_configs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PlaybackConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JsonIgnore
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    // Platform enablement
    @Builder.Default
    private boolean sonosEnabled = true;

    @Builder.Default
    private boolean spotifyEnabled = false;

    @Builder.Default
    private boolean spotifyConnected = false;

    // Wake Up
    private String wakeServiceType;

    private String wakeStreamId;

    private String wakePlaylistId;

    // Sleep
    private String sleepServiceType;

    private String sleepStreamId;

    private String sleepPlaylistId;

    // Devices — Sonos supports multi-room
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "playback_config_sonos_devices", joinColumns = @JoinColumn(name = "playback_config_id"))
    @Column(name = "sonos_device_id")
    private List<String> sonosDeviceIds;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "playback_config_sonos_device_names",
            joinColumns = @JoinColumn(name = "playback_config_id"))
    @Column(name = "sonos_device_name")
    private List<String> sonosDeviceNames;

    // Sonos household
    private String sonosHouseholdId;
    private String sonosHouseholdName;

    // Spotify Connect — single device
    private String spotifyDeviceId;

    // Philips Hue
    @Builder.Default
    private boolean hueEnabled = false;

    private String hueBridgeIp;

    /**
     * Hue bridge application key — a credential.
     *
     * <p>WRITE_ONLY, not {@code @JsonIgnore}: it must still be settable from the Settings
     * screen, but {@code GET /api/config} was returning it and the UI prefilled it into a
     * visible input. The two OAuth refresh tokens beside it were already hidden; this one was
     * missed.
     *
     * <p>Because it is no longer returned, the UI cannot prefill it — see
     * {@link #isHueAppKeyConfigured()}. Omitting it from a save leaves the stored value
     * alone, which {@code PlaybackConfigService.updateConfig} now guarantees.
     */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String hueAppKey;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "playback_config_hue_rooms", joinColumns = @JoinColumn(name = "playback_config_id"))
    @Column(name = "hue_room_id")
    private List<String> hueRoomIds;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "playback_config_hue_room_names", joinColumns = @JoinColumn(name = "playback_config_id"))
    @Column(name = "hue_room_name")
    private List<String> hueRoomNames;

    // Sleep defaults
    @Builder.Default
    private Integer sleepRampMinutes = 35;

    @Builder.Default
    private String sleepFadeCurve = "LOGARITHMIC";

    // Auth
    /**
     * Whether a Hue app key is stored, without revealing it.
     *
     * <p>Derived and read-only. The Settings screen needs to know "is Hue already set up?"
     * to decide whether Save may proceed without the user retyping the key — otherwise making
     * the key write-only would force a full re-entry just to change the bridge IP.
     */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public boolean isHueAppKeyConfigured() {
        return hueAppKey != null && !hueAppKey.isBlank();
    }

    @JsonIgnore
    private String sonosRefreshToken;

    @JsonIgnore
    private String spotifyRefreshToken;
}
