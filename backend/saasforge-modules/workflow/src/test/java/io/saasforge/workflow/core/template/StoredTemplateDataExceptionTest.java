package io.saasforge.workflow.core.template;

import io.saasforge.error.ErrorType;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StoredTemplateDataExceptionTest {
    @Test
    void invalidStoredDataCannotRetainThrowableDiagnostics() {
        var failure = StoredTemplateDataException.invalid();
        assertThat(failure.errorType()).isEqualTo(ErrorType.INTERNAL);
        assertThat(failure.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_DATA_INVALID");
        assertThat(failure.getMessage()).isEqualTo("Stored workflow template data is invalid");
        assertThat(failure.details()).isEmpty();
        assertThatThrownBy(() -> failure.details().put("secret", "HOSTILE")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> failure.initCause(new RuntimeException("HOSTILE"))).isInstanceOf(IllegalStateException.class);
        failure.addSuppressed(new RuntimeException("HOSTILE"));
        failure.setStackTrace(new StackTraceElement[]{new StackTraceElement("HOSTILE", "secret", "secret", 1)});
        failure.fillInStackTrace();
        assertThat(failure.getCause()).isNull();
        assertThat(failure.getSuppressed()).isEmpty();
        assertThat(failure.getStackTrace()).isEmpty();
        var text = new StringWriter();
        failure.printStackTrace(new PrintWriter(text));
        assertThat(text.toString()).doesNotContain("HOSTILE", "secret");
    }
}
