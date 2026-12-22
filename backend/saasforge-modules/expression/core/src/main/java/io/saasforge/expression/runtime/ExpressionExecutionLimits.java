package io.saasforge.expression.runtime;

import java.time.Duration;
import java.util.Objects;

public record ExpressionExecutionLimits(int threads, int queueCapacity, Duration deadline) {

    public ExpressionExecutionLimits {
        Objects.requireNonNull(deadline, "deadline");
    }

    public static int maximumEvaluationThreads() {
        return Math.min(8, Math.max(2, Runtime.getRuntime().availableProcessors()));
    }

    public static ExpressionExecutionLimits compileDefaults() {
        return new ExpressionExecutionLimits(2, 32, Duration.ofMillis(200));
    }

    public static ExpressionExecutionLimits evaluationDefaults() {
        return new ExpressionExecutionLimits(
                maximumEvaluationThreads(), 256, Duration.ofMillis(100));
    }

    public static ExpressionExecutionLimits requireCompileBounds(ExpressionExecutionLimits limits) {
        return requireBounds(limits, 2, 32, Duration.ofMillis(200), "compile");
    }

    public static ExpressionExecutionLimits requireEvaluationBounds(ExpressionExecutionLimits limits) {
        return requireBounds(
                limits, maximumEvaluationThreads(), 256, Duration.ofMillis(100), "evaluation");
    }

    private static ExpressionExecutionLimits requireBounds(
            ExpressionExecutionLimits limits,
            int maximumThreads,
            int maximumQueueCapacity,
            Duration maximumDeadline,
            String phase) {
        Objects.requireNonNull(limits, "limits");
        if (limits.threads() <= 0 || limits.threads() > maximumThreads) {
            throw new IllegalArgumentException(
                    phase + " threads must be between 1 and " + maximumThreads);
        }
        if (limits.queueCapacity() <= 0 || limits.queueCapacity() > maximumQueueCapacity) {
            throw new IllegalArgumentException(
                    phase + " queueCapacity must be between 1 and " + maximumQueueCapacity);
        }
        if (limits.deadline().isZero() || limits.deadline().isNegative()
                || limits.deadline().compareTo(maximumDeadline) > 0) {
            throw new IllegalArgumentException(
                    phase + " deadline must be positive and at most " + maximumDeadline);
        }
        return limits;
    }
}
