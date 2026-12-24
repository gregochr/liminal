package org.gregochr.liminal.homecontrol;

import static org.gregochr.liminal.homecontrol.PactBodies.BY_COMMAND_ID;
import static org.gregochr.liminal.homecontrol.PactBodies.DUSK_KEY;
import static org.gregochr.liminal.homecontrol.PactBodies.ENDED_KEY;
import static org.gregochr.liminal.homecontrol.PactBodies.UUID_REGEX;
import static org.gregochr.liminal.homecontrol.PactBodies.WAKE_KEY;

import au.com.dius.pact.consumer.dsl.LambdaDslObject;
import au.com.dius.pact.consumer.dsl.PactDslJsonRootValue;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;

/**
 * What liminal sends to and reads from hue-service (STEP-9, section 4, "liminal", and STEP-9G, row L1): one pact of
 * ten requests and eight messages. The ramp requests are the dusk fade's start, the wake ramp's start, the restart
 * re-post (to a zone, with a provider-supplied past start), the cancel of a wake ramp (with the 404 that means the
 * ramp had already ended) and the off that ends a dusk fade. The others are the catalogue, fresh state, the light and
 * a command's outcome. The messages are the snapshot, the states a progress display and the "struggling" push read,
 * and the {@code command} events that end a ramp.
 *
 * <p>The provider states are read by {@code HueExternalPactTest} in home-control's hue-service.
 */
final class HuePacts {

    static final String CONSUMER = "liminal";
    static final String PROVIDER = "hue-service";

    static final String DUSK = "a dusk fade of a room that ends off";
    static final String WAKE = "a wake ramp of a room";
    static final String REPOST = "a re-post of the dusk fade after the service restarted";
    static final String DELETE = "a cancel of a wake ramp";
    static final String DELETE_ENDED = "a cancel of a wake ramp that had already ended";
    static final String OFF = "an off of a room with a dusk fade running";

    static final String RAMPING = "a state event for a room with a ramp";
    static final String STRUGGLING = "a state event for a room with a ramp whose last point failed";
    static final String NO_RAMP = "a state event for a room with no ramp";
    static final String OVERRIDDEN = "a cancelled ramp command event from a later lighting command";
    static final String EXTERNAL = "a cancelled ramp command event from a change made outside the service";
    static final String FAILED = "a failed ramp command event";
    static final String SUCCEEDED = "a succeeded ramp command event";

    static final String CATALOGUE = "a read of the rooms and zones";
    static final String STATE = "a read of the state of a room with a dusk fade";
    static final String LIGHT = "a setting of the light of a room";
    static final String COMMAND = "a read of the outcome of a command";
    static final String SNAPSHOT = "a snapshot with a lit room, a zone showing a scene and the bridge";

    static final String RAMP_PATH = "/v1/rooms/lounge/ramp";

    static final String OFF_PATH = "/v1/rooms/lounge/off";

    /** The zone the restart re-post goes to (the zones path), which also tells it from the first post by path. */
    static final String ZONE_RAMP_PATH = "/v1/zones/guest_room/ramp";

    private static final String BRIDGE_ANSWERS = "room lounge is on the bridge and the bridge answers commands";
    private static final String RESTARTED = "zone guest_room is on the bridge, the bridge answers commands, and a dusk "
        + "fade started 20 minutes ago";
    private static final String DUSK_RUNNING = "room lounge is on the bridge, the bridge answers commands, and a dusk "
        + "fade runs on it";
    private static final String HAS_RAMP = "room lounge has a ramp " + WAKE_KEY + " that liminal started";
    private static final String HAS_NO_RAMP = "room lounge has no ramp";
    private static final String ROOM_RAMPING = "room lounge is on and a ramp runs on it";
    private static final String ROOM_STRUGGLING = "room lounge is on and a ramp runs on it whose last point failed";
    private static final String ROOM_NOT_RAMPING = "room lounge is on and no ramp runs on it";
    private static final String ROOM_OVERRIDDEN = "room lounge's ramp was cancelled by a later lighting command";
    private static final String ROOM_CHANGED = "room lounge's ramp was cancelled by a change from outside";
    private static final String ROOM_FAILED = "room lounge's ramp failed at its end";
    private static final String ROOM_ENDED = "room lounge's ramp ended with the lights off";

    private static final String LOUNGE = "rooms/lounge";

    private static final String CATALOGUE_KNOWN = "the bridge's catalogue is known";
    private static final String LIT = "room lounge is on, zone guest_room shows scene guest_room_relax and the "
        + "bridge is online";
    private static final String ON_RECORD = "a succeeded command is on record";

    private HuePacts() {
    }

    /**
     * Writes the interactions of the pact into a builder.
     *
     * @param builder the builder, for the consumer {@code liminal} and the provider {@code hue-service}
     * @return the pact
     */
    static V4Pact pact(PactBuilder builder) {
        // The dusk fade: from omitted, so the service reads the room's brightness (OD3); it ends off (OD4).
        PactBodies.postRamp(builder, DUSK, BRIDGE_ANSWERS, RAMP_PATH, body -> {
            body.stringMatcher("rampKey", PactBodies.RAMP_KEY_REGEX, DUSK_KEY);
            body.stringValue("curve", "cubic");
            body.numberValue("to", 0);
            body.integerType("mirekFrom", 222);
            body.integerType("mirekTo", 500);
            body.integerType("durationMs", 2_100_000);
            body.booleanValue("thenOff", true);
        });
        // The wake ramp: from the start brightness up to the target, gliding (O3).
        PactBodies.postRamp(builder, WAKE, BRIDGE_ANSWERS, RAMP_PATH, body -> {
            body.stringMatcher("rampKey", PactBodies.RAMP_KEY_REGEX, WAKE_KEY);
            body.stringValue("curve", "wake");
            body.numberType("from", 10);
            body.numberType("to", 60);
            body.integerType("durationMs", 1_800_000);
        });
        // After a restart liminal re-posts to a zone with the state's original startAt and the resolved from and
        // mirekFrom; a startAt in the past must carry both (O10). The past instant comes from the provider state
        // ({startAt: now - 20 minutes}), because the service refuses one more than 4 hours behind its real clock.
        PactBodies.postRamp(builder, REPOST, RESTARTED, ZONE_RAMP_PATH, body -> {
            body.stringMatcher("rampKey", PactBodies.RAMP_KEY_REGEX, DUSK_KEY);
            body.stringValue("curve", "cubic");
            body.decimalType("from", 60.0);
            body.numberValue("to", 0);
            body.integerType("mirekFrom", 222);
            body.integerType("mirekTo", 500);
            body.integerType("durationMs", 2_100_000);
            body.valueFromProviderState("startAt", "${startAt}", "2026-12-14T22:00:00.000Z");
            body.booleanValue("thenOff", true);
        });
        PactBodies.deleteRamp(builder, DELETE, HAS_RAMP, RAMP_PATH, WAKE_KEY);
        PactBodies.deleteRampRefused(builder, DELETE_ENDED, HAS_NO_RAMP, RAMP_PATH, ENDED_KEY,
            new PactBodies.Problem(404, "not-found", "no-ramp", null, null));
        // Sleep's Stop: an off overrides the dusk fade and ends it.
        PactBodies.postEnd(builder, OFF, DUSK_RUNNING, OFF_PATH, "off");
        calls(builder);
        messages(builder);
        return builder.toPact();
    }

    private static void calls(PactBuilder builder) {
        PactBodies.get(builder, CATALOGUE, CATALOGUE_KNOWN, "/v1/catalogue", body -> {
            body.eachLike("rooms", HuePacts::group);
            body.eachLike("zones", HuePacts::group);
        });
        PactBodies.get(builder, STATE, DUSK_RUNNING, "/v1/state", body -> {
            body.stringValue("service", "hue");
            body.object("resources", resources -> resources.object(LOUNGE, lounge -> {
                lounge.object("reported", reported -> {
                    reported.booleanType("online", true);
                    reported.booleanType("on", true);
                    reported.numberType("brightness", 40.0);
                });
                lounge.nullValue("pendingCommandId");
                PactBodies.ramp(lounge, true, false);
            }));
        });
        PactBodies.done(builder, LIGHT, BRIDGE_ANSWERS, "PUT", "/v1/rooms/lounge/light", "light",
            body -> body.numberType("brightness", 40.0));
        PactBodies.getCommand(builder, COMMAND, ON_RECORD, "light");
    }

    private static void group(LambdaDslObject group) {
        group.stringType("key", "lounge");
        group.stringMatcher("id", "[0-9a-f]{16}", "0123456789abcdef");
        group.stringType("name", "Lounge");
        group.eachLike("lights", PactDslJsonRootValue.stringType("lounge_lamp"));
        group.booleanType("pinned", false);
    }

    private static void messages(PactBuilder builder) {
        PactBodies.message(builder, SNAPSHOT, LIT, PactBodies.snapshot("hue", 1, resources -> {
            resources.object("bridge/home", home -> home.object("reported",
                reported -> reported.booleanValue("online", true)));
            resources.object(LOUNGE, HuePacts::reported);
            resources.object("zones/guest_room", zone -> zone.object("reported", reported -> {
                reported.booleanValue("online", true);
                reported.stringValue("activeScene", "guest_room_relax");
            }));
        }));
        PactBodies.message(builder, RAMPING, ROOM_RAMPING, PactBodies.state("hue", 1, LOUNGE, data -> {
            reported(data);
            PactBodies.ramp(data, true, false);
        }));
        PactBodies.message(builder, STRUGGLING, ROOM_STRUGGLING, PactBodies.state("hue", 2, LOUNGE, data -> {
            reported(data);
            PactBodies.ramp(data, true, true);
        }));
        PactBodies.message(builder, NO_RAMP, ROOM_NOT_RAMPING, PactBodies.state("hue", 3, LOUNGE, data -> {
            reported(data);
            PactBodies.noRamp(data);
        }));
        PactBodies.message(builder, OVERRIDDEN, ROOM_OVERRIDDEN,
            PactBodies.rampCommand("hue", 4, LOUNGE, "cancelled", data -> {
                data.stringValue("cancelReason", "overridden");
                data.stringMatcher("byCommandId", UUID_REGEX, BY_COMMAND_ID);
            }));
        PactBodies.message(builder, EXTERNAL, ROOM_CHANGED,
            PactBodies.rampCommand("hue", 5, LOUNGE, "cancelled",
                data -> data.stringValue("cancelReason", "external-change")));
        PactBodies.message(builder, FAILED, ROOM_FAILED,
            PactBodies.rampCommand("hue", 6, LOUNGE, "failed", data -> data.object("problem", problem -> {
                problem.stringValue("type", PactBodies.PROBLEM_PREFIX + "device-timeout");
                problem.stringValue("failedStep", "ramp/end");
            })));
        PactBodies.message(builder, SUCCEEDED, ROOM_ENDED,
            PactBodies.rampCommand("hue", 7, LOUNGE, "succeeded", data -> { }));
    }

    private static void reported(LambdaDslObject data) {
        data.object("reported", reported -> {
            reported.booleanValue("online", true);
            reported.booleanValue("on", true);
            reported.numberType("brightness", 40.0);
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
