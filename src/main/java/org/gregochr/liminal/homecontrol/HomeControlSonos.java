package org.gregochr.liminal.homecontrol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpMethod;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** The calls liminal makes to sonos-service. */
public final class HomeControlSonos implements ServiceReads {

    private static final String ROOM = "/v1/rooms/{room}";

    private final HomeControlHttp http;

    /**
     * A client with the usual timeouts.
     *
     * @param baseUrl the service's address
     */
    public HomeControlSonos(URI baseUrl) {
        this(baseUrl, Timeouts.DEFAULT);
    }

    /**
     * A client.
     *
     * @param baseUrl the service's address
     * @param timeouts how long a call may take
     */
    public HomeControlSonos(URI baseUrl, Timeouts timeouts) {
        this.http = new HomeControlHttp(baseUrl, timeouts);
    }

    /**
     * Reads the rooms and favourites.
     *
     * @return the catalogue, or empty if it could not be read
     */
    public Optional<SonosCatalogue> catalogue() {
        return http.get("/v1/catalogue", body -> {
            if (!body.path("rooms").isArray() || !body.path("favourites").isArray()) {
                return null;
            }
            List<SonosCatalogue.Room> rooms = new ArrayList<>();
            for (JsonNode room : body.path("rooms")) {
                rooms.add(new SonosCatalogue.Room(WireReader.text(room, "key"), WireReader.text(room, "id"),
                    WireReader.text(room, "name"), WireReader.integer(room, "volumeCap"),
                    Boolean.TRUE.equals(WireReader.bool(room, "pinned"))));
            }
            List<SonosCatalogue.Favourite> favourites = new ArrayList<>();
            for (JsonNode favourite : body.path("favourites")) {
                favourites.add(new SonosCatalogue.Favourite(WireReader.text(favourite, "key"),
                    WireReader.text(favourite, "id"), WireReader.text(favourite, "name"),
                    WireReader.text(favourite, "type"),
                    Boolean.TRUE.equals(WireReader.bool(favourite, "playable")),
                    Boolean.TRUE.equals(WireReader.bool(favourite, "pinned"))));
            }
            return new SonosCatalogue(rooms, favourites);
        });
    }

    @Override
    public Optional<ServiceState> state() {
        return http.state();
    }

    /** The label this client's own commands carry. */
    public static final String CLIENT = HomeControlHttp.CLIENT_ID;

    /**
     * Reads the commands lately sent to a room, whoever sent them.
     *
     * @param room the room
     * @return them, the newest first, or empty if they could not be read
     */
    public Optional<List<ListedCommand>> commands(String room) {
        return HomeControlHttp.isKey(room) ? http.commands(path(room)) : Optional.empty();
    }

    private static String path(String room) {
        return "rooms/" + room;
    }

    @Override
    public CommandLookup command(String commandId) {
        return http.command(commandId);
    }

    /**
     * Plays a favourite on exactly the room and the members, or into the room's group as it is, setting the volume
     * first if one is given.
     *
     * @param room the room that coordinates
     * @param favourite the favourite's key
     * @param members the other rooms; empty means this room alone, and null leaves the grouping as it is
     * @param volume the volume to set before the audio starts, or null
     * @return the result
     */
    public CommandResult playFavourite(String room, String favourite, List<String> members, Integer volume) {
        if (!HomeControlHttp.isKey(favourite)) {
            return invalidKey();
        }
        ObjectNode body = HomeControlHttp.JSON.createObjectNode();
        if (members != null) {
            ArrayNode array = body.putArray("members");
            members.forEach(array::add);
        }
        WireWriter.put(body, "volume", volume);
        return send(HttpMethod.POST, body, room, "/favourites/{alias}", favourite);
    }

    /**
     * Pauses the room's group.
     *
     * @param room the room
     * @return the result
     */
    public CommandResult pause(String room) {
        return send(HttpMethod.POST, null, room, "/pause");
    }

    /**
     * Unmutes the room's own speaker.
     *
     * @param room the room
     * @return the result
     */
    public CommandResult unmute(String room) {
        return send(HttpMethod.POST, null, room, "/unmute");
    }

    /**
     * Sets the room's volume.
     *
     * @param room the room
     * @param volume 0 to 100
     * @return the result
     */
    public CommandResult setVolume(String room, int volume) {
        ObjectNode body = HomeControlHttp.JSON.createObjectNode().put("volume", volume);
        return send(HttpMethod.PUT, body, room, "/volume");
    }

    /**
     * Starts a ramp.
     *
     * @param room the room
     * @param ramp the ramp
     * @return {@link CommandResult.Done} once it is installed
     */
    public CommandResult startRamp(String room, RampRequest ramp) {
        if (!HomeControlHttp.isKey(room)) {
            return invalidKey();
        }
        return http.command(CommandResults.Kind.RAMP_START, HttpMethod.POST, WireWriter.rampBody(ramp),
            ROOM + "/ramp", room);
    }

    private CommandResult send(HttpMethod method, ObjectNode body, String room, String suffix, Object... more) {
        if (!HomeControlHttp.isKey(room)) {
            return invalidKey();
        }
        Object[] variables = new Object[more.length + 1];
        variables[0] = room;
        System.arraycopy(more, 0, variables, 1, more.length);
        return http.command(CommandResults.Kind.COMMAND, method, body, ROOM + suffix, variables);
    }

    private static CommandResult invalidKey() {
        return new CommandResult.Refused("invalid-key", null);
    }
}
