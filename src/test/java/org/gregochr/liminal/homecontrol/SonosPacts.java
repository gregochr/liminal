package org.gregochr.liminal.homecontrol;

import static org.gregochr.liminal.homecontrol.PactBodies.BY_COMMAND_ID;
import static org.gregochr.liminal.homecontrol.PactBodies.ENDED_KEY;
import static org.gregochr.liminal.homecontrol.PactBodies.PAUSING_KEY;
import static org.gregochr.liminal.homecontrol.PactBodies.SLEEP_KEY;
import static org.gregochr.liminal.homecontrol.PactBodies.UUID_REGEX;
import static org.gregochr.liminal.homecontrol.PactBodies.WAKE_KEY;

import au.com.dius.pact.consumer.dsl.LambdaDslObject;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;

/**
 * What liminal sends to and reads from sonos-service about ramps (STEP-9, section 4, "liminal"): one pact of five
 * requests and seven messages. The requests are the sleep ramp's start, the wake ramp's start, and the cancel of a
 * wake ramp with its two refusals (a ramp already ended is 404, a ramp whose pause has begun is 409
 * {@code ramp-ending}, which liminal treats as done); the messages are the states a progress display and the
 * "struggling" push read, and the {@code command} events that end a ramp.
 *
 * <p>The provider states are read by {@code SonosExternalPactTest} in home-control's sonos-service.
 */
final class SonosPacts {

    static final String CONSUMER = "liminal";
    static final String PROVIDER = "sonos-service";

    static final String SLEEP = "a sleep ramp of a room that pauses at the end";
    static final String WAKE = "a wake ramp of a room";
    static final String DELETE = "a cancel of a wake ramp";
    static final String DELETE_ENDED = "a cancel of a wake ramp that had already ended";
    static final String DELETE_ENDING = "a cancel of a wake ramp whose pause has begun";

    static final String RAMPING = "a state event for a room with a ramp";
    static final String STRUGGLING = "a state event for a room with a ramp whose last point failed";
    static final String NO_RAMP = "a state event for a room with no ramp";
    static final String PAUSED = "a cancelled ramp command event from a pause command";
    static final String OFFLINE = "a cancelled ramp command event from a speaker that stayed offline";
    static final String FAILED = "a failed ramp command event";
    static final String SUCCEEDED = "a succeeded ramp command event";

    static final String RAMP_PATH = "/v1/rooms/lounge/ramp";

    private static final String SPEAKER_ANSWERS = "room lounge plays and its speaker answers commands";
    private static final String HAS_RAMP = "room lounge plays and has a ramp " + WAKE_KEY + " that liminal started";
    private static final String HAS_PAUSING_RAMP = "room lounge plays and has a ramp " + PAUSING_KEY
        + " whose pause has begun";
    private static final String HAS_NO_RAMP = "room lounge plays and has no ramp";
    private static final String ROOM_RAMPING = "room lounge plays and a ramp runs on it";
    private static final String ROOM_STRUGGLING = "room lounge plays and a ramp runs on it whose last point failed";
    private static final String ROOM_NOT_RAMPING = "room lounge plays and no ramp runs on it";
    private static final String ROOM_PAUSED = "room lounge's ramp was cancelled by a pause command";
    private static final String ROOM_OFFLINE = "room lounge's ramp was cancelled when its speaker stayed offline";
    private static final String ROOM_FAILED = "room lounge's ramp failed at its pause";
    private static final String ROOM_ENDED = "room lounge's ramp ended with the room paused";

    private static final String LOUNGE = "rooms/lounge";

    private SonosPacts() {
    }

    /**
     * Writes the interactions of the pact into a builder.
     *
     * @param builder the builder, for the consumer {@code liminal} and the provider {@code sonos-service}
     * @return the pact
     */
    static V4Pact pact(PactBuilder builder) {
        // The sleep ramp: from omitted, so the service reads the addressed room's volume; the room pauses at the end.
        PactBodies.postRamp(builder, SLEEP, SPEAKER_ANSWERS, RAMP_PATH, body -> {
            body.stringMatcher("rampKey", PactBodies.RAMP_KEY_REGEX, SLEEP_KEY);
            body.stringValue("curve", "logarithmic");
            body.numberValue("to", 0);
            body.integerType("durationMs", 1_800_000);
            body.booleanValue("thenOff", true);
        });
        // The wake ramp: from the start volume up to the target; the room is already playing at the start volume.
        PactBodies.postRamp(builder, WAKE, SPEAKER_ANSWERS, RAMP_PATH, body -> {
            body.stringMatcher("rampKey", PactBodies.RAMP_KEY_REGEX, WAKE_KEY);
            body.stringValue("curve", "wake");
            body.integerType("from", 10);
            body.integerType("to", 40);
            body.integerType("durationMs", 1_200_000);
        });
        PactBodies.deleteRamp(builder, DELETE, HAS_RAMP, RAMP_PATH, WAKE_KEY);
        PactBodies.deleteRampRefused(builder, DELETE_ENDED, HAS_NO_RAMP, RAMP_PATH, ENDED_KEY, 404, "not-found",
            "no-ramp");
        // A ramp past its commit point can no longer be cancelled; 409 and not 200, so a client that wanted the fade
        // stopped does not read success (D26). liminal treats it as done: the room is pausing anyway.
        PactBodies.deleteRampRefused(builder, DELETE_ENDING, HAS_PAUSING_RAMP, RAMP_PATH, PAUSING_KEY, 409, "conflict",
            "ramp-ending");
        messages(builder);
        return builder.toPact();
    }

    private static void messages(PactBuilder builder) {
        PactBodies.message(builder, RAMPING, ROOM_RAMPING, PactBodies.state("sonos", 1, LOUNGE, data -> {
            reported(data);
            PactBodies.ramp(data, false, false);
        }));
        PactBodies.message(builder, STRUGGLING, ROOM_STRUGGLING, PactBodies.state("sonos", 2, LOUNGE, data -> {
            reported(data);
            PactBodies.ramp(data, false, true);
        }));
        PactBodies.message(builder, NO_RAMP, ROOM_NOT_RAMPING, PactBodies.state("sonos", 3, LOUNGE, data -> {
            reported(data);
            PactBodies.noRamp(data);
        }));
        PactBodies.message(builder, PAUSED, ROOM_PAUSED,
            PactBodies.rampCommand("sonos", 4, LOUNGE, "cancelled", data -> {
                data.stringValue("cancelReason", "paused");
                data.stringMatcher("byCommandId", UUID_REGEX, BY_COMMAND_ID);
            }));
        PactBodies.message(builder, OFFLINE, ROOM_OFFLINE,
            PactBodies.rampCommand("sonos", 5, LOUNGE, "cancelled",
                data -> data.stringValue("cancelReason", "device-offline")));
        PactBodies.message(builder, FAILED, ROOM_FAILED,
            PactBodies.rampCommand("sonos", 6, LOUNGE, "failed", data -> data.object("problem", problem -> {
                problem.stringValue("type", PactBodies.PROBLEM_PREFIX + "device-timeout");
                problem.stringValue("failedStep", "ramp/pause");
            })));
        PactBodies.message(builder, SUCCEEDED, ROOM_ENDED,
            PactBodies.rampCommand("sonos", 7, LOUNGE, "succeeded", data -> { }));
    }

    private static void reported(LambdaDslObject data) {
        data.object("reported", reported -> {
            reported.booleanValue("online", true);
            reported.stringValue("playback", "PLAYING");
            reported.integerType("volume", 20);
        });
    }

    /**
     * Builds the pact again, for a test that reads the messages without running the mock server.
     *
     * @return the pact
     */
    static V4Pact built() {
        return pact(new PactBuilder(CONSUMER, PROVIDER, PactSpecVersion.V4));
    }
}
