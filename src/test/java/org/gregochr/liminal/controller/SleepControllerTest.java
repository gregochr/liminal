package org.gregochr.liminal.controller;

import org.gregochr.liminal.service.SleepService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SleepControllerTest {

    @Mock private SleepService sleepService;

    private SleepController controller;

    @BeforeEach
    void setUp() {
        controller = new SleepController(sleepService);
    }

    @Test
    void startSleep_returns200() {
        // Need to mock SecurityContext for resolveCurrentUserId
        SleepController spyController = spy(controller);
        doReturn(1L).when(spyController).resolveCurrentUserId();

        ResponseEntity<?> response = spyController.startSleep();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(sleepService).startSleep(1L);
    }

    @Test
    void startSleep_returns409WhenAlreadyActive() {
        SleepController spyController = spy(controller);
        doReturn(1L).when(spyController).resolveCurrentUserId();
        doThrow(new IllegalStateException("Sleep session already active"))
                .when(sleepService).startSleep(1L);

        ResponseEntity<?> response = spyController.startSleep();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void stopSleep_returns204() {
        SleepController spyController = spy(controller);
        doReturn(1L).when(spyController).resolveCurrentUserId();

        ResponseEntity<Void> response = spyController.stopSleep();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(sleepService).stopSleep(1L);
    }

    @Test
    void isActive_returns200WhenActive() {
        SleepController spyController = spy(controller);
        doReturn(1L).when(spyController).resolveCurrentUserId();
        when(sleepService.isActive(1L)).thenReturn(true);

        ResponseEntity<?> response = spyController.isActive();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        @SuppressWarnings("unchecked")
        Map<String, Boolean> body = (Map<String, Boolean>) response.getBody();
        assertThat(body).containsEntry("active", true);
    }

    @Test
    void isActive_returns204WhenNotActive() {
        SleepController spyController = spy(controller);
        doReturn(1L).when(spyController).resolveCurrentUserId();
        when(sleepService.isActive(1L)).thenReturn(false);

        ResponseEntity<?> response = spyController.isActive();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }
}
