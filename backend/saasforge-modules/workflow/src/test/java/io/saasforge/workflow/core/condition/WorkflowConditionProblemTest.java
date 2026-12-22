package io.saasforge.workflow.core.condition;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Code.WORKFLOW_CONDITION_CONFIG_INVALID;
import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Code.WORKFLOW_CONDITION_SCHEMA_UNSUPPORTED;
import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Field.SCHEMA_VERSION;
import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Field.SOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowConditionProblemTest {
    @Test
    void validatesClosedSafeCoordinatesAndNeverRetainsExceptionCauses() {
        WorkflowConditionProblem problem = new WorkflowConditionProblem(WORKFLOW_CONDITION_CONFIG_INVALID,
                SOURCE, "real", "/rules/0/expression/source", null, null);
        List<WorkflowConditionProblem> mutable = new ArrayList<>(List.of(problem));
        WorkflowConditionValidationException error = new WorkflowConditionValidationException(mutable);
        mutable.clear();
        assertThat(error.problems()).containsExactly(problem);
        assertThat(error.getMessage()).isEqualTo("Workflow condition is invalid");
        assertThat(error.getCause()).isNull();
        error.addSuppressed(new RuntimeException("SECRET"));
        assertThat(error.getSuppressed()).isEmpty();
        assertThatThrownBy(() -> error.problems().clear()).isInstanceOf(UnsupportedOperationException.class);
        for (String pointer : List.of("rules/0", "/unknown", "/rules/01/source", "/rules/-1/source", "/rules/0/SECRET")) {
            assertThatThrownBy(() -> new WorkflowConditionProblem(WORKFLOW_CONDITION_CONFIG_INVALID,
                    SOURCE, null, pointer, null, null)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new WorkflowConditionProblem(WORKFLOW_CONDITION_SCHEMA_UNSUPPORTED,
                SOURCE, null, "", null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowConditionProblem(WORKFLOW_CONDITION_SCHEMA_UNSUPPORTED,
                SCHEMA_VERSION, " bad ", "", null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowConditionProblem(WORKFLOW_CONDITION_CONFIG_INVALID,
                SOURCE, null, "", 1, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowConditionProblem(WORKFLOW_CONDITION_CONFIG_INVALID,
                SOURCE, null, "", 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowConditionValidationException(List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
