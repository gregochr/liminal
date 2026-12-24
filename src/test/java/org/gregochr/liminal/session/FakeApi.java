package org.gregochr.liminal.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import org.gregochr.liminal.homecontrol.FakeService;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * What both fake services do as home-control does: one queue for each resource, pending command ids, outcomes, ramps
 * and epochs. A test can make the next call of a kind go wrong.
 */
abstract class FakeApi implements AutoCloseable {

    static final ObjectMapper JSON = new ObjectMapper();

    static final DateTimeFormatter MILLIS = new DateTimeFormatterBuilder().appendInstant(3).toFormatter();

    /** How a call goes wrong. */
    enum Fault {
        /** 503 at the door. */
        OFFLINE,
        /** 404. */
        UNKNOWN_KEY,
        /** 409 stale. */
        STALE,
        /** 429. */
        FULL,
        /** The command fails once it runs. */
        FAILS,
        /** Done, but the answer is lost. */
        LOST,
        /** Never arrives, and no answer. */
        NOTHING
    }

    record Fail(Fault fault, int seconds) {
    }

    private static final class Command {

        private String id;
        private String name;
        private String resource;
        private String status = "running";
        private String cancelReason;
        private Instant doneAt;
        private Runnable effect;
        private boolean fails;
    }

    static final class Ramp {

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

        Instant endAt() {
            return startAt.plusMillis(durationMs);
        }

        RampMember member() {
            return new RampMember(commandId, key, curve, from, to, mirekFrom, mirekTo, durationMs, startAt, endAt(),
                thenOff, "running", failures, null, null);
        }
    }

    final Sim sim;
    final FakeService http;
    final Map<String, Ramp> ramps = new LinkedHashMap<>();
    /** What has been applied, in order. */
    final List<String> done = new ArrayList<>();
    /** Every request but the reads, as "METHOD path". */
    final List<String> sent = new ArrayList<>();
    private final Map<String, Command> commands = new LinkedHashMap<>();
    private final Map<String, Deque<Fail>> faults = new LinkedHashMap<>();
    private final Map<String, Deque<Integer>> delays = new LinkedHashMap<>();
    private int epoch = 1;
    private int ids;
    boolean listed = true;
    boolean down;
    /** Told of each request before it is handled, and after, off the engine's threads. */
    Consumer<String> before = request -> { };
    Consumer<String> after = request -> { };

    FakeApi(Sim sim) throws IOException {
        this.sim = sim;
        this.http = new FakeService();
        http.fallback(this::handle);
    }

    /** The next calls whose path ends like this go wrong. */
    void fail(String pathEnd, Fault fault, int times) {
        for (int i = 0; i < times; i++) {
            faults.computeIfAbsent(pathEnd, key -> new ArrayDeque<>()).add(new Fail(fault, 0));
        }
    }

    /** The next call whose path ends like this takes this long to run. */
    void slow(String pathEnd, int seconds) {
        delays.computeIfAbsent(pathEnd, key -> new ArrayDeque<>()).add(seconds);
    }

    synchronized void restart() {
        epoch++;
        commands.clear();
        ramps.clear();
    }

    synchronized FollowedState followed() {
        settle();
        Map<String, ResourceState> resources = new LinkedHashMap<>();
        if (listed) {
            for (String path : resources()) {
                resources.put(path, new ResourceState(reported(path), pending(path), member(path)));
            }
        }
        return new FollowedState("epoch-" + epoch, resources);
    }

    abstract List<String> resources();

    abstract Reported reported(String resource);

    /** What a command does once it runs, or null if the path is not one of this service's. */
    abstract Runnable command(String method, String resource, String rest, JsonNode body);

    /** Whether a command waiting over 5 seconds is dropped. */
    boolean relative(String rest) {
        return false;
    }

    abstract void rampInstalled(String resource, Ramp ramp);

    abstract void rampEnded(String resource, Ramp ramp);

    synchronized void settle() {
        Instant now = sim.clock.instant();
        for (Command command : commands.values()) {
            if (command.doneAt != null && !command.doneAt.isAfter(now)) {
                command.doneAt = null;
                if (!command.fails) {
                    command.effect.run();
                }
                if (!"ramp".equals(command.name) || command.fails) {
                    command.status = command.fails ? "failed" : "succeeded";
                }
            }
        }
        for (Map.Entry<String, Ramp> entry : List.copyOf(ramps.entrySet())) {
            if (!entry.getValue().endAt().isAfter(now)) {
                ramps.remove(entry.getKey());
                finish(entry.getValue().commandId, "succeeded", null);
                rampEnded(entry.getKey(), entry.getValue());
            }
        }
    }

    /** Ends a resource's ramp as the test says. */
    synchronized void endRamp(String resource, String status, String reason) {
        Ramp ramp = ramps.remove(resource);
        if (ramp != null) {
            finish(ramp.commandId, status, reason);
        }
    }

    /** Loses a ramp and its command, as when an outcome has expired. */
    synchronized void forget(String resource) {
        Ramp ramp = ramps.remove(resource);
        commands.remove(ramp.commandId);
    }

    synchronized void cancel(String resource, String reason) {
        endRamp(resource, "cancelled", reason);
    }

    private void finish(String commandId, String status, String reason) {
        Command command = commands.get(commandId);
        if (command != null) {
            command.status = status;
            command.cancelReason = reason;
        }
    }

    private RampMember member(String resource) {
        Ramp ramp = ramps.get(resource);
        return ramp == null ? null : ramp.member();
    }

    private String pending(String resource) {
        String pending = null;
        for (Command command : commands.values()) {
            if (command.doneAt != null && resource.equals(command.resource)) {
                pending = command.id;
            }
        }
        return pending;
    }

    private void handle(FakeService.Sent request, HttpExchange exchange) throws IOException {
        if (down) {
            exchange.close();
            return;
        }
        String line = request.method() + " " + request.path();
        before.accept(line);
        Answer answer;
        synchronized (this) {
            settle();
            answer = answer(request);
        }
        after.accept(line);
        if (answer == null) {
            exchange.close();
            return;
        }
        Map<String, String> headers = answer.applied
            ? Map.of("Preference-Applied", "wait", "Content-Type", "application/json")
            : Map.of("Content-Type", "application/json");
        FakeService.respond(exchange, answer.status, headers, answer.body);
    }

    private record Answer(int status, boolean applied, String body) {
    }

    private Answer answer(FakeService.Sent request) {
        String path = request.path();
        if ("GET".equals(request.method())) {
            return read(path);
        }
        sent.add(request.method() + " " + path);
        String[] parts = path.split("/", 5);
        String resource = parts[2] + "/" + parts[3];
        String rest = parts.length > 4 ? parts[4] : "";
        Fail fail = take(faults, path);
        if (fail != null && fail.fault != Fault.FAILS && fail.fault != Fault.LOST) {
            return refusal(fail.fault);
        }
        if ("DELETE".equals(request.method())) {
            return delete(resource, request.query());
        }
        JsonNode body = json(request.body());
        Runnable effect = "ramp".equals(rest) ? null : command(request.method(), resource, rest, body);
        Command command = accept(resource, rest, effect, body, fail);
        if (command == null) {
            return problem(409, false, "stale", null);
        }
        settle();
        Answer answer = outcome(command);
        return fail != null && fail.fault == Fault.LOST ? null : answer;
    }

    private Command accept(String resource, String rest, Runnable effect, JsonNode body, Fail fail) {
        Instant now = sim.clock.instant();
        Instant start = now;
        for (Command queued : commands.values()) {
            if (queued.doneAt != null && resource.equals(queued.resource) && queued.doneAt.isAfter(start)) {
                start = queued.doneAt;
            }
        }
        if (relative(rest) && start.isAfter(now.plusSeconds(5))) {
            return null;
        }
        Command command = new Command();
        command.id = String.format("00000000-0000-4000-8000-%012d", ++ids);
        command.name = rest.startsWith("favourites") ? "favourite" : rest;
        command.resource = resource;
        command.fails = fail != null && fail.fault == Fault.FAILS;
        command.effect = "ramp".equals(rest) ? () -> install(command.id, resource, body) : effect;
        Integer delay = take(delays, "/" + rest);
        command.doneAt = start.plusSeconds(delay == null ? 0 : delay);
        commands.put(command.id, command);
        return command;
    }

    private void install(String commandId, String resource, JsonNode body) {
        Ramp ramp = new Ramp();
        ramp.commandId = commandId;
        ramp.key = body.path("rampKey").asText();
        ramp.curve = body.path("curve").asText();
        ramp.from = body.has("from") ? body.get("from").decimalValue() : null;
        ramp.to = body.get("to").decimalValue();
        ramp.mirekFrom = body.has("mirekFrom") ? body.get("mirekFrom").asInt() : null;
        ramp.mirekTo = body.has("mirekTo") ? body.get("mirekTo").asInt() : null;
        ramp.durationMs = body.get("durationMs").asLong();
        ramp.startAt = body.has("startAt") ? Instant.parse(body.get("startAt").asText()) : sim.clock.instant();
        ramp.thenOff = body.path("thenOff").asBoolean();
        cancel(resource, "replaced");
        ramps.put(resource, ramp);
        rampInstalled(resource, ramp);
        done.add("ramp " + resource + " " + ramp.key);
    }

    private Answer outcome(Command command) {
        if ("failed".equals(command.status)) {
            return problem(504, true, "device-timeout", null);
        }
        ObjectNode body = outcomeBody(command);
        if (command.doneAt != null) {
            return new Answer(202, false, body.toString());
        }
        return "running".equals(command.status)
            ? new Answer(202, true, body.toString()) : new Answer(200, true, body.toString());
    }

    private static ObjectNode outcomeBody(Command command) {
        ObjectNode body = JSON.createObjectNode().put("commandId", command.id).put("command", command.name)
            .put("status", command.status);
        if (command.cancelReason != null) {
            body.put("cancelReason", command.cancelReason);
        }
        return body;
    }

    private Answer delete(String resource, String query) {
        Ramp ramp = ramps.get(resource);
        if (ramp == null || query != null && !query.equals("rampKey=" + ramp.key)) {
            return problem(404, false, "not-found", "no-ramp");
        }
        Command command = commands.get(ramp.commandId);
        cancel(resource, "deleted");
        done.add("delete-ramp " + resource);
        return new Answer(200, false, outcomeBody(command).toString());
    }

    private static Answer refusal(Fault fault) {
        return switch (fault) {
            case OFFLINE -> problem(503, false, "device-offline", null);
            case UNKNOWN_KEY -> problem(404, false, "unknown-resource", null);
            case STALE -> problem(409, false, "stale", null);
            case FULL -> problem(429, false, "queue-full", null);
            default -> null;
        };
    }

    private static Answer problem(int status, boolean applied, String slug, String reason) {
        ObjectNode body = JSON.createObjectNode().put("type", "urn:home-control:problem:" + slug);
        if (reason != null) {
            body.put("reason", reason);
        }
        return new Answer(status, applied, body.toString());
    }

    private Answer read(String path) {
        if (path.startsWith("/v1/commands/")) {
            Command command = commands.get(path.substring("/v1/commands/".length()));
            return command == null
                ? problem(404, false, "not-found", null) : new Answer(200, false, outcomeBody(command).toString());
        }
        if ("/v1/catalogue".equals(path)) {
            return new Answer(200, false, catalogue().toString());
        }
        ObjectNode body = JSON.createObjectNode();
        ObjectNode states = body.putObject("resources");
        followed().resources().forEach((name, state) -> states.set(name, StateJson.of(state)));
        return new Answer(200, false, body.toString());
    }

    ObjectNode catalogue() {
        return JSON.createObjectNode();
    }

    private static <T> T take(Map<String, Deque<T>> from, String path) {
        return from.entrySet().stream().filter(entry -> path.endsWith(entry.getKey()) && !entry.getValue().isEmpty())
            .map(entry -> entry.getValue().poll()).findFirst().orElse(null);
    }

    private static JsonNode json(String body) {
        try {
            return body.isEmpty() ? JSON.createObjectNode() : JSON.readTree(body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        http.close();
    }
}
