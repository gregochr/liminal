package org.gregochr.liminal.homecontrol;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * The state one follower keeps, and the rules for applying an event to it: a snapshot replaces everything, anything
 * else must belong to the current epoch and be newer than the last event applied. Only the follower's thread writes;
 * any thread may read.
 */
final class EventMirror {

    private static final Logger LOG = LoggerFactory.getLogger(EventMirror.class);
    private static final Pattern EVENT_ID = Pattern.compile("[\\x21-\\x7E]{1,128}-[0-9]{1,18}");

    private final HomeControlListener listener;
    private final AtomicReference<FollowedState> view = new AtomicReference<>(new FollowedState(null, Map.of()));
    private String lastEventId;
    private long lastSeq;

    EventMirror(HomeControlListener listener) {
        this.listener = listener;
    }

    FollowedState view() {
        return view.get();
    }

    /** What to send as {@code Last-Event-ID}, or null if the next connection must start from a snapshot. */
    String lastEventId() {
        return lastEventId;
    }

    /**
     * Applies one event.
     *
     * @param id the last {@code id:} seen on the stream
     * @param data the event's data
     * @param opening whether it is the first event of a connection opened without {@code Last-Event-ID}
     * @param trusted run once the event is accepted and its state is in place, before any listener hears of it
     * @return false if the stream cannot be trusted any more, so the follower must start again from a snapshot
     */
    boolean apply(String id, String data, boolean opening, Runnable trusted) {
        JsonNode event = parse(data);
        String type = event == null ? null : WireReader.text(event, "type");
        String epoch = event == null ? null : WireReader.text(event, "epoch");
        if (type == null || epoch == null || !event.path("seq").isIntegralNumber()) {
            return broken();
        }
        long seq = event.path("seq").longValue();
        if ("snapshot".equals(type)) {
            return snapshot(id, epoch, seq, event.path("data"), trusted);
        }
        if (opening || !epoch.equals(view().epoch())) {
            return broken();
        }
        if (seq <= lastSeq) {
            trusted.run();
        } else {
            lastSeq = seq;
            lastEventId = valid(id);
            deliver(type, WireReader.text(event, "resource"), event.path("data"), trusted);
        }
        return true;
    }

    /** Forgets the resume point. */
    boolean broken() {
        lastEventId = null;
        return false;
    }

    private static JsonNode parse(String data) {
        try {
            return HomeControlHttp.JSON.readTree(data);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private boolean snapshot(String id, String epoch, long seq, JsonNode data, Runnable trusted) {
        Map<String, ResourceState> resources = WireReader.resources(data.path("resources"));
        if (resources == null) {
            return broken();
        }
        String previous = view().epoch();
        view.set(new FollowedState(epoch, resources));
        lastSeq = seq;
        lastEventId = valid(id);
        trusted.run();
        if (previous != null && !previous.equals(epoch)) {
            tell(() -> listener.onEpochChange(previous, epoch));
        }
        tell(() -> listener.onSnapshot(view().resources()));
        return true;
    }

    private void deliver(String type, String resource, JsonNode data, Runnable trusted) {
        if ("state".equals(type) && resource != null) {
            ResourceState state = WireReader.resource(data);
            Map<String, ResourceState> changed = new HashMap<>(view().resources());
            changed.put(resource, state);
            view.set(new FollowedState(view().epoch(), changed));
            trusted.run();
            tell(() -> listener.onState(resource, state));
            return;
        }
        trusted.run();
        if ("command".equals(type)) {
            tell(() -> listener.onCommand(resource, WireReader.outcome(data)));
        } else if ("occurrence".equals(type) && "catalogue-changed".equals(WireReader.text(data, "name"))) {
            tell(listener::onCatalogueChanged);
        }
    }

    /** Runs a listener's hook. Whatever it throws, an error included, stays here: the follower must go on. */
    private void tell(Runnable call) {
        FutureTask<Void> task = new FutureTask<>(call, null);
        task.run();
        if (task.state() == Future.State.FAILED) {
            LOG.error("A home-control listener failed", task.exceptionNow());
        }
    }

    private static String valid(String id) {
        return id != null && EVENT_ID.matcher(id).matches() ? id : null;
    }
}
