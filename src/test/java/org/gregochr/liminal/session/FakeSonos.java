package org.gregochr.liminal.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.gregochr.liminal.homecontrol.Reported;

import java.io.IOException;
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
    }

    final Map<String, Room> rooms = new LinkedHashMap<>();

    FakeSonos(Sim sim, String... keys) throws IOException {
        super(sim);
        for (String key : keys) {
            Room room = new Room();
            room.members = List.of(key);
            rooms.put(key, room);
        }
    }

    Room room(String key) {
        return rooms.get(key);
    }

    /** Puts rooms into one group, as somebody might in the Sonos app. */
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
            } else if (room.members.stream().anyMatch(members::contains)) {
                room.members = room.members.stream().filter(member -> !members.contains(member)).toList();
            }
        });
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
    Reported reported(String resource) {
        Room room = rooms.get(resource.substring("rooms/".length()));
        String coordinator = room.members == null ? null : room.members.get(0);
        return new Reported(room.online, false, room.playback, room.members, coordinator, room.favourite, room.volume,
            room.muted, false, null, null, null);
    }

    /** A command to an offline room fails, and so does a regroup that must move an offline one. */
    @Override
    Answer refuse(String method, String resource, String rest, JsonNode body) {
        String key = resource.substring("rooms/".length());
        List<String> needed = new ArrayList<>(List.of(key));
        if (rest.startsWith("favourites/") && body.has("members")) {
            body.get("members").forEach(member -> needed.add(member.asText()));
            needed.addAll(rooms.get(key).members);
        }
        return needed.stream().allMatch(room -> rooms.get(room).online)
            ? null : Answer.problem(503, false, "device-offline", null);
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
            body.get("members").forEach(member -> members.add(member.asText()));
            group(members.toArray(String[]::new));
        } else {
            // Without members it plays into the group as it is; a dead speaker in it hears nothing.
            rooms.get(key).members.stream().filter(member -> rooms.get(member).online).forEach(members::add);
        }
        for (String member : members) {
            Room room = rooms.get(member);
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
        for (String member : rooms.get(key).members) {
            rooms.get(member).playback = "PAUSED";
        }
        cancelGroup(key, "paused");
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
        if (ramp.from != null) {
            rooms.get(resource.substring("rooms/".length())).members
                .forEach(member -> setVolume(member, ramp.from.intValue()));
        }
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
        body.putArray("favourites");
        return body;
    }
}
