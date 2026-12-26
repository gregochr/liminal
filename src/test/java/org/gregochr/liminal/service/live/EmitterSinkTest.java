package org.gregochr.liminal.service.live;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class EmitterSinkTest {

    @Test
    void writesEventsAndHeartbeatsAndCompletes() throws IOException {
        SseEmitter emitter = mock(SseEmitter.class);
        EmitterSink sink = new EmitterSink(emitter);

        sink.event("state", "{}");
        sink.heartbeat();
        sink.close();

        ArgumentCaptor<SseEmitter.SseEventBuilder> sent = ArgumentCaptor.forClass(SseEmitter.SseEventBuilder.class);
        verify(emitter, times(2)).send(sent.capture());
        assertThat(sent.getAllValues()).extracting(builder -> builder.build().stream()
                .map(part -> String.valueOf(part.getData())).collect(Collectors.joining()))
            .containsExactly("event:state\ndata: {}\n\n", ":heartbeat\n\n");
        verify(emitter).complete();
    }
}
