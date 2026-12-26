package org.gregochr.liminal.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import org.gregochr.liminal.service.SseTicketService;
import org.gregochr.liminal.service.live.EmitterSink;
import org.gregochr.liminal.service.live.LiveEvents;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class EventsControllerTest {

    @Mock private LiveEvents live;

    private final SseTicketService tickets = new SseTicketService();
    private final AtomicInteger ended = new AtomicInteger();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mvc.signIn();
        mvc = Mvc.of(new EventsController(live, tickets));
    }

    @AfterEach
    void signOut() {
        Mvc.signOut();
    }

    @Test
    void aTicketIsForTheSignedInUserAndSaysHowLongItLasts() throws Exception {
        String body = mvc.perform(post("/api/events/ticket")).andExpect(status().isOk())
            .andExpect(jsonPath("$.expiresInSeconds").value(60))
            .andReturn().getResponse().getContentAsString();

        String ticket = new ObjectMapper().readTree(body).get("ticket").asText();
        assertThat(tickets.resolve(ticket)).contains(Mvc.USER);
    }

    private MockAsyncContext open() throws Exception {
        when(live.open(eq(Mvc.USER), argThat(EmitterSink.class::isInstance))).thenReturn(ended::incrementAndGet);
        var result = mvc.perform(get("/api/events")).andExpect(request().asyncStarted())
            .andExpect(header().string("X-Accel-Buffering", "no"))
            .andExpect(header().string("Cache-Control", "no-cache"))
            .andReturn();
        assertThat(ended).hasValue(0);
        return (MockAsyncContext) result.getRequest().getAsyncContext();
    }

    private interface Signal {
        void to(AsyncListener listener, AsyncEvent event) throws IOException;
    }

    private void signal(Signal signal, Throwable error) throws Exception {
        MockAsyncContext context = open();
        for (AsyncListener listener : context.getListeners()) {
            signal.to(listener, new AsyncEvent(context, context.getRequest(), context.getResponse(), error));
        }
        assertThat(ended.get()).isPositive();
    }

    @Test
    void aStreamThatCompletesIsDropped() throws Exception {
        signal(AsyncListener::onComplete, null);
    }

    @Test
    void aStreamThatTimesOutIsDropped() throws Exception {
        signal(AsyncListener::onTimeout, null);
    }

    @Test
    void aStreamThatFailsIsDropped() throws Exception {
        signal(AsyncListener::onError, new IOException("gone"));
    }
}
