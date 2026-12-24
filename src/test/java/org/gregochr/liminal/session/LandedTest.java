package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** When a stop's call may be taken to have landed. */
class LandedTest extends EngineFixture {

    private static final CommandResult DONE = new CommandResult.Done("c1");

    private static final CommandResult NOT_APPLIED = new CommandResult.NotApplied("stale");

    private Session session(SessionKind kind) {
        SessionId id = new SessionId(kind, USER, 100);
        return new Session(id, sleep(), new Tell((userId, title, body) -> alerts.add(title),
            new SessionObserver() {
            }));
    }

    private static ResourceState resource(Boolean online, String playback, String rampKey) {
        Reported reported = new Reported(online, false, playback, null, null, null, null, null, null, null, null,
            null);
        RampMember ramp = rampKey == null ? null : new RampMember("c1", rampKey, "linear", null, null, null, null,
            1000, null, null, false, "running", 0, null, null);
        return new ResourceState(reported, null, ramp);
    }

    @ParameterizedTest
    @CsvSource({
        "true,  true,  PLAYING,        ,          true",
        "true,  true,  PLAYING,        other,     true",
        "true,  true,  PAUSED,         ours,      false",
        "false, true,  PAUSED,         ,          true",
        "false, true,  STOPPED,        other,     true",
        "false, true,  PAUSED,         ours,      false",
        "false, true,  PLAYING,        ,          false",
        "false, true,  TRANSITIONING,  ,          false",
        "false, false, PAUSED,         ,          false",
        "false, ,      PAUSED,         ,          false"})
    void aPause(boolean done, Boolean online, String playback, String ramp, boolean landed) {
        Session session = session(SessionKind.SLEEP);
        String key = "ours".equals(ramp) ? session.id().musicKey() : ramp;

        StopCalls.Target target = StopCalls.pause(session, ports);

        assertThat(target.landed().test(done ? DONE : NOT_APPLIED, resource(online, playback, key)))
            .isEqualTo(landed);
    }

    @Test
    void aPauseOfARoomThatReportsNothingHasNotLanded() {
        StopCalls.Target target = StopCalls.pause(session(SessionKind.SLEEP), ports);

        assertThat(target.landed().test(NOT_APPLIED, new ResourceState(null, null, null))).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"true, , true", "true, other, true", "true, ours, false", "false, , false", "false, ours, false"})
    void theLights(boolean done, String ramp, boolean landed) {
        Session session = session(SessionKind.SLEEP);
        String key = "ours".equals(ramp) ? session.id().lightsKey() : ramp;

        StopCalls.Target target = StopCalls.lights(session, ports, HueGroup.parse(LAMPS));

        assertThat(target.landed().test(done ? DONE : NOT_APPLIED, resource(null, null, key))).isEqualTo(landed);
    }
}
