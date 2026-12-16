package org.gregochr.liminal.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class SseEmitterServiceTest {

    private SseEmitterService service;

    @BeforeEach
    void setUp() {
        service = new SseEmitterService();
    }

    // -- Multi-device lifecycle: 2 → 1 → 2 (iPad disconnects, reconnects) --

    @Test
    void twoDevices_oneDisconnects_otherStillActive_thenReconnects() {
        SseEmitter ipad = service.createEmitter(1L);
        SseEmitter iphone = service.createEmitter(1L);
        assertThat(service.getEmitterCount(1L)).isEqualTo(2);

        // iPad disconnects (simulates onCompletion callback)
        service.removeEmitter(1L, ipad);
        assertThat(service.getEmitterCount(1L)).isEqualTo(1);

        // iPad reconnects
        SseEmitter ipadReconnected = service.createEmitter(1L);
        assertThat(service.getEmitterCount(1L)).isEqualTo(2);

        // Both still reachable
        assertThatCode(() -> service.sendToUser(1L, "sleep:progress", Map.of("volume", 30)))
                .doesNotThrowAnyException();
    }

    // -- Multi-device lifecycle: 2 → 1 → 0 → 1 → 2 (full disconnect/reconnect cycle) --

    @Test
    void twoDevices_bothDisconnect_thenBothReconnect() {
        // Start: 2 devices (e.g. iPad + iPhone)
        SseEmitter device1 = service.createEmitter(1L);
        SseEmitter device2 = service.createEmitter(1L);
        assertThat(service.getEmitterCount(1L)).isEqualTo(2);

        // 2 → 1: device1 disconnects
        service.removeEmitter(1L, device1);
        assertThat(service.getEmitterCount(1L)).isEqualTo(1);

        // 1 → 0: device2 disconnects
        service.removeEmitter(1L, device2);
        assertThat(service.getEmitterCount(1L)).isEqualTo(0);

        // Sending to zero emitters is a silent no-op
        assertThatCode(() -> service.sendToUser(1L, "sleep:stopped", Map.of("reason", "complete")))
                .doesNotThrowAnyException();

        // 0 → 1: device1 reconnects
        SseEmitter device1Reconnected = service.createEmitter(1L);
        assertThat(service.getEmitterCount(1L)).isEqualTo(1);

        // 1 → 2: device2 reconnects
        SseEmitter device2Reconnected = service.createEmitter(1L);
        assertThat(service.getEmitterCount(1L)).isEqualTo(2);

        // Both receive events
        assertThatCode(() -> service.sendToUser(1L, "wake:progress", Map.of("volume", 25)))
                .doesNotThrowAnyException();
    }

    // -- Error disconnect (network loss, e.g. leaving WiFi range) --

    @Test
    void deviceDisconnectsWithError_cleanedUpCorrectly() {
        SseEmitter ipad = service.createEmitter(1L);
        SseEmitter iphone = service.createEmitter(1L);
        assertThat(service.getEmitterCount(1L)).isEqualTo(2);

        // iPad drops (simulates onError callback)
        service.removeEmitter(1L, ipad);
        assertThat(service.getEmitterCount(1L)).isEqualTo(1);

        // iPhone still works
        assertThatCode(() -> service.sendToUser(1L, "sleep:progress", Map.of("volume", 20)))
                .doesNotThrowAnyException();
    }

    // -- User isolation (two users on separate devices) --

    @Test
    void differentUsers_emittersAreIsolated() {
        service.createEmitter(1L);
        service.createEmitter(1L);
        service.createEmitter(2L);
        assertThat(service.getEmitterCount(1L)).isEqualTo(2);
        assertThat(service.getEmitterCount(2L)).isEqualTo(1);
    }

    @Test
    void disconnectOneUser_doesNotAffectOther() {
        SseEmitter user1 = service.createEmitter(1L);
        SseEmitter user2 = service.createEmitter(2L);

        service.removeEmitter(1L, user1);
        assertThat(service.getEmitterCount(1L)).isEqualTo(0);
        assertThat(service.getEmitterCount(2L)).isEqualTo(1);
    }

    // -- Rapid reconnect (old connection lingers while new one opens) --

    @Test
    void rapidReconnect_oldConnectionClosesAfterNewOpens() {
        SseEmitter old = service.createEmitter(1L);
        assertThat(service.getEmitterCount(1L)).isEqualTo(1);

        // New connection opens before old one is cleaned up
        SseEmitter fresh = service.createEmitter(1L);
        assertThat(service.getEmitterCount(1L)).isEqualTo(2);

        // Old connection finally closes
        service.removeEmitter(1L, old);
        assertThat(service.getEmitterCount(1L)).isEqualTo(1);
    }

    // -- Double removal (idempotent) --

    @Test
    void removeEmitter_calledTwice_doesNotThrow() {
        SseEmitter emitter = service.createEmitter(1L);
        service.removeEmitter(1L, emitter);
        assertThat(service.getEmitterCount(1L)).isEqualTo(0);

        // Second removal is a no-op
        assertThatCode(() -> service.removeEmitter(1L, emitter)).doesNotThrowAnyException();
        assertThat(service.getEmitterCount(1L)).isEqualTo(0);
    }

    @Test
    void removeEmitter_unknownUser_doesNotThrow() {
        SseEmitter emitter = new SseEmitter();
        assertThatCode(() -> service.removeEmitter(99L, emitter)).doesNotThrowAnyException();
    }

    // -- Edge cases --

    @Test
    void sendToUser_noEmitters_noop() {
        assertThatCode(() -> service.sendToUser(99L, "sleep:started", Map.of("volume", 40)))
                .doesNotThrowAnyException();
    }

    @Test
    void createEmitter_returnsDistinctInstances() {
        SseEmitter a = service.createEmitter(1L);
        SseEmitter b = service.createEmitter(1L);
        assertThat(a).isNotSameAs(b);
        assertThat(service.getEmitterCount(1L)).isEqualTo(2);
    }

    @Test
    void heartbeat_withLiveEmitters_doesNotThrow() {
        service.createEmitter(1L);
        service.createEmitter(1L);
        assertThatCode(() -> service.heartbeat()).doesNotThrowAnyException();
    }

    @Test
    void heartbeat_afterAllDisconnected_doesNotThrow() {
        SseEmitter emitter = service.createEmitter(1L);
        service.removeEmitter(1L, emitter);
        assertThatCode(() -> service.heartbeat()).doesNotThrowAnyException();
    }
}
