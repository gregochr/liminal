package org.gregochr.liminal.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class LogSafeTest {

    @Test
    void stripsNewlinesSoAUsernameCannotForgeALogEntry() {
        // The actual attack: a username carrying a newline and a plausible prefix would
        // otherwise appear as a second, genuine-looking line in the log.
        String forged = LogSafe.value("alice\nINFO  Login throttled — ip=203.0.113.7 cleared");

        assertThat(forged).doesNotContain("\n").doesNotContain("\r");
        assertThat(forged).startsWith("alice?");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r", "\t", "\u0000", "\u001b", "\u007f"})
    void replacesEveryControlCharacter(String control) {
        assertThat(LogSafe.value("a" + control + "b"))
                .as("control characters must not reach the log verbatim")
                .isEqualTo("a?b");
    }

    @Test
    void replacesRatherThanRemoves() {
        // Removal would turn "alice\nadmin" into the plausible "aliceadmin"; replacement
        // leaves it visibly mangled.
        assertThat(LogSafe.value("alice\nadmin")).isEqualTo("alice?admin");
    }

    @Test
    void leavesOrdinaryValuesAlone() {
        assertThat(LogSafe.value("alice")).isEqualTo("alice");
        assertThat(LogSafe.value("192.168.1.50")).isEqualTo("192.168.1.50");
        assertThat(LogSafe.value("playback")).isEqualTo("playback");
        assertThat(LogSafe.value(42L)).isEqualTo("42");
    }

    @Test
    void truncatesOverlongValues() {
        // An unbounded value is its own denial of service against whatever reads the log.
        String result = LogSafe.value("x".repeat(5000));

        assertThat(result).hasSizeLessThan(200).endsWith("...[truncated]");
    }

    @Test
    void handlesNullWithoutThrowing() {
        assertThat(LogSafe.value(null)).isEqualTo("null");
    }

    @Test
    void aCallerChosenCapKeepsLongerValuesIntactAndStillTruncatesBeyondIt() {
        String longButLegitimate = "x".repeat(500);

        assertThat(LogSafe.value(longButLegitimate, 1000)).isEqualTo(longButLegitimate);
        assertThat(LogSafe.value(longButLegitimate, 100)).isEqualTo("x".repeat(100) + "...[truncated]");
    }

    @Test
    void aCallerChosenCapStillStripsControlCharacters() {
        assertThat(LogSafe.value("a\nb", 1000)).isEqualTo("a?b");
    }

    @Test
    void aValueOfExactlyTheCapIsNotMarkedAsCut() {
        assertThat(LogSafe.value("x".repeat(120))).isEqualTo("x".repeat(120));
        assertThat(LogSafe.value("x".repeat(121))).isEqualTo("x".repeat(120) + "...[truncated]");
    }
}
