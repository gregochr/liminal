package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A fade that the service describes in part: what cannot be read is neither relied on nor thrown over. */
class FadeUnreadableTest extends FadeBench {

    private static final Instant END = NOW.plusSeconds(600);

    private static ResourceState showing(RampMember ramp) {
        return new ResourceState(room("PLAYING", "radio_one", 20, List.of("lounge")), null, ramp);
    }

    private static RampMember ramp(String commandId, String key, Instant startAt, Instant endAt) {
        return new RampMember(commandId, key, "logarithmic", BigDecimal.valueOf(30), BigDecimal.ZERO, null, null,
            600_000, startAt, endAt, true, "running", 0, null, null);
    }

    private Fade following(RampMember ramp) {
        Fade fade = fade();
        fade.tick(() -> true);
        followed.put(LOUNGE, showing(ramp));
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        return fade;
    }

    @Test
    void anEndThatIsNotSaidIsWorkedOutFromTheStartAndTheLength() {
        Fade fade = following(ramp("command-1", SLEEP_KEY, NOW, null));
        int read = reads.states;
        seconds(599);
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        assertThat(reads.states).isEqualTo(read);

        // The follower has stopped hearing: the service, read once the end has passed, has run it out.
        seconds(2);
        reads.lookup = ended("succeeded", null, null);

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.SUCCEEDED);
    }

    @Test
    void aFadeWhoseEndCannotBeToldAtAllIsReadFromTheService() {
        Fade fade = following(ramp("command-1", SLEEP_KEY, null, null));
        reads.lookup = ended("succeeded", null, null);

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.SUCCEEDED);
    }

    @Test
    void anEndThatIsSaidIsTheOneGoneBy() {
        Fade fade = following(ramp("command-1", SLEEP_KEY, NOW, END.plusSeconds(60)));
        int read = reads.states;
        seconds(630);

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        assertThat(reads.states).isEqualTo(read);
    }

    @Test
    void withNeitherAnEndNorALengthTheStartSaysNothingOfWhenItEnds() {
        Fade fade = following(new RampMember("command-1", SLEEP_KEY, "logarithmic", BigDecimal.TEN, BigDecimal.ZERO,
            null, null, 0, NOW.plusSeconds(100), null, true, "scheduled", 0, null, null));
        reads.lookup = ended("succeeded", null, null);

        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.SUCCEEDED);
    }

    @Test
    void theIdTheServiceSaysIsNotedOverAnEarlierOne() {
        following(ramp("command-2", SLEEP_KEY, NOW, END));

        assertThat(session.note(TARGET).commandId()).isEqualTo("command-2");
    }

    @Test
    void theCommandAlreadyKnownStandsWhenItsIdCannotBeRead() {
        Fade fade = following(ramp(null, SLEEP_KEY, NOW, END));
        assertThat(session.note(TARGET).commandId()).isEqualTo("command-1");

        followed.put(LOUNGE, at(room("PLAYING", "radio_one", 20, List.of("lounge"))));
        fade.tick(() -> true);

        assertThat(reads.asked).isEqualTo("command-1");
    }

    @Test
    void aRampTakenUpWithNoIdIsAskedAboutByTheOneNoted() {
        session.note(TARGET, note -> note.posted(null, "command-1", "epoch-1"));
        reads.put(LOUNGE, showing(ramp(null, SLEEP_KEY, NOW, END)));
        Fade fade = fade();
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);

        followed.put(LOUNGE, at(room("PLAYING", "radio_one", 20, List.of("lounge"))));
        fade.tick(() -> true);

        assertThat(reads.asked).isEqualTo("command-1");
        assertThat(posted).isEmpty();
    }

    @Test
    void aRampWithNoStartIsNotKeptOverTheOneNoted() {
        following(ramp("command-1", SLEEP_KEY, null, END));

        assertThat(session.note(TARGET).ramp().startAt()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @CsvSource(value = {"200, null, null, null", "null, 500, null, null", "200, 500, 200, 500"}, nullValues = "null")
    void colourTemperaturesAreKeptBothOrNeither(Integer from, Integer to, Integer keptFrom, Integer keptTo) {
        following(new RampMember("command-1", SLEEP_KEY, "logarithmic", BigDecimal.TEN, BigDecimal.ZERO, from, to,
            600_000, NOW, END, true, "running", 0, null, null));

        assertThat(session.note(TARGET).ramp().mirekFrom()).isEqualTo(keptFrom);
        assertThat(session.note(TARGET).ramp().mirekTo()).isEqualTo(keptTo);
    }

    @Test
    void theEndActionAndCurveAreAsAskedWhateverTheServiceSays() {
        following(new RampMember("command-1", SLEEP_KEY, "linear", BigDecimal.TEN, BigDecimal.ZERO, null, null,
            600_000, NOW, END, false, "running", 0, null, null));

        assertThat(session.note(TARGET).ramp().thenOff()).isTrue();
        assertThat(session.note(TARGET).ramp().curve()).isEqualTo("logarithmic");
    }

    @ParameterizedTest
    @CsvSource(value = {"command-1, 0", "command-9, 1", "null, 1"}, nullValues = "null")
    void aRampWithNoKeyIsOursOnlyIfItIsTheCommandNoted(String commandId, int posts) {
        session.note(TARGET, note -> note.posted(null, "command-1", "epoch-1"));
        reads.put(LOUNGE, showing(ramp(commandId, null, NOW, END)));
        reads.lookup = ended("failed", null, null);

        assertThat(fade().tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        assertThat(posted).hasSize(posts);
    }

    @Test
    void aRampWithNeitherKeyNorCommandIsNotOursWhereNothingIsNoted() {
        reads.put(LOUNGE, showing(ramp(null, null, NOW, END)));

        assertThat(fade().tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        assertThat(posted).hasSize(1);
    }
}
