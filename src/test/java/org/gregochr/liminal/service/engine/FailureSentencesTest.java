package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.session.SessionId;
import org.gregochr.liminal.session.SessionKind;
import org.gregochr.liminal.session.SessionView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class FailureSentencesTest {

    private final EngineNews news = mock(EngineNews.class);
    private final EngineScreens screens = new EngineScreens(news);

    private static SessionView view(SessionKind kind) {
        return new SessionView(new SessionId(kind, 7, 1), 3, null, null, null, 0);
    }

    @Test
    void aPersonIsToldASentenceAndNeverTheCode() {
        screens.failed(view(SessionKind.SLEEP), "connection-refused");
        screens.failed(view(SessionKind.WAKE), "status-418");

        verify(news).sleepFailed(3, "The music system could not be reached.");
        verify(news).wakeFailed(3, 7, FailureSentences.UNKNOWN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"connection-refused", "no-answer", "shutting-down", "api-disabled", "no room is online",
        "device-offline", "device-timeout", "device-error", "failed", "rate-limited", "queue-full", "stale",
        "superseded", "cancelled", "group-changed", "regroup-mismatch", "no-coordinator", "no-group", "unplayable",
        "no-playable-uri", "not-found", "unknown-resource", "invalid-key", "pin-unmatched", "catalogue-changed",
        "fixed-volume", "it did not start playing", "liminal could not play your wake-up music."})
    void everyCodeThatIsKnownHasItsOwnSentence(String code) {
        assertThat(FailureSentences.of(code)).isNotEqualTo(FailureSentences.UNKNOWN).endsWith(".")
            .matches("(?s)[A-Zl].* .*");
    }

    @ParameterizedTest
    @ValueSource(strings = {"status-500", "http://192.0.2.1/secret", "something-new", ""})
    void anythingElseIsSaidPlainly(String code) {
        assertThat(FailureSentences.of(code)).isEqualTo(FailureSentences.UNKNOWN);
    }

    @Test
    void noReasonAtAllIsSaidPlainlyToo() {
        assertThat(FailureSentences.of(null)).isEqualTo(FailureSentences.UNKNOWN);
    }
}
