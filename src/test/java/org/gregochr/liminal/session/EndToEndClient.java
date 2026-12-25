package org.gregochr.liminal.session;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/** A signed-in browser's calls to the end-to-end app. */
final class EndToEndClient {

    /** How long, in real time, anything is waited for. */
    static final long SECONDS = 20;

    private static final String POST = "POST";

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<EndToEndStream> streams = new ArrayList<>();
    private final EndToEndApp app;
    private String token;

    EndToEndClient(EndToEndApp app) {
        this.app = app;
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + app.port() + path);
    }

    private HttpRequest.Builder request(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json");
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    CompletableFuture<HttpResponse<String>> post(String path) {
        return http.sendAsync(request(path).method(POST, HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString());
    }

    /** Posts and waits for the answer, which has to have this status. */
    void post(String path, int status) throws InterruptedException, ExecutionException, TimeoutException {
        assertThat(post(path).get(SECONDS, TimeUnit.SECONDS).statusCode()).isEqualTo(status);
    }

    JsonNode call(String method, String path, String body, int status) {
        try {
            HttpResponse<String> response = http.send(request(path).method(method, body == null
                    ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
            return FakeApi.JSON.readTree(response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /** Signs a new user up, whose token the later calls carry. */
    void register() {
        String name = "u" + UUID.randomUUID().toString().substring(0, 8);
        token = null;
        token = call(POST, "/api/auth/register",
            "{\"username\":\"" + name + "\",\"displayName\":\"A\",\"password\":\"a-long-password\"}", 201)
            .get("token").asText();
    }

    long userId() {
        return call("GET", "/api/users/me", null, 200).get("id").asLong();
    }

    String eventTicket() {
        return call(POST, "/api/events/ticket", null, 200).get("ticket").asText();
    }

    EndToEndStream listen() throws IOException, InterruptedException {
        HttpResponse<InputStream> response = http.send(
            HttpRequest.newBuilder(uri("/api/events?ticket=" + eventTicket())).build(),
            HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        EndToEndStream stream = new EndToEndStream(response.body());
        streams.add(stream);
        return stream;
    }

    void closeStreams() throws IOException {
        for (EndToEndStream stream : streams) {
            stream.close();
        }
    }
}
