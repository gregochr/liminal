package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.StopAnswers;
import org.gregochr.liminal.service.sleep.SleepService;
import org.gregochr.liminal.session.StopOutcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class SleepControllerTest {

    @Mock private SleepService sleep;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mvc.signIn();
        mvc = Mvc.of(new SleepController(sleep, new StopAnswers()));
    }

    @AfterEach
    void signOut() {
        Mvc.signOut();
    }

    @Test
    void startsTheSignedInUsersSleep() throws Exception {
        mvc.perform(post("/api/sleep/start")).andExpect(status().isAccepted()).andExpect(content().string(""));

        verify(sleep).start(Mvc.USER);
    }

    @Test
    void aStartThatIsRefusedSaysWhy() throws Exception {
        doThrow(new ConflictException("A sleep is already running.")).when(sleep).start(Mvc.USER);

        mvc.perform(post("/api/sleep/start")).andExpect(status().isConflict())
            .andExpect(content().json("{\"error\":\"A sleep is already running.\"}", JsonCompareMode.STRICT));
    }

    @Test
    void stoppingSaysWhatItCameTo() throws Exception {
        when(sleep.stop(Mvc.USER)).thenReturn(CompletableFuture.completedFuture(StopOutcome.QUIET));

        mvc.perform(post("/api/sleep/stop")).andExpect(status().isOk())
            .andExpect(content().json("{\"outcome\":\"QUIET\"}", JsonCompareMode.STRICT));
    }
}
