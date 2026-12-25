package org.gregochr.liminal.service.live;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;

/** A browser's stream over Spring's emitter. */
public class EmitterSink implements Sink {

    private final SseEmitter emitter;

    /** Makes it. */
    public EmitterSink(SseEmitter emitter) {
        this.emitter = emitter;
    }

    @Override
    public void event(String name, String json) throws IOException {
        emitter.send(SseEmitter.event().name(name).data(json));
    }

    @Override
    public void heartbeat() throws IOException {
        emitter.send(SseEmitter.event().comment("heartbeat"));
    }

    @Override
    public void close() {
        emitter.complete();
    }
}
