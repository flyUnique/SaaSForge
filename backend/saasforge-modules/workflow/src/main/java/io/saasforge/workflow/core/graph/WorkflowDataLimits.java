package io.saasforge.workflow.core.graph;

/** Declared data budgets, not a runtime value validator. */
public record WorkflowDataLimits(int maxBytes, int maxDepth, int maxEntries,
                                 int maxStringBytes, int maxNumberChars) {
    public WorkflowDataLimits {
        if (maxBytes < 1 || maxBytes > 1048576 || maxDepth < 1 || maxDepth > 16
                || maxEntries < 1 || maxEntries > 8192 || maxStringBytes < 1 || maxStringBytes > 8192
                || maxNumberChars < 1 || maxNumberChars > 128) {
            throw new IllegalArgumentException("Invalid workflow data limits");
        }
    }

    public static WorkflowDataLimits nativeMaximums() {
        return new WorkflowDataLimits(1048576, 16, 8192, 8192, 128);
    }

    public static WorkflowDataLimits startInput() {
        return new WorkflowDataLimits(32768, 8, 512, 4096, 128);
    }
}
