package org.gregochr.liminal.model;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bounds on the fields that drive a speaker next to someone's bed.
 *
 * <p>There was no validation anywhere in the codebase, so {@code targetVolume: 10000} was an
 * accepted request. That is a safety question rather than a data-quality one, which is why
 * these are entity constraints — they hold whether a value arrives from the API, a test, or
 * a future admin tool, rather than only at one controller.
 */
class AlarmValidationTest {

    private static Validator validator;

    @BeforeAll
    static void setUp() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            validator = factory.getValidator();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {101, 500, 10_000, Integer.MAX_VALUE})
    void targetVolumeAboveOneHundredIsRejected(int volume) {
        assertThat(validator.validate(alarm(10, volume, 20)))
                .as("a request for %d%% must not reach a speaker", volume)
                .isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, -50, Integer.MIN_VALUE})
    void negativeVolumesAreRejected(int volume) {
        assertThat(validator.validate(alarm(volume, 60, 20))).isNotEmpty();
    }

    @Test
    void aZeroMinuteRampIsRejected() {
        // Not merely odd: the ramp arithmetic divides by the step count derived from this.
        assertThat(validator.validate(alarm(10, 60, 0))).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {-5, 241, 10_000})
    void rampDurationsOutsideOneToTwoFortyAreRejected(int minutes) {
        assertThat(validator.validate(alarm(10, 60, minutes))).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 50, 99, 100})
    void volumesWithinRangeAreAccepted(int volume) {
        assertThat(validator.validate(alarm(0, volume, 20))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 5, 60, 240})
    void rampDurationsWithinRangeAreAccepted(int minutes) {
        // 240 deliberately exceeds the UI's 5..60 slider: the constraint is a safety ceiling,
        // not a mirror of the current UI.
        assertThat(validator.validate(alarm(10, 60, minutes))).isEmpty();
    }

    @Test
    void missingRequiredFieldsAreRejected() {
        Alarm alarm = alarm(10, 60, 20);
        alarm.setWakeTime(null);
        assertThat(validator.validate(alarm)).isNotEmpty();

        Alarm noVolume = alarm(10, 60, 20);
        noVolume.setTargetVolume(null);
        assertThat(validator.validate(noVolume)).isNotEmpty();
    }

    private static Alarm alarm(int startVolume, int targetVolume, int rampMinutes) {
        return Alarm.builder()
                .alarmType(AlarmType.RECURRING)
                .days(List.of(DayOfWeek.MONDAY))
                .wakeTime(LocalTime.of(7, 30))
                .startVolume(startVolume)
                .targetVolume(targetVolume)
                .rampDurationMinutes(rampMinutes)
                .enabled(true)
                .build();
    }

    @Test
    void everyRefusalOfAFieldSaysWhatToChoose() {
        Alarm empty = new Alarm();
        empty.setEnabled(true);

        assertThat(validator.validate(empty)).extracting(violation -> violation.getMessage())
            .containsExactlyInAnyOrder("Choose a time.", "Choose a starting volume.", "Choose a volume to wake to.",
                "Choose how long the music takes to rise.");
        assertThat(validator.validate(alarm(101, -1, 241))).extracting(violation -> violation.getMessage())
            .containsExactlyInAnyOrder("Choose a starting volume from 0 to 100.",
                "Choose a volume to wake to from 0 to 100.",
                "Choose how long the music takes to rise from 1 to 240 minutes.");
        assertThat(validator.validate(alarm(-1, 101, 0))).extracting(violation -> violation.getMessage())
            .containsExactlyInAnyOrder("Choose a starting volume from 0 to 100.",
                "Choose a volume to wake to from 0 to 100.",
                "Choose how long the music takes to rise from 1 to 240 minutes.");
    }
}
