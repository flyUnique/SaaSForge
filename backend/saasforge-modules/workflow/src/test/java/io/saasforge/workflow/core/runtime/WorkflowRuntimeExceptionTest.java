package io.saasforge.workflow.core.runtime;

import io.saasforge.error.ErrorType;
import io.saasforge.workflow.core.WorkflowFlowMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowRuntimeExceptionTest {
    static Stream<Object[]> safeFailures() {
        return Stream.of(
                new Object[]{WorkflowRuntimeException.templateNotFound(), ErrorType.NOT_FOUND,
                        "WORKFLOW_TEMPLATE_NOT_FOUND", "Workflow template was not found"},
                new Object[]{WorkflowRuntimeException.templateBindingInvalid(), ErrorType.CONFLICT,
                        "WORKFLOW_TEMPLATE_BINDING_INVALID", "Workflow template binding is invalid"},
                new Object[]{WorkflowRuntimeException.templateReleaseInvalid(), ErrorType.CONFLICT,
                        "WORKFLOW_TEMPLATE_RELEASE_INVALID", "Workflow template release is invalid"});
    }

    @ParameterizedTest
    @MethodSource("safeFailures")
    void classifiedLoadFailuresCannotRetainThrowableDiagnostics(WorkflowRuntimeException failure,
            ErrorType type, String code, String message) {
        assertThat(failure.errorType()).isEqualTo(type);
        assertThat(failure.errorCode()).isEqualTo(code);
        assertThat(failure.getMessage()).isEqualTo(message);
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

    @Test
    void oldFactoriesKeepTheirMessagesAndWritableThrowableBehavior() {
        var absent = WorkflowRuntimeException.publishedTemplateNotFound("flow");
        var mode = WorkflowRuntimeException.modeNotSupported(WorkflowFlowMode.GRAPH);
        assertThat(absent.errorType()).isEqualTo(ErrorType.NOT_FOUND);
        assertThat(absent.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_NOT_FOUND");
        assertThat(absent.getMessage()).isEqualTo("Published workflow template was not found for flow");
        assertThat(mode.errorCode()).isEqualTo("WORKFLOW_MODE_NOT_SUPPORTED");
        assertThat(mode.getMessage()).isEqualTo("Graph workflow runtime does not support flow mode: GRAPH");
        for (var failure : new WorkflowRuntimeException[]{absent, mode}) {
            assertThat(failure.getStackTrace()).isNotEmpty();
            var suppressed = new RuntimeException("existing behavior");
            failure.addSuppressed(suppressed);
            assertThat(failure.getSuppressed()).containsExactly(suppressed);
        }
    }
}
