package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** A service on the loopback address: canned answers, a record of what was sent, and event streams a test drives. */
public final class FakeService implements AutoCloseable {

    /** How long a test waits for something that must happen. */
    static final int PATIENCE_SECONDS = 20;

    private static final ObjectMapper JSON = new ObjectMapper();

    /** One request as it arrived. */
    public record Sent(String method, String path, String query, Map<String, List<String>> headers, String body) {

        public String header(String name) {
            List<String> values = headers.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue).findFirst()
                .orElse(null);
            return values == null ? null : String.join(",", values);
        }

        public JsonNode json() throws IOException {
            return JSON.readTree(body);
        }
    }

    /** What a route does with a request. */
    interface Route {
        void handle(HttpExchange exchange) throws IOException, InterruptedException;
    }

    /** One open event stream. */
    static final class Stream {

        private static final String END = "\u0000end";

        private final BlockingQueue<String> writes = new LinkedBlockingQueue<>();
        private final Sent request;

        private Stream(Sent request) {
            this.request = request;
        }

        Sent request() {
            return request;
        }

        void send(String text) {
            writes.add(text);
        }

        /** Sends an event as a service writes one. */
        void event(String id, String data) {
            send("id: " + id + "\ndata: " + data + "\n\n");
        }

        /** Closes the stream cleanly. */
        void end() {
            writes.add(END);
        }
    }

    private final HttpServer server;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<String, Route> routes = new ConcurrentHashMap<>();
    private final List<Sent> requests = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Stream> streams = new LinkedBlockingQueue<>();
    private final CountDownLatch closing = new CountDownLatch(1);
    private volatile Fallback fallback;

    public FakeService() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/", this::serve);
        server.start();
    }

    public URI url() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    /** An address nothing listens on. */
    static URI nothingListens() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return URI.create("http://127.0.0.1:" + socket.getLocalPort());
        }
    }

    /** Answers every request that has no route of its own. */
    public interface Fallback {
        void handle(Sent request, HttpExchange exchange) throws IOException;
    }

    public void fallback(Fallback answerer) {
        fallback = answerer;
    }

    void route(String method, String path, Route route) {
        routes.put(method + " " + path, route);
    }

    /** Answers a route with a status, headers and body. */
    void answer(String method, String path, int status, Map<String, String> headers, String body) {
        route(method, path, exchange -> respond(exchange, status, headers, body));
    }

    void answer(String method, String path, int status, String body) {
        answer(method, path, status, Map.of(), body);
    }

    /** Never answers until the fake is closed. */
    void silent(String method, String path) {
        route(method, path, exchange -> closing.await());
    }

    /** Sends a 200 and the start of a body, then nothing. */
    void stalledBody(String method, String path) {
        route(method, path, exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write('{');
            exchange.getResponseBody().flush();
            closing.await();
        });
    }

    /**
     * Sends the headers and then one byte of a body after another, never ending it, until the caller gives up.
     */
    void drippingBody(String method, String path, int status, Map<String, String> headers) {
        route(method, path, exchange -> {
            headers.forEach(exchange.getResponseHeaders()::add);
            exchange.sendResponseHeaders(status, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write('{');
                out.flush();
                while (!closing.await(20, TimeUnit.MILLISECONDS)) {
                    out.write(' ');
                    out.flush();
                }
            }
        });
    }

    /** Closes the connection with no answer. */
    void hangUp(String method, String path) {
        route(method, path, HttpExchange::close);
    }

    /** Serves {@code /v1/events} as a stream the test drives. */
    void events() {
        route("GET", "/v1/events", exchange -> {
            Stream stream = new Stream(requests.get(requests.size() - 1));
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream;charset=UTF-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(": hello\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                streams.add(stream);
                String next = stream.writes.take();
                while (!Stream.END.equals(next)) {
                    out.write(next.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    next = stream.writes.take();
                }
            }
        });
    }

    Stream nextStream() throws InterruptedException {
        Stream stream = streams.poll(PATIENCE_SECONDS, TimeUnit.SECONDS);
        assertThat(stream).as("an event stream was opened").isNotNull();
        return stream;
    }

    public List<Sent> requests() {
        return requests;
    }

    Sent only() {
        assertThat(requests).hasSize(1);
        return requests.get(0);
    }

    public static void respond(HttpExchange exchange, int status, Map<String, String> headers, String body)
            throws IOException {
        headers.forEach(exchange.getResponseHeaders()::add);
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
        exchange.close();
    }

    private void serve(HttpExchange exchange) throws IOException {
        URI uri = exchange.getRequestURI();
        Sent sent = new Sent(exchange.getRequestMethod(), uri.getRawPath(), uri.getRawQuery(),
            Map.copyOf(exchange.getRequestHeaders()),
            new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        requests.add(sent);
        Route route = routes.get(exchange.getRequestMethod() + " " + uri.getRawPath());
        Fallback any = fallback;
        if (route == null && any != null) {
            any.handle(sent, exchange);
            return;
        }
        if (route == null) {
            respond(exchange, 418, Map.of(), "");
            return;
        }
        try {
            route.handle(exchange);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        closing.countDown();
        server.stop(0);
        executor.shutdownNow();
    }
}
