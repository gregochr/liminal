package org.gregochr.liminal.homecontrol;

import static org.gregochr.liminal.homecontrol.PactBodies.BY_COMMAND_ID;
import static org.gregochr.liminal.homecontrol.PactBodies.SLEEP_KEY;
import static org.gregochr.liminal.homecontrol.PactBodies.UUID_REGEX;
import static org.gregochr.liminal.homecontrol.PactBodies.WAKE_KEY;

import au.com.dius.pact.consumer.dsl.LambdaDslObject;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.V4Pact;

/**
 * What liminal sends to and reads from sonos-service (STEP-9, section 4, "liminal", and STEP-9G, row L1): one pact of
 * fifteen requests and eight messages. The ramp requests are the sleep ramp's start, the wake ramp's start, the
 * restart re-post of the sleep ramp (with a provider-supplied past start) and the pause that ends a ramp (liminal never
 * deletes a Sonos ramp, so there is no DELETE here). The others are what a sleep, a wake and the settings screen need:
 * the catalogue, fresh state, a favourite play, its refusals, unmute, the volume and a command's outcome. The messages
 * are the snapshot, the states a progress display and the "struggling" push read, and the {@code command} events that
 * end a ramp.
 *
 * <p>The provider states are read by {@code SonosExternalPactTest} in home-control's sonos-service.
 */
final class SonosPacts {

    static final String CONSUMER = "liminal";
    static final String PROVIDER = "sonos-service";

    static final String SLEEP = "a sleep ramp of a room that pauses at the end";
    static final String WAKE = "a wake ramp of a room";
    static final String REPOST = "a re-post of the sleep ramp after the service restarted";
    static final String PAUSE = "a pause of a room with a ramp running";

    static final String RAMPING = "a state event for a room with a ramp";
    static final String STRUGGLING = "a state event for a room with a ramp whose last point failed";
    static final String NO_RAMP = "a state event for a room with no ramp";
    static final String PAUSED = "a cancelled ramp command event from a pause command";
    static final String OFFLINE = "a cancelled ramp command event from a speaker that stayed offline";
    static final String FAILED = "a failed ramp command event";
    static final String SUCCEEDED = "a succeeded ramp command event";

    static final String CATALOGUE = "a read of the rooms and favourites";
    static final String STATE = "a read of the state of a room with a ramp";
    static final String STATE_GROUP = "a read of the state of two rooms playing a favourite as one group";
    static final String PLAY_ALONE = "a play of a radio favourite on one room alone";
    static final String PLAY_GROUP = "a play of a radio favourite on two rooms at a volume";
    static final String PLAY_UNKNOWN = "a play of a favourite the service does not know";
    static final String PLAY_UNPLAYABLE = "a play of a favourite that cannot be played";
    static final String PLAY_OFFLINE = "a play on a room whose speaker is offline";
    static final String UNMUTE = "an unmute of a muted room";
    static final String VOLUME = "a setting of the volume of a room";
    static final String COMMAND = "a read of the outcome of a command";
    static final String LISTING = "a listing of the commands lately sent to a room";
    static final String SNAPSHOT = "a snapshot with a playing grouped room and the household";

    static final String RAMP_PATH = "/v1/rooms/lounge/ramp";
    static final String PAUSE_PATH = "/v1/rooms/lounge/pause";

    /** The room the restart re-post goes to: the mock server tells it from the first sleep post by its path. */
    static final String REPOST_PATH = "/v1/rooms/bed1/ramp";

    private static final String SPEAKER_ANSWERS = "room lounge plays and its speaker answers commands";
    private static final String RESTARTED = "room bed1 plays, its speaker answers commands, and a sleep ramp "
        + "started 20 minutes ago";
    private static final String RAMP_RUNNING = "room lounge plays, its speaker answers commands, and a ramp runs on it";
    private static final String ROOM_RAMPING = "room lounge plays and a ramp runs on it";
    private static final String ROOM_STRUGGLING = "room lounge plays and a ramp runs on it whose last point failed";
    private static final String ROOM_NOT_RAMPING = "room lounge plays and no ramp runs on it";
    private static final String ROOM_PAUSED = "room lounge's ramp was cancelled by a pause command";
    private static final String ROOM_OFFLINE = "room lounge's ramp was cancelled when its speaker stayed offline";
    private static final String ROOM_FAILED = "room lounge's ramp failed at its pause";
    private static final String ROOM_ENDED = "room lounge's ramp ended with the room paused";

    private static final String LOUNGE = "rooms/lounge";

    private static final String CATALOGUE_KNOWN = "the household's catalogue is known";
    private static final String GROUP_PLAYING = "room lounge plays a track in a group with bed1 and the household "
        + "is online";
    private static final String LISTED = "rooms lounge and bed1 answer commands and radio favourite radio_one is "
        + "listed";
    private static final String NOT_LISTED = "rooms lounge and bed1 answer commands and no favourite is listed under "
        + "missing_one";
    private static final String SIGNED_OUT = "room lounge answers commands and favourite signed_out_one cannot be "
        + "played";
    private static final String ASLEEP = "room bed1's speaker is offline";
    private static final String ONE_GROUP = "rooms lounge and bed1 play favourite radio_one as one group, neither "
        + "muted, and the household is online";
    private static final String MUTED = "room lounge is muted and can be unmuted";
    private static final String ON_RECORD = "a succeeded command is on record";

    private static final String PAUSE_LISTED = "another client's pause of room lounge is on record";

    private static final String PLAY_PATH = "/v1/rooms/lounge/favourites/";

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
        // After a restart liminal re-posts the sleep ramp with the state's original startAt and the resolved
        // from (O10).
        // The past instant comes from the provider state ({startAt: now - 20 minutes}).
        PactBodies.postRamp(builder, REPOST, RESTARTED, REPOST_PATH, body -> {
            body.stringMatcher("rampKey", PactBodies.RAMP_KEY_REGEX, SLEEP_KEY);
            body.stringValue("curve", "logarithmic");
            body.integerType("from", 40);
            body.numberValue("to", 0);
            body.integerType("durationMs", 1_800_000);
            body.valueFromProviderState("startAt", "${startAt}", "2026-12-14T22:00:00.000Z");
            body.booleanValue("thenOff", true);
        });
        // liminal never deletes a Sonos ramp: wake snooze and stop and the sleep Stop pause the room, which ends the
        // ramp (cancelled paused).
        PactBodies.postEnd(builder, PAUSE, RAMP_RUNNING, PAUSE_PATH, "pause");
        calls(builder);
        messages(builder);
        return builder.toPact();
    }

    /**
     * The one interaction that asks what an earlier one asks, under another state. It has a pact method of its own,
     * because one mock server cannot tell two identical requests apart.
     *
     * @param builder the builder, for the same consumer and provider
     * @return the pact of that interaction
     */
    static V4Pact groupPact(PactBuilder builder) {
        PactBodies.get(builder, STATE_GROUP, ONE_GROUP, "/v1/state", body -> {
            body.stringValue("service", "sonos");
            body.object("resources", resources -> {
                resources.object(LOUNGE, SonosPacts::loadedGroupRoom);
                resources.object("rooms/bed1", SonosPacts::loadedGroupRoom);
                resources.object("household/home", home -> home.object("reported",
                    reported -> reported.booleanValue("online", true)));
            });
        });
        return builder.toPact();
    }

    private static void calls(PactBuilder builder) {
        PactBodies.get(builder, CATALOGUE, CATALOGUE_KNOWN, "/v1/catalogue", body -> {
            body.eachLike("rooms", room -> {
                room.stringType("key", "lounge");
                room.stringMatcher("id", "[0-9a-f]{16}", "0123456789abcdef");
                room.stringType("name", "Lounge");
                room.integerType("volumeCap", 60);
                room.booleanType("pinned", false);
            });
            body.eachLike("favourites", favourite -> {
                favourite.stringType("key", "radio_one");
                favourite.stringMatcher("id", "[0-9a-f]{16}", "fedcba9876543210");
                favourite.stringType("name", "Radio One");
                favourite.stringType("type", "radio");
                favourite.booleanType("playable", true);
                favourite.booleanType("pinned", false);
            });
        });
        PactBodies.get(builder, STATE, RAMP_RUNNING, "/v1/state", body -> {
            body.stringValue("service", "sonos");
            body.object("resources", resources -> resources.object(LOUNGE, lounge -> {
                reported(lounge);
                lounge.nullValue("pendingCommandId");
                PactBodies.ramp(lounge, false, false);
            }));
        });
        PactBodies.done(builder, PLAY_ALONE, LISTED, "POST", PLAY_PATH + "radio_one", "favourite",
            body -> body.array("members", members -> { }));
        PactBodies.done(builder, PLAY_GROUP, LISTED, "POST", "/v1/rooms/bed1/favourites/radio_one", "favourite",
            body -> {
                body.array("members", members -> members.stringValue("lounge"));
                body.integerType("volume", 10);
            });
        PactBodies.refused(builder, PLAY_UNKNOWN, NOT_LISTED, PLAY_PATH + "missing_one",
            body -> body.array("members", members -> { }),
            new PactBodies.Problem(404, "unknown-resource", null, null, null));
        PactBodies.refused(builder, PLAY_UNPLAYABLE, SIGNED_OUT, PLAY_PATH + "signed_out_one",
            body -> body.array("members", members -> { }),
            new PactBodies.Problem(409, "conflict", "unplayable", "Preference-Applied", "wait"));
        PactBodies.refused(builder, PLAY_OFFLINE, ASLEEP, "/v1/rooms/bed1/favourites/radio_one",
            body -> body.array("members", members -> { }),
            new PactBodies.Problem(503, "device-offline", null, "Retry-After", "5"));
        PactBodies.done(builder, UNMUTE, MUTED, "POST", "/v1/rooms/lounge/unmute", "unmute", null);
        PactBodies.done(builder, VOLUME, SPEAKER_ANSWERS, "PUT", "/v1/rooms/lounge/volume", "set-volume",
            body -> body.integerType("volume", 10));
        PactBodies.getCommand(builder, COMMAND, ON_RECORD, "set-volume");
        PactBodies.listedPause(builder, LISTING, PAUSE_LISTED, LOUNGE);
    }

    private static void messages(PactBuilder builder) {
        PactBodies.message(builder, SNAPSHOT, GROUP_PLAYING, PactBodies.snapshot("sonos", 1, resources -> {
            resources.object("household/home", home -> home.object("reported",
                reported -> reported.booleanValue("online", true)));
            resources.object(LOUNGE, SonosPacts::playingGroup);
        }));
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

    private static void playingGroup(LambdaDslObject room) {
        room.object("reported", reported -> {
            reported.booleanValue("online", true);
            reported.stringValue("playback", "PLAYING");
            reported.array("members", members -> {
                members.stringValue("bed1");
                members.stringValue("lounge");
            });
            reported.integerType("volume", 20);
        });
    }

    /** A room of the group a wake wants: everything its decisions read. */
    private static void loadedGroupRoom(LambdaDslObject room) {
        room.object("reported", reported -> {
            reported.booleanValue("online", true);
            reported.stringValue("playback", "PLAYING");
            reported.array("members", members -> {
                members.stringValue("bed1");
                members.stringValue("lounge");
            });
            reported.stringValue("favourite", "radio_one");
            reported.booleanValue("muted", false);
            reported.integerType("volume", 20);
        });
        room.nullValue("pendingCommandId");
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
        PactBuilder builder = new PactBuilder(CONSUMER, PROVIDER, PactSpecVersion.V4);
        groupPact(builder);
        return pact(builder);
    }
}
