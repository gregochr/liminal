package org.gregochr.liminal.homecontrol;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads the services' JSON tolerantly: members it does not know are ignored, and a wrong type reads as absent. */
final class WireReader {

    private WireReader() {
    }

    static String text(JsonNode parent, String name) {
        JsonNode value = parent.path(name);
        return value.isTextual() ? value.textValue() : null;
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
            if (item.isTextual()) {
                values.add(item.textValue());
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
        resources.fields().forEachRemaining(entry -> states.put(entry.getKey(), resource(entry.getValue())));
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
            ramp.path("durationMs").asLong(), instant(ramp, "startAt"), instant(ramp, "endAt"),
            Boolean.TRUE.equals(bool(ramp, "thenOff")), text(ramp, "state"), failures == null ? 0 : failures,
            text(problem, "type"), text(problem, "failedStep"));
    }

    static CommandOutcome outcome(JsonNode data) {
        JsonNode problem = data.path("problem");
        return new CommandOutcome(text(data, "commandId"), text(data, "command"), text(data, "status"),
            text(data, "cancelReason"), text(data, "byCommandId"), text(data, "clientId"), text(problem, "type"),
            text(problem, "reason"), text(problem, "failedStep"), instant(data, "finishedAt"));
    }
}
