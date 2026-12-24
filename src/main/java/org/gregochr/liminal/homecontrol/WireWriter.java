package org.gregochr.liminal.homecontrol;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;

/** Writes what is sent to the services: a member that is absent is not sent. */
final class WireWriter {

    private static final DateTimeFormatter MILLIS = new DateTimeFormatterBuilder().appendInstant(3).toFormatter();

    private WireWriter() {
    }

    /** The body of a ramp. */
    static ObjectNode rampBody(RampRequest ramp) {
        ObjectNode body = HomeControlHttp.JSON.createObjectNode();
        body.put("rampKey", ramp.rampKey());
        body.put("curve", ramp.curve());
        put(body, "from", ramp.from());
        body.put("to", ramp.to());
        put(body, "mirekFrom", ramp.mirekFrom());
        put(body, "mirekTo", ramp.mirekTo());
        body.put("durationMs", ramp.durationMs());
        if (ramp.startAt() != null) {
            body.put("startAt", MILLIS.format(ramp.startAt()));
        }
        if (ramp.thenOff()) {
            body.put("thenOff", true);
        }
        return body;
    }

    static void put(ObjectNode body, String name, BigDecimal value) {
        if (value != null) {
            body.put(name, value);
        }
    }

    static void put(ObjectNode body, String name, Integer value) {
        if (value != null) {
            body.put(name, value);
        }
    }
}
