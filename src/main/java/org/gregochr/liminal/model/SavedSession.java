package org.gregochr.liminal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * A sleep or a wake, saved whole before its first call, so that neither a restart, a crash nor a power cut can lose
 * it, and nothing has to be looked up again. It names its alarm by id only: it outlives an alarm that is deleted.
 * Lists are kept as comma-separated text; no key or path holds a comma.
 */
@Entity
@Table(name = "sessions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
public class SavedSession {

    /** The session's name, which its Sonos ramp key also is: {@code sleep-<user>-<start>} and the like. */
    @Id
    private String sessionKey;

    /** {@code SLEEP} or {@code WAKE}. */
    @Column(nullable = false)
    private String kind;

    @Column(nullable = false)
    private long ownerId;

    @Column(nullable = false)
    private long userId;

    @Column(nullable = false, length = 1000)
    private String rooms;

    @Column(nullable = false, length = 1000)
    private String lights;

    private String favourite;

    private String curve;

    private int minutes;

    private int startLevel;

    private int targetLevel;

    private int rampMinutes;

    /** When it started, or for a wake when its alarm was due. */
    @Column(nullable = false)
    private Instant startedAt;

    /** When it is to be over. */
    @Column(nullable = false)
    private Instant endsAt;

    /** For a wake, when to give up getting going. */
    @Column(nullable = false)
    private Instant deadline;

    /** When its music first played, or null. */
    private Instant musicStartedAt;

    /** When a person stopped it, or null. */
    private Instant stoppedAt;

    /** When there was nothing left for it to do, or null. */
    private Instant endedAt;

    /** The rooms a play was sent to. */
    @Column(length = 1000)
    private String played;

    /** The parts that are over, which a restart does not start again: {@code music} and {@code hue:<path>}. */
    @Column(length = 1000)
    private String over;

    /** For a wake, how often its music has been lost. */
    private int losses;

    /** When the wake's music was last heard sounding, so that what was asked since is found after a gap. */
    private Instant soundedAt;

    /** When the wake's music was lost, while it is being sought again. */
    private Instant lostAt;

    /** The targets of the stop whose calls have landed. */
    @Column(length = 1000)
    private String landed;

    /** Whether the stop was for the lights too. */
    private boolean stopLights;

    /** The rooms a newer session left behind that are not yet quiet, each with that session's key. */
    @Column(length = 1000)
    private String leftOver;

    /** For each room and light a fade was seen on, the level last seen and the ramp as it stood. */
    @Column(length = 4000)
    private String fades;
}
