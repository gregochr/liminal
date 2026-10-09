package org.gregochr.liminal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.persistence.*;
import lombok.*;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

@Entity
@Table(name = "alarms")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Alarm {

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

    @ElementCollection
    @CollectionTable(name = "alarm_days", joinColumns = @JoinColumn(name = "alarm_id"))
    @Column(name = "day_of_week")
    @Enumerated(EnumType.STRING)
    private List<DayOfWeek> days;

    private LocalDate date;

    @NotNull
    @Column(nullable = false)
    private LocalTime wakeTime;

    // Bounds, not decoration. targetVolume had no ceiling, and this is a speaker beside
    // someone's bed — "100" is the loudest the hardware should ever be asked for, and a
    // request for 10000 is a safety question rather than a data-quality one.
    @NotNull
    @Min(0) @Max(100)
    @Column(nullable = false)
    private Integer startVolume;

    @NotNull
    @Min(0) @Max(100)
    @Column(nullable = false)
    private Integer targetVolume;

    // 1..240. Zero would divide by zero in the ramp arithmetic; the UI offers 5..60, so this
    // is deliberately wider than the UI rather than a mirror of it.
    @NotNull
    @Min(1) @Max(240)
    @Column(nullable = false)
    private Integer rampDurationMinutes;

    @Column(nullable = false)
    @Builder.Default
    private Boolean enabled = true;
}
