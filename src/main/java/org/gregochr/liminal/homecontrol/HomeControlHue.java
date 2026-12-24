package org.gregochr.liminal.homecontrol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpMethod;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** The calls liminal makes to hue-service. */
public final class HomeControlHue implements ServiceReads {

    private static final String GROUP = "/v1/{kind}/{key}";

    private final HomeControlHttp http;

    /**
     * A client with the usual timeouts.
     *
     * @param baseUrl the service's address
     */
    public HomeControlHue(URI baseUrl) {
        this(baseUrl, Timeouts.DEFAULT);
    }

    /**
     * A client.
     *
     * @param baseUrl the service's address
     * @param timeouts how long a call may take
     */
    public HomeControlHue(URI baseUrl, Timeouts timeouts) {
        this.http = new HomeControlHttp(baseUrl, timeouts);
    }

    /**
     * Reads the rooms and zones.
     *
     * @return the catalogue, or empty if it could not be read
     */
    public Optional<HueCatalogue> catalogue() {
        return http.get("/v1/catalogue", body -> body.path("rooms").isArray() && body.path("zones").isArray()
            ? new HueCatalogue(groups(body.path("rooms")), groups(body.path("zones"))) : null);
    }

    private static List<HueCatalogue.Group> groups(JsonNode array) {
        List<HueCatalogue.Group> groups = new ArrayList<>();
        for (JsonNode group : array) {
            List<String> lights = WireReader.texts(group, "lights");
            groups.add(new HueCatalogue.Group(WireReader.text(group, "key"), WireReader.text(group, "id"),
                WireReader.text(group, "name"), lights == null ? List.of() : lights,
                Boolean.TRUE.equals(WireReader.bool(group, "pinned"))));
        }
        return groups;
    }

    @Override
    public Optional<ServiceState> state() {
        return http.state();
    }

    @Override
    public CommandLookup command(String commandId) {
        return http.command(commandId);
    }

    /**
     * Sets the group's lights at once.
     *
     * @param group the room or zone
     * @param light what to set
     * @return the result
     */
    public CommandResult setLight(HueGroup group, LightRequest light) {
        ObjectNode body = HomeControlHttp.JSON.createObjectNode();
        if (light.on() != null) {
            body.put("on", light.on());
        }
        HomeControlHttp.put(body, "brightness", light.brightness());
        HomeControlHttp.put(body, "mirek", light.mirek());
        HomeControlHttp.put(body, "transitionMs", light.transitionMs());
        return send(CommandResults.Kind.COMMAND, HttpMethod.PUT, body, group, "/light");
    }

    /**
     * Turns the group off.
     *
     * @param group the room or zone
     * @return the result
     */
    public CommandResult off(HueGroup group) {
        return send(CommandResults.Kind.COMMAND, HttpMethod.POST, null, group, "/off");
    }

    /**
     * Starts a ramp.
     *
     * @param group the room or zone
     * @param ramp the ramp
     * @return {@link CommandResult.Done} once it is installed
     */
    public CommandResult startRamp(HueGroup group, RampRequest ramp) {
        return send(CommandResults.Kind.RAMP_START, HttpMethod.POST, HomeControlHttp.rampBody(ramp), group, "/ramp");
    }

    /**
     * Cancels the group's ramp with this key; a ramp that is not there, or is already ending, counts as done.
     *
     * @param group the room or zone
     * @param rampKey the key
     * @return the result
     */
    public CommandResult deleteRamp(HueGroup group, String rampKey) {
        return http.command(CommandResults.Kind.RAMP_DELETE, HttpMethod.DELETE, null, GROUP + "/ramp?rampKey={ramp}",
            group.kind(), group.key(), rampKey);
    }

    private CommandResult send(CommandResults.Kind kind, HttpMethod method, ObjectNode body, HueGroup group,
            String suffix) {
        return http.command(kind, method, body, GROUP + suffix, group.kind(), group.key());
    }
}
