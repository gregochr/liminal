package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import org.assertj.core.api.ThrowingConsumer;

/**
 * What liminal reads from a ramp's events (STEP-9, section 4, "Progress"), asserted on the messages of its pacts: the
 * progress display from {@code reported} and the {@code ramp} member; the "struggling" push from {@code failures}
 * and {@code lastProblem}; "recovered" from {@code failures} back at 0; "failed" and the end of a ramp from its
 * {@code command} event. A message that does not say what liminal reads fails here, in liminal's own build. Each method
 * gives the check for a test to apply to its message, so that the test shows what it asserts.
 */
final class RampReads {

    private RampReads() {
    }

    private static JsonNode data(JsonNode message, String type, String service, String resource) {
        assertThat(message.path("type").asText()).isEqualTo(type);
        assertThat(message.path("service").asText()).isEqualTo(service);
        assertThat(message.path("resource").asText()).isEqualTo(resource);
        assertThat(message.path("epoch").asText()).matches(PactBodies.UUID_REGEX);
        assertThat(message.path("seq").isIntegralNumber()).isTrue();
        return message.path("data");
    }

    /** A state with a ramp that is running and whose points land. */
    static ThrowingConsumer<JsonNode> ramping(String service, String resource) {
        return message -> {
            JsonNode data = data(message, "state", service, resource);
            assertThat(data.path("reported").path("online").asBoolean()).isTrue();
            JsonNode ramp = data.path("ramp");
            assertThat(ramp.isObject()).isTrue();
            assertThat(ramp.path("rampKey").asText()).matches(PactBodies.RAMP_KEY_REGEX);
            assertThat(ramp.path("state").asText()).isIn("scheduled", "running", "ending");
            assertThat(ramp.path("from").isNumber()).isTrue();
            assertThat(ramp.path("to").isNumber()).isTrue();
            assertThat(Instant.parse(ramp.path("endAt").asText()))
                .isAfterOrEqualTo(Instant.parse(ramp.path("startAt").asText()));
            assertThat(ramp.path("failures").asInt()).as("a ramp that is not struggling has 0 failures").isZero();
            assertThat(ramp.has("lastProblem")).isTrue();
            assertThat(ramp.path("lastProblem").isNull()).isTrue();
        };
    }

    /** A state with a ramp whose last point failed: the "struggling" push. */
    static ThrowingConsumer<JsonNode> struggling(String service, String resource) {
        return message -> {
            JsonNode ramp = data(message, "state", service, resource).path("ramp");
            assertThat(ramp.path("failures").asInt()).isPositive();
            assertThat(ramp.path("lastProblem").path("type").asText()).startsWith(PactBodies.PROBLEM_PREFIX);
        };
    }

    /** A state with no ramp: the member is there, and null. */
    static ThrowingConsumer<JsonNode> noRamp(String service, String resource) {
        return message -> {
            JsonNode data = data(message, "state", service, resource);
            assertThat(data.has("ramp")).as("a state always carries its ramp member").isTrue();
            assertThat(data.path("ramp").isNull()).isTrue();
        };
    }

    /** A ramp's {@code cancelled} outcome, with the reason and, where a command caused it, that command's id. */
    static ThrowingConsumer<JsonNode> cancelled(String service, String resource, String reason, boolean byCommand) {
        return message -> {
            JsonNode data = data(message, "command", service, resource);
            assertThat(data.path("command").asText()).isEqualTo("ramp");
            assertThat(data.path("status").asText()).isEqualTo("cancelled");
            assertThat(data.path("cancelReason").asText()).isEqualTo(reason);
            assertThat(data.has("byCommandId")).isEqualTo(byCommand);
            assertThat(data.path("clientId").asText()).isEqualTo(PactBodies.CLIENT);
        };
    }

    /** A ramp that failed, with the problem and the step that failed. */
    static ThrowingConsumer<JsonNode> failed(String service, String resource, String step) {
        return message -> {
            JsonNode data = data(message, "command", service, resource);
            assertThat(data.path("command").asText()).isEqualTo("ramp");
            assertThat(data.path("status").asText()).isEqualTo("failed");
            assertThat(data.path("problem").path("type").asText()).startsWith(PactBodies.PROBLEM_PREFIX);
            assertThat(data.path("problem").path("failedStep").asText()).isEqualTo(step);
            assertThat(data.has("cancelReason")).isFalse();
        };
    }

    /** A ramp whose end landed. */
    static ThrowingConsumer<JsonNode> succeeded(String service, String resource) {
        return message -> {
            JsonNode data = data(message, "command", service, resource);
            assertThat(data.path("command").asText()).isEqualTo("ramp");
            assertThat(data.path("status").asText()).isEqualTo("succeeded");
            assertThat(Instant.parse(data.path("finishedAt").asText())).isNotNull();
        };
    }
}
