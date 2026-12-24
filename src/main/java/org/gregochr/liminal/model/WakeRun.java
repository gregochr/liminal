package org.gregochr.liminal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * One firing of an alarm, saved before the first call is made for it, so that neither a restart nor a crash can lose
 * a wake silently. It names its alarm by id only: a run outlives an alarm that is deleted.
 */
@Entity
@Table(name = "wake_runs", uniqueConstraints = @UniqueConstraint(columnNames = {"alarm_id", "fired_at"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WakeRun {

    /** How far a run has got. Only a {@code STARTING} one is taken up again. */
    public enum Phase {
        /** Music or lights are not yet in place. */
        STARTING,
        /** Everything is in place. */
        RUNNING,
        /** Something could not be started. */
        FAILED,
        /** A person stopped or snoozed it. */
        STOPPED,
        /** A newer session in the same rooms ended it. */
        SUPERSEDED,
        /** It was too old to start, and the user was told. */
        MISSED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "alarm_id", nullable = false)
    private Long alarmId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "fired_at", nullable = false)
    private Instant firedAt;

    @Column(nullable = false)
    private Instant deadline;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Phase phase;
}
