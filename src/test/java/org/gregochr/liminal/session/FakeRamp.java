package org.gregochr.liminal.session;

import com.fasterxml.jackson.databind.JsonNode;
import org.gregochr.liminal.homecontrol.RampMember;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;

/** A ramp as a fake service holds it. */
final class FakeRamp {

    String commandId;
    String key;
    String curve;
    BigDecimal from;
    BigDecimal to;
    Integer mirekFrom;
    Integer mirekTo;
    long durationMs;
    Instant startAt;
    boolean thenOff;
    int failures;
    /** Where it found the level, for a ramp posted without {@code from}. */
    BigDecimal measured;
    /** The level the ramp last wrote, or null before its first write. */
    BigDecimal written;
    /** What played when it was first seen playing, so that a change from outside is noticed. */
    String source;

    static FakeRamp of(String commandId, JsonNode body, Instant now) {
        FakeRamp ramp = new FakeRamp();
        ramp.commandId = commandId;
        ramp.key = body.path("rampKey").asText();
        ramp.curve = body.path("curve").asText();
        ramp.from = body.has("from") ? body.get("from").decimalValue() : null;
        ramp.to = body.get("to").decimalValue();
        ramp.mirekFrom = whole(body, "mirekFrom");
        ramp.mirekTo = whole(body, "mirekTo");
        ramp.durationMs = body.get("durationMs").asLong();
        ramp.startAt = body.has("startAt") ? Instant.parse(body.get("startAt").asText()) : now;
        ramp.thenOff = body.path("thenOff").asBoolean();
        return ramp;
    }

    private static Integer whole(JsonNode body, String name) {
        return body.has(name) ? body.get(name).asInt() : null;
    }

    /** The level its straight line has reached: the curves differ only in between. */
    BigDecimal level(BigDecimal start, Instant now) {
        long run = Math.max(0, Math.min(durationMs, Duration.between(startAt, now).toMillis()));
        if (from == null && measured == null) {
            measured = start;
        }
        BigDecimal first = from == null ? measured : from;
        return first.add(to.subtract(first).multiply(BigDecimal.valueOf(run))
            .divide(BigDecimal.valueOf(durationMs), 2, RoundingMode.HALF_UP));
    }

    Instant endAt() {
        return startAt.plusMillis(durationMs);
    }

    RampMember member() {
        return new RampMember(commandId, key, curve, from == null ? measured : from, to, mirekFrom, mirekTo,
            durationMs, startAt, endAt(), thenOff, "running", failures, null, null);
    }
}
