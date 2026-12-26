package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.RampRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** What is kept of a fade reads back as it was written. */
class NoteTest {

    private static final Instant START = Instant.parse("2026-12-14T07:00:00Z");

    @Test
    void aFadeIsReadBackAsItWasKept() {
        Map<String, Note> notes = new LinkedHashMap<>();
        notes.put("sonos:lounge", new Note(12, 9, new RampRequest("sleep-3-1", "logarithmic", new BigDecimal("30"),
            BigDecimal.ZERO, null, null, 1_800_000, Instant.parse("2026-12-14T22:00:00.123Z"), true),
            "command-1", "epoch-1"));
        notes.put("hue:rooms/lamps", new Note(Note.OFF, null, new RampRequest("dusk-3-1", "cubic",
            new BigDecimal("40.5"), BigDecimal.ZERO, 222, 500, 2_400_000, null, false), null, null));
        notes.put("sonos:bed1", new Note(7, null, null, null, null));
        notes.put("sonos:study", new Note(null, null, new RampRequest("wake-7-1", "wake", null,
            BigDecimal.TEN, null, null, 60_000, null, false), "command-2", null));

        assertThat(Note.read(Note.write(notes))).isEqualTo(notes);
    }

    @Test
    void nothingKeptReadsAsNothing() {
        assertThat(Note.read(null)).isEmpty();
        assertThat(Note.read("")).isEmpty();
        assertThat(Note.write(Map.of())).isEmpty();
    }

    @Test
    void aLineThatCannotBeReadIsPassedOverAndTheRestAreKept() {
        assertThat(Note.read("sonos:lounge;not-a-number;;;\nsonos:bed1;12;9;;"))
            .containsOnly(Map.entry("sonos:bed1", new Note(12, 9, null, null, null)));
    }

    private static Note fading(long durationMs) {
        return new Note(null, null, new RampRequest("wake-1-1", "wake", new BigDecimal("10"), new BigDecimal("40"),
            null, null, durationMs, START, false), null, null);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -5})
    void aRampWithNoLengthIsWhereItBeganBeforeItsStartAndOverFromThenOn(long durationMs) {
        Note note = fading(durationMs);

        assertThat(note.reached(START.minusSeconds(1))).isEqualTo(10);
        assertThat(note.ranOut(START.minusSeconds(1))).isFalse();
        assertThat(note.reached(START)).isNull();
        assertThat(note.ranOut(START)).isTrue();
        assertThat(note.reached(START.plusSeconds(1))).isNull();
        assertThat(note.ranOut(START.plusSeconds(1))).isTrue();
    }

    @Test
    void aCarriedRampWithNoStartIsNotTakenForTheNewerOne() {
        RampRequest unstarted = new RampRequest("wake-1-1", "wake", BigDecimal.ONE, BigDecimal.TEN, null, null, 1_000,
            null, false);
        Note started = fading(1_000);

        assertThat(started.carrying(unstarted)).isEqualTo(started);
        assertThat(Note.NONE.carrying(unstarted).ramp()).isEqualTo(unstarted);
        assertThat(Note.NONE.carrying(unstarted).carrying(started.ramp()).ramp()).isEqualTo(started.ramp());
    }
}
