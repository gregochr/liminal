package org.gregochr.liminal.session;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.gregochr.liminal.homecontrol.Reported;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A fake sonos-service: rooms, groups, favourites and volume. */
final class FakeSonos extends FakeApi {

    static final class Room {

        boolean online = true;
        boolean muted;
        int volume = 30;
        /** The volume cap, or null if the catalogue names none. */
        Integer cap = 60;
        String playback = "STOPPED";
        String favourite;
        List<String> members;
        String coordinator;
        private String wasPlayback;
        private String wasFavourite;
        private Instant changed = Instant.MIN;
    }

    /** How long after a restart rooms are listed before favourites are. */
    static final Duration FAVOURITES_LATE = Duration.ofSeconds(5);

    /** A transport change shows in the state only with the speaker's event, after the command has ended. */
    private static final Duration EVENT = Duration.ofSeconds(1);

    /** How long after a command's end the state still shows what was there before. */
    Duration eventLag = EVENT;

    /** How long after a restart the favourites are away: the read at start-up may fail (FavouritesCache). */
    Duration favouritesLate = FAVOURITES_LATE;

    Instant favouritesFrom = Instant.MIN;

    final Map<String, Room> rooms = new LinkedHashMap<>();

    FakeSonos(Sim sim, String... keys) throws IOException {
        super(sim);
        for (String key : keys) {
            Room room = new Room();
            room.members = List.of(key);
            room.coordinator = key;
            rooms.put(key, room);
        }
    }

    Room room(String key) {
        return rooms.get(key);
    }

    /** Puts rooms into one group led by the first, as somebody might in the Sonos app. */
    synchronized void group(String... keys) {
        List<String> members = List.of(keys).stream().sorted().toList();
        rooms.forEach((key, room) -> {
            boolean joins = members.contains(key);
            boolean leaves = !joins && room.members.stream().anyMatch(members::contains);
            if (leaves || joins && !room.members.equals(members)) {
                cancel("rooms/" + key, "external-change");
            }
        });
        rooms.forEach((key, room) -> {
            if (members.contains(key)) {
                room.members = members;
                room.coordinator = keys[0];
            } else if (room.members.stream().anyMatch(members::contains)) {
                room.members = room.members.stream().filter(member -> !members.contains(member)).toList();
                room.coordinator = room.members.contains(room.coordinator) ? room.coordinator : room.members.get(0);
            }
        });
    }

    @Override
    synchronized void restart() {
        super.restart();
        favouritesFrom = sim.clock.instant().plus(favouritesLate);
    }

    /** Music as somebody left it: playing this favourite to these rooms. */
    synchronized void playing(String favourite, int volume, String... keys) {
        group(keys);
        for (String key : keys) {
            rooms.get(key).playback = "PLAYING";
            rooms.get(key).favourite = favourite;
            rooms.get(key).volume = volume;
        }
    }

    @Override
    List<String> resources() {
        return rooms.keySet().stream().map(key -> "rooms/" + key).toList();
    }

    @Override
    String home() {
        return "household/home";
    }

    /** A member reports its coordinator's playback and favourite: sonos-service's {@code StateProjector.room}. */
    @Override
    Reported reported(String resource) {
        Room room = rooms.get(resource.substring("rooms/".length()));
        Room lead = rooms.get(room.coordinator);
        boolean stale = sim.clock.instant().isBefore(lead.changed.plus(eventLag));
        String favourite = favouritesAway() ? null : stale ? lead.wasFavourite : lead.favourite;
        return new Reported(room.online, false, stale ? lead.wasPlayback : lead.playback, room.members,
            room.coordinator, favourite, room.volume, room.muted, false, null, null, null);
    }

    /**
     * A command to an offline room fails. A transport command also needs the room's coordinator, unless it is a play
     * that names {@code members}: sonos-service's {@code SonosCommands.available}. A regroup then tells a
     * coordinator's unlisted members to leave, and fails at an offline one: {@code PlayWrites.regroup}. A ramp with a
     * {@code startAt} in the past needs {@code from}: {@code RampValidation}.
     */
    private boolean favouritesAway() {
        return sim.clock.instant().isBefore(favouritesFrom);
    }

    /** A command changes what a room plays; the state shows it a moment later. */
    private void changing(Room room) {
        if (!sim.clock.instant().isBefore(room.changed.plus(eventLag))) {
            room.wasPlayback = room.playback;
            room.wasFavourite = room.favourite;
        }
        room.changed = sim.clock.instant();
    }

    @Override
    Answer refuse(String method, String resource, String rest, JsonNode body) {
        String key = resource.substring("rooms/".length());
        Room room = rooms.get(key);
        boolean play = rest.startsWith("favourites/");
        List<String> needed = new ArrayList<>(List.of(key));
        if (play && body.has("members")) {
            body.get("members").forEach(member -> needed.add(member.asString()));
            if (key.equals(room.coordinator)) {
                needed.addAll(room.members);
            }
        } else if (play || "pause".equals(rest)) {
            needed.add(room.coordinator);
        }
        if (!needed.stream().allMatch(one -> rooms.get(one).online)) {
            return Answer.problem(503, false, "device-offline", null);
        }
        if ("ramp".equals(rest) && "POST".equals(method) && body.has("startAt") && !body.has("from")
                && Instant.parse(body.get("startAt").asString()).isBefore(sim.clock.instant())) {
            return Answer.problem(400, false, "invalid-request", null);
        }
        return null;
    }

    @Override
    void write(String resource, FakeRamp ramp, Instant now) {
        Room room = rooms.get(resource.substring("rooms/".length()));
        if (stoppedFromOutside(room, ramp)) {
            // A pause or another source that no command asked for: nobody is named (SonosRampWatch).
            cancel(resource, "paused");
            return;
        }
        BigDecimal seen = BigDecimal.valueOf(room.volume);
        if (ramp.written != null && ramp.written.compareTo(seen) != 0) {
            // Somebody else has moved it: the ramp goes on from there, as SonosRampWatch rebases it.
            ramp.durationMs = Math.max(1, Duration.between(now, ramp.endAt()).toMillis());
            ramp.startAt = now;
            ramp.from = seen;
        }
        if (now.isBefore(ramp.startAt)) {
            return;
        }
        int level = ramp.level(seen, now).setScale(0, RoundingMode.HALF_UP).intValue();
        room.members.forEach(member -> setVolume(member, level));
        ramp.written = BigDecimal.valueOf(room.volume);
    }

    private boolean stoppedFromOutside(Room room, FakeRamp ramp) {
        Room lead = rooms.get(room.coordinator);
        boolean playing = "PLAYING".equals(lead.playback) || "TRANSITIONING".equals(lead.playback);
        if (ramp.source == null) {
            ramp.source = playing ? String.valueOf(lead.favourite) : null;
            return false;
        }
        return room.online && lead.online && (!playing || !ramp.source.equals(String.valueOf(lead.favourite)));
    }

    @Override
    boolean relative(String rest) {
        return "pause".equals(rest) || rest.startsWith("favourites");
    }

    @Override
    Runnable command(String method, String resource, String rest, JsonNode body) {
        String key = resource.substring("rooms/".length());
        if (rest.startsWith("favourites/")) {
            return () -> play(key, rest.substring("favourites/".length()), body);
        }
        return switch (rest) {
            case "pause" -> () -> pause(key);
            case "unmute" -> () -> {
                rooms.get(key).muted = false;
                done.add("unmute " + key);
            };
            case "volume" -> () -> {
                setVolume(key, body.get("volume").asInt());
                cancelGroup(key, "overridden");
                done.add("volume " + key + " " + rooms.get(key).volume);
            };
            default -> throw new AssertionError("Not a command: " + method + " " + resource + " " + rest);
        };
    }

    private void play(String key, String favourite, JsonNode body) {
        List<String> members = new ArrayList<>();
        if (body.has("members")) {
            members.add(key);
            body.get("members").forEach(member -> members.add(member.asString()));
            group(members.toArray(String[]::new));
        } else {
            // Without members it plays into the group as it is; a dead speaker in it hears nothing.
            rooms.get(key).members.stream().filter(member -> rooms.get(member).online).forEach(members::add);
        }
        for (String member : members) {
            Room room = rooms.get(member);
            changing(room);
            room.playback = "PLAYING";
            room.favourite = favourite;
            if (body.has("volume")) {
                setVolume(member, body.get("volume").asInt());
            }
        }
        if (body.has("volume")) {
            cancelGroup(key, "overridden");
        }
        done.add("play " + key + " " + members + (body.has("volume") ? " " + body.get("volume").asInt() : ""));
    }

    private void pause(String key) {
        cancelGroup(key, "paused");
        for (String member : rooms.get(key).members) {
            changing(rooms.get(member));
            rooms.get(member).playback = "PAUSED";
        }
        done.add("pause " + key);
    }

    private void setVolume(String key, int volume) {
        Integer cap = rooms.get(key).cap;
        rooms.get(key).volume = cap == null ? volume : Math.min(volume, cap);
    }

    private void cancelGroup(String key, String reason) {
        rooms.get(key).members.forEach(member -> cancel("rooms/" + member, reason));
    }

    @Override
    void rampInstalled(String resource, FakeRamp ramp) {
        write(resource, ramp, sim.clock.instant());
    }

    @Override
    void rampEnded(String resource, FakeRamp ramp) {
        String key = resource.substring("rooms/".length());
        rooms.get(key).members.forEach(member -> {
            setVolume(member, ramp.to.intValue());
            if (ramp.thenOff) {
                rooms.get(member).playback = "PAUSED";
            }
        });
        done.add("ramp-end " + resource);
    }

    @Override
    ObjectNode catalogue() {
        ObjectNode body = JSON.createObjectNode();
        ArrayNode list = body.putArray("rooms");
        rooms.forEach((key, room) -> list.addObject().put("key", key).put("volumeCap", room.cap));
        ArrayNode favourites = body.putArray("favourites");
        if (!favouritesAway()) {
            List.of("radio_one", "radio_two").forEach(key -> favourites.addObject().put("key", key));
        }
        return body;
    }
}
