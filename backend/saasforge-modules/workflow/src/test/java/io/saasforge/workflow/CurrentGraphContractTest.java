package io.saasforge.workflow;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;

class CurrentGraphContractTest {
    @Test
    void rejectsMissingNodeTypeEvenWhenConfigContainsType() {
        assertThrows(NullPointerException.class, () -> new WorkflowNodeTemplate(
                "start", "Start", null, WorkflowOwnerType.PLATFORM, "start", 1, true,
                Map.of(), Map.of(), Map.of("nodeType", "START"), Map.of()));
    }
}
