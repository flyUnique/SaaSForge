package io.saasforge.workflow.core.graph;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowDataLimitsTest {
    @Test
    void acceptsPositiveMinimumsAndExactNativeAndStartCaps() {
        assertThat(new WorkflowDataLimits(1, 1, 1, 1, 1).maxDepth()).isEqualTo(1);
        assertThat(WorkflowDataLimits.nativeMaximums())
                .isEqualTo(new WorkflowDataLimits(1048576, 16, 8192, 8192, 128));
        assertThat(WorkflowDataLimits.startInput())
                .isEqualTo(new WorkflowDataLimits(32768, 8, 512, 4096, 128));
    }

    @Test
    void independentlyRejectsEveryNonpositiveOrAboveCapLimit() {
        int[] caps = {1048576, 16, 8192, 8192, 128};
        for (int index = 0; index < caps.length; index++) {
            for (int invalid : new int[]{0, -1, caps[index] + 1}) {
                int[] values = caps.clone();
                values[index] = invalid;
                assertThatThrownBy(() -> new WorkflowDataLimits(values[0], values[1], values[2], values[3], values[4]))
                        .isInstanceOf(IllegalArgumentException.class);
            }
        }
    }
}
