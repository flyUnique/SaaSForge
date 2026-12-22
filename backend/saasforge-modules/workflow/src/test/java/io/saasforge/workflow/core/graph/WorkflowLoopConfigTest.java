package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowLoopConfigTest {
    @Test
    void rejectsGraphLegacyAliasesAndStringCounts() {
        assertThatThrownBy(() -> WorkflowLoopConfig.requireMaxIterations(loopNode(Map.of("max_iterations", 3))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WorkflowLoopConfig.requireMaxIterations(loopNode(Map.of("maxIterations", "3"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WorkflowLoopConfig.requireMaxIterations(loopNode(Map.of("maxIterations", -4294967295L))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WorkflowLoopOutputConfig.resolve(loopNode(Map.of("output_strategy", "COLLECT"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsFractionalNumberMaxIterations() {
        WorkflowNodeTemplate loopNode = loopNode(Map.of("maxIterations", 1.5D));

        assertThatThrownBy(() -> WorkflowLoopConfig.requireMaxIterations(loopNode))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LOOP maxIterations must be an integer");
    }

    private WorkflowNodeTemplate loopNode(Map<String, Object> config) {
        return new WorkflowNodeTemplate(
                "repeat_loop",
                "repeat_loop",
                WorkflowNodeType.LOOP,
                WorkflowOwnerType.PLATFORM,
                "repeat_loop",
                10,
                true,
                Map.of(),
                Map.of(),
                config,
                Map.of()
        );
    }
}
