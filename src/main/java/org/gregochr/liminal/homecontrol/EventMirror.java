package org.gregochr.liminal.homecontrol;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * The state one follower keeps, and the rules for applying an event to it: a snapshot replaces everything, anything
 * else must belong to the current epoch and be newer than the last event applied. Only the follower's thread writes;
 * any thread may read.
 */
final class EventMirror {

    /**
     * The state at one moment.
     *
     * @param epoch the service's run, or null before the first snapshot
     * @param resources the states by path
     */
    record View(String epoch, Map<String, ResourceState> resources) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(EventMirror.class);
    private static final Pattern EVENT_ID = Pattern.compile("[\\x21-\\x7E]{1,128}-[0-9]{1,18}");

    private final HomeControlListener listener;
    private final AtomicReference<View> view = new AtomicReference<>(new View(null, Map.of()));
    private final AtomicInteger epochChanges = new AtomicInteger();
    private String lastEventId;
    private long lastSeq;

    EventMirror(HomeControlListener listener) {
        this.listener = listener;
    }

    View view() {
        return view.get();
    }

    int epochChanges() {
        return epochChanges.get();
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
     * @return false if the stream cannot be trusted any more, so the follower must start again from a snapshot
     */
    boolean apply(String id, String data, boolean opening) {
        JsonNode event = parse(data);
        String type = event == null ? null : WireReader.text(event, "type");
        String epoch = event == null ? null : WireReader.text(event, "epoch");
        if (type == null || epoch == null || !event.path("seq").isIntegralNumber()) {
            return broken();
        }
        long seq = event.path("seq").longValue();
        if ("snapshot".equals(type)) {
            return snapshot(id, epoch, seq, event.path("data"));
        }
        if (opening || !epoch.equals(view().epoch())) {
            return broken();
        }
        if (seq > lastSeq) {
            lastSeq = seq;
            lastEventId = valid(id);
            deliver(type, WireReader.text(event, "resource"), event.path("data"));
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

    private boolean snapshot(String id, String epoch, long seq, JsonNode data) {
        Map<String, ResourceState> resources = WireReader.resources(data.path("resources"));
        if (resources == null) {
            return broken();
        }
        String previous = view().epoch();
        view.set(new View(epoch, Map.copyOf(resources)));
        lastSeq = seq;
        lastEventId = valid(id);
        if (previous != null && !previous.equals(epoch)) {
            epochChanges.incrementAndGet();
            tell(() -> listener.onEpochChange(previous, epoch));
        }
        tell(() -> listener.onSnapshot(view().resources()));
        return true;
    }

    private void deliver(String type, String resource, JsonNode data) {
        if ("state".equals(type) && resource != null) {
            ResourceState state = WireReader.resource(data);
            Map<String, ResourceState> changed = new HashMap<>(view().resources());
            changed.put(resource, state);
            view.set(new View(view().epoch(), Map.copyOf(changed)));
            tell(() -> listener.onState(resource, state));
        } else if ("command".equals(type)) {
            tell(() -> listener.onCommand(resource, WireReader.outcome(data)));
        } else if ("occurrence".equals(type) && "catalogue-changed".equals(WireReader.text(data, "name"))) {
            tell(listener::onCatalogueChanged);
        }
    }

    private void tell(Runnable call) {
        try {
            call.run();
        } catch (RuntimeException e) {
            LOG.warn("A home-control listener failed", e);
        }
    }

    private static String valid(String id) {
        return id != null && EVENT_ID.matcher(id).matches() ? id : null;
    }
}
