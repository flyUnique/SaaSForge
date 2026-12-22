package io.saasforge.error;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApplicationExceptionTest {

    @Test
    void existingConstructorsRetainCauseSuppressionStackAndImmutableDetails() {
        var cause = new RuntimeException("original cause");
        for (var exception : List.of(new ApplicationException(ErrorType.BUSINESS, "CODE", "message"),
                new ApplicationException(ErrorType.BUSINESS, "CODE", "message", Map.of("safe", true)),
                new ApplicationException(ErrorType.BUSINESS, "CODE", "message", cause))) {
            exception.addSuppressed(cause);
            assertThat(exception.getSuppressed()).containsExactly(cause);
            assertThat(exception.getStackTrace()).isNotEmpty();
            assertThatThrownBy(() -> exception.details().put("other", true)).isInstanceOf(UnsupportedOperationException.class);
        }
    }

    @Test
    void safeSubclassCanDisableSuppressionAndStackTraceWithoutRetainingCause() {
        var exception = new SafeApplicationException();
        exception.addSuppressed(new RuntimeException("secret"));
        assertThat(exception.getSuppressed()).isEmpty();
        assertThat(exception.getCause()).isNull();
        assertThat(exception.getStackTrace()).isEmpty();
        assertThatThrownBy(() -> exception.initCause(new RuntimeException("secret"))).isInstanceOf(IllegalStateException.class);
    }

    private static final class SafeApplicationException extends ApplicationException {
        SafeApplicationException() {
            super(ErrorType.BUSINESS, "SAFE", "Safe failure", Map.of("safe", true), null, false, false);
        }
    }

    @Test
    void keepsStableErrorContract() {
        RuntimeException cause = new RuntimeException("root");
        ApplicationException exception = new ApplicationException(
                ErrorType.CONFLICT,
                "TEST_CONFLICT",
                "test conflict",
                cause
        );

        assertThat(exception.errorType()).isEqualTo(ErrorType.CONFLICT);
        assertThat(exception.errorCode()).isEqualTo("TEST_CONFLICT");
        assertThat(exception.getMessage()).isEqualTo("test conflict");
        assertThat(exception.getCause()).isSameAs(cause);
    }

    @Test
    void rejectsBlankErrorCodeAndMessage() {
        assertThatThrownBy(() -> new ApplicationException(ErrorType.BAD_REQUEST, " ", "bad request"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("errorCode must not be blank");
        assertThatThrownBy(() -> new ApplicationException(ErrorType.BAD_REQUEST, "BAD_REQUEST", " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("message must not be blank");
    }

    @Test
    void keepsImmutableStructuredDetails() {
        ApplicationException exception = new ApplicationException(
                ErrorType.BUSINESS,
                "WORKFLOW_FORM_VALIDATION_FAILED",
                "form validation failed",
                Map.of("fieldErrors", List.of(Map.of("field", "companyNameEn", "code", "REQUIRED")))
        );

        assertThat(exception.details()).containsKey("fieldErrors");
        assertThatThrownBy(() -> exception.details().put("other", true))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
