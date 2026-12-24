package org.gregochr.liminal.session;

import java.io.UncheckedIOException;
import java.io.IOException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;

import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;

/** A resource's state as a service writes it. */
final class StateJson {

    private static final DateTimeFormatter MILLIS = new DateTimeFormatterBuilder().appendInstant(3).toFormatter();

    private StateJson() {
    }

    static ObjectNode of(ResourceState state) {
        ObjectNode json = FakeApi.JSON.createObjectNode();
        json.set("reported", state.reported() == null ? json.nullNode() : reported(state.reported()));
        json.putNull("desired");
        json.put("pendingCommandId", state.pendingCommandId());
        json.set("ramp", state.ramp() == null ? json.nullNode() : ramp(state.ramp()));
        return json;
    }

    private static ObjectNode reported(Reported reported) {
        ObjectNode json = FakeApi.JSON.createObjectNode();
        json.put("online", reported.online());
        json.put("playback", reported.playback());
        if (reported.members() != null) {
            ArrayNode members = json.putArray("members");
            reported.members().forEach(members::add);
        }
        json.put("coordinator", reported.coordinator());
        json.put("favourite", reported.favourite());
        json.put("volume", reported.volume());
        json.put("muted", reported.muted());
        json.put("on", reported.on());
        json.put("brightness", reported.brightness());
        return json;
    }

    private static ObjectNode ramp(RampMember ramp) {
        ObjectNode json = FakeApi.JSON.createObjectNode();
        json.put("commandId", ramp.commandId());
        json.put("rampKey", ramp.rampKey());
        json.put("curve", ramp.curve());
        json.put("from", ramp.from());
        json.put("to", ramp.to());
        json.put("mirekFrom", ramp.mirekFrom());
        json.put("mirekTo", ramp.mirekTo());
        json.put("durationMs", ramp.durationMs());
        json.put("startAt", MILLIS.format(ramp.startAt()));
        json.put("endAt", MILLIS.format(ramp.endAt()));
        json.put("thenOff", ramp.thenOff());
        json.put("state", ramp.state());
        json.put("failures", ramp.failures());
        json.putNull("lastProblem");
        return json;
    }

    static JsonNode read(String body) {
        try {
            return body.isEmpty() ? FakeApi.JSON.createObjectNode() : FakeApi.JSON.readTree(body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
