package org.gregochr.liminal.session;

import java.util.concurrent.CopyOnWriteArrayList;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import org.gregochr.liminal.homecontrol.WireStates;
import org.gregochr.liminal.homecontrol.FakeService;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * What both fake services do as home-control does: one queue for each resource, pending command ids, outcomes, ramps
 * and epochs. A test can make the next call of a kind go wrong.
 */
abstract class FakeApi implements AutoCloseable {

    static final ObjectMapper JSON = new ObjectMapper();

    private static final Duration WAIT = Duration.ofSeconds(10);

    private static final Duration RECORDED = Duration.ofMinutes(10);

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

    final Sim sim;
    final FakeService http;
    final Map<String, FakeRamp> ramps = new LinkedHashMap<>();
    /** What has been applied, in order. */
    final List<String> done = new CopyOnWriteArrayList<>();
    /** Every request but the reads, as "METHOD path". */
    final List<String> sent = new CopyOnWriteArrayList<>();
    private final Map<String, FakeCommand> commands = new LinkedHashMap<>();
    private final Map<String, Deque<Fail>> faults = new LinkedHashMap<>();
    private final Map<String, Deque<Integer>> delays = new LinkedHashMap<>();
    private int epoch = 1;
    private int ids;
    volatile boolean listed = true;
    volatile boolean down;
    /** Told of each request before it is handled, and after, off the engine's threads. */
    volatile Consumer<String> before = request -> { };
    volatile Consumer<String> after = request -> { };

    /** The command being applied, which is what a ramp it cancels names; null for a change from outside. */
    private String acting;
    /** The command the request being answered has queued. */
    private FakeCommand queued;

    FakeApi(Sim sim) throws IOException {
        this.sim = sim;
        sim.onAdvance(this::settle);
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

    /** What is done to each {@code ramp} member as it is written, to the follower and to a read alike; or null. */
    Consumer<ObjectNode> spoil;

    /**
     * The members every state names in {@code reported.unknown}, to the follower and to a read alike, the service's
     * own {@code home} resource being stated too; or null, and nothing is said of either.
     */
    volatile List<String> unknown;

    private FollowedState heard;
    private FollowedState stuck;

    /** The event stream stops bringing anything: what was last heard is all the follower has from now on. */
    synchronized void stick() {
        stuck = current();
    }

    synchronized FollowedState followed() {
        return stuck != null ? stuck : current();
    }

    private FollowedState current() {
        if (down && heard != null) {
            return heard;
        }
        settle();
        Map<String, ResourceState> resources = new LinkedHashMap<>();
        if (listed) {
            for (String path : resources()) {
                resources.put(path, new ResourceState(reported(path), pending(path),
                    Optional.ofNullable(ramps.get(path)).map(FakeRamp::member).orElse(null)));
            }
        }
        if (unknown != null) {
            resources.put(home(), new ResourceState(new Reported(true, false, null, null, null, null, null, null, null,
                null, null, null), null, null));
        }
        heard = new FollowedState("epoch-" + epoch, resources);
        if (spoil != null || unknown != null) {
            Map<String, ResourceState> read = new LinkedHashMap<>();
            resources.forEach((path, state) -> read.put(path, WireStates.resource(written(state))));
            return new FollowedState(heard.epoch(), read);
        }
        return heard;
    }

    abstract List<String> resources();

    /** The path of the resource that says how the service itself is. */
    abstract String home();

    abstract Reported reported(String resource);

    /** What a command does once it runs, or null if the path is not one of this service's. */
    abstract Runnable command(String method, String resource, String rest, JsonNode body);

    /** What the service turns away at the door, or null to take it. */
    Answer refuse(String method, String resource, String rest, JsonNode body) {
        return null;
    }

    /** Whether a command waiting over 5 seconds is dropped. */
    boolean relative(String rest) {
        return false;
    }

    abstract void rampInstalled(String resource, FakeRamp ramp);

    abstract void rampEnded(String resource, FakeRamp ramp);

    synchronized void settle() {
        Instant now = sim.clock.instant();
        for (FakeCommand command : commands.values()) {
            if (command.doneAt != null && !command.doneAt.isAfter(now)) {
                command.doneAt = null;
                if (!command.fails) {
                    acting = command.id;
                    command.effect.run();
                    acting = null;
                }
                if (!"ramp".equals(command.name) || command.fails) {
                    command.status = command.fails ? "failed" : "succeeded";
                    command.finishedAt = now;
                }
            }
        }
        for (Map.Entry<String, FakeRamp> entry : List.copyOf(ramps.entrySet())) {
            write(entry.getKey(), entry.getValue(), now);
            if (ramps.get(entry.getKey()) != entry.getValue()) {
                continue;
            }
            if (!entry.getValue().endAt().isAfter(now)) {
                ramps.remove(entry.getKey());
                finish(entry.getValue().commandId, "succeeded", null);
                rampEnded(entry.getKey(), entry.getValue());
            }
        }
    }

    /** A ramp moves what it ramps as it goes: {@code VolumeRampRunner} and Hue's ramp runner. */
    abstract void write(String resource, FakeRamp ramp, Instant now);

    /**
     * A command of another client's, such as the deck's, which the listing names: applied at once.
     *
     * @return its id
     */
    /** Another client's command that the device does not carry out. */
    synchronized String otherFails(String resource, String rest) {
        FakeCommand command = accept(resource, rest, () -> { }, FakeApi.JSON.createObjectNode(),
            new Fail(Fault.FAILS, 0));
        command.clientId = "deck";
        settle();
        return command.id;
    }

    synchronized String other(String resource, String rest, JsonNode body) {
        FakeCommand command = accept(resource, rest, command("POST", resource, rest, body), body, null);
        command.clientId = "deck";
        settle();
        return command.id;
    }

    /** Ends a resource's ramp as the test says. */
    synchronized void endRamp(String resource, String status, String reason) {
        FakeRamp ramp = ramps.remove(resource);
        if (ramp != null) {
            finish(ramp.commandId, status, reason);
        }
    }

    /** Loses a ramp and its command, as when an outcome has expired. */
    synchronized void forget(String resource) {
        FakeRamp ramp = ramps.remove(resource);
        commands.remove(ramp.commandId);
    }

    synchronized void cancel(String resource, String reason) {
        endRamp(resource, "cancelled", reason);
    }

    /** Cancels a ramp as another client's command would, which the outcome names. */
    synchronized void cancelBy(String resource, String reason, String byCommandId) {
        FakeRamp ramp = ramps.get(resource);
        endRamp(resource, "cancelled", reason);
        commands.get(ramp.commandId).byCommandId = byCommandId;
    }

    private void finish(String commandId, String status, String reason) {
        FakeCommand command = commands.get(commandId);
        if (command != null) {
            command.status = status;
            command.cancelReason = reason;
            command.byCommandId = "cancelled".equals(status) && !"deleted".equals(reason) ? acting : null;
            command.finishedAt = sim.clock.instant();
        }
    }


    private String pending(String resource) {
        String pending = null;
        for (FakeCommand command : commands.values()) {
            if (command.doneAt != null && resource.equals(command.resource)) {
                pending = command.id;
            }
        }
        return pending;
    }

    /**
     * A command that takes a while keeps its call open for the time the client waits, 10 s at most, and then lands by
     * itself: {@code Prefer: wait} in home-control's {@code CommandResponses}.
     */
    private void handle(FakeService.Sent request, HttpExchange exchange) throws IOException {
        if (down) {
            exchange.close();
            return;
        }
        String line = request.method() + " " + request.path();
        before.accept(line);
        Answer answer;
        FakeCommand waiting;
        synchronized (this) {
            settle();
            queued = null;
            answer = answer(request);
            waiting = queued != null && queued.doneAt != null && answer != null ? queued : null;
        }
        if (waiting != null) {
            Duration left = Duration.between(sim.clock.instant(), waiting.doneAt);
            sim.hold(left.compareTo(WAIT) > 0 ? WAIT : left);
            synchronized (this) {
                settle();
                answer = outcome(waiting);
            }
        }
        after.accept(line);
        if (answer == null) {
            exchange.close();
            return;
        }
        Map<String, String> headers = answer.applied()
            ? Map.of("Preference-Applied", "wait", "Content-Type", "application/json")
            : Map.of("Content-Type", "application/json");
        FakeService.respond(exchange, answer.status(), headers, answer.body());
    }

    private Answer answer(FakeService.Sent request) {
        String path = request.path();
        if ("GET".equals(request.method())) {
            return "/v1/commands".equals(path)
                ? Answer.listing(onRecord(), request.query()) : read(path);
        }
        sent.add(request.method() + " " + path);
        String[] parts = path.split("/", 5);
        String resource = parts[2] + "/" + parts[3];
        String rest = parts.length > 4 ? parts[4] : "";
        Fail fail = take(faults, path);
        if (fail != null && fail.fault != Fault.FAILS && fail.fault != Fault.LOST) {
            return Answer.refusal(fail.fault);
        }
        Answer refused = refuse(request.method(), resource, rest, StateJson.read(request.body()));
        if (refused != null) {
            return refused;
        }
        if ("DELETE".equals(request.method())) {
            return delete(resource, request.query());
        }
        return run(request, resource, rest, fail);
    }

    /** What GET /v1/commands lists: final outcomes, for ten minutes (CommandStore in platform-core). */
    private List<FakeCommand> onRecord() {
        Instant since = sim.clock.instant().minus(RECORDED);
        return commands.values().stream()
            .filter(command -> command.finishedAt != null && command.finishedAt.isAfter(since)).toList();
    }

    private Answer run(FakeService.Sent request, String resource, String rest, Fail fail) {
        JsonNode body = StateJson.read(request.body());
        Runnable effect = "ramp".equals(rest) ? null : command(request.method(), resource, rest, body);
        FakeCommand command = accept(resource, rest, effect, body, fail);
        if (command == null) {
            return Answer.problem(409, false, "stale", null);
        }
        queued = command;
        settle();
        Answer answer = outcome(command);
        return fail != null && fail.fault == Fault.LOST ? null : answer;
    }

    private Instant queueStart(String resource, Instant now) {
        return commands.values().stream()
            .filter(queued -> queued.doneAt != null && resource.equals(queued.resource))
            .map(queued -> queued.doneAt).filter(done -> done.isAfter(now)).max(Instant::compareTo).orElse(now);
    }

    private FakeCommand accept(String resource, String rest, Runnable effect, JsonNode body, Fail fail) {
        Instant now = sim.clock.instant();
        Instant start = queueStart(resource, now);
        if (relative(rest) && start.isAfter(now.plusSeconds(5))) {
            return null;
        }
        FakeCommand command = new FakeCommand();
        command.id = String.format("00000000-0000-4000-8000-%012d", ++ids);
        command.clientId = "liminal";
        command.enqueuedAt = now;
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
        FakeRamp ramp = FakeRamp.of(commandId, body, sim.clock.instant());
        cancel(resource, "replaced");
        ramps.put(resource, ramp);
        rampInstalled(resource, ramp);
        done.add("ramp " + resource + " " + ramp.key);
    }

    private Answer outcome(FakeCommand command) {
        if ("failed".equals(command.status)) {
            return Answer.problem(504, true, "device-timeout", null);
        }
        ObjectNode body = Answer.of(command);
        if (command.doneAt != null) {
            return new Answer(202, false, body.toString());
        }
        return "running".equals(command.status)
            ? new Answer(202, true, body.toString()) : new Answer(200, true, body.toString());
    }

    private Answer delete(String resource, String query) {
        FakeRamp ramp = ramps.get(resource);
        if (ramp == null || query != null && !query.equals("rampKey=" + ramp.key)) {
            return Answer.problem(404, false, "not-found", "no-ramp");
        }
        if (ramp.thenOff && !ramp.endAt().minusSeconds(2).isAfter(sim.clock.instant())) {
            return Answer.problem(409, false, "conflict", "ramp-ending");
        }
        FakeCommand command = commands.get(ramp.commandId);
        cancel(resource, "deleted");
        done.add("delete-ramp " + resource);
        return new Answer(200, false, Answer.of(command).toString());
    }

    private Answer read(String path) {
        if (path.startsWith("/v1/commands/")) {
            FakeCommand command = commands.get(path.substring("/v1/commands/".length()));
            return command == null
                ? Answer.problem(404, false, "not-found", null) : new Answer(200, false, Answer.of(command).toString());
        }
        if ("/v1/catalogue".equals(path)) {
            return new Answer(200, false, catalogue().toString());
        }
        ObjectNode body = JSON.createObjectNode();
        ObjectNode states = body.putObject("resources");
        current();
        heard.resources().forEach((name, state) -> states.set(name, written(state)));
        return new Answer(200, false, body.toString());
    }

    private ObjectNode written(ResourceState state) {
        ObjectNode json = StateJson.of(state);
        if (unknown != null) {
            ((ObjectNode) json.get("reported")).set("unknown", JSON.valueToTree(unknown));
        }
        if (spoil != null && state.ramp() != null) {
            spoil.accept((ObjectNode) json.get("ramp"));
        }
        return json;
    }

    ObjectNode catalogue() {
        return JSON.createObjectNode();
    }

    private static <T> T take(Map<String, Deque<T>> from, String path) {
        return from.entrySet().stream().filter(entry -> path.endsWith(entry.getKey()) && !entry.getValue().isEmpty())
            .map(entry -> entry.getValue().poll()).findFirst().orElse(null);
    }

    @Override
    public void close() {
        http.close();
    }
}
