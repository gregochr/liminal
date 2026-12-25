package org.gregochr.liminal.homecontrol;

import au.com.dius.pact.consumer.dsl.DslPart;
import au.com.dius.pact.consumer.dsl.LambdaDsl;
import au.com.dius.pact.consumer.dsl.LambdaDslJsonBody;
import au.com.dius.pact.consumer.dsl.LambdaDslObject;
import au.com.dius.pact.consumer.dsl.Matchers;
import au.com.dius.pact.consumer.dsl.PactBuilder;
import au.com.dius.pact.consumer.dsl.RegexpMatcher;
import java.math.BigDecimal;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The parts of home-control's ramp API as liminal's pacts say them, written with Pact's DSL alone, so the pacts
 * describe the wire and never a class of this app.
 *
 * <p>A discriminator or a value an interaction is named for is a literal (a provider that sends another one fails),
 * and an incidental value (a duration, a volume) is matched by type. Identifiers, instants and the sequence number
 * are matched by regular expression, each with a fixed example, so every run writes the same bytes. Every identifier
 * is made up.
 */
final class PactBodies {

    /** The label liminal sends as {@code X-Client-Id}. */
    static final String CLIENT = "liminal";

    /** The epoch every example event carries: a UUID, as the services write it. */
    static final String EPOCH = "00000000-0000-4000-8000-000000000001";

    /** The example id of a ramp command. */
    static final String COMMAND_ID = "00000000-0000-4000-8000-000000000042";

    /** The example id of the command that cancelled a ramp. */
    static final String BY_COMMAND_ID = "00000000-0000-4000-8000-000000000043";

    /** The ramp key liminal's dusk fade uses: {@code dusk-<session>}. */
    static final String DUSK_KEY = "dusk-9f2c1e";

    /** The ramp key liminal's sleep ramp uses: {@code sleep-<session>}. */
    static final String SLEEP_KEY = "sleep-9f2c1e";

    /** The ramp key liminal's wake ramp uses: {@code wake-<alarmId>-<firing, in epoch seconds>}. */
    static final String WAKE_KEY = "wake-7-1765000000";

    /** A wake ramp key from an earlier firing, whose ramp has already ended. */
    static final String ENDED_KEY = "wake-7-1764913600";

    static final String UUID_REGEX = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    static final String RAMP_KEY_REGEX = "[A-Za-z0-9._-]{1,64}";

    /** What an instant looks like on the wire: ISO-8601 UTC with exactly three digits of fraction. */
    static final String INSTANT_REGEX = "\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z";

    static final String PROBLEM_PREFIX = "urn:home-control:problem:";

    private static final String JSON_CONTENT_TYPE = "application/json(;\\s?charset=[\\w\\-]+)?";
    private static final String PROBLEM_CONTENT_TYPE = "application/problem\\+json.*";
    private static final String FINISHED_AT = "2026-12-14T22:35:00.000Z";
    private static final String RAMP_STARTS = "2026-12-14T22:00:00.000Z";
    private static final String RAMP_ENDS = "2026-12-14T22:35:00.000Z";

    private PactBodies() {
    }

    // ---- HTTP ----

    /**
     * Adds a {@code POST …/ramp} interaction that answers 202 with the ramp installed, as {@code Prefer: wait=10}
     * asks.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param path the resource's ramp path
     * @param body what liminal sends
     */
    static void postRamp(PactBuilder builder, String description, String state, String path,
            Consumer<LambdaDslJsonBody> body) {
        builder.expectsToReceiveHttpInteraction(description, interaction -> interaction.state(state)
            .withRequest(request -> request.method("POST").path(path)
                .header("Content-Type", "application/json")
                .header("Prefer", "wait=10")
                .header("X-Client-Id", CLIENT)
                .body(LambdaDsl.newJsonBody(body).build()))
            .willRespondWith(response -> response.status(202)
                .header("Content-Type", new RegexpMatcher(JSON_CONTENT_TYPE, "application/json; charset=UTF-8"))
                .header("Location", new RegexpMatcher("/v1/commands/" + UUID_REGEX, "/v1/commands/" + COMMAND_ID))
                .header("Preference-Applied", "wait")
                .body(LambdaDsl.newJsonBody(accepted -> {
                    accepted.stringMatcher("commandId", UUID_REGEX, COMMAND_ID);
                    accepted.stringValue("status", "running");
                }).build())));
    }

    /**
     * Adds a bodiless {@code POST} that ends a ramp (Sonos {@code pause}, Hue {@code off}) and answers 200 with the
     * command's {@code succeeded} outcome, as {@code Prefer: wait=10} asks.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param path the command's path
     * @param command the command's name in its outcome
     */
    static void postEnd(PactBuilder builder, String description, String state, String path, String command) {
        builder.expectsToReceiveHttpInteraction(description, interaction -> interaction.state(state)
            .withRequest(request -> request.method("POST").path(path)
                .header("Prefer", "wait=10")
                .header("X-Client-Id", CLIENT))
            .willRespondWith(response -> response.status(200)
                .header("Content-Type", new RegexpMatcher(JSON_CONTENT_TYPE, "application/json; charset=UTF-8"))
                .header("Preference-Applied", "wait")
                .body(LambdaDsl.newJsonBody(outcome -> {
                    outcome.stringMatcher("commandId", UUID_REGEX, COMMAND_ID);
                    outcome.stringValue("command", command);
                    outcome.stringValue("status", "succeeded");
                    outcome.stringValue("clientId", CLIENT);
                }).build())));
    }

    /**
     * Adds a {@code DELETE …/ramp?rampKey=…} interaction that answers 200 with the ramp's {@code cancelled}
     * outcome.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param path the resource's ramp path
     * @param rampKey the key of the ramp to cancel
     */
    static void deleteRamp(PactBuilder builder, String description, String state, String path, String rampKey) {
        builder.expectsToReceiveHttpInteraction(description, interaction -> interaction.state(state)
            .withRequest(request -> request.method("DELETE").path(path).queryParameter("rampKey", rampKey)
                .header("X-Client-Id", CLIENT))
            .willRespondWith(response -> response.status(200)
                .header("Content-Type", new RegexpMatcher(JSON_CONTENT_TYPE, "application/json; charset=UTF-8"))
                .body(LambdaDsl.newJsonBody(outcome -> {
                    outcome.stringMatcher("commandId", UUID_REGEX, COMMAND_ID);
                    outcome.stringValue("command", "ramp");
                    outcome.stringValue("status", "cancelled");
                    outcome.stringValue("cancelReason", "deleted");
                    outcome.stringValue("clientId", CLIENT);
                }).build())));
    }

    /**
     * Adds a {@code DELETE …/ramp?rampKey=…} interaction that answers a problem.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param path the resource's ramp path
     * @param rampKey the key of the ramp to cancel
     * @param refusal what comes back
     */
    static void deleteRampRefused(PactBuilder builder, String description, String state, String path,
            String rampKey, Problem refusal) {
        builder.expectsToReceiveHttpInteraction(description, interaction -> interaction.state(state)
            .withRequest(request -> request.method("DELETE").path(path).queryParameter("rampKey", rampKey)
                .header("X-Client-Id", CLIENT))
            .willRespondWith(response -> response.status(refusal.status())
                .header("Content-Type", new RegexpMatcher(PROBLEM_CONTENT_TYPE, "application/problem+json"))
                .body(LambdaDsl.newJsonBody(problem -> {
                    problem.stringValue("type", PROBLEM_PREFIX + refusal.slug());
                    problem.stringValue("reason", refusal.reason());
                }).build())));
    }

    // ---- the other calls ----

    /**
     * Adds a {@code GET} that answers 200 with a JSON body.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param path the path
     * @param body what the service answers
     */
    static void get(PactBuilder builder, String description, String state, String path,
            Consumer<LambdaDslJsonBody> body) {
        builder.expectsToReceiveHttpInteraction(description, interaction -> interaction.state(state)
            .withRequest(request -> request.method("GET").path(path).header("X-Client-Id", CLIENT))
            .willRespondWith(response -> response.status(200)
                .header("Content-Type", new RegexpMatcher(JSON_CONTENT_TYPE, "application/json"))
                .body(LambdaDsl.newJsonBody(body).build())));
    }

    /**
     * Adds a {@code GET /v1/commands/{id}} of a command that succeeded; the provider state names the id.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state, which returns {@code commandId}
     * @param command the command's name
     */
    static void getCommand(PactBuilder builder, String description, String state, String command) {
        builder.expectsToReceiveHttpInteraction(description, interaction -> interaction.state(state)
            .withRequest(request -> request.method("GET")
                .path(Matchers.fromProviderState("/v1/commands/${commandId}", "/v1/commands/" + COMMAND_ID))
                .header("X-Client-Id", CLIENT))
            .willRespondWith(response -> response.status(200)
                .header("Content-Type", new RegexpMatcher(JSON_CONTENT_TYPE, "application/json"))
                .body(LambdaDsl.newJsonBody(outcome -> {
                    outcome.stringMatcher("commandId", UUID_REGEX, COMMAND_ID);
                    outcome.stringValue("command", command);
                    outcome.stringValue("status", "succeeded");
                    outcome.stringType("clientId", CLIENT);
                    outcome.stringMatcher("finishedAt", "\\d{4}-\\d\\d-\\d\\dT[0-9:.]+Z", FINISHED_AT);
                }).build())));
    }

    /**
     * Adds a {@code GET /v1/commands?resource=} that lists a pause another client sent.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param resource the resource asked about
     */
    static void listedPause(PactBuilder builder, String description, String state, String resource) {
        builder.expectsToReceiveHttpInteraction(description, interaction -> interaction.state(state)
            .withRequest(request -> request.method("GET").path("/v1/commands").queryParameter("resource", resource)
                .header("X-Client-Id", CLIENT))
            .willRespondWith(response -> response.status(200)
                .header("Content-Type", new RegexpMatcher(JSON_CONTENT_TYPE, "application/json"))
                // One entry must be so: a client's name is optional, so not every command listed has one.
                .body(LambdaDsl.newJsonBody(body -> body.arrayContaining("commands", array -> array.object(command -> {
                    command.stringMatcher("commandId", UUID_REGEX, COMMAND_ID);
                    command.stringValue("command", "pause");
                    command.stringValue("status", "succeeded");
                    command.stringValue("resource", resource);
                    command.stringType("clientId", "deck");
                    command.stringMatcher("finishedAt", "\\d{4}-\\d\\d-\\d\\dT[0-9:.]+Z", FINISHED_AT);
                }))).build())));
    }

    /**
     * Adds a command that is waited for and answers 200 with its {@code succeeded} outcome.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param method the method
     * @param path the path
     * @param command the command's name in its outcome
     * @param body what liminal sends, or null for no body
     */
    static void done(PactBuilder builder, String description, String state, String method, String path,
            String command, Consumer<LambdaDslJsonBody> body) {
        builder.expectsToReceiveHttpInteraction(description, interaction -> interaction.state(state)
            .withRequest(request -> {
                request.method(method).path(path).header("Prefer", "wait=10").header("X-Client-Id", CLIENT);
                if (body != null) {
                    request.header("Content-Type", "application/json").body(LambdaDsl.newJsonBody(body).build());
                }
                return request;
            })
            .willRespondWith(response -> response.status(200)
                .header("Content-Type", new RegexpMatcher(JSON_CONTENT_TYPE, "application/json"))
                .header("Preference-Applied", "wait")
                .body(LambdaDsl.newJsonBody(outcome -> {
                    outcome.stringMatcher("commandId", UUID_REGEX, COMMAND_ID);
                    outcome.stringValue("command", command);
                    outcome.stringValue("status", "succeeded");
                    outcome.stringValue("clientId", CLIENT);
                }).build())));
    }

    /**
     * Adds a {@code POST} with a JSON body that answers a problem, either at acceptance or as a waited-for outcome.
     *
     * @param builder the pact being built
     * @param description what the interaction is
     * @param state the provider state it needs
     * @param path the path
     * @param body what liminal sends
     * @param problem what comes back
     */
    static void refused(PactBuilder builder, String description, String state, String path,
            Consumer<LambdaDslJsonBody> body, Problem problem) {
        builder.expectsToReceiveHttpInteraction(description, interaction -> interaction.state(state)
            .withRequest(request -> request.method("POST").path(path)
                .header("Content-Type", "application/json")
                .header("Prefer", "wait=10")
                .header("X-Client-Id", CLIENT)
                .body(LambdaDsl.newJsonBody(body).build()))
            .willRespondWith(response -> {
                response.status(problem.status())
                    .header("Content-Type", new RegexpMatcher(PROBLEM_CONTENT_TYPE, "application/problem+json"));
                if (problem.header() != null) {
                    response.header(problem.header(), problem.value());
                }
                return response.body(LambdaDsl.newJsonBody(json -> {
                    json.stringValue("type", PROBLEM_PREFIX + problem.slug());
                    if (problem.reason() != null) {
                        json.stringValue("reason", problem.reason());
                    }
                }).build());
            }));
    }

    /**
     * A problem answer: its status and type, its reason if it has one, and one header that matters, if any.
     */
    record Problem(int status, String slug, String reason, String header, String value) {
    }

    // ---- events ----

    private static DslPart envelope(String service, String type, int seq, String resource,
            Consumer<LambdaDslObject> data) {
        return LambdaDsl.newJsonBody(body -> {
            body.stringValue("type", type);
            body.stringValue("service", service);
            body.integerMatching("seq", "\\d+", seq);
            body.stringMatcher("epoch", UUID_REGEX, EPOCH);
            body.stringValue("resource", resource);
            body.object("data", data);
        }).build();
    }

    /**
     * A {@code snapshot} event.
     *
     * @param service {@code hue} or {@code sonos}
     * @param seq the example sequence number
     * @param resources what to say about the resources
     * @return the body
     */
    static DslPart snapshot(String service, int seq, Consumer<LambdaDslObject> resources) {
        return LambdaDsl.newJsonBody(body -> {
            body.stringValue("type", "snapshot");
            body.stringValue("service", service);
            body.integerMatching("seq", "\\d+", seq);
            body.stringMatcher("epoch", UUID_REGEX, EPOCH);
            body.object("data", data -> data.object("resources", resources));
        }).build();
    }

    /**
     * A {@code state} event for a resource.
     *
     * @param service {@code hue} or {@code sonos}
     * @param seq the example sequence number
     * @param resource the resource path, a literal
     * @param data what to say about {@code data}: its {@code reported} and {@code ramp}
     * @return the body
     */
    static DslPart state(String service, int seq, String resource, Consumer<LambdaDslObject> data) {
        return envelope(service, "state", seq, resource, data);
    }

    /**
     * A {@code command} event for a ramp, of a final status.
     *
     * @param service {@code hue} or {@code sonos}
     * @param seq the example sequence number
     * @param resource the resource path the ramp ran on
     * @param status the final status
     * @param more what else to say about {@code data}, such as a cancel reason or a problem
     * @return the body
     */
    static DslPart rampCommand(String service, int seq, String resource, String status,
            Consumer<LambdaDslObject> more) {
        return envelope(service, "command", seq, resource, data -> {
            data.stringMatcher("commandId", UUID_REGEX, COMMAND_ID);
            data.stringValue("command", "ramp");
            data.stringValue("status", status);
            data.stringValue("clientId", CLIENT);
            data.stringMatcher("finishedAt", INSTANT_REGEX, FINISHED_AT);
            more.accept(data);
        });
    }

    /**
     * Says that a state has a ramp, as a service writes one (STEP-9 2.7).
     *
     * @param data the state's {@code data}
     * @param hue true for a Hue ramp (brightness with two decimals, and the colour temperature moving); false for a
     *     Sonos one (whole volume levels, mirek members null)
     * @param struggling true when the last point failed, so {@code failures} is above 0 and {@code lastProblem} is
     *     an object; false when it is 0 and null
     */
    static void ramp(LambdaDslObject data, boolean hue, boolean struggling) {
        data.object("ramp", ramp -> {
            ramp.stringMatcher("commandId", UUID_REGEX, COMMAND_ID);
            ramp.stringMatcher("rampKey", RAMP_KEY_REGEX, hue ? DUSK_KEY : SLEEP_KEY);
            ramp.stringMatcher("curve", "cubic|linear|logarithmic|wake", hue ? "cubic" : "logarithmic");
            if (hue) {
                ramp.decimalType("from", new BigDecimal("60.00"));
                ramp.decimalType("to", new BigDecimal("0.00"));
                ramp.integerType("mirekFrom", 222);
                ramp.integerType("mirekTo", 500);
            } else {
                ramp.integerType("from", 40);
                ramp.integerType("to", 0);
                ramp.nullValue("mirekFrom");
                ramp.nullValue("mirekTo");
            }
            ramp.integerType("durationMs", 2_100_000);
            ramp.stringMatcher("startAt", INSTANT_REGEX, RAMP_STARTS);
            ramp.stringMatcher("endAt", INSTANT_REGEX, RAMP_ENDS);
            ramp.booleanType("thenOff", true);
            ramp.stringMatcher("state", "scheduled|running|ending", "running");
            if (struggling) {
                ramp.integerMatching("failures", "[1-9]\\d*", 2);
                ramp.object("lastProblem", last -> {
                    last.stringMatcher("type", PROBLEM_PREFIX + "[a-z-]+", PROBLEM_PREFIX + "device-timeout");
                });
            } else {
                ramp.integerMatching("failures", "0", 0);
                ramp.nullValue("lastProblem");
            }
        });
    }

    /**
     * Says that a state has no ramp: {@code "ramp": null}, which every state carries when nothing ramps.
     *
     * @param data the state's {@code data}
     */
    static void noRamp(LambdaDslObject data) {
        data.nullValue("ramp");
    }

    /**
     * Adds one message interaction: a description, the provider state it needs and the body, as JSON.
     *
     * @param builder the pact being built
     * @param description what the message is
     * @param state the provider state the message needs
     * @param body the message's content
     */
    static void message(PactBuilder builder, String description, String state, DslPart body) {
        builder.expectsToReceiveMessageInteraction(description, interaction -> interaction.state(state)
            .withContents(contents -> contents.withContent(body)
                .withMetadata(Map.of("contentType", "application/json"))));
    }
}
