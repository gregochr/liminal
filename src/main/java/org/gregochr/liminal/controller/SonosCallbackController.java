package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.LogSafe;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.service.SonosEventReplayGuard;
import org.gregochr.liminal.service.SonosEventService;
import org.gregochr.sonos.SonosSignatureVerifier;
import org.gregochr.sonos.autoconfigure.SonosProperties;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Receives Sonos playback events and passes the verified ones to the event service. */
@RestController
@RequestMapping("/api/sonos/events")
@Slf4j
public class SonosCallbackController {

    private final SonosSignatureVerifier signatureVerifier;
    private final SonosEventService eventService;
    private final SonosEventReplayGuard replayGuard;
    private final SonosProperties properties;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    /** Creates the controller with the signature verifier, replay guard, event service and Sonos settings. */
    public SonosCallbackController(SonosSignatureVerifier signatureVerifier,
                                   SonosEventService eventService,
                                   SonosProperties properties,
                                   SonosEventReplayGuard replayGuard) {
        this.signatureVerifier = signatureVerifier;
        this.eventService = eventService;
        this.replayGuard = replayGuard;
        this.properties = properties;
    }

    /**
     * Handles one Sonos event: rejects it unless its signature is valid and it is newer than the last one for its
     * target.
     */
    @PostMapping
    public ResponseEntity<Void> handleEvent(
            @RequestHeader(value = "X-Sonos-Event-Seq-Id", required = false) String seqId,
            @RequestHeader(value = "X-Sonos-Namespace", required = false) String namespace,
            @RequestHeader(value = "X-Sonos-Type", required = false) String type,
            @RequestHeader(value = "X-Sonos-Target-Type", required = false) String targetType,
            @RequestHeader(value = "X-Sonos-Target-Value", required = false) String targetValue,
            @RequestHeader(value = "X-Sonos-Event-Signature", required = false) String signature,
            @RequestHeader(value = "X-Sonos-Household-Id", required = false) String householdId,
            @RequestBody(required = false) JsonNode body) {

        if (eventService.isCallbackBlocked()) {
            log.info("Sonos event rejected — callbacks blocked by chaos mode (seqId={}, namespace={})",
                    LogSafe.value(seqId), LogSafe.value(namespace));
            return ResponseEntity.status(410).build();
        }

        if (namespace == null || signature == null) {
            log.warn("Sonos event rejected — missing required headers (namespace={}, signature={})",
                    LogSafe.value(namespace), signature != null ? "present" : "null");
            return ResponseEntity.badRequest().build();
        }

        boolean valid = signatureVerifier.verify(
                seqId, namespace, type, targetType, targetValue,
                properties.getClientId(), properties.getClientSecret(),
                signature);

        if (!valid) {
            log.warn("Sonos event signature invalid — rejecting (seqId={}, namespace={}, targetValue={})",
                    LogSafe.value(seqId), LogSafe.value(namespace), LogSafe.value(targetValue));
            return ResponseEntity.status(401).build();
        }

        // Freshness AFTER the signature check, deliberately: an unsigned event must never be
        // able to advance the high-water mark and thereby suppress genuine ones.
        if (!replayGuard.isFresh(targetValue, namespace, seqId)) {
            // 200, not an error. Sonos retries on a failure status, and a replayed event is
            // not something a retry fixes — the event has already been handled.
            return ResponseEntity.ok().build();
        }

        // Return 200 immediately — Sonos requires response within 1 second
        executor.submit(() -> {
            try {
                eventService.handleEvent(namespace, type, targetType, targetValue, householdId, body);
            } catch (Exception e) {
                log.error("Sonos event processing failed — namespace={}, targetValue={}: {}",
                        namespace, targetValue, e.getMessage(), e);
            }
        });

        return ResponseEntity.ok().build();
    }
}
