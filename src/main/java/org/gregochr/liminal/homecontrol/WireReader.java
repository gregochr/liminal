package org.gregochr.liminal.homecontrol;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads the services' JSON tolerantly: members it does not know are ignored, and a wrong type reads as absent. */
final class WireReader {

    /** The largest answer read; a larger one is treated as one that cannot be read. */
    static final int LARGEST_BODY = 1_048_576;

    private WireReader() {
    }

    /**
     * Reads an answer's body, never holding more than the limit.
     *
     * @return the JSON, or a missing node if there is none, it cannot be read, or it is too large
     */
    static JsonNode body(InputStream body) {
        try {
            byte[] bytes = body.readNBytes(LARGEST_BODY + 1);
            // An empty body reads as a missing node too.
            return bytes.length > LARGEST_BODY ? MissingNode.getInstance() : HomeControlHttp.JSON.readTree(bytes);
        } catch (IOException | JacksonException e) {
            return MissingNode.getInstance();
        }
    }

    static String text(JsonNode parent, String name) {
        // Only a textual node has a text value: anything else, a missing member included, is null.
        return parent.path(name).stringValue(null);
    }

    static Boolean bool(JsonNode parent, String name) {
        JsonNode value = parent.path(name);
        return value.isBoolean() ? value.booleanValue() : null;
    }

    static Integer integer(JsonNode parent, String name) {
        JsonNode value = parent.path(name);
        return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : null;
    }

    static BigDecimal decimal(JsonNode parent, String name) {
        JsonNode value = parent.path(name);
        return value.isNumber() ? value.decimalValue() : null;
    }

    static Instant instant(JsonNode parent, String name) {
        String value = text(parent, name);
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static List<String> texts(JsonNode parent, String name) {
        JsonNode array = parent.path(name);
        if (!array.isArray()) {
            return null;
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : array) {
            if (item.isString()) {
                values.add(item.stringValue());
            }
        }
        return values;
    }

    /**
     * Reads the {@code resources} object of a state read or a snapshot.
     *
     * @param resources the object
     * @return the states by path, or null if it is not an object
     */
    static Map<String, ResourceState> resources(JsonNode resources) {
        if (!resources.isObject()) {
            return null;
        }
        Map<String, ResourceState> states = new LinkedHashMap<>();
        resources.properties().forEach(entry -> states.put(entry.getKey(), resource(entry.getValue())));
        return states;
    }

    static ResourceState resource(JsonNode state) {
        JsonNode reported = state.path("reported");
        return new ResourceState(reported(reported), text(state, "pendingCommandId"), ramp(state.path("ramp")));
    }

    private static Reported reported(JsonNode reported) {
        return new Reported(bool(reported, "online"), Boolean.TRUE.equals(bool(reported, "gone")),
            text(reported, "playback"), texts(reported, "members"), text(reported, "coordinator"),
            text(reported, "favourite"), integer(reported, "volume"), bool(reported, "muted"),
            bool(reported, "fixedVolume"), bool(reported, "on"), decimal(reported, "brightness"),
            integer(reported, "mirek"));
    }

    private static RampMember ramp(JsonNode ramp) {
        if (!ramp.isObject()) {
            return null;
        }
        Integer failures = integer(ramp, "failures");
        JsonNode problem = ramp.path("lastProblem");
        return new RampMember(text(ramp, "commandId"), text(ramp, "rampKey"), text(ramp, "curve"),
            decimal(ramp, "from"), decimal(ramp, "to"), integer(ramp, "mirekFrom"), integer(ramp, "mirekTo"),
            ramp.path("durationMs").asLong(0L), instant(ramp, "startAt"), instant(ramp, "endAt"),
            Boolean.TRUE.equals(bool(ramp, "thenOff")), text(ramp, "state"), failures == null ? 0 : failures,
            text(problem, "type"), text(problem, "failedStep"));
    }

    /** A listing's commands, or null if the body is none; an entry with no time is left out. */
    static List<ListedCommand> listed(JsonNode body) {
        JsonNode commands = body == null ? null : body.get("commands");
        if (commands == null || !commands.isArray()) {
            return null;
        }
        List<ListedCommand> listed = new ArrayList<>();
        for (JsonNode entry : commands) {
            Instant at = instant(entry, "finishedAt");
            Instant accepted = at == null ? instant(entry, "enqueuedAt") : at;
            if (accepted != null) {
                listed.add(new ListedCommand(text(entry, "command"), text(entry, "clientId"), text(entry, "status"),
                    accepted));
            }
        }
        return listed;
    }

    static CommandOutcome outcome(JsonNode data) {
        JsonNode problem = data.path("problem");
        return new CommandOutcome(text(data, "commandId"), text(data, "command"), text(data, "status"),
            text(data, "cancelReason"), text(data, "byCommandId"), text(data, "clientId"), text(problem, "type"),
            text(problem, "reason"), text(problem, "failedStep"), instant(data, "finishedAt"));
    }
}
