package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rejects Sonos callback events that have been seen before.
 *
 * <p>{@code SonosCallbackController} verifies the HMAC signature, which is the important
 * part, but a signature proves only that Sonos produced the event — not that it is fresh.
 * {@code X-Sonos-Event-Seq-Id} was read and logged and never compared, so a captured valid
 * event could be replayed indefinitely.
 *
 * <p>That matters because these events drive recovery actions: {@code SonosEventService}
 * restarts playback on an unexpected pause. Replaying a captured "paused" event is a way to
 * make a speaker start playing, and this is the one necessarily-unauthenticated POST in the
 * application.
 *
 * <h2>Per group and namespace</h2>
 *
 * <p>Sonos numbers sequences independently per subscription, so the high-water mark is kept
 * per {@code (targetValue, namespace)} pair. A single global counter would make events from
 * one group suppress another's.
 *
 * <h2>Non-decreasing, not strictly increasing</h2>
 *
 * <p>Equal sequence ids are rejected, which is the replay case. Lower ones are rejected too.
 * The cost is that a genuine out-of-order delivery is dropped — acceptable because the
 * periodic verification poll in {@code SleepService} already covers a missed event, whereas
 * nothing else covers a replayed one.
 *
 * <h2>Single instance only</h2>
 *
 * <p>In memory, so the high-water marks reset on restart and are per-node. A replay would
 * succeed once in the window after a restart; V1 clustering would need shared state.
 */
@Service
@Slf4j
public class SonosEventReplayGuard {

    private final Map<String, Long> highWaterMark = new ConcurrentHashMap<>();

    /**
     * Records this event and reports whether it is fresh.
     *
     * <p>An absent or non-numeric sequence id is allowed through: Sonos is the source of that
     * header, and refusing events because of an unexpected format would turn a Sonos change
     * into silent loss of the recovery path. It is logged so the degradation is visible.
     */
    public boolean isFresh(String targetValue, String namespace, String seqId) {
        if (seqId == null || seqId.isBlank()) {
            log.warn("Sonos event has no sequence id — replay protection not applied "
                            + "(namespace={}, targetValue={})",
                    LogSafe.value(namespace), LogSafe.value(targetValue));
            return true;
        }

        long seq;
        try {
            seq = Long.parseLong(seqId.trim());
        } catch (NumberFormatException e) {
            log.warn("Sonos event sequence id is not numeric — replay protection not applied "
                            + "(seqId={}, namespace={})",
                    LogSafe.value(seqId), LogSafe.value(namespace));
            return true;
        }

        String key = namespace + "|" + targetValue;

        // Inside compute, so check-and-update is one atomic step: two concurrent replays of
        // the same event must not both pass a read-then-write. ConcurrentHashMap holds the
        // bin lock for the duration, so the remapping function runs once per call.
        //
        // The flag is what compute cannot tell us — it returns the NEW value, so comparing
        // its result to seq reports "fresh" for a replay as well.
        boolean[] advanced = {false};
        long[] previous = {-1};
        highWaterMark.compute(key, (k, seen) -> {
            if (seen == null || seq > seen) {
                advanced[0] = true;
                return seq;
            }
            previous[0] = seen;
            return seen;
        });

        if (!advanced[0]) {
            log.warn("Sonos event rejected — sequence id {} not newer than {} "
                            + "(namespace={}, targetValue={}) — replay or out-of-order delivery",
                    seq, previous[0], LogSafe.value(namespace), LogSafe.value(targetValue));
        }
        return advanced[0];
    }
}
