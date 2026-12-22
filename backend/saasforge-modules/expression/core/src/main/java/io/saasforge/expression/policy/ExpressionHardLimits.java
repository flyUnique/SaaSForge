package io.saasforge.expression.policy;

import java.time.Duration;

public record ExpressionHardLimits(
        int sourceBytes,
        int tokenCount,
        int astNodes,
        int astDepth,
        int contextBytes,
        int contextDepth,
        int collectionEntries,
        int stringBytes,
        int aviatorLoopCount,
        Duration aviatorTimeout,
        Duration evaluationDeadline,
        Duration compileDeadline
) {
    public static final ExpressionHardLimits CODE_MAXIMUM = new ExpressionHardLimits(
            4096, 512, 512, 32, 65536, 16, 512, 8192, 1000,
            Duration.ofMillis(50), Duration.ofMillis(100), Duration.ofMillis(200));

    public ExpressionHardLimits {
        positiveAtMost(sourceBytes, 4096, "sourceBytes");
        positiveAtMost(tokenCount, 512, "tokenCount");
        positiveAtMost(astNodes, 512, "astNodes");
        positiveAtMost(astDepth, 32, "astDepth");
        positiveAtMost(contextBytes, 65536, "contextBytes");
        positiveAtMost(contextDepth, 16, "contextDepth");
        positiveAtMost(collectionEntries, 512, "collectionEntries");
        positiveAtMost(stringBytes, 8192, "stringBytes");
        positiveAtMost(aviatorLoopCount, 1000, "aviatorLoopCount");
        positiveAtMost(aviatorTimeout, Duration.ofMillis(50), "aviatorTimeout");
        positiveAtMost(evaluationDeadline, Duration.ofMillis(100), "evaluationDeadline");
        positiveAtMost(compileDeadline, Duration.ofMillis(200), "compileDeadline");
    }

    public static ExpressionHardLimits defaults() {
        return CODE_MAXIMUM;
    }

    public ExpressionHardLimits withSourceBytes(int value) {
        return new ExpressionHardLimits(value, tokenCount, astNodes, astDepth,
                contextBytes, contextDepth, collectionEntries, stringBytes, aviatorLoopCount,
                aviatorTimeout, evaluationDeadline, compileDeadline);
    }

    public ExpressionHardLimits withEvaluationDeadline(Duration value) {
        return new ExpressionHardLimits(sourceBytes, tokenCount, astNodes, astDepth,
                contextBytes, contextDepth, collectionEntries, stringBytes, aviatorLoopCount,
                aviatorTimeout, value, compileDeadline);
    }

    private static void positiveAtMost(int value, int maximum, String name) {
        if (value <= 0 || value > maximum) {
            throw new IllegalArgumentException(name + " must be between 1 and " + maximum);
        }
    }

    private static void positiveAtMost(Duration value, Duration maximum, String name) {
        if (value == null || value.isZero() || value.isNegative() || value.compareTo(maximum) > 0) {
            throw new IllegalArgumentException(name + " must be positive and at most " + maximum);
        }
        if (value.toNanos() % 1_000_000L != 0L) {
            throw new IllegalArgumentException(name + " must use whole milliseconds");
        }
    }
}
