package io.saasforge.workflow.core.template;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowTemplateValidationResultTest {
    @Test
    void serializesExactNineFieldsAndLegacyConstructorHasAbsentNewLocations() throws Exception {
        var mapper = new tools.jackson.databind.json.JsonMapper();
        var legacy = new WorkflowTemplateValidationResult.Error("CODE", "Safe", "node", "edge", "source");
        assertThat(mapper.writeValueAsString(legacy)).isEqualTo("{\"code\":\"CODE\",\"message\":\"Safe\",\"nodeKey\":\"node\",\"edgeKey\":\"edge\",\"field\":\"source\",\"ruleKey\":null,\"jsonPointer\":null,\"line\":null,\"column\":null}");
        var located = new WorkflowTemplateValidationResult.Error("CODE", "Safe", "node", null, "source", "rule", "/nodes/1", 2, 3);
        assertThat(mapper.writeValueAsString(located)).isEqualTo("{\"code\":\"CODE\",\"message\":\"Safe\",\"nodeKey\":\"node\",\"edgeKey\":null,\"field\":\"source\",\"ruleKey\":\"rule\",\"jsonPointer\":\"/nodes/1\",\"line\":2,\"column\":3}");
    }

    @Test
    void rejectsEveryPartialOrNonpositiveCoordinateShape() {
        for (Integer line : new Integer[]{null, -1, 0, 1}) {
            for (Integer column : new Integer[]{null, -1, 0, 1}) {
                if (line == null && column == null || Integer.valueOf(1).equals(line) && Integer.valueOf(1).equals(column)) {
                    assertThat(new WorkflowTemplateValidationResult.Error("CODE", "Safe", null, null, null, null, null, line, column)).isNotNull();
                } else {
                    assertThatThrownBy(() -> new WorkflowTemplateValidationResult.Error("CODE", "Safe", null, null, null, null, null, line, column))
                            .isInstanceOf(IllegalArgumentException.class);
                }
            }
        }
    }

    @Test
    void safeExceptionRetainsOnlyImmutableStructuredErrorsAndNoThrowableChannel() {
        var errors = new ArrayList<>(List.of(new WorkflowTemplateValidationResult.Error("CODE", "Safe", null, null, null)));
        var failure = new WorkflowTemplateValidationException(errors);
        errors.clear();
        failure.addSuppressed(new RuntimeException("SECRET"));
        assertThatThrownBy(() -> failure.initCause(new RuntimeException("SECRET"))).isInstanceOf(IllegalStateException.class);
        assertThat(failure.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_INVALID");
        assertThat(failure.getMessage()).isEqualTo("Workflow template is invalid");
        assertThat(failure.getCause()).isNull();
        assertThat(failure.getSuppressed()).isEmpty();
        assertThat(failure.getStackTrace()).isEmpty();
        assertThat(failure.result().valid()).isFalse();
        assertThat(failure.errors()).hasSize(1);
        assertThat(failure.details()).containsEntry("errors", failure.errors());
        assertThatThrownBy(() -> failure.errors().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new WorkflowTemplateValidationException(WorkflowTemplateValidationResult.success()))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test
    void rejectsContradictoryValidityAndCopiesErrorsWithoutAcceptingNulls() {
        var error = new WorkflowTemplateValidationResult.Error("CODE", "Safe", null, null, null);
        assertThatThrownBy(() -> new WorkflowTemplateValidationResult(true, List.of(error)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowTemplateValidationResult(false, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowTemplateValidationResult(false, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowTemplateValidationResult(false, Arrays.asList(error, null)))
                .isInstanceOf(NullPointerException.class);
        var mutable = new ArrayList<>(List.of(error));
        var result = new WorkflowTemplateValidationResult(false, mutable);
        mutable.clear();
        assertThat(result.errors()).containsExactly(error);
        assertThatThrownBy(() -> result.errors().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(WorkflowTemplateValidationResult.success().valid()).isTrue();
    }
}
