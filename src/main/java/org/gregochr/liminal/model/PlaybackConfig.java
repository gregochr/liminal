package org.gregochr.liminal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.AttributeOverrides;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/** A user's playback settings: which rooms play which favourite, and which Hue lights follow. */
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

    @Builder.Default
    private boolean sonosEnabled = true;

    /** The Sonos rooms; the first coordinates the group. */
    @Builder.Default
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "config_rooms", joinColumns = @JoinColumn(name = "playback_config_id"))
    @OrderColumn(name = "position")
    private List<Choice> sonosRooms = new ArrayList<>();

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "key", column = @Column(name = "wake_favourite_key")),
        @AttributeOverride(name = "name", column = @Column(name = "wake_favourite_name"))
    })
    private Choice wakeFavourite;

    @Embedded
    @AttributeOverrides({
        @AttributeOverride(name = "key", column = @Column(name = "sleep_favourite_key")),
        @AttributeOverride(name = "name", column = @Column(name = "sleep_favourite_name"))
    })
    private Choice sleepFavourite;

    @Builder.Default
    private int sleepMinutes = 35;

    @Builder.Default
    private String sleepCurve = "logarithmic";

    @Builder.Default
    private boolean hueEnabled = false;

    /** Hue resources such as {@code rooms/lounge} or {@code zones/upstairs}. */
    @Builder.Default
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "config_hue_groups", joinColumns = @JoinColumn(name = "playback_config_id"))
    @OrderColumn(name = "position")
    private List<Choice> hueGroups = new ArrayList<>();
}
