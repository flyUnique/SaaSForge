package io.saasforge.expression.runtime;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

public final class BoundedExpressionExecutor implements AutoCloseable {
    private final ExpressionExecutionLimits limits;
    private final Phase phase;
    private final ThreadPoolExecutor delegate;

    private BoundedExpressionExecutor(ExpressionExecutionLimits limits, Phase phase) {
        this.limits = limits;
        this.phase = phase;
        delegate = new ThreadPoolExecutor(
                limits.threads(), limits.threads(), 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(limits.queueCapacity()),
                new NamedDaemonThreadFactory("expression-" + phase.label),
                new ThreadPoolExecutor.AbortPolicy());
    }

    public static BoundedExpressionExecutor compile(ExpressionExecutionLimits limits) {
        return new BoundedExpressionExecutor(
                ExpressionExecutionLimits.requireCompileBounds(limits), Phase.COMPILE);
    }

    public static BoundedExpressionExecutor evaluation(ExpressionExecutionLimits limits) {
        return new BoundedExpressionExecutor(
                ExpressionExecutionLimits.requireEvaluationBounds(limits), Phase.EVALUATION);
    }

    public <T> Future<T> submit(Callable<T> action) {
        Objects.requireNonNull(action, "action");
        try {
            return delegate.submit(action);
        } catch (RejectedExecutionException exception) {
            throw phase.saturation(exception);
        }
    }

    public Future<?> submit(Runnable action) {
        Objects.requireNonNull(action, "action");
        try {
            return delegate.submit(action);
        } catch (RejectedExecutionException exception) {
            throw phase.saturation(exception);
        }
    }

    public <T> T invoke(Callable<T> action) {
        return invoke(action, limits.deadline());
    }

    public <T> T invoke(Callable<T> action, Duration requestedDeadline) {
        Objects.requireNonNull(requestedDeadline, "requestedDeadline");
        if (requestedDeadline.isZero() || requestedDeadline.isNegative()) {
            throw new IllegalArgumentException("requestedDeadline must be positive");
        }
        Duration effectiveDeadline = requestedDeadline.compareTo(limits.deadline()) < 0
                ? requestedDeadline
                : limits.deadline();
        Future<T> future = submit(action);
        try {
            return future.get(effectiveDeadline.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException exception) {
            future.cancel(true);
            throw phase.timeout(exception);
        } catch (InterruptedException exception) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw phase.interrupted(exception);
        } catch (ExecutionException exception) {
            throw propagate(exception.getCause());
        }
    }

    public void invoke(InterruptibleAction action) {
        invoke(action, limits.deadline());
    }

    public void invoke(InterruptibleAction action, Duration requestedDeadline) {
        Objects.requireNonNull(action, "action");
        invoke(() -> {
            action.run();
            return null;
        }, requestedDeadline);
    }

    @Override
    public void close() {
        delegate.shutdownNow();
    }

    private static RuntimeException propagate(Throwable throwable) {
        if (throwable instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        if (throwable instanceof Error error) {
            throw error;
        }
        return new ExpressionException(
                ExpressionErrorCode.EXPRESSION_INTERNAL_ERROR,
                "Expression execution failed", List.of(), false, throwable);
    }

    private enum Phase {
        COMPILE("compile"),
        EVALUATION("evaluation");

        private final String label;

        Phase(String label) {
            this.label = label;
        }

        private ExpressionException saturation(Throwable cause) {
            if (this == COMPILE) {
                return new ExpressionException(
                        ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE,
                        "Expression compile capacity is unavailable", List.of(), true, cause);
            }
            return new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_EVALUATION_LIMIT_EXCEEDED,
                    "Expression evaluation capacity is exhausted", List.of(), false, cause);
        }

        private ExpressionException timeout(Throwable cause) {
            if (this == COMPILE) {
                return new ExpressionException(
                        ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE,
                        "Expression compile deadline exceeded", List.of(), true, cause);
            }
            return new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_EVALUATION_TIMEOUT,
                    "Expression evaluation deadline exceeded", List.of(), false, cause);
        }

        private ExpressionException interrupted(Throwable cause) {
            if (this == COMPILE) {
                return new ExpressionException(
                        ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE,
                        "Expression compile was interrupted", List.of(), true, cause);
            }
            return new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_INTERNAL_ERROR,
                    "Expression evaluation was interrupted", List.of(), false, cause);
        }
    }

    private static final class NamedDaemonThreadFactory implements ThreadFactory {
        private final String prefix;
        private final AtomicInteger sequence = new AtomicInteger();

        private NamedDaemonThreadFactory(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, prefix + "-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }

    @FunctionalInterface
    public interface InterruptibleAction {
        void run() throws Exception;
    }
}
