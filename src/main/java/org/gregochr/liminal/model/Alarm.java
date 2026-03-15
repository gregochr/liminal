package org.gregochr.liminal.model;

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

    @Column(nullable = false)
    private LocalTime wakeTime;

    @Column(nullable = false)
    private Integer startVolume;

    @Column(nullable = false)
    private Integer targetVolume;

    @Column(nullable = false)
    private Integer rampDurationMinutes;

    @Column(nullable = false)
    @Builder.Default
    private Boolean enabled = true;
}
