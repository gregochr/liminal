package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandLookup;
import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.junit.jupiter.api.BeforeEach;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A fade over a follower and a service that say what a test puts there. */
abstract class FadeBench extends Bench {

    static final String TARGET = "sonos:lounge";

    final Reads reads = new Reads();

    final List<RampRequest> posted = new ArrayList<>();

    final List<String> observed = new ArrayList<>();

    CommandResult answer = new CommandResult.Done("command-1");

    String epoch = "epoch-1";

    final Map<String, ResourceState> followed = new java.util.LinkedHashMap<>();

    Session session;

    @BeforeEach
    void aSession() {
        session = sleeper();
        reads.put(LOUNGE, at(room("PLAYING", "radio_one", 30, List.of("lounge"))));
        followed.put(LOUNGE, reads.resources.get(LOUNGE));
    }

    RampRequest request(BigDecimal from, Integer mirek) {
        return new RampRequest(SLEEP_KEY, "logarithmic", from, BigDecimal.ZERO, mirek,
            mirek == null ? null : 500, 600_000, null, true);
    }

    Fade fade(boolean light, RampRequest request) {
        Fade.Target target = new Fade.Target("the music", TARGET, reads,
            () -> new FollowedState(epoch, followed), LOUNGE, ramp -> {
                posted.add(ramp);
                return answer;
            }, light, latest -> observed.add(latest.apply(LOUNGE)
                .map(resource -> String.valueOf(resource.reported().volume())).orElse("none")));
        return new Fade(session, new Calls(session), target, request, NOW);
    }

    Fade fade() {
        return fade(false, request(null, null));
    }

    static ResourceState running(int volume, int failures) {
        return new ResourceState(room("PLAYING", "radio_one", volume, List.of("lounge")), null,
            member(SLEEP_KEY, NOW, 600_000, failures));
    }

    /** Posted, and then seen running. */
    Fade running() {
        Fade fade = fade();
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        followed.put(LOUNGE, running(20, 0));
        assertThat(fade.tick(() -> true)).isEqualTo(Fade.Status.RUNNING);
        return fade;
    }

    void keep(int level, String command) {
        session.note(TARGET, note -> note.level(level).posted(null, command, "epoch-1"));
    }

    Fade gone(CommandLookup lookup) {
        Fade fade = running();
        followed.put(LOUNGE, at(room("PLAYING", "radio_one", 20, List.of("lounge"))));
        reads.put(LOUNGE, at(room("PLAYING", "radio_one", 4, List.of("lounge"))));
        reads.lookup = lookup;
        observed.clear();
        return fade;
    }
}
