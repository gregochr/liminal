package org.gregochr.liminal.config;

import org.gregochr.liminal.service.alarm.ScheduleException;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ValidationErrorHandlerTest {

    @Test
    void aDatabaseOrScheduleThatFailsIsSaidWithoutItsDetail() {
        ValidationErrorHandler handler = new ValidationErrorHandler();

        for (RuntimeException failure : List.of(new DataAccessResourceFailureException("jdbc:secret"),
                new CannotCreateTransactionException("jdbc:secret"), new ScheduleException(new Exception("x")))) {
            var response = handler.onStoreFailure(failure);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(response.getBody())
                .isEqualTo(Map.of("error", "liminal could not reach its database. Try again."));
        }
    }

    @Test
    void aBadFieldOfAnAlarmIsNamedWithoutItsValue() throws NoSuchMethodException {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "alarm");
        result.addError(new FieldError("alarm", "wakeTime", "secret", false, null, null, "must not be null"));
        var parameter = new MethodParameter(Object.class.getMethod("equals", Object.class), 0);

        var response = new ValidationErrorHandler()
            .onValidationFailure(new MethodArgumentNotValidException(parameter, result));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isEqualTo(
            Map.of("error", "Validation failed", "fields", Map.of("wakeTime", "must not be null")));
    }

    @Test
    void aBrokenPipeIsSwallowedAndOtherFailuresAreNot() {
        SseAsyncErrorHandler handler = new SseAsyncErrorHandler();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/events");

        assertThat(handler.handleBrokenPipe(new IOException("Broken pipe"), request)).isNull();
        for (IOException other : List.of(new IOException("disk"), new IOException((String) null))) {
            assertThatThrownBy(() -> handler.handleBrokenPipe(other, request)).hasCause(other);
        }
    }
}
