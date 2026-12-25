package org.gregochr.liminal.service.engine;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class SessionPhaseTest {

    @ParameterizedTest
    @CsvSource({"STARTING,true", "RUNNING,true", "STOPPING,false", "ENDED,false"})
    void onlyOneBeingGotGoingOrUnderWayIsLive(SessionPhase phase, boolean live) {
        assertThat(phase.live()).isEqualTo(live);
    }
}
