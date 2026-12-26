package org.gregochr.liminal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** A wake alarm: when it rings, how loud it starts and ends, and how long the volume ramp takes. */
@Entity
@Table(name = "alarms")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Alarm {

    /** The quietest a volume may be. */
    public static final int MIN_VOLUME = 0;
    /** The loudest a volume may be. */
    public static final int MAX_VOLUME = 100;
    /** The shortest ramp. */
    public static final int MIN_RAMP_MINUTES = 1;
    /** The longest ramp. */
    public static final int MAX_RAMP_MINUTES = 240;
    /** Said when there is no time. */
    public static final String NO_WAKE_TIME = "Choose a time.";
    /** Said when there is no starting volume. */
    public static final String NO_START_VOLUME = "Choose a starting volume.";
    /** Said when the starting volume is out of range. */
    public static final String START_VOLUME_RANGE = "Choose a starting volume from 0 to 100.";
    /** Said when there is no volume to wake to. */
    public static final String NO_TARGET_VOLUME = "Choose a volume to wake to.";
    /** Said when the volume to wake to is out of range. */
    public static final String TARGET_VOLUME_RANGE = "Choose a volume to wake to from 0 to 100.";
    /** Said when there is no ramp length. */
    public static final String NO_RAMP_MINUTES = "Choose how long the music takes to rise.";
    /** Said when the ramp length is out of range. */
    public static final String RAMP_MINUTES_RANGE = "Choose how long the music takes to rise from 1 to 240 minutes.";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Owner. Off the wire in both directions.
     *
     * <p>Outbound, it dragged the owner's bcrypt hash into every alarm response. Inbound, the
     * controller used to take the owner from the request body, so a caller could create an
     * alarm on a stranger's speakers — fixed by resolving the principal in
     * {@code AlarmService.createAlarm}, and this makes that structural rather than
     * conventional: the body now has no way to express an owner at all.
     */
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AlarmType alarmType;

    // Eager: with open-in-view off, a lazy list cannot be written out in a response or read by a Quartz job.
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "alarm_days", joinColumns = @JoinColumn(name = "alarm_id"))
    @Column(name = "day_of_week")
    @Enumerated(EnumType.STRING)
    private List<DayOfWeek> days;

    private LocalDate date;

    @NotNull(message = NO_WAKE_TIME)
    // time(6), as the column was before Hibernate 7, which would otherwise make it time(0) and round to the second.
    @Column(nullable = false, secondPrecision = 6)
    private LocalTime wakeTime;

    // Bounds, not decoration. targetVolume had no ceiling, and this is a speaker beside
    // someone's bed — "100" is the loudest the hardware should ever be asked for, and a
    // request for 10000 is a safety question rather than a data-quality one.
    @NotNull(message = NO_START_VOLUME)
    @Min(value = MIN_VOLUME, message = START_VOLUME_RANGE)
    @Max(value = MAX_VOLUME, message = START_VOLUME_RANGE)
    @Column(nullable = false)
    private Integer startVolume;

    @NotNull(message = NO_TARGET_VOLUME)
    @Min(value = MIN_VOLUME, message = TARGET_VOLUME_RANGE)
    @Max(value = MAX_VOLUME, message = TARGET_VOLUME_RANGE)
    @Column(nullable = false)
    private Integer targetVolume;

    // 1..240. Zero would divide by zero in the ramp arithmetic; the UI offers 5..60, so this
    // is deliberately wider than the UI rather than a mirror of it.
    @NotNull(message = NO_RAMP_MINUTES)
    @Min(value = MIN_RAMP_MINUTES, message = RAMP_MINUTES_RANGE)
    @Max(value = MAX_RAMP_MINUTES, message = RAMP_MINUTES_RANGE)
    @Column(nullable = false)
    private Integer rampDurationMinutes;

    @Column(nullable = false)
    @Builder.Default
    private Boolean enabled = true;

    /**
     * When it was last stopped, so that a firing that had fallen due by then does not ring after a restart. Written
     * only by its own query, so that saving an edit never takes it back.
     */
    @JsonIgnore
    @Column(updatable = false)
    private Instant stoppedAt;
}
