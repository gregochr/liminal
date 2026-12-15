package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

/**
 * What liminal reads from a ramp's events (STEP-9, section 4, "Progress"), asserted on the messages of its pacts: the
 * progress display from {@code reported} and the {@code ramp} member; the "struggling" push from {@code failures}
 * and {@code lastProblem}; "recovered" from {@code failures} back at 0; "failed" and the end of a ramp from its
 * {@code command} event. A message that does not say what liminal reads fails here, in liminal's own build.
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
    static void ramping(JsonNode message, String service, String resource) {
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
    }

    /** A state with a ramp whose last point failed: the "struggling" push. */
    static void struggling(JsonNode message, String service, String resource) {
        JsonNode ramp = data(message, "state", service, resource).path("ramp");
        assertThat(ramp.path("failures").asInt()).isPositive();
        assertThat(ramp.path("lastProblem").path("type").asText()).startsWith(PactBodies.PROBLEM_PREFIX);
    }

    /** A state with no ramp: the member is there, and null. */
    static void noRamp(JsonNode message, String service, String resource) {
        JsonNode data = data(message, "state", service, resource);
        assertThat(data.has("ramp")).as("a state always carries its ramp member").isTrue();
        assertThat(data.path("ramp").isNull()).isTrue();
    }

    /** A ramp's {@code cancelled} outcome, with the reason and, where a command caused it, that command's id. */
    static void cancelled(JsonNode message, String service, String resource, String reason, boolean byCommand) {
        JsonNode data = data(message, "command", service, resource);
        assertThat(data.path("command").asText()).isEqualTo("ramp");
        assertThat(data.path("status").asText()).isEqualTo("cancelled");
        assertThat(data.path("cancelReason").asText()).isEqualTo(reason);
        assertThat(data.has("byCommandId")).isEqualTo(byCommand);
        assertThat(data.path("clientId").asText()).isEqualTo(PactBodies.CLIENT);
    }

    /** A ramp that failed, with the problem and the step that failed. */
    static void failed(JsonNode message, String service, String resource, String step) {
        JsonNode data = data(message, "command", service, resource);
        assertThat(data.path("command").asText()).isEqualTo("ramp");
        assertThat(data.path("status").asText()).isEqualTo("failed");
        assertThat(data.path("problem").path("type").asText()).startsWith(PactBodies.PROBLEM_PREFIX);
        assertThat(data.path("problem").path("failedStep").asText()).isEqualTo(step);
        assertThat(data.has("cancelReason")).isFalse();
    }

    /** A ramp whose end landed. */
    static void succeeded(JsonNode message, String service, String resource) {
        JsonNode data = data(message, "command", service, resource);
        assertThat(data.path("command").asText()).isEqualTo("ramp");
        assertThat(data.path("status").asText()).isEqualTo("succeeded");
        assertThat(Instant.parse(data.path("finishedAt").asText())).isNotNull();
    }

    /** A 202 that liminal's {@code Prefer: wait=10} was answered with: the ramp is installed. */
    static void accepted(Wire.Reply reply) {
        assertThat(reply.status()).isEqualTo(202);
        assertThat(reply.header("Preference-Applied")).isEqualTo("wait");
        assertThat(reply.header("Location")).isEqualTo("/v1/commands/" + reply.body().path("commandId").asText());
        assertThat(reply.body().path("commandId").asText()).isEqualTo(PactBodies.COMMAND_ID);
        assertThat(reply.body().path("status").asText()).isEqualTo("running");
    }

    /** A problem answer: its type and, where it has one, its reason. */
    static void problem(Wire.Reply reply, int status, String slug, String reason) {
        assertThat(reply.status()).isEqualTo(status);
        assertThat(reply.header("Content-Type")).startsWith("application/problem+json");
        assertThat(reply.body().path("type").asText()).isEqualTo(PactBodies.PROBLEM_PREFIX + slug);
        assertThat(reply.body().path("reason").asText()).isEqualTo(reason);
    }

    /** A 200 that says the ramp was cancelled by the delete. */
    static void deleted(Wire.Reply reply) {
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body().path("command").asText()).isEqualTo("ramp");
        assertThat(reply.body().path("status").asText()).isEqualTo("cancelled");
        assertThat(reply.body().path("cancelReason").asText()).isEqualTo("deleted");
        assertThat(reply.body().has("byCommandId")).isFalse();
    }

    /** A 200 that says the command that ends a ramp succeeded. */
    static void ended(Wire.Reply reply, String command) {
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.header("Preference-Applied")).isEqualTo("wait");
        assertThat(reply.body().path("command").asText()).isEqualTo(command);
        assertThat(reply.body().path("status").asText()).isEqualTo("succeeded");
    }
}
