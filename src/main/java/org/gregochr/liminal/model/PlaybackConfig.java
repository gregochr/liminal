package org.gregochr.liminal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;

import java.util.List;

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
    @CollectionTable(name = "playback_config_sonos_device_names", joinColumns = @JoinColumn(name = "playback_config_id"))
    @Column(name = "sonos_device_name")
    private List<String> sonosDeviceNames;

    // Sonos household
    private String sonosHouseholdId;
    private String sonosHouseholdName;

    // Spotify Connect — single device
    private String spotifyDeviceId;

    // Sleep defaults
    @Builder.Default
    private Integer sleepRampMinutes = 35;

    @Builder.Default
    private String sleepFadeCurve = "LOGARITHMIC";

    // Auth
    @JsonIgnore
    private String sonosRefreshToken;

    @JsonIgnore
    private String spotifyRefreshToken;
}
