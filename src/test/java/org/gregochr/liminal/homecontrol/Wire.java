package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import au.com.dius.pact.core.model.V4Interaction;
import au.com.dius.pact.core.model.V4Pact;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * The HTTP shapes liminal's pact tests send, written directly with the JDK client, and a reader for the messages of
 * a pact.
 *
 * <p>This is deliberately not liminal's client: liminal's {@code homecontrol} package (STEP-9, 9g) does not exist
 * yet, so the tests speak the wire itself, with the headers section 4 gives it ({@code X-Client-Id: liminal},
 * {@code Prefer: wait=10}). When 9g lands, its client replaces this class in these tests and nothing in the pacts
 * changes.
 */
final class Wire {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String baseUrl;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    /** What the service answered: its status, one header lookup and the parsed body. */
    record Reply(int status, HttpResponse<String> raw, JsonNode body) {

        String header(String name) {
            return raw.headers().firstValue(name).orElse(null);
        }
    }

    Wire(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    /**
     * A {@code POST} with a JSON body, as liminal sends a ramp: it asks to wait until the ramp has started.
     *
     * @param path the path
     * @param body the body's members, in the order they are written
     * @return the answer
     */
    Reply post(String path, Map<String, Object> body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
            .header("Content-Type", "application/json")
            .header("Prefer", "wait=10")
            .header("X-Client-Id", PactBodies.CLIENT)
            .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
            .build();
        return send(request);
    }

    /**
     * A {@code POST} with no body, as liminal ends a ramp ({@code pause}, {@code off}): it waits for the outcome.
     *
     * @param path the path
     * @return the answer
     */
    Reply postNoBody(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
            .header("Prefer", "wait=10")
            .header("X-Client-Id", PactBodies.CLIENT)
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
        return send(request);
    }

    /**
     * A {@code DELETE}, as liminal cancels a ramp.
     *
     * @param pathAndQuery the path with its query
     * @return the answer
     */
    Reply delete(String pathAndQuery) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + pathAndQuery))
            .header("X-Client-Id", PactBodies.CLIENT)
            .DELETE()
            .build();
        return send(request);
    }

    private Reply send(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response, JSON.readTree(response.body()));
    }

    /**
     * The content of the message with this description, parsed.
     *
     * @param pact the pact
     * @param description the message's description
     * @return the JSON
     */
    static JsonNode message(V4Pact pact, String description) {
        String text = pact.getInteractions().stream().filter(V4Interaction.AsynchronousMessage.class::isInstance)
            .map(V4Interaction.AsynchronousMessage.class::cast)
            .filter(message -> description.equals(message.getDescription()))
            .map(message -> message.getContents().getContents().valueAsString())
            .findFirst().orElseThrow(() -> new AssertionError("The pact has no message " + description));
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new AssertionError("The message " + description + " is not JSON", e);
        }
    }

    /**
     * Asserts that a pact holds exactly these interactions, by description.
     *
     * @param pact the pact
     * @param descriptions every description it must hold
     */
    static void hasExactly(V4Pact pact, List<String> descriptions) {
        assertThat(pact.getInteractions()).extracting(interaction -> interaction.getDescription())
            .containsExactlyInAnyOrderElementsOf(descriptions);
    }
}
