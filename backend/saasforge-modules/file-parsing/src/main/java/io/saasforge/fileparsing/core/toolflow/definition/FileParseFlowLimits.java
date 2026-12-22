package io.saasforge.fileparsing.core.toolflow.definition;

public record FileParseFlowLimits(int maximumDefinitionBytes, int maximumStaticNodes, int maximumDepth,
        int maximumForeachDepth, int maximumItems, int maximumDynamicNodes, int maximumFallbackAttempts,
        int maximumToolAttempts, int maximumConcurrency, int maximumNodeOutputBytes,
        int maximumPersistedBytes, int maximumExpressionEvaluations) {
    public FileParseFlowLimits {
        int[] actual = {maximumDefinitionBytes, maximumStaticNodes, maximumDepth, maximumForeachDepth, maximumItems,
                maximumDynamicNodes, maximumFallbackAttempts, maximumToolAttempts, maximumConcurrency,
                maximumNodeOutputBytes, maximumPersistedBytes, maximumExpressionEvaluations};
        int[] ceilings = {262144, 256, 8, 2, 10000, 50000, 4, 3, 32, 262144, 67108864, 100000};
        for (int i = 0; i < actual.length; i++) if (actual[i] < 1 || actual[i] > ceilings[i])
            throw new IllegalArgumentException("flow limits exceed platform budget");
    }
    public static FileParseFlowLimits defaults() {
        return new FileParseFlowLimits(262144, 256, 8, 2, 10000, 50000, 4, 3, 32, 262144, 67108864, 100000);
    }
}
