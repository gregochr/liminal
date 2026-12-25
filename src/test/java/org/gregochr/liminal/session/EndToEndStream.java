package org.gregochr.liminal.session;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/** The event stream, read as a browser would. */
final class EndToEndStream implements AutoCloseable {

    private final BlockingQueue<String[]> events = new LinkedBlockingQueue<>();
    private final InputStream body;

    EndToEndStream(InputStream body) {
        this.body = body;
        Thread.ofVirtual().start(this::read);
    }

    private void read() {
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            String name = null;
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                if (line.startsWith("event:")) {
                    name = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    events.add(new String[] {name, line.substring(5)});
                }
            }
        } catch (IOException e) {
            events.add(new String[] {"closed", "{}"});
        }
    }

    JsonNode await(String name, Predicate<JsonNode> wanted) throws InterruptedException, JsonProcessingException {
        while (true) {
            String[] event = events.poll(EndToEndClient.SECONDS, TimeUnit.SECONDS);
            assertThat(event).as("an event " + name).isNotNull();
            JsonNode data = FakeApi.JSON.readTree(event[1]);
            if (name.equals(event[0]) && wanted.test(data)) {
                return data;
            }
        }
    }

    @Override
    public void close() throws IOException {
        body.close();
    }
}
